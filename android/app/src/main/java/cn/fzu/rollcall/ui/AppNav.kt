package cn.fzu.rollcall.ui

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import cn.fzu.rollcall.model.AccountConfig
import cn.fzu.rollcall.ui.theme.PorcelainBgBottom
import cn.fzu.rollcall.ui.theme.PorcelainPageBrush
import cn.fzu.rollcall.ui.theme.RollcallTheme
import kotlinx.coroutines.launch

/**
 * 应用内导航路由常量与地图选点参数拼装工具。
 */
object RollcallRoutes {
    const val HOME = "home"
    const val HISTORY = "history"
    const val SETTINGS = "settings"
    const val MAP_PICK_BASE = "map_pick"
    const val MAP_PICK = "$MAP_PICK_BASE?lon={lon}&lat={lat}&addr={addr}&focus={focus}"

    fun mapPickRoute(lon: Double?, lat: Double?, address: String, focusManualKey: Boolean = false): String {
        val parts = buildList {
            lon?.takeIf { it.isFinite() }?.let { add("lon=$it") }
            lat?.takeIf { it.isFinite() }?.let { add("lat=$it") }
            if (address.isNotBlank()) add("addr=${Uri.encode(address)}")
            add("focus=$focusManualKey")
        }
        return "$MAP_PICK_BASE?${parts.joinToString("&")}"
    }
}

/**
 * 地图选点页回传至设置页 / 首页的 SavedStateHandle 键值定义。
 */
object MapPickResultKeys {
    const val LONGITUDE = "map_pick_lon"
    const val LATITUDE = "map_pick_lat"
    const val ADDRESS = "map_pick_addr"
    const val REQUEST_MANUAL_INPUT = "map_pick_request_manual"
    const val STAMP = "map_pick_stamp"
}

/**
 * 设置页二级子页面枚举，用于导航栈内切换与返回键拦截。
 */
enum class SettingsSubPage {
    LOCATION,
    WINDOW,
    VACATION,
    NOTIFY,
    ACCOUNTS,
    ABOUT,
}

private val DockTabRoutes = listOf(
    RollcallRoutes.HOME,
    RollcallRoutes.HISTORY,
    RollcallRoutes.SETTINGS,
)

/**
 * 计算页面内容底部需要为悬浮液态墨滴导航栏（InkDock）预留的安全留白高度。
 */
@Composable
internal fun rememberDockClearanceBottom(): Dp {
    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val dockBottomMargin = if (navBarBottom > 18.dp) navBarBottom else 18.dp
    return dockBottomMargin + 94.dp
}

