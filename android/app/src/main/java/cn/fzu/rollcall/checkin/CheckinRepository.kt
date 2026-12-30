package cn.fzu.rollcall.checkin

import android.content.Context
import android.util.Log
import cn.fzu.rollcall.data.AppConfig
import cn.fzu.rollcall.data.HistoryStore
import cn.fzu.rollcall.data.SecureStore
import cn.fzu.rollcall.data.parseWindowTimeOrNull
import cn.fzu.rollcall.model.AccountConfig
import cn.fzu.rollcall.model.CheckinRecord
import cn.fzu.rollcall.model.PersistedSsoCookie
import cn.fzu.rollcall.model.SeatHistoryRecord
import cn.fzu.rollcall.model.TodayStatus
import cn.fzu.rollcall.model.VacationRange
import cn.fzu.rollcall.network.AttnClient
import cn.fzu.rollcall.network.AuthenticationError
import cn.fzu.rollcall.network.CheckinAlreadyDoneException
import cn.fzu.rollcall.network.CheckinFailedException
import cn.fzu.rollcall.network.CheckinSkippedException
import cn.fzu.rollcall.network.InteractiveAuthRequiredException
import cn.fzu.rollcall.network.NeedManualCheckException
import cn.fzu.rollcall.network.SsoLogin
import cn.fzu.rollcall.network.doCheckin
import cn.fzu.rollcall.network.queryTodayTask
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.ProtocolException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.Duration
import java.time.LocalTime
import java.util.concurrent.ConcurrentHashMap
import javax.net.ssl.SSLException

/**
 * 晚点名签到编排结果。
 */
sealed class CheckinOutcome {
    data class Success(val message: String) : CheckinOutcome()
    data object AlreadyDone : CheckinOutcome()
    data class Skipped(val reason: String) : CheckinOutcome()
    data class VacationSkipped(val rangeName: String) : CheckinOutcome()
    data object LocationOutOfRange : CheckinOutcome()
    data class AuthRequired(val message: String, val maskedPhone: String = "") : CheckinOutcome()
    data class NeedManualCheck(val message: String) : CheckinOutcome()
    data class Failed(val message: String) : CheckinOutcome()
}

/**
 * 晚点名核心业务编排仓库：串联假期判断、时间窗口校验、认证登录、打卡提交与状态复查。
 *
 * 安全与幂等约束：
 * - 离校假期最先判断：命中时不登录、不等待、不请求定位；
 * - 会话 token 仅驻留进程内存，绝不写回持久化存储或日志；
 * - 打卡提交后最多只复查 3 次状态（间隔 2 秒），绝不重复发送 clockIn；
 * - 每次执行结束均写入本地 Room 签到历史（仅摘要，不含敏感信息）。
 */
