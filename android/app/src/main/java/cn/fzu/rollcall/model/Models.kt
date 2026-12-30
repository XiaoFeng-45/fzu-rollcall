package cn.fzu.rollcall.model

/**
 * 单个账号配置模型（晚点名与学习中心共用）。
 *
 * 分组规则：
 * - 共分 A 组（默认「第一组」）与 B 组（默认「第二组」），每组最多 7 个账号（共 14 个）；
 * - 仅每组的第 1 个主账号（ID_PRIMARY / ID_GROUP_B_PRIMARY）允许参与晚点名自动/手动签到；
 * - 组内其余成员账号（第 2–7 号）仅用于学习中心座位操作，但同样共用加密存储与 15 天短信信任态。
 */
data class AccountConfig(
    val id: String,
    val displayName: String,
    val token: String = "",
    val username: String = "",
    val password: String = "",
    val longitude: Double = 0.0,
    val latitude: Double = 0.0,
    val actualLocation: String = "",
    val enabled: Boolean = true,
) {
    val groupId: String get() = groupOf(id)
    val isGroupPrimary: Boolean get() = isPrimaryId(id)

    companion object {
        const val GROUP_A = "A"
        const val GROUP_B = "B"
        const val MAX_ACCOUNTS_PER_GROUP = 7

        // A 组 7 个槽位（保留旧版 primary/secondary/tertiary ID 以 100% 兼容覆盖升级）
        const val ID_PRIMARY = "primary"
        const val ID_SECONDARY = "secondary"
        const val ID_TERTIARY = "tertiary"
        const val ID_A4 = "a_4"
        const val ID_A5 = "a_5"
        const val ID_A6 = "a_6"
        const val ID_A7 = "a_7"

        // B 组 7 个槽位
        const val ID_GROUP_B_PRIMARY = "b_1"
        const val ID_B2 = "b_2"
        const val ID_B3 = "b_3"
        const val ID_B4 = "b_4"
        const val ID_B5 = "b_5"
        const val ID_B6 = "b_6"
        const val ID_B7 = "b_7"

        val GROUP_A_IDS: List<String> = listOf(
            ID_PRIMARY, ID_SECONDARY, ID_TERTIARY, ID_A4, ID_A5, ID_A6, ID_A7,
        )
        val GROUP_B_IDS: List<String> = listOf(
            ID_GROUP_B_PRIMARY, ID_B2, ID_B3, ID_B4, ID_B5, ID_B6, ID_B7,
        )

        /** 仅每组主账号允许参与晚点名签到。 */
        val ROLLCALL_PRIMARY_IDS: List<String> = listOf(ID_PRIMARY, ID_GROUP_B_PRIMARY)

        val ALL_IDS: List<String> = GROUP_A_IDS + GROUP_B_IDS

        /** 可自由添加与移除的成员槽位（每组主账号常驻不可移除）。 */
        val ADDABLE_IDS: List<String> = GROUP_A_IDS.drop(1) + GROUP_B_IDS.drop(1)

        const val MAX_ACCOUNTS: Int = MAX_ACCOUNTS_PER_GROUP * 2

        fun idsForGroup(groupId: String): List<String> =
            if (groupId == GROUP_B) GROUP_B_IDS else GROUP_A_IDS

        fun addableIdsForGroup(groupId: String): List<String> =
            idsForGroup(groupId).drop(1)

        fun primaryIdForGroup(groupId: String): String =
            if (groupId == GROUP_B) ID_GROUP_B_PRIMARY else ID_PRIMARY

        fun groupOf(id: String): String =
            if (id in GROUP_B_IDS) GROUP_B else GROUP_A

        fun isPrimaryId(id: String): Boolean = id in ROLLCALL_PRIMARY_IDS

        fun defaultGroupName(groupId: String): String =
            if (groupId == GROUP_B) "第二组" else "第一组"

        fun defaultDisplayName(id: String): String = when (id) {
            ID_PRIMARY -> "主账号"
            ID_SECONDARY -> "成员 2"
            ID_TERTIARY -> "成员 3"
            ID_A4 -> "成员 4"
            ID_A5 -> "成员 5"
            ID_A6 -> "成员 6"
            ID_A7 -> "成员 7"
            ID_GROUP_B_PRIMARY -> "主账号"
            ID_B2 -> "成员 2"
            ID_B3 -> "成员 3"
            ID_B4 -> "成员 4"
            ID_B5 -> "成员 5"
            ID_B6 -> "成员 6"
            ID_B7 -> "成员 7"
            else -> id
        }
    }
}

/**
 * 离校假期跳过区间（按北京时间闭区间匹配，日期格式 yyyy-MM-dd）。
 */
data class VacationRange(
    val name: String,
    val start: String,
    val end: String,
)

/**
 * 本地持久化晚点名签到结果记录（仅存摘要结果，绝不存 token、密码或完整接口响应）。
 */
data class CheckinRecord(
    val id: Long = 0,
    val date: String,
    val accountId: String,
    val state: String,
    val message: String,
    val createdAt: Long,
) {
    companion object {
        const val STATE_SUCCESS = "SUCCESS"
        const val STATE_PROCESSING = "PROCESSING"
        const val STATE_FAILED = "FAILED"
        const val STATE_SKIPPED = "SKIPPED"
        const val STATE_VACATION = "VACATION"
    }
}

/**
 * 本地持久化学习中心座位操作记录（仅保留最近 7 个北京自然日，按日期+账号低密度聚合展示）。
 */
data class SeatHistoryRecord(
    val id: Long = 0,
    val date: String,
    val accountId: String,
    val accountLabel: String,
    val actionType: String,
    val success: Boolean,
    val detail: String,
    val createdAt: Long,
) {
    companion object {
        const val ACTION_RESERVE = "RESERVE"
        const val ACTION_SIGNIN = "SIGNIN"
        const val ACTION_MAKEUP = "MAKEUP"
        const val ACTION_SIGNOUT = "SIGNOUT"
        const val ACTION_CANCEL = "CANCEL"

        fun actionLabel(type: String): String = when (type) {
            ACTION_RESERVE -> "预约"
            ACTION_SIGNIN -> "签到"
            ACTION_MAKEUP -> "补签"
            ACTION_SIGNOUT -> "签退"
            ACTION_CANCEL -> "取消"
            else -> type
        }
    }
}

/**
 * 今日晚点名任务查询结果：包含是否需要打卡、当前服务端状态、跳过原因与原始初始化数据。
 */
data class TodayStatus(
    val needCheckin: Boolean,
    val state: String?,
    val skipReason: String,
    val initData: Map<String, Any?>,
)

/**
 * 加密持久化保存的学校 SSO 信任设备 Cookie（仅限 sso.fzu.edu.cn 域，用于晚点名与学习中心共同减少短信风控）。
 */
data class PersistedSsoCookie(
    val name: String,
    val value: String,
    val domain: String,
    val path: String = "/",
    val expiresAt: Long = Long.MAX_VALUE,
    val secure: Boolean = true,
    val httpOnly: Boolean = false,
)
