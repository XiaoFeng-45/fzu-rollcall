package cn.fzu.rollcall.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.fzu.rollcall.checkin.CheckinOutcome
import cn.fzu.rollcall.data.AppConfig
import cn.fzu.rollcall.data.WindowSettings
import cn.fzu.rollcall.model.AccountConfig
import cn.fzu.rollcall.model.CheckinRecord
import cn.fzu.rollcall.model.TodayStatus
import cn.fzu.rollcall.model.VacationRange
import cn.fzu.rollcall.ui.theme.RollcallTheme
import kotlinx.coroutines.flow.StateFlow
import java.time.Instant
import java.time.format.DateTimeFormatter

private val TIME_HMS_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

/**
 * 应用首页：展示当前账号今日晚点名倒计时/状态主卡片、自动签到总开关、已配置签到位置与今日摘要。
 *
 * 性能优化：倒计时状态流被下沉至 HeroRollcallCard 内部单独订阅，避免每秒刷新触发整页重组。
 */
@Composable
fun HomeScreen(
    viewModel: MainViewModel,
    permissionState: AppPermissionState,
    onNavigateToSettingsSubPage: (SettingsSubPage?) -> Unit,
    onOpenMapPick: (Double?, Double?, String) -> Unit,
    onRequestLocationPermission: () -> Unit,
    onRequestBackgroundLocation: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onOpenExactAlarmSettings: () -> Unit,
    onOpenAppSettings: () -> Unit,
) {
    val currentAccountId by viewModel.currentAccountId.collectAsStateWithLifecycle()
    val accounts by viewModel.accounts.collectAsStateWithLifecycle()
    val visibleAccounts by viewModel.visibleAccounts.collectAsStateWithLifecycle()
    val enabledAccounts by viewModel.enabledAccounts.collectAsStateWithLifecycle()
    val referenceLocation by viewModel.referenceLocation.collectAsStateWithLifecycle()
    val todayStatus by viewModel.todayStatus.collectAsStateWithLifecycle()
    val statusError by viewModel.statusError.collectAsStateWithLifecycle()
    val authRequiredMessage by viewModel.authRequiredMessage.collectAsStateWithLifecycle()
    val isRefreshingStatus by viewModel.isRefreshingStatus.collectAsStateWithLifecycle()
    val lastOutcome by viewModel.lastOutcome.collectAsStateWithLifecycle()
    val lastOutcomeTimeMillis by viewModel.lastOutcomeTimeMillis.collectAsStateWithLifecycle()
    val isSigningNow by viewModel.isSigningNow.collectAsStateWithLifecycle()
    val isLocating by viewModel.isLocating.collectAsStateWithLifecycle()
    val windowSettings by viewModel.windowSettings.collectAsStateWithLifecycle()
    val autoSignEnabled by viewModel.autoSignEnabled.collectAsStateWithLifecycle()
    val isDegradedToPeriodicWork by viewModel.isDegradedToPeriodicWork.collectAsStateWithLifecycle()
    val matchedVacation by viewModel.matchedVacation.collectAsStateWithLifecycle()
    val historyRecords by viewModel.historyRecords.collectAsStateWithLifecycle()
    val notificationPopup by viewModel.notificationPopup.collectAsStateWithLifecycle()

    notificationPopup?.let { event ->
        AlertDialog(
            onDismissRequest = { viewModel.dismissNotificationPopup() },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = { Text(event.title) },
            text = { Text(event.body) },
            confirmButton = {
                TextButton(onClick = { viewModel.dismissNotificationPopup() }) {
                    Text("知道了")
                }
            },
        )
    }

    val currentAccount = remember(accounts, currentAccountId) {
        accounts.firstOrNull { it.id == currentAccountId } ?: referenceLocation
    }
    val isAccountConfigured = remember(currentAccount) {
        currentAccount.token.isNotBlank() ||
            (currentAccount.username.isNotBlank() && currentAccount.password.isNotBlank())
    }

    LaunchedEffect(enabledAccounts, currentAccountId) {
        if (enabledAccounts.isNotEmpty() && enabledAccounts.none { it.id == currentAccountId }) {
            viewModel.selectAccount(enabledAccounts.first().id)
        }
    }

    LaunchedEffect(currentAccountId, isAccountConfigured) {
        if (isAccountConfigured && todayStatus == null && statusError == null && !isRefreshingStatus) {
            viewModel.refreshStatus()
        }
    }

    val todayBeijing = AppConfig.beijingToday().toString()
    val todayAccountRecord = remember(historyRecords, todayBeijing, currentAccountId) {
        historyRecords.firstOrNull { it.date == todayBeijing && it.accountId == currentAccountId }
    }

    var lastSignedAccountId by remember { mutableStateOf<String?>(null) }
    val scopedLastOutcome = lastOutcome?.takeIf {
        lastSignedAccountId == null || lastSignedAccountId == currentAccountId
    }
    val scopedLastOutcomeTime = lastOutcomeTimeMillis?.takeIf {
        lastSignedAccountId == null || lastSignedAccountId == currentAccountId
    }

    val pillAccounts = remember(enabledAccounts, visibleAccounts) {
        enabledAccounts.ifEmpty { visibleAccounts }
    }
    val isNarrow = LocalConfiguration.current.screenWidthDp < 360
    val bottomClearance = rememberDockClearanceBottom()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 18.dp,
            end = 18.dp,
            top = 14.dp,
            bottom = bottomClearance,
        ),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // 顶部品牌栏 + 账号切换胶囊
        item(key = "home_brand_header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "晚点名助手",
                    style = if (isNarrow) {
                        MaterialTheme.typography.titleLarge
                    } else {
                        MaterialTheme.typography.headlineSmall
                    },
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 10.dp),
                )

                AccountSwitcherPill(
                    accounts = pillAccounts,
                    currentAccountId = currentAccountId,
                    onSelectAccount = { viewModel.selectAccount(it) },
                    onManageAccounts = { onNavigateToSettingsSubPage(SettingsSubPage.ACCOUNTS) },
                )
            }
        }

        // 轻量可折叠权限提醒条（全部开启后自动隐藏）
        if (!permissionState.hasAllRecommended || isDegradedToPeriodicWork) {
            item(key = "permission_banner") {
                CollapsiblePermissionStrip(
                    permissionState = permissionState,
                    isDegradedToPeriodicWork = isDegradedToPeriodicWork,
                    retryIntervalMinutes = windowSettings.retryIntervalMinutes,
                    onRequestLocationPermission = onRequestLocationPermission,
                    onRequestBackgroundLocation = onRequestBackgroundLocation,
                    onRequestNotificationPermission = onRequestNotificationPermission,
                    onOpenExactAlarmSettings = onOpenExactAlarmSettings,
                    onOpenAppSettings = onOpenAppSettings,
                )
            }
        }

        // 晚点名主卡（纯白细边 + 墨黑主 CTA）
        item(key = "hero_rollcall") {
            HeroRollcallCard(
                isAccountConfigured = isAccountConfigured,
                hasEnabledAccounts = enabledAccounts.isNotEmpty(),
                todayStatus = todayStatus,
                statusError = statusError,
                authRequiredMessage = authRequiredMessage,
                isRefreshingStatus = isRefreshingStatus,
                lastOutcome = scopedLastOutcome,
                lastOutcomeTimeMillis = scopedLastOutcomeTime,
                todayAccountRecord = todayAccountRecord,
                matchedVacation = matchedVacation,
                countdownTextFlow = viewModel.countdownText,
                windowSettings = windowSettings,
                isInWindowProvider = { viewModel.isInWindow() },
                isSigningNow = isSigningNow,
                isLocating = isLocating,
                onRefreshStatus = { viewModel.refreshStatus() },
                onSignNow = {
                    lastSignedAccountId = currentAccountId
                    viewModel.signNow()
                },
                onStartInteractiveAuth = { viewModel.startInteractiveAuth(currentAccountId) },
                onOpenAccountSettings = { onNavigateToSettingsSubPage(SettingsSubPage.ACCOUNTS) },
            )
        }

        // 自动签到开关卡
        item(key = "auto_sign_switch") {
            AutoSignToggleCard(
                enabled = autoSignEnabled,
                onCheckedChange = { viewModel.setAutoSignEnabled(it) },
            )
        }

        // 签到位置速览卡
        item(key = "location_summary") {
            LocationSummaryCard(
                referenceLocation = referenceLocation,
                onOpenMapPick = {
                    val initLon = referenceLocation.longitude.takeIf { it.isFinite() && it != 0.0 }
                    val initLat = referenceLocation.latitude.takeIf { it.isFinite() && it != 0.0 }
                    onOpenMapPick(initLon, initLat, referenceLocation.actualLocation.trim())
                },
            )
        }

        // 今日记录 2×2 方格卡
        item(key = "today_result") {
            TodayResultCard(
                account = currentAccount,
                todayStatus = todayStatus,
                lastOutcome = scopedLastOutcome,
                lastOutcomeTimeMillis = scopedLastOutcomeTime,
                todayAccountRecord = todayAccountRecord,
            )
        }
    }
}

