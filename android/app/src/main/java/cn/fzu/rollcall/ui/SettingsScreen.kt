package cn.fzu.rollcall.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.fzu.rollcall.BuildConfig
import cn.fzu.rollcall.data.AppConfig
import cn.fzu.rollcall.data.WindowSettings
import cn.fzu.rollcall.location.LocationResult
import cn.fzu.rollcall.model.AccountConfig
import cn.fzu.rollcall.model.VacationRange
import cn.fzu.rollcall.ui.theme.RollcallTheme
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale

private val RETRY_INTERVAL_OPTIONS = listOf(1, 2, 5, 10, 15)

/**
 * 设置页总控容器：在设置主页（SettingsHubScreen）与 6 个二级配置子页之间执行平滑过渡动画，
 * 并统一处理系统返回键回到主页。
 */
@Composable
fun SettingsScreen(
    viewModel: MainViewModel,
    permissionState: AppPermissionState,
    activeSubPage: SettingsSubPage?,
    onSelectSubPage: (SettingsSubPage?) -> Unit,
    mapPickResult: MapPickSelection?,
    onConsumeMapPickResult: () -> Unit,
    onOpenMapPick: (Double?, Double?, String) -> Unit,
    onShowMessage: (String) -> Unit,
    onOpenExactAlarmSettings: () -> Unit,
) {
    val visibleAccounts by viewModel.visibleAccounts.collectAsStateWithLifecycle()
    val rollcallPrimaryAccounts by viewModel.rollcallPrimaryAccounts.collectAsStateWithLifecycle()
    val groupAName by viewModel.groupAName.collectAsStateWithLifecycle()
    val groupBName by viewModel.groupBName.collectAsStateWithLifecycle()
    val seatUiState by viewModel.seatUiState.collectAsStateWithLifecycle()
    val currentAccountId by viewModel.currentAccountId.collectAsStateWithLifecycle()
    val referenceLocation by viewModel.referenceLocation.collectAsStateWithLifecycle()
    val windowSettings by viewModel.windowSettings.collectAsStateWithLifecycle()
    val windowValidationErrors by viewModel.windowValidationErrors.collectAsStateWithLifecycle()
    val autoSignEnabled by viewModel.autoSignEnabled.collectAsStateWithLifecycle()
    val isDegradedToPeriodicWork by viewModel.isDegradedToPeriodicWork.collectAsStateWithLifecycle()
    val localNotifyEnabled by viewModel.localNotifyEnabled.collectAsStateWithLifecycle()
    val vacationRanges by viewModel.vacationRanges.collectAsStateWithLifecycle()
    val vacationNotify by viewModel.vacationNotify.collectAsStateWithLifecycle()
    val currentLocation by viewModel.currentLocation.collectAsStateWithLifecycle()
    val isLocating by viewModel.isLocating.collectAsStateWithLifecycle()

    val manualLocFocusRequester = remember { FocusRequester() }
    var showSeatFavoritesSheet by remember { mutableStateOf(false) }
    var renamingGroupId by remember { mutableStateOf<String?>(null) }
    var addingToGroupId by remember { mutableStateOf<String?>(null) }
    var editingAccountId by remember { mutableStateOf<String?>(null) }

    if (showSeatFavoritesSheet) {
        SeatFavoritesManageSheet(
            favorites = seatUiState.favorites,
            prioritySeats = seatUiState.prioritySeats,
            onAddToPriority = { viewModel.addSeatToPriority(it) },
            onMovePriority = { index, delta -> viewModel.movePrioritySeat(index, delta) },
            onRemovePriority = { index -> viewModel.removePrioritySeat(index) },
            onRemoveFavorite = { seat -> viewModel.toggleSeatFavorite(seat) },
            onDismiss = { showSeatFavoritesSheet = false },
        )
    }

    addingToGroupId?.let { targetGroup ->
        val groupLabel = if (targetGroup == AccountConfig.GROUP_B) groupBName else groupAName
        val nextId = viewModel.nextAddableAccountIdInGroup(targetGroup)
        val defaultName = nextId?.let { AccountConfig.defaultDisplayName(it) } ?: "新成员"
        AccountAddDialog(
            groupName = groupLabel,
            suggestedName = defaultName,
            onDismiss = { addingToGroupId = null },
            onConfirmAdd = { name, username, password ->
                val (addedId, errs) = viewModel.addAccountToGroupWithConfig(
                    groupId = targetGroup,
                    displayName = name,
                    username = username,
                    password = password,
                )
                if (errs.isEmpty() && addedId != null) {
                    addingToGroupId = null
                    onShowMessage("已添加到$groupLabel")
                }
                errs
            },
        )
    }

    editingAccountId?.let { targetId ->
        val editingAcc = visibleAccounts.firstOrNull { it.id == targetId }
        if (editingAcc == null) {
            editingAccountId = null
        } else {
            AccountEditDialog(
                account = editingAcc,
                canRemove = !editingAcc.isGroupPrimary,
                isTrustedSession = viewModel.isAccountTrusted(editingAcc.id),
                onDismiss = { editingAccountId = null },
                onSaveAccount = { updated ->
                    val errs = viewModel.saveAccount(updated)
                    if (errs.isEmpty()) {
                        editingAccountId = null
                        onShowMessage("已保存账号")
                    }
                    errs
                },
                onStartSmsAuth = { candidate ->
                    if (candidate.username.isNotBlank() && candidate.password.isNotBlank()) {
                        viewModel.saveAccount(candidate)
                    }
                    editingAccountId = null
                    viewModel.startInteractiveAuth(editingAcc.id)
                },
                onRemoveAccount = {
                    val removed = viewModel.removeAccount(editingAcc.id)
                    editingAccountId = null
                    onShowMessage(if (removed) "已移除账号" else "分组主账号不可移除")
                },
            )
        }
    }

    renamingGroupId?.let { targetGroup ->
        val currentName = if (targetGroup == AccountConfig.GROUP_B) groupBName else groupAName
        var draftGroupName by remember(targetGroup, currentName) { mutableStateOf(currentName) }
        AlertDialog(
            onDismissRequest = { renamingGroupId = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = { Text("修改分组名称") },
            text = {
                OutlinedTextField(
                    value = draftGroupName,
                    onValueChange = { if (it.length <= 12) draftGroupName = it },
                    label = { Text("分组名称") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.renameGroup(targetGroup, draftGroupName)
                        renamingGroupId = null
                        onShowMessage("已更新分组名称")
                    },
                    shape = RoundedCornerShape(50),
                ) {
                    Text("保存")
                }
            },
            dismissButton = {
                TextButton(onClick = { renamingGroupId = null }) {
                    Text("取消")
                }
            },
        )
    }

    BackHandler(enabled = activeSubPage != null) {
        onSelectSubPage(null)
    }

    AnimatedContent(
        targetState = activeSubPage,
        transitionSpec = {
            val enteringSubPage = targetState != null && initialState == null
            if (enteringSubPage) {
                (slideInHorizontally(tween(220)) { it / 4 } + fadeIn(tween(180))) togetherWith
                    (slideOutHorizontally(tween(220)) { -it / 6 } + fadeOut(tween(140)))
            } else if (targetState == null && initialState != null) {
                (slideInHorizontally(tween(220)) { -it / 6 } + fadeIn(tween(180))) togetherWith
                    (slideOutHorizontally(tween(220)) { it / 4 } + fadeOut(tween(140)))
            } else {
                fadeIn(tween(180)) togetherWith fadeOut(tween(140))
            }
        },
        label = "settingsSubPageTransition",
        modifier = Modifier.fillMaxSize(),
    ) { subPage ->
        if (subPage == null) {
            SettingsHubScreen(
                rollcallPrimaryAccounts = rollcallPrimaryAccounts,
                totalAccountCount = visibleAccounts.size,
                groupAName = groupAName,
                groupBName = groupBName,
                seatFavoritesCount = seatUiState.favorites.size,
                seatPriorityCount = seatUiState.prioritySeats.size,
                currentAccountId = currentAccountId,
                referenceLocation = referenceLocation,
                windowSettings = windowSettings,
                autoSignEnabled = autoSignEnabled,
                isDegradedToPeriodicWork = isDegradedToPeriodicWork,
                vacationRanges = vacationRanges,
                localNotifyEnabled = localNotifyEnabled,
                hasNotificationPermission = permissionState.hasPostNotifications,
                onSelectAccount = { viewModel.selectAccount(it) },
                onOpenSubPage = onSelectSubPage,
                onOpenSeatFavorites = { showSeatFavoritesSheet = true },
            )
        } else {
            SettingsSubPageContainer(
                subPage = subPage,
                rollcallPrimaryAccounts = rollcallPrimaryAccounts,
                groupAName = groupAName,
                groupBName = groupBName,
                currentAccountId = currentAccountId,
                onBack = { onSelectSubPage(null) },
                onSelectAccount = { viewModel.selectAccount(it) },
                onManageAccounts = { onSelectSubPage(SettingsSubPage.ACCOUNTS) },
            ) {
                when (subPage) {
                    SettingsSubPage.LOCATION -> {
                        item(key = "sub_location") {
                            LocationSettingsContent(
                                referenceLocation = referenceLocation,
                                currentLocation = currentLocation,
                                isLocating = isLocating,
                                hasLocationPermission = permissionState.hasAnyLocation,
                                manualFocusRequester = manualLocFocusRequester,
                                mapPickResult = mapPickResult,
                                onConsumeMapPickResult = onConsumeMapPickResult,
                                onLocate = { viewModel.requestFreshLocation() },
                                onOpenMapPick = onOpenMapPick,
                                onSaveReferenceLocation = { lon, lat, addr ->
                                    viewModel.setReferenceLocation(lon, lat, addr)
                                },
                                onShowMessage = onShowMessage,
                            )
                        }
                    }

                    SettingsSubPage.WINDOW -> {
                        item(key = "sub_auto_sign") {
                            AutoSignSettingsCard(
                                enabled = autoSignEnabled,
                                isDegradedToPeriodicWork = isDegradedToPeriodicWork,
                                onToggle = { viewModel.setAutoSignEnabled(it) },
                                onOpenExactAlarmSettings = onOpenExactAlarmSettings,
                            )
                        }
                        item(key = "sub_window_settings") {
                            WindowSettingsCard(
                                savedSettings = windowSettings,
                                validationErrors = windowValidationErrors,
                                onSaveWindowSettings = { viewModel.setWindowSettings(it) },
                                onShowMessage = onShowMessage,
                            )
                        }
                    }

                    SettingsSubPage.VACATION -> {
                        item(key = "sub_vacation") {
                            VacationSettingsContent(
                                ranges = vacationRanges,
                                notifyOnSkip = vacationNotify,
                                onSaveVacation = { ranges, notify ->
                                    viewModel.saveVacation(ranges, notify)
                                },
                                onShowMessage = onShowMessage,
                            )
                        }
                    }

                    SettingsSubPage.NOTIFY -> {
                        item(key = "sub_notify") {
                            LocalNotifySettingsContent(
                                enabled = localNotifyEnabled,
                                hasNotificationPermission = permissionState.hasPostNotifications,
                                onToggle = { viewModel.setLocalNotifyEnabled(it) },
                                onTestNotification = { viewModel.sendTestNotification() },
                                onShowMessage = onShowMessage,
                            )
                        }
                    }

                    SettingsSubPage.ACCOUNTS -> {
                        listOf(
                            AccountConfig.GROUP_A to groupAName,
                            AccountConfig.GROUP_B to groupBName,
                        ).forEach { (groupId, groupLabel) ->
                            val groupAccounts = visibleAccounts.filter { it.groupId == groupId }
                            val canAddMore = viewModel.nextAddableAccountIdInGroup(groupId) != null

                            item(key = "group_section_$groupId") {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    AccountGroupHeader(
                                        groupName = groupLabel,
                                        count = groupAccounts.size,
                                        maxCount = AccountConfig.MAX_ACCOUNTS_PER_GROUP,
                                        onRename = { renamingGroupId = groupId },
                                    )

                                    val groupCardShape = RoundedCornerShape(22.dp)
                                    Card(
                                        shape = groupCardShape,
                                        colors = CardDefaults.cardColors(
                                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                                        ),
                                        border = BorderStroke(0.8.dp, RollcallTheme.hairline),
                                        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .shadow(
                                                elevation = RollcallTheme.cardShadowElevation,
                                                shape = groupCardShape,
                                                clip = false,
                                                ambientColor = RollcallTheme.cardShadowAmbient,
                                                spotColor = RollcallTheme.cardShadowSpot,
                                            ),
                                    ) {
                                        Column(modifier = Modifier.fillMaxWidth()) {
                                            groupAccounts.forEachIndexed { idx, account ->
                                                if (idx > 0) {
                                                    HorizontalDivider(
                                                        modifier = Modifier.padding(start = 58.dp, end = 16.dp),
                                                        thickness = 0.6.dp,
                                                        color = RollcallTheme.hairline,
                                                    )
                                                }
                                                AccountCompactRow(
                                                    account = account,
                                                    isTrustedSession = viewModel.isAccountTrusted(account.id),
                                                    onClick = { editingAccountId = account.id },
                                                    onToggleEnabled = { enabled ->
                                                        viewModel.setAccountEnabled(account.id, enabled)
                                                    },
                                                )
                                            }

                                            if (canAddMore) {
                                                HorizontalDivider(
                                                    modifier = Modifier.padding(horizontal = 16.dp),
                                                    thickness = 0.6.dp,
                                                    color = RollcallTheme.hairline,
                                                )
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clickable { addingToGroupId = groupId }
                                                        .padding(horizontal = 16.dp, vertical = 13.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.Center,
                                                ) {
                                                    Icon(
                                                        imageVector = Icons.Rounded.Add,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier
                                                            .padding(end = 5.dp)
                                                            .size(17.dp),
                                                    )
                                                    Text(
                                                        text = "添加账号",
                                                        fontSize = 13.5.sp,
                                                        fontWeight = FontWeight.SemiBold,
                                                        color = MaterialTheme.colorScheme.primary,
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    SettingsSubPage.ABOUT -> {
                        item(key = "sub_about") {
                            AboutPageContent()
                        }
                    }
                }
            }
        }
    }
}

/**
 * 设置主页：按「晚点名 / 学习中心 / 通知与账号 / 其他」展示各配置入口及实时摘要。
 */
@Composable
private fun SettingsHubScreen(
    rollcallPrimaryAccounts: List<AccountConfig>,
    totalAccountCount: Int,
    groupAName: String,
    groupBName: String,
    seatFavoritesCount: Int,
    seatPriorityCount: Int,
    currentAccountId: String,
    referenceLocation: AccountConfig,
    windowSettings: WindowSettings,
    autoSignEnabled: Boolean,
    isDegradedToPeriodicWork: Boolean,
    vacationRanges: List<VacationRange>,
    localNotifyEnabled: Boolean,
    hasNotificationPermission: Boolean,
    onSelectAccount: (String) -> Unit,
    onOpenSubPage: (SettingsSubPage) -> Unit,
    onOpenSeatFavorites: () -> Unit,
) {
    val locationSubtitle = referenceLocation.actualLocation.ifBlank { "未设置" }
    val windowSubtitle = when {
        !autoSignEnabled -> "已暂停 · ${windowSettings.startTime}–${windowSettings.endTime}"
        isDegradedToPeriodicWork -> "${windowSettings.startTime}–${windowSettings.endTime} · 每 15 分钟"
        else -> "${windowSettings.startTime}–${windowSettings.endTime} · 每 ${windowSettings.retryIntervalMinutes} 分钟"
    }
    val vacationSubtitle = if (vacationRanges.isEmpty()) {
        "未设置"
    } else {
        "${vacationRanges.size} 个跳过区间"
    }
    val seatFavoritesSubtitle = "已收藏 $seatFavoritesCount 个 · 优先级 $seatPriorityCount 个"
    val notifySubtitle = when {
        !localNotifyEnabled -> "已关闭"
        !hasNotificationPermission -> "待开启系统权限"
        else -> "已开启"
    }
    val showNotifyWarningDot = localNotifyEnabled && !hasNotificationPermission
    val accountsSubtitle = "共 $totalAccountCount 个账号 · $groupAName / $groupBName"

    val isNarrow = LocalConfiguration.current.screenWidthDp < 360
    val statusColors = RollcallTheme.statusColors
    val neutralIconBg = MaterialTheme.colorScheme.surfaceContainer
    val neutralIconTint = MaterialTheme.colorScheme.onSurface
    val bottomClearance = rememberDockClearanceBottom()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 18.dp,
            end = 18.dp,
            top = 14.dp,
            bottom = bottomClearance,
        ),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item(key = "hub_header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 2.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "设置",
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
                    accounts = rollcallPrimaryAccounts,
                    currentAccountId = currentAccountId,
                    onSelectAccount = onSelectAccount,
                    onManageAccounts = { onOpenSubPage(SettingsSubPage.ACCOUNTS) },
                    labelProvider = { acc -> rollcallPrimaryLabel(acc, groupAName, groupBName) },
                )
            }
        }

        item(key = "group_checkin") {
            SettingsMenuGroup(title = "晚点名") {
                SettingsMenuRow(
                    icon = Icons.Rounded.LocationOn,
                    iconBg = neutralIconBg,
                    iconTint = neutralIconTint,
                    title = "位置设置",
                    subtitle = locationSubtitle,
                    onClick = { onOpenSubPage(SettingsSubPage.LOCATION) },
                )
                SettingsMenuDivider()
                SettingsMenuRow(
                    icon = Icons.Rounded.Schedule,
                    iconBg = neutralIconBg,
                    iconTint = neutralIconTint,
                    title = "签到时间与频率",
                    subtitle = windowSubtitle,
                    onClick = { onOpenSubPage(SettingsSubPage.WINDOW) },
                )
                SettingsMenuDivider()
                SettingsMenuRow(
                    icon = Icons.Rounded.CalendarMonth,
                    iconBg = neutralIconBg,
                    iconTint = neutralIconTint,
                    title = "假期跳过",
                    subtitle = vacationSubtitle,
                    onClick = { onOpenSubPage(SettingsSubPage.VACATION) },
                )
            }
        }

        item(key = "group_seat") {
            SettingsMenuGroup(title = "学习中心") {
                SettingsMenuRow(
                    icon = Icons.Rounded.Star,
                    iconBg = neutralIconBg,
                    iconTint = neutralIconTint,
                    title = "常座收藏与预约优先级",
                    subtitle = seatFavoritesSubtitle,
                    onClick = onOpenSeatFavorites,
                )
            }
        }

        item(key = "group_notify_account") {
            SettingsMenuGroup(title = "通知与账号") {
                SettingsMenuRow(
                    icon = Icons.Rounded.Notifications,
                    iconBg = if (showNotifyWarningDot) statusColors.waitingContainer else neutralIconBg,
                    iconTint = if (showNotifyWarningDot) statusColors.waiting else neutralIconTint,
                    title = "消息通知",
                    subtitle = notifySubtitle,
                    showBadgeDot = showNotifyWarningDot,
                    onClick = { onOpenSubPage(SettingsSubPage.NOTIFY) },
                )
                SettingsMenuDivider()
                SettingsMenuRow(
                    icon = Icons.Rounded.Person,
                    iconBg = neutralIconBg,
                    iconTint = neutralIconTint,
                    title = "账号管理",
                    subtitle = accountsSubtitle,
                    onClick = { onOpenSubPage(SettingsSubPage.ACCOUNTS) },
                )
            }
        }

        item(key = "group_other") {
            SettingsMenuGroup(title = "其他") {
                SettingsMenuRow(
                    icon = Icons.Rounded.Info,
                    iconBg = neutralIconBg,
                    iconTint = neutralIconTint,
                    title = "关于",
                    subtitle = "v${BuildConfig.VERSION_NAME}",
                    onClick = { onOpenSubPage(SettingsSubPage.ABOUT) },
                )
            }
        }
    }
}

@Composable
private fun SettingsMenuGroup(
    title: String,
    content: @Composable () -> Unit,
) {
    val cardShape = RoundedCornerShape(22.dp)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = title,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 6.dp),
        )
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
            Column(modifier = Modifier.fillMaxWidth()) {
                content()
            }
        }
    }
}

@Composable
private fun SettingsMenuRow(
    icon: ImageVector,
    iconBg: Color,
    iconTint: Color,
    title: String,
    subtitle: String,
    showBadgeDot: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(36.dp)
                .background(iconBg, RoundedCornerShape(11.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(19.dp),
            )
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                fontSize = 12.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (showBadgeDot) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .background(RollcallTheme.statusColors.waiting, CircleShape),
            )
        }

        Icon(
            imageVector = Icons.Rounded.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
            modifier = Modifier.size(19.dp),
        )
    }
}

