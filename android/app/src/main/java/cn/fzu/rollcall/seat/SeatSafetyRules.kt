package cn.fzu.rollcall.seat

import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * 学习中心座位预约与事务安全规则（纯 Kotlin 逻辑，零外部状态依赖）。
 *
 * 严格保留：
 * - 预约时段：08:00–22:30，半小时步进，单次最长 4.5 小时（270 分钟）；
 * - 预约日期：北京时间今天至 6 天后；
 * - 优先级选座：仅当学校实时返回的座位 ID 与名称完全一致时才允许选中；
 * - OneShot：写前持久化待核实状态，仅发一次 POST，只读复查最多 3 次，绝不自动重发写请求。
 */
object SeatSafetyRules {

    const val OPEN_MINUTES = 8 * 60
    const val CLOSE_MINUTES = 22 * 60 + 30
    const val STEP_MINUTES = 30
    const val MAX_RESERVE_MINUTES = 270
    const val MAX_SAVED_SEATS = 1000
    const val BOOKING_ADVANCE_DAYS = 6L

    private val HHMM_REGEX = Regex("""^\d{2}:\d{2}$""")
    private val IDENTIFIER_REGEX = Regex("""^[A-Za-z0-9_-]{1,64}$""")
    private val SIGN_OUT_TS_REGEX = Regex(
        """^\d{4}-\d{2}-\d{2}[ T]\d{2}:\d{2}(?::\d{2}(?:\.\d{1,9})?)?(?:Z|[+-]\d{2}:?\d{2})?$""",
    )
    private val TZ_NO_COLON_REGEX = Regex(""".*[+-]\d{4}$""")

    /** 生成 08:00–22:30 全部半小时刻度（共 30 个时刻点）。 */
    val ALL_HALF_HOUR_SLOTS: List<String> = buildList {
        var m = OPEN_MINUTES
        while (m <= CLOSE_MINUTES) {
            add("%02d:%02d".format(m / 60, m % 60))
            m += STEP_MINUTES
        }
    }

    fun validIdentifier(s: String?): Boolean = !s.isNullOrEmpty() && IDENTIFIER_REGEX.matches(s)

    fun parseHalfHourMinutes(hhmm: String?): Int {
        if (hhmm == null || !HHMM_REGEX.matches(hhmm)) return -1
        val hour = hhmm.substring(0, 2).toInt()
        val minute = hhmm.substring(3, 5).toInt()
        if (hour !in 0..23 || (minute != 0 && minute != 30)) return -1
        return hour * 60 + minute
    }

    fun validTimeRange(begin: String?, end: String?): Boolean {
        val b = parseHalfHourMinutes(begin)
        val e = parseHalfHourMinutes(end)
        return b >= OPEN_MINUTES && e <= CLOSE_MINUTES && e > b && (e - b) <= MAX_RESERVE_MINUTES
    }

    /** 根据开始时刻返回所有合法的结束时刻（半小时步进，最长 4.5 小时，不超过 22:30）。 */
    fun validEndSlotsFor(begin: String): List<String> {
        val b = parseHalfHourMinutes(begin)
        if (b < OPEN_MINUTES) return emptyList()
        return ALL_HALF_HOUR_SLOTS.filter { slot ->
            val e = parseHalfHourMinutes(slot)
            e > b && (e - b) <= MAX_RESERVE_MINUTES
        }
    }

    fun isSignedValue(sign: Any?): Boolean = when (sign) {
        is Boolean -> sign
        is Number -> sign.toLong() == 1L
        is String -> sign == "1" || sign.equals("true", ignoreCase = true)
        else -> false
    }

    fun classifyWriteCode(code: String?): String = when (code) {
        "0" -> "accepted"
        "1001", "-1", "401", "403" -> "rejected"
        else -> "unknown"
    }

    fun knownBookingStatus(status: String?): Boolean =
        status in setOf("0", "1", "2", "3", "4", "5")