private data class MissingPermissionItem(
    val title: String,
    val subtitle: String,
    val actionLabel: String,
    val onAction: () -> Unit,
)

/** 顶部可折叠权限状态横幅：存在缺失通知/精确闹钟或降级调度时提醒并引导授权。 */
@Composable
private fun CollapsiblePermissionStrip(
    permissionState: AppPermissionState,
    isDegradedToPeriodicWork: Boolean,
    retryIntervalMinutes: Int,
    onRequestLocationPermission: () -> Unit,
    onRequestBackgroundLocation: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onOpenExactAlarmSettings: () -> Unit,
    onOpenAppSettings: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }

    val missingItems = buildList {
        if (!permissionState.hasFineLocation) {
            add(
                MissingPermissionItem(
                    title = if (permissionState.hasCoarseLocation) "精确位置" else "定位权限",
                    subtitle = "用于获取当前定位",
                    actionLabel = "去授权",
                    onAction = onRequestLocationPermission,
                ),
            )
        } else if (!permissionState.hasBackgroundLocation) {
            add(
                MissingPermissionItem(
                    title = "后台定位",
                    subtitle = "用于夜间后台定位服务",
                    actionLabel = "去设置",
                    onAction = onRequestBackgroundLocation,
                ),
            )
        }

        if (!permissionState.canScheduleExactAlarms || isDegradedToPeriodicWork) {
            add(
                MissingPermissionItem(
                    title = "精确闹钟",
                    subtitle = "确保每 $retryIntervalMinutes 分钟准时触发",
                    actionLabel = "去开启",
                    onAction = onOpenExactAlarmSettings,
                ),
            )
        }

        if (!permissionState.hasPostNotifications) {
            add(
                MissingPermissionItem(
                    title = "通知权限",
                    subtitle = "接收签到结果提醒",
                    actionLabel = "开启",
                    onAction = onRequestNotificationPermission,
                ),
            )
        }
    }

    if (missingItems.isEmpty()) return

    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        label = "permChevron",
    )
    val statusColors = RollcallTheme.statusColors

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = statusColors.waitingContainer,
        border = BorderStroke(1.dp, statusColors.waiting.copy(alpha = 0.22f)),
        shadowElevation = 0.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(20.dp)
                            .background(statusColors.onWaitingContainer, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = missingItems.size.toString(),
                            color = statusColors.waitingContainer,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Text(
                        text = "项权限待开启",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = statusColors.onWaitingContainer,
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = if (expanded) "收起" else "查看",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = statusColors.onWaitingContainer,
                    )
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = if (expanded) "收起" else "展开",
                        tint = statusColors.waiting,
                        modifier = Modifier
                            .size(16.dp)
                            .rotate(chevronRotation),
                    )
                }
            }

            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 12.dp, end = 12.dp, bottom = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    missingItems.forEach { item ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    MaterialTheme.colorScheme.surfaceContainerLow,
                                    RoundedCornerShape(14.dp),
                                )
                                .padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(1.dp),
                            ) {
                                Text(
                                    text = item.title,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = item.subtitle,
                                    fontSize = 11.5.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Button(
                                onClick = item.onAction,
                                shape = RoundedCornerShape(50),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                ),
                                elevation = ButtonDefaults.buttonElevation(
                                    defaultElevation = 0.dp,
                                    pressedElevation = 0.dp,
                                ),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                modifier = Modifier.height(30.dp),
                            ) {
                                Text(
                                    text = item.actionLabel,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TextButton(
                            onClick = onOpenAppSettings,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            modifier = Modifier.height(30.dp),
                        ) {
                            Text(
                                text = "应用权限设置",
                                fontSize = 12.sp,
                                color = statusColors.onWaitingContainer,
                            )
                        }
                    }
                }
            }
        }
    }
}

