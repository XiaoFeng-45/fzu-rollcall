package cn.fzu.rollcall.model

/**
 * 单个签到账号配置模型，支持最多 3 个账号独立存储凭据、位置与启用状态。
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
    companion object {
        const val ID_PRIMARY = "primary"
        const val ID_SECONDARY = "secondary"
        const val ID_TERTIARY = "tertiary"

        val ALL_IDS: List<String> = listOf(ID_PRIMARY, ID_SECONDARY, ID_TERTIARY)

        /** 可通过「添加账号」按钮追加的账号（主账号始终存在，不可移除）。 */
        val ADDABLE_IDS: List<String> = listOf(ID_SECONDARY, ID_TERTIARY)

        const val MAX_ACCOUNTS: Int = 3

        fun defaultDisplayName(id: String): String = when (id) {
            ID_PRIMARY -> "主账号"
            ID_SECONDARY -> "账号 2"
            ID_TERTIARY -> "账号 3"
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
 * 本地持久化签到结果记录（仅存摘要结果，绝不存 token、密码或完整接口响应）。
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
 * 今日晚点名任务查询结果：包含是否需要打卡、当前服务端状态、跳过原因与原始初始化数据。
 */
data class TodayStatus(
    val needCheckin: Boolean,
    val state: String?,
    val skipReason: String,
    val initData: Map<String, Any?>,
)

/**
 * 加密持久化保存的学校 SSO 信任设备 Cookie（仅限 sso.fzu.edu.cn 域，用于减少重复短信风控）。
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
