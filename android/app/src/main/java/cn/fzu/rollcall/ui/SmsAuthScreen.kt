package cn.fzu.rollcall.ui

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import cn.fzu.rollcall.network.SsoLogin
import cn.fzu.rollcall.ui.theme.RollcallTheme
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 应用内混合短信认证全套浮层入口：
 * - Preparing：探测学校是否支持原生直发短信；
 * - NativeSheet（方案二）：暖瓷深墨原生短信验证底部弹窗（60s 倒计时 + 6 位方格输入 + 记住设备）；
 * - EmbeddedWebView（方案一）：遇滑块/图形风控或手动切换时，内嵌官方统一认证页，
 *   顶部提供「手机版 / 电脑版」一键切换，通过后自动截获 Token 与信任 Cookie 并返回。
 */
@Composable
fun SmsAuthHostOverlay(
    authState: SmsAuthUiState,
    onDismiss: () -> Unit,
    onSendNativeSms: (phoneInput: String) -> Unit,
    onVerifyNativeSms: (code: String, phoneInput: String, trustDevice: Boolean) -> Unit,
    onSwitchToWebView: () -> Unit,
    onToggleDesktopMode: () -> Unit,
    onWebViewAuthCaptured: (accountId: String, token: String, rawSsoCookies: String?) -> Unit,
) {
    if (authState is SmsAuthUiState.Hidden) return

    BackHandler {
        onDismiss()
    }

    when (authState) {
        is SmsAuthUiState.Hidden -> Unit

        is SmsAuthUiState.Preparing -> {
            PreparingAuthOverlay(
                accountName = authState.accountName,
                onDismiss = onDismiss,
            )
        }

        is SmsAuthUiState.NativeSheet -> {
            NativeSmsBottomSheet(
                state = authState,
                onDismiss = onDismiss,
                onSendSms = onSendNativeSms,
                onVerify = onVerifyNativeSms,
                onSwitchToWebView = onSwitchToWebView,
            )
        }

        is SmsAuthUiState.EmbeddedWebView -> {
            EmbeddedSsoWebViewOverlay(
                state = authState,
                onDismiss = onDismiss,
                onToggleDesktopMode = onToggleDesktopMode,
                onAuthCaptured = { token, cookies ->
                    onWebViewAuthCaptured(authState.accountId, token, cookies)
                },
            )
        }
    }
}

@Composable
private fun PreparingAuthOverlay(
    accountName: String,
    onDismiss: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.42f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            ),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(1.dp, RollcallTheme.hairline),
            modifier = Modifier.padding(horizontal = 32.dp),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 22.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    strokeWidth = 2.6.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = "正在连接学校认证（$accountName）…",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                TextButton(onClick = onDismiss) {
                    Text("取消", fontSize = 13.sp)
                }
            }
        }
    }
}

/**
 * 方案二 · 原生自绘短信验证底部弹窗。
 */
