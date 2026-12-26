package cn.fzu.rollcall.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import cn.fzu.rollcall.R
import cn.fzu.rollcall.data.SecureStore
import cn.fzu.rollcall.model.AccountConfig
import cn.fzu.rollcall.ui.MainActivity
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/**
 * 一条本机通知（同时用于系统通知栏与 App 内弹窗）。
 */
data class LocalNotification(
    val title: String,
    val body: String,
    val isError: Boolean = false,
    val timestamp: Long = System.currentTimeMillis(),
)

/**
 * 本机通知发送器：统一管理签到结果系统通知栏提醒与前台弹窗事件流。
 *
 * 点击通知可直接跳转回应用首页；所有提醒均在设备本地生成，不经过任何外部推送服务。
 */
object LocalNotifier {

    const val RESULT_CHANNEL_ID = "rollcall_result"
    const val FOREGROUND_CHANNEL_ID = "rollcall_foreground"
    const val EXTRA_OPEN_AUTH_ACCOUNT_ID = "extra_open_auth_account_id"

    private const val BASE_NOTIFICATION_ID = 2100
    private const val FOREGROUND_NOTIFICATION_ID = 2000

    private val _popupEvents = MutableSharedFlow<LocalNotification>(extraBufferCapacity = 4)

    /** 前台界面订阅的事件流；没有订阅者时（App 已退到后台）只发系统通知。 */
    val popupEvents: SharedFlow<LocalNotification> = _popupEvents

    fun ensureChannels(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return

        if (manager.getNotificationChannel(RESULT_CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    RESULT_CHANNEL_ID,
                    context.getString(R.string.notification_channel_checkin_name),
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply {
                    description = context.getString(R.string.notification_channel_checkin_desc)
                    enableVibration(true)
                },
            )
        }

        if (manager.getNotificationChannel(FOREGROUND_CHANNEL_ID) == null) {
            manager.createNotificationChannel(
                NotificationChannel(
                    FOREGROUND_CHANNEL_ID,
                    "自动签到后台任务",
                    NotificationManager.IMPORTANCE_LOW,
                ).apply {
                    description = "签到在后台执行时显示的常驻提示，不会发出提示音。"
                    setSound(null, null)
                    enableVibration(false)
                },
            )
        }
    }

    /** 用于 WorkManager 前台服务的低打扰常驻通知。 */
    fun foregroundNotification(context: Context, text: String): NotificationCompat.Builder {
        ensureChannels(context)
        return NotificationCompat.Builder(context, FOREGROUND_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(contentIntent(context))
    }

    fun foregroundNotificationId(): Int = FOREGROUND_NOTIFICATION_ID

    /**
     * 发送签到结果通知。
     *
     * @param accountId 多账号时用于区分通知槽位；单账号传 null 即可。
     * @param popup 是否同时向 App 前台投递弹窗事件。
     */
    fun notify(
        context: Context,
        title: String,
        body: String,
        accountId: String? = null,
        isError: Boolean = false,
        popup: Boolean = true,
        openAuthAccountId: String? = null,
    ) {
        val store = SecureStore(context)
        if (!store.getLocalNotifyEnabled()) return

        val safeBody = body.take(400)
        if (popup) {
            _popupEvents.tryEmit(
                LocalNotification(
                    title = title,
                    body = safeBody,
                    isError = isError,
                ),
            )
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return
        }

        ensureChannels(context)
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return

        val notification = NotificationCompat.Builder(context, RESULT_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(safeBody)
            .setStyle(NotificationCompat.BigTextStyle().bigText(safeBody))
            .setPriority(
                if (isError) NotificationCompat.PRIORITY_HIGH else NotificationCompat.PRIORITY_DEFAULT,
            )
            .setAutoCancel(true)
            .setContentIntent(contentIntent(context, openAuthAccountId))
            .build()

        val idOffset = accountId?.let { AccountConfig.ALL_IDS.indexOf(it) }?.coerceAtLeast(0) ?: 0
        runCatching { manager.notify(BASE_NOTIFICATION_ID + idOffset, notification) }
    }

    private fun contentIntent(
        context: Context,
        openAuthAccountId: String? = null,
    ): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            if (!openAuthAccountId.isNullOrBlank()) {
                putExtra(EXTRA_OPEN_AUTH_ACCOUNT_ID, openAuthAccountId)
            }
        }
        val reqCode = if (openAuthAccountId.isNullOrBlank()) {
            FOREGROUND_NOTIFICATION_ID
        } else {
            BASE_NOTIFICATION_ID + 100 + AccountConfig.ALL_IDS.indexOf(openAuthAccountId).coerceAtLeast(0)
        }
        return PendingIntent.getActivity(
            context,
            reqCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }
}
