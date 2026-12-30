package cn.fzu.rollcall.network

import cn.fzu.rollcall.crypto.AesCrypto
import cn.fzu.rollcall.data.AppConfig
import cn.fzu.rollcall.model.AccountConfig
import cn.fzu.rollcall.model.TodayStatus
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.net.Inet4Address
import java.net.InetAddress
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * 登录态失效异常；允许上层编排在配置了学号密码时静默重登一次。
 */
class AuthenticationError(message: String) : RuntimeException(message)

/**
 * 智汇福大晚点名学校接口客户端（封装 init / currentTimestamp / check / clockIn）。
 *
 * 安全约束：禁止在日志中输出 token、密码、完整响应正文或 URL 查询参数。
 */
class AttnClient(
    private val token: String,
    customHttpClient: OkHttpClient? = null,
) {

    companion object {
        const val BASE_URL = "https://yzsxg.fzu.edu.cn"
        const val API_PREFIX = "/livecloud/project/fzu/attn"
        const val UA =
            "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120 Mobile Safari/537.36"

        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val HTML_LOGIN_ERROR_REGEX =
            Regex("""java\.lang\.RuntimeException:\s*请先登录[!！]?""")
        private val AUTH_MESSAGE_REGEX = Regex(
            """未登录|请.*登录|登录.*(失效|过期)|(?:token|令牌|凭证).*(失效|过期|无效)|unauthenticated|login required""",
            RegexOption.IGNORE_CASE,
        )

        /** 优先返回 IPv4 地址（避免校园网/代理环境下 sso.fzu.edu.cn 不可达 IPv6 导致握手超时或断开）。 */
        private val ipv4FirstDns = object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                val all = Dns.SYSTEM.lookup(hostname)
                val v4 = all.filterIsInstance<Inet4Address>()
                return if (v4.isEmpty()) all else v4 + all.filter { it !is Inet4Address }
            }
        }

        /** 进程共享基础 OkHttpClient：复用连接池、Dispatcher 与 TLS 会话，子客户端通过 newBuilder 独立 CookieJar。 */
        internal val sharedBaseHttpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .dns(ipv4FirstDns)
                .connectTimeout(12, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .writeTimeout(15, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .build()
        }

        private fun createDefaultHttpClient(): OkHttpClient {
            return sharedBaseHttpClient.newBuilder()
                .cookieJar(SessionCookieJar())
                .build()
        }
    }

    private val httpClient: OkHttpClient = customHttpClient ?: createDefaultHttpClient()

    private fun newRequestBuilder(url: String): Request.Builder {
        return Request.Builder()
            .url(url)
            .header("User-Agent", UA)
            .header("token", token)
    }

    /**
     * 统一校验 HTTP 状态码、认证失效响应（含 HTML 500 异常页）及业务 JSON 协议字段。
     */
    private fun responseData(response: Response, endpoint: String): Any? {
        val statusCode = response.code
        if (statusCode == 401 || statusCode == 403) {
            throw AuthenticationError("登录凭证无效或已过期。")
        }

        val rawBody = response.body?.string().orEmpty()
        val parsed = parseJsonStrict(rawBody)
        val invalidJson = !parsed.valid
        val bodyObj = parsed.value as? JSONObject

        // 学校会把登录失效作为 HTML 500 异常页返回，仅识别固定异常字样
        if (invalidJson && statusCode >= 400 && HTML_LOGIN_ERROR_REGEX.containsMatchIn(rawBody)) {
            throw AuthenticationError("登录凭证无效或已过期。")
        }

        if (bodyObj != null) {
            val message = bodyObj.optNonNullString("msg").takeUnless { it.isNullOrEmpty() }
                ?: bodyObj.optNonNullString("message").orEmpty()
            val codeStr = bodyObj.optNonNullString("code")
            if (codeStr == "401" || codeStr == "403" || AUTH_MESSAGE_REGEX.containsMatchIn(message)) {
                throw AuthenticationError("登录凭证无效或已过期。")
            }
        }

        if (!response.isSuccessful) {
            throw RuntimeException("学校接口返回 HTTP $statusCode。")
        }
        if (invalidJson) {
            throw RuntimeException("$endpoint 未返回 JSON，学校接口可能已变化。")
        }
        if (bodyObj == null) {
            throw RuntimeException("$endpoint 返回格式不正确。")
        }

        val isSuccess = bodyObj.opt("success") as? Boolean == true
        val codeVal = bodyObj.opt("code")
        val isCodeOne = (codeVal is Int && codeVal == 1) || (codeVal is Long && codeVal == 1L)
        if (!isSuccess || !isCodeOne) {
            throw RuntimeException("$endpoint 被服务器拒绝，请在 App 核实或检查接口是否变化。")
        }

        return jsonValueToKotlin(bodyObj.opt("data"))
    }

    /**
     * 加密 GET 请求通用入口（返回原始 data，可能为 Map、List 或 null）。
     */
    private fun encGetRaw(path: String, payload: Map<String, Any?>): Any? {
        val compactJson = toCompactJson(payload)
        val encrypted = AesCrypto.encryptCbc(compactJson)
        // 按服务端约定对 AES 密文执行两次百分号 URL 编码
        val param = percentEncode(percentEncode(encrypted))
        val url = "$BASE_URL$API_PREFIX/$path?param=$param"
        val request = newRequestBuilder(url).get().build()
        return httpClient.newCall(request).execute().use { response ->
            responseData(response, path)
        }
    }

    /**
     * 加密 GET 请求封装（用于期望返回对象字典的接口）。
     */
    internal fun encGet(path: String, payload: Map<String, Any?>): Map<String, Any?>? {
        @Suppress("UNCHECKED_CAST")
        return encGetRaw(path, payload) as? Map<String, Any?>
    }

    /**
     * 查询今日晚点名计划、校区范围与当前状态（POST 明文空 JSON）。
     */
    fun init(): Map<String, Any?> {
        val url = "$BASE_URL$API_PREFIX/init.action"
        val body = "{}".toRequestBody(JSON_MEDIA_TYPE)
        val request = newRequestBuilder(url).post(body).build()
        val data = httpClient.newCall(request).execute().use { response ->
            responseData(response, "init.action")
        }
        if (data == null) return emptyMap()
        @Suppress("UNCHECKED_CAST")
        return data as? Map<String, Any?>
            ?: throw RuntimeException("今日状态返回格式不正确。")
    }

    /**
     * 获取服务端毫秒级时间戳（用于校准计划时间窗），请求异常时返回 null。
     */
    fun serverTime(): Long? {
        return try {
            val url = "$BASE_URL$API_PREFIX/currentTimestamp.action"
            val request = newRequestBuilder(url).get().build()
            val data = httpClient.newCall(request).execute().use { response ->
                responseData(response, "currentTimestamp.action")
            } as? Map<*, *>
            val ts = data?.get("timestamp")
            (ts as? Number)?.toLong() ?: (ts as? String)?.toLongOrNull()
        } catch (_: Exception) {
            null
        }
    }

    /**
     * 校验指定 GCJ-02 坐标是否落在学校返回的签到多边形范围内。
     */
    fun check(
        longitude: Double,
        latitude: Double,
        schoolPositionJson: String,
    ): List<Map<String, Any?>> {
        val payload = linkedMapOf<String, Any?>(
            "mapType" to "amap",
            "longitude" to longitude,
            "latitude" to latitude,
            "range" to schoolPositionJson,
        )
        val data = encGetRaw("check.action", payload)
        val rawList = data as? List<*> ?: return emptyList()
        @Suppress("UNCHECKED_CAST")
        return rawList.mapNotNull { it as? Map<String, Any?> }
    }

    /**
     * 提交晚点名签到请求。
     */
    fun clockIn(
        campusId: String?,
        longitude: Double,
        latitude: Double,
        startTime: String,
        endTime: String,
        actualLocation: String,
        collUnit: Any?,
        way: Any?,
        isLate: Boolean,
    ): Map<String, Any?> {
        val payload = linkedMapOf<String, Any?>(
            "campus" to (campusId?.takeIf { it.isNotEmpty() } ?: ""),
            "lon" to longitude,
            "lat" to latitude,
            "startTime" to startTime,
            "endTime" to endTime,
            "actualLocation" to actualLocation,
            "caIsNo" to "0",
            "collUnit" to collUnit,
            "way" to way,
            "isLate" to if (isLate) 1 else 0,
        )
        return encGet("clockIn.action", payload) ?: emptyMap()
    }

    // ============ 内部 JSON 与编码辅助（仅用 org.json + JDK 标准库） ============

    private data class ParsedJson(val valid: Boolean, val value: Any?)

    private fun parseJsonStrict(raw: String): ParsedJson {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ParsedJson(false, null)
        return try {
            val value: Any? = when {
                trimmed.startsWith("{") -> JSONObject(trimmed)
                trimmed.startsWith("[") -> JSONArray(trimmed)
                // 利用 JSONArray 严格校验单个标量值，避免 JSONTokener 将普通文本解析成无引号字符串
                else -> JSONArray("[$trimmed]").get(0)
            }
            ParsedJson(true, value)
        } catch (_: JSONException) {
            ParsedJson(false, null)
        }
    }

    private fun JSONObject.optNonNullString(key: String): String? {
        if (!has(key) || isNull(key)) return null
        return opt(key)?.toString()
    }

    private fun jsonValueToKotlin(value: Any?): Any? = when (value) {
        null, JSONObject.NULL -> null
        is JSONObject -> {
            val map = LinkedHashMap<String, Any?>(value.length())
            val keys = value.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                map[key] = jsonValueToKotlin(value.opt(key))
            }
            map
        }
        is JSONArray -> {
            val list = ArrayList<Any?>(value.length())
            for (i in 0 until value.length()) {
                list.add(jsonValueToKotlin(value.opt(i)))
            }
            list
        }
        else -> value
    }

    private fun toCompactJson(value: Any?): String {
        val sb = StringBuilder()
        appendCompactJson(sb, value)
        return sb.toString()
    }

    private fun appendCompactJson(sb: StringBuilder, value: Any?) {
        when (value) {
            null, JSONObject.NULL -> sb.append("null")
            is Boolean -> sb.append(if (value) "true" else "false")
            is Byte, is Short, is Int, is Long -> sb.append(value.toString())
            is Float -> {
                require(value.isFinite()) { "JSON 不支持非有限浮点数" }
                sb.append(value.toString())
            }
            is Double -> {
                require(value.isFinite()) { "JSON 不支持非有限浮点数" }
                sb.append(value.toString())
            }
            is Number -> sb.append(value.toString())
            is String -> appendEscapedJsonString(sb, value)
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, v) in value) {
                    if (!first) sb.append(',')
                    first = false
                    appendEscapedJsonString(sb, k?.toString() ?: "null")
                    sb.append(':')
                    appendCompactJson(sb, v)
                }
                sb.append('}')
            }
            is Iterable<*> -> {
                sb.append('[')
                var first = true
                for (item in value) {
                    if (!first) sb.append(',')
                    first = false
                    appendCompactJson(sb, item)
                }
                sb.append(']')
            }
            is Array<*> -> {
                sb.append('[')
                for (i in value.indices) {
                    if (i > 0) sb.append(',')
                    appendCompactJson(sb, value[i])
                }
                sb.append(']')
            }
            is JSONObject -> appendCompactJson(sb, jsonValueToKotlin(value))
            is JSONArray -> appendCompactJson(sb, jsonValueToKotlin(value))
            else -> appendEscapedJsonString(sb, value.toString())
        }
    }

    private fun appendEscapedJsonString(sb: StringBuilder, text: String) {
        sb.append('"')
        for (ch in text) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        sb.append(String.format("\\u%04x", ch.code))
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        sb.append('"')
    }

    /**
     * 严格 RFC 3986 风格 UTF-8 百分号编码（空格编码为 %20，不保留特殊符号）。
     */
    private fun percentEncode(value: String): String {
        return URLEncoder.encode(value, Charsets.UTF_8.name())
            .replace("+", "%20")
            .replace("*", "%2A")
            .replace("%7E", "~")
    }
}

