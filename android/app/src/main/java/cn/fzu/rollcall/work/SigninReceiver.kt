package cn.fzu.rollcall.work

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.workDataOf
import cn.fzu.rollcall.data.SecureStore

/**
 * 链式单闹钟与系统环境变化广播接收器。
 *
 * - 收到调度闹钟（ACTION_RUN_SIGNIN）：先同步顺延下一个精确闹钟防断链，再为每个已启用账号
 *   enqueue 一个加急 OneTimeWorkRequest（SigninWorker）；
 * - 收到开机、应用覆盖更新、系统时间/时区修改、精确闹钟权限变化或旧版重建广播：
 *   调用 SigninScheduler.reschedule() 重新计算链头。
 */
class SigninReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val appContext = context.applicationContext
        val action = intent?.action ?: return

        when (action) {
            Intent.ACTION_BOOT_COMPLETED,
            ACTION_QUICKBOOT_POWERON,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            ACTION_EXACT_ALARM_PERMISSION_CHANGED,
            SigninScheduler.ACTION_DAILY_RESCHEDULE -> {
                SigninScheduler.reschedule(appContext)
            }

            SigninScheduler.ACTION_RUN_SIGNIN -> {
                if (!SigninScheduler.isAutoSignEnabled(appContext)) {
                    SigninScheduler.cancelAll(appContext)
                    return
                }

                // 第一时间接续下一个精确闹钟（附加防抖），保证即使后台 Worker 被杀也绝不断链；
                // 若稍后 Worker 确认今日全部账号已完成，会再将其原地前推至次日首槽。
                SigninScheduler.scheduleNext(
                    context = appContext,
                    skipRemainingToday = false,
                    fromAlarmFire = true,
                )

                val targetAccountId = intent.getStringExtra(SigninScheduler.EXTRA_ACCOUNT_ID)
                val enabledAccounts = SecureStore(appContext).getEnabledAccounts()
                val accountsToEnqueue = if (
                    targetAccountId.isNullOrBlank() ||
                    targetAccountId == SigninScheduler.ACCOUNT_ALL
                ) {
                    enabledAccounts
                } else {
                    enabledAccounts.filter { it.id == targetAccountId }
                }

                val workManager = WorkManager.getInstance(appContext)
                for (account in accountsToEnqueue) {
                    val workRequest = OneTimeWorkRequestBuilder<SigninWorker>()
                        .setInputData(workDataOf(SigninWorker.KEY_ACCOUNT_ID to account.id))
                        .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                        .build()
                    workManager.enqueueUniqueWork(
                        "signin_${account.id}",
                        ExistingWorkPolicy.KEEP,
                        workRequest,
                    )
                }
            }
        }
    }

    companion object {
        private const val ACTION_QUICKBOOT_POWERON = "android.intent.action.QUICKBOOT_POWERON"
        private const val ACTION_EXACT_ALARM_PERMISSION_CHANGED =
            "android.app.action.SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED"
    }
}
