package com.example.floatingpet

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Hari-hari kita: tanggal jadian + momen spesial (ulang tahun, ketemuan, ...).
 * Disimpan di room berdua (sama di kedua HP). Tanpa room: hanya di HP ini.
 * Pengingat: H-1 mulai jam 20.00 WIB, hari H mulai jam 08.00 WIB (karakter ikut merayakan).
 */
object Moments {
    const val KEY_ROOM = "moments_room"            // id room yang dipakai ("" = hanya di HP ini)
    private const val KEY_CACHE = "moments_cache"  // {since, moments:[{id,icon,name,day,yearly}]}
    private const val KEY_LOCAL = "moments_local"  // data saat tidak memakai room
    private const val KEY_FETCHED = "moments_fetched_at"
    private const val KEY_NOTIFIED = "moments_notified"
    const val KEY_CELEBRATE = "moments_celebrate"  // "ikon nama" untuk dirayakan karakter hari ini

    private val WIB: TimeZone = TimeZone.getTimeZone("Asia/Jakarta")

    data class M(val id: Long, val icon: String, val name: String, val day: String, val yearly: Boolean, val auto: Boolean = false)
    data class Data(val since: String?, val moments: List<M>)
    data class Upcoming(val m: M, val date: Calendar, val daysLeft: Int)

    private fun prefs(c: Context) = c.getSharedPreferences(FloatingPetService.PREFS_NAME, Context.MODE_PRIVATE)

    fun roomId(c: Context): String = prefs(c).getString(KEY_ROOM, "") ?: ""
    fun setRoom(c: Context, id: String) = prefs(c).edit().putString(KEY_ROOM, id).remove(KEY_FETCHED).apply()

    fun parse(json: JSONObject?): Data {
        if (json == null) return Data(null, emptyList())
        val since = json.optString("since").takeUnless { json.isNull("since") || it.isBlank() }
        val arr = json.optJSONArray("moments") ?: JSONArray()
        val list = (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            M(o.optLong("id"), o.optString("icon", "💗"), o.optString("name"), o.optString("day"), o.optBoolean("yearly"))
        }
        return Data(since, list)
    }

    private fun toJson(d: Data) = JSONObject().put("since", d.since ?: JSONObject.NULL).put("moments", JSONArray().apply {
        d.moments.filterNot { it.auto }.forEach {
            put(JSONObject().put("id", it.id).put("icon", it.icon).put("name", it.name).put("day", it.day).put("yearly", it.yearly))
        }
    })

    fun cached(c: Context): Data =
        parse(try { JSONObject(prefs(c).getString(if (roomId(c).isEmpty()) KEY_LOCAL else KEY_CACHE, "{}")!!) } catch (e: Exception) { null })

    fun saveCache(c: Context, d: Data) =
        prefs(c).edit().putString(KEY_CACHE, toJson(d).toString()).putLong(KEY_FETCHED, System.currentTimeMillis()).apply()

    fun saveLocal(c: Context, d: Data) = prefs(c).edit().putString(KEY_LOCAL, toJson(d).toString()).apply()

    /** Ambil data terbaru (room) atau data HP ini. */
    fun load(c: Context, cb: (Data?, String?) -> Unit) {
        val room = roomId(c)
        if (room.isEmpty()) { cb(cached(c), null); return }
        RoomClient.momentsList(c, room) { json ->
            val err = json?.optString("error").orEmpty()
            when {
                json == null || err == "network" -> cb(cached(c), "network")
                err.isNotEmpty() -> cb(null, err)
                else -> { val d = parse(json); saveCache(c, d); cb(d, null) }
            }
        }
    }

    // ---------------- Tanggal ----------------

