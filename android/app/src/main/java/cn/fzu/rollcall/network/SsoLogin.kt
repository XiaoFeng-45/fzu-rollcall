package cn.fzu.rollcall.network

import android.util.Log
import cn.fzu.rollcall.crypto.AesCrypto
import cn.fzu.rollcall.model.PersistedSsoCookie
import okhttp3.Cookie
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * 学校要求交互认证（短信验证、二次风控认证、图形/滑块验证码或身份选择）时抛出。
 * 上层界面收到此异常后可直接引导用户在 App 内完成混合短信认证。
 */
class InteractiveAuthRequiredException(
    message: String,
    val reason: Reason = Reason.SMS_OR_MFA,
    val maskedPhone: String = "",
) : RuntimeException(message) {
    enum class Reason {
        SMS_OR_MFA,
        CAPTCHA,
        IDENTITY_SELECT,
        RISK_CONTROL,
    }
}

/**
 * 原生短信验证会话上下文（仅驻留进程内存，认证结束即释放）。
 */
class NativeSmsSession internal constructor(
    val username: String,
    val phoneNumber: String,
    val maskedPhone: String,
    val execution: String,
    val croypto: String,
    val refererUrl: String,
    val isSecondAuth: Boolean,
    internal val cookieJar: SessionCookieJar,
)

/** 准备原生短信认证会话的探测结果。 */
sealed class SmsPrepareResult {
    data class AlreadyAuthenticated(
        val token: String,
        val cookies: List<PersistedSsoCookie>,
    ) : SmsPrepareResult()

    data class ReadyForNativeSms(val session: NativeSmsSession) : SmsPrepareResult()
    data class RequiresWebView(val reason: String) : SmsPrepareResult()
}

/** 原生发送短信验证码的结果。 */
sealed class SmsSendResult {
    data class Sent(val cooldownSeconds: Int, val displayPhone: String) : SmsSendResult()
    data class RateLimited(val remainingSeconds: Int, val message: String) : SmsSendResult()
    data class RequiresWebView(val reason: String) : SmsSendResult()
    data class Error(val message: String) : SmsSendResult()
}

/** 原生提交短信验证码校验的结果。 */
sealed class SmsVerifyResult {
    data class Success(
        val token: String,
        val cookies: List<PersistedSsoCookie>,
    ) : SmsVerifyResult()

    data class WrongCode(val message: String) : SmsVerifyResult()
    data class RequiresWebView(val reason: String) : SmsVerifyResult()
}

/**
 * 福州大学统一身份认证 SSO（sso.fzu.edu.cn）自动登录客户端。
 *
 * 安全约束：绝不记录、落盘或回显账号、密码、token 或原始页面内容。
 */
object SsoLogin {

    private const val TAG = "SsoLogin"

    const val SSO_HOST = "sso.fzu.edu.cn"
    const val SSO_ORIGIN = "https://$SSO_HOST"
    const val SSO_BASE = "$SSO_ORIGIN/login"
    const val SERVICE =
        "https://yzsxg.fzu.edu.cn/livecloud/project/fzu/attn/oauth2/callback.action"
    const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
    const val MOBILE_UA =
        "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
    private const val ACCEPT =
        "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"
    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    private val ALLOWED_TOKEN_HOSTS = setOf(SSO_HOST, "yzsxg.fzu.edu.cn")

    private const val CSRF_ALPHABET =
        "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789"
    private val secureRandom = SecureRandom()

    /**
     * 为学校 `/api/protected/` 系列接口附加双提交鉴权头（Csrf-Key / Csrf-Value）：
     * key = 32 位随机字母数字，b64 = Base64(key)，value = md5(b64前半 + b64 + b64后半)。
     */
    private fun attachCsrfHeaders(builder: Request.Builder): Request.Builder {
        val keyChars = CharArray(32) { CSRF_ALPHABET[secureRandom.nextInt(CSRF_ALPHABET.length)] }
        val key = String(keyChars)
        val b64 = Base64.getEncoder().encodeToString(key.toByteArray(Charsets.UTF_8))
        val half = b64.length / 2
        val combined = b64.substring(0, half) + b64 + b64.substring(half)
        val md5Bytes = MessageDigest.getInstance("MD5").digest(combined.toByteArray(Charsets.UTF_8))
        val md5Hex = buildString(md5Bytes.size * 2) {
            for (b in md5Bytes) {
                append(String.format("%02x", b.toInt() and 0xFF))
            }
        }
        return builder
            .header("Csrf-Key", key)
            .header("Csrf-Value", md5Hex)
    }

    /** 解析 JSON 信封内的数字状态码（兼容整数与字符串写法）。 */
    private fun jsonCodeEquals(json: JSONObject, want: Int): Boolean {
        if (!json.has("code") || json.isNull("code")) return false
        val raw = json.opt("code")?.toString()?.trim().orEmpty()
        return raw == want.toString()
    }

    /** 解析学校保护接口返回的错误码（兼容 data.errorCode 与 message 纯数字两种形态）。 */
    private fun extractEnvelopeErrorCode(json: JSONObject): Int {
        val dataObj = json.optJSONObject("data")
        val dataErr = dataObj?.optInt("errorCode", 0) ?: 0
        if (dataErr != 0) return dataErr
        return json.optString("message", "").trim().toIntOrNull() ?: 0
    }

