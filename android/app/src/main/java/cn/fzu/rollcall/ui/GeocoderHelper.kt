package cn.fzu.rollcall.ui

import android.content.Context
import android.location.Address
import android.location.Geocoder
import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

/**
 * 调用系统 Geocoder 将经纬度反查为可读地址文案；查不到或设备不支持时返回空字符串，由用户手动填写。
 */
suspend fun reverseGeocodeAddress(
    context: Context,
    latitude: Double,
    longitude: Double,
): String {
    if (!latitude.isFinite() || !longitude.isFinite()) return ""
    if (!Geocoder.isPresent()) return ""
    val geocoder = Geocoder(context.applicationContext, Locale.CHINA)

    return withTimeoutOrNull(4_000L) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                suspendCancellableCoroutine { cont ->
                    geocoder.getFromLocation(
                        latitude,
                        longitude,
                        1,
                        object : Geocoder.GeocodeListener {
                            override fun onGeocode(addresses: MutableList<Address>) {
                                if (cont.isActive) {
                                    cont.resume(formatAddress(addresses.firstOrNull()))
                                }
                            }

                            override fun onError(errorMessage: String?) {
                                if (cont.isActive) {
                                    cont.resume("")
                                }
                            }
                        },
                    )
                }
            } else {
                withContext(Dispatchers.IO) {
                    @Suppress("DEPRECATION")
                    val list = geocoder.getFromLocation(latitude, longitude, 1)
                    formatAddress(list?.firstOrNull())
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            ""
        }
    }.orEmpty()
}

private fun formatAddress(address: Address?): String {
    if (address == null) return ""
    val line = address.getAddressLine(0)?.trim().orEmpty()
    if (line.isNotEmpty()) return line

    val parts = listOfNotNull(
        address.adminArea,
        address.locality,
        address.subLocality,
        address.thoroughfare,
        address.featureName,
    ).map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
    return parts.joinToString("")
}
