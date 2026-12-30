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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarToday
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.fzu.rollcall.data.AppConfig
import cn.fzu.rollcall.data.HistoryStore
import cn.fzu.rollcall.model.AccountConfig
import cn.fzu.rollcall.model.CheckinRecord
import cn.fzu.rollcall.model.SeatHistoryRecord
import cn.fzu.rollcall.ui.theme.PorcelainBgTop
import cn.fzu.rollcall.ui.theme.RollcallTheme
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val HISTORY_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
private val SEAT_TIME_HM_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

private enum class HistoryStatusFilter(val label: String) {
    ALL("全部"),
    SUCCESS("已签到"),
    FAILED("失败"),
    SKIPPED("已跳过"),
}

private enum class SeatActionFilter(val label: String, val actionCode: String?) {
    ALL("全部", null),
    RESERVE("预约", SeatHistoryRecord.ACTION_RESERVE),
    SIGNIN("签到", SeatHistoryRecord.ACTION_SIGNIN),
    MAKEUP("补签", SeatHistoryRecord.ACTION_MAKEUP),
    SIGNOUT("签退", SeatHistoryRecord.ACTION_SIGNOUT),
    CANCEL("取消", SeatHistoryRecord.ACTION_CANCEL),
}

private data class SeatAccountDayGroup(
    val key: String,
    val date: String,
    val accountLabel: String,
    val items: List<SeatHistoryRecord>,
)

private data class RecentDateOption(
    val isoDate: String?,
    val chipLabel: String,
    val menuLabel: String,
)

/**
 * 历史记录页顶部栏：顶部双模块胶囊切换（晚点名 | 学习中心）与当前模式清空入口。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryTopBar(
    mode: AppModuleMode,
    onSelectMode: (AppModuleMode) -> Unit,
    hasRecords: Boolean,
    onRequestClear: () -> Unit,
) {
    val isDark = RollcallTheme.isDark
    val scrolledContainer = if (isDark) {
        MaterialTheme.colorScheme.background.copy(alpha = 0.94f)
    } else {
        PorcelainBgTop.copy(alpha = 0.94f)
    }

    TopAppBar(
        title = {
            AppModeSwitcherPill(
                mode = mode,
                onSelect = onSelectMode,
            )
        },
        actions = {
            if (hasRecords) {
                TextButton(
                    onClick = onRequestClear,
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = "清空",
                        maxLines = 1,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                }
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = Color.Transparent,
            scrolledContainerColor = scrolledContainer,
        ),
    )
}

/**
 * 历史记录页：支持晚点名记录与学习中心操作记录双模式切换，均仅保留最近 7 天北京日期。
 * 学习中心记录采用「按日期 + 账号低密度分组」卡片展示，同一账号当日多次操作合并于一张卡片内。
 */