class CheckinRepository(
    context: Context,
    private val secureStore: SecureStore = SecureStore(context),
    private val historyStore: HistoryStore = HistoryStore(context),
) {

    fun checkVacationToday(): VacationRange? {
        return AppConfig.matchedVacationRange(secureStore.loadVacation())
    }

    fun observeHistory(accountId: String? = null): Flow<List<CheckinRecord>> {
        return if (accountId == null) {
            historyStore.observeAllByDateDesc()
        } else {
            historyStore.observeByAccount(accountId)
        }
    }

    fun observeSeatHistory(): Flow<List<SeatHistoryRecord>> =
        historyStore.observeSeatRecordsByDateDesc()

    suspend fun recordSeatHistory(record: SeatHistoryRecord) {
        historyStore.insertSeatRecord(record)
    }

    suspend fun clearSeatHistory() {
        historyStore.clearSeatRecords()
    }

    suspend fun clearHistory() {
        historyStore.clearAll()
    }

    suspend fun pruneExpiredHistory() {
        historyStore.pruneExpiredRecords()
    }

    suspend fun getTodayConfirmedRecord(accountId: String): CheckinRecord? {
        val today = AppConfig.beijingToday().toString()
        return historyStore.getByAccount(accountId).firstOrNull { record ->
            record.date == today &&
                (record.state == CheckinRecord.STATE_SUCCESS ||
                    record.state == CheckinRecord.STATE_PROCESSING)
        }
    }

    /** 若今日本地最新记录仍停留在「处理中」，且学校接口已确认完成，则同步补写一条已签到记录。 */
    suspend fun syncConfirmedStatusIfProcessing(accountId: String, observedState: String?) {
        if (observedState != CheckinRecord.STATE_SUCCESS) return
        val today = AppConfig.beijingToday().toString()
        val latestToday = historyStore.getByAccount(accountId).firstOrNull { it.date == today }
        if (latestToday?.state == CheckinRecord.STATE_PROCESSING) {
            saveHistory(accountId, CheckinOutcome.Success("学校已确认签到成功。"), CheckinRecord.STATE_SUCCESS, "学校已确认签到成功。")
        }
    }

    suspend fun hasTodayVacationSkipRecord(accountId: String): Boolean {
        val today = AppConfig.beijingToday().toString()
        return historyStore.getByAccount(accountId).any { record ->
            record.date == today &&
                record.state == CheckinRecord.STATE_SKIPPED &&
                record.message.startsWith(VACATION_MESSAGE_PREFIX)
        }
    }

    suspend fun recordVacationSkipped(accountId: String, range: VacationRange): CheckinOutcome.VacationSkipped {
        val rangeName = formatRangeName(range)
        val outcome = CheckinOutcome.VacationSkipped(rangeName)
        saveHistory(accountId, outcome, null, "$VACATION_MESSAGE_PREFIX$rangeName")
        return outcome
    }

    suspend fun recordLocationUnavailable(accountId: String, reason: String) {
        val msg = "定位失败：$reason，请在 App 核实"
        saveHistory(accountId, CheckinOutcome.Failed(msg), null, msg)
    }

    /**
     * 仅登录并查询今日学校晚点名状态，不提交签到。
     */
    suspend fun queryStatusOnly(account: AccountConfig): TodayStatus {
        return try {
            val (_, status) = queryWithLogin(account)
            status
        } catch (e: CancellationException) {
            throw e
        } catch (e: InteractiveAuthRequiredException) {
            throw e
        } catch (e: AuthenticationError) {
            throw AuthenticationError(e.message ?: "认证失败，请更新 token 或配置学号密码。")
        } catch (e: Exception) {
            throw RuntimeException(safeError(e, account))
        }
    }

    /**
     * 执行晚点名全流程：假期判断 → 窗口等待与校验 → 登录查状态 → 围栏校验与提交 → 最多 3 次只查不重发 → 写入历史。
     * 注意：location 参数取自「位置设置」保存的配置坐标（GCJ-02），不取实时 GPS；提交前仍严格校验学校签到范围。
     */
    suspend fun runCheckin(
        account: AccountConfig,
        location: Pair<Double, Double>,
    ): CheckinOutcome {
        // 1. 假期先判断：命中时不登录、不等待
        val matchedVac = checkVacationToday()
        if (matchedVac != null) {
            return recordVacationSkipped(account.id, matchedVac)
        }

        // 2. 时间窗口判断（北京时间，以 WindowSettings 配置为准，默认 21:35–23:59）
        val window = secureStore.loadWindowSettings()
        val start = parseWindowTimeOrNull(window.startTime) ?: LocalTime.of(21, 35)
        val end = parseWindowTimeOrNull(window.endTime) ?: LocalTime.of(23, 59)
        val startMin = start.hour * 60 + start.minute
        val endMin = end.hour * 60 + end.minute

        var now = AppConfig.beijingNow()
        val nowTime = now.toLocalTime()
        // 窗口开启前 5 分钟内（默认 21:30–21:35）使用协程 delay 等到窗口开启
        val preWaitStart = if (startMin >= 5) start.minusMinutes(5) else LocalTime.MIN
        if (!nowTime.isBefore(preWaitStart) && nowTime.isBefore(start)) {
            val target = now.withHour(start.hour).withMinute(start.minute).withSecond(0).withNano(0)
            val waitMs = Duration.between(now, target).toMillis().coerceAtLeast(0L) + 1_000L
            Log.d(TAG, "窗口未开，等待 ${waitMs / 1000} 秒至北京时间 ${window.startTime}")
            delay(waitMs)
            now = AppConfig.beijingNow()
        }

        val currentMin = now.hour * 60 + now.minute
        if (startMin > endMin || currentMin !in startMin..endMin) {
            val reason = "不在 ${window.startTime}–${window.endTime} 窗口"
            val outcome = CheckinOutcome.Skipped(reason)
            saveHistory(account.id, outcome, null, reason)
            return outcome
        }

        return try {
            // 3. 登录并查询今日任务
            val (client, status) = queryWithLogin(account)

            // 4. 查今日任务判定
            if (status.skipReason.isNotEmpty()) {
                val outcome = CheckinOutcome.Skipped(status.skipReason)
                saveHistory(account.id, outcome, status.state, status.skipReason)
                return outcome
            }
            if (!status.needCheckin) {
                val outcome = CheckinOutcome.AlreadyDone
                saveHistory(account.id, outcome, status.state, "学校显示已签到，无需重复提交。")
                return outcome
            }

            // 5. 执行校内定位范围校验与打卡提交（提交用配置坐标，与工作流 do_checkin 一致）
            if (!location.first.isFinite() || !location.second.isFinite()) {
                val msg = "配置的签到坐标无效，未提交签到。"
                val outcome = CheckinOutcome.Failed(msg)
                saveHistory(account.id, outcome, null, msg)
                return outcome
            }
            val submitted = withContext(Dispatchers.IO) {
                doCheckin(
                    client = client,
                    cfg = account,
                    initData = status.initData,
                    longitude = location.first,
                    latitude = location.second,
                )
            }
            if (!submitted) {
                val outcome = CheckinOutcome.LocationOutOfRange
                saveHistory(account.id, outcome, null, LOCATION_OUT_OF_RANGE_MESSAGE)
                return outcome
            }

            // 6. 提交后只重查状态、不重发 clockIn：最多 3 次，等待学校由 PROCESSING 转为 SUCCESS
            var sawProcessing = false
            for (attempt in 0 until 3) {
                delay(if (attempt == 0) 1_500L else 2_000L)
                val verified = withContext(Dispatchers.IO) {
                    queryTodayTask(client)
                }
                if (verified.state == CheckinRecord.STATE_SUCCESS) {
                    val msg = "已重新查询学校状态，显示已签到。"
                    val outcome = CheckinOutcome.Success(msg)
                    saveHistory(account.id, outcome, CheckinRecord.STATE_SUCCESS, msg)
                    return outcome
                }
                if (verified.state == CheckinRecord.STATE_PROCESSING) {
                    sawProcessing = true
                }
            }
            if (sawProcessing) {
                val msg = "签到已受理，学校正在处理中。"
                val outcome = CheckinOutcome.Success(msg)
                saveHistory(account.id, outcome, CheckinRecord.STATE_PROCESSING, msg)
                return outcome
            }

            val unconfirmedMsg = "签到已提交，但三次查询仍未确认成功，请立即在 App 核实。"
            val unconfirmedOutcome = CheckinOutcome.NeedManualCheck(unconfirmedMsg)
            saveHistory(account.id, unconfirmedOutcome, null, unconfirmedMsg)
            unconfirmedOutcome
        } catch (e: CancellationException) {
            throw e
        } catch (e: CheckinAlreadyDoneException) {
            saveHistory(account.id, CheckinOutcome.AlreadyDone, e.status, "学校显示已签到，无需重复提交。")
            CheckinOutcome.AlreadyDone
        } catch (e: CheckinSkippedException) {
            val msg = e.message ?: "本次跳过签到。"
            val outcome = CheckinOutcome.Skipped(msg)
            saveHistory(account.id, outcome, null, msg)
            outcome
        } catch (e: CheckinFailedException) {
            val msg = e.message ?: "签到失败，请检查配置或计划状态。"
            val outcome = CheckinOutcome.Failed(msg)
            saveHistory(account.id, outcome, null, msg)
            outcome
        } catch (e: InteractiveAuthRequiredException) {
            val msg = e.message ?: "需要完成短信验证，请在应用内点击验证。"
            val outcome = CheckinOutcome.AuthRequired(msg, e.maskedPhone)
            saveHistory(account.id, outcome, null, msg)
            outcome
        } catch (e: AuthenticationError) {
            val msg = e.message ?: "token 已失效，请更新 token 或配置学号密码。"
            val outcome = CheckinOutcome.Failed(msg)
            saveHistory(account.id, outcome, null, msg)
            outcome
        } catch (e: NeedManualCheckException) {
            val msg = sanitizeSensitiveValues(e.message.orEmpty(), account)
                .ifBlank { "需要手动核实，请打开智汇福大检查。" }
            val outcome = CheckinOutcome.NeedManualCheck(msg)
            saveHistory(account.id, outcome, null, msg)
            outcome
        } catch (e: Exception) {
            val safeMsg = safeError(e, account)
            Log.w(TAG, "签到流程异常：${safeMsg.lineSequence().firstOrNull().orEmpty()}")
            val outcome = CheckinOutcome.NeedManualCheck(safeMsg)
            saveHistory(account.id, outcome, null, safeMsg)
            outcome
        }
    }

    fun invalidateSessionToken(accountId: String) {
        inMemorySessions.remove(accountId)
    }

    /**
     * 在应用内交互认证（原生短信弹窗或内嵌官方认证页）完成后，加密持久化新 token 与信任 Cookie 并刷新内存会话。
     */
    fun applyInteractiveAuthSuccess(
        accountId: String,
        token: String,
        cookies: List<PersistedSsoCookie>,
    ) {
        val cleanToken = token.trim()
        if (cleanToken.isNotEmpty()) {
            secureStore.updateAccountToken(accountId, cleanToken)
        }
        if (cookies.isNotEmpty()) {
            secureStore.saveSsoCookies(accountId, cookies)
        }
        val latestAccount = secureStore.loadAccount(accountId)
        if (cleanToken.isNotEmpty()) {
            inMemorySessions[accountId] = CachedSession(credentialFingerprint(latestAccount), cleanToken)
        }
    }

    /**
     * 登录查询编排：
     * - 优先复用当前进程内存中的会话 token，避免短时间内反复重登 SSO；
     * - 失效时携带本机加密保存的 sso.fzu.edu.cn 信任设备 Cookie 重登一次并刷新信任态。
     */
    private suspend fun queryWithLogin(account: AccountConfig): Pair<AttnClient, TodayStatus> {
        val hasCredentials = account.username.isNotBlank() && account.password.isNotBlank()
        val credKey = credentialFingerprint(account)
        val cachedToken = inMemorySessions[account.id]
            ?.takeIf { it.credentialKey == credKey }
            ?.token
        val initialToken = account.token.trim().ifEmpty { cachedToken.orEmpty() }

        if (initialToken.isEmpty()) {
            if (!hasCredentials) {
                throw AuthenticationError("缺少有效 token 或学号密码。")
            }
            val savedCookies = secureStore.loadSsoCookies(account.id)
            val freshToken = withContext(Dispatchers.IO) {
                SsoLogin.login(
                    username = account.username,
                    password = account.password,
                    persistedCookies = savedCookies,
                    onCookiesUpdated = { updated ->
                        if (updated.isNotEmpty()) secureStore.saveSsoCookies(account.id, updated)
                    },
                )
            }
            // 加密回写新换到的免登 token，后续冷启动与次日运行可直接跳过 SSO 登录（耗时压至约 300ms 级）
            secureStore.updateAccountToken(account.id, freshToken)
            val updatedAccount = secureStore.loadAccount(account.id)
            inMemorySessions[account.id] = CachedSession(credentialFingerprint(updatedAccount), freshToken)
            val client = AttnClient(freshToken)
            val status = withContext(Dispatchers.IO) {
                queryTodayTask(client)
            }
            return client to status
        }

        val initialClient = AttnClient(initialToken)
        return try {
            val status = withContext(Dispatchers.IO) {
                queryTodayTask(initialClient)
            }
            initialClient to status
        } catch (_: AuthenticationError) {
            inMemorySessions.remove(account.id)
            if (!hasCredentials) {
                throw AuthenticationError("token 已失效，请更新 token 或配置学号密码。")
            }
            Log.d(TAG, "登录态失效，正在重新登录一次。")
            val savedCookies = secureStore.loadSsoCookies(account.id)
            val freshToken = withContext(Dispatchers.IO) {
                SsoLogin.login(
                    username = account.username,
                    password = account.password,
                    persistedCookies = savedCookies,
                    onCookiesUpdated = { updated ->
                        if (updated.isNotEmpty()) secureStore.saveSsoCookies(account.id, updated)
                    },
                )
            }
            secureStore.updateAccountToken(account.id, freshToken)
            val updatedAccount = secureStore.loadAccount(account.id)
            inMemorySessions[account.id] = CachedSession(credentialFingerprint(updatedAccount), freshToken)
            val freshClient = AttnClient(freshToken)
            val status = withContext(Dispatchers.IO) {
                queryTodayTask(freshClient)
            }
            freshClient to status
        }
    }

    private fun credentialFingerprint(account: AccountConfig): Int {
        var result = account.username.hashCode()
        result = 31 * result + account.password.hashCode()
        result = 31 * result + account.token.trim().hashCode()
        return result
    }

    /**
     * 对应 main.py safe_error：对网络、SSL、HTTP 状态、重定向等异常做脱敏分类，
     * 绝不输出 URL 查询参数、token、密码或响应正文，并一律追加手动检查提示。
     */
    private fun safeError(
        error: Throwable,
        account: AccountConfig,
    ): String {
        val rawMsg = error.message.orEmpty()
        val httpCodeMatch = HTTP_CODE_REGEX.find(rawMsg)
        val baseReason = when {
            error is SocketTimeoutException ->
                "学校请求超时，请在 App 核实签到结果。"
            error is SSLException ->
                "学校 HTTPS 证书连接失败；需要检查证书链或运行环境。"
            error is ProtocolException && REDIRECT_REGEX.containsMatchIn(rawMsg) ->
                "学校登录重定向次数过多，登录流程可能已变化。"
            error is UnknownHostException || error is ConnectException || error is NoRouteToHostException ->
                "无法连接学校服务；可能是 DNS、网络或连接被拒绝。"
            error is IOException ->
                "学校网络请求失败，请在 App 核实。"
            httpCodeMatch != null ->
                "学校服务返回 HTTP ${httpCodeMatch.groupValues[1]}，请在 App 核实。"
            error is RuntimeException ->
                sanitizeSensitiveValues(rawMsg, account)
                    .ifBlank { "响应处理异常，学校接口可能变化，请手动打开 App 核实。" }
            else ->
                "响应处理异常，学校接口可能变化，请手动打开 App 核实。"
        }
        return if (baseReason.contains(MANUAL_CHECK_SUFFIX)) {
            baseReason
        } else {
            "$baseReason\n$MANUAL_CHECK_SUFFIX"
        }
    }

    private fun sanitizeSensitiveValues(
        text: String,
        account: AccountConfig,
    ): String {
        var sanitized = text
        val sensitiveValues = listOf(
            account.token,
            account.username,
            account.password,
        )
        for (secret in sensitiveValues) {
            if (secret.isNotBlank()) {
                sanitized = sanitized.replace(secret, "[已隐藏]")
            }
        }
        sanitized = URL_IN_ERROR_REGEX.replace(sanitized, "[已隐藏链接]")
        return sanitized
    }

    private suspend fun saveHistory(
        accountId: String,
        outcome: CheckinOutcome,
        observedSchoolState: String?,
        rawMessage: String,
    ) {
        val mappedState = when (outcome) {
            is CheckinOutcome.Success,
            CheckinOutcome.AlreadyDone -> {
                if (observedSchoolState == CheckinRecord.STATE_PROCESSING) {
                    CheckinRecord.STATE_PROCESSING
                } else {
                    CheckinRecord.STATE_SUCCESS
                }
            }
            is CheckinOutcome.Skipped,
            is CheckinOutcome.VacationSkipped -> CheckinRecord.STATE_SKIPPED
            CheckinOutcome.LocationOutOfRange,
            is CheckinOutcome.AuthRequired,
            is CheckinOutcome.NeedManualCheck,
            is CheckinOutcome.Failed -> CheckinRecord.STATE_FAILED
        }
        historyStore.insert(
            CheckinRecord(
                date = AppConfig.beijingToday().toString(),
                accountId = accountId,
                state = mappedState,
                message = rawMessage.take(200),
                createdAt = System.currentTimeMillis(),
            )
        )
    }

    private fun formatRangeName(range: VacationRange): String {
        return range.name.ifBlank { "${range.start} ~ ${range.end}" }
    }

    private data class CachedSession(
        val credentialKey: Int,
        val token: String,
    )

    companion object {
        private const val TAG = "CheckinRepository"
        private val inMemorySessions = ConcurrentHashMap<String, CachedSession>()
        const val LOCATION_OUT_OF_RANGE_MESSAGE =
            "配置坐标未命中签到范围，未提交签到，请核实真实在校位置。"
        private const val MANUAL_CHECK_SUFFIX = "请手动打开智汇福大检查"
        private const val VACATION_MESSAGE_PREFIX = "今日命中跳过区间："

        private val HTTP_CODE_REGEX = Regex("""HTTP\s+(\d{3})""")
        private val REDIRECT_REGEX = Regex("""follow-up|redirect""", RegexOption.IGNORE_CASE)
        private val URL_IN_ERROR_REGEX = Regex("""https?://\S+""")
    }
}
