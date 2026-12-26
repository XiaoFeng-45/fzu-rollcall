package cn.fzu.rollcall.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.google.android.gms.tasks.Task
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * 实时定位结果（坐标已转换为高德 GCJ-02 坐标系）。
 */
sealed class LocationResult {
    data class Success(
        val longitude: Double,
        val latitude: Double,
        val accuracyMeters: Float,
        val timeMillis: Long,
        /** true 表示来自系统缓存的最近一次定位，不是本次刚采到的点。 */
        val fromCache: Boolean = false,
    ) : LocationResult()

    data class Unavailable(val reason: String) : LocationResult()
}

/**
 * 辅助实时定位获取器（仅用于设置页「使用当前位置」一键填充坐标）。
 *
 * 坐标系与安全约束：
 * - 仅获取设备实时定位，绝不回退任何硬编码坐标；
 * - Android 系统原始返回 WGS-84 经纬度，经 [wgs84ToGcj02] 转换后输出高德 GCJ-02 坐标。
 *
 * 并发取点策略：
 * 1. 优先秒级命中 45 秒内、精度 ≤ 60 米的新鲜系统缓存；
 * 2. 未命中时并发竞速 FusedLocationProvider、GPS 与网络定位（总超时 10 秒），
 *    任一源返回高精度坐标后立即取消其余请求；
 * 3. 若实时竞速均超时，则回退 10 分钟内且精度 ≤ 200 米的最近缓存点。
 */
class LocationProvider(context: Context) {

    private val appContext: Context = context.applicationContext

    /** 国产 ROM 常无 Google Play 服务，构造失败时置空并整体走系统定位兜底。 */
    private val fusedClient: FusedLocationProviderClient? by lazy {
        runCatching { LocationServices.getFusedLocationProviderClient(appContext) }.getOrNull()
    }

    private val locationManager: LocationManager? by lazy {
        appContext.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
    }

    suspend fun getCurrentLocation(): LocationResult {
        if (!hasLocationPermission()) {
            return LocationResult.Unavailable("未授予位置权限")
        }
        val manager = locationManager
        if (manager != null && !LocationManagerCompat.isLocationEnabled(manager)) {
            return LocationResult.Unavailable("系统定位服务未开启")
        }

        var fromCache = false
        // 若系统刚在 45 秒内产出了高精度（≤60m）定位，直接秒级返回，避免无谓等待
        val recentAccurate = requestBestCachedLocation(
            maxAgeMs = FAST_CACHE_MAX_AGE_MS,
            maxAccuracyMeters = FAST_CACHE_MAX_ACCURACY_METERS,
        )
        val fresh = if (recentAccurate != null) {
            fromCache = true
            recentAccurate
        } else {
            try {
                requestFreshLocationConcurrently()
            } catch (e: CancellationException) {
                throw e
            } catch (_: SecurityException) {
                return LocationResult.Unavailable("未授予位置权限")
            } catch (_: Exception) {
                null
            }
        }
        val location = fresh ?: run {
            fromCache = true
            requestBestCachedLocation()
        } ?: return LocationResult.Unavailable("暂时取不到定位，请到窗边或室外再试一次")

        if (!location.longitude.isFinite() || !location.latitude.isFinite() ||
            (location.longitude == 0.0 && location.latitude == 0.0)
        ) {
            return LocationResult.Unavailable("定位坐标无效")
        }

        if (fromCache) {
            val ageMillis = System.currentTimeMillis() - location.time
            if (location.time <= 0L || ageMillis > CACHED_MAX_AGE_MS) {
                return LocationResult.Unavailable("只有过期的历史定位（超过 10 分钟），无法当作实时位置")
            }
        }

        if (location.hasAccuracy() && location.accuracy > MAX_ACCURACY_METERS) {
            val accuracyText = String.format(Locale.US, "%.0f", location.accuracy)
            return LocationResult.Unavailable("定位精度不足（约 $accuracyText 米），请到窗边或室外重试")
        }

        val (gcjLon, gcjLat) = wgs84ToGcj02(location.longitude, location.latitude)
        return LocationResult.Success(
            longitude = gcjLon,
            latitude = gcjLat,
            accuracyMeters = if (location.hasAccuracy()) location.accuracy else Float.NaN,
            timeMillis = location.time,
            fromCache = fromCache,
        )
    }

