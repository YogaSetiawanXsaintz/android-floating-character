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
 * Setiap room dikenali dengan ID tetap (bukan kodenya), jadi anggota tetap di
 * dalam room walaupun pemilik mengganti kode. Kode room TIDAK PERNAH disimpan
 * di HP: kode hanya diminta dari server saat tombol "Bagikan kode" ditekan.
 *
 * Tabel tidak bisa dibaca langsung (hanya lewat fungsi RPC), jadi kunci publik
 * di bawah ini aman berada di dalam APK.
 *
 * Batas di server: 20 anggota per room, maks 10 room buatan per HP, pesan maks
 * 500 karakter, maks 20 pesan/menit, maks 10 kode salah per jam, data
 * otomatis terhapus setelah 7 hari tidak aktif.
 */
object RoomClient {

    private const val SUPABASE_URL = "https://tdsrusmpcdqaeoizaehd.supabase.co"
    private const val PUBLISHABLE_KEY = "sb_publishable_FjI0Ed-dIdKo8CrbnepOgg_UD_jEQBP"

    const val KEY_DEVICE_ID = "room_device_id"
    const val KEY_ROOM_NICK = "room_nick"
    private const val KEY_ROOM_READS = "room_reads" // {roomId: id pesan terakhir yang sudah dibaca}

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
    private val main = Handler(Looper.getMainLooper())
    private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()

    private fun prefs(context: Context) =
        context.getSharedPreferences(FloatingPetService.PREFS_NAME, Context.MODE_PRIVATE)

    /** ID acak per HP (dibuat sekali). Dipakai server untuk mengenali anggota & pemilik room. */
    fun deviceId(context: Context): String {
        val p = prefs(context)
        p.getString(KEY_DEVICE_ID, null)?.let { return it }
        val id = UUID.randomUUID().toString()
        p.edit().putString(KEY_DEVICE_ID, id).apply()
        return id
    }

    fun nick(context: Context): String = prefs(context).getString(KEY_ROOM_NICK, "").orEmpty()

    fun saveNick(context: Context, nick: String) {
        prefs(context).edit().putString(KEY_ROOM_NICK, nick).apply()
    }

    fun reads(context: Context): JSONObject = try {
        JSONObject(prefs(context).getString(KEY_ROOM_READS, null) ?: "{}")
    } catch (e: Exception) {
        JSONObject()
    }

    /** Tandai pesan sampai lastId di room ini sudah dibaca. */
    fun markRead(context: Context, roomId: String, lastId: Long) {
        val r = reads(context)
        if (r.optLong(roomId, 0L) >= lastId) return
        r.put(roomId, lastId)
        prefs(context).edit().putString(KEY_ROOM_READS, r.toString()).apply()
    }

    // ---------- Kirim gerakan ----------
    fun gestureSend(context: Context, roomId: String, toNick: String, gesture: String, cb: (JSONObject?) -> Unit) =
        rpc("gesture_send", base(context, roomId).put("p_to_nick", toNick).put("p_gesture", gesture), cb)

    fun gestureInbox(context: Context, cb: (JSONObject?) -> Unit) = rpc("gesture_inbox", base(context), cb)

    fun gestureMute(context: Context, roomId: String, nick: String, mute: Boolean, cb: (JSONObject?) -> Unit) =
        rpc("gesture_mute", base(context, roomId).put("p_nick", nick).put("p_mute", mute), cb)

    fun gestureMutes(context: Context, roomId: String, cb: (JSONObject?) -> Unit) =
        rpc("gesture_mutes", base(context, roomId), cb)

    // ---------- Hari-hari kita ----------
    fun momentsList(context: Context, roomId: String, cb: (JSONObject?) -> Unit) = rpc("moments_list", base(context, roomId), cb)

    fun momentsSetSince(context: Context, roomId: String, day: String?, cb: (JSONObject?) -> Unit) =
        rpc("moments_set_since", base(context, roomId).put("p_day", day ?: JSONObject.NULL), cb)

    fun momentsAdd(context: Context, roomId: String, icon: String, name: String, day: String, yearly: Boolean, cb: (JSONObject?) -> Unit) =
        rpc("moments_add", base(context, roomId).put("p_icon", icon).put("p_name", name).put("p_day", day).put("p_yearly", yearly), cb)

    fun momentsDelete(context: Context, roomId: String, id: Long, cb: (JSONObject?) -> Unit) =
        rpc("moments_delete", base(context, roomId).put("p_id", id), cb)

    fun forgetRoom(context: Context, roomId: String) {
        val r = reads(context)
        r.remove(roomId)
        prefs(context).edit().putString(KEY_ROOM_READS, r.toString()).apply()
    }