@Composable
fun HistoryScreen(
    viewModel: MainViewModel,
    showClearDialog: Boolean,
    onDismissClearDialog: () -> Unit,
    onConfirmClear: () -> Unit,
) {
    val historyMode by viewModel.historyMode.collectAsStateWithLifecycle()
    val records by viewModel.historyRecords.collectAsStateWithLifecycle()
    val seatRecords by viewModel.seatHistoryRecords.collectAsStateWithLifecycle()
    val accounts by viewModel.accounts.collectAsStateWithLifecycle()
    val groupAName by viewModel.groupAName.collectAsStateWithLifecycle()
    val groupBName by viewModel.groupBName.collectAsStateWithLifecycle()
    val bottomClearance = rememberDockClearanceBottom()

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var selectedStatus by rememberSaveable { mutableStateOf(HistoryStatusFilter.ALL) }
    var selectedDate by rememberSaveable { mutableStateOf<String?>(null) }

    var seatSearchQuery by rememberSaveable { mutableStateOf("") }
    var selectedSeatAction by rememberSaveable { mutableStateOf(SeatActionFilter.ALL) }
    var selectedSeatDate by rememberSaveable { mutableStateOf<String?>(null) }

    val accountNames = remember(accounts, groupAName, groupBName) {
        accounts.associate { acc ->
            acc.id to rollcallPrimaryLabel(acc, groupAName, groupBName)
        }
    }

    val todayCn = AppConfig.beijingToday()
    val recentDateOptions = remember(todayCn) {
        buildRecent7DayOptions(todayCn)
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = onDismissClearDialog,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = {
                Text(if (historyMode == AppModuleMode.SEAT) "清空学习中心记录" else "清空签到记录")
            },
            text = { Text("清空后无法恢复，确定继续？") },
            confirmButton = {
                Button(
                    onClick = onConfirmClear,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text("清空")
                }
            },
            dismissButton = {
                TextButton(onClick = onDismissClearDialog) {
                    Text("取消")
                }
            },
        )
    }

    if (historyMode == AppModuleMode.SEAT) {
        val normalizedSeatQuery = seatSearchQuery.trim()
        val filteredSeatRecords = remember(
            seatRecords,
            normalizedSeatQuery,
            selectedSeatAction,
            selectedSeatDate,
        ) {
            seatRecords.filter { rec ->
                val actionOk = selectedSeatAction.actionCode == null ||
                    rec.actionType == selectedSeatAction.actionCode
                if (!actionOk) return@filter false
                if (selectedSeatDate != null && rec.date != selectedSeatDate) {
                    return@filter false
                }
                if (normalizedSeatQuery.isEmpty()) return@filter true
                val actLabel = SeatHistoryRecord.actionLabel(rec.actionType)
                rec.date.contains(normalizedSeatQuery, ignoreCase = true) ||
                    rec.accountLabel.contains(normalizedSeatQuery, ignoreCase = true) ||
                    actLabel.contains(normalizedSeatQuery, ignoreCase = true) ||
                    rec.detail.contains(normalizedSeatQuery, ignoreCase = true)
            }
        }

        // 低密度聚合：同一北京日期 + 同一账号归并为一张卡片，日期仅在卡片顶栏展示一次
        val groupedSeatCards = remember(filteredSeatRecords) {
            val map = LinkedHashMap<String, MutableList<SeatHistoryRecord>>()
            filteredSeatRecords.forEach { rec ->
                val key = "${rec.date}|${rec.accountLabel}"
                map.getOrPut(key) { mutableListOf() }.add(rec)
            }
            map.entries.map { (key, list) ->
                val first = list.first()
                SeatAccountDayGroup(
                    key = key,
                    date = first.date,
                    accountLabel = first.accountLabel,
                    items = list,
                )
            }
        }

        val hasActiveSeatFilter = normalizedSeatQuery.isNotEmpty() ||
            selectedSeatAction != SeatActionFilter.ALL ||
            selectedSeatDate != null

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 18.dp,
                end = 18.dp,
                top = 8.dp,
                bottom = bottomClearance,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "seat_history_search_filter") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    HistorySearchBar(
                        query = seatSearchQuery,
                        onQueryChange = { seatSearchQuery = it },
                        placeholder = "搜索日期、账号、座位或操作",
                    )
                    SeatHistoryFilterRow(
                        selectedAction = selectedSeatAction,
                        onSelectAction = { selectedSeatAction = it },
                        selectedDate = selectedSeatDate,
                        dateOptions = recentDateOptions,
                        onSelectDate = { selectedSeatDate = it },
                    )
                }
            }

            if (seatRecords.isEmpty()) {
                item(key = "seat_history_empty_all") {
                    HistoryEmptyPlaceholder(text = "暂无学习中心记录")
                }
            } else if (groupedSeatCards.isEmpty()) {
                item(key = "seat_history_empty_filter") {
                    HistoryNoMatchCard(
                        showReset = hasActiveSeatFilter,
                        onReset = {
                            seatSearchQuery = ""
                            selectedSeatAction = SeatActionFilter.ALL
                            selectedSeatDate = null
                        },
                    )
                }
            } else {
                items(
                    items = groupedSeatCards,
                    key = { it.key },
                ) { group ->
                    SeatAccountDayCard(group = group)
                }
            }
        }
        return
    }

    val normalizedQuery = searchQuery.trim()
    val filteredRecords = remember(records, accountNames, normalizedQuery, selectedStatus, selectedDate, todayCn) {
        records.filter { record ->
            val statusMatches = when (selectedStatus) {
                HistoryStatusFilter.ALL -> true
                HistoryStatusFilter.SUCCESS ->
                    record.state == CheckinRecord.STATE_SUCCESS ||
                        record.state == CheckinRecord.STATE_PROCESSING
                HistoryStatusFilter.FAILED -> record.state == CheckinRecord.STATE_FAILED
                HistoryStatusFilter.SKIPPED ->
                    record.state == CheckinRecord.STATE_SKIPPED ||
                        record.state == CheckinRecord.STATE_VACATION
            }
            if (!statusMatches) return@filter false

            if (selectedDate != null && record.date != selectedDate) {
                return@filter false
            }

            if (normalizedQuery.isEmpty()) return@filter true

            val accName = accountNames[record.accountId]
                ?: AccountConfig.defaultDisplayName(record.accountId)
            val stateLabel = stateDisplayLabel(record.state)
            val relativeDay = relativeDayLabel(record.date, todayCn)
            record.date.contains(normalizedQuery, ignoreCase = true) ||
                accName.contains(normalizedQuery, ignoreCase = true) ||
                stateLabel.contains(normalizedQuery, ignoreCase = true) ||
                relativeDay.contains(normalizedQuery, ignoreCase = true) ||
                record.message.contains(normalizedQuery, ignoreCase = true)
        }
    }

    val hasActiveFilter = normalizedQuery.isNotEmpty() ||
        selectedStatus != HistoryStatusFilter.ALL ||
        selectedDate != null

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 18.dp,
            end = 18.dp,
            top = 8.dp,
            bottom = bottomClearance,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // 近 7 天查询框 + 状态/日期筛选胶囊（空态下也常驻显示，方便随时检索）
        item(key = "history_search_filter") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                HistorySearchBar(
                    query = searchQuery,
                    onQueryChange = { searchQuery = it },
                )
                HistoryFilterRow(
                    selectedStatus = selectedStatus,
                    onSelectStatus = { selectedStatus = it },
                    selectedDate = selectedDate,
                    dateOptions = recentDateOptions,
                    onSelectDate = { selectedDate = it },
                )
            }
        }

        if (records.isEmpty()) {
            item(key = "history_empty_all") {
                HistoryEmptyPlaceholder(text = "暂无签到记录")
            }
        } else if (filteredRecords.isEmpty()) {
            item(key = "history_empty_filter") {
                HistoryNoMatchCard(
                    showReset = hasActiveFilter,
                    onReset = {
                        searchQuery = ""
                        selectedStatus = HistoryStatusFilter.ALL
                        selectedDate = null
                    },
                )
            }
        } else {
            items(
                items = filteredRecords,
                key = { "${it.id}_${it.createdAt}" },
            ) { record ->
                HistoryRecordCard(
                    record = record,
                    accountName = accountNames[record.accountId]
                        ?: AccountConfig.defaultDisplayName(record.accountId),
                )
            }
        }
    }
}