private data class HeroPillStyle(
    val container: Color,
    val onContainer: Color,
    val dot: Color,
)

private data class HeroSpec(
    val pill: HeroPillStyle,
    val pillText: String,
    val kicker: String,
    val mainText: String,
    val mainIsMono: Boolean,
    val mainAccentColor: Color? = null,
    val subtitle: String? = null,
)

/** 首页核心晚点名主卡片：内部独立订阅倒计时流，展示今日状态、剩余时间与「立即签到」主按钮。 */
@Composable
private fun HeroRollcallCard(
    isAccountConfigured: Boolean,
    hasEnabledAccounts: Boolean,
    todayStatus: TodayStatus?,
    statusError: String?,
    authRequiredMessage: String?,
    isRefreshingStatus: Boolean,
    lastOutcome: CheckinOutcome?,
    lastOutcomeTimeMillis: Long?,
    todayAccountRecord: CheckinRecord?,
    matchedVacation: VacationRange?,
    countdownTextFlow: StateFlow<String>,
    windowSettings: WindowSettings,
    isInWindowProvider: () -> Boolean,
    isSigningNow: Boolean,
    isLocating: Boolean,
    onRefreshStatus: () -> Unit,
    onSignNow: () -> Unit,
    onStartInteractiveAuth: () -> Unit,
    onOpenAccountSettings: () -> Unit,
) {
    val countdownText by countdownTextFlow.collectAsStateWithLifecycle()
    val inWindow = remember(countdownText, windowSettings) { isInWindowProvider() }
    val statusColors = RollcallTheme.statusColors
    val confirmedTimeText = remember(todayStatus, lastOutcomeTimeMillis, todayAccountRecord) {
        extractConfirmedTimeText(todayStatus, lastOutcomeTimeMillis, todayAccountRecord)
    }

    val isSchoolSigned = todayStatus?.state == CheckinRecord.STATE_SUCCESS ||
        todayStatus?.state == CheckinRecord.STATE_PROCESSING ||
        lastOutcome is CheckinOutcome.Success ||
        lastOutcome is CheckinOutcome.AlreadyDone ||
        (todayStatus == null && (todayAccountRecord?.state == CheckinRecord.STATE_SUCCESS ||
            todayAccountRecord?.state == CheckinRecord.STATE_PROCESSING))

    val vacationName = when {
        matchedVacation != null -> matchedVacation.name.ifBlank {
            "${matchedVacation.start} 至 ${matchedVacation.end}"
        }
        lastOutcome is CheckinOutcome.VacationSkipped -> lastOutcome.rangeName
        else -> null
    }
    val hasSkipReason = todayStatus != null && todayStatus.skipReason.isNotEmpty()
    val needsInteractiveAuth = isAccountConfigured &&
        (authRequiredMessage != null || lastOutcome is CheckinOutcome.AuthRequired)
    val hasErrorOutcome = lastOutcome is CheckinOutcome.Failed ||
        lastOutcome is CheckinOutcome.LocationOutOfRange ||
        lastOutcome is CheckinOutcome.NeedManualCheck ||
        (isAccountConfigured && statusError != null && !needsInteractiveAuth)

    val successPill = HeroPillStyle(
        container = statusColors.successContainer,
        onContainer = statusColors.onSuccessContainer,
        dot = statusColors.success,
    )
    val waitingPill = HeroPillStyle(
        container = statusColors.waitingContainer,
        onContainer = statusColors.onWaitingContainer,
        dot = statusColors.waiting,
    )
    val failedPill = HeroPillStyle(
        container = statusColors.failedContainer,
        onContainer = statusColors.onFailedContainer,
        dot = statusColors.failed,
    )
    val skippedPill = HeroPillStyle(
        container = statusColors.skippedContainer,
        onContainer = statusColors.onSkippedContainer,
        dot = statusColors.skipped,
    )
    val neutralPill = HeroPillStyle(
        container = MaterialTheme.colorScheme.surfaceContainer,
        onContainer = MaterialTheme.colorScheme.onSurface,
        dot = MaterialTheme.colorScheme.primary,
    )

    val hero = when {
        vacationName != null -> HeroSpec(
            pill = skippedPill,
            pillText = "假期跳过",
            kicker = matchedVacation?.let { "${it.start} 至 ${it.end}" } ?: "今日免打扰",
            mainText = vacationName,
            mainIsMono = false,
        )
        isSchoolSigned -> {
            val isProcessing = todayStatus?.state == CheckinRecord.STATE_PROCESSING ||
                todayAccountRecord?.state == CheckinRecord.STATE_PROCESSING
            HeroSpec(
                pill = if (isProcessing) waitingPill else successPill,
                pillText = if (isProcessing) "处理中" else "已签到",
                kicker = if (isProcessing) "等待学校确认" else "今日晚点名已完成",
                mainText = if (isProcessing) "签到处理中" else "今晚已签到",
                mainIsMono = false,
                subtitle = confirmedTimeText?.let { "确认于 $it" },
            )
        }
        hasSkipReason -> {
            val rawSkip = todayStatus!!.skipReason
            val skipTitle = when {
                rawSkip.contains("无需签到") -> "今晚无需签到"
                rawSkip.contains("暂无") || rawSkip.contains("未返回今日签到计划") -> "今日暂无晚点名计划"
                else -> rawSkip
            }
            val pillLabel = if (skipTitle.contains("暂无")) "暂无计划" else "无需签到"
            HeroSpec(
                pill = skippedPill,
                pillText = pillLabel,
                kicker = "今日状态",
                mainText = skipTitle,
                mainIsMono = false,
            )
        }
        needsInteractiveAuth -> HeroSpec(
            pill = waitingPill,
            pillText = "需要认证",
            kicker = "当前登录触发短信或安全验证",
            mainText = "需完成短信认证",
            mainIsMono = false,
            mainAccentColor = statusColors.waiting,
        )
        hasErrorOutcome -> {
            val isManualCheck = lastOutcome is CheckinOutcome.NeedManualCheck
            val reason = when (lastOutcome) {
                is CheckinOutcome.Failed -> lastOutcome.message
                is CheckinOutcome.LocationOutOfRange -> "当前配置坐标不在签到范围内"
                is CheckinOutcome.NeedManualCheck -> lastOutcome.message
                else -> statusError ?: "状态查询失败"
            }
            HeroSpec(
                pill = if (isManualCheck) waitingPill else failedPill,
                pillText = if (isManualCheck) "需核实" else "异常",
                kicker = "请前往智汇福大核实",
                mainText = if (isManualCheck) "需手动核实" else "状态异常",
                mainIsMono = false,
                mainAccentColor = if (isManualCheck) statusColors.waiting else statusColors.failed,
                subtitle = reason,
            )
        }
        inWindow -> HeroSpec(
            pill = successPill,
            pillText = "窗口进行中",
            kicker = "${windowSettings.startTime}–${windowSettings.endTime} 开放",
            mainText = "可立即签到",
            mainIsMono = false,
            subtitle = if (!isAccountConfigured) "请先配置账号" else null,
        )
        countdownText.startsWith("距窗口开启还剩") -> {
            val rawCountdown = countdownText.removePrefix("距窗口开启还剩").trim()
            HeroSpec(
                pill = waitingPill,
                pillText = "等待开启",
                kicker = "距 ${windowSettings.startTime} 开启",
                mainText = rawCountdown,
                mainIsMono = true,
            )
        }
        else -> HeroSpec(
            pill = neutralPill,
            pillText = "已结束",
            kicker = "${windowSettings.startTime}–${windowSettings.endTime}",
            mainText = "今日窗口已结束",
            mainIsMono = false,
        )
    }

    val buttonEnabled = inWindow && !isSigningNow && isAccountConfigured &&
        hasEnabledAccounts && matchedVacation == null
    val needsAccountSetup = !isAccountConfigured || !hasEnabledAccounts

    val showOutcomeBanner = lastOutcome != null && !hasErrorOutcome
    val outcomeMessage = when (lastOutcome) {
        is CheckinOutcome.Success -> lastOutcome.message
        CheckinOutcome.AlreadyDone -> "今日已签到"
        is CheckinOutcome.Skipped -> lastOutcome.reason
        is CheckinOutcome.VacationSkipped -> "命中假期 ${lastOutcome.rangeName}"
        CheckinOutcome.LocationOutOfRange -> "坐标不在签到范围内"
        is CheckinOutcome.AuthRequired -> lastOutcome.message
        is CheckinOutcome.NeedManualCheck -> lastOutcome.message
        is CheckinOutcome.Failed -> lastOutcome.message
        null -> null
    }

    val heroShape = RoundedCornerShape(24.dp)
    Surface(
        shape = heroShape,
        shadowElevation = 0.dp,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            if (hasErrorOutcome) 1.dp else 0.8.dp,
            if (hasErrorOutcome) {
                statusColors.failed.copy(alpha = 0.42f)
            } else {
                RollcallTheme.hairline
            },
        ),
        modifier = Modifier
            .fillMaxWidth()
            .shadow(
                elevation = RollcallTheme.cardShadowElevation,
                shape = heroShape,
                clip = false,
                ambientColor = RollcallTheme.cardShadowAmbient,
                spotColor = RollcallTheme.cardShadowSpot,
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // 顶行：状态胶囊 + 刷新按钮
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = hero.pill.container,
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .background(hero.pill.dot, CircleShape),
                        )
                        Text(
                            text = hero.pillText,
                            fontSize = 12.5.sp,
                            lineHeight = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = hero.pill.onContainer,
                        )
                    }
                }

                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .border(0.8.dp, RollcallTheme.hairline, CircleShape)
                        .clickable(enabled = !isRefreshingStatus && isAccountConfigured) {
                            onRefreshStatus()
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    if (isRefreshingStatus) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "刷新状态",
                            tint = MaterialTheme.colorScheme.onSurface.copy(
                                alpha = if (isAccountConfigured) 0.85f else 0.32f,
                            ),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }

            // 中央主视觉焦点（居中对称排版，增强主卡视觉聚焦）
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = hero.kicker,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = hero.mainText,
                    fontSize = if (hero.mainIsMono) 40.sp else 27.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = if (hero.mainIsMono) FontFamily.Monospace else FontFamily.Default,
                    style = MaterialTheme.typography.headlineLarge.copy(
                        fontFeatureSettings = "tnum",
                        lineHeight = if (hero.mainIsMono) 46.sp else 34.sp,
                        letterSpacing = if (hero.mainIsMono) 1.sp else (-0.4).sp,
                    ),
                    color = hero.mainAccentColor ?: MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!hero.subtitle.isNullOrBlank()) {
                    Text(
                        text = hero.subtitle,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        color = if (hasErrorOutcome) {
                            hero.mainAccentColor ?: statusColors.failed
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (showOutcomeBanner && !outcomeMessage.isNullOrBlank()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            MaterialTheme.colorScheme.background,
                            RoundedCornerShape(12.dp),
                        )
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                ) {
                    Text(
                        text = outcomeMessage,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                }
            }

            // 主操作 CTA（墨黑主色）
            val ctaEnabled = needsAccountSetup || needsInteractiveAuth || buttonEnabled
            Button(
                onClick = {
                    when {
                        needsAccountSetup -> onOpenAccountSettings()
                        needsInteractiveAuth -> onStartInteractiveAuth()
                        else -> onSignNow()
                    }
                },
                enabled = ctaEnabled,
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    disabledContainerColor = if (isSigningNow) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.85f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainer
                    },
                    disabledContentColor = if (isSigningNow) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                ),
                elevation = ButtonDefaults.buttonElevation(
                    defaultElevation = 0.dp,
                    pressedElevation = 0.dp,
                    disabledElevation = 0.dp,
                ),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 50.dp),
            ) {
                if (isSigningNow) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(17.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isLocating) "定位中…" else "签到中…",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                } else {
                    val label = when {
                        !isAccountConfigured -> "配置账号"
                        !hasEnabledAccounts -> "启用账号"
                        needsInteractiveAuth -> "立即验证"
                        matchedVacation != null -> "假期跳过中"
                        !inWindow -> "等待窗口开启"
                        isSchoolSigned -> "重新核查"
                        else -> "立即签到"
                    }
                    if (buttonEnabled && !isSchoolSigned && !needsInteractiveAuth) {
                        Icon(
                            imageVector = Icons.Rounded.Check,
                            contentDescription = null,
                            modifier = Modifier
                                .padding(end = 6.dp)
                                .size(17.dp),
                        )
                    }
                    Text(
                        text = label,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

/** 极简定制墨黑圆角开关，替代偏厚重的默认控件以保持首页视觉轻盈。 */
@Composable
private fun InkToggleSwitch(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val trackColor by animateColorAsState(
        targetValue = if (checked) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.surfaceContainerHighest
        },
        animationSpec = tween(durationMillis = 180),
        label = "inkSwitchTrack",
    )
    val thumbOffset by animateDpAsState(
        targetValue = if (checked) 23.dp else 3.dp,
        animationSpec = tween(durationMillis = 180),
        label = "inkSwitchThumb",
    )
    val thumbColor = if (checked) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.surfaceContainerLowest
    }

    Box(
        modifier = modifier
            .size(width = 48.dp, height = 28.dp)
            .clip(CircleShape)
            .background(trackColor)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Switch,
                onClick = { onCheckedChange(!checked) },
            ),
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            modifier = Modifier
                .offset(x = thumbOffset)
                .size(22.dp)
                .shadow(
                    elevation = 2.dp,
                    shape = CircleShape,
                    clip = false,
                    ambientColor = Color(0x22000000),
                    spotColor = Color(0x28000000),
                )
                .background(thumbColor, CircleShape),
        )
    }
}

