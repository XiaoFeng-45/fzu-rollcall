package cn.fzu.rollcall.data

import cn.fzu.rollcall.model.AccountConfig
import cn.fzu.rollcall.model.VacationRange
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeParseException

/**
 * 全局配置校验与北京时间（Asia/Shanghai）辅助工具。
 *
 * 负责登录凭据、签到坐标、假期区间的合法性校验，以及统一的北京时间与日期计算。
 */
object AppConfig {

    val ZONE_BEIJING: ZoneId = ZoneId.of("Asia/Shanghai")

    /**
     * 获取当前北京时间（Asia/Shanghai）。
     */
    fun beijingNow(): ZonedDateTime = ZonedDateTime.now(ZONE_BEIJING)

    /**
     * 将毫秒时间戳转为北京时间；若传入 null 或非正数，则回退为当前北京时间。
     */
    fun beijingNow(timestampMs: Long?): ZonedDateTime {
        if (timestampMs != null && timestampMs > 0L) {
            return Instant.ofEpochMilli(timestampMs).atZone(ZONE_BEIJING)
        }
        return beijingNow()
    }

    /**
     * 按北京时间（Asia/Shanghai）获取当日日期。
     */
    fun beijingToday(): LocalDate = LocalDate.now(ZONE_BEIJING)

    /**
     * 只校验登录凭据（账号卡片「保存账号」用；位置在位置设置里单独保存与校验）。
     */
    fun validateCredentials(config: AccountConfig): List<String> {
        val errors = mutableListOf<String>()
        val hasToken = config.token.isNotBlank()
        val hasCredentials = config.username.isNotBlank() && config.password.isNotBlank()
        if (!hasToken && !hasCredentials) {
            errors += "请填写学号与密码，或填写 Token。"
        }
        if (config.username.isNotBlank() && config.password.isBlank()) {
            errors += "请同时填写密码。"
        }
        return errors
    }

    /**
     * 校验签到位置配置：经纬度必须落在合法范围，地址文案不能为空（提交签到时会原样上报）。
     */
    fun validateReferenceLocation(
        longitude: Double,
        latitude: Double,
        actualLocation: String,
    ): List<String> {
        val errors = mutableListOf<String>()
        if (!longitude.isFinite() || longitude !in -180.0..180.0) {
            errors += "请输入有效的经度。"
        }
        if (!latitude.isFinite() || latitude !in -90.0..90.0) {
            errors += "请输入有效的纬度。"
        }
        if (actualLocation.isBlank()) {
            errors += "请填写打卡地址。"
        }
        return errors
    }

    /**
     * 校验单个账号的登录凭据与签到位置是否完整合法，返回错误文案列表（空列表表示通过）。
     */
    fun validateAccount(config: AccountConfig): List<String> {
        val errors = mutableListOf<String>()

        val hasToken = config.token.isNotBlank()
        val hasCredentials = config.username.isNotBlank() && config.password.isNotBlank()
        if (!hasToken && !hasCredentials) {
            errors += "请填写学号与密码，或填写 Token。"
        }

        if (!config.longitude.isFinite() || config.longitude !in -180.0..180.0) {
            errors += "请输入有效的经度。"
        }
        if (!config.latitude.isFinite() || config.latitude !in -90.0..90.0) {
            errors += "请输入有效的纬度。"
        }
        if (config.actualLocation.isBlank()) {
            errors += "请填写打卡地址。"
        }

        return errors
    }

    /**
     * 校验离校假期区间列表的日期格式（YYYY-MM-DD）及起止顺序合法性。
     */
    fun validateVacationRanges(ranges: List<VacationRange>): List<String> {
        val errors = mutableListOf<String>()
        ranges.forEachIndexed { index, range ->
            val start = parseIsoDateOrNull(range.start)
            val end = parseIsoDateOrNull(range.end)
            if (start == null || end == null) {
                errors += "第 ${index + 1} 个跳过区间需填写 start/end，格式 YYYY-MM-DD。"
            } else if (start.isAfter(end)) {
                errors += "第 ${index + 1} 个跳过区间的开始日期晚于结束日期。"
            }
        }
        return errors
    }

    /**
     * 判断指定北京时间日期是否落在任一离校跳过区间 [start, end] 内；格式异常的区间会被忽略。
     */
    fun matchedVacationRange(
        ranges: List<VacationRange>,
        today: LocalDate = beijingToday(),
    ): VacationRange? {
        for (range in ranges) {
            val start = parseIsoDateOrNull(range.start) ?: continue
            val end = parseIsoDateOrNull(range.end) ?: continue
            if (!today.isBefore(start) && !today.isAfter(end)) {
                return range
            }
        }
        return null
    }

    private fun parseIsoDateOrNull(raw: String): LocalDate? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        return try {
            LocalDate.parse(text)
        } catch (_: DateTimeParseException) {
            null
        }
    }
}

// 顶层便捷转发函数，简化跨模块调用

fun beijingNow(): ZonedDateTime = AppConfig.beijingNow()

fun beijingToday(): LocalDate = AppConfig.beijingToday()

fun validateAccount(config: AccountConfig): List<String> = AppConfig.validateAccount(config)

fun matchedVacationRange(
    ranges: List<VacationRange>,
    today: LocalDate = beijingToday(),
): VacationRange? = AppConfig.matchedVacationRange(ranges, today)