/**
 * 进程内存态 CookieJar：支持预载加密持久化的信任设备 Cookie，并在认证完成后导出快照。
 */
internal class SessionCookieJar(
    initialCookies: List<Cookie> = emptyList(),
) : CookieJar {
    private val store = mutableListOf<Cookie>().apply {
        val now = System.currentTimeMillis()
        addAll(initialCookies.filter { it.expiresAt > now })
    }

    @Synchronized
    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        for (cookie in cookies) {
            store.removeAll {
                it.name == cookie.name && it.domain == cookie.domain && it.path == cookie.path
            }
            if (cookie.expiresAt > System.currentTimeMillis()) {
                store.add(cookie)
            }
        }
    }

    @Synchronized
    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val now = System.currentTimeMillis()
        store.removeAll { it.expiresAt <= now }
        return store.filter { it.matches(url) }
    }

    @Synchronized
    fun snapshotForDomain(domainSuffix: String): List<Cookie> {
        val now = System.currentTimeMillis()
        store.removeAll { it.expiresAt <= now }
        return store.filter { it.domain.endsWith(domainSuffix, ignoreCase = true) }
    }
}

// ============ 晚点名状态查询与提交业务编排入口 ============

/** 学校返回未知状态、非校内签到或计划时间格式异常，需由用户手动核实。 */
class NeedManualCheckException(message: String) : RuntimeException(message)