@Composable
private fun SettingsMenuDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 62.dp, end = 14.dp),
        thickness = 0.75.dp,
        color = RollcallTheme.hairline,
    )
}

@Composable
private fun SettingsSubPageContainer(
    subPage: SettingsSubPage,
    rollcallPrimaryAccounts: List<AccountConfig>,
    groupAName: String,
    groupBName: String,
    currentAccountId: String,
    onBack: () -> Unit,
    onSelectAccount: (String) -> Unit,
    onManageAccounts: () -> Unit,
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    val pageTitle = when (subPage) {
        SettingsSubPage.LOCATION -> "位置设置"
        SettingsSubPage.WINDOW -> "签到时间与频率"
        SettingsSubPage.VACATION -> "假期跳过"
        SettingsSubPage.NOTIFY -> "消息通知"
        SettingsSubPage.ACCOUNTS -> "账号管理"
        SettingsSubPage.ABOUT -> "关于"
    }
    val showAccountPill = subPage == SettingsSubPage.LOCATION
    val isNarrow = LocalConfiguration.current.screenWidthDp < 360

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, RollcallTheme.hairline),
                    shadowElevation = 0.dp,
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onBack),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "返回",
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }

                Text(
                    text = pageTitle,
                    fontSize = if (isNarrow) 18.sp else 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (showAccountPill) {
                AccountSwitcherPill(
                    accounts = rollcallPrimaryAccounts,
                    currentAccountId = currentAccountId,
                    onSelectAccount = onSelectAccount,
                    onManageAccounts = onManageAccounts,
                    labelProvider = { acc -> rollcallPrimaryLabel(acc, groupAName, groupBName) },
                )
            }
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding()
                .imePadding(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
            content = content,
        )
    }
}