    fun today(): Calendar = Calendar.getInstance(WIB).apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }

    fun parseDay(s: String): Calendar? = try {
        val p = s.split("-")
        Calendar.getInstance(WIB).apply { clear(); set(p[0].toInt(), p[1].toInt() - 1, p[2].toInt()) }
    } catch (e: Exception) { null }

    fun fmtDay(c: Calendar): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = WIB }.format(c.time)

    private val BULAN = arrayOf("Jan", "Feb", "Mar", "Apr", "Mei", "Jun", "Jul", "Agu", "Sep", "Okt", "Nov", "Des")
    fun pretty(c: Calendar) = "${c.get(Calendar.DAY_OF_MONTH)} ${BULAN[c.get(Calendar.MONTH)]} ${c.get(Calendar.YEAR)}"

    fun daysBetween(a: Calendar, b: Calendar): Int = Math.round((b.timeInMillis - a.timeInMillis) / 86_400_000.0).toInt()

    fun nextDate(m: M, t: Calendar = today()): Calendar? {
        val d = parseDay(m.day) ?: return null
        if (m.yearly) {
            d.set(Calendar.YEAR, t.get(Calendar.YEAR))
            if (d.before(t)) d.set(Calendar.YEAR, t.get(Calendar.YEAR) + 1)
        }
        return d
    }

    /** Lama bersama: (hari total, tahun, bulan, hari). */
    fun together(since: String?): IntArray? {
        val s = since?.let { parseDay(it) } ?: return null
        val t = today()
        if (s.after(t)) return null
        var y = t.get(Calendar.YEAR) - s.get(Calendar.YEAR)
        var m = t.get(Calendar.MONTH) - s.get(Calendar.MONTH)
        var d = t.get(Calendar.DAY_OF_MONTH) - s.get(Calendar.DAY_OF_MONTH)
        if (d < 0) { m--; val prev = (t.clone() as Calendar).apply { add(Calendar.MONTH, -1) }; d += prev.getActualMaximum(Calendar.DAY_OF_MONTH) }
        if (m < 0) { y--; m += 12 }
        return intArrayOf(daysBetween(s, t), y, m, d)
    }

    /** Momen mendatang (termasuk anniversary jadian otomatis), terdekat dulu. */
    fun upcoming(d: Data): List<Upcoming> {
        val t = today()
        val all = d.moments.toMutableList()
        d.since?.let { s ->
            val sd = parseDay(s)
            if (sd != null) {
                val next = M(-1, "💍", "", s, yearly = true, auto = true)
                val nd = nextDate(next, t)
                if (nd != null) {
                    val years = nd.get(Calendar.YEAR) - sd.get(Calendar.YEAR)
                    if (years > 0) all += next.copy(name = "$years tahun jadian")
                }
            }
        }
        return all.mapNotNull { m -> nextDate(m, t)?.let { Upcoming(m, it, daysBetween(t, it)) } }
            .filter { it.daysLeft >= 0 }.sortedBy { it.daysLeft }
    }

    // ---------------- Pengingat ----------------

    /** Dipanggil berkala (layanan karakter & layanan notifikasi). */
    fun checkReminders(c: Context) {
        val ctx = c.applicationContext
        val room = roomId(ctx)
        val p = prefs(ctx)
        if (room.isNotEmpty() && System.currentTimeMillis() - p.getLong(KEY_FETCHED, 0) > 3 * 60 * 60 * 1000L) {
            p.edit().putLong(KEY_FETCHED, System.currentTimeMillis()).apply()
            RoomClient.momentsList(ctx, room) { json -> if (json != null && !json.has("error")) saveCache(ctx, parse(json)) }
        }
        val hour = Calendar.getInstance(WIB).get(Calendar.HOUR_OF_DAY)
        val done = (p.getStringSet(KEY_NOTIFIED, emptySet()) ?: emptySet()).toMutableSet()
        val todayStr = fmtDay(today())
        var changed = false
        upcoming(cached(ctx)).forEach { u ->
            val title = "${u.m.icon} ${u.m.name}"
            val key = "${u.m.id}|${u.m.name}|${fmtDay(u.date)}"
            if (u.daysLeft == 1 && hour >= 20 && done.add("h1|$key")) {
                NotifyCenter.postInfo(ctx, 5200 + (key.hashCode() and 0xff), ctx.getString(R.string.mom_h1_title, title),
                    ctx.getString(R.string.mom_h1_text))
                changed = true
            }
            if (u.daysLeft == 0 && hour >= 8 && done.add("h0|$key")) {
                NotifyCenter.postInfo(ctx, 5500 + (key.hashCode() and 0xff), ctx.getString(R.string.mom_h0_title, title),
                    ctx.getString(R.string.mom_h0_text))
                p.edit().putString(KEY_CELEBRATE, "$title|$todayStr").apply()
                changed = true
            }
        }
        if (changed) {
            // simpan penanda 60 terakhir saja
            p.edit().putStringSet(KEY_NOTIFIED, done.toList().takeLast(60).toSet()).apply()
        }
    }

    /** Perayaan hari ini (sekali): dipakai karakter melayang. */
    fun takeCelebration(c: Context): String? {
        val p = prefs(c)
        val v = p.getString(KEY_CELEBRATE, null) ?: return null
        val parts = v.split("|")
        p.edit().remove(KEY_CELEBRATE).apply()
        return if (parts.size == 2 && parts[1] == fmtDay(today())) parts[0] else null
    }

    @Suppress("unused")
    private fun now() = Date()
}
