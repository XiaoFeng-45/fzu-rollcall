package cn.fzu.rollcall.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.EventBusy
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Login
import androidx.compose.material.icons.rounded.Logout
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.fzu.rollcall.data.AppConfig
import cn.fzu.rollcall.model.AccountConfig
import cn.fzu.rollcall.seat.SeatActionType
import cn.fzu.rollcall.seat.SeatBooking
import cn.fzu.rollcall.seat.SeatInfo
import cn.fzu.rollcall.seat.SeatPendingEntry
import cn.fzu.rollcall.seat.SeatSafetyRules
import cn.fzu.rollcall.ui.theme.RollcallTheme

/**
 * 顶部双模块切换胶囊（晚点名 | 学习中心），首页与历史页统一复用。
 */
@Composable
fun AppModeSwitcherPill(
    mode: AppModuleMode,
    onSelect: (AppModuleMode) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.8.dp, RollcallTheme.hairline),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            ModePillItem(
                label = "晚点名",
                selected = mode == AppModuleMode.ROLLCALL,
                onClick = { onSelect(AppModuleMode.ROLLCALL) },
            )
            ModePillItem(
                label = "学习中心",
                selected = mode == AppModuleMode.SEAT,
                onClick = { onSelect(AppModuleMode.SEAT) },
            )
        }
    }
}

@Composable
private fun ModePillItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
        shadowElevation = 0.dp,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) {
                MaterialTheme.colorScheme.onPrimary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
        )
    }
}