    /**
     * 并发竞速 FusedLocation、系统 GPS 与网络定位：
     * 任一通道先返回符合精度的坐标即立刻取消其余通道并返回，避免国产 ROM 无 Play 服务时白等 20 秒。
     */
    private suspend fun requestFreshLocationConcurrently(): Location? = withTimeoutOrNull(CONCURRENT_LOCATION_TIMEOUT_MS) {
        coroutineScope {
            val results = Channel<Location?>(Channel.UNLIMITED)
            val jobs = mutableListOf<Job>()

            if (fusedClient != null) {
                jobs += launch {
                    val loc = runCatching { requestFreshFusedLocation() }.getOrNull()
                    results.trySend(loc)
                }
            }

            val manager = locationManager
            if (manager != null) {
                for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
                    val enabled = runCatching { manager.isProviderEnabled(provider) }.getOrDefault(false)
                    if (!enabled) continue
                    jobs += launch {
                        val loc = runCatching { awaitSingleUpdate(manager, provider) }.getOrNull()
                        results.trySend(loc)
                    }
                }
            }

            if (jobs.isEmpty()) return@coroutineScope null

            var bestFallback: Location? = null
            var received = 0
            try {
                while (received < jobs.size) {
                    val loc = results.receive()
                    received++
                    if (loc != null && loc.longitude.isFinite() && loc.latitude.isFinite() &&
                        !(loc.longitude == 0.0 && loc.latitude == 0.0)
                    ) {
                        if (!loc.hasAccuracy() || loc.accuracy <= MAX_ACCURACY_METERS) {
                            return@coroutineScope loc
                        }
                        if (bestFallback == null || loc.accuracy < bestFallback.accuracy) {
                            bestFallback = loc
                        }
                    }
                }
                bestFallback
            } finally {
                jobs.forEach { it.cancel() }
                results.close()
            }
        }
    }

    private fun hasLocationPermission(): Boolean {
        val fineGranted = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_FINE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        val coarseGranted = ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.ACCESS_COARSE_LOCATION,
        ) == PackageManager.PERMISSION_GRANTED
        return fineGranted || coarseGranted
    }

    private suspend fun requestFreshFusedLocation(): Location? {
        val client = fusedClient ?: return null
        val cts = CancellationTokenSource()
        return try {
            withTimeoutOrNull(FUSED_LOCATION_TIMEOUT_MS) {
                awaitTask(
                    client.getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token),
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            throw e
        } catch (_: Exception) {
            // Play 服务缺失／被裁剪／接口异常：交由系统 LocationManager 兜底
            null
        } finally {
            cts.cancel()
        }
    }

    /**
     * 通过系统 LocationManager 请求一次定位（不依赖 Google Play 服务）。
     */
    private suspend fun awaitSingleUpdate(
        manager: LocationManager,
        provider: String,
    ): Location? = suspendCancellableCoroutine { cont ->
        val cancellationSignal = CancellationSignal()
        val resumed = arrayOf(false)
        val executor = ContextCompat.getMainExecutor(appContext)
        try {
            LocationManagerCompat.getCurrentLocation(
                manager,
                provider,
                cancellationSignal,
                executor,
            ) { location ->
                if (!resumed[0] && cont.isActive) {
                    resumed[0] = true
                    cont.resume(location)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (cont.isActive) cont.resume(null)
        }
        cont.invokeOnCancellation {
            runCatching { cancellationSignal.cancel() }
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun requestBestCachedLocation(
        maxAgeMs: Long = CACHED_MAX_AGE_MS,
        maxAccuracyMeters: Float = MAX_ACCURACY_METERS,
    ): Location? {
        val candidates = mutableListOf<Location>()

        val client = fusedClient
        if (client != null) {
            val cached = try {
                withTimeoutOrNull(CACHED_LOCATION_TIMEOUT_MS) { awaitTask(client.lastLocation) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            cached?.let { candidates.add(it) }
        }

        val manager = locationManager
        if (manager != null) {
            listOf(
                LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER,
                LocationManager.PASSIVE_PROVIDER,
            ).forEach { provider ->
                runCatching { manager.getLastKnownLocation(provider) }
                    .getOrNull()
                    ?.let { candidates.add(it) }
            }
        }

        val now = System.currentTimeMillis()
        return candidates
            .filter {
                it.time > 0L &&
                    now - it.time <= maxAgeMs &&
                    (!it.hasAccuracy() || it.accuracy <= maxAccuracyMeters)
            }
            .maxByOrNull { it.time }
    }

    private suspend fun <T> awaitTask(task: Task<T>): T? {
        if (task.isComplete) {
            return if (task.isSuccessful) task.result else throw (task.exception ?: RuntimeException("定位任务失败"))
        }
        return suspendCancellableCoroutine { cont ->
            task.addOnSuccessListener { result ->
                if (cont.isActive) cont.resume(result)
            }
            task.addOnFailureListener { error ->
                if (cont.isActive) cont.resumeWithException(error)
            }
            task.addOnCanceledListener {
                if (cont.isActive) cont.cancel()
            }
        }
    }

    companion object {
        private const val CONCURRENT_LOCATION_TIMEOUT_MS = 10_000L
        private const val FUSED_LOCATION_TIMEOUT_MS = 8_000L
        private const val CACHED_LOCATION_TIMEOUT_MS = 2_000L
        private const val FAST_CACHE_MAX_AGE_MS = 45_000L
        private const val FAST_CACHE_MAX_ACCURACY_METERS = 60f
        private const val CACHED_MAX_AGE_MS = 10 * 60 * 1000L
        private const val MAX_ACCURACY_METERS = 200f

        fun wgs84ToGcj02(lon: Double, lat: Double): Pair<Double, Double> =
            cn.fzu.rollcall.location.wgs84ToGcj02(lon, lat)
    }
}

// Krasovsky 1940 椭球参数（开源 GCJ-02 / eviltransform 标准常量）
private const val KRASOVSKY_A = 6378245.0
private const val KRASOVSKY_EE = 0.00669342162296594323

/**
 * 标准 WGS-84 → GCJ-02（火星坐标系 / 高德坐标系）偏移算法。
 *
 * 算法来源：基于 Krasovsky 1940 椭球参数的标准开源 GCJ-02 偏移公式（eviltransform），
 * 对中国境内粗略边界（经度 72.004–137.8347，纬度 0.8293–55.8271）以外的坐标直接返回原值。
 *
 * @return Pair(gcjLongitude, gcjLatitude)
 */
fun wgs84ToGcj02(lon: Double, lat: Double): Pair<Double, Double> {
    if (outOfChina(lon, lat)) {
        return lon to lat
    }
    var dLat = transformLat(lon - 105.0, lat - 35.0)
    var dLon = transformLon(lon - 105.0, lat - 35.0)
    val radLat = lat / 180.0 * PI
    var magic = sin(radLat)
    magic = 1.0 - KRASOVSKY_EE * magic * magic
    val sqrtMagic = sqrt(magic)
    dLat = (dLat * 180.0) / ((KRASOVSKY_A * (1.0 - KRASOVSKY_EE)) / (magic * sqrtMagic) * PI)
    dLon = (dLon * 180.0) / (KRASOVSKY_A / sqrtMagic * cos(radLat) * PI)
    return (lon + dLon) to (lat + dLat)
}

private fun outOfChina(lon: Double, lat: Double): Boolean {
    return lon < 72.004 || lon > 137.8347 || lat < 0.8293 || lat > 55.8271
}

private fun transformLat(x: Double, y: Double): Double {
    var ret = -100.0 + 2.0 * x + 3.0 * y + 0.2 * y * y + 0.1 * x * y + 0.2 * sqrt(abs(x))
    ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
    ret += (20.0 * sin(y * PI) + 40.0 * sin(y / 3.0 * PI)) * 2.0 / 3.0
    ret += (160.0 * sin(y / 12.0 * PI) + 320.0 * sin(y * PI / 30.0)) * 2.0 / 3.0
    return ret
}

private fun transformLon(x: Double, y: Double): Double {
    var ret = 300.0 + x + 2.0 * y + 0.1 * x * x + 0.1 * x * y + 0.1 * sqrt(abs(x))
    ret += (20.0 * sin(6.0 * x * PI) + 20.0 * sin(2.0 * x * PI)) * 2.0 / 3.0
    ret += (20.0 * sin(x * PI) + 40.0 * sin(x / 3.0 * PI)) * 2.0 / 3.0
    ret += (150.0 * sin(x / 12.0 * PI) + 300.0 * sin(x / 30.0 * PI)) * 2.0 / 3.0
    return ret
}