@Composable
private fun HistoryEmptyPlaceholder(text: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 88.dp, bottom = 32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .background(MaterialTheme.colorScheme.surfaceContainerLow, CircleShape)
                    .border(0.8.dp, RollcallTheme.hairline, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.History,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp),
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun HistoryNoMatchCard(
    showReset: Boolean,
    onReset: () -> Unit,
) {
    val emptyShape = RoundedCornerShape(22.dp)
    Surface(
        shape = emptyShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.8.dp, RollcallTheme.hairline),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "没有匹配的记录",
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (showReset) {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(onClick = onReset),
                ) {
                    Text(
                        text = "重置筛选",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                    )
                }
            }
        }
    }
}

/** 轻量极简搜索胶囊：即时按日期、账号、状态或结果摘要检索近 7 天记录。 */
@Composable
private fun HistorySearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String = "搜索日期、账号或状态",
) {
    val barShape = RoundedCornerShape(16.dp)
    Surface(
        shape = barShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(0.8.dp, RollcallTheme.hairline),
        shadowElevation = 0.dp,
        modifier = Modifier
            .fillMaxWidth()
            .shadow(
                elevation = if (RollcallTheme.isDark) 0.dp else 3.dp,
                shape = barShape,
                clip = false,
                ambientColor = RollcallTheme.cardShadowAmbient,
                spotColor = RollcallTheme.cardShadowSpot,
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.Search,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (query.isEmpty()) {
                    Text(
                        text = placeholder,
                        fontSize = 13.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = TextStyle(
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontWeight = FontWeight.Medium,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (query.isNotEmpty()) {
                Box(
                    modifier = Modifier
                        .size(22.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .clickable { onQueryChange("") },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = "清除搜索",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp),
                    )
                }
            }
        }
    }
}

/** 横向状态胶囊 + 近 7 天日期快捷下拉选择器。 */
@Composable
private fun HistoryFilterRow(
    selectedStatus: HistoryStatusFilter,
    onSelectStatus: (HistoryStatusFilter) -> Unit,
    selectedDate: String?,
    dateOptions: List<RecentDateOption>,
    onSelectDate: (String?) -> Unit,
) {
    var dateMenuExpanded by remember { mutableStateOf(false) }
    val currentDateOption = remember(selectedDate, dateOptions) {
        dateOptions.firstOrNull { it.isoDate == selectedDate } ?: dateOptions.first()
    }

    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(HistoryStatusFilter.entries) { filter ->
            val selected = selectedStatus == filter
            Surface(
                shape = RoundedCornerShape(50),
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLow
                },
                border = if (selected) null else BorderStroke(0.8.dp, RollcallTheme.hairline),
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable { onSelectStatus(filter) },
            ) {
                Text(
                    text = filter.label,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (selected) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp),
                )
            }
        }

        item(key = "date_picker_chip") {
            val isFilteredDate = selectedDate != null
            Box {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (isFilteredDate) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    },
                    border = if (isFilteredDate) null else BorderStroke(0.8.dp, RollcallTheme.hairline),
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable { dateMenuExpanded = true },
                ) {
                    Row(
                        modifier = Modifier.padding(start = 11.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CalendarToday,
                            contentDescription = null,
                            tint = if (isFilteredDate) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = currentDateOption.chipLabel,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isFilteredDate) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "按日期筛选",
                            tint = if (isFilteredDate) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(15.dp),
                        )
                    }
                }

                DropdownMenu(
                    expanded = dateMenuExpanded,
                    onDismissRequest = { dateMenuExpanded = false },
                    modifier = Modifier.background(MaterialTheme.colorScheme.surfaceContainerLow),
                ) {
                    dateOptions.forEach { option ->
                        val active = option.isoDate == selectedDate
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = option.menuLabel,
                                    fontSize = 13.5.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            },
                            trailingIcon = if (active) {
                                {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            } else {
                                null
                            },
                            onClick = {
                                dateMenuExpanded = false
                                onSelectDate(option.isoDate)
                            },
                        )
                    }
                }
            }
        }
    }
}

