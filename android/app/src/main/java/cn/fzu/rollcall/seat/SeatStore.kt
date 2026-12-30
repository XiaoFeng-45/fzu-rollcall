package cn.fzu.rollcall.seat

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * 学习中心本机配置仓库：
 * - 保存全账号通用的「常座收藏」与「预约优先级排序」；
 * - 保存「按学号独立隔离」的待核实事务（某学号网络超时待核实时，不影响同设备其他学号操作）。
 */
class SeatStore(context: Context) {

    private val prefs: SharedPreferences = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun listFavorites(): List<SeatInfo> = synchronized(LOCK) {
        readSeatList(KEY_FAVORITES)
    }

    fun addFavorite(seat: SeatInfo): List<SeatInfo> = synchronized(LOCK) {
        SeatSafetyRules.validateSeat(seat)
        val current = readSeatList(KEY_FAVORITES).toMutableList()
        for (old in current) {
            if (old.id == seat.id && old.floor == seat.floor && old.name == seat.name) {
                return@synchronized current
            }
            if (old.floor == seat.floor && (old.id == seat.id || old.name == seat.name)) {
                throw SeatSafeException("座位信息发生变化，请重新核实后收藏。")
            }
        }
        current.add(seat.copy(available = false))
        saveSeatList(KEY_FAVORITES, current)
        current
    }

    fun removeFavorite(seat: SeatInfo): List<SeatInfo> = synchronized(LOCK) {
        val current = readSeatList(KEY_FAVORITES).toMutableList()
        val removed = current.removeAll { it.id == seat.id && it.floor == seat.floor }
        if (removed) {
            saveSeatList(KEY_FAVORITES, current)
        }
        current
    }

    fun listPriority(): List<SeatInfo> = synchronized(LOCK) {
        readSeatList(KEY_PRIORITY)
    }

    fun savePriority(seats: List<SeatInfo>): List<SeatInfo> = synchronized(LOCK) {
        saveSeatList(KEY_PRIORITY, seats)
        seats
    }

    /** 读取指定学号当前的待核实事务（空表示该学号无待核实锁定）。 */
    fun getPending(studentId: String): SeatPendingEntry? = synchronized(LOCK) {
        if (studentId.isBlank()) return@synchronized null
        val map = readPendingMap()
        val obj = map.optJSONObject(studentId.trim()) ?: return@synchronized null
        SeatPendingEntry(
            studentId = studentId.trim(),
            accountLabel = obj.optString("accountLabel", ""),
            actionCode = obj.optString("actionCode", ""),
            summary = obj.optString("summary", ""),
            bookingId = obj.optString("bookingId", ""),
            startedAt = obj.optLong("startedAt", 0L),
        )
    }

    fun listAllPending(): Map<String, SeatPendingEntry> = synchronized(LOCK) {
        val map = readPendingMap()
        val out = LinkedHashMap<String, SeatPendingEntry>()
        val keys = map.keys()
        while (keys.hasNext()) {
            val sid = keys.next()
            val obj = map.optJSONObject(sid) ?: continue
            out[sid] = SeatPendingEntry(
                studentId = sid,
                accountLabel = obj.optString("accountLabel", ""),
                actionCode = obj.optString("actionCode", ""),
                summary = obj.optString("summary", ""),
                bookingId = obj.optString("bookingId", ""),
                startedAt = obj.optLong("startedAt", 0L),
            )
        }
        out
    }

    fun startPending(entry: SeatPendingEntry) = synchronized(LOCK) {
        val sid = entry.studentId.trim()
        if (sid.isEmpty()) throw SeatSafeException("学号为空，无法保存事务状态。")
        val map = readPendingMap()
        val item = JSONObject().apply {
            put("accountLabel", entry.accountLabel)
            put("actionCode", entry.actionCode)
            put("summary", entry.summary)
            put("bookingId", entry.bookingId)
            put("startedAt", entry.startedAt)
        }
        map.put(sid, item)
        if (!prefs.edit().putString(KEY_PENDING_MAP, map.toString()).commit()) {
            throw SeatSafeException("未能保存操作状态，未提交请求。")
        }
    }

    fun clearPending(studentId: String) = synchronized(LOCK) {
        val sid = studentId.trim()
        if (sid.isEmpty()) return@synchronized
        val map = readPendingMap()
        if (map.has(sid)) {
            map.remove(sid)
            prefs.edit().putString(KEY_PENDING_MAP, map.toString()).commit()
        }
    }

    private fun readPendingMap(): JSONObject {
        val raw = prefs.getString(KEY_PENDING_MAP, null) ?: return JSONObject()
        return try {
            JSONObject(raw)
        } catch (_: Exception) {
            JSONObject()
        }
    }

    private fun readSeatList(key: String): List<SeatInfo> {
        val raw = prefs.getString(key, "[]") ?: "[]"
        val rows = try {
            JSONArray(raw)
        } catch (_: Exception) {
            return emptyList()
        }
        if (rows.length() > SeatSafetyRules.MAX_SAVED_SEATS) return emptyList()
        val out = ArrayList<SeatInfo>(rows.length())
        val seenIds = HashSet<String>()
        val seenNames = HashSet<String>()
        for (i in 0 until rows.length()) {
            val obj = rows.optJSONObject(i) ?: continue
            val s = SeatInfo(
                id = obj.optString("id", ""),
                name = obj.optString("name", ""),
                floor = obj.optString("floor", ""),
                available = false,
            )
            try {
                SeatSafetyRules.validateSeat(s)
            } catch (_: Exception) {
                continue
            }
            if (seenIds.add("${s.floor}|${s.id}") && seenNames.add("${s.floor}|${s.name}")) {
                out.add(s)
            }
        }
        return out
    }

    private fun saveSeatList(key: String, seats: List<SeatInfo>) {
        if (seats.size > SeatSafetyRules.MAX_SAVED_SEATS) {
            throw SeatSafeException("保存的座位数量过多。")
        }
        val rows = JSONArray()
        val seenIds = HashSet<String>()
        val seenNames = HashSet<String>()
        for (s in seats) {
            SeatSafetyRules.validateSeat(s)
            if (!seenIds.add("${s.floor}|${s.id}") || !seenNames.add("${s.floor}|${s.name}")) {
                throw SeatSafeException("座位不能重复。")
            }
            rows.put(
                JSONObject().apply {
                    put("id", s.id)
                    put("name", s.name)
                    put("floor", s.floor)
                },
            )
        }
        if (!prefs.edit().putString(key, rows.toString()).commit()) {
            throw SeatSafeException("座位设置保存失败，请重试。")
        }
    }

    companion object {
        private const val PREFS_NAME = "rollcall_seat_prefs"
        private const val KEY_FAVORITES = "favorite_seats"
        private const val KEY_PRIORITY = "priority_seats"
        private const val KEY_PENDING_MAP = "seat_pending_by_student_id"
        private val LOCK = Any()
    }
}