/** 当前无需签到或不在学校计划时间窗口内，本次跳过。 */
class CheckinSkippedException(message: String) : RuntimeException(message)

/** 缺少必要计划字段或配置不完整导致签到失败。 */
class CheckinFailedException(message: String) : RuntimeException(message)

/** 学校已存在 SUCCESS / PROCESSING 记录，无需重复提交。 */
class CheckinAlreadyDoneException(
    val status: String?,
    message: String = "学校已有成功、处理中或无法识别的记录，未重复提交。",
) : RuntimeException(message)

private val ALLOWED_STATUS_VALUES = setOf("SUCCESS", "PROCESSING", "FAILED")
private val CLOCK_TIME_REGEX = Regex("""^(\d{1,2}):(\d{2})(?::(\d{2}))?$""")

private fun isTruthyPlanField(value: Any?): Boolean = when (value) {
    null -> false
    is Boolean -> value
    is Number -> value.toLong() != 0L
    else -> value.toString().isNotBlank()
}

private fun parseClockMinutes(value: Any?): Int {
    val raw = (value as? String)?.trim()
        ?: throw NeedManualCheckException("学校计划时间缺失或格式无效，未提交签到。")
    val match = CLOCK_TIME_REGEX.matchEntire(raw)
        ?: throw NeedManualCheckException("学校计划时间缺失或格式无效，未提交签到。")
    val hour = match.groupValues[1].toInt()
    val minute = match.groupValues[2].toInt()
    val second = match.groupValues[3].takeIf { it.isNotEmpty() }?.toInt()
    if (hour !in 0..23 || minute !in 0..59 || (second != null && second !in 0..59)) {
        throw NeedManualCheckException("学校计划时间超出有效范围，未提交签到。")
    }
    return hour * 60 + minute
}