/** 首页自动签到总开关卡片：控制全局 AlarmManager / WorkManager 自动调度启停。 */
@Composable
private fun AutoSignToggleCard(
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    val statusColors = RollcallTheme.statusColors
    val cardShape = RoundedCornerShape(22.dp)

    Card(
        shape = cardShape,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        border = BorderStroke(0.8.dp, RollcallTheme.hairline),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier
            .fillMaxWidth()
            .shadow(
                elevation = RollcallTheme.cardShadowElevation,
                shape = cardShape,
                clip = false,
                ambientColor = RollcallTheme.cardShadowAmbient,
                spotColor = RollcallTheme.cardShadowSpot,
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(42.dp)
                        .background(
                            MaterialTheme.colorScheme.surfaceContainer,
                            RoundedCornerShape(14.dp),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Alarm,
                        contentDescription = null,
                        tint = if (enabled) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(21.dp),
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "自动签到",
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (enabled) {
                            statusColors.successContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainer
                        },
                    ) {
                        Text(
                            text = if (enabled) "已开启" else "已暂停",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (enabled) {
                                statusColors.onSuccessContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                        )
                    }
                }
            }

            InkToggleSwitch(
                checked = enabled,
                onCheckedChange = onCheckedChange,
            )
        }
    }
}

