package cn.fzu.rollcall.work

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import cn.fzu.rollcall.data.AppConfig
import cn.fzu.rollcall.data.SecureStore
import cn.fzu.rollcall.data.computeSlots
import cn.fzu.rollcall.data.loadWindowSettings
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/**
 * 全自动定时签到调度器。
 *
 * 架构选型原因：
 * WorkManager 的 PeriodicWorkRequest 受 Android 系统限制最小周期为 15 分钟，
 * 无法支持每 1–10 分钟级别的高频检查窗口。
 * 因此默认采用 AlarmManager 精确闹钟（setExactAndAllowWhileIdle）+ BroadcastReceiver +
 * WorkManager 一次性加急任务（OneTimeWorkRequest.setExpedited）组合实现；
 * 仅当 Android 12+ 未授予 SCHEDULE_EXACT_ALARM 权限时自动降级为 WorkManager 15 分钟周期任务。
 */
object SigninScheduler {

    private const val TAG = "SigninScheduler"

    const val ACTION_RUN_SIGNIN = "cn.fzu.rollcall.action.RUN_SIGNIN"
    const val ACTION_DAILY_RESCHEDULE = "cn.fzu.rollcall.action.DAILY_RESCHEDULE"
    const val EXTRA_ACCOUNT_ID = "accountId"
    const val ACCOUNT_ALL = "all"

    private const val REQUEST_CODE_SLOT_BASE = 10_000
    private const val REQUEST_CODE_DAILY_RESCHEDULE = 20_000
    private const val FALLBACK_PERIODIC_WORK_NAME = "rollcall_fallback_periodic"

    private const val SETTINGS_PREFS_NAME = "rollcall_settings_prefs"
    private const val KEY_REGISTERED_SLOT_CODES = "scheduled_slot_request_codes"
    private const val KEY_DEGRADED_PERIODIC = "schedule_degraded_to_periodic"

    /**
     * 读取全局自动签到总开关状态（默认开启）。
     */
    fun isAutoSignEnabled(context: Context): Boolean {
        return SecureStore(context).getAutoSign()
    }

    /**
     * 更新总开关并立即取消或重建全部闹钟。
     */
    fun setAutoSignEnabled(context: Context, enabled: Boolean) {
        SecureStore(context).setAutoSign(enabled)
        reschedule(context)
    }

    /**
     * Android 12+ 检查是否已获得精确闹钟权限。
     */
    fun canScheduleExactAlarms(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
        return alarmManager.canScheduleExactAlarms()
    }