private fun buildRecent7DayOptions(todayCn: LocalDate): List<RecentDateOption> {
    val options = mutableListOf(
        RecentDateOption(
            isoDate = null,
            chipLabel = "全部日期",
            menuLabel = "全部日期",
        ),
    )
    for (offset in 0L until HistoryStore.RETENTION_DAYS) {
        val iso = todayCn.minusDays(offset).toString()
        options += RecentDateOption(isoDate = iso, chipLabel = iso, menuLabel = iso)
    }
    return options
}

private fun relativeDayLabel(isoDate: String, todayCn: LocalDate): String = when (isoDate) {
    todayCn.toString() -> "今天"
    todayCn.minusDays(1).toString() -> "昨天"
    todayCn.minusDays(2).toString() -> "前天"
    else -> ""
}

private fun stateDisplayLabel(state: String): String = when (state) {
    CheckinRecord.STATE_SUCCESS -> "已签到"
    CheckinRecord.STATE_PROCESSING -> "处理中"
    CheckinRecord.STATE_FAILED -> "失败"
    CheckinRecord.STATE_SKIPPED,
    CheckinRecord.STATE_VACATION -> "已跳过"
    else -> state
}

@Composable
private fun HistoryRecordCard(
    record: CheckinRecord,
    accountName: String,
) {
    val statusColors = RollcallTheme.statusColors
    val (badgeBg, badgeFg, badgeText) = when (record.state) {
        CheckinRecord.STATE_SUCCESS -> Triple(
            statusColors.successContainer,
            statusColors.onSuccessContainer,
            "已签到",
        )
        CheckinRecord.STATE_PROCESSING -> Triple(
            statusColors.waitingContainer,
            statusColors.onWaitingContainer,
            "处理中",
        )
        CheckinRecord.STATE_FAILED -> Triple(
            statusColors.failedContainer,
            statusColors.onFailedContainer,
            "失败",
        )
        CheckinRecord.STATE_SKIPPED,
        CheckinRecord.STATE_VACATION -> Triple(
            statusColors.skippedContainer,
            statusColors.onSkippedContainer,
            "已跳过",
        )
        else -> Triple(
            statusColors.skippedContainer,
            statusColors.onSkippedContainer,
            record.state,
        )
    }

    val formattedTime = remember(record.createdAt) {
        Instant.ofEpochMilli(record.createdAt)
            .atZone(AppConfig.ZONE_BEIJING)
            .format(HISTORY_TIME_FORMATTER)
    }

    val useStackedHeader = LocalDensity.current.fontScale >= 1.5f &&
        LocalConfiguration.current.screenWidthDp < 400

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
            modifier = Modifier.padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (useStackedHeader) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = record.date,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "$accountName · $formattedTime",
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Box(
                        modifier = Modifier
                            .background(badgeBg, RoundedCornerShape(50))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = badgeText,
                            style = MaterialTheme.typography.labelMedium,
                            color = badgeFg,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top,
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            text = record.date,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "$accountName · $formattedTime",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Box(
                        modifier = Modifier
                            .background(badgeBg, RoundedCornerShape(50))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = badgeText,
                            style = MaterialTheme.typography.labelMedium,
                            color = badgeFg,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                        )
                    }
                }
            }

            if (record.message.isNotBlank()) {
                Text(
                    text = record.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

/** 学习中心横向操作筛选胶囊 + 近 7 天纯 YYYY-MM-DD 日期下拉选择。 */
@Composable
private fun SeatHistoryFilterRow(
    selectedAction: SeatActionFilter,
    onSelectAction: (SeatActionFilter) -> Unit,
    selectedDate: String?,
    dateOptions: List<RecentDateOption>,
    onSelectDate: (String?) -> Unit,
) {
    var dateMenuExpanded by remember { mutableStateOf(false) }
    val currentDateOption = remember(selectedDate, dateOptions) {
        dateOptions.firstOrNull { it.isoDate == selectedDate } ?: dateOptions.first()
    }

    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items(SeatActionFilter.entries) { filter ->
            val selected = selectedAction == filter
            Surface(
                shape = RoundedCornerShape(50),
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLow
                },
                border = if (selected) null else BorderStroke(0.8.dp, RollcallTheme.hairline),
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable { onSelectAction(filter) },
            ) {
                Text(
                    text = filter.label,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (selected) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp),
                )
            }
        }

        item(key = "seat_date_picker_chip") {
            val isFilteredDate = selectedDate != null
            Box {
                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (isFilteredDate) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerLow
                    },
                    border = if (isFilteredDate) null else BorderStroke(0.8.dp, RollcallTheme.hairline),
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable { dateMenuExpanded = true },
                ) {
                    Row(
                        modifier = Modifier.padding(start = 11.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CalendarToday,
                            contentDescription = null,
                            tint = if (isFilteredDate) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = currentDateOption.chipLabel,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (isFilteredDate) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                        Icon(
                            imageVector = Icons.Rounded.KeyboardArrowDown,
                            contentDescription = "按日期筛选",
                            tint = if (isFilteredDate) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(15.dp),
                        )
                    }
                }

                DropdownMenu(
                    expanded = dateMenuExpanded,
                    onDismissRequest = { dateMenuExpanded = false },
                    modifier = Modifier.background(MaterialTheme.colorScheme.surfaceContainerLow),
                ) {
                    dateOptions.forEach { option ->
                        val active = option.isoDate == selectedDate
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = option.menuLabel,
                                    fontSize = 13.5.sp,
                                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            },
                            trailingIcon = if (active) {
                                {
                                    Icon(
                                        imageVector = Icons.Rounded.Check,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            } else {
                                null
                            },
                            onClick = {
                                dateMenuExpanded = false
                                onSelectDate(option.isoDate)
                            },
                        )
                    }
                }
            }
        }
    }
}

