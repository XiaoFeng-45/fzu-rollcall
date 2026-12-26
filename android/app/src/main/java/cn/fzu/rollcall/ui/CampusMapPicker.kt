package cn.fzu.rollcall.ui

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.webkit.WebResourceErrorCompat
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat
import androidx.webkit.WebViewFeature
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

private const val LOCAL_HOST = "appassets.androidplatform.net"
private const val MAP_PATH = "/assets/campus-map/index.html"
private const val MAP_URL = "https://$LOCAL_HOST$MAP_PATH"
private const val JS_BRIDGE_NAME = "CampusMapPickerBridge"
private val EXTERNAL_ALLOWED_HOSTS = setOf("uri.amap.com", "www.openstreetmap.org")
private val MAP_CANVAS_BG = Color(0xFFEBE8DF)
private const val MAP_CANVAS_BG_HEX = "#EBE8DF"

/**
 * 离线矢量校园互动地图选点器（通过 WebViewAssetLoader 加载 assets/campus-map/index.html）。
 *
 * 内置福州大学旗山校区 168 个真实建筑与宿舍的 GCJ-02 坐标和多边形轮廓，支持离线搜索、
 * 分类筛选、平滑缩放、点选高亮与底部确认卡片，无需任何第三方地图 Key 即可使用。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun CampusMapPicker(
    modifier: Modifier = Modifier,
    initialLongitude: Double? = null,
    initialLatitude: Double? = null,
    onNavigateBack: () -> Unit = {},
    onSwitchToAmap: () -> Unit = {},
    onPick: (longitude: Double, latitude: Double, name: String, type: String) -> Unit,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val lifecycleOwner = LocalLifecycleOwner.current

    val latestOnPick = rememberUpdatedState(onPick)
    val latestOnBack = rememberUpdatedState(onNavigateBack)
    val latestOnSwitch = rememberUpdatedState(onSwitchToAmap)
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val disposed = remember { AtomicBoolean(false) }

    val topInsetDp = with(density) { WindowInsets.statusBars.getTop(this).toDp().value }
    val bottomInsetDp = with(density) { WindowInsets.navigationBars.getBottom(this).toDp().value }

    val entryUrl = remember(topInsetDp, bottomInsetDp, initialLongitude, initialLatitude) {
        buildMapEntryUrl(
            topInsetDp = topInsetDp,
            bottomInsetDp = bottomInsetDp,
            initialLongitude = initialLongitude,
            initialLatitude = initialLatitude,
        )
    }

    var isLoading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }

    val webView = remember(context) {
        val appContext = context.applicationContext
        val assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(appContext))
            .build()

        val bridge = CampusMapJsBridge(
            appContext = appContext,
            mainHandler = mainHandler,
            isDisposed = disposed,
            onConfirm = { lon, lat, name, type ->
                latestOnPick.value(lon, lat, name, type)
            },
            onBack = { latestOnBack.value() },
            onSwitchAmap = { latestOnSwitch.value() },
        )

        WebView(context).apply {
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setBackgroundColor(AndroidColor.parseColor(MAP_CANVAS_BG_HEX))
            overScrollMode = View.OVER_SCROLL_NEVER
            isHorizontalScrollBarEnabled = false
            isVerticalScrollBarEnabled = false
            isFocusable = true
            isFocusableInTouchMode = true

            settings.apply {
                javaScriptEnabled = true
                allowFileAccess = false
                allowContentAccess = false
                setSupportMultipleWindows(false)
                setSupportZoom(false)
                builtInZoomControls = false
                displayZoomControls = false
                useWideViewPort = true
                loadWithOverviewMode = true
                textZoom = 100
                mediaPlaybackRequiresUserGesture = true
                if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
                    WebSettingsCompat.setAlgorithmicDarkeningAllowed(this, false)
                }
            }

            addJavascriptInterface(bridge, JS_BRIDGE_NAME)

            webViewClient = object : WebViewClientCompat() {
                override fun shouldInterceptRequest(
                    view: WebView,
                    request: WebResourceRequest,
                ): WebResourceResponse? = assetLoader.shouldInterceptRequest(request.url)

                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest,
                ): Boolean {
                    val uri = request.url
                    if (uri.scheme == "https" && uri.host == LOCAL_HOST && uri.path == MAP_PATH) {
                        return false
                    }
                    if (request.isForMainFrame && uri.scheme == "https" &&
                        uri.host in EXTERNAL_ALLOWED_HOSTS
                    ) {
                        try {
                            view.context.startActivity(Intent(Intent.ACTION_VIEW, uri))
                        } catch (_: ActivityNotFoundException) {
                            // 未安装外部应用时留在离线地图内
                        }
                    }
                    return true
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    if (url != null && url.startsWith(MAP_URL) && loadError == null) {
                        isLoading = false
                    }
                }

                override fun onReceivedError(
                    view: WebView,
                    request: WebResourceRequest,
                    error: WebResourceErrorCompat,
                ) {
                    super.onReceivedError(view, request, error)
                    if (request.isForMainFrame) {
                        isLoading = false
                        val detail = if (
                            WebViewFeature.isFeatureSupported(
                                WebViewFeature.WEB_RESOURCE_ERROR_GET_DESCRIPTION,
                            )
                        ) {
                            error.description.toString().takeIf { it.isNotBlank() }
                        } else {
                            null
                        }
                        loadError = detail?.let { "校园地图加载失败：$it" } ?: "校园地图加载失败"
                    }
                }
            }

            loadUrl(entryUrl)
        }
    }

    DisposableEffect(lifecycleOwner, webView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> runCatching { webView.onResume() }
                Lifecycle.Event.ON_PAUSE -> runCatching { webView.onPause() }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            disposed.set(true)
            lifecycleOwner.lifecycle.removeObserver(observer)
            runCatching {
                webView.stopLoading()
                webView.removeJavascriptInterface(JS_BRIDGE_NAME)
                webView.webChromeClient = null
                webView.webViewClient = WebViewClient()
                (webView.parent as? ViewGroup)?.removeView(webView)
                webView.onPause()
                webView.destroy()
            }
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(MAP_CANVAS_BG),
    ) {
        AndroidView(
            factory = { webView },
            modifier = Modifier.fillMaxSize(),
        )

        if (isLoading && loadError == null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MAP_CANVAS_BG),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
            }
        }

        loadError?.let { errorMsg ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MAP_CANVAS_BG)
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = errorMsg,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                OutlinedButton(
                    onClick = {
                        loadError = null
                        isLoading = true
                        webView.loadUrl(entryUrl)
                    },
                ) {
                    Text("重新加载")
                }
            }
        }
    }
}

private fun buildMapEntryUrl(
    topInsetDp: Float,
    bottomInsetDp: Float,
    initialLongitude: Double?,
    initialLatitude: Double?,
): String {
    val builder = Uri.parse(MAP_URL).buildUpon()
        .appendQueryParameter("topInset", String.format(Locale.US, "%.1f", topInsetDp.coerceAtLeast(0f)))
        .appendQueryParameter("bottomInset", String.format(Locale.US, "%.1f", bottomInsetDp.coerceAtLeast(0f)))
    if (
        initialLongitude != null && initialLatitude != null &&
        initialLongitude.isFinite() && initialLatitude.isFinite() &&
        (initialLongitude != 0.0 || initialLatitude != 0.0)
    ) {
        builder
            .appendQueryParameter("lon", String.format(Locale.US, "%.6f", initialLongitude))
            .appendQueryParameter("lat", String.format(Locale.US, "%.6f", initialLatitude))
    }
    return builder.build().toString()
}

private class CampusMapJsBridge(
    private val appContext: Context,
    private val mainHandler: Handler,
    private val isDisposed: AtomicBoolean,
    private val onConfirm: (Double, Double, String, String) -> Unit,
    private val onBack: () -> Unit,
    private val onSwitchAmap: () -> Unit,
) {
    @JavascriptInterface
    fun confirmLocation(
        longitude: Double,
        latitude: Double,
        name: String?,
        type: String?,
    ) {
        if (!longitude.isFinite() || !latitude.isFinite()) return
        if (longitude !in -180.0..180.0 || latitude !in -90.0..90.0) return
        val safeName = name.orEmpty().trim()
        val safeType = type.orEmpty().trim()
        mainHandler.post {
            if (!isDisposed.get()) {
                onConfirm(longitude, latitude, safeName, safeType)
            }
        }
    }

    @JavascriptInterface
    fun navigateBack() {
        mainHandler.post {
            if (!isDisposed.get()) {
                onBack()
            }
        }
    }

    @JavascriptInterface
    fun switchToAmap() {
        mainHandler.post {
            if (!isDisposed.get()) {
                onSwitchAmap()
            }
        }
    }

    @JavascriptInterface
    fun copyText(text: String?): Boolean {
        val value = text.orEmpty().trim()
        if (value.isEmpty()) return false
        return runCatching {
            val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE)
                as? ClipboardManager ?: return false
            clipboard.setPrimaryClip(ClipData.newPlainText("campus_coords", value))
            true
        }.getOrDefault(false)
    }
}

/** 供位置设置页拼地址文案：地图上的地点名比较短，补上校区前缀。 */
fun campusMapAddress(name: String, type: String): String {
    val trimmed = name.trim()
    if (trimmed.isEmpty()) return ""
    val base = if (trimmed.startsWith("福州大学")) trimmed else "福州大学旗山校区$trimmed"
    return if (type.isBlank() || trimmed.contains("（")) {
        base
    } else {
        String.format(Locale.US, "%s（%s）", base, type)
    }
}