@Composable
private fun AccountGroupHeader(
    groupName: String,
    count: Int,
    maxCount: Int,
    onRename: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 4.dp, end = 2.dp, top = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = groupName,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                Text(
                    text = "$count / $maxCount",
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                )
            }
        }

        Surface(
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(0.8.dp, RollcallTheme.hairline),
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .clickable(onClick = onRename),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.Edit,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text = "改组名",
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

/** 紧凑单行账号列表项：不内嵌展开输入框，点击后在弹窗中编辑名称与凭据。 */
@Composable
private fun AccountCompactRow(
    account: AccountConfig,
    isTrustedSession: Boolean,
    onClick: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
) {
    val isPrimary = account.isGroupPrimary
    val statusColors = RollcallTheme.statusColors
    val hasCredentials = account.username.isNotBlank() || account.token.isNotBlank()
    val subtitleLine = buildString {
        if (account.username.isNotBlank()) {
            append(account.username)
        } else if (account.token.isNotBlank()) {
            append("已配置凭证")
        } else {
            append("点击填写账号")
        }
        if (isTrustedSession) {
            append(" · 已认证")
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .padding(end = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .background(
                        if (isPrimary && account.enabled) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.surfaceContainer
                        },
                        CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = accountBadgeChar(account),
                    color = if (isPrimary && account.enabled) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = accountDisplayLabel(account),
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (isPrimary) {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = statusColors.successContainer,
                        ) {
                            Text(
                                text = "晚点名主号",
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = statusColors.onSuccessContainer,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
                Text(
                    text = subtitleLine,
                    fontSize = 12.sp,
                    fontFamily = if (account.username.isNotBlank()) FontFamily.Monospace else FontFamily.Default,
                    color = if (hasCredentials) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        statusColors.waiting
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (isPrimary) {
                Switch(
                    checked = account.enabled,
                    onCheckedChange = onToggleEnabled,
                )
            }
            Icon(
                imageVector = Icons.Rounded.ChevronRight,
                contentDescription = "编辑账号",
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.55f),
                modifier = Modifier.size(19.dp),
            )
        }
    }
}

/** 弹窗添加新账号：填写自定义名称、学号与密码后直接入组，列表保持紧凑。 */
@Composable
private fun AccountAddDialog(
    groupName: String,
    suggestedName: String,
    onDismiss: () -> Unit,
    onConfirmAdd: (name: String, username: String, password: String) -> List<String>,
) {
    var nameText by remember { mutableStateOf("") }
    var usernameText by remember { mutableStateOf("") }
    var passwordText by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }
    var errors by remember { mutableStateOf<List<String>>(emptyList()) }
    val errorMsg = errors.firstOrNull()

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = {
            Text(
                text = "添加账号 · $groupName",
                fontWeight = FontWeight.Bold,
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = nameText,
                    onValueChange = { if (it.length <= 14) nameText = it },
                    label = { Text("账号名称") },
                    placeholder = { Text(suggestedName) },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = usernameText,
                    onValueChange = {
                        usernameText = it
                        errors = emptyList()
                    },
                    label = { Text("学号") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    isError = errorMsg != null,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = passwordText,
                    onValueChange = {
                        passwordText = it
                        errors = emptyList()
                    },
                    label = { Text("密码") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    visualTransformation = if (passwordVisible) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    trailingIcon = {
                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                            Icon(
                                imageVector = if (passwordVisible) {
                                    Icons.Rounded.VisibilityOff
                                } else {
                                    Icons.Rounded.Visibility
                                },
                                contentDescription = if (passwordVisible) "隐藏密码" else "显示密码",
                            )
                        }
                    },
                    isError = errorMsg != null,
                    supportingText = errorMsg?.let { msg -> { Text(msg) } },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val result = onConfirmAdd(
                        nameText.trim().ifBlank { suggestedName },
                        usernameText.trim(),
                        passwordText,
                    )
                    errors = result
                },
                shape = RoundedCornerShape(50),
                elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp),
            ) {
                Text("保存", fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}

/** 弹窗编辑已有账号：支持自定义名称、修改学号密码、短信验证与成员移除。 */
@Composable
private fun AccountEditDialog(
    account: AccountConfig,
    canRemove: Boolean,
    isTrustedSession: Boolean,
    onDismiss: () -> Unit,
    onSaveAccount: (AccountConfig) -> List<String>,
    onStartSmsAuth: (AccountConfig) -> Unit,
    onRemoveAccount: () -> Unit,
) {
    val isPrimary = account.isGroupPrimary
    var displayNameText by remember(account.id, account.displayName) {
        mutableStateOf(account.displayName)
    }
    var usernameText by remember(account.id, account.username) { mutableStateOf(account.username) }
    var passwordText by remember(account.id, account.password) { mutableStateOf(account.password) }
    var tokenText by remember(account.id, account.token) { mutableStateOf(account.token) }
    var passwordVisible by remember { mutableStateOf(false) }
    var errors by remember { mutableStateOf<List<String>>(emptyList()) }
    var showRemoveConfirm by remember { mutableStateOf(false) }
    val credentialError = errors.firstOrNull()

    fun buildCandidate(): AccountConfig = account.copy(
        displayName = displayNameText.trim().ifBlank { AccountConfig.defaultDisplayName(account.id) },
        token = if (isPrimary) tokenText.trim() else "",
        username = usernameText.trim(),
        password = passwordText,
    )

    if (showRemoveConfirm) {
        AlertDialog(
            onDismissRequest = { showRemoveConfirm = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = { Text("移除该账号？") },
            text = { Text("将清除该账号的本地凭据与认证缓存，历史记录保留。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        showRemoveConfirm = false
                        onRemoveAccount()
                    },
                ) {
                    Text("移除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showRemoveConfirm = false }) {
                    Text("取消")
                }
            },
        )
        return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("编辑账号", fontWeight = FontWeight.Bold)
                if (isTrustedSession) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = RollcallTheme.statusColors.successContainer,
                    ) {
                        Text(
                            text = "已认证",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = RollcallTheme.statusColors.onSuccessContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        )
                    }
                }
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedTextField(
                    value = displayNameText,
                    onValueChange = { if (it.length <= 14) displayNameText = it },
                    label = { Text("账号名称") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = usernameText,
                    onValueChange = {
                        usernameText = it
                        errors = emptyList()
                    },
                    label = { Text("学号") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    isError = credentialError != null,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = passwordText,
                    onValueChange = {
                        passwordText = it
                        errors = emptyList()
                    },
                    label = { Text("密码") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    visualTransformation = if (passwordVisible) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    trailingIcon = {
                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                            Icon(
                                imageVector = if (passwordVisible) {
                                    Icons.Rounded.VisibilityOff
                                } else {
                                    Icons.Rounded.Visibility
                                },
                                contentDescription = if (passwordVisible) "隐藏密码" else "显示密码",
                            )
                        }
                    },
                    isError = credentialError != null,
                    supportingText = if (!isPrimary) {
                        credentialError?.let { msg -> { Text(msg) } }
                    } else {
                        null
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (isPrimary) {
                    OutlinedTextField(
                        value = tokenText,
                        onValueChange = {
                            tokenText = it
                            errors = emptyList()
                        },
                        label = { Text("Token（选填）") },
                        placeholder = { Text("晚点名免登凭证，可留空") },
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        isError = credentialError != null,
                        supportingText = credentialError?.let { msg -> { Text(msg) } },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (canRemove) {
                        TextButton(
                            onClick = { showRemoveConfirm = true },
                            contentPadding = PaddingValues(horizontal = 6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier
                                    .padding(end = 4.dp)
                                    .size(16.dp),
                            )
                            Text("移除账号", color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                        }
                    } else {
                        Spacer(modifier = Modifier.weight(1f))
                    }

                    OutlinedButton(
                        onClick = { onStartSmsAuth(buildCandidate()) },
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, RollcallTheme.hairline),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Text("短信验证", fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    errors = onSaveAccount(buildCandidate())
                },
                shape = RoundedCornerShape(50),
                elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp),
            ) {
                Text("保存", fontWeight = FontWeight.SemiBold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}

/** 自动签到总开关与精确闹钟权限状态卡片（未授精确闹钟时展示降级说明与授权入口）。 */
@Composable
private fun AutoSignSettingsCard(
    enabled: Boolean,
    isDegradedToPeriodicWork: Boolean,
    onToggle: (Boolean) -> Unit,
    onOpenExactAlarmSettings: () -> Unit,
) {
    val statusColors = RollcallTheme.statusColors
    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        border = BorderStroke(1.dp, RollcallTheme.hairline),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "自动签到",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = if (enabled) "每晚按窗口自动执行" else "已暂停",
                        fontSize = 12.5.sp,
                        color = if (enabled) {
                            statusColors.success
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
                Switch(
                    checked = enabled,
                    onCheckedChange = onToggle,
                )
            }

            if (enabled && isDegradedToPeriodicWork) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(statusColors.waitingContainer, RoundedCornerShape(14.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "精确闹钟未开启，当前每 15 分钟检查",
                        fontSize = 12.sp,
                        color = statusColors.onWaitingContainer,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp),
                    )
                    Button(
                        onClick = onOpenExactAlarmSettings,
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
                        modifier = Modifier.height(32.dp),
                    ) {
                        Text("去开启", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
/** 签到窗口与检查频率设置卡片：支持起止时间选择及 1/2/5/10/15 分或 1–60 分自定义间隔。 */
@Composable
private fun WindowSettingsCard(
    savedSettings: WindowSettings,
    validationErrors: List<String>,
    onSaveWindowSettings: (WindowSettings) -> List<String>,
    onShowMessage: (String) -> Unit,
) {
    var draftStart by remember(savedSettings) { mutableStateOf(savedSettings.startTime) }
    var draftEnd by remember(savedSettings) { mutableStateOf(savedSettings.endTime) }
    var draftInterval by remember(savedSettings) {
        mutableIntStateOf(savedSettings.retryIntervalMinutes)
    }
    var customMode by remember(savedSettings) {
        mutableStateOf(savedSettings.retryIntervalMinutes !in RETRY_INTERVAL_OPTIONS)
    }
    var customText by remember(savedSettings) {
        mutableStateOf(
            if (savedSettings.retryIntervalMinutes !in RETRY_INTERVAL_OPTIONS) {
                savedSettings.retryIntervalMinutes.toString()
            } else {
                ""
            },
        )
    }

    var showStartPicker by remember { mutableStateOf(false) }
    var showEndPicker by remember { mutableStateOf(false) }
    var localErrors by remember(validationErrors) { mutableStateOf(validationErrors) }

    if (showStartPicker) {
        val (h, m) = parseHourMinute(draftStart, 21, 35)
        TimePickerDialogWrapper(
            title = "开始时间",
            initialHour = h,
            initialMinute = m,
            onDismiss = { showStartPicker = false },
            onConfirm = { hour, minute ->
                draftStart = String.format(Locale.US, "%02d:%02d", hour, minute)
                showStartPicker = false
            },
        )
    }

    if (showEndPicker) {
        val (h, m) = parseHourMinute(draftEnd, 23, 59)
        TimePickerDialogWrapper(
            title = "结束时间",
            initialHour = h,
            initialMinute = m,
            onDismiss = { showEndPicker = false },
            onConfirm = { hour, minute ->
                draftEnd = String.format(Locale.US, "%02d:%02d", hour, minute)
                showEndPicker = false
            },
        )
    }

    Card(
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
        border = BorderStroke(1.dp, RollcallTheme.hairline),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "签到窗口",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                TextButton(
                    onClick = {
                        draftStart = WindowSettings.DEFAULT_START_TIME
                        draftEnd = WindowSettings.DEFAULT_END_TIME
                        draftInterval = WindowSettings.DEFAULT_RETRY_INTERVAL_MINUTES
                        customMode = false
                        customText = ""
                        localErrors = emptyList()
                    },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                    modifier = Modifier.height(30.dp),
                ) {
                    Text(
                        text = "恢复默认",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                TimeSlotTile(
                    label = "开始时间",
                    timeValue = draftStart,
                    onClick = { showStartPicker = true },
                    modifier = Modifier.weight(1f),
                )
                TimeSlotTile(
                    label = "结束时间",
                    timeValue = draftEnd,
                    onClick = { showEndPicker = true },
                    modifier = Modifier.weight(1f),
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "检查间隔",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                val row1 = listOf(1, 2, 5)
                val row2 = listOf(10, 15)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    row1.forEach { minutes ->
                        IntervalOptionPill(
                            label = "${minutes}分钟",
                            selected = !customMode && draftInterval == minutes,
                            onClick = {
                                customMode = false
                                draftInterval = minutes
                                localErrors = emptyList()
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    row2.forEach { minutes ->
                        IntervalOptionPill(
                            label = "${minutes}分钟",
                            selected = !customMode && draftInterval == minutes,
                            onClick = {
                                customMode = false
                                draftInterval = minutes
                                localErrors = emptyList()
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    IntervalOptionPill(
                        label = if (customMode && customText.isNotBlank()) {
                            "自定义 · ${customText}分"
                        } else {
                            "自定义"
                        },
                        selected = customMode,
                        onClick = {
                            customMode = true
                            if (customText.isBlank()) {
                                customText = draftInterval.toString()
                            }
                            localErrors = emptyList()
                        },
                        modifier = Modifier.weight(1f),
                    )
                }

                AnimatedVisibility(visible = customMode) {
                    OutlinedTextField(
                        value = customText,
                        onValueChange = { raw ->
                            val digits = raw.filter { it.isDigit() }.take(2)
                            customText = digits
                            digits.toIntOrNull()?.let { draftInterval = it }
                            localErrors = emptyList()
                        },
                        label = { Text("自定义间隔（分钟）") },
                        placeholder = { Text("1–60") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                    )
                }
            }

            if (localErrors.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    localErrors.forEach { err ->
                        Text(
                            text = err,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }

            Button(
                onClick = {
                    val effectiveInterval = if (customMode) {
                        val parsed = customText.trim().toIntOrNull()
                        if (parsed == null || parsed !in 1..60) {
                            localErrors = listOf("请输入 1–60 的整数分钟")
                            return@Button
                        }
                        parsed
                    } else {
                        draftInterval
                    }
                    val candidate = WindowSettings(
                        startTime = draftStart,
                        endTime = draftEnd,
                        retryIntervalMinutes = effectiveInterval,
                    )
                    val errs = onSaveWindowSettings(candidate)
                    localErrors = errs
                    if (errs.isEmpty()) {
                        onShowMessage("已保存排期")
                    }
                },
                shape = RoundedCornerShape(14.dp),
                elevation = ButtonDefaults.buttonElevation(
                    defaultElevation = 0.dp,
                    pressedElevation = 0.dp,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp),
            ) {
                Text("保存并重排", fontWeight = FontWeight.SemiBold, fontSize = 14.5.sp)
            }
        }
    }
}

@Composable
private fun IntervalOptionPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = if (selected) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.background
        },
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onClick),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 9.dp),
        ) {
            Text(
                text = label,
                fontSize = 12.5.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.onBackground
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun TimeSlotTile(
    label: String,
    timeValue: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.background,
        border = BorderStroke(1.dp, RollcallTheme.hairline),
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = label,
                fontSize = 11.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = timeValue,
                fontSize = 23.sp,
                fontWeight = FontWeight.Bold,
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.headlineSmall.copy(
                    fontFeatureSettings = "tnum",
                ),
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimePickerDialogWrapper(
    title: String,
    initialHour: Int,
    initialMinute: Int,
    onDismiss: () -> Unit,
    onConfirm: (Int, Int) -> Unit,
) {
    val state = rememberTimePickerState(
        initialHour = initialHour,
        initialMinute = initialMinute,
        is24Hour = true,
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text(title) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                TimePicker(state = state)
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(state.hour, state.minute) }) {
                Text("确定")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}

/** 签到位置设置子页：整合离线校园地图预览、使用当前位置并发取点与手动经纬度微调。 */
@Composable
private fun LocationSettingsContent(
    referenceLocation: AccountConfig,
    currentLocation: LocationResult?,
    isLocating: Boolean,
    hasLocationPermission: Boolean,
    manualFocusRequester: FocusRequester,
    mapPickResult: MapPickSelection?,
    onConsumeMapPickResult: () -> Unit,
    onLocate: suspend () -> LocationResult,
    onOpenMapPick: (Double?, Double?, String) -> Unit,
    onSaveReferenceLocation: (Double, Double, String) -> List<String>,
    onShowMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val statusColors = RollcallTheme.statusColors

    var actualLocationText by remember(referenceLocation.id, referenceLocation.actualLocation) {
        mutableStateOf(referenceLocation.actualLocation)
    }
    var lonText by remember(referenceLocation.id, referenceLocation.longitude) {
        mutableStateOf(formatCoordOrEmpty(referenceLocation.longitude))
    }
    var latText by remember(referenceLocation.id, referenceLocation.latitude) {
        mutableStateOf(formatCoordOrEmpty(referenceLocation.latitude))
    }
    var lonError by remember { mutableStateOf<String?>(null) }
    var latError by remember { mutableStateOf<String?>(null) }
    var addressError by remember { mutableStateOf<String?>(null) }
    var otherErrors by remember { mutableStateOf<List<String>>(emptyList()) }
    var manualExpanded by remember { mutableStateOf(false) }
    var isGeocoding by remember { mutableStateOf(false) }

    LaunchedEffect(mapPickResult?.stamp) {
        val result = mapPickResult ?: return@LaunchedEffect
        if (result.focusManualInput) {
            manualExpanded = true
        } else if (result.longitude != null && result.latitude != null) {
            lonText = String.format(Locale.US, "%.6f", result.longitude)
            latText = String.format(Locale.US, "%.6f", result.latitude)
            if (result.address.isNotBlank()) {
                actualLocationText = result.address
            }
            lonError = null
            latError = null
            val errs = onSaveReferenceLocation(
                result.longitude,
                result.latitude,
                if (result.address.isNotBlank()) result.address else actualLocationText.trim(),
            )
            if (errs.isEmpty()) {
                onShowMessage("已保存签到位置")
            } else {
                manualExpanded = true
                addressError = errs.firstOrNull { it.contains("打卡地址") || it.contains("位置名称") }
                otherErrors = errs.filterNot { it.contains("打卡地址") || it.contains("位置名称") }
                onShowMessage(errs.first())
            }
        }
        onConsumeMapPickResult()
    }

    LaunchedEffect(manualExpanded) {
        if (manualExpanded && mapPickResult?.focusManualInput == true) {
            runCatching { manualFocusRequester.requestFocus() }
        }
    }

    val hasSavedCoords = referenceLocation.longitude.isFinite() &&
        referenceLocation.latitude.isFinite() &&
        (referenceLocation.longitude != 0.0 || referenceLocation.latitude != 0.0)
    val savedAddress = referenceLocation.actualLocation.ifBlank { "未设置签到位置" }
    val savedCoordText = if (hasSavedCoords) {
        String.format(
            Locale.US,
            "%.6f, %.6f",
            referenceLocation.longitude,
            referenceLocation.latitude,
        )
    } else {
        "未配置坐标"
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 当前签到位置大卡片（暖瓷微缩校园地图 + 地址坐标）
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
            border = BorderStroke(1.dp, RollcallTheme.hairline),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(122.dp),
                ) {
                    CampusMiniMapBanner(
                        hasSavedCoords = hasSavedCoords,
                        modifier = Modifier.fillMaxSize(),
                    )

                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.94f),
                        border = BorderStroke(0.75.dp, RollcallTheme.hairline),
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = if (hasSavedCoords) {
                                    Icons.Rounded.Check
                                } else {
                                    Icons.Rounded.ErrorOutline
                                },
                                contentDescription = null,
                                tint = if (hasSavedCoords) statusColors.success else statusColors.waiting,
                                modifier = Modifier.size(13.dp),
                            )
                            Text(
                                text = if (hasSavedCoords) "已配置" else "待配置",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (hasSavedCoords) statusColors.success else statusColors.waiting,
                            )
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(50),
                        color = Color(0xBF171719),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(12.dp),
                    ) {
                        Text(
                            text = "GCJ-02",
                            color = Color(0xFFF5F3EE),
                            fontSize = 10.5.sp,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        )
                    }
                }

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "当前位置",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = savedAddress,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = MaterialTheme.colorScheme.background,
                    ) {
                        Text(
                            text = savedCoordText,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 12.5.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                    }

                    val liveStatus = when {
                        isLocating -> "正在获取实时定位…" to false
                        currentLocation is LocationResult.Success -> {
                            val acc = currentLocation.accuracyMeters
                            val accText = if (acc.isFinite()) {
                                String.format(Locale.US, " · ±%.0fm", acc)
                            } else {
                                ""
                            }
                            String.format(
                                Locale.US,
                                "实时 %.6f, %.6f%s",
                                currentLocation.longitude,
                                currentLocation.latitude,
                                accText,
                            ) to false
                        }
                        currentLocation is LocationResult.Unavailable ->
                            currentLocation.reason to true
                        else -> null
                    }
                    liveStatus?.let { (msg, isErr) ->
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (isErr) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                    }
                }
            }
        }

        // 双列操作入口：墨黑主卡（地图选点） + 纯白细边次卡（当前定位）
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = RoundedCornerShape(20.dp),
                shadowElevation = 0.dp,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(20.dp))
                    .clickable {
                        val initLon = lonText.trim().toDoubleOrNull()
                            ?: referenceLocation.longitude.takeIf { it != 0.0 }
                        val initLat = latText.trim().toDoubleOrNull()
                            ?: referenceLocation.latitude.takeIf { it != 0.0 }
                        onOpenMapPick(initLon, initLat, actualLocationText.trim())
                    },
            ) {
                Box(modifier = Modifier.fillMaxWidth()) {
                    Icon(
                        imageVector = Icons.Rounded.LocationOn,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.08f),
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .offset(x = 12.dp, y = 14.dp)
                            .size(72.dp),
                    )
                    Column(
                        modifier = Modifier.padding(15.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(36.dp)
                                .background(
                                    MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.14f),
                                    RoundedCornerShape(11.dp),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Map,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.size(19.dp),
                            )
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "地图选点",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Text(
                            text = "校园地图",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.72f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                border = BorderStroke(1.dp, RollcallTheme.hairline),
                shadowElevation = 0.dp,
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(20.dp))
                    .clickable(enabled = !isLocating && !isGeocoding) {
                        if (!hasLocationPermission) {
                            onShowMessage("请先授予位置权限")
                            return@clickable
                        }
                        scope.launch {
                            val loc = onLocate()
                            when (loc) {
                                is LocationResult.Success -> {
                                    lonText = String.format(Locale.US, "%.6f", loc.longitude)
                                    latText = String.format(Locale.US, "%.6f", loc.latitude)
                                    lonError = null
                                    latError = null
                                    manualExpanded = true
                                    isGeocoding = true
                                    val resolvedAddress = reverseGeocodeAddress(
                                        context,
                                        loc.latitude,
                                        loc.longitude,
                                    )
                                    isGeocoding = false
                                    if (resolvedAddress.isNotBlank()) {
                                        actualLocationText = resolvedAddress
                                        onShowMessage("已填入当前坐标，确认后保存")
                                    } else {
                                        onShowMessage("已填入坐标，请补充位置名称")
                                    }
                                }
                                is LocationResult.Unavailable ->
                                    onShowMessage(loc.reason)
                            }
                        }
                    },
            ) {
                Column(
                    modifier = Modifier.padding(15.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .background(
                                MaterialTheme.colorScheme.surfaceContainer,
                                RoundedCornerShape(11.dp),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (isLocating || isGeocoding) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(17.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.MyLocation,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(19.dp),
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = if (isLocating || isGeocoding) "定位中…" else "当前定位",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "实时获取",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // 折叠式手动输入卡
        val chevronRotation by animateFloatAsState(
            targetValue = if (manualExpanded) 180f else 0f,
            label = "manualChevron",
        )
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
            border = BorderStroke(1.dp, RollcallTheme.hairline),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 52.dp)
                        .clickable { manualExpanded = !manualExpanded }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .background(
                                    MaterialTheme.colorScheme.surfaceContainer,
                                    RoundedCornerShape(9.dp),
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Edit,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(15.dp),
                            )
                        }
                        Text(
                            text = "手动输入坐标",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = if (manualExpanded) "收起" else "展开",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .size(20.dp)
                            .rotate(chevronRotation),
                    )
                }

                AnimatedVisibility(visible = manualExpanded) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            OutlinedTextField(
                                value = lonText,
                                onValueChange = {
                                    lonText = it
                                    lonError = null
                                },
                                label = { Text("经度") },
                                placeholder = { Text("119.192100") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                isError = lonError != null,
                                supportingText = lonError?.let { msg -> { Text(msg) } },
                                modifier = Modifier
                                    .weight(1f)
                                    .focusRequester(manualFocusRequester),
                            )
                            OutlinedTextField(
                                value = latText,
                                onValueChange = {
                                    latText = it
                                    latError = null
                                },
                                label = { Text("纬度") },
                                placeholder = { Text("26.058700") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                shape = RoundedCornerShape(12.dp),
                                isError = latError != null,
                                supportingText = latError?.let { msg -> { Text(msg) } },
                                modifier = Modifier.weight(1f),
                            )
                        }

                        OutlinedTextField(
                            value = actualLocationText,
                            onValueChange = {
                                actualLocationText = it
                                addressError = null
                            },
                            label = { Text("位置名称") },
                            placeholder = { Text("福州大学旗山校区 12#") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            isError = addressError != null,
                            supportingText = addressError?.let { msg -> { Text(msg) } },
                            modifier = Modifier.fillMaxWidth(),
                        )

                        otherErrors.forEach { msg ->
                            Text(
                                text = msg,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }

                        Button(
                            onClick = {
                                val lon = lonText.trim().toDoubleOrNull()
                                val lat = latText.trim().toDoubleOrNull()
                                var valid = true
                                if (lon == null || !lon.isFinite() || lon !in -180.0..180.0) {
                                    lonError = "请输入有效经度"
                                    valid = false
                                }
                                if (lat == null || !lat.isFinite() || lat !in -90.0..90.0) {
                                    latError = "请输入有效纬度"
                                    valid = false
                                }
                                if (valid && lon != null && lat != null) {
                                    val errs = onSaveReferenceLocation(
                                        lon,
                                        lat,
                                        actualLocationText.trim(),
                                    )
                                    addressError = errs.firstOrNull {
                                        it.contains("打卡地址") || it.contains("位置名称")
                                    }
                                    otherErrors = errs.filterNot {
                                        it.contains("打卡地址") || it.contains("位置名称")
                                    }
                                    if (errs.isEmpty()) {
                                        onShowMessage("已保存位置")
                                    } else {
                                        onShowMessage(errs.first())
                                    }
                                }
                            },
                            shape = RoundedCornerShape(12.dp),
                            elevation = ButtonDefaults.buttonElevation(
                                defaultElevation = 0.dp,
                                pressedElevation = 0.dp,
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(44.dp),
                        ) {
                            Text("保存", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

/** 位置设置页顶部暖瓷风校园矢量缩略图横幅，点击直达全屏校园地图选点。 */
@Composable
private fun CampusMiniMapBanner(
    hasSavedCoords: Boolean,
    modifier: Modifier = Modifier,
) {
    val isDark = RollcallTheme.isDark
    val pinColor = if (hasSavedCoords) {
        RollcallTheme.statusColors.success
    } else {
        RollcallTheme.statusColors.waiting
    }
    val mapBg = if (isDark) Color(0xFF222226) else Color(0xFFF2EFE9)
    val roadColor = if (isDark) Color(0xFF2F2F35) else Color(0xFFFFFFFF)
    val lakeColor = if (isDark) Color(0xFF25323A) else Color(0xFFDCE5EA)
    val dormColor = if (isDark) Color(0xFF2C2C31) else Color(0xFFE5E1D8)
    val teachColor = if (isDark) Color(0xFF333238) else Color(0xFFE0DBD1)
    val libColor = if (isDark) Color(0xFF3A3631) else Color(0xFFEAE3D7)
    val pinCenterColor = if (isDark) Color(0xFF171719) else Color.White

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val sx = w / 310f
        val sy = h / 118f

        drawRect(color = mapBg)

        val mainRoad = Path().apply {
            moveTo(0f, 80f * sy)
            cubicTo(90f * sx, 66f * sy, 190f * sx, 52f * sy, 310f * sx, 30f * sy)
        }
        drawPath(
            path = mainRoad,
            color = roadColor,
            style = Stroke(width = 9f * sy, cap = StrokeCap.Round),
        )

        drawLine(
            color = roadColor,
            start = Offset(118f * sx, 0f),
            end = Offset(118f * sx, h),
            strokeWidth = 7f * sx,
        )

        val lakePath = Path().apply {
            moveTo(190f * sx, 92f * sy)
            cubicTo(210f * sx, 78f * sy, 250f * sx, 78f * sy, 276f * sx, 88f * sy)
            cubicTo(288f * sx, 96f * sy, 276f * sx, 110f * sy, 258f * sx, 112f * sy)
            cubicTo(226f * sx, 116f * sy, 196f * sx, 108f * sy, 190f * sx, 92f * sy)
            close()
        }
        drawPath(path = lakePath, color = lakeColor)

        val dormRects = listOf(
            Offset(20f, 22f),
            Offset(62f, 22f),
            Offset(20f, 40f),
            Offset(62f, 40f),
        )
        dormRects.forEach { pos ->
            drawRoundRect(
                color = dormColor,
                topLeft = Offset(pos.x * sx, pos.y * sy),
                size = Size(34f * sx, 12f * sy),
                cornerRadius = CornerRadius(3f * sx, 3f * sy),
            )
        }

        val teachRects = listOf(
            Offset(140f, 38f),
            Offset(168f, 30f),
            Offset(226f, 30f),
            Offset(254f, 34f),
        )
        teachRects.forEach { pos ->
            drawRoundRect(
                color = teachColor,
                topLeft = Offset(pos.x * sx, pos.y * sy),
                size = Size(22f * sx, 14f * sy),
                cornerRadius = CornerRadius(3f * sx, 3f * sy),
            )
        }

        val libPath = Path().apply {
            moveTo(186f * sx, 64f * sy)
            lineTo(196f * sx, 54f * sy)
            lineTo(206f * sx, 52f * sy)
            lineTo(216f * sx, 56f * sy)
            lineTo(224f * sx, 66f * sy)
            lineTo(214f * sx, 76f * sy)
            lineTo(194f * sx, 76f * sy)
            close()
        }
        drawPath(path = libPath, color = libColor)

        val pinX = 198f * sx
        val pinBaseY = 44f * sy
        val pinScale = minOf(sx, sy)
        drawCircle(
            color = pinColor.copy(alpha = 0.16f),
            radius = 18f * pinScale,
            center = Offset(pinX, pinBaseY - 2f * pinScale),
        )
        val pinPath = Path().apply {
            moveTo(pinX, pinBaseY)
            cubicTo(
                pinX - 10f * pinScale,
                pinBaseY - 9f * pinScale,
                pinX - 10f * pinScale,
                pinBaseY - 21f * pinScale,
                pinX,
                pinBaseY - 23f * pinScale,
            )
            cubicTo(
                pinX + 10f * pinScale,
                pinBaseY - 21f * pinScale,
                pinX + 10f * pinScale,
                pinBaseY - 9f * pinScale,
                pinX,
                pinBaseY,
            )
            close()
        }
        drawPath(path = pinPath, color = pinColor)
        drawCircle(
            color = pinCenterColor,
            radius = 3.8f * pinScale,
            center = Offset(pinX, pinBaseY - 14.5f * pinScale),
        )
    }
}

/** 假期跳过设置子页：管理北京时间离校日期区间及跳过时的本机提醒开关。 */
@Composable
private fun VacationSettingsContent(
    ranges: List<VacationRange>,
    notifyOnSkip: Boolean,
    onSaveVacation: (List<VacationRange>, Boolean) -> List<String>,
    onShowMessage: (String) -> Unit,
) {
    var showAddDialog by remember { mutableStateOf(false) }

    if (showAddDialog) {
        AddVacationRangeDialog(
            existingRanges = ranges,
            onDismiss = { showAddDialog = false },
            onSave = { updated ->
                val errs = onSaveVacation(updated, notifyOnSkip)
                if (errs.isEmpty()) {
                    showAddDialog = false
                    onShowMessage("已保存假期区间")
                }
                errs
            },
        )
    }

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
            border = BorderStroke(1.dp, RollcallTheme.hairline),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "跳过时提醒",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "假期当天暂停自动签到",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(
                    checked = notifyOnSkip,
                    onCheckedChange = { checked ->
                        onSaveVacation(ranges, checked)
                    },
                )
            }
        }

        if (ranges.isEmpty()) {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
                border = BorderStroke(1.dp, RollcallTheme.hairline),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(50.dp)
                            .background(
                                MaterialTheme.colorScheme.surfaceContainer,
                                RoundedCornerShape(16.dp),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CalendarMonth,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                    Text(
                        text = "暂无假期区间",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Button(
                        onClick = { showAddDialog = true },
                        shape = RoundedCornerShape(50),
                        elevation = ButtonDefaults.buttonElevation(
                            defaultElevation = 0.dp,
                            pressedElevation = 0.dp,
                        ),
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            modifier = Modifier
                                .padding(end = 6.dp)
                                .size(18.dp),
                        )
                        Text("添加区间", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        } else {
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
                border = BorderStroke(1.dp, RollcallTheme.hairline),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = "已设区间",
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Button(
                            onClick = { showAddDialog = true },
                            shape = RoundedCornerShape(50),
                            elevation = ButtonDefaults.buttonElevation(
                                defaultElevation = 0.dp,
                                pressedElevation = 0.dp,
                            ),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                            modifier = Modifier.height(34.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Add,
                                contentDescription = null,
                                modifier = Modifier
                                    .padding(end = 4.dp)
                                    .size(15.dp),
                            )
                            Text("添加", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }

                    ranges.forEachIndexed { index, range ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(
                                    MaterialTheme.colorScheme.background,
                                    RoundedCornerShape(14.dp),
                                )
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = range.name.ifBlank { "假期" },
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "${range.start} 至 ${range.end}",
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(
                                onClick = {
                                    val updated = ranges.filterIndexed { i, _ -> i != index }
                                    onSaveVacation(updated, notifyOnSkip)
                                    onShowMessage("已删除区间")
                                },
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.DeleteOutline,
                                    contentDescription = "删除区间",
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddVacationRangeDialog(
    existingRanges: List<VacationRange>,
    onDismiss: () -> Unit,
    onSave: (List<VacationRange>) -> List<String>,
) {
    val today = remember { AppConfig.beijingToday() }
    var nameText by remember { mutableStateOf("") }
    var startDate by remember { mutableStateOf(today) }
    var endDate by remember { mutableStateOf(today) }
    var pickingStart by remember { mutableStateOf(false) }
    var pickingEnd by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    if (pickingStart) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = startDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        )
        DatePickerDialog(
            onDismissRequest = { pickingStart = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        state.selectedDateMillis?.let { millis ->
                            startDate = Instant.ofEpochMilli(millis)
                                .atZone(ZoneOffset.UTC)
                                .toLocalDate()
                        }
                        pickingStart = false
                    },
                ) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { pickingStart = false }) { Text("取消") }
            },
        ) {
            DatePicker(state = state)
        }
    }

    if (pickingEnd) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = endDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        )
        DatePickerDialog(
            onDismissRequest = { pickingEnd = false },
            confirmButton = {
                TextButton(
                    onClick = {
                        state.selectedDateMillis?.let { millis ->
                            endDate = Instant.ofEpochMilli(millis)
                                .atZone(ZoneOffset.UTC)
                                .toLocalDate()
                        }
                        pickingEnd = false
                    },
                ) { Text("确定") }
            },
            dismissButton = {
                TextButton(onClick = { pickingEnd = false }) { Text("取消") }
            },
        ) {
            DatePicker(state = state)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        title = { Text("添加假期区间") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = nameText,
                    onValueChange = { nameText = it },
                    label = { Text("名称") },
                    placeholder = { Text("寒假、国庆") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = { pickingStart = true },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("开始", style = MaterialTheme.typography.labelSmall)
                            Text(startDate.toString(), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    OutlinedButton(
                        onClick = { pickingEnd = true },
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("结束", style = MaterialTheme.typography.labelSmall)
                            Text(endDate.toString(), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                errorText?.let { err ->
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val newItem = VacationRange(
                        name = nameText.trim(),
                        start = startDate.toString(),
                        end = endDate.toString(),
                    )
                    val errs = onSave(existingRanges + newItem)
                    if (errs.isNotEmpty()) {
                        errorText = errs.first()
                    }
                },
            ) {
                Text("添加")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}

/** 本机消息通知设置子页：管理通知开关、系统权限检查与一键发送测试通知。 */
@Composable
private fun LocalNotifySettingsContent(
    enabled: Boolean,
    hasNotificationPermission: Boolean,
    onToggle: (Boolean) -> Unit,
    onTestNotification: () -> Unit,
    onShowMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val previewAlpha = if (enabled) 1f else 0.42f
    val statusColors = RollcallTheme.statusColors

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            shadowElevation = 0.dp,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, RollcallTheme.hairline),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        modifier = Modifier
                            .size(42.dp)
                            .background(
                                MaterialTheme.colorScheme.surfaceContainer,
                                RoundedCornerShape(13.dp),
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.NotificationsActive,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                    Switch(
                        checked = enabled,
                        onCheckedChange = onToggle,
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "签到通知",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = if (enabled) "签到结果实时提醒" else "已关闭",
                    fontSize = 12.5.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        val permContainer = if (hasNotificationPermission) {
            statusColors.successContainer
        } else {
            statusColors.waitingContainer
        }
        val permAccent = if (hasNotificationPermission) {
            statusColors.success
        } else {
            statusColors.waiting
        }
        val permOnContainer = if (hasNotificationPermission) {
            statusColors.onSuccessContainer
        } else {
            statusColors.onWaitingContainer
        }

        Surface(
            shape = RoundedCornerShape(16.dp),
            color = permContainer,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .background(permAccent.copy(alpha = 0.16f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (hasNotificationPermission) {
                            Icons.Rounded.Check
                        } else {
                            Icons.Rounded.ErrorOutline
                        },
                        contentDescription = null,
                        tint = permAccent,
                        modifier = Modifier.size(17.dp),
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = if (hasNotificationPermission) "系统通知已授权" else "系统通知未授权",
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = permOnContainer,
                    )
                    Text(
                        text = if (hasNotificationPermission) "状态栏提醒可用" else "开启以接收状态栏提醒",
                        fontSize = 11.5.sp,
                        color = permOnContainer.copy(alpha = 0.82f),
                    )
                }
                if (!hasNotificationPermission) {
                    Button(
                        onClick = { PermissionHelper.openNotificationSettings(context) },
                        shape = RoundedCornerShape(50),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary,
                        ),
                        elevation = ButtonDefaults.buttonElevation(
                            defaultElevation = 0.dp,
                            pressedElevation = 0.dp,
                        ),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                        modifier = Modifier.height(34.dp),
                    ) {
                        Text(
                            text = "去开启",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .alpha(previewAlpha),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = "预览",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp),
            )
            Card(
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                ),
                border = BorderStroke(1.dp, RollcallTheme.hairline),
                elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    NotifyPreviewRow(
                        iconBg = statusColors.successContainer,
                        iconTint = statusColors.success,
                        isSuccess = true,
                        tag = "签到成功",
                        time = "21:37",
                        title = "晚点名已签到",
                        body = "主账号 · 福州大学旗山校区",
                    )
                    HorizontalDivider(thickness = 0.75.dp, color = RollcallTheme.hairline)
                    NotifyPreviewRow(
                        iconBg = statusColors.waitingContainer,
                        iconTint = statusColors.waiting,
                        isSuccess = false,
                        tag = "需核实",
                        time = "21:42",
                        title = "请核实签到状态",
                        body = "请前往智汇福大确认记录",
                    )
                }
            }
        }

        OutlinedButton(
            onClick = {
                if (!hasNotificationPermission) {
                    PermissionHelper.openNotificationSettings(context)
                    onShowMessage("请先开启通知权限")
                } else {
                    onTestNotification()
                    onShowMessage("已发送测试通知")
                }
            },
            enabled = enabled,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, RollcallTheme.hairline),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                contentColor = MaterialTheme.colorScheme.onSurface,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp)
                .alpha(previewAlpha),
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Rounded.Send,
                contentDescription = null,
                modifier = Modifier
                    .padding(end = 8.dp)
                    .size(16.dp),
            )
            Text(
                text = "发送测试通知",
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun NotifyPreviewRow(
    iconBg: Color,
    iconTint: Color,
    isSuccess: Boolean,
    tag: String,
    time: String,
    title: String,
    body: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .background(iconBg, RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (isSuccess) Icons.Rounded.Check else Icons.Rounded.WarningAmber,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(18.dp),
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = tag,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = time,
                    fontSize = 11.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = title,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = body,
                fontSize = 12.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 关于页面：展示应用版本、默认校区、GCJ-02 坐标系与合规使用说明。 */
@Composable
private fun AboutPageContent() {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
            border = BorderStroke(1.dp, RollcallTheme.hairline),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 28.dp, horizontal = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(60.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "福",
                        color = MaterialTheme.colorScheme.onPrimary,
                        fontSize = 27.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Text(
                    text = "晚点名助手",
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Text(
                        text = "v${BuildConfig.VERSION_NAME}",
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    )
                }
            }
        }

        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
            border = BorderStroke(1.dp, RollcallTheme.hairline),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                AboutInfoRow(label = "校区", value = "福州大学旗山校区")
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    thickness = 0.75.dp,
                    color = RollcallTheme.hairline,
                )
                AboutInfoRow(label = "坐标系", value = "GCJ-02")
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 16.dp),
                    thickness = 0.75.dp,
                    color = RollcallTheme.hairline,
                )
                AboutInfoRow(label = "使用范围", value = "本人真实在校")
            }
        }
    }
}

@Composable
private fun AboutInfoRow(
    label: String,
    value: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            fontSize = 14.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

private fun formatCoordOrEmpty(value: Double): String {
    if (!value.isFinite() || value == 0.0) return ""
    return String.format(Locale.US, "%.6f", value)
}

private fun parseHourMinute(raw: String, fallbackHour: Int, fallbackMinute: Int): Pair<Int, Int> {
    val parts = raw.trim().split(':')
    if (parts.size != 2) return fallbackHour to fallbackMinute
    val hour = parts[0].toIntOrNull()
    val minute = parts[1].toIntOrNull()
    if (hour == null || minute == null || hour !in 0..23 || minute !in 0..59) {
        return fallbackHour to fallbackMinute
    }
    return hour to minute
}