/**
 * 学习中心按「账号 + 日期」低密度聚合卡片：
 * 顶部仅展示一次账号名称与日期，下方以简洁单行逐条列出该账号当日执行的操作。
 */
@Composable
private fun SeatAccountDayCard(
    group: SeatAccountDayGroup,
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
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = group.accountLabel,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 10.dp),
                )
                Text(
                    text = group.date,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }

            HorizontalDivider(
                thickness = 0.6.dp,
                color = RollcallTheme.hairline,
            )

            Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                group.items.forEach { item ->
                    val actLabel = SeatHistoryRecord.actionLabel(item.actionType)
                    val (pillBg, pillFg) = when {
                        !item.success -> statusColors.failedContainer to statusColors.onFailedContainer
                        item.actionType == SeatHistoryRecord.ACTION_CANCEL ->
                            MaterialTheme.colorScheme.surfaceContainer to MaterialTheme.colorScheme.onSurfaceVariant
                        else -> statusColors.successContainer to statusColors.onSuccessContainer
                    }
                    val cleanDetail = remember(item.detail, group.date) {
                        cleanSeatHistoryDetail(item.detail, group.date)
                    }
                    val hmTime = remember(item.createdAt) {
                        Instant.ofEpochMilli(item.createdAt)
                            .atZone(AppConfig.ZONE_BEIJING)
                            .format(SEAT_TIME_HM_FORMATTER)
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = pillBg,
                        ) {
                            Text(
                                text = actLabel,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = pillFg,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                            )
                        }
                        Text(
                            text = cleanDetail.ifBlank { if (item.success) "已完成" else "结果待核实" },
                            fontSize = 13.5.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = hmTime,
                            fontSize = 12.sp,
                            fontFamily = FontFamily.Monospace,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

private fun cleanSeatHistoryDetail(detail: String, groupDate: String): String {
    var s = detail.trim()
    if (s.startsWith(groupDate)) {
        s = s.removePrefix(groupDate).trimStart(' ', '·', '-', '—')
    }
    return s
}