/**
 * 查询今日晚点名任务与当前考勤状态，校验服务端返回结构是否完整且可安全判定。
 */
fun queryTodayTask(client: AttnClient): TodayStatus {
    val data = client.init()
    val rawUser = data["userData"]
    if (rawUser != null && rawUser !is Map<*, *>) {
        throw NeedManualCheckException("用户信息 userData 格式变化，无法安全判断是否需要提交。")
    }
    val userData = rawUser as? Map<*, *>

    val rawStatus = data["statusData"]
    if (rawStatus != null && rawStatus !is Map<*, *>) {
        throw NeedManualCheckException("签到状态 statusData 格式变化，无法安全判断是否需要提交。")
    }
    val statusMap = rawStatus as? Map<*, *>
    val rawStateValue = statusMap?.get("status")
    var state: String? = when (rawStateValue) {
        null -> null
        is String -> rawStateValue.takeIf { it.isNotEmpty() }
        else -> throw NeedManualCheckException("学校返回了未知签到状态，请在 App 核实，未自动提交。")
    }
    if (state != null && state !in ALLOWED_STATUS_VALUES) {
        throw NeedManualCheckException("学校返回了未知签到状态，请在 App 核实，未自动提交。")
    }

    // 兼容学校在不同版本里通过 userData.FState 返回 "SUCCESS" / "已签到"
    val fState = userData?.get("FState")?.toString()?.trim().orEmpty()
    if (state == null && (fState == "SUCCESS" || fState == "已签到")) {
        state = "SUCCESS"
    }

    val schoolData = data["schoolData"] as? List<*>
    val way = userData?.get("FWay")?.toString()
    val hasPlanId = userData != null && isTruthyPlanField(userData["FPlanID"])
    val skipReason = when {
        state in setOf("SUCCESS", "PROCESSING") -> ""
        userData == null -> "今日暂无晚点名计划"
        way == "3" -> "今晚无需签到"
        !hasPlanId || schoolData.isNullOrEmpty() -> "今日暂无晚点名计划"
        else -> ""
    }
    val needCheckin = skipReason.isEmpty() && state !in setOf("SUCCESS", "PROCESSING")
    return TodayStatus(
        needCheckin = needCheckin,
        state = state,
        skipReason = skipReason,
        initData = data,
    )
}

