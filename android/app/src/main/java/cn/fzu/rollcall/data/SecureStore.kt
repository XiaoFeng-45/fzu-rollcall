package cn.fzu.rollcall.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import cn.fzu.rollcall.model.AccountConfig
import cn.fzu.rollcall.model.VacationRange
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * 本地安全存储与配置仓库。
 *
 * 性能优化：
 * - EncryptedSharedPreferences 与普通 SharedPreferences 进程级单例缓存，避免每次构造触发 Keystore I/O；
 * - 仅在真正读写敏感凭据时才懒加载加密存储，读取普通开关/窗口配置零加密开销；
 * - 进程内账号配置热缓存（写入/清除时立即同步更新），消除频繁加解密开销。
 */
class SecureStore(context: Context) {

    private val appContext: Context = context.applicationContext

    private val secretPrefs: SharedPreferences
        get() = getOrCreateSecretPrefs(appContext)

    private val normalPrefs: SharedPreferences
        get() = getOrCreateNormalPrefs(appContext)

    fun saveAccount(config: AccountConfig) {
        val id = config.id
        secretPrefs.edit()
            .putString(accountKey(id, "token"), config.token)
            .putString(accountKey(id, "username"), config.username)
            .putString(accountKey(id, "password"), config.password)
            .apply()

        normalPrefs.edit()
            .putString(accountKey(id, "display_name"), config.displayName)
            // 使用字符串保存 64 位 Double 经纬度，避免 SharedPreferences Float 精度丢失
            .putString(accountKey(id, "longitude"), config.longitude.toString())
            .putString(accountKey(id, "latitude"), config.latitude.toString())
            .putString(accountKey(id, "actual_location"), config.actualLocation)
            .putBoolean(accountKey(id, "enabled"), config.enabled)
            .apply()

        accountCache[id] = config
    }

    fun loadAccount(id: String): AccountConfig {
        accountCache[id]?.let { return it }

        val token = secretPrefs.getString(accountKey(id, "token"), "").orEmpty()
        val username = secretPrefs.getString(accountKey(id, "username"), "").orEmpty()
        val password = secretPrefs.getString(accountKey(id, "password"), "").orEmpty()

        val displayName = normalPrefs.getString(accountKey(id, "display_name"), null)
            ?.takeIf { it.isNotBlank() }
            ?: AccountConfig.defaultDisplayName(id)
        val longitude = normalPrefs.getString(accountKey(id, "longitude"), null)
            ?.toDoubleOrNull()
            ?: 0.0
        val latitude = normalPrefs.getString(accountKey(id, "latitude"), null)
            ?.toDoubleOrNull()
            ?: 0.0
        val actualLocation = normalPrefs.getString(accountKey(id, "actual_location"), "").orEmpty()
        val enabled = normalPrefs.getBoolean(
            accountKey(id, "enabled"),
            id == AccountConfig.ID_PRIMARY,
        )

        return AccountConfig(
            id = id,
            displayName = displayName,
            token = token,
            username = username,
            password = password,
            longitude = longitude,
            latitude = latitude,
            actualLocation = actualLocation,
            enabled = enabled,
        ).also { accountCache[id] = it }
    }

    fun clearAccount(id: String) {
        secretPrefs.edit()
            .remove(accountKey(id, "token"))
            .remove(accountKey(id, "username"))
            .remove(accountKey(id, "password"))
            .apply()

        normalPrefs.edit()
            .remove(accountKey(id, "display_name"))
            .remove(accountKey(id, "longitude"))
            .remove(accountKey(id, "latitude"))
            .remove(accountKey(id, "actual_location"))
            .remove(accountKey(id, "enabled"))
            .remove(accountKey(id, "added"))
            .apply()

        accountCache.remove(id)
    }

    fun isAccountAdded(id: String): Boolean =
        normalPrefs.getBoolean(accountKey(id, "added"), id == AccountConfig.ID_PRIMARY)

    fun setAccountAdded(id: String, added: Boolean) {
        normalPrefs.edit().putBoolean(accountKey(id, "added"), added).apply()
    }

    fun loadVisibleAccounts(): List<AccountConfig> =
        AccountConfig.ALL_IDS.filter { isAccountAdded(it) }.map { loadAccount(it) }

    fun getEnabledAccounts(): List<AccountConfig> {
        return AccountConfig.ALL_IDS
            .filter { isAccountAdded(it) }
            .map { loadAccount(it) }
            .filter { it.enabled }
    }

    fun getAmapApiKey(): String = normalPrefs.getString(KEY_AMAP_API_KEY, "").orEmpty()

    fun setAmapApiKey(key: String) {
        normalPrefs.edit().putString(KEY_AMAP_API_KEY, key.trim()).apply()
    }

    fun getLocalNotifyEnabled(): Boolean = normalPrefs.getBoolean(KEY_LOCAL_NOTIFY, true)

