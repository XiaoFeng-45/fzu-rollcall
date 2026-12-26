package cn.fzu.rollcall.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import cn.fzu.rollcall.notify.LocalNotifier
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import cn.fzu.rollcall.ui.theme.RollcallTheme

/**
 * 应用主入口：负责首次进入权限引导、精确闹钟检查与 Compose 根视图挂载。
 */
class MainActivity : ComponentActivity() {

    private enum class OnboardingStep {
        NONE,
        EXPLAIN_FINE_LOCATION,
        EXPLAIN_BACKGROUND_LOCATION,
        EXPLAIN_NOTIFICATIONS,
        EXPLAIN_EXACT_ALARM,
    }

    private val viewModel: MainViewModel by viewModels()

    private var permissionState by mutableStateOf(
        AppPermissionState(
            hasFineLocation = false,
            hasCoarseLocation = false,
            hasBackgroundLocation = false,
            hasPostNotifications = false,
            canScheduleExactAlarms = true,
        )
    )
    private var onboardingStep by mutableStateOf(OnboardingStep.NONE)
    private var awaitingExactAlarmReturn = false

    private val fineLocationLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        refreshPermissions()
        advanceAfterLocationResult()
    }

    private val backgroundLocationLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        refreshPermissions()
        advanceToNotificationOrAlarm()
    }

    private val notificationLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        refreshPermissions()
        advanceToExactAlarmOrFinish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        refreshPermissions()
        if (!isOnboardingCompleted()) {
            startPermissionOnboarding()
        }
        handleAuthIntent(intent)

        setContent {
            RollcallTheme {
                AppNav(
                    viewModel = viewModel,
                    permissionState = permissionState,
                    onRequestLocationPermission = { requestFineOrBackgroundLocation() },
                    onRequestBackgroundLocation = { requestBackgroundLocationWithDialog() },
                    onRequestNotificationPermission = { requestNotificationWithDialog() },
                    onOpenExactAlarmSettings = { openExactAlarmSettingsWithReturn() },
                    onOpenAppSettings = { PermissionHelper.openAppDetailsSettings(this) },
                )

                PermissionOnboardingDialog(
                    step = onboardingStep,
                    onConfirm = { handleOnboardingConfirm() },
                    onDismiss = { handleOnboardingDismiss() },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleAuthIntent(intent)
    }

    private fun handleAuthIntent(intent: Intent?) {
        val accountId = intent?.getStringExtra(LocalNotifier.EXTRA_OPEN_AUTH_ACCOUNT_ID)
        if (!accountId.isNullOrBlank()) {
            intent.removeExtra(LocalNotifier.EXTRA_OPEN_AUTH_ACCOUNT_ID)
            viewModel.selectAccountAndStartAuth(accountId)
        }
    }

    override fun onResume() {
        super.onResume()
        refreshPermissions()
        viewModel.refreshSchedulerState()
        if (awaitingExactAlarmReturn) {
            awaitingExactAlarmReturn = false
            markOnboardingCompleted()
            onboardingStep = OnboardingStep.NONE
        }
    }

    private fun refreshPermissions() {
        permissionState = PermissionHelper.readPermissionState(this)
    }

    private fun startPermissionOnboarding() {
        val state = permissionState
        onboardingStep = when {
            !state.hasFineLocation -> OnboardingStep.EXPLAIN_FINE_LOCATION
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !state.hasBackgroundLocation ->
                OnboardingStep.EXPLAIN_BACKGROUND_LOCATION
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !state.hasPostNotifications ->
                OnboardingStep.EXPLAIN_NOTIFICATIONS
            !state.canScheduleExactAlarms -> OnboardingStep.EXPLAIN_EXACT_ALARM
            else -> {
                markOnboardingCompleted()
                OnboardingStep.NONE
            }
        }
    }

    private fun advanceAfterLocationResult() {
        val state = permissionState
        if (state.hasAnyLocation &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            !state.hasBackgroundLocation
        ) {
            onboardingStep = OnboardingStep.EXPLAIN_BACKGROUND_LOCATION
        } else {
            advanceToNotificationOrAlarm()
        }
    }

    private fun advanceToNotificationOrAlarm() {
        val state = permissionState
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !state.hasPostNotifications) {
            onboardingStep = OnboardingStep.EXPLAIN_NOTIFICATIONS
        } else {
            advanceToExactAlarmOrFinish()
        }
    }

    private fun advanceToExactAlarmOrFinish() {
        val state = permissionState
        if (!state.canScheduleExactAlarms) {
            onboardingStep = OnboardingStep.EXPLAIN_EXACT_ALARM
        } else {
            markOnboardingCompleted()
            onboardingStep = OnboardingStep.NONE
        }
    }

    private fun handleOnboardingConfirm() {
        when (onboardingStep) {
            OnboardingStep.EXPLAIN_FINE_LOCATION -> {
                onboardingStep = OnboardingStep.NONE
                fineLocationLauncher.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION,
                    ),
                )
            }
            OnboardingStep.EXPLAIN_BACKGROUND_LOCATION -> {
                onboardingStep = OnboardingStep.NONE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    backgroundLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                } else {
                    advanceToNotificationOrAlarm()
                }
            }
            OnboardingStep.EXPLAIN_NOTIFICATIONS -> {
                onboardingStep = OnboardingStep.NONE
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    advanceToExactAlarmOrFinish()
                }
            }
            OnboardingStep.EXPLAIN_EXACT_ALARM -> {
                onboardingStep = OnboardingStep.NONE
                openExactAlarmSettingsWithReturn()
            }
            OnboardingStep.NONE -> Unit
        }
    }

    private fun handleOnboardingDismiss() {
        when (onboardingStep) {
            OnboardingStep.EXPLAIN_FINE_LOCATION -> advanceToNotificationOrAlarm()
            OnboardingStep.EXPLAIN_BACKGROUND_LOCATION -> advanceToNotificationOrAlarm()
            OnboardingStep.EXPLAIN_NOTIFICATIONS -> advanceToExactAlarmOrFinish()
            OnboardingStep.EXPLAIN_EXACT_ALARM -> {
                markOnboardingCompleted()
                onboardingStep = OnboardingStep.NONE
            }
            OnboardingStep.NONE -> Unit
        }
    }

    private fun requestFineOrBackgroundLocation() {
        val state = PermissionHelper.readPermissionState(this)
        if (!state.hasFineLocation) {
            onboardingStep = OnboardingStep.EXPLAIN_FINE_LOCATION
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !state.hasBackgroundLocation) {
            onboardingStep = OnboardingStep.EXPLAIN_BACKGROUND_LOCATION
        } else {
            PermissionHelper.openAppDetailsSettings(this)
        }
    }

    private fun requestBackgroundLocationWithDialog() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (!permissionState.hasAnyLocation) {
                onboardingStep = OnboardingStep.EXPLAIN_FINE_LOCATION
            } else {
                onboardingStep = OnboardingStep.EXPLAIN_BACKGROUND_LOCATION
            }
        }
    }

    private fun requestNotificationWithDialog() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            onboardingStep = OnboardingStep.EXPLAIN_NOTIFICATIONS
        }
    }

    private fun openExactAlarmSettingsWithReturn() {
        awaitingExactAlarmReturn = true
        PermissionHelper.openExactAlarmSettings(this)
    }

    private fun isOnboardingCompleted(): Boolean {
        return getSharedPreferences(UI_PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_ONBOARDING_DONE, false)
    }

    private fun markOnboardingCompleted() {
        getSharedPreferences(UI_PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ONBOARDING_DONE, true)
            .apply()
    }

    @Composable
    private fun PermissionOnboardingDialog(
        step: OnboardingStep,
        onConfirm: () -> Unit,
        onDismiss: () -> Unit,
    ) {
        if (step == OnboardingStep.NONE) return

        val (title, body, confirmText) = when (step) {
            OnboardingStep.EXPLAIN_FINE_LOCATION -> Triple(
                "定位权限",
                "用于辅助获取当前校内位置与坐标。",
                "去授权",
            )
            OnboardingStep.EXPLAIN_BACKGROUND_LOCATION -> Triple(
                "后台定位权限",
                "用于在夜间后台任务中读取位置，建议选择「始终允许」。",
                "去设置",
            )
            OnboardingStep.EXPLAIN_NOTIFICATIONS -> Triple(
                "通知权限",
                "用于推送夜间签到结果与异常提醒。",
                "开启通知",
            )
            OnboardingStep.EXPLAIN_EXACT_ALARM -> Triple(
                "精确闹钟权限",
                "用于按设定间隔准时触发自动签到。",
                "去开启",
            )
            OnboardingStep.NONE -> return
        }

        AlertDialog(
            onDismissRequest = onDismiss,
            containerColor = androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerLow,
            title = { Text(title) },
            text = { Text(body) },
            confirmButton = {
                Button(onClick = onConfirm) {
                    Text(confirmText)
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) {
                    Text("暂不")
                }
            },
        )
    }

    companion object {
        private const val UI_PREFS_NAME = "rollcall_ui_prefs"
        private const val KEY_ONBOARDING_DONE = "permission_onboarding_done"
    }
}