    /** 从 412 + 8000068 限流响应的 errorMessage JSON 中提取剩余冷却秒数。 */
    private fun extractRemainingCooldownSeconds(json: JSONObject): Int {
        val errMsg = json.optJSONObject("data")?.optString("errorMessage", "").orEmpty().trim()
        if (!errMsg.startsWith("{")) return 0
        return runCatching { JSONObject(errMsg).optInt("remaining", 0) }.getOrDefault(0)
    }

    /** 拼装带考勤服务回调参数的统一身份认证完整入口 URL。 */
    fun buildLoginUrl(): String {
        return SSO_BASE.toHttpUrl().newBuilder()
            .addQueryParameter("service", SERVICE)
            .build()
            .toString()
    }

    private val ERROR_CODE_REGEX = Regex("-?\\d+")
    private val LOCKED_REGEX = Regex("""锁定|冻结|过于频繁|次数|locked""", RegexOption.IGNORE_CASE)
    private val CAPTCHA_REGEX = Regex("""验证码|captcha""", RegexOption.IGNORE_CASE)
    private val CREDENTIALS_REGEX =
        Regex("""密码|用户名|账号|用户不存在|认证失败|credentials""", RegexOption.IGNORE_CASE)

    // 匹配带属性的 HTML 开始标签，兼容属性值包含引号与换行
    private val HTML_TAG_REGEX =
        Regex("""<([a-zA-Z][a-zA-Z0-9:-]*)\b((?:[^>"']|"[^"]*"|'[^']*')*?)(/?)>""")
    private val HTML_TAG_STRIP_REGEX = Regex("""<[^>]*>""")
    private val HTML_ENTITY_REGEX = Regex("""&(#x[0-9a-fA-F]+|#\d+|amp|lt|gt|quot|apos|nbsp);""")

