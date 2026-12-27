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
import cn.fzu.rollcall.data.WindowSettings
import cn.fzu.rollcall.data.computeSlots
import cn.fzu.rollcall.data.loadWindowSettings
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

/**
 * 全自动定时签到调度器（链式单闹钟架构）。
 *
 * 架构选型原因：
 * 1. WorkManager 最小周期为 15 分钟，无法满足 1–10 分钟级的高频检查窗口；
 * 2. 相比「一次性全量注册几十甚至上百个闹钟」，链式单闹钟全局任意时刻仅向系统持有
 *    **1 个**精确闹钟（setExactAndAllowWhileIdle）：
 *    - 闹钟触发瞬间由 SigninReceiver 同步顺延下一个时间点，杜绝任务异常导致断链；
 *    - 当天所有已启用账号均确认签到成功或命中假期后，SigninWorker 立即将这唯一闹钟
 *      前推至次日首个窗口时间点，今晚其余时段 0 唤醒、0 耗电；
 *    - 开机、更新包、系统时间/时区变更及精确闹钟权限变化时自动重算链头；
 * 3. Android 12+ 未授予 SCHEDULE_EXACT_ALARM 权限时自动降级为 WorkManager 15 分钟周期任务。
 */
object SigninScheduler {

    private const val TAG = "SigninScheduler"

    const val ACTION_RUN_SIGNIN = "cn.fzu.rollcall.action.RUN_SIGNIN"
    const val ACTION_DAILY_RESCHEDULE = "cn.fzu.rollcall.action.DAILY_RESCHEDULE"
    const val EXTRA_ACCOUNT_ID = "accountId"
    const val ACCOUNT_ALL = "all"

    // 链式单闹钟固定请求码（全局唯一，FLAG_UPDATE_CURRENT 原地更新，无需维护多槽位表）
    private const val REQUEST_CODE_NEXT_ALARM = 10_000
    // 兼容清理旧版本（v1.0.0–v1.1.4）全量注册残留的请求码
    private const val LEGACY_REQUEST_CODE_SLOT_BASE = 10_000
    private const val LEGACY_REQUEST_CODE_DAILY_RESCHEDULE = 20_000
    private const val FALLBACK_PERIODIC_WORK_NAME = "rollcall_fallback_periodic"

    private const val SETTINGS_PREFS_NAME = "rollcall_settings_prefs"
    private const val KEY_LEGACY_REGISTERED_SLOT_CODES = "scheduled_slot_request_codes"
    private const val KEY_DEGRADED_PERIODIC = "schedule_degraded_to_periodic"
    private const val KEY_NEXT_ALARM_MILLIS = "chained_next_alarm_millis"

    /**
     * 读取全局自动签到总开关状态（默认开启）。
     */
    fun isAutoSignEnabled(context: Context): Boolean {
        return SecureStore(context).getAutoSign()
    }

    /**
     * 更新总开关并立即取消或重建链式单闹钟。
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
     * 兼容调用入口：以链式单闹钟方式登记下一次精确调度点。
     */
    fun scheduleAll(context: Context) {
        scheduleNext(context, skipRemainingToday = false, fromAlarmFire = false)
    }