/**
 * 学习中心座位预约与签核工作台（嵌入首页学习中心模式）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SeatWorkbenchContent(
    viewModel: MainViewModel,
    onSwitchMode: (AppModuleMode) -> Unit,
    onOpenAccountsManage: () -> Unit,
) {
    val seatState by viewModel.seatUiState.collectAsStateWithLifecycle()
    val visibleAccounts by viewModel.visibleAccounts.collectAsStateWithLifecycle()
    val groupAName by viewModel.groupAName.collectAsStateWithLifecycle()
    val groupBName by viewModel.groupBName.collectAsStateWithLifecycle()

    val groupAAccounts = remember(visibleAccounts) {
        visibleAccounts.filter { it.groupId == AccountConfig.GROUP_A }
    }
    val groupBAccounts = remember(visibleAccounts) {
        visibleAccounts.filter { it.groupId == AccountConfig.GROUP_B }
    }
    val activeGroupAccounts = if (seatState.groupId == AccountConfig.GROUP_B) groupBAccounts else groupAAccounts
    val selectedAccount = remember(visibleAccounts, seatState.accountId) {
        visibleAccounts.firstOrNull { it.id == seatState.accountId }
            ?: activeGroupAccounts.firstOrNull()
            ?: AccountConfig(
                id = AccountConfig.ID_PRIMARY,
                displayName = AccountConfig.defaultDisplayName(AccountConfig.ID_PRIMARY),
            )
    }
    val pendingEntry: SeatPendingEntry? = remember(seatState.pendingByStudentId, selectedAccount.username) {
        val sid = selectedAccount.username.trim()
        if (sid.isEmpty()) null else seatState.pendingByStudentId[sid]
    }
    val isTrusted = remember(selectedAccount.id, visibleAccounts) {
        viewModel.isAccountTrusted(selectedAccount.id)
    }

    var showCampusNetworkTip by remember { mutableStateOf(true) }
    var showAccountSheet by remember { mutableStateOf(false) }
    var showDateSheet by remember { mutableStateOf(false) }
    var showSeatPickerSheet by remember { mutableStateOf(false) }
    var showFavoritesSheet by remember { mutableStateOf(false) }
    var showConfirmExecuteDialog by remember { mutableStateOf(false) }

    val bottomClearance = rememberDockClearanceBottom()
    val statusColors = RollcallTheme.statusColors

    // 进入学习中心功能页时的网络环境提示弹窗
    if (showCampusNetworkTip) {
        AlertDialog(
            onDismissRequest = { showCampusNetworkTip = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = { Text("提示", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = "仅支持校园网环境或通过atrust获得校内IP使用",
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                )
            },
            confirmButton = {
                Button(
                    onClick = { showCampusNetworkTip = false },
                    shape = RoundedCornerShape(50),
                    elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp),
                ) {
                    Text("知道了", fontWeight = FontWeight.SemiBold)
                }
            },
        )
    }

    // 只读预览弹窗
    if (!seatState.previewTitle.isNullOrBlank() && !seatState.previewBody.isNullOrBlank()) {
        AlertDialog(
            onDismissRequest = { viewModel.dismissSeatPreview() },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = { Text(seatState.previewTitle.orEmpty(), fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = seatState.previewBody.orEmpty(),
                    fontSize = 13.5.sp,
                    lineHeight = 20.sp,
                )
            },
            confirmButton = {
                Button(
                    onClick = { viewModel.dismissSeatPreview() },
                    shape = RoundedCornerShape(50),
                ) {
                    Text("知道了")
                }
            },
        )
    }

    // 提交前二次确认弹窗
    if (showConfirmExecuteDialog) {
        val summaryLine = buildLocalConfirmSummary(
            accountLabel = viewModel.fullAccountLabel(selectedAccount),
            studentId = selectedAccount.username,
            state = seatState,
        )
        AlertDialog(
            onDismissRequest = { showConfirmExecuteDialog = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = { Text("确认${seatState.action.label}", fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = summaryLine,
                    fontSize = 13.5.sp,
                    lineHeight = 21.sp,
                )
            },
            dismissButton = {
                TextButton(onClick = { showConfirmExecuteDialog = false }) {
                    Text("取消")
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        showConfirmExecuteDialog = false
                        viewModel.executeCurrentSeatAction()
                    },
                    shape = RoundedCornerShape(50),
                    colors = if (seatState.action == SeatActionType.CANCEL) {
                        ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        )
                    } else {
                        ButtonDefaults.buttonColors()
                    },
                ) {
                    Text("确认提交", fontWeight = FontWeight.SemiBold)
                }
            },
        )
    }

    // 账号选择抽屉（当前分组内最多 7 个账号）
    if (showAccountSheet) {
        SeatAccountPickerSheet(
            groupName = if (seatState.groupId == AccountConfig.GROUP_B) groupBName else groupAName,
            accounts = activeGroupAccounts,
            selectedAccountId = selectedAccount.id,
            pendingByStudentId = seatState.pendingByStudentId,
            isTrustedProvider = { viewModel.isAccountTrusted(it) },
            onSelect = { accId ->
                showAccountSheet = false
                viewModel.selectSeatAccount(accId)
            },
            onDismiss = { showAccountSheet = false },
        )
    }

    // 预约日期抽屉（今天至 6 天后，纯 YYYY-MM-DD 格式）
    if (showDateSheet) {
        SeatDatePickerSheet(
            selectedDate = seatState.date,
            onSelect = { d ->
                showDateSheet = false
                viewModel.setSeatDate(d)
            },
            onDismiss = { showDateSheet = false },
        )
    }

    // 4F / 5F 实时选座与收藏抽屉
    if (showSeatPickerSheet) {
        SeatCatalogPickerSheet(
            date = seatState.date,
            beginTime = seatState.beginTime,
            endTime = seatState.endTime,
            floor = seatState.catalogFloor,
            seats = seatState.catalogSeats,
            errorMessage = seatState.catalogError,
            isLoading = seatState.isCatalogLoading,
            selectedSeat = seatState.selectedSeat,
            favorites = seatState.favorites,
            onSelectFloor = { fl -> viewModel.loadSeatCatalog(fl) },
            onRetry = { viewModel.loadSeatCatalog(seatState.catalogFloor) },
            onPickSeat = { seat ->
                showSeatPickerSheet = false
                viewModel.pickLiveSeat(seat)
            },
            onToggleFavorite = { seat -> viewModel.toggleSeatFavorite(seat) },
            onDismiss = { showSeatPickerSheet = false },
        )
    }

    // 常座收藏与预约优先级管理抽屉
    if (showFavoritesSheet) {
        SeatFavoritesManageSheet(
            favorites = seatState.favorites,
            prioritySeats = seatState.prioritySeats,
            onAddToPriority = { viewModel.addSeatToPriority(it) },
            onMovePriority = { idx, delta -> viewModel.movePrioritySeat(idx, delta) },
            onRemovePriority = { idx -> viewModel.removePrioritySeat(idx) },
            onRemoveFavorite = { viewModel.toggleSeatFavorite(it) },
            onDismiss = { showFavoritesSheet = false },
        )
    }

    Box(modifier = Modifier.fillMaxSize()) {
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
            // 顶部栏：晚点名 | 学习中心 切换胶囊 + 常座入口
            item(key = "seat_header") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AppModeSwitcherPill(
                        mode = AppModuleMode.SEAT,
                        onSelect = onSwitchMode,
                    )

                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(0.8.dp, RollcallTheme.hairline),
                        modifier = Modifier
                            .shadow(
                                elevation = if (RollcallTheme.isDark) 0.dp else 3.dp,
                                shape = RoundedCornerShape(50),
                                clip = false,
                                ambientColor = RollcallTheme.cardShadowAmbient,
                                spotColor = RollcallTheme.cardShadowSpot,
                            )
                            .clip(RoundedCornerShape(50))
                            .clickable { showFavoritesSheet = true },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.StarBorder,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(15.dp),
                            )
                            Text(
                                text = "常座 · ${seatState.prioritySeats.size}",
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }

            // A / B 分组与组内账号选择卡
            item(key = "seat_account_card") {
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
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                        verticalArrangement = Arrangement.spacedBy(11.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                            ) {
                                Row(modifier = Modifier.padding(3.dp)) {
                                    GroupSwitchPill(
                                        label = "$groupAName (${groupAAccounts.size})",
                                        selected = seatState.groupId == AccountConfig.GROUP_A,
                                        onClick = { viewModel.selectSeatGroup(AccountConfig.GROUP_A) },
                                    )
                                    GroupSwitchPill(
                                        label = "$groupBName (${groupBAccounts.size})",
                                        selected = seatState.groupId == AccountConfig.GROUP_B,
                                        onClick = { viewModel.selectSeatGroup(AccountConfig.GROUP_B) },
                                    )
                                }
                            }

                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .clickable(onClick = onOpenAccountsManage)
                                    .padding(horizontal = 6.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "管理",
                                    fontSize = 12.5.sp,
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

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainer)
                                .clickable { showAccountSheet = true }
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                val configured = selectedAccount.username.isNotBlank() && selectedAccount.password.isNotBlank()
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .background(
                                            when {
                                                !configured -> MaterialTheme.colorScheme.outline
                                                isTrusted -> statusColors.success
                                                else -> statusColors.waiting
                                            },
                                            CircleShape,
                                        ),
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Text(
                                            text = accountDisplayLabel(selectedAccount),
                                            fontSize = 14.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (selectedAccount.isGroupPrimary) {
                                            Surface(
                                                shape = RoundedCornerShape(50),
                                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                            ) {
                                                Text(
                                                    text = "晚点名主号",
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        text = if (configured) {
                                            "${selectedAccount.username} · ${if (isTrusted) "已认证" else "待验证"}"
                                        } else {
                                            "未配置学号密码，点击右上角管理填写"
                                        },
                                        fontSize = 12.sp,
                                        fontFamily = if (configured) FontFamily.Monospace else FontFamily.Default,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Icon(
                                imageVector = Icons.Rounded.KeyboardArrowDown,
                                contentDescription = "切换账号",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }

            // 按学号隔离的待核实锁定横幅（仅在当前选中学号存在未核实事务时显示）
            if (pendingEntry != null) {
                item(key = "seat_pending_lock") {
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = statusColors.waitingContainer,
                        border = BorderStroke(1.dp, statusColors.waiting.copy(alpha = 0.28f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "当前账号有待核实操作",
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = statusColors.onWaitingContainer,
                                )
                                Text(
                                    text = pendingEntry.studentId,
                                    fontSize = 11.5.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = statusColors.onWaitingContainer.copy(alpha = 0.8f),
                                )
                            }
                            Text(
                                text = pendingEntry.summary,
                                fontSize = 12.5.sp,
                                color = statusColors.onWaitingContainer,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "不影响其他账号操作",
                                    fontSize = 11.5.sp,
                                    color = statusColors.onWaitingContainer.copy(alpha = 0.8f),
                                )
                                Button(
                                    onClick = { viewModel.resolveSeatPending(pendingEntry.studentId) },
                                    shape = RoundedCornerShape(50),
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                                    modifier = Modifier.height(32.dp),
                                ) {
                                    Text("已核实并解除", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                }
                            }
                        }
                    }
                }
            }

            // 3 + 2 五大手动操作选择器
            item(key = "seat_action_grid") {
                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        SeatActionTile(
                            label = "签到",
                            icon = Icons.Rounded.Login,
                            selected = seatState.action == SeatActionType.SIGNIN,
                            onClick = { viewModel.selectSeatAction(SeatActionType.SIGNIN) },
                            modifier = Modifier.weight(1f),
                        )
                        SeatActionTile(
                            label = "补签",
                            icon = Icons.Rounded.Refresh,
                            selected = seatState.action == SeatActionType.MAKEUP,
                            onClick = { viewModel.selectSeatAction(SeatActionType.MAKEUP) },
                            modifier = Modifier.weight(1f),
                        )
                        SeatActionTile(
                            label = "签退",
                            icon = Icons.Rounded.Logout,
                            selected = seatState.action == SeatActionType.SIGNOUT,
                            onClick = { viewModel.selectSeatAction(SeatActionType.SIGNOUT) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        SeatActionTile(
                            label = "预约座位",
                            icon = Icons.Rounded.CalendarMonth,
                            selected = seatState.action == SeatActionType.RESERVE,
                            onClick = { viewModel.selectSeatAction(SeatActionType.RESERVE) },
                            modifier = Modifier.weight(1f),
                        )
                        SeatActionTile(
                            label = "取消预约",
                            icon = Icons.Rounded.EventBusy,
                            selected = seatState.action == SeatActionType.CANCEL,
                            onClick = { viewModel.selectSeatAction(SeatActionType.CANCEL) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }

            // 动态操作工作台卡片
            item(key = "seat_action_workbench") {
                val isBlocked = pendingEntry != null && !(
                    seatState.action == SeatActionType.MAKEUP &&
                        pendingEntry.actionCode == SeatActionType.MAKEUP.historyCode &&
                        pendingEntry.bookingId.isNotEmpty() &&
                        pendingEntry.bookingId == seatState.selectedMakeupBookingId
                    )
                when (seatState.action) {
                    SeatActionType.RESERVE -> SeatReserveWorkbenchCard(
                        state = seatState,
                        isBlocked = isBlocked,
                        onOpenDateDrawer = { showDateSheet = true },
                        onSelectTimeRange = { b, e -> viewModel.setSeatTimeRange(b, e) },
                        onResolvePriority = { viewModel.resolveSeatByPriority() },
                        onOpenSeatPicker = {
                            showSeatPickerSheet = true
                            viewModel.loadSeatCatalog(seatState.catalogFloor)
                        },
                        onPreview = { viewModel.previewCurrentSeatAction() },
                        onRequestConfirm = { showConfirmExecuteDialog = true },
                    )

                    SeatActionType.SIGNIN, SeatActionType.SIGNOUT -> SeatCurrentSlotWorkbenchCard(
                        isSignOut = seatState.action == SeatActionType.SIGNOUT,
                        matchedBooking = seatState.currentSlotBooking,
                        isBlocked = isBlocked,
                        onPreview = { viewModel.previewCurrentSeatAction() },
                        onRequestConfirm = { showConfirmExecuteDialog = true },
                    )

                    SeatActionType.MAKEUP -> SeatBookingListWorkbenchCard(
                        title = "手动补签",
                        confirmLabel = "确认补签",
                        isDestructive = false,
                        bookings = seatState.makeupBookings,
                        selectedId = seatState.selectedMakeupBookingId,
                        isBlocked = isBlocked,
                        onRefresh = { viewModel.refreshMakeupBookings() },
                        onSelect = { viewModel.selectMakeupBooking(it) },
                        onPreview = { viewModel.previewCurrentSeatAction() },
                        onRequestConfirm = { showConfirmExecuteDialog = true },
                    )

                    SeatActionType.CANCEL -> SeatBookingListWorkbenchCard(
                        title = "取消预约",
                        confirmLabel = "确认取消",
                        isDestructive = true,
                        bookings = seatState.cancellableBookings,
                        selectedId = seatState.selectedCancelBookingId,
                        isBlocked = isBlocked,
                        onRefresh = { viewModel.refreshCancellableBookings() },
                        onSelect = { viewModel.selectCancelBooking(it) },
                        onPreview = { viewModel.previewCurrentSeatAction() },
                        onRequestConfirm = { showConfirmExecuteDialog = true },
                    )
                }
            }
        }

        // 操作执行中的轻提示浮层
        if (seatState.isBusy) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.25f))
                    .clickable(enabled = false, onClick = {}),
                contentAlignment = Alignment.Center,
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(0.8.dp, RollcallTheme.hairline),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 22.dp, vertical = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.4.dp,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = seatState.busyLabel.ifBlank { "处理中…" },
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupSwitchPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(50),
        color = if (selected) MaterialTheme.colorScheme.surfaceContainerLow else Color.Transparent,
        shadowElevation = 0.dp,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (selected) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun SeatActionTile(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(18.dp)
    Surface(
        shape = shape,
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerLow,
        border = if (selected) null else BorderStroke(0.8.dp, RollcallTheme.hairline),
        shadowElevation = 0.dp,
        modifier = modifier
            .shadow(
                elevation = if (selected) 6.dp else RollcallTheme.cardShadowElevation,
                shape = shape,
                clip = false,
                ambientColor = RollcallTheme.cardShadowAmbient,
                spotColor = RollcallTheme.cardShadowSpot,
            )
            .clip(shape)
            .clickable(onClick = onClick),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 13.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (selected) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                modifier = Modifier.size(19.dp),
            )
            Text(
                text = label,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (selected) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun SeatReserveWorkbenchCard(
    state: SeatWorkbenchUiState,
    isBlocked: Boolean,
    onOpenDateDrawer: () -> Unit,
    onSelectTimeRange: (String, String) -> Unit,
    onResolvePriority: () -> Unit,
    onOpenSeatPicker: () -> Unit,
    onPreview: () -> Unit,
    onRequestConfirm: () -> Unit,
) {
    val cardShape = RoundedCornerShape(22.dp)
    val statusColors = RollcallTheme.statusColors
    var beginMenuOpen by remember { mutableStateOf(false) }
    var endMenuOpen by remember { mutableStateOf(false) }

    val bMin = SeatSafetyRules.parseHalfHourMinutes(state.beginTime).coerceAtLeast(SeatSafetyRules.OPEN_MINUTES)
    val eMin = SeatSafetyRules.parseHalfHourMinutes(state.endTime).coerceAtLeast(bMin + 30)
    val validEnds = remember(state.beginTime) { SeatSafetyRules.validEndSlotsFor(state.beginTime) }
    val span = (SeatSafetyRules.CLOSE_MINUTES - SeatSafetyRules.OPEN_MINUTES).toFloat()
    val leftFrac = ((bMin - SeatSafetyRules.OPEN_MINUTES) / span).coerceIn(0f, 1f)
    val widthFrac = ((eMin - bMin) / span).coerceIn(0.03f, 1f - leftFrac)

    Card(
        shape = cardShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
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
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = "预约座位",
                fontSize = 15.5.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )

            // 单行预约日期选择器 → 点击底部抽屉选 7 天纯 YYYY-MM-DD 日期
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .clickable(onClick = onOpenDateDrawer)
                    .padding(horizontal = 14.dp, vertical = 11.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "预约日期",
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = state.date,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "选择日期",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(17.dp),
                    )
                }
            }

            // 预约时段（上午/下午/晚上快捷 + 08:00–22:30 半小时下拉 + 全天时间轴）
            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "预约时段",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(
                            Triple("上午", "08:00", "12:30"),
                            Triple("下午", "13:00", "17:30"),
                            Triple("晚上", "18:00", "22:30"),
                        ).forEach { (label, b, e) ->
                            val hit = state.beginTime == b && state.endTime == e
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = if (hit) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .clickable { onSelectTimeRange(b, e) },
                            ) {
                                Text(
                                    text = label,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (hit) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                )
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(modifier = Modifier.weight(1f)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainer)
                                .clickable { beginMenuOpen = true }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("开始", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = state.beginTime,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Icon(
                                    imageVector = Icons.Rounded.KeyboardArrowDown,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                        DropdownMenu(
                            expanded = beginMenuOpen,
                            onDismissRequest = { beginMenuOpen = false },
                            modifier = Modifier
                                .heightIn(max = 260.dp)
                                .background(MaterialTheme.colorScheme.surfaceContainerLow),
                        ) {
                            SeatSafetyRules.ALL_HALF_HOUR_SLOTS.dropLast(1).forEach { slot ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = slot,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = if (slot == state.beginTime) FontWeight.Bold else FontWeight.Normal,
                                        )
                                    },
                                    onClick = {
                                        beginMenuOpen = false
                                        onSelectTimeRange(slot, state.endTime)
                                    },
                                )
                            }
                        }
                    }

                    Box(modifier = Modifier.weight(1f)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainer)
                                .clickable { endMenuOpen = true }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text("结束", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = state.endTime,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Icon(
                                    imageVector = Icons.Rounded.KeyboardArrowDown,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                        DropdownMenu(
                            expanded = endMenuOpen,
                            onDismissRequest = { endMenuOpen = false },
                            modifier = Modifier
                                .heightIn(max = 260.dp)
                                .background(MaterialTheme.colorScheme.surfaceContainerLow),
                        ) {
                            validEnds.forEach { slot ->
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            text = slot,
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = if (slot == state.endTime) FontWeight.Bold else FontWeight.Normal,
                                        )
                                    },
                                    onClick = {
                                        endMenuOpen = false
                                        onSelectTimeRange(state.beginTime, slot)
                                    },
                                )
                            }
                        }
                    }
                }

                // 全天 08:00–22:30 可视化时间轴
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainer),
                    ) {
                        if (leftFrac > 0.001f) {
                            Spacer(modifier = Modifier.weight(leftFrac))
                        }
                        Box(
                            modifier = Modifier
                                .weight(widthFrac)
                                .fillMaxHeight()
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary),
                        )
                        val rightFrac = (1f - leftFrac - widthFrac).coerceAtLeast(0f)
                        if (rightFrac > 0.001f) {
                            Spacer(modifier = Modifier.weight(rightFrac))
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        listOf("08:00", "13:00", "18:00", "22:30").forEach { mark ->
                            Text(
                                text = mark,
                                fontSize = 10.sp,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            // 目标座位展示 + 双选座入口
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "目标座位",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (state.selectedSeat != null && state.selectedSeatSource.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = statusColors.successContainer,
                        ) {
                            Text(
                                text = state.selectedSeatSource,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = statusColors.onSuccessContainer,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 2.dp),
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = state.selectedSeat?.let { "旗山 ${it.floor} 楼 · ${it.name} 号" } ?: "尚未选定座位",
                        fontSize = 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (state.selectedSeat != null) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(0.8.dp, RollcallTheme.hairline),
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable(onClick = onOpenSeatPicker),
                    ) {
                        Text(
                            text = if (state.selectedSeat != null) "换座" else "选座",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = onResolvePriority,
                        shape = RoundedCornerShape(13.dp),
                        border = BorderStroke(0.8.dp, RollcallTheme.hairline),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(38.dp),
                    ) {
                        Text("按优先级选空位", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = onOpenSeatPicker,
                        shape = RoundedCornerShape(13.dp),
                        border = BorderStroke(0.8.dp, RollcallTheme.hairline),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(38.dp),
                    ) {
                        Text("4F / 5F 实时选座", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    }
                }
            }

            SeatPreviewAndConfirmBar(
                confirmLabel = "确认预约",
                confirmEnabled = !isBlocked && state.selectedSeat != null,
                isDestructive = false,
                onPreview = onPreview,
                onConfirm = onRequestConfirm,
            )
        }
    }
}

@Composable
private fun SeatCurrentSlotWorkbenchCard(
    isSignOut: Boolean,
    matchedBooking: SeatBooking?,
    isBlocked: Boolean,
    onPreview: () -> Unit,
    onRequestConfirm: () -> Unit,
) {
    val cardShape = RoundedCornerShape(22.dp)
    Card(
        shape = cardShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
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
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                text = if (isSignOut) "座位签退" else "座位签到",
                fontSize = 15.5.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .padding(horizontal = 14.dp, vertical = 13.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (matchedBooking != null) {
                    Text(
                        text = "${matchedBooking.beginTime}–${matchedBooking.endTime}",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "旗山 ${matchedBooking.floor} 楼 · ${matchedBooking.seatName} 号",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Text(
                        text = "当前时段待核验",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            SeatPreviewAndConfirmBar(
                confirmLabel = if (isSignOut) "确认签退" else "确认签到",
                confirmEnabled = !isBlocked,
                isDestructive = false,
                onPreview = onPreview,
                onConfirm = onRequestConfirm,
            )
        }
    }
}

@Composable
private fun SeatBookingListWorkbenchCard(
    title: String,
    confirmLabel: String,
    isDestructive: Boolean,
    bookings: List<SeatBooking>,
    selectedId: String,
    isBlocked: Boolean,
    onRefresh: () -> Unit,
    onSelect: (String) -> Unit,
    onPreview: () -> Unit,
    onRequestConfirm: () -> Unit,
) {
    val cardShape = RoundedCornerShape(22.dp)
    Card(
        shape = cardShape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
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
                    text = title,
                    fontSize = 15.5.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "刷新列表",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(onClick = onRefresh)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }

            if (bookings.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .padding(vertical = 20.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "暂无可操作记录，点击右上角刷新",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    bookings.forEach { bk ->
                        val active = bk.id == selectedId
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainer)
                                .border(
                                    width = if (active) 1.2.dp else 0.dp,
                                    color = if (active) MaterialTheme.colorScheme.primary else Color.Transparent,
                                    shape = RoundedCornerShape(16.dp),
                                )
                                .clickable { onSelect(bk.id) }
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "${bk.date} · ${bk.beginTime}–${bk.endTime}",
                                    fontSize = 13.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "旗山 ${bk.floor} 楼 · ${bk.seatName} 号",
                                    fontSize = 12.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (active) {
                                Box(
                                    modifier = Modifier
                                        .size(20.dp)
                                        .background(MaterialTheme.colorScheme.primary, CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.onPrimary,
                                        modifier = Modifier.size(13.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            SeatPreviewAndConfirmBar(
                confirmLabel = confirmLabel,
                confirmEnabled = !isBlocked && selectedId.isNotEmpty(),
                isDestructive = isDestructive,
                onPreview = onPreview,
                onConfirm = onRequestConfirm,
            )
        }
    }
}

@Composable
private fun SeatPreviewAndConfirmBar(
    confirmLabel: String,
    confirmEnabled: Boolean,
    isDestructive: Boolean,
    onPreview: () -> Unit,
    onConfirm: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        OutlinedButton(
            onClick = onPreview,
            shape = RoundedCornerShape(15.dp),
            border = BorderStroke(0.8.dp, RollcallTheme.hairline),
            modifier = Modifier
                .weight(2f)
                .height(46.dp),
        ) {
            Text("先预览", fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
        Button(
            onClick = onConfirm,
            enabled = confirmEnabled,
            shape = RoundedCornerShape(15.dp),
            colors = if (isDestructive) {
                ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                )
            } else {
                ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                )
            },
            elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp, pressedElevation = 0.dp),
            modifier = Modifier
                .weight(3f)
                .height(46.dp),
        ) {
            Text(confirmLabel, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

// ==================== 底部抽屉集合 ====================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SeatAccountPickerSheet(
    groupName: String,
    accounts: List<AccountConfig>,
    selectedAccountId: String,
    pendingByStudentId: Map<String, SeatPendingEntry>,
    isTrustedProvider: (String) -> Boolean,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val statusColors = RollcallTheme.statusColors

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "选择$groupName 账号（${accounts.size}/${AccountConfig.MAX_ACCOUNTS_PER_GROUP}）",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            LazyColumn(
                modifier = Modifier.heightIn(max = 380.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(accounts, key = { it.id }) { acc ->
                    val selected = acc.id == selectedAccountId
                    val hasPending = acc.username.isNotBlank() && pendingByStudentId.containsKey(acc.username.trim())
                    val trusted = isTrustedProvider(acc.id)
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(
                            if (selected) 1.2.dp else 0.8.dp,
                            if (selected) MaterialTheme.colorScheme.primary else RollcallTheme.hairline,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .clickable { onSelect(acc.id) },
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        text = accountDisplayLabel(acc),
                                        fontSize = 14.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    if (acc.isGroupPrimary) {
                                        Surface(
                                            shape = RoundedCornerShape(50),
                                            color = MaterialTheme.colorScheme.surfaceContainer,
                                        ) {
                                            Text(
                                                text = "主账号",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                    if (hasPending) {
                                        Surface(
                                            shape = RoundedCornerShape(50),
                                            color = statusColors.waitingContainer,
                                        ) {
                                            Text(
                                                text = "待核实",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = statusColors.onWaitingContainer,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = if (acc.username.isNotBlank()) {
                                        "${acc.username} · ${if (trusted) "已认证" else "待验证"}"
                                    } else {
                                        "未填写学号密码"
                                    },
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            if (selected) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp),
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
private fun SeatDatePickerSheet(
    selectedDate: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val today = remember { AppConfig.beijingToday() }
    val dates = remember(today) {
        (0L..SeatSafetyRules.BOOKING_ADVANCE_DAYS).map { today.plusDays(it).toString() }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "选择预约日期",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            dates.forEach { d ->
                val selected = d == selectedDate
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(
                        if (selected) 1.2.dp else 0.8.dp,
                        if (selected) MaterialTheme.colorScheme.primary else RollcallTheme.hairline,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .clickable { onSelect(d) },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 13.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = d,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        if (selected) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SeatCatalogPickerSheet(
    date: String,
    beginTime: String,
    endTime: String,
    floor: Int,
    seats: List<SeatInfo>,
    errorMessage: String?,
    isLoading: Boolean,
    selectedSeat: SeatInfo?,
    favorites: List<SeatInfo>,
    onSelectFloor: (Int) -> Unit,
    onRetry: () -> Unit,
    onPickSeat: (SeatInfo) -> Unit,
    onToggleFavorite: (SeatInfo) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val statusColors = RollcallTheme.statusColors
    var search by remember { mutableStateOf("") }
    var gridMode by remember { mutableStateOf(true) }
    val favKeys = remember(favorites) { favorites.map { it.compositeKey }.toSet() }
    val shownSeats = remember(seats, search) {
        val q = search.trim()
        if (q.isEmpty()) seats else seats.filter { it.name.contains(q, ignoreCase = true) }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .padding(bottom = 26.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "旗山学习中心 · 实时选座",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = "$date · $beginTime–$endTime",
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Row(modifier = Modifier.padding(3.dp)) {
                        listOf(4, 5).forEach { fl ->
                            val active = floor == fl
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = if (active) MaterialTheme.colorScheme.primary else Color.Transparent,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(50))
                                    .clickable { onSelectFloor(fl) },
                            ) {
                                Text(
                                    text = "${fl}楼",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (active) {
                                        MaterialTheme.colorScheme.onPrimary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
                                )
                            }
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(0.8.dp, RollcallTheme.hairline),
                    modifier = Modifier
                        .weight(1f)
                        .height(36.dp),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Search,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(15.dp),
                        )
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                            if (search.isEmpty()) {
                                Text(
                                    text = "搜座位号",
                                    fontSize = 12.5.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                                )
                            }
                            BasicTextField(
                                value = search,
                                onValueChange = { search = it },
                                singleLine = true,
                                textStyle = TextStyle(
                                    fontSize = 13.sp,
                                    color = MaterialTheme.colorScheme.onSurface,
                                ),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (search.isNotEmpty()) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "清除",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier
                                    .size(15.dp)
                                    .clickable { search = "" },
                            )
                        }
                    }
                }

                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(0.8.dp, RollcallTheme.hairline),
                    modifier = Modifier
                        .height(36.dp)
                        .clip(RoundedCornerShape(50))
                        .clickable { gridMode = !gridMode },
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 11.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = if (gridMode) "列表" else "网格",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }

            if (isLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(260.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(26.dp),
                        strokeWidth = 2.4.dp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            } else if (shownSeats.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp)
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Text(
                            text = errorMessage?.takeIf { it.isNotBlank() } ?: "暂无匹配座位",
                            fontSize = 13.5.sp,
                            lineHeight = 20.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (!errorMessage.isNullOrBlank()) {
                            OutlinedButton(
                                onClick = onRetry,
                                shape = RoundedCornerShape(50),
                                border = BorderStroke(1.dp, RollcallTheme.hairline),
                            ) {
                                Text("重试", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            } else if (gridMode) {
                val rows = remember(shownSeats) { shownSeats.chunked(3) }
                LazyColumn(
                    modifier = Modifier.heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(rows) { chunk ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            chunk.forEach { seat ->
                                val isFav = seat.compositeKey in favKeys
                                val isSel = selectedSeat?.compositeKey == seat.compositeKey
                                Surface(
                                    shape = RoundedCornerShape(15.dp),
                                    color = when {
                                        isSel -> MaterialTheme.colorScheme.primary
                                        seat.available -> MaterialTheme.colorScheme.surfaceContainerLow
                                        else -> MaterialTheme.colorScheme.surfaceContainer
                                    },
                                    border = if (isSel || !seat.available) null else BorderStroke(0.8.dp, RollcallTheme.hairline),
                                    modifier = Modifier
                                        .weight(1f)
                                        .alpha(if (seat.available || isSel) 1f else 0.7f)
                                        .clip(RoundedCornerShape(15.dp))
                                        .clickable(enabled = seat.available) { onPickSeat(seat) },
                                ) {
                                    Column(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = seat.name,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = FontFamily.Monospace,
                                                color = if (isSel) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                            )
                                            Icon(
                                                imageVector = if (isFav) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                                                contentDescription = "收藏",
                                                tint = if (isSel) {
                                                    MaterialTheme.colorScheme.onPrimary
                                                } else if (isFav) {
                                                    statusColors.waiting
                                                } else {
                                                    MaterialTheme.colorScheme.onSurfaceVariant
                                                },
                                                modifier = Modifier
                                                    .size(16.dp)
                                                    .clickable { onToggleFavorite(seat) },
                                            )
                                        }
                                        Text(
                                            text = when {
                                                isSel -> "已选中"
                                                seat.available -> "空闲"
                                                else -> "已占用"
                                            },
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = when {
                                                isSel -> MaterialTheme.colorScheme.onPrimary
                                                seat.available -> statusColors.success
                                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                        )
                                    }
                                }
                            }
                            repeat(3 - chunk.size) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.heightIn(max = 380.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(shownSeats, key = { it.compositeKey }) { seat ->
                        val isFav = seat.compositeKey in favKeys
                        Surface(
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            border = BorderStroke(0.8.dp, RollcallTheme.hairline),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column {
                                    Text(
                                        text = seat.displayLabel,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace,
                                    )
                                    Text(
                                        text = if (seat.available) "空闲" else "已占用",
                                        fontSize = 11.5.sp,
                                        color = if (seat.available) statusColors.success else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        onClick = { onToggleFavorite(seat) },
                                        shape = RoundedCornerShape(50),
                                        border = BorderStroke(0.8.dp, RollcallTheme.hairline),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                        modifier = Modifier.height(32.dp),
                                    ) {
                                        Text(if (isFav) "已收藏" else "收藏", fontSize = 12.sp)
                                    }
                                    if (seat.available) {
                                        Button(
                                            onClick = { onPickSeat(seat) },
                                            shape = RoundedCornerShape(50),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                                            modifier = Modifier.height(32.dp),
                                        ) {
                                            Text("选此座", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 常座收藏与预约优先级管理抽屉（首页学习中心与设置页均可直接呼出）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SeatFavoritesManageSheet(
    favorites: List<SeatInfo>,
    prioritySeats: List<SeatInfo>,
    onAddToPriority: (SeatInfo) -> Unit,
    onMovePriority: (Int, Int) -> Unit,
    onRemovePriority: (Int) -> Unit,
    onRemoveFavorite: (SeatInfo) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showPriorityTab by remember { mutableStateOf(true) }
    val prioKeys = remember(prioritySeats) { prioritySeats.map { it.compositeKey }.toSet() }
    val statusColors = RollcallTheme.statusColors

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.background,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "常座收藏与预约优先级",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )

            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                Row(modifier = Modifier.padding(3.dp)) {
                    listOf(
                        true to "预约优先级 (${prioritySeats.size})",
                        false to "全部收藏 (${favorites.size})",
                    ).forEach { (isPrio, label) ->
                        val active = showPriorityTab == isPrio
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = if (active) MaterialTheme.colorScheme.primary else Color.Transparent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .clickable { showPriorityTab = isPrio },
                        ) {
                            Text(
                                text = label,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (active) {
                                    MaterialTheme.colorScheme.onPrimary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                                modifier = Modifier.padding(horizontal = 13.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }

            if (showPriorityTab) {
                if (prioritySeats.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 36.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "暂无优先级座位，可在「全部收藏」中加入",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        itemsIndexed(prioritySeats, key = { _, it -> it.compositeKey }) { index, seat ->
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(0.8.dp, RollcallTheme.hairline),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .size(24.dp)
                                                .background(MaterialTheme.colorScheme.primary, CircleShape),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = "${index + 1}",
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                fontFamily = FontFamily.Monospace,
                                                color = MaterialTheme.colorScheme.onPrimary,
                                            )
                                        }
                                        Text(
                                            text = seat.displayLabel,
                                            fontSize = 14.5.sp,
                                            fontWeight = FontWeight.Bold,
                                            fontFamily = FontFamily.Monospace,
                                        )
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        MiniRoundIconBtn(
                                            icon = Icons.Rounded.ArrowUpward,
                                            enabled = index > 0,
                                            onClick = { onMovePriority(index, -1) },
                                        )
                                        MiniRoundIconBtn(
                                            icon = Icons.Rounded.ArrowDownward,
                                            enabled = index < prioritySeats.lastIndex,
                                            onClick = { onMovePriority(index, 1) },
                                        )
                                        MiniRoundIconBtn(
                                            icon = Icons.Rounded.Close,
                                            enabled = true,
                                            onClick = { onRemovePriority(index) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                if (favorites.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 36.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = "暂无收藏座位，可在实时选座中点击星标收藏",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(favorites, key = { it.compositeKey }) { seat ->
                            val inPrio = seat.compositeKey in prioKeys
                            Surface(
                                shape = RoundedCornerShape(16.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(0.8.dp, RollcallTheme.hairline),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = seat.displayLabel,
                                        fontSize = 14.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        fontFamily = FontFamily.Monospace,
                                    )
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        if (inPrio) {
                                            Surface(
                                                shape = RoundedCornerShape(50),
                                                color = statusColors.successContainer,
                                            ) {
                                                Text(
                                                    text = "已在优先级",
                                                    fontSize = 11.5.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    color = statusColors.onSuccessContainer,
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                                )
                                            }
                                        } else {
                                            Button(
                                                onClick = { onAddToPriority(seat) },
                                                shape = RoundedCornerShape(50),
                                                contentPadding = PaddingValues(horizontal = 11.dp, vertical = 0.dp),
                                                modifier = Modifier.height(30.dp),
                                            ) {
                                                Text("加入优先级", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                                            }
                                        }
                                        MiniRoundIconBtn(
                                            icon = Icons.Rounded.Close,
                                            enabled = true,
                                            onClick = { onRemoveFavorite(seat) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniRoundIconBtn(
    icon: ImageVector,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .alpha(if (enabled) 1f else 0.35f)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.size(15.dp),
        )
    }
}

private fun buildLocalConfirmSummary(
    accountLabel: String,
    studentId: String,
    state: SeatWorkbenchUiState,
): String {
    val who = "$accountLabel（${studentId.ifBlank { "未填学号" }}）"
    return when (state.action) {
        SeatActionType.RESERVE -> {
            val s = state.selectedSeat
            "账号：$who\n日期：${state.date}\n时段：${state.beginTime}–${state.endTime}\n座位：${s?.let { "旗山 ${it.floor} 楼 ${it.name} 号" } ?: "未选择"}"
        }
        SeatActionType.SIGNIN -> {
            val cur = state.currentSlotBooking
            if (cur != null) {
                "账号：$who\n时段：${cur.beginTime}–${cur.endTime}\n座位：旗山 ${cur.floor} 楼 ${cur.seatName} 号"
            } else {
                "账号：$who\n将按当前时段唯一有效预约执行签到。"
            }
        }
        SeatActionType.SIGNOUT -> {
            val cur = state.currentSlotBooking
            if (cur != null) {
                "账号：$who\n时段：${cur.beginTime}–${cur.endTime}\n座位：旗山 ${cur.floor} 楼 ${cur.seatName} 号"
            } else {
                "账号：$who\n将按当前时段已签到预约执行签退。"
            }
        }
        SeatActionType.MAKEUP -> {
            val bk = state.makeupBookings.firstOrNull { it.id == state.selectedMakeupBookingId }
            if (bk != null) {
                "账号：$who\n预约：${bk.date} ${bk.beginTime}–${bk.endTime}\n座位：旗山 ${bk.floor} 楼 ${bk.seatName} 号"
            } else {
                "账号：$who\n确认提交所选记录补签。"
            }
        }
        SeatActionType.CANCEL -> {
            val bk = state.cancellableBookings.firstOrNull { it.id == state.selectedCancelBookingId }
            if (bk != null) {
                "账号：$who\n预约：${bk.date} ${bk.beginTime}–${bk.endTime}\n座位：旗山 ${bk.floor} 楼 ${bk.seatName} 号"
            } else {
                "账号：$who\n确认取消所选预约。"
            }
        }
    }
}
