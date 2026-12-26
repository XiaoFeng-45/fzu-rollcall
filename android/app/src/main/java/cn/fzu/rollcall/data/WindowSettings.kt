package cn.fzu.rollcall.data

import android.content.Context
import java.time.LocalTime

/**
 * 自动签到时间窗口与检查间隔配置。
 *
 * @property startTime 窗口开始时间，HH:mm 格式，默认 "21:35"
 * @property endTime 窗口结束时间，HH:mm 格式，默认 "23:59"
 * @property retryIntervalMinutes 重试间隔（分钟），范围 1–60，默认 5
 */
data class WindowSettings(
    val startTime: String = DEFAULT_START_TIME,
    val endTime: String = DEFAULT_END_TIME,
    val retryIntervalMinutes: Int = DEFAULT_RETRY_INTERVAL_MINUTES,
) {
    companion object {
        const val DEFAULT_START_TIME = "21:35"
        const val DEFAULT_END_TIME = "23:59"
        const val DEFAULT_RETRY_INTERVAL_MINUTES = 5
    }
}

private val WINDOW_TIME_REGEX = Regex("""^([01]\d|2[0-3]):([0-5]\d)$""")

internal fun parseWindowTimeOrNull(raw: String): LocalTime? {
    val match = WINDOW_TIME_REGEX.matchEntire(raw.trim()) ?: return null
    val hour = match.groupValues[1].toInt()
    val minute = match.groupValues[2].toInt()
    return LocalTime.of(hour, minute)
}

/**
 * 校验签到窗口配置：时间格式必须为 HH:mm、开始时间 < 结束时间、重试间隔在 1–60 分钟内。
 */
fun validateWindowSettings(s: WindowSettings): List<String> {
    val errors = mutableListOf<String>()
    val start = parseWindowTimeOrNull(s.startTime)
    val end = parseWindowTimeOrNull(s.endTime)
    if (start == null) {
        errors += "窗口开始时间格式无效，请使用 HH:mm（如 21:35）。"
    }
    if (end == null) {
        errors += "窗口结束时间格式无效，请使用 HH:mm（如 23:59）。"
    }
    if (start != null && end != null && !start.isBefore(end)) {
        errors += "窗口开始时间必须早于结束时间。"
    }
    if (s.retryIntervalMinutes !in 1..60) {
        errors += "重试间隔必须在 1 到 60 分钟之间。"
    }
    return errors
}

/**
 * 计算当天全部精确闹钟调度时间点（北京时间）。
 *
 * 首轮触发设在窗口开始后 +2 分钟（错开整点接口高峰），随后按 retryIntervalMinutes 递增，
 * 最后一个调度点不超过窗口结束前 2 分钟。
 * 例如默认配置 (21:35 / 23:59 / 5) 生成 21:37, 21:42, 21:47, ..., 23:57 共 29 个触发点。
 */
fun computeSlots(s: WindowSettings): List<LocalTime> {
    if (validateWindowSettings(s).isNotEmpty()) return emptyList()
    val start = parseWindowTimeOrNull(s.startTime) ?: return emptyList()
    val end = parseWindowTimeOrNull(s.endTime) ?: return emptyList()

    val firstMinute = start.hour * 60 + start.minute + 2
    val lastLimitMinute = end.hour * 60 + end.minute - 2
    if (firstMinute > lastLimitMinute) return emptyList()

    val slots = mutableListOf<LocalTime>()
    var currentMinute = firstMinute
    while (currentMinute <= lastLimitMinute) {
        slots += LocalTime.of(currentMinute / 60, currentMinute % 60)
        currentMinute += s.retryIntervalMinutes
    }
    return slots
}

/**
 * 从普通 SharedPreferences 读取签到窗口配置；若格式异常则回退默认配置。
 */
fun loadWindowSettings(context: Context): WindowSettings =
    SecureStore(context).loadWindowSettings()

/**
 * 将签到窗口配置写入普通 SharedPreferences。
 */
fun saveWindowSettings(context: Context, settings: WindowSettings) {
    SecureStore(context).saveWindowSettings(settings)
}