@Composable
private fun NativeSmsBottomSheet(
    state: SmsAuthUiState.NativeSheet,
    onDismiss: () -> Unit,
    onSendSms: (phoneInput: String) -> Unit,
    onVerify: (code: String, phoneInput: String, trustDevice: Boolean) -> Unit,
    onSwitchToWebView: () -> Unit,
) {
    var phoneInput by remember(state.accountId, state.session) {
        mutableStateOf(
            if (Regex("^1[0-9]{10}$").matches(state.session.phoneNumber.trim())) {
                state.session.phoneNumber.trim()
            } else {
                ""
            },
        )
    }
    var otpCode by remember(state.accountId, state.session) { mutableStateOf("") }
    var trustDevice by remember(state.accountId, state.session) { mutableStateOf(true) }
    val otpFocusRequester = remember { FocusRequester() }

    LaunchedEffect(state.requireManualPhone) {
        if (state.requireManualPhone && !Regex("^1[0-9]{10}$").matches(phoneInput.trim())) {
            phoneInput = ""
        }
    }

    // 仅当已知真实可发送的号码（非脱敏）且服务端未要求手动输入时，才隐藏手机号输入框
    val hasKnownPhone = state.session.phoneNumber.isNotBlank() && !state.requireManualPhone
    val displayPhone = state.session.maskedPhone.ifBlank {
        val raw = state.session.phoneNumber.trim()
        when {
            Regex("^1[0-9]{10}$").matches(raw) -> "${raw.substring(0, 3)}****${raw.substring(7)}"
            raw.contains("*") -> raw
            hasKnownPhone -> "已绑定手机号"
            else -> ""
        }
    }
    val statusColors = RollcallTheme.statusColors

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.44f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss,
            ),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Surface(
            shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp),
            color = MaterialTheme.colorScheme.background,
            border = BorderStroke(1.dp, RollcallTheme.hairline),
            modifier = Modifier
                .fillMaxWidth()
                .imePadding()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                ),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // 顶部拖动指示条
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .width(38.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.outlineVariant),
                )

                // 标题与关闭按钮
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = "短信验证",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = if (displayPhone.isNotBlank()) {
                                "${state.accountName} · $displayPhone"
                            } else {
                                state.accountName
                            },
                            fontSize = 12.5.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier
                            .size(34.dp)
                            .clickable(onClick = onDismiss),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.Rounded.Close,
                                contentDescription = "关闭",
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }

                // 手机号卡片 + 获取验证码按钮
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, RollcallTheme.hairline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (hasKnownPhone) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "验证手机",
                                    fontSize = 11.5.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = displayPhone,
                                    fontSize = 15.sp,
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                            SendSmsActionButton(
                                isSending = state.isSendingSms,
                                cooldownSeconds = state.cooldownSeconds,
                                onClick = { onSendSms(phoneInput) },
                            )
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            OutlinedTextField(
                                value = phoneInput,
                                onValueChange = { raw ->
                                    phoneInput = raw.filter { it.isDigit() }.take(11)
                                },
                                label = { Text("绑定手机号") },
                                placeholder = if (state.session.maskedPhone.isNotBlank()) {
                                    { Text(state.session.maskedPhone) }
                                } else {
                                    null
                                },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f),
                            )
                            SendSmsActionButton(
                                isSending = state.isSendingSms,
                                cooldownSeconds = state.cooldownSeconds,
                                onClick = { onSendSms(phoneInput) },
                            )
                        }
                    }
                }

                // 6 位验证码方格输入区（底层使用单个 BasicTextField 保障粘贴/删格与输入法流畅体验）
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "输入 6 位短信验证码",
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (!state.smsSentNotice.isNullOrBlank()) {
                            Text(
                                text = state.smsSentNotice,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = statusColors.success,
                            )
                        }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = { otpFocusRequester.requestFocus() },
                            ),
                    ) {
                        BasicTextField(
                            value = otpCode,
                            onValueChange = { raw ->
                                otpCode = raw.filter { it.isDigit() }.take(6)
                            },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            singleLine = true,
                            modifier = Modifier
                                .matchParentSize()
                                .alpha(0.01f)
                                .focusRequester(otpFocusRequester),
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            for (idx in 0 until 6) {
                                val ch = otpCode.getOrNull(idx)?.toString().orEmpty()
                                val isActive = idx == otpCode.length.coerceAtMost(5)
                                val borderColor = when {
                                    ch.isNotEmpty() || isActive -> MaterialTheme.colorScheme.primary
                                    else -> RollcallTheme.hairline
                                }
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(50.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(MaterialTheme.colorScheme.surfaceContainerLow)
                                        .border(
                                            width = if (ch.isNotEmpty() || isActive) 1.5.dp else 1.dp,
                                            color = borderColor,
                                            shape = RoundedCornerShape(14.dp),
                                        ),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = ch,
                                        fontSize = 20.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                        }
                    }
                }

                // 错误提示（如验证码错误）
                if (!state.errorMessage.isNullOrBlank()) {
                    Text(
                        text = state.errorMessage,
                        fontSize = 12.5.sp,
                        color = statusColors.failed,
                        modifier = Modifier.padding(horizontal = 2.dp),
                    )
                }

                // 记住设备开关
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, RollcallTheme.hairline),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "记住此设备（免频繁验证）",
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Switch(
                            checked = trustDevice,
                            onCheckedChange = { trustDevice = it },
                        )
                    }
                }

                // 确认认证主按钮
                Button(
                    onClick = { onVerify(otpCode, phoneInput, trustDevice) },
                    enabled = otpCode.length >= 4 && !state.isVerifying,
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                    elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                ) {
                    if (state.isVerifying) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("正在认证…", fontWeight = FontWeight.SemiBold)
                    } else {
                        Text("确认认证", fontWeight = FontWeight.SemiBold)
                    }
                }

                // 手动切换至官方认证页入口
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onSwitchToWebView)
                        .padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "使用学校官方认证页",
                        fontSize = 12.5.sp,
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
        }
    }
}

