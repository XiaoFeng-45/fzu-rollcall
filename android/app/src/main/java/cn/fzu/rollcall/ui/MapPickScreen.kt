package cn.fzu.rollcall.ui

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.EditLocationAlt
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.VpnKey
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import cn.fzu.rollcall.location.LocationResult
import cn.fzu.rollcall.ui.theme.PorcelainBgTop
import cn.fzu.rollcall.ui.theme.RollcallTheme
import com.amap.api.maps.AMap
import com.amap.api.maps.CameraUpdateFactory
import com.amap.api.maps.MapView
import com.amap.api.maps.MapsInitializer
import com.amap.api.maps.model.LatLng
import com.amap.api.maps.model.Marker
import com.amap.api.maps.model.MarkerOptions
import kotlinx.coroutines.launch
import java.security.MessageDigest
import java.util.Locale

private const val AMAP_CONSOLE_URL = "https://lbs.amap.com/dev/key/app"

/**
 * 地图选点入口页：默认加载内置离线旗山校区矢量地图（免 Key），支持一键切换至高德 3D 地图或手动输入坐标。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MapPickScreen(
    viewModel: MainViewModel,
    initialLongitude: Double?,
    initialLatitude: Double?,
    initialAddress: String,
    onNavigateBack: () -> Unit,
    onRequestManualInput: () -> Unit,
    onConfirmLocation: (Double, Double, String) -> Unit,
) {
    val apiKey by viewModel.amapApiKey.collectAsStateWithLifecycle()
    var editingKey by remember { mutableStateOf(false) }
    var useCampusMap by remember { mutableStateOf(true) }
    val configuredKey = apiKey.trim()
    val showSetup = editingKey || configuredKey.isEmpty()
    val showKeyAction = !useCampusMap && configuredKey.isNotEmpty()

    if (useCampusMap) {
        CampusPickerContent(
            modifier = Modifier.fillMaxSize(),
            initialLongitude = initialLongitude,
            initialLatitude = initialLatitude,
            onNavigateBack = onNavigateBack,
            onSwitchToAmap = { useCampusMap = false },
            onPick = { longitude, latitude, name, type ->
                onConfirmLocation(
                    longitude,
                    latitude,
                    campusMapAddress(name, type).ifBlank { "福州大学旗山校区" },
                )
            },
        )
        return
    }

    val topBarContainer = if (RollcallTheme.isDark) {
        MaterialTheme.colorScheme.background
    } else {
        PorcelainBgTop
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = "地图选点",
                        style = MaterialTheme.typography.titleLarge,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "返回",
                        )
                    }
                },
                actions = {
                    MapModeSwitch(
                        useCampusMap = useCampusMap,
                        onSelectCampus = { useCampusMap = true },
                        onSelectAmap = { useCampusMap = false },
                        modifier = Modifier.padding(end = if (showKeyAction) 0.dp else 12.dp),
                    )
                    if (showKeyAction) {
                        IconButton(onClick = { editingKey = true }) {
                            Icon(
                                imageVector = Icons.Rounded.VpnKey,
                                contentDescription = "更换高德 Key",
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = topBarContainer,
                    scrolledContainerColor = topBarContainer,
                ),
            )
        },
    ) { innerPadding ->
        val contentModifier = Modifier
            .fillMaxSize()
            .padding(innerPadding)

        when {
            showSetup -> MapKeySetupContent(
                modifier = contentModifier,
                initialKey = configuredKey,
                onSaveKey = { key ->
                    viewModel.saveAmapApiKey(key)
                    editingKey = false
                },
                onCancelEdit = { editingKey = false },
                canCancelEdit = configuredKey.isNotEmpty(),
                onRequestManualInput = onRequestManualInput,
                onNavigateBack = onNavigateBack,
            )
            else -> AmapPickerContent(
                modifier = contentModifier,
                viewModel = viewModel,
                apiKey = configuredKey,
                initialLongitude = initialLongitude,
                initialLatitude = initialLatitude,
                initialAddress = initialAddress,
                onConfirmLocation = onConfirmLocation,
            )
        }
    }
}

@Composable
private fun MapModeSwitch(
    useCampusMap: Boolean,
    onSelectCampus: () -> Unit,
    onSelectAmap: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.75.dp, RollcallTheme.hairline),
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier.padding(2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MapModeSwitchItem(
                label = "校园地图",
                selected = useCampusMap,
                onClick = onSelectCampus,
            )
            MapModeSwitchItem(
                label = "高德",
                selected = !useCampusMap,
                onClick = onSelectAmap,
            )
        }
    }
}

@Composable
private fun MapModeSwitchItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(8.dp)
    Surface(
        shape = shape,
        color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
        contentColor = if (selected) {
            MaterialTheme.colorScheme.onPrimary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        modifier = Modifier
            .clip(shape)
            .clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun CampusPickerContent(
    modifier: Modifier = Modifier,
    initialLongitude: Double?,
    initialLatitude: Double?,
    onNavigateBack: () -> Unit,
    onSwitchToAmap: () -> Unit,
    onPick: (Double, Double, String, String) -> Unit,
) {
    CampusMapPicker(
        modifier = modifier,
        initialLongitude = initialLongitude,
        initialLatitude = initialLatitude,
        onNavigateBack = onNavigateBack,
        onSwitchToAmap = onSwitchToAmap,
        onPick = onPick,
    )
}

@Composable
private fun MapKeySetupContent(
    modifier: Modifier = Modifier,
    initialKey: String,
    onSaveKey: (String) -> Unit,
    onCancelEdit: () -> Unit,
    canCancelEdit: Boolean,
    onRequestManualInput: () -> Unit,
    onNavigateBack: () -> Unit,
) {
    val context = LocalContext.current
    var keyText by remember(initialKey) { mutableStateOf(initialKey) }
    var errorText by remember { mutableStateOf<String?>(null) }
    val packageName = context.packageName
    val sha1 = remember { signatureSha1(context) }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.VpnKey,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(24.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = if (initialKey.isEmpty()) "配置高德地图 Key" else "更换高德地图 Key",
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = "保存后立即生效",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        OutlinedTextField(
            value = keyText,
            onValueChange = {
                keyText = it
                errorText = null
            },
            label = { Text("高德地图 Key") },
            placeholder = { Text("粘贴 32 位 Key") },
            singleLine = true,
            shape = RoundedCornerShape(12.dp),
            isError = errorText != null,
            supportingText = errorText?.let { msg -> { Text(msg) } },
            modifier = Modifier.fillMaxWidth(),
        )

        Card(
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
            ),
            border = BorderStroke(1.dp, RollcallTheme.hairline),
            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = "应用标识",
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    text = "平台：Android",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "包名：$packageName",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = "SHA1：${sha1.ifBlank { "读取失败" }}",
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedButton(
                onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse(AMAP_CONSOLE_URL))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                },
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, RollcallTheme.hairline),
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp),
            ) {
                Text("申请 Key")
            }
            Button(
                onClick = {
                    val trimmed = keyText.trim()
                    if (trimmed.isEmpty()) {
                        errorText = "请填写 Key"
                        return@Button
                    }
                    if (trimmed.length < 16) {
                        errorText = "Key 长度不正确"
                        return@Button
                    }
                    onSaveKey(trimmed)
                },
                shape = RoundedCornerShape(14.dp),
                elevation = ButtonDefaults.buttonElevation(
                    defaultElevation = 0.dp,
                    pressedElevation = 0.dp,
                ),
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp),
            ) {
                Text("保存并加载")
            }
        }

        if (canCancelEdit) {
            TextButton(onClick = onCancelEdit, modifier = Modifier.fillMaxWidth()) {
                Text("返回地图")
            }
        }

        HorizontalDivider(thickness = 0.75.dp, color = RollcallTheme.hairline)

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedButton(
                onClick = onNavigateBack,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, RollcallTheme.hairline),
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp),
            ) {
                Text("返回")
            }
            OutlinedButton(
                onClick = onRequestManualInput,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, RollcallTheme.hairline),
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp),
            ) {
                Icon(
                    imageVector = Icons.Rounded.EditLocationAlt,
                    contentDescription = null,
                    modifier = Modifier
                        .padding(end = 6.dp)
                        .size(16.dp),
                )
                Text("手动输入")
            }
        }
    }
}

private fun signatureSha1(context: Context): String = runCatching {
    val pm = context.packageManager
    val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
            .signingInfo
            ?.apkContentsSigners
    } else {
        @Suppress("DEPRECATION")
        pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
            .signatures
    }
    val bytes = signatures?.firstOrNull()?.toByteArray() ?: return@runCatching ""
    val digest = MessageDigest.getInstance("SHA-1").digest(bytes)
    digest.joinToString(":") { String.format(Locale.US, "%02X", it) }
}.getOrElse { "" }

@Composable
private fun AmapPickerContent(
    modifier: Modifier = Modifier,
    viewModel: MainViewModel,
    apiKey: String,
    initialLongitude: Double?,
    initialLatitude: Double?,
    initialAddress: String,
    onConfirmLocation: (Double, Double, String) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()

    val currentLocation by viewModel.currentLocation.collectAsStateWithLifecycle()
    val isLocating by viewModel.isLocating.collectAsStateWithLifecycle()

    val hasValidInitialRef = remember(initialLongitude, initialLatitude) {
        initialLongitude != null && initialLatitude != null &&
            initialLongitude.isFinite() && initialLatitude.isFinite() &&
            (initialLongitude != 0.0 || initialLatitude != 0.0)
    }

    var selectedLon by remember {
        mutableStateOf(if (hasValidInitialRef) initialLongitude else null)
    }
    var selectedLat by remember {
        mutableStateOf(if (hasValidInitialRef) initialLatitude else null)
    }
    var addressText by remember { mutableStateOf(initialAddress) }
    var isGeocoding by remember { mutableStateOf(false) }
    var mapController by remember { mutableStateOf<AMap?>(null) }
    var activeMarker by remember { mutableStateOf<Marker?>(null) }
    var pendingRecenterToGps by remember { mutableStateOf(false) }

    val mapView = remember(apiKey) {
        runCatching {
            MapsInitializer.updatePrivacyShow(context.applicationContext, true, true)
            MapsInitializer.updatePrivacyAgree(context.applicationContext, true)
            MapsInitializer.setApiKey(apiKey)
        }
        MapView(context)
    }

    DisposableEffect(lifecycleOwner, mapView) {
        runCatching { mapView.onCreate(null) }
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> runCatching { mapView.onResume() }
                Lifecycle.Event.ON_PAUSE -> runCatching { mapView.onPause() }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            runCatching {
                mapView.onPause()
                mapView.onDestroy()
            }
        }
    }

    fun placeMarkerAndSelect(aMap: AMap, target: LatLng, autoGeocodeIfEmpty: Boolean) {
        val currentMarker = activeMarker
        if (currentMarker == null) {
            activeMarker = aMap.addMarker(
                MarkerOptions()
                    .position(target)
                    .title("已选位置"),
            )
        } else {
            currentMarker.position = target
        }
        selectedLon = target.longitude
        selectedLat = target.latitude
        aMap.animateCamera(CameraUpdateFactory.newLatLng(target))

        if (autoGeocodeIfEmpty || addressText.isBlank()) {
            coroutineScope.launch {
                isGeocoding = true
                val resolved = reverseGeocodeAddress(context, target.latitude, target.longitude)
                if (resolved.isNotBlank()) {
                    addressText = resolved
                }
                isGeocoding = false
            }
        }
    }

    LaunchedEffect(Unit) {
        if (!hasValidInitialRef && currentLocation !is LocationResult.Success) {
            pendingRecenterToGps = true
            viewModel.refreshLocation()
        }
    }

    LaunchedEffect(isLocating, currentLocation, mapController) {
        val aMap = mapController ?: return@LaunchedEffect
        val loc = currentLocation
        if (pendingRecenterToGps && !isLocating && loc is LocationResult.Success) {
            pendingRecenterToGps = false
            val target = LatLng(loc.latitude, loc.longitude)
            aMap.animateCamera(CameraUpdateFactory.newLatLngZoom(target, 16.5f))
            if (selectedLon == null || selectedLat == null) {
                placeMarkerAndSelect(aMap, target, autoGeocodeIfEmpty = true)
            }
        }
    }

    Column(modifier = modifier) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
        ) {
            AndroidView(
                factory = {
                    mapView.apply {
                        val aMap = map ?: return@apply
                        mapController = aMap
                        val initialTarget = when {
                            hasValidInitialRef -> LatLng(initialLatitude!!, initialLongitude!!)
                            currentLocation is LocationResult.Success -> {
                                val loc = currentLocation as LocationResult.Success
                                LatLng(loc.latitude, loc.longitude)
                            }
                            else -> null
                        }
                        if (initialTarget != null) {
                            aMap.moveCamera(CameraUpdateFactory.newLatLngZoom(initialTarget, 16.5f))
                        }
                        if (hasValidInitialRef && initialTarget != null) {
                            activeMarker = aMap.addMarker(
                                MarkerOptions()
                                    .position(initialTarget)
                                    .title("当前位置"),
                            )
                        }
                        aMap.setOnMapClickListener { latLng ->
                            placeMarkerAndSelect(aMap, latLng, autoGeocodeIfEmpty = false)
                        }
                    }
                },
                modifier = Modifier.fillMaxSize(),
            )

            Surface(
                shape = RoundedCornerShape(50),
                color = MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = 0.94f),
                border = BorderStroke(1.dp, RollcallTheme.hairline),
                shadowElevation = 2.dp,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(12.dp),
            ) {
                Text(
                    text = "点选地图位置",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                )
            }

            FloatingActionButton(
                onClick = {
                    pendingRecenterToGps = true
                    viewModel.refreshLocation()
                },
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                contentColor = MaterialTheme.colorScheme.onSurface,
                elevation = FloatingActionButtonDefaults.elevation(defaultElevation = 3.dp),
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp),
            ) {
                if (isLocating) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                } else {
                    Icon(
                        imageVector = Icons.Rounded.MyLocation,
                        contentDescription = "定位到当前位置",
                    )
                }
            }
        }

        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, RollcallTheme.hairline),
            shadowElevation = 4.dp,
            shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val coordText = if (selectedLon != null && selectedLat != null) {
                    String.format(
                        Locale.US,
                        "%.6f, %.6f  ·  GCJ-02",
                        selectedLon,
                        selectedLat,
                    )
                } else {
                    "尚未选择位置"
                }
                Text(
                    text = coordText,
                    fontSize = 13.sp,
                    fontFamily = if (selectedLon != null) FontFamily.Monospace else FontFamily.Default,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )

                OutlinedTextField(
                    value = addressText,
                    onValueChange = { addressText = it },
                    label = { Text("位置名称") },
                    placeholder = { Text("福州大学旗山校区 12#") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    trailingIcon = {
                        if (isGeocoding) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                Button(
                    onClick = {
                        val lon = selectedLon
                        val lat = selectedLat
                        if (lon != null && lat != null) {
                            onConfirmLocation(lon, lat, addressText.trim())
                        }
                    },
                    enabled = selectedLon != null && selectedLat != null,
                    shape = RoundedCornerShape(14.dp),
                    elevation = ButtonDefaults.buttonElevation(
                        defaultElevation = 0.dp,
                        pressedElevation = 0.dp,
                        disabledElevation = 0.dp,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                ) {
                    Text("确认位置", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}
