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
 * 定时签到闹钟与系统开机广播接收器。
 *
 * - 收到调度闹钟（ACTION_RUN_SIGNIN）：为每个已启用账号各 enqueue 一个加急 OneTimeWorkRequest（SigninWorker）；
 * - 收到每日 00:05 重建闹钟（ACTION_DAILY_RESCHEDULE）或开机/应用更新/精确闹钟权限变化广播：调用 SigninScheduler.reschedule()。
 */
class SigninReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val appContext = context.applicationContext
        val action = intent?.action ?: return

        when (action) {
            Intent.ACTION_BOOT_COMPLETED,
            ACTION_QUICKBOOT_POWERON,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            ACTION_EXACT_ALARM_PERMISSION_CHANGED,
            SigninScheduler.ACTION_DAILY_RESCHEDULE -> {
                SigninScheduler.reschedule(appContext)
            }

            SigninScheduler.ACTION_RUN_SIGNIN -> {
                if (!SigninScheduler.isAutoSignEnabled(appContext)) return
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