/**
 * 执行完整签到链路：校验计划与时间窗 → 调用 check.action 验证坐标落入校区多边形 → 提交 clockIn.action。
 */
fun doCheckin(
    client: AttnClient,
    cfg: AccountConfig,
    initData: Map<String, Any?>,
    longitude: Double,
    latitude: Double,
): Boolean {
    val userData = initData["userData"] as? Map<*, *>
        ?: throw CheckinFailedException("缺少用户或计划数据，未提交签到。")
    val paramsData = initData["paramsData"] as? Map<*, *>
        ?: throw CheckinFailedException("缺少用户或计划数据，未提交签到。")
    val schoolDataList = initData["schoolData"] as? List<*>
    if (schoolDataList.isNullOrEmpty()) {
        throw CheckinFailedException("学校未返回签到范围，无法确认今日计划，未执行签到。")
    }
    if (userData["FWay"]?.toString() != "1") {
        throw NeedManualCheckException("当前不属于校内签到方式，未自动提交；请在官方 App 核实。")
    }
    if (!isTruthyPlanField(userData["FPlanID"])) {
        throw CheckinFailedException("学校未返回今日签到计划，未提交签到。")
    }

    val rawStatus = initData["statusData"]
    if (rawStatus != null && rawStatus !is Map<*, *>) {
        throw NeedManualCheckException("签到状态格式变化，未提交签到。")
    }
    val statusValue = (rawStatus as? Map<*, *>)?.get("status")
    val statusText = when (statusValue) {
        null -> null
        is String -> statusValue
        else -> statusValue.toString()
    }
    if (statusText == "SUCCESS" || statusText == "PROCESSING") {
        throw CheckinAlreadyDoneException(statusText)
    }
    if (statusText != null && statusText != "" && statusText != "FAILED") {
        throw NeedManualCheckException("学校已有无法识别的签到状态，未重复提交。")
    }

    val startMinutes = parseClockMinutes(paramsData["FStartTime"])
    val endMinutes = parseClockMinutes(paramsData["FEndTime"])
    val lateRaw = paramsData["FLateTime"]?.takeIf { it is String && it.isNotBlank() }
        ?: paramsData["FEndTime"]
    val lateMinutes = parseClockMinutes(lateRaw)

    val now = AppConfig.beijingNow(client.serverTime())
    val currentMinutes = now.hour * 60 + now.minute
    if (startMinutes > endMinutes || currentMinutes !in startMinutes..endMinutes) {
        throw CheckinSkippedException("当前不在学校返回的计划时间内，未提交签到。")
    }

    // 1. 组装签到范围并做定位校验（schoolPosition = {range: [多边形...]}）
    val polygons = JSONArray()
    for (sd in schoolDataList) {
        val sdMap = sd as? Map<*, *> ?: continue
        val fPosition = sdMap["FPosition"] as? String ?: continue
        try {
            val posObj = JSONObject(fPosition)
            val rangeArray = posObj.optJSONArray("range") ?: continue
            for (i in 0 until rangeArray.length()) {
                polygons.put(rangeArray.get(i))
            }
        } catch (_: Exception) {
            // 跳过单条损坏的 FPosition JSON
        }
    }
    val schoolPositionJson = JSONObject().apply {
        put("range", polygons)
    }.toString()

    val matched = client.check(longitude, latitude, schoolPositionJson)
    if (matched.isEmpty()) {
        return false
    }

    // 2. 按学校计划迟到线判断
    val isLate = currentMinutes > lateMinutes

    // 3. 提交打卡
    val campusId = matched.firstOrNull()?.get("id")?.toString()?.takeIf { it.isNotEmpty() }
        ?: userData["FDefaultCampus"]?.toString()
    client.clockIn(
        campusId = campusId,
        longitude = longitude,
        latitude = latitude,
        startTime = (paramsData["FStartTime"] as? String)?.trim().orEmpty(),
        endTime = (paramsData["FEndTime"] as? String)?.trim().orEmpty(),
        actualLocation = cfg.actualLocation,
        collUnit = userData["FCollUnit"],
        way = userData["FWay"],
        isLate = isLate,
    )
    return true
}