    /**
     * 计算并登记唯一一个下一次精确闹钟（原地覆盖更新，绝不堆积多个闹钟）。
     *
     * @param skipRemainingToday 当今日所有已启用账号均已完成或命中假期时置 true，直接跳至次日首槽
     * @param fromAlarmFire 由闹钟触发回调调用时置 true，附加 15 秒防抖避免系统提前数毫秒投递导致同槽重入
     */
    fun scheduleNext(
        context: Context,
        skipRemainingToday: Boolean = false,
        fromAlarmFire: Boolean = false,
    ) {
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
        val nowCn = AppConfig.beijingNow()
        val nextTrigger = computeNextTriggerTime(
            nowCn = nowCn,
            window = window,
            skipRemainingToday = skipRemainingToday,
            guardSeconds = if (fromAlarmFire) 15L else 1L,
        )

        if (nextTrigger == null) {
            cancelSingleAlarm(appContext, alarmManager)
            saveNextAlarmMillis(appContext, 0L)
            Log.w(TAG, "当前窗口配置无有效触发点，已清空链式闹钟")
            return
        }

        try {
            val triggerAtMillis = nextTrigger.toInstant().toEpochMilli()
            val pi = buildNextAlarmPendingIntent(
                appContext,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            ) ?: return
            alarmManager.setExactAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAtMillis,
                pi,
            )
            saveNextAlarmMillis(appContext, triggerAtMillis)
            Log.d(
                TAG,
                "已登记链式单闹钟：${nextTrigger.toLocalDate()} ${nextTrigger.toLocalTime()}" +
                    if (skipRemainingToday) "（今日已完成，直跳次日）" else "",
            )
        } catch (_: SecurityException) {
            Log.w(TAG, "精确闹钟权限受限，降级为 WorkManager 15 分钟周期任务")
            scheduleFallbackPeriodicWork(appContext, workManager)
        }
    }

    /**
     * 计算下一次精确闹钟时间（北京时间）：
     * - 未跳过今日剩余槽位时，取严格晚于 nowCn + guardSeconds 的首个今日槽位；
     * - 今日槽位已全部过去或 skipRemainingToday=true 时，直接返回次日首个槽位。
     */
    internal fun computeNextTriggerTime(
        nowCn: ZonedDateTime,
        window: WindowSettings,
        skipRemainingToday: Boolean = false,
        guardSeconds: Long = 1L,
    ): ZonedDateTime? {
        val slots = computeSlots(window)
        if (slots.isEmpty()) return null

        val todayCn = nowCn.toLocalDate()
        if (!skipRemainingToday) {
            val threshold = nowCn.plusSeconds(guardSeconds.coerceAtLeast(0L))
            for (slot in slots) {
                val candidate = ZonedDateTime.of(todayCn, slot, AppConfig.ZONE_BEIJING)
                if (candidate.isAfter(threshold)) {
                    return candidate
                }
            }
        }
        return ZonedDateTime.of(todayCn.plusDays(1), slots.first(), AppConfig.ZONE_BEIJING)
    }

    /**
     * 取消当前链式单闹钟、兼容清理旧版全量注册残留闹钟，以及降级周期任务。
     */
    fun cancelAll(context: Context) {
        val appContext = context.applicationContext
        val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager

        if (alarmManager != null) {
            cancelSingleAlarm(appContext, alarmManager)
            cleanupLegacyBatchAlarms(appContext, alarmManager)
        }

        clearLegacyRegisteredSlotCodes(appContext)
        saveNextAlarmMillis(appContext, 0L)
        setDegradedFlag(appContext, false)
        WorkManager.getInstance(appContext).cancelUniqueWork(FALLBACK_PERIODIC_WORK_NAME)
        Log.d(TAG, "已取消全部自动签到调度任务")
    }

    /**
     * 取消旧调度后按当前配置重建唯一链式单闹钟（总开关/账号开关/窗口变更、开机、改时区时调用）。
     */
    fun reschedule(context: Context) {
        cancelAll(context)
        scheduleNext(context, skipRemainingToday = false, fromAlarmFire = false)
    }

    private fun cancelSingleAlarm(context: Context, alarmManager: AlarmManager) {
        val existing = buildNextAlarmPendingIntent(
            context,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        )
        if (existing != null) {
            alarmManager.cancel(existing)
            existing.cancel()
        }
    }

    /** 清理从旧版覆盖升级后可能残留的批量槽位闹钟与 00:05 重建闹钟。 */
    private fun cleanupLegacyBatchAlarms(context: Context, alarmManager: AlarmManager) {
        val savedCodes = loadLegacyRegisteredSlotCodes(context)
        val currentCodes = computeSlots(loadWindowSettings(context)).map { slot ->
            LEGACY_REQUEST_CODE_SLOT_BASE + slot.hour * 60 + slot.minute
        }
        val legacyCodes = (savedCodes + currentCodes).toSet()
        for (reqCode in legacyCodes) {
            if (reqCode == REQUEST_CODE_NEXT_ALARM) continue
            val intent = Intent(context, SigninReceiver::class.java).apply {
                action = ACTION_RUN_SIGNIN
                putExtra(EXTRA_ACCOUNT_ID, ACCOUNT_ALL)
            }
            val existing = PendingIntent.getBroadcast(
                context,
                reqCode,
                intent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
            )
            if (existing != null) {
                alarmManager.cancel(existing)
                existing.cancel()
            }
        }
        val resetIntent = Intent(context, SigninReceiver::class.java).apply {
            action = ACTION_DAILY_RESCHEDULE
        }
        val existingReset = PendingIntent.getBroadcast(
            context,
            LEGACY_REQUEST_CODE_DAILY_RESCHEDULE,
            resetIntent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        )
        if (existingReset != null) {
            alarmManager.cancel(existingReset)
            existingReset.cancel()
        }
    }

    private fun scheduleFallbackPeriodicWork(context: Context, workManager: WorkManager) {
        setDegradedFlag(context, true)
        saveNextAlarmMillis(context, 0L)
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

    private fun buildNextAlarmPendingIntent(
        context: Context,
        flags: Int,
    ): PendingIntent? {
        val intent = Intent(context, SigninReceiver::class.java).apply {
            action = ACTION_RUN_SIGNIN
            putExtra(EXTRA_ACCOUNT_ID, ACCOUNT_ALL)
        }
        return PendingIntent.getBroadcast(context, REQUEST_CODE_NEXT_ALARM, intent, flags)
    }

    private fun loadLegacyRegisteredSlotCodes(context: Context): Set<Int> {
        val raw = context.getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LEGACY_REGISTERED_SLOT_CODES, null)
            .orEmpty()
        if (raw.isBlank()) return emptySet()
        return raw.split(',')
            .mapNotNull { it.trim().toIntOrNull() }
            .toSet()
    }

    private fun clearLegacyRegisteredSlotCodes(context: Context) {
        context.getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_LEGACY_REGISTERED_SLOT_CODES)
            .apply()
    }

    private fun saveNextAlarmMillis(context: Context, millis: Long) {
        context.getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_NEXT_ALARM_MILLIS, millis)
            .apply()
    }

    private fun setDegradedFlag(context: Context, degraded: Boolean) {
        context.getSharedPreferences(SETTINGS_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_DEGRADED_PERIODIC, degraded)
            .apply()
    }
}
