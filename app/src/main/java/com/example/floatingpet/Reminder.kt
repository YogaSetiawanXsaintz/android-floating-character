package com.example.floatingpet

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Satu pengingat dari kucing, mis. 07:00 "Meong! Waktunya minum air".
 * Saat jamnya tiba (dan kucing sedang tampil), teksnya muncul di gelembung.
 */
data class Reminder(
    val id: Long,
    val hour: Int,
    val minute: Int,
    val text: String,
    val enabled: Boolean = true
) {
    /** Jam dalam format 24 jam, mis. "07:05". */
    fun timeLabel(): String = String.format(Locale.US, "%02d:%02d", hour, minute)
}

/**
 * Penyimpanan daftar pengingat di SharedPreferences (format JSON).
 * Dipakai bersama oleh MainActivity (mengatur) dan FloatingPetService (memunculkan).
 */
object ReminderStore {
    private const val KEY_REMINDERS = "reminders"

    fun load(context: Context): MutableList<Reminder> {
        val raw = context.getSharedPreferences(FloatingPetService.PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_REMINDERS, null) ?: return mutableListOf()
        return try {
            val arr = JSONArray(raw)
            val list = mutableListOf<Reminder>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(
                    Reminder(
                        id = o.optLong("id", System.currentTimeMillis() + i),
                        hour = o.optInt("hour", 0).coerceIn(0, 23),
                        minute = o.optInt("minute", 0).coerceIn(0, 59),
                        text = o.optString("text", ""),
                        enabled = o.optBoolean("enabled", true)
                    )
                )
            }
            list.sortedWith(compareBy({ it.hour }, { it.minute })).toMutableList()
        } catch (e: Exception) {
            mutableListOf() // data rusak -> anggap kosong, jangan sampai crash
        }
    }

    fun save(context: Context, list: List<Reminder>) {
        val arr = JSONArray()
        list.sortedWith(compareBy({ it.hour }, { it.minute })).forEach { r ->
            arr.put(
                JSONObject()
                    .put("id", r.id)
                    .put("hour", r.hour)
                    .put("minute", r.minute)
                    .put("text", r.text)
                    .put("enabled", r.enabled)
            )
        }
        context.getSharedPreferences(FloatingPetService.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_REMINDERS, arr.toString()).apply()
    }
}
