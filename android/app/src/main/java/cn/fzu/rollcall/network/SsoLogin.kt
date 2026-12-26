package cn.fzu.rollcall.network

import android.util.Log
import cn.fzu.rollcall.crypto.AesCrypto
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import okhttp3.Response
import java.util.concurrent.TimeUnit

/**
 * 福州大学统一身份认证 SSO（sso.fzu.edu.cn）自动登录客户端。
 *
 * 安全约束：绝不记录、落盘或回显账号、密码、token 或原始页面内容。
 */
object SsoLogin {

    private const val TAG = "SsoLogin"

    const val SSO_BASE = "https://sso.fzu.edu.cn/login"
    const val SERVICE =
        "https://yzsxg.fzu.edu.cn/livecloud/project/fzu/attn/oauth2/callback.action"
    const val UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
    private const val ACCEPT =
        "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"

    private val ALLOWED_TOKEN_HOSTS = setOf("sso.fzu.edu.cn", "yzsxg.fzu.edu.cn")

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
     */
    fun login(username: String, password: String): String {
        require(username.isNotBlank() && password.isNotBlank()) {
            "学号和密码不能为空。"
        }

        val cookieJar = SessionCookieJar()
        val getClient = AttnClient.sharedBaseHttpClient.newBuilder()
            .followRedirects(true)
            .followSslRedirects(true)
            .cookieJar(cookieJar)
            .build()
        val postClient = getClient.newBuilder()
            .readTimeout(20, TimeUnit.SECONDS)
            .build()

        // 1. 获取 SSO 登录页（提取 croypto + execution）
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

        val (refererUrl, loginHtml) = getClient.newCall(getRequest).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw RuntimeException("学校 SSO 登录页返回 HTTP ${resp.code}。")
            }
            resp.request.url.toString() to (resp.body?.string().orEmpty())
        }

        if (!parseFieldOrNull(loginHtml, "captcha-url").isNullOrEmpty()) {
            throw RuntimeException("学校要求验证码，请先在官方 App 或网页完成验证；未自动提交账号。")
        }
        val loginType = parseFieldOrNull(loginHtml, "current-login-type").orEmpty()
        if (loginType == "smsLogin") {
            throw RuntimeException("SSO 登录未完成：" + loginFailureHint(loginHtml))
        }

        val croypto = requireField(loginHtml, "login-croypto")
        val execution = requireField(loginHtml, "login-page-flowkey")

        // 2. AES-128-ECB 加密密码并提交表单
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
            .url(SSO_BASE)
            .header("User-Agent", UA)
            .header("Accept", ACCEPT)
            .header("Origin", "https://sso.fzu.edu.cn")
            .header("Referer", refererUrl)
            .post(formBody)
            .build()

        val (redirectUrls, finalUrl, postHtml) = postClient.newCall(postRequest).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw RuntimeException("学校 SSO 登录请求返回 HTTP ${resp.code}。")
            }
            val urls = collectRedirectChain(resp)
            val bodyText = resp.body?.string().orEmpty()
            Triple(urls, resp.request.url, bodyText)
        }

        // 3. 从重定向链（含最终 URL）中提取 token
        Log.d(TAG, "检查认证重定向结果")
        for (url in redirectUrls) {
            val token = extractToken(url)
            if (token != null) {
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
        throw RuntimeException("SSO 登录失败：" + loginFailureHint(postHtml))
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
