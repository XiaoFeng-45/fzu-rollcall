package cn.fzu.rollcall.seat

/**
 * 学习中心业务异常（所有提示文案均为面向用户的安全脱敏中文，不泄露凭据或原始 HTML）。
 */
class SeatSafeException(message: String) : Exception(message)

/**
 * 学习中心 5 大手动操作类型。
 */
enum class SeatActionType(val label: String, val historyCode: String) {
    SIGNIN("签到", "SIGNIN"),
    MAKEUP("补签", "MAKEUP"),
    SIGNOUT("签退", "SIGNOUT"),
    RESERVE("预约", "RESERVE"),
    CANCEL("取消", "CANCEL"),
}

/**
 * 旗山学习中心单个座位条目（4 楼 / 5 楼）。
 */
data class SeatInfo(
    val id: String,
    val name: String,
    val floor: String,
    val available: Boolean = true,
) {
    val compositeKey: String get() = "$floor|$id"
    val displayLabel: String get() = "${floor}楼 ${name}号"
}

/**
 * 学校返回的个人预约记录条目（用于取消预约、手动补签与当前时段签到/签退匹配）。
 */
data class SeatBooking(
    val id: String,
    val date: String,
    val beginTime: String,
    val endTime: String,
    val seatName: String,
    val floor: String,
    val signOut: String = "",
) {
    val shortSummary: String get() = "${floor}楼 ${seatName}号 · $beginTime–$endTime"
}

/**
 * 按学号独立隔离的待核实事务（OneShot 写前持久化，防止网络超时后重复提交）。
 */
data class SeatPendingEntry(
    val studentId: String,
    val accountLabel: String,
    val actionCode: String,
    val summary: String,
    val bookingId: String = "",
    val startedAt: Long = System.currentTimeMillis(),
)

/**
 * 学习中心单次预览或执行结果。
 */
data class SeatOperationResult(
    val summary: String,
    val message: String,
    val historyDetail: String,
    val confirmed: Boolean = true,
)