    /**
     * Panggil fungsi RPC. Hasil selalu dikirim ke main thread:
     * onResult(json) jika server menjawab, atau {"error":"network","detail":…} jika gagal jaringan.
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
                // Simpan penyebab teknisnya supaya bisa terlihat di pesan error
                val detail = "${e.javaClass.simpleName}: ${e.message.orEmpty()}".take(160)
                main.post { onResult(JSONObject().put("error", "network").put("detail", detail)) }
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

    private fun base(context: Context, roomId: String? = null): JSONObject =
        JSONObject().put("p_device", deviceId(context)).also { if (roomId != null) it.put("p_room", roomId) }

    fun create(context: Context, nick: String, name: String, cb: (JSONObject?) -> Unit) =
        rpc("room_create", base(context).put("p_nick", nick).put("p_name", name), cb)

    fun join(context: Context, code: String, nick: String, cb: (JSONObject?) -> Unit) =
        rpc("room_join", base(context).put("p_code", code).put("p_nick", nick), cb)

    fun list(context: Context, cb: (JSONObject?) -> Unit) =
        rpc("room_list", base(context).put("p_reads", reads(context)), cb)

    fun fetch(context: Context, roomId: String, afterId: Long, cb: (JSONObject?) -> Unit) =
        rpc("room_fetch", base(context, roomId).put("p_after", afterId), cb)

    fun send(context: Context, roomId: String, text: String, cb: (JSONObject?) -> Unit) =
        rpc("room_send", base(context, roomId).put("p_body", text), cb)

    fun leave(context: Context, roomId: String, cb: (JSONObject?) -> Unit) =
        rpc("room_leave", base(context, roomId), cb)

    fun delete(context: Context, roomId: String, cb: (JSONObject?) -> Unit) =
        rpc("room_delete", base(context, roomId), cb)

    fun rotateCode(context: Context, roomId: String, cb: (JSONObject?) -> Unit) =
        rpc("room_rotate_code", base(context, roomId), cb)

    fun rename(context: Context, roomId: String, name: String, cb: (JSONObject?) -> Unit) =
        rpc("room_rename", base(context, roomId).put("p_name", name), cb)

    /** Api Cinta: sapa karakter hari ini untuk room berdua ini. */
    fun greet(context: Context, roomId: String, cb: (JSONObject?) -> Unit) =
        rpc("streak_greet", base(context, roomId), cb)

    /** Api Cinta: nyalakan lagi api yang padam kemarin (pakai 1 kesempatan). */
    fun restore(context: Context, roomId: String, cb: (JSONObject?) -> Unit) =
        rpc("streak_restore", base(context, roomId), cb)

    /** Papan Tulis Bersama: kirim coretan (strokes) dan/atau pesan singkat ke room berdua. */
    fun sendNote(context: Context, roomId: String, text: String, strokes: String, cb: (JSONObject?) -> Unit) =
        rpc("board_send", base(context, roomId).put("p_kind", "note").put("p_body", text).put("p_strokes", strokes), cb)

    /** Notifikasi Rindu: HP pasangan bergetar & kucingnya bangun membawa papan. */
    fun sendMiss(context: Context, roomId: String, cb: (JSONObject?) -> Unit) =
        rpc("board_send", base(context, roomId).put("p_kind", "miss"), cb)

    /** Ambil coretan terbaru dari pasangan (hanya dipanggil saat ada coretan baru). */
    fun latestNote(context: Context, roomId: String, cb: (JSONObject?) -> Unit) =
        rpc("board_latest", base(context, roomId), cb)

    /** Tema kembar: simpan warna tema HP ini di semua room yang diikuti. */
    fun setTheme(context: Context, theme: String, cb: (JSONObject?) -> Unit) =
        rpc("room_set_theme", JSONObject().put("p_device", deviceId(context)).put("p_theme", theme), cb)

    fun shareCode(context: Context, roomId: String, cb: (JSONObject?) -> Unit) =
        rpc("room_share_code", base(context, roomId), cb)

    /** Terima "YF-7K2Q-9XMP", "yf7k2q9xmp" atau "7K2Q9XMP" -> "YF-7K2Q-9XMP" (null bila salah format). */
    fun normalizeCode(raw: String): String? {
        val clean = raw.uppercase().filter { it.isLetterOrDigit() }
        val body = if (clean.startsWith("YF") && clean.length == 10) clean.drop(2) else clean
        if (body.length != 8) return null
        return "YF-${body.take(4)}-${body.drop(4)}"
    }

    /** Ubah kode error server menjadi pesan yang mudah dipahami. */
    fun errorText(context: Context, json: JSONObject?): String {
        val code = json?.optString("error").orEmpty()
        if (code == "network") {
            return context.getString(R.string.room_err_network) + "\n(" + json?.optString("detail").orEmpty() + ")"
        }
        if (code.startsWith("http_")) {
            return context.getString(R.string.room_err_generic) + " ($code)"
        }
        return context.getString(
            when {
                json == null -> R.string.room_err_network
                code == "not_found" -> R.string.room_err_not_found
                code == "room_full" -> R.string.room_err_full
                code == "nick_required" -> R.string.room_err_nick
                code == "name_required" -> R.string.room_err_name
                code == "too_fast" -> R.string.room_err_too_fast
                code == "not_member" || code == "room_gone" -> R.string.room_err_not_member
                code == "not_owner" -> R.string.room_err_not_owner
                code == "too_many_tries" -> R.string.room_err_too_many_tries
                code == "too_many_rooms" -> R.string.room_err_too_many_rooms
                else -> R.string.room_err_generic
            }
        )
    }
}
