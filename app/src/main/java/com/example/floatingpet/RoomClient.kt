package com.example.floatingpet

import android.content.Context
import android.os.Handler
import android.os.Looper
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * Penghubung ke server Room (Supabase project "your-friends-room").
 *
 * Aplikasi hanya memanggil 5 fungsi RPC di server: room_create, room_join,
 * room_send, room_fetch, room_leave. Tabel tidak bisa dibaca langsung,
 * jadi kunci publik di bawah ini aman berada di dalam APK.
 *
 * Batas di server: 20 anggota per room, pesan maks 500 karakter,
 * maks 20 pesan/menit per HP, data otomatis terhapus setelah 7 hari.
 */
object RoomClient {

    private const val SUPABASE_URL = "https://tdsrusmpcdqaeoizaehd.supabase.co"
    private const val PUBLISHABLE_KEY = "sb_publishable_FjI0Ed-dIdKo8CrbnepOgg_UD_jEQBP"

    const val KEY_DEVICE_ID = "room_device_id"
    const val KEY_ROOM_CODE = "room_code"
    const val KEY_ROOM_NICK = "room_nick"
    const val KEY_CHAT_MODE = "chat_mode" // "ai" atau "room"

    // Client terpisah dari Chat AI, supaya pembatalan request AI tidak ikut
    // membatalkan pengambilan pesan room (dan sebaliknya)
    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
    private val main = Handler(Looper.getMainLooper())
    private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()

    private fun prefs(context: Context) =
        context.getSharedPreferences(FloatingPetService.PREFS_NAME, Context.MODE_PRIVATE)

    /** ID acak per HP (dibuat sekali). Dipakai server untuk mengenali anggota room. */
    fun deviceId(context: Context): String {
        val p = prefs(context)
        p.getString(KEY_DEVICE_ID, null)?.let { return it }
        val id = UUID.randomUUID().toString()
        p.edit().putString(KEY_DEVICE_ID, id).apply()
        return id
    }

    fun currentRoom(context: Context): String? =
        prefs(context).getString(KEY_ROOM_CODE, null)?.takeIf { it.isNotBlank() }

    fun nick(context: Context): String = prefs(context).getString(KEY_ROOM_NICK, "").orEmpty()

    fun chatMode(context: Context): String = prefs(context).getString(KEY_CHAT_MODE, "ai") ?: "ai"

    fun setChatMode(context: Context, mode: String) {
        prefs(context).edit().putString(KEY_CHAT_MODE, mode).apply()
    }

    fun saveRoom(context: Context, code: String?, nick: String? = null) {
        val e = prefs(context).edit()
        if (code == null) e.remove(KEY_ROOM_CODE) else e.putString(KEY_ROOM_CODE, code)
        if (nick != null) e.putString(KEY_ROOM_NICK, nick)
        e.apply()
    }

    /**
     * Panggil fungsi RPC. Hasil selalu dikirim ke main thread:
     * onResult(json) jika server menjawab, onResult(null) jika gagal jaringan.
     */
    fun rpc(fn: String, body: JSONObject, onResult: (JSONObject?) -> Unit) {
        val request = Request.Builder()
            .url("$SUPABASE_URL/rest/v1/rpc/$fn")
            .header("apikey", PUBLISHABLE_KEY)
            .header("Content-Type", "application/json")
            .post(body.toString().toRequestBody(JSON_TYPE))
            .build()
        http.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                main.post { onResult(null) }
            }

            override fun onResponse(call: Call, response: Response) {
                val result = response.use {
                    try {
                        val raw = it.body?.string().orEmpty()
                        if (it.isSuccessful) JSONObject(raw)
                        else JSONObject().put("error", "http_${it.code}")
                    } catch (e: Exception) {
                        JSONObject().put("error", "bad_response")
                    }
                }
                main.post { onResult(result) }
            }
        })
    }

    fun create(context: Context, nick: String, cb: (JSONObject?) -> Unit) =
        rpc("room_create", JSONObject().put("p_device", deviceId(context)).put("p_nick", nick), cb)

    fun join(context: Context, code: String, nick: String, cb: (JSONObject?) -> Unit) =
        rpc(
            "room_join",
            JSONObject().put("p_code", code).put("p_device", deviceId(context)).put("p_nick", nick),
            cb
        )

    fun send(context: Context, code: String, text: String, cb: (JSONObject?) -> Unit) =
        rpc(
            "room_send",
            JSONObject().put("p_code", code).put("p_device", deviceId(context)).put("p_body", text),
            cb
        )

    fun fetch(context: Context, code: String, afterId: Long, cb: (JSONObject?) -> Unit) =
        rpc(
            "room_fetch",
            JSONObject().put("p_code", code).put("p_device", deviceId(context)).put("p_after", afterId),
            cb
        )

    fun leave(context: Context, code: String, cb: (JSONObject?) -> Unit) =
        rpc("room_leave", JSONObject().put("p_code", code).put("p_device", deviceId(context)), cb)

    /** Ubah kode error server menjadi pesan yang mudah dipahami. */
    fun errorText(context: Context, json: JSONObject?): String {
        val code = json?.optString("error").orEmpty()
        return context.getString(
            when {
                json == null -> R.string.room_err_network
                code == "not_found" -> R.string.room_err_not_found
                code == "room_full" -> R.string.room_err_full
                code == "nick_required" -> R.string.room_err_nick
                code == "too_fast" -> R.string.room_err_too_fast
                code == "not_member" -> R.string.room_err_not_member
                else -> R.string.room_err_generic
            }
        )
    }
}