    fun validSpaceStatus(status: Any?): Boolean =
        status is Int || status is Long || status is Short || status is Byte

    fun validateSeat(seat: SeatInfo?) {
        if (seat == null ||
            !validIdentifier(seat.id) ||
            (seat.floor != "4" && seat.floor != "5") ||
            seat.name.isBlank() ||
            seat.name != seat.name.trim() ||
            seat.name.length > 64 ||
            '|' in seat.name ||
            seat.name.any { it.isISOControl() }
        ) {
            throw SeatSafeException("座位信息不完整或格式异常，请重新查询。")
        }
    }

    fun checkoutConfirmed(
        beforeId: String,
        beforeDate: String,
        beforeBegin: String,
        beforeFloor: String,
        beforeName: String,
        beforeSpace: String,
        afterId: String,
        afterDate: String,
        afterBegin: String,
        afterFloor: String,
        afterName: String,
        afterSpace: String,
        status: String,
        signOut: String?,
    ): Boolean {
        if (beforeId != afterId ||
            beforeDate != afterDate ||
            beforeBegin != afterBegin ||
            beforeFloor != afterFloor ||
            beforeName != afterName ||
            beforeSpace != afterSpace
        ) {
            return false
        }
        if (status == "4") return true
        if (signOut == null || !SIGN_OUT_TS_REGEX.matches(signOut)) return false
        return try {
            var ts = signOut.replace(' ', 'T')
            if (TZ_NO_COLON_REGEX.matches(ts)) {
                ts = ts.substring(0, ts.length - 2) + ":" + ts.substring(ts.length - 2)
            }
            val parsedDate = if ('Z' in ts || ts.lastIndexOf('+') > 10 || ts.lastIndexOf('-') > 10) {
                LocalDate.from(DateTimeFormatter.ISO_DATE_TIME.parse(ts))
            } else {
                LocalDate.from(DateTimeFormatter.ISO_LOCAL_DATE_TIME.parse(ts))
            }
            beforeDate == parsedDate.toString()
        } catch (_: RuntimeException) {
            false
        }
    }

    /**
     * 按优先级依次查询实时楼层空位，严格校验座位 ID 与名称未发生变化，返回首个可用座位。
     */
    fun resolvePrioritySeat(
        priority: List<SeatInfo>,
        floorReader: (String) -> List<SeatInfo>,
    ): SeatInfo? {
        val floors = HashMap<String, List<SeatInfo>>()
        for (expected in priority) {
            val live = floors.getOrPut(expected.floor) { floorReader(expected.floor) }
            var match: SeatInfo? = null
            for (row in live) {
                if (expected.floor == row.floor && expected.id == row.id) {
                    if (match != null) throw SeatSafeException("学校座位数据重复，请重新核实。")
                    match = row
                }
            }
            if (match == null || expected.name != match.name) {
                throw SeatSafeException("优先级中的座位编号或名称已变化，请重新查询并设置。")
            }
            if (match.available) return match
        }
        return null
    }

    /**
     * 写前持久化待核实状态 + 仅执行一次网络写入 + 最多 3 次无害只读复查（间隔 1 秒）。
     */
    fun runOneShot(
        persist: () -> Unit,
        send: () -> Unit,
        confirm: () -> Boolean,
        finish: () -> Unit,
        waitBeforeRead: () -> Unit = { Thread.sleep(1000L) },
    ): Boolean {
        persist()
        try {
            send()
        } catch (_: Exception) {
            // 即使超时或断网，请求也可能已被学校受理，绝不重发，转入只读复查
        }
        for (attempt in 0 until 3) {
            if (attempt > 0) {
                try {
                    waitBeforeRead()
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return false
                }
            }
            val confirmed = try {
                confirm()
            } catch (_: Exception) {
                false
            }
            if (confirmed) {
                finish()
                return true
            }
        }
        return false
    }
}