@Composable
private fun SendSmsActionButton(
    isSending: Boolean,
    cooldownSeconds: Int,
    onClick: () -> Unit,
) {
    val enabled = !isSending && cooldownSeconds <= 0
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            disabledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
            disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
        elevation = ButtonDefaults.buttonElevation(defaultElevation = 0.dp),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        modifier = Modifier.heightIn(min = 38.dp),
    ) {
        when {
            isSending -> {
                CircularProgressIndicator(
                    modifier = Modifier.size(15.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            cooldownSeconds > 0 -> {
                Text(
                    text = "${cooldownSeconds}s 后重发",
                    fontSize = 12.5.sp,
                    fontFamily = FontFamily.Monospace,
                    fontWeight = FontWeight.Medium,
                )
            }
            else -> {
                Text(
                    text = "获取验证码",
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

/**
 * 方案一 · 内嵌学校官方统一身份认证页（WebView），支持顶部一键切换「手机版 / 电脑版」UA，
 * 认证通过重定向到考勤回调地址后自动提取 Token 与信任 Cookie 并关闭页面。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun EmbeddedSsoWebViewOverlay(
    state: SmsAuthUiState.EmbeddedWebView,
    onDismiss: () -> Unit,
    onToggleDesktopMode: () -> Unit,
    onAuthCaptured: (token: String, rawSsoCookies: String?) -> Unit,
) {
    val latestOnCaptured = rememberUpdatedState(onAuthCaptured)
    val captured = remember(state.accountId) { AtomicBoolean(false) }
    var loadProgress by remember { mutableIntStateOf(0) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    val statusColors = RollcallTheme.statusColors

    val loginUrl = remember { SsoLogin.buildLoginUrl() }
    var appliedDesktopMode by remember { mutableStateOf(state.desktopMode) }

    // 切换手机版 / 电脑版时，即时更新 UA 与视口缩放配置并重载页面（首帧不重复加载）
    LaunchedEffect(state.desktopMode) {
        val wv = webViewRef ?: return@LaunchedEffect
        if (state.desktopMode != appliedDesktopMode) {
            appliedDesktopMode = state.desktopMode
            applyWebViewMode(wv, desktopMode = state.desktopMode)
            wv.loadUrl(loginUrl)
        }
    }

    BackHandler {
        val wv = webViewRef
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            onDismiss()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.apply {
                stopLoading()
                webChromeClient = null
                webViewClient = WebViewClient()
                destroy()
            }
            webViewRef = null
        }
    }

    fun tryCaptureFromUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val httpUrl = url.toHttpUrlOrNull() ?: return false
        val token = SsoLogin.extractToken(httpUrl) ?: return false
        if (captured.compareAndSet(false, true)) {
            val cookieManager = CookieManager.getInstance()
            runCatching { cookieManager.flush() }
            val ssoCookies = runCatching {
                cookieManager.getCookie(SsoLogin.SSO_BASE)
                    ?.takeIf { it.isNotBlank() }
                    ?: cookieManager.getCookie(SsoLogin.SSO_ORIGIN)
            }.getOrNull()
            latestOnCaptured.value(token, ssoCookies)
        }
        return true
    }

    fun autoFillCredentials() {
        val wv = webViewRef ?: return
        if (state.username.isBlank() && state.password.isBlank()) return
        val userJs = JSONObject.quote(state.username)
        val passJs = JSONObject.quote(state.password)
        val script = """
            (function() {
              function setVal(el, val) {
                if (!el || !val) return;
                el.focus();
                var setter = Object.getOwnPropertyDescriptor(window.HTMLInputElement.prototype, 'value').set;
                setter.call(el, val);
                el.dispatchEvent(new Event('input', { bubbles: true }));
                el.dispatchEvent(new Event('change', { bubbles: true }));
              }
              var u = document.querySelector('input[name="username"], input[placeholder*="学号"], input[placeholder*="账号"], input[type="text"]');
              var p = document.querySelector('input[type="password"]');
              if (u) setVal(u, $userJs);
              if (p) setVal(p, $passJs);
            })();
        """.trimIndent()
        wv.evaluateJavascript(script, null)
    }

    Surface(
        color = MaterialTheme.colorScheme.background,
        modifier = Modifier
            .fillMaxSize()
            .imePadding(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            // 顶部栏：返回 + 标题 + 手机版/电脑版切换胶囊 + 刷新
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.background)
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = "返回",
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }

                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(1.dp),
                ) {
                    Text(
                        text = "统一身份认证",
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = SsoLogin.SSO_HOST,
                        fontSize = 11.5.sp,
                        fontFamily = FontFamily.Monospace,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                // 手机版 / 电脑版一键切换按钮
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(onClick = onToggleDesktopMode),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = if (state.desktopMode) {
                                Icons.Rounded.Computer
                            } else {
                                Icons.Rounded.Smartphone
                            },
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = if (state.desktopMode) "电脑版" else "手机版",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                IconButton(
                    onClick = { webViewRef?.reload() },
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = "刷新",
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            // 加载进度条
            if (loadProgress in 1..99) {
                LinearProgressIndicator(
                    progress = { loadProgress / 100f },
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp),
                )
            }

            // 自动降级提示 + 一键填入账密快捷栏
            val showBanner = !state.fallbackNotice.isNullOrBlank() ||
                (state.username.isNotBlank() && state.password.isNotBlank())
            if (showBanner) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(statusColors.waitingContainer)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = state.fallbackNotice ?: "在下方完成登录后将自动保存凭证",
                        fontSize = 12.sp,
                        color = statusColors.onWaitingContainer,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp),
                    )
                    if (state.username.isNotBlank() && state.password.isNotBlank()) {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .clickable(onClick = { autoFillCredentials() }),
                        ) {
                            Text(
                                text = "填入账密",
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                }
            }

            // 学校官方认证 WebView 主体
            AndroidView(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                factory = { ctx ->
                    CookieManager.getInstance().setAcceptCookie(true)
                    WebView(ctx).apply {
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.databaseEnabled = true
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        settings.setSupportZoom(true)
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        applyWebViewMode(this, desktopMode = state.desktopMode)

                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                loadProgress = newProgress
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?,
                            ): Boolean {
                                val target = request?.url?.toString().orEmpty()
                                if (tryCaptureFromUrl(target)) return true
                                val host = request?.url?.host.orEmpty()
                                // 允许学校域名与常见安全验证码资源域名加载，拦截无关外链跳转
                                val allowed = host.endsWith("fzu.edu.cn", ignoreCase = true) ||
                                    host.endsWith("126.net", ignoreCase = true) ||
                                    host.endsWith("163.com", ignoreCase = true) ||
                                    host.endsWith("dun.163yun.com", ignoreCase = true)
                                return !allowed
                            }

                            override fun onPageStarted(
                                view: WebView?,
                                url: String?,
                                favicon: Bitmap?,
                            ) {
                                tryCaptureFromUrl(url)
                            }

                            override fun doUpdateVisitedHistory(
                                view: WebView?,
                                url: String?,
                                isReload: Boolean,
                            ) {
                                tryCaptureFromUrl(url)
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                tryCaptureFromUrl(url)
                            }
                        }

                        webViewRef = this
                        // 清理旧会话 Cookie，防止多账号切换认证时串号
                        CookieManager.getInstance().removeAllCookies {
                            CookieManager.getInstance().flush()
                            loadUrl(loginUrl)
                        }
                    }
                },
            )
        }
    }
}

private fun applyWebViewMode(webView: WebView, desktopMode: Boolean) {
    webView.settings.apply {
        userAgentString = if (desktopMode) SsoLogin.UA else SsoLogin.MOBILE_UA
        useWideViewPort = true
        loadWithOverviewMode = desktopMode
    }
}
