package cn.fzu.rollcall.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import cn.fzu.rollcall.R
import cn.fzu.rollcall.checkin.CheckinOutcome
import cn.fzu.rollcall.checkin.CheckinRepository
import cn.fzu.rollcall.data.AppConfig
import cn.fzu.rollcall.data.SecureStore
import cn.fzu.rollcall.data.WindowSettings
import cn.fzu.rollcall.data.parseWindowTimeOrNull
import cn.fzu.rollcall.model.AccountConfig
import cn.fzu.rollcall.notify.LocalNotifier
import java.time.LocalTime

/**
 * 晚点名自动签到后台执行 Worker。
 *
 * 执行流程：
 * 1. 检查自动签到总开关与账号启用状态（均开启才执行）；
 * 2. 先判断离校假期（命中则记跳过历史，仅在开启假期提醒时发送通知），不触发登录；
 * 3. 过滤当天已在本地确认成功/处理中的账号，避免后续调度点重复触发 SSO；
 * 4. 逐账号读取「位置设置」中保存的 GCJ-02 坐标，调用 CheckinRepository.runCheckin()
 *    完成范围校验、签到提交与状态复查，并发送本机系统通知（前台时同步弹窗）；
 *    未配置坐标的账号仅记录失败并提醒，绝不提交；
 * 5. 业务失败不返回 Result.retry()，避免重复提交打卡。
 */
class SigninWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val notification = LocalNotifier
            .foregroundNotification(applicationContext, "正在执行晚点名自动签到…")
            .build()
        return ForegroundInfo(LocalNotifier.foregroundNotificationId(), notification)
    }

    override suspend fun doWork(): Result {
        if (!SigninScheduler.isAutoSignEnabled(applicationContext)) {
            return Result.success()
        }

        val secureStore = SecureStore(applicationContext)
        val inputAccountId = inputData.getString(KEY_ACCOUNT_ID)
        val targetAccounts = if (
            inputAccountId.isNullOrBlank() ||
            inputAccountId == SigninScheduler.ACCOUNT_ALL
        ) {
            secureStore.getEnabledAccounts()
        } else {
            val loaded = secureStore.loadAccount(inputAccountId)
            if (loaded.enabled && secureStore.isAccountAdded(inputAccountId)) {
                listOf(loaded)
            } else {
                emptyList()
            }
        }

        // 未填写任何认证信息的账号（如刚安装尚未配置的主账号）静默跳过，避免整晚刷屏报错
        val configuredAccounts = targetAccounts.filter { account ->
            account.token.isNotBlank() ||
                (account.username.isNotBlank() && account.password.isNotBlank())
        }
        if (configuredAccounts.isEmpty()) {
            return Result.success()
        }

        val repo = CheckinRepository(applicationContext, secureStore)
        val multiAccount = configuredAccounts.size > 1

        // 1. 先查假期（不取定位、不登录）；命中假期后直接将链式单闹钟前推至次日首槽
        val matchedVacation = repo.checkVacationToday()
        if (matchedVacation != null) {
            val vacationNotify = secureStore.getVacationNotify()
            for (account in configuredAccounts) {
                if (!repo.hasTodayVacationSkipRecord(account.id)) {
                    repo.recordVacationSkipped(account.id, matchedVacation)
                    if (vacationNotify) {
                        val content = "今日命中你设置的跳过区间"
                        postSystemNotification(account.id, content, multiAccount, account.displayName)
                    }
                }
            }
            SigninScheduler.scheduleNext(applicationContext, skipRemainingToday = true)
            return Result.success()
        }

        // 2. 跳过今日已在本机确认成功/处理中的账号，避免后续调度点重复触发 SSO
        val pendingAccounts = configuredAccounts.filter { account ->
            repo.getTodayConfirmedRecord(account.id) == null
        }
        if (pendingAccounts.isEmpty()) {
            advanceChainIfAllAccountsDone(secureStore, repo)
            return Result.success()
        }

        // 3. 降级 15 分钟周期任务在全天其余时段触发时，窗口外直接返回
        val window = secureStore.loadWindowSettings()
        if (!isInOrNearWindow(window)) {
            return Result.success()
        }

        // 4. 逐账号执行签到编排并发送通知：提交用各账号在设置里配置的坐标，不取实时 GPS；
        //    未配坐标的账号记一条失败并通知一次，不提交。
        for (account in pendingAccounts) {
            if (!hasConfiguredCoordinates(account)) {
                val message = "未配置签到坐标，请在设置-位置设置里填写宿舍坐标"
                repo.recordLocationUnavailable(account.id, message)
                postSystemNotification(account.id, message, multiAccount, account.displayName)
                continue
            }
            val coords = account.longitude to account.latitude
            val outcome = repo.runCheckin(account, coords)
            val notifyText = outcomeNotificationText(outcome) ?: continue
            val authTargetId = if (outcome is CheckinOutcome.AuthRequired) account.id else null
            postSystemNotification(account.id, notifyText, multiAccount, account.displayName, authTargetId)
        }

        // 若所有已启用且已配置的账号今日均已确认签到，立即把链式单闹钟前推至次日，停止今晚后续唤醒
        advanceChainIfAllAccountsDone(secureStore, repo)

        return Result.success()
    }

    /** 检查全部已启用且已配置账号今日是否均已完成，若全部完成则将唯一链式闹钟直接切至次日首槽。 */
    private suspend fun advanceChainIfAllAccountsDone(
        secureStore: SecureStore,
        repo: CheckinRepository,
    ) {
        val allConfiguredEnabled = secureStore.getEnabledAccounts().filter { account ->
            account.token.isNotBlank() ||
                (account.username.isNotBlank() && account.password.isNotBlank())
        }
        if (allConfiguredEnabled.isEmpty()) return
        val allDone = allConfiguredEnabled.all { account ->
            repo.getTodayConfirmedRecord(account.id) != null
        }
        if (allDone) {
            SigninScheduler.scheduleNext(applicationContext, skipRemainingToday = true)
        }
    }

    /** 配置坐标是否已填：经纬度须为有限值，且不能是未填写的默认值 (0, 0)。 */
    private fun hasConfiguredCoordinates(account: AccountConfig): Boolean {
        return account.longitude.isFinite() && account.latitude.isFinite() &&
            !(account.longitude == 0.0 && account.latitude == 0.0)
    }

    private fun outcomeNotificationText(outcome: CheckinOutcome): String? = when (outcome) {
        is CheckinOutcome.Success -> "已确认签到成功"
        CheckinOutcome.AlreadyDone -> null // 避免打扰
        is CheckinOutcome.Skipped -> null
        is CheckinOutcome.VacationSkipped -> null
        CheckinOutcome.LocationOutOfRange -> CheckinRepository.LOCATION_OUT_OF_RANGE_MESSAGE
        is CheckinOutcome.AuthRequired -> "需要短信验证，点此在应用内完成认证"
        is CheckinOutcome.NeedManualCheck -> "需要手动核实：${outcome.message}"
        is CheckinOutcome.Failed -> "签到失败：${outcome.message}"
    }

    private fun isInOrNearWindow(window: WindowSettings): Boolean {
        val start = parseWindowTimeOrNull(window.startTime) ?: LocalTime.of(21, 35)
        val end = parseWindowTimeOrNull(window.endTime) ?: LocalTime.of(23, 59)
        val startMin = start.hour * 60 + start.minute
        val endMin = end.hour * 60 + end.minute
        val preWaitMin = (startMin - 5).coerceAtLeast(0)
        val now = AppConfig.beijingNow()
        val currentMin = now.hour * 60 + now.minute
        return startMin <= endMin && currentMin in preWaitMin..endMin
    }

    private fun formatWithAccount(
        text: String,
        multiAccount: Boolean,
        displayName: String,
    ): String {
        return if (multiAccount) "【$displayName】$text" else text
    }

    private fun postSystemNotification(
        accountId: String,
        body: String,
        multiAccount: Boolean,
        displayName: String,
        openAuthAccountId: String? = null,
    ) {
        val fullBody = formatWithAccount(body, multiAccount, displayName)
        LocalNotifier.notify(
            context = applicationContext,
            title = NOTIFICATION_TITLE,
            body = fullBody,
            accountId = if (multiAccount) accountId else null,
            isError = body.contains("失败") ||
                body.contains("需要手动核实") ||
                body.contains("未配置") ||
                openAuthAccountId != null,
            openAuthAccountId = openAuthAccountId,
        )
    }

    companion object {
        const val KEY_ACCOUNT_ID = "accountId"
        const val NOTIFICATION_TITLE = "晚点名助手"

        fun ensureNotificationChannel(context: Context) {
            LocalNotifier.ensureChannels(context)
        }
    }
}