    /**
     * 使用学号密码完成 SSO 认证并从重定向链中提取晚点名免登 token（纯内存返回）。
     *
     * @param persistedCookies 上次交互认证保存的 sso.fzu.edu.cn 信任设备 Cookie（可为空）。
     * @param onCookiesUpdated 登录成功后回调最新信任 Cookie 快照，供外层加密持久化。
     */
    fun login(
        username: String,
        password: String,
        persistedCookies: List<PersistedSsoCookie> = emptyList(),
        onCookiesUpdated: ((List<PersistedSsoCookie>) -> Unit)? = null,
    ): String {
        require(username.isNotBlank() && password.isNotBlank()) {
            "学号和密码不能为空。"
        }

        val cookieJar = SessionCookieJar(toOkHttpCookies(persistedCookies))
        val getClient = AttnClient.sharedBaseHttpClient.newBuilder()
            .followRedirects(true)
            .followSslRedirects(true)
            .cookieJar(cookieJar)
            .build()
        val postClient = getClient.newBuilder()
            .readTimeout(20, TimeUnit.SECONDS)
            .build()

        // 1. 获取 SSO 登录页（若信任态有效，可能会直接 302 拿到 token）
        Log.d(TAG, "获取学校 SSO 登录页")
        val loginPageUrl = SSO_BASE.toHttpUrl().newBuilder()
            .addQueryParameter("service", SERVICE)
            .build()
        val getRequest = Request.Builder()
            .url(loginPageUrl)
            .header("User-Agent", UA)
            .header("Accept", ACCEPT)
            .get()
            .build()

        val (getRedirects, refererUrl, loginHtml) = getClient.newCall(getRequest).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw RuntimeException("学校 SSO 登录页返回 HTTP ${resp.code}。")
            }
            Triple(collectRedirectChain(resp), resp.request.url.toString(), resp.body?.string().orEmpty())
        }

        // 若携带信任 Cookie 直接完成单点免登重定向，立即返回 token
        for (url in getRedirects) {
            val directToken = extractToken(url)
            if (directToken != null) {
                onCookiesUpdated?.invoke(exportSsoCookies(cookieJar))
                return directToken
            }
        }

        if (hasCaptchaChallenge(loginHtml)) {
            throw InteractiveAuthRequiredException(
                message = "学校要求图形或滑块验证，请在应用内完成认证。",
                reason = InteractiveAuthRequiredException.Reason.CAPTCHA,
            )
        }
        val loginType = parseFieldOrNull(loginHtml, "current-login-type").orEmpty()
        if (loginType == "smsLogin" || isSecondAuthPage(loginHtml)) {
            throw InteractiveAuthRequiredException(
                message = "学校要求短信认证，请在应用内完成验证。",
                reason = InteractiveAuthRequiredException.Reason.SMS_OR_MFA,
                maskedPhone = maskPhoneFallback(parseFieldOrNull(loginHtml, "phone-number").orEmpty()),
            )
        }

        val croypto = requireField(loginHtml, "login-croypto")
        val execution = requireField(loginHtml, "login-page-flowkey")

        // 2. AES-128-ECB 加密密码并提交表单（必须携带完整 ?service=... 回调参数）
        Log.d(TAG, "解析登录页完成，提交认证表单")
        val encryptedPassword = AesCrypto.encryptEcb(croypto, password)
        val captchaPayload = AesCrypto.encryptEcb(croypto, "{}")

        val formBody = FormBody.Builder()
            .add("type", "UsernamePassword")
            .add("_eventId", "submit")
            .add("geolocation", "")
            .add("execution", execution)
            .add("croypto", croypto)
            .add("username", username)
            .add("password", encryptedPassword)
            .add("captcha_code", "")
            .add("captcha_payload", captchaPayload)
            .build()

        val postRequest = Request.Builder()
            .url(loginPageUrl)
            .header("User-Agent", UA)
            .header("Accept", ACCEPT)
            .header("Origin", SSO_ORIGIN)
            .header("Referer", refererUrl)
            .post(formBody)
            .build()

        // 学校触发短信二次认证或拒登时，常返回 HTTP 401 但正文含完整 #sso-second / 错误码页面，
        // 必须先读取重定向链与 HTML 正文，再结合状态码做判断，不能遇 401 直接中断。
        var postHttpCode = 0
        val (redirectUrls, finalUrl, postHtml) = postClient.newCall(postRequest).execute().use { resp ->
            postHttpCode = resp.code
            val urls = collectRedirectChain(resp)
            val bodyText = resp.body?.string().orEmpty()
            Triple(urls, resp.request.url, bodyText)
        }

        // 3. 从重定向链（含最终 URL）中提取 token
        Log.d(TAG, "检查认证重定向结果")
        for (url in redirectUrls) {
            val token = extractToken(url)
            if (token != null) {
                onCookiesUpdated?.invoke(exportSsoCookies(cookieJar))
                return token
            }
        }

        if (finalUrl.host in ALLOWED_TOKEN_HOSTS) {
            val redirectCount = (redirectUrls.size - 1).coerceAtLeast(0)
            Log.d(TAG, "最终页面：${finalUrl.host}${finalUrl.encodedPath}；重定向 $redirectCount 次")
        }
        val errorCode = parseFieldOrNull(postHtml, "login-error-code")
        if (errorCode != null && ERROR_CODE_REGEX.matches(errorCode)) {
            Log.d(TAG, "学校登录错误代码：$errorCode")
        }

        // 优先判断是否命中需要交互认证的短信二次验证/滑块/风控场景（兼容 HTTP 200 与 HTTP 401）
        detectInteractiveChallenge(postHtml)?.let { throw it }

        if (postHttpCode !in 200..399 &&
            parseFieldOrNull(postHtml, "login-error-code").isNullOrEmpty() &&
            parseFieldOrNull(postHtml, "login-error-msg").isNullOrEmpty()
        ) {
            throw RuntimeException("学校 SSO 登录请求返回 HTTP $postHttpCode。")
        }

        throw RuntimeException("SSO 登录失败：" + loginFailureHint(postHtml))
    }

    /**
     * 方案二前置探测：尝试建立原生短信验证会话。
     * 若学校直接免登成功则返回凭证；若学校要求图形/滑块验证或无法拿到短信会话则自动指示切入方案一官方认证页。
     */
    fun prepareNativeSmsSession(
        username: String,
        password: String,
        persistedCookies: List<PersistedSsoCookie> = emptyList(),
    ): SmsPrepareResult {
        val cookieJar = SessionCookieJar(toOkHttpCookies(persistedCookies))
        val client = AttnClient.sharedBaseHttpClient.newBuilder()
            .followRedirects(true)
            .followSslRedirects(true)
            .readTimeout(20, TimeUnit.SECONDS)
            .cookieJar(cookieJar)
            .build()

        val loginUrl = buildLoginUrl()
        val getReq = Request.Builder()
            .url(loginUrl)
            .header("User-Agent", UA)
            .header("Accept", ACCEPT)
            .get()
            .build()

        var firstStatus = 0
        val (getRedirects, firstReferer, firstHtml) = client.newCall(getReq).execute().use { resp ->
            firstStatus = resp.code
            Triple(collectRedirectChain(resp), resp.request.url.toString(), resp.body?.string().orEmpty())
        }

        for (u in getRedirects) {
            val tok = extractToken(u)
            if (tok != null) {
                return SmsPrepareResult.AlreadyAuthenticated(tok, exportSsoCookies(cookieJar))
            }
        }

        if (firstStatus !in 200..399 &&
            !isSecondAuthPage(firstHtml) &&
            parseFieldOrNull(firstHtml, "login-croypto").isNullOrEmpty()
        ) {
            return SmsPrepareResult.RequiresWebView("学校认证页响应异常（HTTP $firstStatus）")
        }

        if (hasCaptchaChallenge(firstHtml)) {
            return SmsPrepareResult.RequiresWebView("学校要求图形或滑块安全验证")
        }

        var workingHtml = firstHtml
        var workingReferer = firstReferer
        var isSecondAuth = isSecondAuthPage(firstHtml) ||
            parseFieldOrNull(firstHtml, "current-login-type") == "smsLogin"

        // 若未进入二步验证页且配置了账密，先走一次账密提交，触发准确的二次短信认证或直接完成认证
        if (!isSecondAuth && username.isNotBlank() && password.isNotBlank()) {
            val croypto = parseFieldOrNull(firstHtml, "login-croypto").orEmpty()
            val execution = parseFieldOrNull(firstHtml, "login-page-flowkey").orEmpty()
            if (croypto.isNotEmpty() && execution.isNotEmpty()) {
                val formBody = FormBody.Builder()
                    .add("type", "UsernamePassword")
                    .add("_eventId", "submit")
                    .add("geolocation", "")
                    .add("execution", execution)
                    .add("croypto", croypto)
                    .add("username", username)
                    .add("password", AesCrypto.encryptEcb(croypto, password))
                    .add("captcha_code", "")
                    .add("captcha_payload", AesCrypto.encryptEcb(croypto, "{}"))
                    .build()
                val postReq = Request.Builder()
                    .url(loginUrl)
                    .header("User-Agent", UA)
                    .header("Accept", ACCEPT)
                    .header("Origin", SSO_ORIGIN)
                    .header("Referer", firstReferer)
                    .post(formBody)
                    .build()
                // 校外触发短信二次认证时学校会返回 HTTP 401（或 200）并附带完整 #sso-second HTML，
                // 必须先读取重定向链与正文，绝不能遇 401 直接降级到网页。
                var postStatus = 0
                val (postRedirects, postUrl, postHtml) = client.newCall(postReq).execute().use { resp ->
                    postStatus = resp.code
                    Triple(collectRedirectChain(resp), resp.request.url.toString(), resp.body?.string().orEmpty())
                }
                for (u in postRedirects) {
                    val tok = extractToken(u)
                    if (tok != null) {
                        return SmsPrepareResult.AlreadyAuthenticated(tok, exportSsoCookies(cookieJar))
                    }
                }
                if (hasCaptchaChallenge(postHtml)) {
                    return SmsPrepareResult.RequiresWebView("学校要求图形或滑块安全验证")
                }
                val postSecondAuth = isSecondAuthPage(postHtml) ||
                    parseFieldOrNull(postHtml, "current-login-type") == "smsLogin"
                if (!postSecondAuth) {
                    val errCode = parseFieldOrNull(postHtml, "login-error-code").orEmpty()
                    if (errCode in setOf("1030027", "1030031", "1410041", "1410040")) {
                        return SmsPrepareResult.RequiresWebView("学号或密码可能有误，请核实或在下方直接登录")
                    }
                    if (postStatus !in 200..399 &&
                        parseFieldOrNull(postHtml, "login-page-flowkey").isNullOrEmpty()
                    ) {
                        return SmsPrepareResult.RequiresWebView("学校认证响应异常（HTTP $postStatus）")
                    }
                }
                workingHtml = postHtml
                workingReferer = postUrl
                isSecondAuth = postSecondAuth
            }
        }

        val execution = parseFieldOrNull(workingHtml, "login-page-flowkey").orEmpty()
        if (execution.isEmpty()) {
            return SmsPrepareResult.RequiresWebView("当前认证流程需在学校官方页面完成")
        }
        val croypto = parseFieldOrNull(workingHtml, "login-croypto").orEmpty()
        val pagePhone = parseFieldOrNull(workingHtml, "phone-number").orEmpty().trim()
        val resolvedUserId = parseFieldOrNull(workingHtml, "second-auth-user-id").orEmpty().trim()
            .ifBlank { parseFieldOrNull(workingHtml, "user-id").orEmpty().trim() }
            .ifBlank { username }

        // 二次认证页上的 #phone-number 往往是未打码真实手机号（发码接口需要真实号码，UI 展示打码版）
        var realPhone = if (pagePhone.isNotEmpty() && !pagePhone.contains("*")) pagePhone else ""
        var maskedPhone = if (pagePhone.contains("*")) pagePhone else maskPhoneFallback(realPhone)

        // 若页面未渲染真实号码，尝试按学号查询学校绑定的手机号
        if (realPhone.isBlank() && resolvedUserId.isNotBlank()) {
            val lookup = lookupBoundPhone(client, resolvedUserId)
            if (lookup != null) {
                if (lookup.first.isNotBlank()) realPhone = lookup.first
                if (lookup.second.isNotBlank()) maskedPhone = lookup.second
            }
        }

        return SmsPrepareResult.ReadyForNativeSms(
            NativeSmsSession(
                username = resolvedUserId,
                phoneNumber = realPhone,
                maskedPhone = maskedPhone.ifBlank { maskPhoneFallback(realPhone) },
                execution = execution,
                croypto = croypto,
                refererUrl = workingReferer,
                isSecondAuth = isSecondAuth,
                cookieJar = cookieJar,
            ),
        )
    }

    /**
     * 方案二发送短信验证码：携带 Csrf-Key / Csrf-Value 调用学校直发接口；
     * 精准处理服务端返回的冷却时间与限流，遇到滑块/未预期挑战时自动返回 RequiresWebView。
     */
    fun sendNativeSmsCode(
        session: NativeSmsSession,
        phoneInput: String = "",
    ): SmsSendResult {
        val targetPhone = phoneInput.trim().ifBlank { session.phoneNumber.ifBlank { session.username } }
        if (targetPhone.isBlank()) {
            return SmsSendResult.Error("请输入绑定的手机号")
        }

        val client = AttnClient.sharedBaseHttpClient.newBuilder()
            .readTimeout(15, TimeUnit.SECONDS)
            .cookieJar(session.cookieJar)
            .build()

        val payload = JSONObject().apply {
            put("phone", targetPhone)
            put("businessNo", "0008")
        }.toString()

        val req = attachCsrfHeaders(
            Request.Builder()
                .url("$SSO_ORIGIN/api/protected/sms/publicNoToken/sendSmsCode")
                .header("User-Agent", UA)
                .header("Accept", "application/json, text/plain, */*")
                .header("Origin", SSO_ORIGIN)
                .header("Referer", session.refererUrl)
                .post(payload.toRequestBody(JSON_MEDIA_TYPE)),
        ).build()

        return try {
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (resp.code == 401) {
                    return SmsSendResult.RequiresWebView("学校要求安全验证，已切换至官方认证页")
                }
                // 先解析 JSON 信封（限流时学校可能直接返回 HTTP 412 + 8000068 冷却秒数）
                val json = runCatching { JSONObject(raw) }.getOrNull()
                    ?: return SmsSendResult.RequiresWebView(
                        if (!resp.isSuccessful) "学校要求安全验证，已切换至官方认证页"
                        else "学校返回了需要网页处理的认证响应",
                    )
                val dataObj = json.optJSONObject("data")
                val errCode = extractEnvelopeErrorCode(json)

                when {
                    resp.isSuccessful && jsonCodeEquals(json, 200) && (dataObj == null || dataObj.optBoolean("result", true)) -> {
                        val interval = dataObj?.optInt("sendInterval", 120)
                            ?.takeIf { it in 10..600 }
                            ?: 120
                        val display = session.maskedPhone.ifBlank { maskPhoneFallback(targetPhone) }
                        SmsSendResult.Sent(cooldownSeconds = interval, displayPhone = display)
                    }
                    errCode == 8000068 -> {
                        val remaining = extractRemainingCooldownSeconds(json).coerceIn(1, 300)
                        val msg = if (remaining > 0) {
                            "发送过于频繁，请 $remaining 秒后重试"
                        } else {
                            "验证码发送过于频繁，请稍后重试"
                        }
                        SmsSendResult.RateLimited(remainingSeconds = remaining, message = msg)
                    }
                    errCode == 1320010 -> {
                        SmsSendResult.Error("该账号未绑定手机号，请改用官方认证页登录")
                    }
                    errCode == 1320012 -> {
                        SmsSendResult.Error("学校短信服务暂时异常，请稍后重试")
                    }
                    errCode in setOf(13001016, 60008, 10000001) -> {
                        SmsSendResult.RequiresWebView("当前号码发送频率受限，已切换至官方认证页")
                    }
                    else -> {
                        SmsSendResult.RequiresWebView("无法直接下发短信验证码，已切换至官方认证页")
                    }
                }
            }
        } catch (_: Exception) {
            SmsSendResult.RequiresWebView("直发短信请求未完成，已切换至官方认证页")
        }
    }

    /**
     * 方案二提交短信验证码并换取考勤免登 Token：
     * 1. 先携 Csrf 头调用 checkTokenResult 校验验证码，精准反馈 1320009 错码；
     * 2. 通过后先 GET /login 尝试直接 302 换票并刷新最新 flowkey；
     * 3. 依次用手机号与学号提交 smsLogin 表单（附带 trustDevice）换取 Token；
     * 4. 若仍未拿到票据，自动返回 RequiresWebView 无缝衔接官方认证页。
     */
    fun verifyNativeSmsCode(
        session: NativeSmsSession,
        smsCode: String,
        phoneInput: String = "",
        trustDevice: Boolean = true,
    ): SmsVerifyResult {
        val code = smsCode.trim()
        if (code.length < 4) {
            return SmsVerifyResult.WrongCode("请输入完整的短信验证码")
        }
        val targetPhone = phoneInput.trim().ifBlank { session.phoneNumber }

        val client = AttnClient.sharedBaseHttpClient.newBuilder()
            .followRedirects(true)
            .followSslRedirects(true)
            .readTimeout(20, TimeUnit.SECONDS)
            .cookieJar(session.cookieJar)
            .build()

        // 第 1 步：若已知真实手机号，先调 checkTokenResult 验码，第一时间给出错码提示
        if (targetPhone.isNotBlank()) {
            val checkPayload = JSONObject().apply {
                put("phone", targetPhone)
                put("token", code)
                put("delete", false)
            }.toString()
            val checkReq = attachCsrfHeaders(
                Request.Builder()
                    .url("$SSO_ORIGIN/api/protected/sms/checkTokenResult")
                    .header("User-Agent", UA)
                    .header("Accept", "application/json, text/plain, */*")
                    .header("Origin", SSO_ORIGIN)
                    .header("Referer", session.refererUrl)
                    .post(checkPayload.toRequestBody(JSON_MEDIA_TYPE)),
            ).build()

            try {
                client.newCall(checkReq).execute().use { resp ->
                    val raw = resp.body?.string().orEmpty()
                    val json = runCatching { JSONObject(raw) }.getOrNull()
                    if (json != null) {
                        val errCode = extractEnvelopeErrorCode(json)
                        if (errCode == 1320009) {
                            return SmsVerifyResult.WrongCode("验证码不对或已过期，请重新输入")
                        }
                        if (errCode == 1320010) {
                            return SmsVerifyResult.RequiresWebView("该账号未绑定手机号，请通过官方认证页登录")
                        }
                        if (!resp.isSuccessful || !jsonCodeEquals(json, 200)) {
                            return SmsVerifyResult.RequiresWebView("校验未直接通过，已切换至官方认证页")
                        }
                    } else if (!resp.isSuccessful) {
                        return SmsVerifyResult.RequiresWebView("校验响应异常，已切换至官方认证页")
                    }
                }
            } catch (_: Exception) {
                return SmsVerifyResult.RequiresWebView("验证码校验超时，已切换至官方认证页")
            }
        }

        // 第 2 步：刷新登录页，若 CAS 已将当前会话标为已认证则直接 302 拿到 Token，否则更新最新 flowkey
        var activeFlowKey = session.execution
        try {
            val refreshReq = Request.Builder()
                .url(buildLoginUrl())
                .header("User-Agent", UA)
                .header("Accept", ACCEPT)
                .get()
                .build()
            client.newCall(refreshReq).execute().use { resp ->
                for (u in collectRedirectChain(resp)) {
                    val tok = extractToken(u)
                    if (tok != null) {
                        return SmsVerifyResult.Success(tok, exportSsoCookies(session.cookieJar))
                    }
                }
                val refreshedHtml = resp.body?.string().orEmpty()
                val newKey = parseFieldOrNull(refreshedHtml, "login-page-flowkey").orEmpty()
                if (newKey.isNotEmpty()) {
                    activeFlowKey = newKey
                }
            }
        } catch (_: Exception) {
            // 刷新失败时继续使用原 flowkey 尝试提交表单
        }

        // 第 3 步：依次用手机号与学号提交 smsLogin 表单换票
        val candidateUsers = listOf(targetPhone, session.username)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        val submitTarget = buildLoginUrl()

        for (candidateUser in candidateUsers) {
            val formBuilder = FormBody.Builder()
                .add("type", "smsLogin")
                .add("_eventId", "submit")
                .add("geolocation", "")
                .add("execution", activeFlowKey)
                .add("username", candidateUser)
                .add("password", code)
                .add("captcha_code", "")
                .add("trustDevice", trustDevice.toString())
            if (session.croypto.isNotEmpty()) {
                formBuilder.add("croypto", session.croypto)
            }

            val postReq = Request.Builder()
                .url(submitTarget)
                .header("User-Agent", UA)
                .header("Accept", ACCEPT)
                .header("Origin", SSO_ORIGIN)
                .header("Referer", submitTarget)
                .post(formBuilder.build())
                .build()

            try {
                val (redirects, html) = client.newCall(postReq).execute().use { resp ->
                    collectRedirectChain(resp) to resp.body?.string().orEmpty()
                }
                for (u in redirects) {
                    val tok = extractToken(u)
                    if (tok != null) {
                        return SmsVerifyResult.Success(tok, exportSsoCookies(session.cookieJar))
                    }
                }
                val errCode = parseFieldOrNull(html, "login-error-code").orEmpty()
                if (errCode == "1320009") {
                    return SmsVerifyResult.WrongCode("验证码不对或已过期，请重新输入")
                }
                val updatedKey = parseFieldOrNull(html, "login-page-flowkey").orEmpty()
                if (updatedKey.isNotEmpty()) {
                    activeFlowKey = updatedKey
                }
            } catch (_: Exception) {
                // 尝试下一个候选用名或回退官方认证页
            }
        }

        return SmsVerifyResult.RequiresWebView("请通过学校官方认证页完成本次验证")
    }

    /**
     * 将 WebView CookieManager 导出的 `k1=v1; k2=v2` Cookie 字符串解析为加密存储结构（有效期默认 15 天）。
     */
    fun parseWebViewCookieString(rawCookieHeader: String?): List<PersistedSsoCookie> {
        if (rawCookieHeader.isNullOrBlank()) return emptyList()
        val expiresAt = System.currentTimeMillis() + 15L * 24L * 60L * 60L * 1000L
        return rawCookieHeader.split(';')
            .mapNotNull { segment ->
                val idx = segment.indexOf('=')
                if (idx <= 0) return@mapNotNull null
                val name = segment.substring(0, idx).trim()
                val value = segment.substring(idx + 1).trim()
                if (name.isEmpty() || value.isEmpty()) return@mapNotNull null
                PersistedSsoCookie(
                    name = name,
                    value = value,
                    domain = SSO_HOST,
                    path = "/",
                    expiresAt = expiresAt,
                    secure = true,
                    httpOnly = false,
                )
            }
    }

    private fun lookupBoundPhone(client: okhttp3.OkHttpClient, userId: String): Pair<String, String>? {
        return try {
            val encoded = URLEncoder.encode(userId.trim(), Charsets.UTF_8.name())
            val req = attachCsrfHeaders(
                Request.Builder()
                    .url("$SSO_ORIGIN/sso-extend/protected/api/aggregate/sms/publicNoToken/findTelByUserId/$encoded")
                    .header("User-Agent", UA)
                    .header("Accept", "application/json, text/plain, */*")
                    .get(),
            ).build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val json = JSONObject(resp.body?.string().orEmpty())
                if (json.optInt("code", -1) != 200) return null
                val data = json.optJSONObject("data") ?: return null
                val tel = data.optString("tel", "").trim()
                val maskTel = data.optString("maskTel", "").trim()
                if (tel.isBlank() && maskTel.isBlank()) null else (tel to maskTel)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun maskPhoneFallback(phone: String): String {
        val digits = phone.trim()
        return if (digits.length == 11) {
            "${digits.substring(0, 3)}****${digits.substring(7)}"
        } else {
            digits
        }
    }

    /** 仅当服务端显式渲染 #sso-second=true 或 #second-auth-tip 非空时判定为二次短信认证页。 */
    private fun isSecondAuthPage(html: String): Boolean {
        val flag = parseFieldOrNull(html, "sso-second").orEmpty().trim()
        val tip = parseFieldOrNull(html, "second-auth-tip").orEmpty().trim()
        return flag.equals("true", ignoreCase = true) || tip.isNotEmpty()
    }

    private fun hasCaptchaChallenge(html: String): Boolean {
        return !parseFieldOrNull(html, "captcha-url").isNullOrEmpty() ||
            !parseFieldOrNull(html, "netEaseCaptchaId").isNullOrEmpty()
    }

    private fun detectInteractiveChallenge(html: String): InteractiveAuthRequiredException? {
        if (hasCaptchaChallenge(html)) {
            return InteractiveAuthRequiredException(
                message = "学校要求图形或滑块验证，请在应用内完成认证。",
                reason = InteractiveAuthRequiredException.Reason.CAPTCHA,
            )
        }
        val loginType = parseFieldOrNull(html, "current-login-type").orEmpty()
        val maskedPhone = maskPhoneFallback(parseFieldOrNull(html, "phone-number").orEmpty())
        if (loginType == "smsLogin" || isSecondAuthPage(html)) {
            return InteractiveAuthRequiredException(
                message = "学校要求短信验证，请在应用内完成认证。",
                reason = InteractiveAuthRequiredException.Reason.SMS_OR_MFA,
                maskedPhone = maskedPhone,
            )
        }
        val errCode = parseFieldOrNull(html, "login-error-code").orEmpty()
        val errMsg = parseFieldOrNull(html, "login-error-msg").orEmpty()
        val combined = "$errCode $errMsg"
        return when {
            errCode in setOf("1320007", "1320010") || CAPTCHA_REGEX.containsMatchIn(combined) ->
                InteractiveAuthRequiredException(
                    message = "学校要求验证码认证，请在应用内完成验证。",
                    reason = InteractiveAuthRequiredException.Reason.CAPTCHA,
                    maskedPhone = maskedPhone,
                )
            errCode in setOf("1030078", "1030099") ->
                InteractiveAuthRequiredException(
                    message = "学校要求选择登录身份，请在应用内完成认证。",
                    reason = InteractiveAuthRequiredException.Reason.IDENTITY_SELECT,
                )
            errCode in setOf("1030028", "1330001") ->
                InteractiveAuthRequiredException(
                    message = "当前登录触发学校风控验证，请在应用内完成认证。",
                    reason = InteractiveAuthRequiredException.Reason.RISK_CONTROL,
                    maskedPhone = maskedPhone,
                )
            else -> null
        }
    }

    private fun toOkHttpCookies(list: List<PersistedSsoCookie>): List<Cookie> {
        val now = System.currentTimeMillis()
        return list.mapNotNull { item ->
            if (item.expiresAt <= now) return@mapNotNull null
            runCatching {
                Cookie.Builder()
                    .name(item.name)
                    .value(item.value)
                    .domain(item.domain)
                    .path(item.path.ifBlank { "/" })
                    .expiresAt(item.expiresAt)
                    .apply {
                        if (item.secure) secure()
                        if (item.httpOnly) httpOnly()
                    }
                    .build()
            }.getOrNull()
        }
    }

    private fun exportSsoCookies(cookieJar: SessionCookieJar): List<PersistedSsoCookie> {
        return cookieJar.snapshotForDomain("fzu.edu.cn").map { c ->
            PersistedSsoCookie(
                name = c.name,
                value = c.value,
                domain = c.domain,
                path = c.path,
                expiresAt = c.expiresAt,
                secure = c.secure,
                httpOnly = c.httpOnly,
            )
        }
    }

    private fun collectRedirectChain(finalResponse: Response): List<HttpUrl> {
        val urls = ArrayDeque<HttpUrl>()
        var current: Response? = finalResponse
        while (current != null) {
            urls.addFirst(current.request.url)
            current = current.priorResponse
        }
        return urls.toList()
    }

    /**
     * 仅信任学校官方域名，从回调或重定向 URL 中提取首个非空 token 参数。
     */
    internal fun extractToken(url: HttpUrl): String? {
        if (url.host !in ALLOWED_TOKEN_HOSTS) return null
        val token = url.queryParameter("token")
        return token?.takeIf { it.isNotEmpty() }
    }

    /**
     * 将学校登录失败代码或提示归类为固定安全文案，绝不回显原始 HTML 页面。
     */
    internal fun loginFailureHint(html: String): String {
        if (!parseFieldOrNull(html, "captcha-url").isNullOrEmpty()) {
            return "学校要求验证码，请先在官方 App 完成验证。"
        }
        var text = ""
        for (field in listOf("login-error-msg", "login-error-code")) {
            val parsed = parseFieldOrNull(html, field).orEmpty()
            if (parsed.isNotEmpty()) {
                text = parsed
                break
            }
        }
        if (text.isEmpty()) {
            if (parseFieldOrNull(html, "current-login-type") == "smsLogin") {
                return "学校返回短信登录方式，尚未完成认证；请在官方网页本人登录后更新免登凭证。"
            }
            return "未获取到登录凭证，当前登录流程可能与当前版本不兼容。"
        }
        return when {
            text in setOf("1030027", "1030031", "1410041", "1410040") ->
                "学校拒绝了账号认证，请核实统一身份认证平台当前账号密码。"
            text in setOf("1030028", "1330001") ->
                "学校提示账号受限或存在风险，请先在官方 App 或网页处理。"
            text in setOf("1320007", "1320010") ->
                "学校要求验证码，请先在官方 App 或网页完成验证。"
            text in setOf("1030078", "1030099") ->
                "学校要求选择登录身份，请先在官方网页完成身份选择。"
            LOCKED_REGEX.containsMatchIn(text) ->
                "学校提示账号受限或尝试过于频繁，请先在官方 App 处理。"
            CAPTCHA_REGEX.containsMatchIn(text) ->
                "学校要求或拒绝了验证码，请先在官方 App 完成验证。"
            CREDENTIALS_REGEX.containsMatchIn(text) ->
                "学校拒绝了账号认证，请核实智汇福大当前账号密码。"
            else ->
                "学校登录页返回了错误信息，请先在官方 App 检查账号状态。"
        }
    }

    /**
     * 轻量级 HTML 字段提取器（不引入外部 HTML 解析库），读取指定 id 元素的 value 或文本。
     */
    internal fun requireField(html: String, elemId: String): String {
        return parseFieldOrNull(html, elemId)
            ?: throw RuntimeException("登录页缺少元素 #$elemId，页面结构可能已变化")
    }

    internal fun parseFieldOrNull(html: String, elemId: String): String? {
        for (match in HTML_TAG_REGEX.findAll(html)) {
            val tagName = match.groupValues[1]
            val attrs = match.groupValues[2]
            val selfClosing = match.groupValues[3] == "/"
            val idValue = extractAttr(attrs, "id") ?: continue
            if (idValue != elemId) continue

            if (tagName.equals("input", ignoreCase = true)) {
                val rawValue = extractAttr(attrs, "value") ?: ""
                return unescapeHtml(rawValue).trim()
            }
            if (selfClosing) {
                return ""
            }

            val contentStart = match.range.last + 1
            val contentEnd = findClosingTagIndex(html, tagName, contentStart)
            val innerHtml = html.substring(contentStart, contentEnd)
            val plainText = HTML_TAG_STRIP_REGEX.replace(innerHtml, "")
            return unescapeHtml(plainText).trim()
        }
        return null
    }

    private fun extractAttr(attrs: String, attrName: String): String? {
        val pattern = Regex(
            """(?:^|\s)${Regex.escape(attrName)}\s*=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'=<>`]+))""",
            RegexOption.IGNORE_CASE,
        )
        val m = pattern.find(attrs) ?: return null
        return m.groups[1]?.value ?: m.groups[2]?.value ?: m.groups[3]?.value
    }

    private fun findClosingTagIndex(html: String, tagName: String, startIndex: Int): Int {
        val escaped = Regex.escape(tagName)
        val tagPattern = Regex(
            """<(/?)$escaped\b((?:[^>"']|"[^"]*"|'[^']*')*?)(/?)>""",
            RegexOption.IGNORE_CASE,
        )
        var depth = 1
        for (m in tagPattern.findAll(html, startIndex)) {
            val isClosing = m.groupValues[1] == "/"
            val isSelfClosing = m.groupValues[3] == "/"
            if (isClosing) {
                depth--
                if (depth == 0) {
                    return m.range.first
                }
            } else if (!isSelfClosing) {
                depth++
            }
        }
        return html.length
    }

    private fun unescapeHtml(text: String): String {
        if ('&' !in text) return text
        return HTML_ENTITY_REGEX.replace(text) { m ->
            val entity = m.groupValues[1]
            when {
                entity == "amp" -> "&"
                entity == "lt" -> "<"
                entity == "gt" -> ">"
                entity == "quot" -> "\""
                entity == "apos" -> "'"
                entity == "nbsp" -> " "
                entity.startsWith("#x", ignoreCase = true) -> {
                    val code = entity.substring(2).toIntOrNull(16)
                    if (code != null && Character.isValidCodePoint(code)) {
                        String(Character.toChars(code))
                    } else {
                        m.value
                    }
                }
                entity.startsWith("#") -> {
                    val code = entity.substring(1).toIntOrNull(10)
                    if (code != null && Character.isValidCodePoint(code)) {
                        String(Character.toChars(code))
                    } else {
                        m.value
                    }
                }
                else -> m.value
            }
        }
    }
}