@Composable
fun AppNav(
    viewModel: MainViewModel,
    permissionState: AppPermissionState,
    onRequestLocationPermission: () -> Unit,
    onRequestBackgroundLocation: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onOpenExactAlarmSettings: () -> Unit,
    onOpenAppSettings: () -> Unit,
) {
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination
    val currentRoute = currentDestination?.route
    val isMapPickScreen = currentRoute?.startsWith(RollcallRoutes.MAP_PICK_BASE) == true

    var settingsSubPage by rememberSaveable { mutableStateOf<SettingsSubPage?>(null) }
    val showBottomBar = !isMapPickScreen &&
        !(currentRoute == RollcallRoutes.SETTINGS && settingsSubPage != null)

    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    val smsAuthState by viewModel.smsAuthState.collectAsStateWithLifecycle()

    val showSnackbar: (String) -> Unit = { message ->
        coroutineScope.launch {
            snackbarHostState.currentSnackbarData?.dismiss()
            snackbarHostState.showSnackbar(message)
        }
    }

    LaunchedEffect(Unit) {
        viewModel.authToastEvents.collect { msg ->
            showSnackbar(msg)
        }
    }

    val navigateToTab: (String) -> Unit = { route ->
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    val navigateToSettingsSubPage: (SettingsSubPage?) -> Unit = { target ->
        settingsSubPage = target
        navigateToTab(RollcallRoutes.SETTINGS)
    }

    var pendingClearHistoryConfirm by remember { mutableStateOf(false) }

    val isDark = RollcallTheme.isDark
    val pageBackgroundModifier = if (isDark) {
        Modifier.background(MaterialTheme.colorScheme.background)
    } else {
        Modifier.background(PorcelainPageBrush)
    }
    val bottomScrimColor = if (isDark) {
        MaterialTheme.colorScheme.background
    } else {
        PorcelainBgBottom
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(pageBackgroundModifier),
    ) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = Color.Transparent,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                if (currentRoute == RollcallRoutes.HISTORY) {
                    val historyMode by viewModel.historyMode.collectAsStateWithLifecycle()
                    val records by viewModel.historyRecords.collectAsStateWithLifecycle()
                    val seatRecords by viewModel.seatHistoryRecords.collectAsStateWithLifecycle()
                    HistoryTopBar(
                        mode = historyMode,
                        onSelectMode = { viewModel.setHistoryMode(it) },
                        hasRecords = if (historyMode == AppModuleMode.SEAT) {
                            seatRecords.isNotEmpty()
                        } else {
                            records.isNotEmpty()
                        },
                        onRequestClear = { pendingClearHistoryConfirm = true },
                    )
                }
            },
        ) { innerPadding ->
            val navHostModifier = when {
                isMapPickScreen -> Modifier.fillMaxSize()
                currentRoute == RollcallRoutes.HISTORY -> Modifier
                    .fillMaxSize()
                    .padding(top = innerPadding.calculateTopPadding())
                else -> Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
            }

            NavHost(
                navController = navController,
                startDestination = RollcallRoutes.HOME,
                enterTransition = { fadeIn(tween(180)) },
                exitTransition = { fadeOut(tween(140)) },
                popEnterTransition = { fadeIn(tween(180)) },
                popExitTransition = { fadeOut(tween(140)) },
                modifier = navHostModifier,
            ) {
                composable(RollcallRoutes.HOME) { entry ->
                    val savedStateHandle = entry.savedStateHandle
                    val pickStamp by savedStateHandle.getStateFlow(MapPickResultKeys.STAMP, 0L)
                        .collectAsStateWithLifecycle()

                    LaunchedEffect(pickStamp) {
                        if (pickStamp > 0L) {
                            val manualOnly = savedStateHandle.get<Boolean>(
                                MapPickResultKeys.REQUEST_MANUAL_INPUT,
                            ) == true
                            val lon = savedStateHandle.get<Double>(MapPickResultKeys.LONGITUDE)
                            val lat = savedStateHandle.get<Double>(MapPickResultKeys.LATITUDE)
                            val addr = savedStateHandle.get<String>(MapPickResultKeys.ADDRESS).orEmpty()
                            savedStateHandle[MapPickResultKeys.STAMP] = 0L

                            if (manualOnly) {
                                navigateToSettingsSubPage(SettingsSubPage.LOCATION)
                                showSnackbar("请手动输入坐标")
                            } else if (lon != null && lat != null) {
                                val finalAddr = addr.ifBlank {
                                    viewModel.referenceLocation.value.actualLocation.trim()
                                }
                                val errs = viewModel.setReferenceLocation(lon, lat, finalAddr)
                                showSnackbar(errs.firstOrNull() ?: "已更新签到位置")
                            }
                        }
                    }

                    HomeScreen(
                        viewModel = viewModel,
                        permissionState = permissionState,
                        onNavigateToSettingsSubPage = navigateToSettingsSubPage,
                        onOpenMapPick = { lon, lat, addr ->
                            navController.navigate(RollcallRoutes.mapPickRoute(lon, lat, addr))
                        },
                        onRequestLocationPermission = onRequestLocationPermission,
                        onRequestBackgroundLocation = onRequestBackgroundLocation,
                        onRequestNotificationPermission = onRequestNotificationPermission,
                        onOpenExactAlarmSettings = onOpenExactAlarmSettings,
                        onOpenAppSettings = onOpenAppSettings,
                    )
                }

                composable(RollcallRoutes.HISTORY) {
                    val historyMode by viewModel.historyMode.collectAsStateWithLifecycle()
                    HistoryScreen(
                        viewModel = viewModel,
                        showClearDialog = pendingClearHistoryConfirm,
                        onDismissClearDialog = { pendingClearHistoryConfirm = false },
                        onConfirmClear = {
                            if (historyMode == AppModuleMode.SEAT) {
                                viewModel.clearSeatHistory()
                            } else {
                                viewModel.clearHistory()
                            }
                            pendingClearHistoryConfirm = false
                            showSnackbar("已清空记录")
                        },
                    )
                }

                composable(RollcallRoutes.SETTINGS) { entry ->
                    val savedStateHandle = entry.savedStateHandle
                    val pickStamp by savedStateHandle.getStateFlow(MapPickResultKeys.STAMP, 0L)
                        .collectAsStateWithLifecycle()

                    var mapPickResult by remember { mutableStateOf<MapPickSelection?>(null) }

                    LaunchedEffect(pickStamp) {
                        if (pickStamp > 0L) {
                            val manualOnly = savedStateHandle.get<Boolean>(
                                MapPickResultKeys.REQUEST_MANUAL_INPUT,
                            ) == true
                            val lon = savedStateHandle.get<Double>(MapPickResultKeys.LONGITUDE)
                            val lat = savedStateHandle.get<Double>(MapPickResultKeys.LATITUDE)
                            val addr = savedStateHandle.get<String>(MapPickResultKeys.ADDRESS).orEmpty()
                            savedStateHandle[MapPickResultKeys.STAMP] = 0L

                            settingsSubPage = SettingsSubPage.LOCATION
                            mapPickResult = MapPickSelection(
                                stamp = pickStamp,
                                longitude = lon,
                                latitude = lat,
                                address = addr,
                                focusManualInput = manualOnly,
                            )
                        }
                    }

                    SettingsScreen(
                        viewModel = viewModel,
                        permissionState = permissionState,
                        activeSubPage = settingsSubPage,
                        onSelectSubPage = { settingsSubPage = it },
                        mapPickResult = mapPickResult,
                        onConsumeMapPickResult = { mapPickResult = null },
                        onOpenMapPick = { lon, lat, addr ->
                            navController.navigate(RollcallRoutes.mapPickRoute(lon, lat, addr))
                        },
                        onShowMessage = showSnackbar,
                        onOpenExactAlarmSettings = onOpenExactAlarmSettings,
                    )
                }

                composable(
                    route = RollcallRoutes.MAP_PICK,
                    arguments = listOf(
                        navArgument("lon") { type = NavType.StringType; defaultValue = "" },
                        navArgument("lat") { type = NavType.StringType; defaultValue = "" },
                        navArgument("addr") { type = NavType.StringType; defaultValue = "" },
                        navArgument("focus") { type = NavType.BoolType; defaultValue = false },
                    ),
                ) { entry ->
                    val initialLon = entry.arguments?.getString("lon")?.toDoubleOrNull()
                    val initialLat = entry.arguments?.getString("lat")?.toDoubleOrNull()
                    val initialAddr = entry.arguments?.getString("addr").orEmpty()

                    MapPickScreen(
                        viewModel = viewModel,
                        initialLongitude = initialLon,
                        initialLatitude = initialLat,
                        initialAddress = initialAddr,
                        onNavigateBack = { navController.popBackStack() },
                        onRequestManualInput = {
                            navController.previousBackStackEntry?.savedStateHandle?.apply {
                                set(MapPickResultKeys.REQUEST_MANUAL_INPUT, true)
                                set(MapPickResultKeys.STAMP, System.currentTimeMillis())
                            }
                            navController.popBackStack()
                        },
                        onConfirmLocation = { lon, lat, address ->
                            navController.previousBackStackEntry?.savedStateHandle?.apply {
                                set(MapPickResultKeys.REQUEST_MANUAL_INPUT, false)
                                set(MapPickResultKeys.LONGITUDE, lon)
                                set(MapPickResultKeys.LATITUDE, lat)
                                set(MapPickResultKeys.ADDRESS, address)
                                set(MapPickResultKeys.STAMP, System.currentTimeMillis())
                            }
                            navController.popBackStack()
                        },
                    )
                }
            }
        }

        // 悬浮墨滴胶囊底栏 + 底部微渐变遮罩
        AnimatedVisibility(
            visible = showBottomBar,
            enter = fadeIn(tween(180)) + slideInVertically(tween(220)) { it / 3 },
            exit = fadeOut(tween(140)) + slideOutVertically(tween(180)) { it / 3 },
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color.Transparent,
                            0.42f to bottomScrimColor.copy(alpha = 0.85f),
                            1.0f to bottomScrimColor,
                        ),
                    ),
                contentAlignment = Alignment.BottomCenter,
            ) {
                InkDock(
                    selectedIndex = DockTabRoutes.indexOfFirst { route ->
                        currentDestination?.hierarchy?.any { it.route == route } == true
                    },
                    onSelect = { index ->
                        val route = DockTabRoutes.getOrNull(index) ?: return@InkDock
                        if (route == RollcallRoutes.SETTINGS) {
                            settingsSubPage = null
                        }
                        navigateToTab(route)
                    },
                )
            }
        }

        // 轻量提示条，始终避让墨滴底栏
        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = if (showBottomBar) 88.dp else 16.dp),
        ) { data ->
            Snackbar(
                snackbarData = data,
                shape = RoundedCornerShape(14.dp),
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            )
        }

        // 应用内混合短信认证浮层（原生短信弹窗优先 + 内嵌官方认证页兜底）
        SmsAuthHostOverlay(
            authState = smsAuthState,
            onDismiss = { viewModel.dismissInteractiveAuth() },
            onSendNativeSms = { phone -> viewModel.sendNativeSms(phone) },
            onVerifyNativeSms = { code, phone, trust ->
                viewModel.verifyNativeSms(code, phone, trust)
            },
            onSwitchToWebView = { viewModel.switchAuthToWebView() },
            onToggleDesktopMode = { viewModel.toggleAuthWebViewDesktopMode() },
            onWebViewAuthCaptured = { accountId, token, cookies ->
                viewModel.completeWebViewAuth(accountId, token, cookies)
            },
        )
    }
}

