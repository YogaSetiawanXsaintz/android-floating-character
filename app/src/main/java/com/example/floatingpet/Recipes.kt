package com.example.floatingpet

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Resep efek dari panel pembuat (partikel + cahaya + gerakan). Diambil dari server
 * (fungsi fx_recipes_list), disimpan di HP, lalu diputar oleh mesin 3D (fxr.js).
 * Efek baru dari panel muncul tanpa update APK.
 */
object Recipes {
    private const val KEY = "fx_recipes"
    private const val KEY_AT = "fx_recipes_at"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(FloatingPetService.PREFS_NAME, Context.MODE_PRIVATE)

    /** Daftar resep tersimpan (JSON array teks). */
    fun json(ctx: Context): String = prefs(ctx).getString(KEY, "[]") ?: "[]"

    fun list(ctx: Context): List<JSONObject> = try {
        JSONArray(json(ctx)).let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } }
    } catch (e: Exception) { emptyList() }

    /** Ambil daftar terbaru dari server (paling sering tiap 10 menit, kecuali [force]). */
    fun sync(ctx: Context, force: Boolean = false, onChanged: () -> Unit = {}) {
        val app = ctx.applicationContext
        val now = System.currentTimeMillis()
        if (!force && now - prefs(app).getLong(KEY_AT, 0) < 10 * 60_000) return
        RoomClient.rpc("fx_recipes_list", JSONObject()) { r ->
            val arr = r?.optJSONArray("recipes") ?: return@rpc
            // simpan hanya kolom yang dikenal mesin efek
            val clean = JSONArray()
            for (i in 0 until minOf(arr.length(), 200)) {
                val o = arr.optJSONObject(i) ?: continue
                clean.put(JSONObject().apply {
                    listOf("id", "name", "icon", "type", "color", "emoji", "multi", "pattern", "count", "size", "speed", "dur", "move", "glow")
                        .forEach { k -> if (o.has(k)) put(k, o.get(k)) }
                })
            }
            val text = clean.toString()
            val changed = text != json(app)
            prefs(app).edit().putString(KEY, text).putLong(KEY_AT, now).apply()
            if (changed) onChanged()
        }
    }
}