/** 首页签到位置卡片：展示已配置的在校地址与配置状态，右侧直达离线校园地图选点。 */
@Composable
private fun LocationSummaryCard(
    referenceLocation: AccountConfig,
    onOpenMapPick: () -> Unit,
) {
    val statusColors = RollcallTheme.statusColors
    val refAddress = referenceLocation.actualLocation.ifBlank { "未设置签到位置" }
    val hasRefCoords = referenceLocation.longitude.isFinite() &&
        referenceLocation.latitude.isFinite() &&
        (referenceLocation.longitude != 0.0 || referenceLocation.latitude != 0.0)
    val cardShape = RoundedCornerShape(22.dp)

    Card(
        shape = cardShape,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        border = BorderStroke(0.8.dp, RollcallTheme.hairline),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier
            .fillMaxWidth()
            .shadow(
                elevation = RollcallTheme.cardShadowElevation,
                shape = cardShape,
                clip = false,
                ambientColor = RollcallTheme.cardShadowAmbient,
                spotColor = RollcallTheme.cardShadowSpot,
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.LocationOn,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(19.dp),
                    )
                    Text(
                        text = "签到位置",
                        fontSize = 15.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (hasRefCoords) {
                            statusColors.successContainer
                        } else {
                            statusColors.waitingContainer
                        },
                    ) {
                        Text(
                            text = if (hasRefCoords) "✓ 已配置" else "待选点",
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (hasRefCoords) {
                                statusColors.onSuccessContainer
                            } else {
                                statusColors.onWaitingContainer
                            },
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                        )
                    }
                }

                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable { onOpenMapPick() }
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    Text(
                        text = "地图选点",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }

            Text(
                text = refAddress,
                fontSize = 15.5.sp,
                lineHeight = 22.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 首页今日签到记录摘要卡片：网格化展示最新执行时间、当前账号、执行状态与学校状态。 */
@Composable
private fun TodayResultCard(
    account: AccountConfig,
    todayStatus: TodayStatus?,
    lastOutcome: CheckinOutcome?,
    lastOutcomeTimeMillis: Long?,
    todayAccountRecord: CheckinRecord?,
) {
    val statusColors = RollcallTheme.statusColors
    val displayName = accountDisplayLabel(account)

    val effectiveTimeMs = lastOutcomeTimeMillis ?: todayAccountRecord?.createdAt
    val timeText = effectiveTimeMs?.let {
        Instant.ofEpochMilli(it)
            .atZone(AppConfig.ZONE_BEIJING)
            .format(TIME_HMS_FORMATTER)
    } ?: "—"

    val outcomeStateLabel = when (lastOutcome) {
        is CheckinOutcome.Success -> "签到成功"
        CheckinOutcome.AlreadyDone -> "已签到"
        is CheckinOutcome.Skipped -> "已跳过"
        is CheckinOutcome.VacationSkipped -> "假期跳过"
        CheckinOutcome.LocationOutOfRange -> "位置越界"
        is CheckinOutcome.AuthRequired -> "需短信认证"
        is CheckinOutcome.NeedManualCheck -> "需核实"
        is CheckinOutcome.Failed -> "失败"
        null -> when (todayAccountRecord?.state) {
            CheckinRecord.STATE_SUCCESS -> "签到成功"
            CheckinRecord.STATE_PROCESSING -> "处理中"
            CheckinRecord.STATE_FAILED -> "失败"
            CheckinRecord.STATE_SKIPPED, CheckinRecord.STATE_VACATION -> "已跳过"
            else -> "待执行"
        }
    }

    val schoolCheckText = when (todayStatus?.state) {
        CheckinRecord.STATE_SUCCESS -> "已确认"
        CheckinRecord.STATE_PROCESSING -> "处理中"
        CheckinRecord.STATE_FAILED -> "未通过"
        null -> if (todayStatus != null) {
            val skip = todayStatus.skipReason
            when {
                skip.contains("暂无") || skip.contains("未返回今日签到计划") -> "暂无计划"
                skip.contains("无需") -> "无需签到"
                skip.isNotEmpty() -> skip.take(6)
                else -> "待签到"
            }
        } else {
            "等待触发"
        }
        else -> todayStatus.state
    }

    val (pillBg, pillFg, pillLabel) = when {
        lastOutcome is CheckinOutcome.Success ||
            lastOutcome is CheckinOutcome.AlreadyDone ||
            todayAccountRecord?.state == CheckinRecord.STATE_SUCCESS ||
            todayStatus?.state == CheckinRecord.STATE_SUCCESS ->
            Triple(statusColors.successContainer, statusColors.onSuccessContainer, "已签到")
        lastOutcome is CheckinOutcome.AuthRequired ->
            Triple(statusColors.waitingContainer, statusColors.onWaitingContainer, "待认证")
        lastOutcome is CheckinOutcome.NeedManualCheck ||
            todayAccountRecord?.state == CheckinRecord.STATE_PROCESSING ||
            todayStatus?.state == CheckinRecord.STATE_PROCESSING ->
            Triple(statusColors.waitingContainer, statusColors.onWaitingContainer, "处理中")
        lastOutcome is CheckinOutcome.Failed ||
            lastOutcome is CheckinOutcome.LocationOutOfRange ||
            todayAccountRecord?.state == CheckinRecord.STATE_FAILED ->
            Triple(statusColors.failedContainer, statusColors.onFailedContainer, "异常")
        lastOutcome is CheckinOutcome.Skipped ||
            lastOutcome is CheckinOutcome.VacationSkipped ||
            todayAccountRecord?.state == CheckinRecord.STATE_SKIPPED ||
            todayAccountRecord?.state == CheckinRecord.STATE_VACATION ->
            Triple(statusColors.skippedContainer, statusColors.onSkippedContainer, "已跳过")
        else ->
            Triple(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.colorScheme.onSurfaceVariant, "待执行")
    }

    val badgeColor = when {
        lastOutcome is CheckinOutcome.Success ||
            lastOutcome is CheckinOutcome.AlreadyDone ||
            todayAccountRecord?.state == CheckinRecord.STATE_SUCCESS ||
            todayStatus?.state == CheckinRecord.STATE_SUCCESS ->
            statusColors.success
        lastOutcome is CheckinOutcome.AuthRequired ||
            lastOutcome is CheckinOutcome.NeedManualCheck ||
            todayAccountRecord?.state == CheckinRecord.STATE_PROCESSING ||
            todayStatus?.state == CheckinRecord.STATE_PROCESSING ->
            statusColors.waiting
        lastOutcome is CheckinOutcome.Failed ||
            lastOutcome is CheckinOutcome.LocationOutOfRange ||
            todayAccountRecord?.state == CheckinRecord.STATE_FAILED ->
            statusColors.failed
        else -> MaterialTheme.colorScheme.onSurface
    }

    val cardShape = RoundedCornerShape(22.dp)
    Card(
        shape = cardShape,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        border = BorderStroke(0.8.dp, RollcallTheme.hairline),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier
            .fillMaxWidth()
            .shadow(
                elevation = RollcallTheme.cardShadowElevation,
                shape = cardShape,
                clip = false,
                ambientColor = RollcallTheme.cardShadowAmbient,
                spotColor = RollcallTheme.cardShadowSpot,
            ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "今日记录",
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Surface(
                    shape = RoundedCornerShape(50),
                    color = pillBg,
                ) {
                    Text(
                        text = pillLabel,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = pillFg,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    RecordGridCell(
                        label = "执行时间",
                        value = timeText,
                        isMonospace = true,
                        modifier = Modifier.weight(1f),
                    )
                    RecordGridCell(
                        label = "当前账号",
                        value = displayName,
                        modifier = Modifier.weight(1f),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    RecordGridCell(
                        label = "执行状态",
                        value = outcomeStateLabel,
                        valueColor = badgeColor,
                        modifier = Modifier.weight(1f),
                    )
                    RecordGridCell(
                        label = "学校状态",
                        value = schoolCheckText,
                        valueColor = when (todayStatus?.state) {
                            CheckinRecord.STATE_SUCCESS -> statusColors.success
                            CheckinRecord.STATE_PROCESSING -> statusColors.waiting
                            CheckinRecord.STATE_FAILED -> statusColors.failed
                            else -> MaterialTheme.colorScheme.onSurface
                        },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun RecordGridCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = MaterialTheme.colorScheme.onSurface,
    isMonospace: Boolean = false,
) {
    Column(
        modifier = modifier
            .background(
                MaterialTheme.colorScheme.surfaceContainer,
                RoundedCornerShape(16.dp),
            )
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            fontSize = 14.5.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = if (isMonospace) FontFamily.Monospace else FontFamily.Default,
            color = valueColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun extractConfirmedTimeText(
    todayStatus: TodayStatus?,
    lastOutcomeTimeMillis: Long?,
    todayAccountRecord: CheckinRecord?,
): String? {
    val statusMap = todayStatus?.initData?.get("statusData") as? Map<*, *>
    val candidateKeys = listOf(
        "FClockTime",
        "clockTime",
        "FCreateTime",
        "createTime",
        "FTime",
        "time",
        "signTime",
    )
    for (key in candidateKeys) {
        val raw = statusMap?.get(key)?.toString()?.trim()
        if (!raw.isNullOrEmpty() && raw != "null") {
            return raw
        }
    }
    val ts = lastOutcomeTimeMillis
        ?: todayAccountRecord?.takeIf {
            it.state == CheckinRecord.STATE_SUCCESS || it.state == CheckinRecord.STATE_PROCESSING
        }?.createdAt
    return ts?.let {
        Instant.ofEpochMilli(it)
            .atZone(AppConfig.ZONE_BEIJING)
            .format(TIME_HMS_FORMATTER)
    }
}