    fun setLocalNotifyEnabled(enabled: Boolean) {
        normalPrefs.edit().putBoolean(KEY_LOCAL_NOTIFY, enabled).apply()
    }

    fun saveVacation(ranges: List<VacationRange>) {
        val array = JSONArray()
        for (range in ranges) {
            val item = JSONObject().apply {
                put("name", range.name)
                put("start", range.start)
                put("end", range.end)
            }
            array.put(item)
        }
        normalPrefs.edit()
            .putString(KEY_VACATION_RANGES, array.toString())
            .apply()
    }

    fun loadVacation(): List<VacationRange> {
        val raw = normalPrefs.getString(KEY_VACATION_RANGES, null) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    add(
                        VacationRange(
                            name = obj.optNonNullString("name").orEmpty(),
                            start = obj.optNonNullString("start").orEmpty(),
                            end = obj.optNonNullString("end").orEmpty(),
                        ),
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun getVacationNotify(): Boolean = normalPrefs.getBoolean(KEY_VACATION_NOTIFY, false)

    fun setVacationNotify(enabled: Boolean) {
        normalPrefs.edit().putBoolean(KEY_VACATION_NOTIFY, enabled).apply()
    }

    fun getAutoSign(): Boolean = normalPrefs.getBoolean(KEY_AUTO_SIGN, true)

    fun setAutoSign(enabled: Boolean) {
        normalPrefs.edit().putBoolean(KEY_AUTO_SIGN, enabled).apply()
    }

    fun saveWindowSettings(settings: WindowSettings) {
        normalPrefs.edit()
            .putString(KEY_WINDOW_START, settings.startTime.trim())
            .putString(KEY_WINDOW_END, settings.endTime.trim())
            .putInt(KEY_WINDOW_RETRY_INTERVAL, settings.retryIntervalMinutes)
            .apply()
    }

    fun loadWindowSettings(): WindowSettings {
        val loaded = WindowSettings(
            startTime = normalPrefs.getString(KEY_WINDOW_START, WindowSettings.DEFAULT_START_TIME)
                ?: WindowSettings.DEFAULT_START_TIME,
            endTime = normalPrefs.getString(KEY_WINDOW_END, WindowSettings.DEFAULT_END_TIME)
                ?: WindowSettings.DEFAULT_END_TIME,
            retryIntervalMinutes = normalPrefs.getInt(
                KEY_WINDOW_RETRY_INTERVAL,
                WindowSettings.DEFAULT_RETRY_INTERVAL_MINUTES,
            ),
        )
        return if (validateWindowSettings(loaded).isEmpty()) loaded else WindowSettings()
    }

    private fun accountKey(id: String, field: String): String = "account_${id}_$field"

    private fun JSONObject.optNonNullString(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return opt(key)?.toString()
    }

    companion object {
        private const val SECRET_PREFS_NAME = "rollcall_secret_prefs"
        private const val NORMAL_PREFS_NAME = "rollcall_settings_prefs"

        private const val KEY_VACATION_RANGES = "vacation_skip_ranges"
        private const val KEY_VACATION_NOTIFY = "vacation_notify"
        private const val KEY_AUTO_SIGN = "auto_sign_enabled"
        private const val KEY_WINDOW_START = "window_start_time"
        private const val KEY_WINDOW_END = "window_end_time"
        private const val KEY_WINDOW_RETRY_INTERVAL = "window_retry_interval_minutes"
        private const val KEY_AMAP_API_KEY = "amap_api_key"
        private const val KEY_LOCAL_NOTIFY = "local_notify_enabled"

        // 进程级单实例缓存，避免跨组件重复创建 EncryptedSharedPreferences 造成主线程开销
        @Volatile
        private var cachedSecretPrefs: SharedPreferences? = null

        @Volatile
        private var cachedNormalPrefs: SharedPreferences? = null

        private val secretLock = Any()
        private val accountCache = ConcurrentHashMap<String, AccountConfig>()

        private fun getOrCreateNormalPrefs(context: Context): SharedPreferences {
            return cachedNormalPrefs ?: context.applicationContext
                .getSharedPreferences(NORMAL_PREFS_NAME, Context.MODE_PRIVATE)
                .also { cachedNormalPrefs = it }
        }

        private fun getOrCreateSecretPrefs(context: Context): SharedPreferences {
            cachedSecretPrefs?.let { return it }
            return synchronized(secretLock) {
                cachedSecretPrefs ?: run {
                    val appCtx = context.applicationContext
                    val masterKey = MasterKey.Builder(appCtx)
                        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                        .build()
                    val created = EncryptedSharedPreferences.create(
                        appCtx,
                        SECRET_PREFS_NAME,
                        masterKey,
                        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
                    )
                    cachedSecretPrefs = created
                    created
                }
            }
        }
    }
}
