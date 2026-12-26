package cn.fzu.rollcall.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.fzu.rollcall.data.AppConfig
import cn.fzu.rollcall.model.AccountConfig
import cn.fzu.rollcall.model.CheckinRecord
import cn.fzu.rollcall.ui.theme.PorcelainBgTop
import cn.fzu.rollcall.ui.theme.RollcallTheme
import java.time.Instant
import java.time.format.DateTimeFormatter

private val HISTORY_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")

/**
 * 历史记录页顶部栏：展示标题与清空记录入口（有记录时显示）。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryTopBar(
    hasRecords: Boolean,
    onRequestClear: () -> Unit,
) {
    val isDark = RollcallTheme.isDark
    val isNarrow = LocalConfiguration.current.screenWidthDp < 360
    val scrolledContainer = if (isDark) {
        MaterialTheme.colorScheme.background.copy(alpha = 0.94f)
    } else {
        PorcelainBgTop.copy(alpha = 0.94f)
    }

    TopAppBar(
        title = {
            Text(
                text = "历史",
                style = if (isNarrow) {
                    MaterialTheme.typography.titleLarge
                } else {
                    MaterialTheme.typography.headlineSmall
                },
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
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
 * 签到历史记录页：按时间倒序展示本地 Room 记录（成功/失败/假期跳过），支持空态展示与确认清空。
 */
@Composable
fun HistoryScreen(
    viewModel: MainViewModel,
    showClearDialog: Boolean,
    onDismissClearDialog: () -> Unit,
    onConfirmClear: () -> Unit,
) {
    val records by viewModel.historyRecords.collectAsStateWithLifecycle()
    val accounts by viewModel.accounts.collectAsStateWithLifecycle()
    val bottomClearance = rememberDockClearanceBottom()

    val accountNames = remember(accounts) {
        accounts.associate { it.id to it.displayName }
    }

    if (showClearDialog) {
        AlertDialog(
            onDismissRequest = onDismissClearDialog,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            title = { Text("清空签到记录") },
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

    if (records.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 24.dp)
                .padding(bottom = bottomClearance),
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
                        .border(1.dp, RollcallTheme.hairline, CircleShape),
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
                    text = "暂无签到记录",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 18.dp,
            end = 18.dp,
            top = 10.dp,
            bottom = bottomClearance,
        ),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        items(
            items = records,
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