data class MapPickSelection(
    val stamp: Long,
    val longitude: Double?,
    val latitude: Double?,
    val address: String,
    val focusManualInput: Boolean,
)

internal fun accountDisplayLabel(account: AccountConfig): String =
    account.displayName.ifBlank { AccountConfig.defaultDisplayName(account.id) }

internal fun accountBadgeChar(account: AccountConfig): String {
    val label = accountDisplayLabel(account).trim()
    if (account.isGroupPrimary) {
        return if (label == "主账号" || label.isEmpty()) "主" else label.take(1)
    }
    if (label.startsWith("成员")) {
        val trailingDigit = label.lastOrNull { it.isDigit() }
        if (trailingDigit != null) return trailingDigit.toString()
    }
    return label.take(1).ifEmpty { "账" }
}

internal fun rollcallPrimaryLabel(
    account: AccountConfig,
    groupAName: String,
    groupBName: String,
): String {
    val gName = if (account.groupId == AccountConfig.GROUP_B) groupBName else groupAName
    val aName = account.displayName.ifBlank { AccountConfig.defaultDisplayName(account.id) }
    return "$gName · $aName"
}

/**
 * 顶部右侧账号切换小胶囊（首页 / 设置总览 / 独立子页面统一复用）。
 */
@Composable
internal fun AccountSwitcherPill(
    accounts: List<AccountConfig>,
    currentAccountId: String,
    onSelectAccount: (String) -> Unit,
    onManageAccounts: (() -> Unit)? = null,
    labelProvider: (AccountConfig) -> String = ::accountDisplayLabel,
    modifier: Modifier = Modifier,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val currentAccount = remember(accounts, currentAccountId) {
        accounts.firstOrNull { it.id == currentAccountId } ?: accounts.firstOrNull()
    }
    val currentLabel = currentAccount?.let(labelProvider) ?: "主账号"
    val isEnabled = currentAccount?.enabled ?: true
    val canOpenMenu = accounts.size > 1 || onManageAccounts != null
    val statusColors = RollcallTheme.statusColors

    Box(modifier = modifier) {
        Surface(
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(0.8.dp, RollcallTheme.hairline),
            shadowElevation = 0.dp,
            modifier = Modifier
                .shadow(
                    elevation = if (RollcallTheme.isDark) 0.dp else 3.dp,
                    shape = RoundedCornerShape(50),
                    clip = false,
                    ambientColor = RollcallTheme.cardShadowAmbient,
                    spotColor = RollcallTheme.cardShadowSpot,
                )
                .clip(RoundedCornerShape(50))
                .clickable(enabled = canOpenMenu) { menuExpanded = true },
        ) {
            Row(
                modifier = Modifier.padding(start = 11.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .background(
                            if (isEnabled) statusColors.success else MaterialTheme.colorScheme.outline,
                            CircleShape,
                        ),
                )
                Text(
                    text = currentLabel,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 126.dp),
                )
                if (canOpenMenu) {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardArrowDown,
                        contentDescription = "切换账号",
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false },
            modifier = Modifier.background(MaterialTheme.colorScheme.surfaceContainerLow),
        ) {
            accounts.forEach { acc ->
                val label = labelProvider(acc)
                val selected = acc.id == currentAccountId
                DropdownMenuItem(
                    leadingIcon = {
                        Box(
                            modifier = Modifier
                                .size(22.dp)
                                .background(
                                    if (selected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainer
                                    },
                                    CircleShape,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = accountBadgeChar(acc),
                                color = if (selected) {
                                    MaterialTheme.colorScheme.onPrimary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    },
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = label,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            if (!acc.enabled) {
                                Text(
                                    text = "未启用",
                                    fontSize = 11.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    },
                    trailingIcon = if (selected) {
                        {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    } else {
                        null
                    },
                    onClick = {
                        menuExpanded = false
                        onSelectAccount(acc.id)
                    },
                )
            }
            if (onManageAccounts != null) {
                HorizontalDivider(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp),
                    color = RollcallTheme.hairline,
                )
                DropdownMenuItem(
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Add,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    },
                    text = {
                        Text(
                            text = "账号管理",
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 13.sp,
                        )
                    },
                    onClick = {
                        menuExpanded = false
                        onManageAccounts()
                    },
                )
            }
        }
    }
}
