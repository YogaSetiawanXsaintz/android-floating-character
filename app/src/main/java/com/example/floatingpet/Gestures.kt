package com.example.floatingpet

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.TimeZone

/**
 * Kirim gerakan ke pasangan.
 *
 * Aturan (dicek di server): hanya sesama anggota room yang sama, paling cepat sekali tiap
 * 10 detik & maksimal 30 per jam ke orang yang sama, gerakan dari orang yang dibisukan
 * tidak dikirim, antrean maksimal 3 gerakan terbaru dan dibuang setelah 24 jam.
 * Di HP: sakelar "Terima gerakan" dan "Jam tenang" (22.00–06.00 WIB).
 */
object Gestures {
    const val KEY_RECEIVE = "gesture_receive"
    const val KEY_QUIET = "gesture_quiet"
    private const val KEY_PENDING = "gesture_pending"
    private const val MAX_AGE_MS = 24 * 60 * 60 * 1000L

    /** key server, emoji, label, efek karakter chibi */
    data class G(val key: String, val emoji: String, val label: String, val fx: String)

    val ALL = listOf(
        G("hug", "🤗", "Peluk", "Hug"),
        G("kiss", "😘", "Cium jauh", "Love"),
        G("cheer", "💪", "Semangat", "Clap"),
        G("bye", "👋", "Dadah", "Wave"),
        G("miss", "🥺", "Kangen", "Shy"),
        G("night", "😴", "Selamat tidur", "Sleep"),
        G("rose", "🌹", "Mawar", "Rose"),
        G("yay", "🎉", "Yeay", "Dance")
    )

    fun byKey(k: String) = ALL.firstOrNull { it.key == k }

    data class Item(val from: String, val gesture: String, val at: Long)

    private fun prefs(c: Context) = c.getSharedPreferences(FloatingPetService.PREFS_NAME, Context.MODE_PRIVATE)

    fun receiveOn(c: Context) = prefs(c).getBoolean(KEY_RECEIVE, true)
    fun quietOn(c: Context) = prefs(c).getBoolean(KEY_QUIET, false)

    /** Jam tenang 22.00–06.00 WIB: gerakan tetap menunggu di server dan diputar setelahnya. */
    fun inQuietHours(c: Context): Boolean {
        if (!quietOn(c)) return false
        val h = Calendar.getInstance(TimeZone.getTimeZone("Asia/Jakarta")).get(Calendar.HOUR_OF_DAY)
        return h >= 22 || h < 6
    }

    fun canReceiveNow(c: Context) = receiveOn(c) && !inQuietHours(c) &&
        prefs(c).getString(RoomClient.KEY_DEVICE_ID, null) != null

    private fun load(c: Context): MutableList<Item> {
        val arr = try { JSONArray(prefs(c).getString(KEY_PENDING, "[]")) } catch (e: Exception) { JSONArray() }
        val now = System.currentTimeMillis()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            Item(o.optString("from"), o.optString("gesture"), o.optLong("at"))
        }.filter { now - it.at < MAX_AGE_MS && byKey(it.gesture) != null }.toMutableList()
    }

    private fun save(c: Context, list: List<Item>) {
        val arr = JSONArray()
        list.takeLast(3).forEach { arr.put(JSONObject().put("from", it.from).put("gesture", it.gesture).put("at", it.at)) }
        prefs(c).edit().putString(KEY_PENDING, arr.toString()).apply()
    }

    /** Ambil gerakan baru dari server, simpan ke antrean HP. cb menerima yang baru masuk. */
    fun poll(c: Context, cb: (List<Item>) -> Unit) {
        if (!canReceiveNow(c)) { cb(emptyList()); return }
        RoomClient.gestureInbox(c) { json ->
            val arr = json?.optJSONArray("gestures")
            if (arr == null || arr.length() == 0) { cb(emptyList()); return@gestureInbox }
            val now = System.currentTimeMillis()
            val fresh = (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val g = o.optString("gesture")
                if (byKey(g) == null) null else Item(o.optString("from"), g, now - o.optLong("ago") * 1000)
            }
            save(c, load(c) + fresh)
            cb(fresh)
        }
    }

    /** Ambil (dan hapus) satu gerakan tertua dari antrean HP. */
    fun takeNext(c: Context): Item? {
        val list = load(c)
        if (list.isEmpty()) { save(c, list); return null }
        val first = list.removeAt(0)
        save(c, list)
        return first
    }

    fun hasPending(c: Context) = load(c).isNotEmpty()

    fun text(it: Item): String {
        val g = byKey(it.gesture) ?: return ""
        return "${g.emoji} ${g.label}"
    }

    /** Notifikasi gerakan masuk (saat layar mati / karakter tidak tampil). */
    fun notify(c: Context, it: Item) {
        if (!NotifyCenter.isOn(c, NotifyCenter.KEY_COUPLE)) return
        NotifyCenter.postGesture(c, it.from, text(it))
    }
}
