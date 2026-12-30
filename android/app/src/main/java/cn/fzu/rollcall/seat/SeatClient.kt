package cn.fzu.rollcall.seat

import cn.fzu.rollcall.data.AppConfig
import cn.fzu.rollcall.data.SecureStore
import cn.fzu.rollcall.model.AccountConfig
import cn.fzu.rollcall.network.AttnClient
import cn.fzu.rollcall.network.InteractiveAuthRequiredException
import cn.fzu.rollcall.network.SsoLogin
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/**
 * 福州大学旗山学习中心（aiot.fzu.edu.cn）座位预约与签核客户端。
 *
 * 核心特性：
 * - 通过 SsoLogin.loginForSeatIbs 与晚点名共享 sso.fzu.edu.cn 15 天短信信任态；
 * - 校外触发短信/风控时直接抛出 InteractiveAuthRequiredException，由应用内混合短信认证接管；
 * - 严格校验 /ibs/user/info 学号一致、4/5 楼空位身份映射、最多 3 条/时段重叠限制；
 * - 写入前持久化「按学号隔离」的待核实事务（OneShot），绝不自动重发写请求。
 */
class SeatClient(
    private val secureStore: SecureStore,
    private val seatStore: SeatStore,
) {

    private val httpClient = AttnClient.sharedBaseHttpClient.newBuilder()
        .protocols(listOf(Protocol.HTTP_1_1))
        .readTimeout(25, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    // 仅驻留进程内存的已查选快照（重启自动清空，绝不作为跨会话提交授权）
    private val selectedSeats = ConcurrentHashMap<String, String>()
    private val selectedBookings = ConcurrentHashMap<String, String>()
    private val selectedMakeups = ConcurrentHashMap<String, String>()
    private val tokenCache = ConcurrentHashMap<String, CachedIbsToken>()

    private data class CachedIbsToken(
        val credKey: Int,
        val token: String,
    )

    private class IbsSession(
        val token: String,
        private val caller: (String, JSONObject, String) -> JSONObject,
        private val rawCaller: (String, String, String) -> Pair<Int, String>,
    ) {
        fun call(path: String, payload: JSONObject = JSONObject()): JSONObject =
            caller(path, payload, token)

        fun rawPost(path: String, payload: String): Pair<Int, String> =
            rawCaller(path, payload, token)

        fun records(): List<JSONObject> {
            val out = ArrayList<JSONObject>()
            val seen = HashSet<String>()
            for (page in 1..20) {
                val res = call(
                    "/ibs/spaceAppoint/app/queryMyAppoint",
                    JSONObject()
                        .put("currentPage", page)
                        .put("pageSize", 50)
                        .put("auditStatus", "")
                        .put("spaceName", ""),
                )
                val arr = res.optJSONArray("dataList")
                    ?: throw SeatSafeException("学校预约记录格式变化，请在学校 App 核实。")
                for (i in 0 until arr.length()) {
                    val item = arr.getJSONObject(i)
                    val id = item.optString("id")
                    if (!SeatSafetyRules.validIdentifier(id) || !seen.add(id)) {
                        throw SeatSafeException("学校预约记录不完整或重复，请在学校 App 核实。")
                    }
                    out.add(item)
                }
                val total = res.optInt("total", Int.MAX_VALUE)
                if (arr.length() < 50 || total <= out.size) return out
            }
            throw SeatSafeException("预约记录过多，请在学校 App 核实。")
        }
    }

    private data class PreparedAction(
        val session: IbsSession,
        val record: JSONObject?,
        val path: String,
        val payload: String,
        val summary: String,
        val historyDetail: String,
        val matchId: String,
        val seatName: String = "",
        val floor: String = "",
        val date: String = "",
        val begin: String = "",
        val end: String = "",
    )

    fun invalidateToken(accountId: String) {
        tokenCache.remove(accountId)
    }

    /** 查询指定楼层（4F / 5F）在目标日期与时段的全部座位目录及实时空闲状态。 */
    fun listSeatCatalog(
        account: AccountConfig,
        date: String,
        begin: String,
        end: String,
        floor: Int,
    ): List<SeatInfo> {
        val floorStr = floor.toString()
        val session = connectVerified(account)
        val rows = queryFloorSeats(session, date, begin, end, floorStr)
        val out = ArrayList<SeatInfo>(rows.size)
        for (r in rows) {
            val available = (r.opt("spaceStatus") as Number).toLong() == 0L
            val seat = SeatInfo(
                id = r.optString("id"),
                name = r.optString("spaceName"),
                floor = r.optString("floor"),
                available = available,
            )
            out.add(seat)
            if (available) {
                selectedSeats[seatSelectionKey(account.id, date, begin, end, floorStr, seat.id)] = seat.name
            }
        }
        return out
    }

    /** 按本机预约优先级列表实时查找首个可用空位，返回唯一冻结座位供用户核对确认。 */
    fun resolvePriority(
        account: AccountConfig,
        date: String,
        begin: String,
        end: String,
    ): SeatInfo {
        val preferred = seatStore.listPriority()
        if (preferred.isEmpty()) {
            throw SeatSafeException("请先在「常座」中设置座位预约优先级。")
        }
        validateBookingDateTime(date, begin, end)
        val session = connectVerified(account)
        checkQuotaAndOverlap(session.records(), date, begin, end)

        val chosen = SeatSafetyRules.resolvePrioritySeat(preferred) { fl ->
            queryFloorSeats(session, date, begin, end, fl).map { r ->
                SeatInfo(
                    id = r.optString("id"),
                    name = r.optString("spaceName"),
                    floor = fl,
                    available = (r.opt("spaceStatus") as Number).toLong() == 0L,
                )
            }
        } ?: throw SeatSafeException("优先级中的座位当前都不可用，请换个时段或实时选座。")

        selectedSeats[seatSelectionKey(account.id, date, begin, end, chosen.floor, chosen.id)] = chosen.name
        return chosen.copy(available = true)
    }

    /** 查询当前账号全部可取消的未签到预约。 */
    fun listCancellable(account: AccountConfig): List<SeatBooking> {
        val session = connectVerified(account)
        val out = ArrayList<SeatBooking>()
        selectedBookings.keys.removeAll { it.startsWith("${account.id}|") }
        for (r in session.records()) {
            if (isCancellable(r)) {
                val b = toBooking(r)
                out.add(b)
                selectedBookings["${account.id}|${b.id}"] = recordSnapshot(r)
            }
        }
        out.sortWith(compareBy<SeatBooking> { it.date }.thenBy { it.beginTime })
        return out
    }

    /** 查询当前账号全部符合补签条件的已通过且已签到预约。 */
    fun listMakeupable(account: AccountConfig): List<SeatBooking> {
        val session = connectVerified(account)
        val out = ArrayList<SeatBooking>()
        selectedMakeups.keys.removeAll { it.startsWith("${account.id}|") }
        for (r in session.records()) {
            if (isMakeupEligible(r)) {
                val b = toBooking(r)
                out.add(b)
                selectedMakeups["${account.id}|${b.id}"] = makeupSnapshot(r)
            }
        }
        out.sortWith(compareByDescending<SeatBooking> { it.date }.thenByDescending { it.beginTime })
        return out
    }

    /** 只读查询当前时段可签到或可签退的唯一预约（若无匹配则返回 null，用于界面展示）。 */
    fun findCurrentSlotBooking(account: AccountConfig, signOut: Boolean): SeatBooking? {
        val session = connectVerified(account)
        val records = session.records()
        val matched = try {
            findCurrentBooking(records, signOut)
        } catch (_: SeatSafeException) {
            return null
        }
        if (!signOut && boolTrue(matched, "sign")) return null
        return toBooking(matched)
    }

    /** 只读预览：完整执行前置核验并生成确认摘要，不向学校提交任何写操作。 */
    fun preview(
        account: AccountConfig,
        action: SeatActionType,
        date: String = "",
        begin: String = "",
        end: String = "",
        floor: String = "",
        seatId: String = "",
        bookingId: String = "",
    ): SeatOperationResult {
        val prepared = prepareAction(account, action, date, begin, end, floor, seatId, bookingId)
        return SeatOperationResult(
            summary = prepared.summary,
            message = "${prepared.summary}\n这是只读预览，尚未提交。",
            historyDetail = prepared.historyDetail,
            confirmed = true,
        )
    }

    /**
     * 执行一次受保护的写操作（预约 / 签到 / 补签 / 签退 / 取消）：
     * - 校验当前学号无未解除的待核实锁定（补签允许同学号同预约手动重核一次）；
     * - 提交前再次实时核验时段/状态；
     * - 持久化待核实状态后单次 POST，只读复查最多 3 次确认结果，绝不自动重发。
     */
    fun execute(
        account: AccountConfig,
        accountDisplayLabel: String,
        action: SeatActionType,
        date: String = "",
        begin: String = "",
        end: String = "",
        floor: String = "",
        seatId: String = "",
        bookingId: String = "",
    ): SeatOperationResult = synchronized(EXEC_LOCK) {
        val studentId = account.username.trim()
        if (studentId.isEmpty()) {
            throw SeatSafeException("请先在账号管理中配置该账号的学号与密码。")
        }

        val existingPending = seatStore.getPending(studentId)
        if (existingPending != null) {
            val allowMakeupRetry = action == SeatActionType.MAKEUP &&
                existingPending.actionCode == SeatActionType.MAKEUP.historyCode &&
                existingPending.bookingId.isNotEmpty() &&
                existingPending.bookingId == bookingId
            if (!allowMakeupRetry) {
                throw SeatSafeException(
                    "该学号存在结果未确认的操作：${existingPending.summary}。请先在学校 App 核实后再解除。",
                )
            }
        }

        val prepared = prepareAction(account, action, date, begin, end, floor, seatId, bookingId)

        // 慢网络读完后再次核验边界条件，防止跨越时段结束产生无效待核实事务
        when (action) {
            SeatActionType.RESERVE -> validateBookingDateTime(date, begin, end)
            SeatActionType.MAKEUP -> {
                if (prepared.record == null || !isMakeupEligible(prepared.record)) {
                    throw SeatSafeException("预约状态已变化，不再符合补签条件，请重新查询。")
                }
            }
            SeatActionType.CANCEL -> {
                if (prepared.record == null || !isCancellable(prepared.record)) {
                    throw SeatSafeException("预约已过期或状态变化，请重新查询。")
                }
            }
            SeatActionType.SIGNIN, SeatActionType.SIGNOUT -> {
                val rec = prepared.record
                    ?: throw SeatSafeException("当前预约状态异常，请重新查询。")
                val fresh = findCurrentBooking(listOf(rec), action == SeatActionType.SIGNOUT)
                if (recordSnapshot(fresh) != recordSnapshot(rec)) {
                    throw SeatSafeException("当前预约已变化，请重新查询。")
                }
            }
        }

        val pendingEntry = SeatPendingEntry(
            studentId = studentId,
            accountLabel = accountDisplayLabel,
            actionCode = action.historyCode,
            summary = prepared.summary,
            bookingId = if (action == SeatActionType.MAKEUP) prepared.matchId else "",
            startedAt = System.currentTimeMillis(),
        )

        if (action == SeatActionType.MAKEUP) {
            seatStore.startPending(pendingEntry)
            var outcome = "unknown"
            try {
                val (httpCode, rawBody) = prepared.session.rawPost(prepared.path, prepared.payload)
                if (httpCode == 200) {
                    val json = JSONObject(rawBody)
                    outcome = SeatSafetyRules.classifyWriteCode(json.optString("code", ""))
                }
            } catch (_: Exception) {
                outcome = "unknown"
            }
            when (outcome) {
                "accepted" -> {
                    seatStore.clearPending(studentId)
                    runCatching { prepared.session.records() }
                    return@synchronized SeatOperationResult(
                        summary = prepared.summary,
                        message = "${prepared.summary}\n学校已受理补签请求，最终结果请以官方 App 为准。",
                        historyDetail = prepared.historyDetail,
                        confirmed = true,
                    )
                }
                "rejected" -> {
                    seatStore.clearPending(studentId)
                    throw SeatSafeException("学校拒绝了本次补签请求，请核实预约状态或学校规则。")
                }
                else -> {
                    throw SeatSafeException("补签结果未确认，请先在学校 App 核实。${prepared.summary}")
                }
            }
        }

        val confirmed = SeatSafetyRules.runOneShot(
            persist = { seatStore.startPending(pendingEntry) },
            send = { prepared.session.rawPost(prepared.path, prepared.payload) },
            confirm = { verifyConfirmed(prepared, action) },
            finish = { seatStore.clearPending(studentId) },
        )
        if (confirmed) {
            return@synchronized SeatOperationResult(
                summary = prepared.summary,
                message = "${prepared.summary}\n学校记录已确认。",
                historyDetail = prepared.historyDetail,
                confirmed = true,
            )
        }
        throw SeatSafeException("提交结果未确认，请先在学校 App 核实，切勿重复提交。${prepared.summary}")
    }

    // ==================== 内部认证与业务校验 ====================

    private fun connectVerified(account: AccountConfig): IbsSession {
        val username = account.username.trim()
        val password = account.password
        if (username.isEmpty() || password.isEmpty()) {
            throw SeatSafeException("请先在「设置 → 账号管理」填写该账号的学号与密码。")
        }

        val credKey = "$username|$password".hashCode()
        val cached = tokenCache[account.id]?.takeIf { it.credKey == credKey }?.token
        if (cached != null) {
            val session = IbsSession(cached, ::callIbsJson, ::rawPostIbs)
            val verified = runCatching { verifyUserIdentity(session, username) }.isSuccess
            if (verified) return session
            tokenCache.remove(account.id)
        }

        val freshToken = try {
            SsoLogin.loginForSeatIbs(
                username = username,
                password = password,
                persistedCookies = secureStore.loadSsoCookies(account.id),
                onCookiesUpdated = { cookies ->
                    if (cookies.isNotEmpty()) {
                        secureStore.saveSsoCookies(account.id, cookies)
                    }
                },
            )
        } catch (e: InteractiveAuthRequiredException) {
            throw e
        } catch (e: IOException) {
            throw SeatSafeException("无法连接学习中心服务器（aiot.fzu.edu.cn），请关闭代理/VPN 或切换校园网/流量后重试。")
        } catch (e: Exception) {
            val raw = e.message?.trim().orEmpty()
            val friendly = when {
                raw.contains("connection closed", ignoreCase = true) ||
                    raw.contains("EOF", ignoreCase = true) ||
                    raw.contains("handshake", ignoreCase = true) ->
                    "学习中心服务器（aiot.fzu.edu.cn）断开连接，请关闭代理/VPN 或切换校园网/流量后重试。"
                raw.isNotEmpty() -> raw
                else -> "学校认证失败，请检查学号密码或网络。"
            }
            throw SeatSafeException(friendly)
        }

        val session = IbsSession(freshToken, ::callIbsJson, ::rawPostIbs)
        verifyUserIdentity(session, username)
        tokenCache[account.id] = CachedIbsToken(credKey, freshToken)
        return session
    }

    private fun verifyUserIdentity(session: IbsSession, expectedUsername: String) {
        val resp = session.call("/ibs/user/info")
        val data = resp.optJSONObject("data")
        val user = data?.optJSONObject("user")
        if (user == null || expectedUsername != user.optString("campusNumber")) {
            throw SeatSafeException("登录账号与所选学号不一致，已停止操作。")
        }
    }

    private fun rawPostIbs(path: String, payload: String, token: String): Pair<Int, String> {
        val url = "$API_BASE$path"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", SsoLogin.UA)
            .header("Accept", "application/json")
            .header("token", token)
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        return try {
            httpClient.newCall(req).execute().use { resp ->
                resp.code to resp.body?.string().orEmpty()
            }
        } catch (_: SSLException) {
            throw SeatSafeException("学习中心服务器（aiot.fzu.edu.cn）断开连接，请关闭代理/VPN 或切换校园网/流量后重试。")
        } catch (_: Exception) {
            throw SeatSafeException("连接学习中心服务失败，请检查网络或关闭代理后重试。")
        }
    }

    private fun callIbsJson(path: String, data: JSONObject, token: String): JSONObject {
        val (code, raw) = rawPostIbs(path, data.toString(), token)
        if (code != 200) {
            throw SeatSafeException("学校服务未返回正常结果（HTTP $code），请检查网络或登录状态。")
        }
        val json = try {
            JSONObject(raw)
        } catch (_: Exception) {
            throw SeatSafeException("学校返回数据格式异常，请稍后重试。")
        }
        if (json.optString("code") != "0") {
            val serverMsg = json.optString("msg", "").ifBlank { json.optString("message", "") }.trim()
            val hint = if (serverMsg.isNotEmpty() && serverMsg.length <= 60) "（$serverMsg）" else ""
            throw SeatSafeException("学校未接受请求$hint，请在学校 App 核实状态。")
        }
        return json
    }

    private fun queryFloorSeats(
        session: IbsSession,
        date: String,
        begin: String,
        end: String,
        floor: String,
    ): List<JSONObject> {
        validateBookingDateTime(date, begin, end)
        if (floor != "4" && floor != "5") throw SeatSafeException("请选择有效楼层（4 楼或 5 楼）。")

        val q = JSONObject()
            .put("beginTime", "$date $begin")
            .put("endTime", "$date $end")
            .put("floorLike", floor)
            .put("parentId", JSONObject.NULL)
            .put("region", 1)
        val arr = session.call("/ibs/spaceAppoint/app/queryStationStatusByTime", q)
            .optJSONArray("dataList")
            ?: throw SeatSafeException("学校空位数据格式变化，请在学校 App 核实。")

        val out = ArrayList<JSONObject>(arr.length())
        val ids = HashSet<String>()
        val names = HashSet<String>()
        for (i in 0 until arr.length()) {
            val row = arr.getJSONObject(i)
            if (row.optString("floor") != floor) continue
            val id = row.optString("id")
            val name = row.optString("spaceName")
            SeatSafetyRules.validateSeat(SeatInfo(id, name, floor, false))
            if (!ids.add(id) || !names.add(name)) {
                throw SeatSafeException("学校座位数据不完整或重复，请先核实。")
            }
            if (!SeatSafetyRules.validSpaceStatus(row.opt("spaceStatus"))) {
                throw SeatSafeException("学校座位状态未知，请先核实。")
            }
            out.add(row)
        }
        return out
    }

    private fun prepareAction(
        account: AccountConfig,
        action: SeatActionType,
        date: String,
        begin: String,
        end: String,
        floor: String,
        seatId: String,
        bookingId: String,
    ): PreparedAction {
        val session = connectVerified(account)
        val rows = session.records()

        return when (action) {
            SeatActionType.SIGNIN, SeatActionType.SIGNOUT -> {
                val isOut = action == SeatActionType.SIGNOUT
                val r = findCurrentBooking(rows, isOut)
                if (!isOut && boolTrue(r, "sign")) {
                    throw SeatSafeException("该预约已签到，无需重复操作。")
                }
                val id = r.getString("id")
                val fl = r.optString("floor")
                val name = r.optString("spaceName")
                val b = r.optString("beginTime")
                val e = r.optString("endTime")
                val d = cutDay(r.optString("date"))
                PreparedAction(
                    session = session,
                    record = r,
                    path = if (isOut) "/ibs/station/app/signOut" else "/ibs/station/app/signIn",
                    payload = JSONObject().put("id", id).toString(),
                    summary = "${action.label}：$d $b–$e ${fl}楼 ${name}号",
                    historyDetail = "${fl}楼 ${name}号 · $b–$e",
                    matchId = id,
                )
            }

            SeatActionType.MAKEUP -> {
                if (!SeatSafetyRules.validIdentifier(bookingId)) {
                    throw SeatSafeException("请先选择要补签的预约。")
                }
                val r = rows.firstOrNull { it.optString("id") == bookingId }
                val snap = selectedMakeups["${account.id}|$bookingId"]
                if (r == null || snap == null || snap != makeupSnapshot(r) || !isMakeupEligible(r)) {
                    throw SeatSafeException("预约详情已变化或不再符合补签条件，请重新刷新列表。")
                }
                val fl = r.optString("floor")
                val name = r.optString("spaceName")
                val b = r.optString("beginTime")
                val e = r.optString("endTime")
                val d = cutDay(r.optString("date"))
                PreparedAction(
                    session = session,
                    record = r,
                    path = "/ibs/station/app/makeupSignIn",
                    payload = JSONObject().put("id", bookingId).toString(),
                    summary = "补签：$d $b–$e ${fl}楼 ${name}号",
                    historyDetail = "${fl}楼 ${name}号 · $b–$e",
                    matchId = bookingId,
                )
            }

            SeatActionType.CANCEL -> {
                if (!SeatSafetyRules.validIdentifier(bookingId)) {
                    throw SeatSafeException("请先选择要取消的预约。")
                }
                val r = rows.firstOrNull { it.optString("id") == bookingId }
                val snap = selectedBookings["${account.id}|$bookingId"]
                if (r == null || snap == null || snap != recordSnapshot(r) || !isCancellable(r)) {
                    throw SeatSafeException("预约详情已变化，请重新刷新列表并选择。")
                }
                val fl = r.optString("floor")
                val name = r.optString("spaceName")
                val b = r.optString("beginTime")
                val e = r.optString("endTime")
                val d = cutDay(r.optString("date"))
                val todayStr = AppConfig.beijingToday().toString()
                val datePart = if (d == todayStr) "" else "${d.removePrefix("${d.substring(0, 5)}")} "
                PreparedAction(
                    session = session,
                    record = r,
                    path = "/ibs/spaceAppoint/app/revocationAppointApp",
                    payload = JSONObject().put("id", bookingId).toString(),
                    summary = "取消预约：$d $b–$e ${fl}楼 ${name}号",
                    historyDetail = "${fl}楼 ${name}号 · ${datePart}$b–$e",
                    matchId = bookingId,
                )
            }

            SeatActionType.RESERVE -> {
                validateBookingDateTime(date, begin, end)
                if (floor != "4" && floor != "5") throw SeatSafeException("请选择有效楼层。")
                if (!SeatSafetyRules.validIdentifier(seatId)) throw SeatSafeException("请先选择目标座位。")
                checkQuotaAndOverlap(rows, date, begin, end)

                val expected = selectedSeats[seatSelectionKey(account.id, date, begin, end, floor, seatId)]
                    ?: throw SeatSafeException("请先重新查询并选定座位。")
                val liveFree = queryFloorSeats(session, date, begin, end, floor)
                    .filter { (it.opt("spaceStatus") as Number).toLong() == 0L }
                val matched = liveFree.firstOrNull { it.optString("id") == seatId }
                if (matched == null || expected != matched.optString("spaceName")) {
                    throw SeatSafeException("所选座位已变化或被占用，请重新查询选座。")
                }
                val todayStr = AppConfig.beijingToday().toString()
                val shortTarget = if (date == todayStr) "" else "${date.substring(5)} "
                PreparedAction(
                    session = session,
                    record = null,
                    path = "/ibs/spaceAppoint/app/addSpaceAppoint",
                    payload = JSONObject()
                        .put("spaceId", seatId)
                        .put("date", date)
                        .put("beginTime", begin)
                        .put("endTime", end)
                        .toString(),
                    summary = "预约：$date $begin–$end ${floor}楼 ${expected}号",
                    historyDetail = "${floor}楼 ${expected}号 · ${shortTarget}$begin–$end",
                    matchId = seatId,
                    seatName = expected,
                    floor = floor,
                    date = date,
                    begin = begin,
                    end = end,
                )
            }
        }
    }

    private fun verifyConfirmed(p: PreparedAction, action: SeatActionType): Boolean {
        val nowRows = p.session.records()
        if (action == SeatActionType.RESERVE) {
            val count = nowRows.count { r ->
                r.optString("auditStatus") == "2" &&
                    cutDay(r.optString("date")) == p.date &&
                    r.optString("beginTime") == p.begin &&
                    r.optString("endTime") == p.end &&
                    r.optString("spaceId") == p.matchId &&
                    r.optString("spaceName") == p.seatName &&
                    r.optString("floor") == p.floor
            }
            return count == 1
        }
        val r = nowRows.firstOrNull { it.optString("id") == p.matchId } ?: return false
        val before = p.record ?: return false
        if (action == SeatActionType.SIGNOUT) {
            val outVal = r.opt("signOut") as? String
            return SeatSafetyRules.checkoutConfirmed(
                before.optString("id"), cutDay(before.optString("date")), before.optString("beginTime"),
                before.optString("floor"), before.optString("spaceName"), before.optString("spaceId"),
                r.optString("id"), cutDay(r.optString("date")), r.optString("beginTime"),
                r.optString("floor"), r.optString("spaceName"), r.optString("spaceId"),
                r.optString("auditStatus"), outVal,
            )
        }
        if (recordSnapshot(r) != recordSnapshot(before)) return false
        if (action == SeatActionType.SIGNIN) {
            return r.optString("auditStatus") == "2" && boolTrue(r, "sign") && notSignedOut(r)
        }
        return action == SeatActionType.CANCEL && r.optString("auditStatus") == "3"
    }

    private fun validateBookingDateTime(date: String, begin: String, end: String) {
        if (!SeatSafetyRules.validTimeRange(begin, end)) {
            throw SeatSafeException("时段需在 08:00–22:30 之间、按半小时选择且最长 4.5 小时。")
        }
        val nowCn = AppConfig.beijingNow()
        val todayCn = nowCn.toLocalDate()
        val lastCn = todayCn.plusDays(SeatSafetyRules.BOOKING_ADVANCE_DAYS)
        val parsedDate = try {
            LocalDate.parse(date)
        } catch (_: Exception) {
            throw SeatSafeException("预约日期格式不正确。")
        }
        val startDt = parseBeijingDateTime(date, begin)
        val endDt = parseBeijingDateTime(date, end)
        if (parsedDate.isBefore(todayCn) ||
            parsedDate.isAfter(lastCn) ||
            startDt.isBefore(nowCn) ||
            !endDt.isAfter(startDt)
        ) {
            throw SeatSafeException("日期或时段不在当前可预约范围内，请重新选择。")
        }
    }

    private fun checkQuotaAndOverlap(
        records: List<JSONObject>,
        date: String,
        begin: String,
        end: String,
    ) {
        val nowCn = AppConfig.beijingNow()
        val targetStart = parseBeijingDateTime(date, begin)
        val targetEnd = parseBeijingDateTime(date, end)
        var active = 0
        for (r in records) {
            val status = r.optString("auditStatus")
            val d = cutDay(r.optString("date"))
            if (status in setOf("1", "3", "4", "5")) continue
            if (status != "0" && status != "2") {
                throw SeatSafeException("已有预约状态未知，请先在学校 App 核实。")
            }
            if (!r.has("signOut")) throw SeatSafeException("已有预约状态未知，请先在学校 App 核实。")
            if (!notSignedOut(r)) continue
            val b = parseBeijingDateTime(d, r.optString("beginTime"))
            val e = parseBeijingDateTime(d, r.optString("endTime"))
            if (!e.isAfter(b)) throw SeatSafeException("预约记录时间异常，请先核实。")
            if (e.isAfter(nowCn)) active++
            if (d == date && b.isBefore(targetEnd) && e.isAfter(targetStart)) {
                throw SeatSafeException("该时段已有重叠预约，请先在学校 App 核实。")
            }
        }
        if (active >= 3) {
            throw SeatSafeException("该账号已有三条未结束预约，请先在学校 App 核实。")
        }
    }

    private fun findCurrentBooking(records: List<JSONObject>, signOut: Boolean): JSONObject {
        val nowCn = AppConfig.beijingNow()
        val todayStr = nowCn.toLocalDate().toString()
        val matches = ArrayList<JSONObject>()
        for (r in records) {
            if (cutDay(r.optString("date")) != todayStr) continue
            val status = r.optString("auditStatus")
            if (!SeatSafetyRules.knownBookingStatus(status)) {
                throw SeatSafeException("今天的预约状态未知，请先在学校 App 核实。")
            }
            if (status != "2" || !notSignedOut(r)) continue
            val start = parseBeijingDateTime(todayStr, r.optString("beginTime"))
            val end = parseBeijingDateTime(todayStr, r.optString("endTime"))
            if (!end.isAfter(start)) throw SeatSafeException("当前预约时段格式异常，请先核实。")
            if (nowCn.isBefore(start.minusMinutes(15)) || !nowCn.isBefore(end)) continue
            if (r.opt("sign") !is Boolean) throw SeatSafeException("当前预约签到状态无法识别，请先核实。")
            if (signOut && !boolTrue(r, "sign")) continue
            if (r.optString("spaceId").isEmpty() ||
                r.optString("spaceName").isEmpty() ||
                r.optString("floor").isEmpty()
            ) {
                throw SeatSafeException("预约座位信息不完整，请先核实。")
            }
            matches.add(r)
        }
        if (matches.size != 1) {
            throw SeatSafeException("当前时段没有唯一符合条件的预约，请在学校 App 核实。")
        }
        return matches[0]
    }

    private fun isCancellable(r: JSONObject): Boolean {
        if (r.optString("auditStatus") != "2" || !boolFalse(r, "sign") || !notSignedOut(r)) return false
        val d = cutDay(r.optString("date"))
        return try {
            parseBeijingDateTime(d, r.optString("endTime")).isAfter(AppConfig.beijingNow()) &&
                SeatSafetyRules.validIdentifier(r.optString("id")) &&
                r.optString("spaceId").isNotEmpty() &&
                r.optString("spaceName").isNotEmpty() &&
                r.optString("floor").isNotEmpty()
        } catch (_: Exception) {
            false
        }
    }

    private fun isMakeupEligible(r: JSONObject): Boolean {
        if (r.optString("auditStatus") != "2" || !SeatSafetyRules.isSignedValue(r.opt("sign"))) return false
        if (r.opt("signOut") is Boolean) return false
        if (!SeatSafetyRules.validIdentifier(r.optString("id")) ||
            r.optString("spaceId").isEmpty() ||
            r.optString("spaceName").isEmpty() ||
            r.optString("floor").isEmpty()
        ) {
            return false
        }
        return try {
            val d = cutDay(r.optString("date"))
            val start = parseBeijingDateTime(d, r.optString("beginTime"))
            val end = parseBeijingDateTime(d, r.optString("endTime"))
            end.isAfter(start)
        } catch (_: Exception) {
            false
        }
    }

    private fun toBooking(r: JSONObject): SeatBooking = SeatBooking(
        id = r.optString("id"),
        date = cutDay(r.optString("date")),
        beginTime = r.optString("beginTime"),
        endTime = r.optString("endTime"),
        seatName = r.optString("spaceName"),
        floor = r.optString("floor"),
        signOut = if (r.isNull("signOut")) "" else r.optString("signOut", "").trim(),
    )

    private fun parseBeijingDateTime(date: String, hhmm: String): ZonedDateTime {
        return try {
            val ldt = LocalDateTime.parse("$date $hhmm", DATE_TIME_FMT)
            ldt.atZone(AppConfig.ZONE_BEIJING)
        } catch (_: Exception) {
            throw SeatSafeException("日期或时间格式不正确。")
        }
    }

    private fun cutDay(raw: String): String = if (raw.length >= 10) raw.substring(0, 10) else raw
    private fun boolTrue(r: JSONObject, key: String): Boolean = r.opt(key) is Boolean && r.optBoolean(key)
    private fun boolFalse(r: JSONObject, key: String): Boolean = r.opt(key) is Boolean && !r.optBoolean(key)
    private fun notSignedOut(r: JSONObject): Boolean = r.isNull("signOut") || r.optString("signOut", "").isEmpty()

    private fun recordSnapshot(r: JSONObject): String =
        "${r.optString("id")}|${cutDay(r.optString("date"))}|${r.optString("beginTime")}|" +
            "${r.optString("endTime")}|${r.optString("floor")}|${r.optString("spaceName")}|${r.optString("spaceId")}"

    private fun makeupSnapshot(r: JSONObject): String {
        val out = r.opt("signOut")
        val text = if (out == null || out === JSONObject.NULL) "" else out.toString().trim()
        return "${recordSnapshot(r)}|$text"
    }

    private fun seatSelectionKey(
        accountId: String,
        date: String,
        begin: String,
        end: String,
        floor: String,
        seatId: String,
    ): String = "$accountId|$date|$begin|$end|$floor|$seatId"

    companion object {
        private const val API_BASE = "https://aiot.fzu.edu.cn/api"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private val DATE_TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
        private val EXEC_LOCK = Any()
    }
}