    /**
     * 当前是否处于「15 分钟 WorkManager 周期任务」降级调度状态（供界面明确提示精度下降）。
     */
    fun isDegradedToPeriodicWork(context: Context): Boolean {
        val appContext = context.applicationContext
        if (!isAutoSignEnabled(appContext)) return false
        if (!canScheduleExactAlarms(appContext)) return true
        return appContext.getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_DEGRADED_PERIODIC, false)
    }

    /**
     * 从 WindowSettings 读取可配置窗口与重试间隔，登记当天剩余全部调度点及次日 00:05 重建闹钟。
     */
    fun scheduleAll(context: Context) {
        val appContext = context.applicationContext
        if (!isAutoSignEnabled(appContext)) {
            cancelAll(appContext)
            return
        }

        val workManager = WorkManager.getInstance(appContext)
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        if (alarmManager == null || !canScheduleExactAlarms(appContext)) {
            scheduleFallbackPeriodicWork(appContext, workManager)
            return
        }

        workManager.cancelUniqueWork(FALLBACK_PERIODIC_WORK_NAME)
        setDegradedFlag(appContext, false)

        val window = loadWindowSettings(appContext)
        val slots = computeSlots(window)
        val nowCn = AppConfig.beijingNow()
        val todayCn = nowCn.toLocalDate()
        val registeredCodes = mutableSetOf<Int>()

        try {
            for (slot in slots) {
                val slotDateTime = ZonedDateTime.of(todayCn, slot, AppConfig.ZONE_BEIJING)
                if (!slotDateTime.isAfter(nowCn)) continue

                val reqCode = slotRequestCode(slot)
                val pi = buildSlotPendingIntent(
                    appContext,
                    reqCode,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ) ?: continue
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    slotDateTime.toInstant().toEpochMilli(),
                    pi,
                )
                registeredCodes += reqCode
            }

            // 每天北京时间 00:05 重新登记当天全部调度点
            val todayReset = ZonedDateTime.of(todayCn, LocalTime.of(0, 5), AppConfig.ZONE_BEIJING)
            val nextReset = if (todayReset.isAfter(nowCn)) todayReset else todayReset.plusDays(1)
            val resetPi = buildReschedulePendingIntent(
                appContext,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            if (resetPi != null) {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    nextReset.toInstant().toEpochMilli(),
                    resetPi,
                )
            }
            saveRegisteredSlotCodes(appContext, registeredCodes)
            Log.d(TAG, "已登记 ${registeredCodes.size} 个今日精确调度闹钟与 00:05 重建闹钟")
        } catch (_: SecurityException) {
            Log.w(TAG, "精确闹钟权限受限，降级为 WorkManager 15 分钟周期任务")
            scheduleFallbackPeriodicWork(appContext, workManager)
        }
    }

    /**
     * 取消全部已登记的调度闹钟、每日重建闹钟以及降级周期任务。
     */
    fun cancelAll(context: Context) {
        val appContext = context.applicationContext
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
        val savedCodes = loadRegisteredSlotCodes(appContext)
        val currentCodes = computeSlots(loadWindowSettings(appContext)).map(::slotRequestCode)
        val allCodes = (savedCodes + currentCodes).toSet()

        if (alarmManager != null) {
            for (reqCode in allCodes) {
                val existing = buildSlotPendingIntent(
                    appContext,
                    reqCode,
                    PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
                )
                if (existing != null) {
                    alarmManager.cancel(existing)
                    existing.cancel()
                }
            }
            val existingReset = buildReschedulePendingIntent(
                appContext,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
            )
            if (existingReset != null) {
                alarmManager.cancel(existingReset)
                existingReset.cancel()
            }
        }

        saveRegisteredSlotCodes(appContext, emptySet())
        setDegradedFlag(appContext, false)
        WorkManager.getInstance(appContext).cancelUniqueWork(FALLBACK_PERIODIC_WORK_NAME)
        Log.d(TAG, "已取消全部自动签到调度任务")
    }

    /**
     * 取消旧调度后按当前配置重建（总开关/账号开关/窗口设置变更、00:05 与开机广播时调用）。
     */
    fun reschedule(context: Context) {
        cancelAll(context)
        scheduleAll(context)
    }

    private fun scheduleFallbackPeriodicWork(context: Context, workManager: WorkManager) {
        setDegradedFlag(context, true)
        val periodicRequest = PeriodicWorkRequestBuilder<SigninWorker>(15, TimeUnit.MINUTES)
            .setInputData(workDataOf(SigninWorker.KEY_ACCOUNT_ID to ACCOUNT_ALL))
            .build()
        workManager.enqueueUniquePeriodicWork(
            FALLBACK_PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            periodicRequest,
        )
        Log.w(TAG, "未获精确闹钟权限，已降级为 WorkManager 15 分钟周期任务")
    }

    private fun slotRequestCode(slot: LocalTime): Int {
        return REQUEST_CODE_SLOT_BASE + slot.hour * 60 + slot.minute
    }

    private fun buildSlotPendingIntent(
        context: Context,
        requestCode: Int,
        flags: Int,
    ): PendingIntent? {
        val intent = Intent(context, SigninReceiver::class.java).apply {
            action = ACTION_RUN_SIGNIN
            putExtra(EXTRA_ACCOUNT_ID, ACCOUNT_ALL)
        }
        return PendingIntent.getBroadcast(context, requestCode, intent, flags)
    }

    private fun buildReschedulePendingIntent(
        context: Context,
        flags: Int,
    ): PendingIntent? {
        val intent = Intent(context, SigninReceiver::class.java).apply {
            action = ACTION_DAILY_RESCHEDULE
        }
        return PendingIntent.getBroadcast(context, REQUEST_CODE_DAILY_RESCHEDULE, intent, flags)
    }

    private fun saveRegisteredSlotCodes(context: Context, codes: Set<Int>) {
        val serialized = codes.joinToString(",")
        context.getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_REGISTERED_SLOT_CODES, serialized)
            .apply()
    }

    private fun loadRegisteredSlotCodes(context: Context): Set<Int> {
        val raw = context.getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_REGISTERED_SLOT_CODES, null)
            .orEmpty()
        if (raw.isBlank()) return emptySet()
        return raw.split(',')
            .mapNotNull { it.trim().toIntOrNull() }
            .toSet()
    }

    private fun setDegradedFlag(context: Context, degraded: Boolean) {
        context.getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_DEGRADED_PERIODIC, degraded)
            .apply()
    }
}
