package com.example.floatingpet

import android.content.Context
import android.os.Handler
import android.os.Looper
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Kode Gift: kode rahasia yang membuka karakter 3D spesial.
 *
 * Ada dua jenis gift:
 * 1. Gift bawaan APK ([ALL]): kodenya dicek di HP lewat sidik jari SHA-256 (kode asli tidak ditulis di repo publik).
 * 2. Gift online: dibuat Yoga di panel pembuat (VNXY 3D Studio). Kodenya hanya dicek oleh server
 *    (fungsi gift_redeem). Kalau benar, server mengirim data karakter, lalu file model diunduh sekali
 *    ke HP. Gift baru TIDAK perlu update APK.
 *
 * Keamanan: APK tidak menyimpan daftar kode online maupun kunci pembuat. Server membatasi tebakan
 * (5 salah / 30 menit per HP, 20 per alamat internet).
 */
object Gifts {
    const val KEY_UNLOCKED = "gifts_unlocked"
    private const val KEY_ONLINE = "gifts_online"
    private const val STORAGE = "https://tdsrusmpcdqaeoizaehd.supabase.co/storage/v1/object/public/gift-assets/"
    private const val MAX_FILE = 31_457_280L

    data class Gift(
        val id: String,
        val hash: String,
        val animals: List<String>,
        val title: String,
        val letter: String,
        val online: Boolean = false
    )

    /** Karakter dari gift online (id di aplikasi: "g_<key>"). */
    data class OnlineChar(
        val id: String,
        val key: String,
        val name: String,
        val sound: String,
        val engine: String,
        val fx: List<String>,
        val yaw: Double,
        val preset: JSONObject?,
        val rig: JSONObject?,
        val texExt: String?,
        val hasThumb: Boolean
    )

    val ALL = listOf(
        Gift(
            id = "robot1",
            hash = "3eb383ad1ef9d301670944b14c8728ce0a9e82d8c922d438f9b4018ea9e7ac6a",
            animals = listOf("robot"),
            title = "Robot V1",
            letter = "Bip bup! Robot V1 siap menemanimu 🤖💙"
        ),
        Gift(
            id = "love1",
            hash = "8d7af2b2a1412c64471afed13c42ac21bf735544b19acca93181870193be635d",
            animals = listOf("nabila", "nala"),
            title = "Karakter Cinta",
            letter = "Terima kasih sudah selalu ada 💗"
        )
    )

    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).build()
    }
    private val main = Handler(Looper.getMainLooper())

    fun normalize(code: String) = code.lowercase().filterNot { it.isWhitespace() }

    private fun sha256(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(FloatingPetService.PREFS_NAME, Context.MODE_PRIVATE)

    fun unlockedIds(ctx: Context): Set<String> = prefs(ctx).getStringSet(KEY_UNLOCKED, emptySet()) ?: emptySet()

    // ---------- Gift online yang tersimpan di HP ----------
    private var cacheRaw: String? = null
    private var cache: List<JSONObject> = emptyList()

    private fun onlineRaw(ctx: Context): List<JSONObject> {
        val raw = prefs(ctx).getString(KEY_ONLINE, "[]") ?: "[]"
        if (raw != cacheRaw) {
            cache = try { JSONArray(raw).let { a -> (0 until a.length()).map { a.getJSONObject(it) } } } catch (e: Exception) { emptyList() }
            cacheRaw = raw
        }
        return cache
    }

    private fun saveOnline(ctx: Context, list: List<JSONObject>) {
        prefs(ctx).edit().putString(KEY_ONLINE, JSONArray(list).toString()).apply()
    }

    private fun charsOf(g: JSONObject): List<OnlineChar> {
        val a = g.optJSONArray("chars") ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            val c = a.optJSONObject(i) ?: return@mapNotNull null
            val key = c.optString("key")
            if (!Regex("^[a-z0-9]{4,16}$").matches(key)) return@mapNotNull null
            val fx = c.optJSONArray("fx")?.let { f -> (0 until f.length()).map { f.optString(it) } }.orEmpty().filter { it.isNotEmpty() }
            OnlineChar(
                id = "g_$key", key = key,
                name = c.optString("name", "Gift").take(24),
                sound = c.optString("sound", "Hai! 🎁").take(40),
                engine = when (c.optString("engine")) { "parted" -> "parted"; "rig" -> "rig"; else -> "whole" },
                fx = fx.ifEmpty { listOf("Idle", "Jump") },
                yaw = c.optDouble("yaw", 0.0).let { if (it.isNaN()) 0.0 else it },
                preset = c.optJSONObject("preset"),
                rig = c.optJSONObject("rig"),
                texExt = texExt(c),
                hasThumb = c.optString("thumb").isNotEmpty() && !c.isNull("thumb")
            )
        }
    }

    /** Ekstensi tekstur (jpg/png/webp) dari nama file di server, null = tanpa tekstur terpisah. */
    private fun texExt(c: JSONObject): String? {
        val n = if (c.isNull("tex")) "" else c.optString("tex")
        return when (n.substringAfterLast('.', "").lowercase()) { "jpg", "jpeg" -> "jpg"; "png" -> "png"; "webp" -> "webp"; else -> null }
    }

    fun onlineChars(ctx: Context): List<OnlineChar> = onlineRaw(ctx).flatMap { charsOf(it) }

    fun onlineChar(ctx: Context, id: String): OnlineChar? =
        if (id.startsWith("g_")) onlineChars(ctx).firstOrNull { it.id == id } else null

    fun charDir(ctx: Context, key: String) = File(ctx.filesDir, "gifts/$key")

    private fun toGift(g: JSONObject) = Gift(
        id = "online:" + g.optString("id"), hash = "", animals = charsOf(g).map { it.id },
        title = g.optString("title", "Gift"), letter = g.optString("letter"), online = true
    )

    fun unlockedGifts(ctx: Context): List<Gift> =
        unlockedIds(ctx).let { ids -> ALL.filter { it.id in ids } } + onlineRaw(ctx).map { toGift(it) }

    /** Karakter rahasia yang sudah terbuka (otomatis muncul di halaman Pilih 3D). */
    fun unlockedAnimals(ctx: Context): Set<String> = unlockedGifts(ctx).flatMap { it.animals }.toSet()

    /** Data karakter online untuk mesin 3D (window.YF_ONLINE). */
    fun onlineJs(ctx: Context): String {
        val arr = JSONArray()
        onlineChars(ctx).forEach { c ->
            val base = "/yf-local/gift/${c.key}/"
            arr.put(JSONObject().apply {
                put("id", c.id); put("name", c.name); put("sound", c.sound); put("yaw", c.yaw)
                put("fx", JSONArray(listOf("Idle") + c.fx.filter { it != "Idle" }))
                put("url", base + "model.glb"); put("soft", true)
                if (c.engine == "parted") { put("builtin", "parted"); put("preset", c.preset ?: JSONObject()) }
                if (c.engine == "rig") { put("builtin", "rig"); put("rig", c.rig ?: JSONObject()) }
                if (c.texExt != null) put("tex", base + "tex." + c.texExt)
            })
        }
        return arr.toString()
    }

    sealed class Result {
        class Opened(val gift: Gift) : Result()
        class Already(val gift: Gift) : Result()
        object Wrong : Result()
        class Problem(val reason: String) : Result()
    }

    /** Buka gift. Gift bawaan dicek di HP; selain itu ditanyakan ke server. Hasil dikirim ke main thread. */
    fun redeem(ctx: Context, code: String, cb: (Result) -> Unit) {
        val h = sha256(normalize(code))
        ALL.firstOrNull { it.hash == h }?.let { gift ->
            val ids = unlockedIds(ctx)
            if (gift.id in ids) { cb(Result.Already(gift)); return }
            prefs(ctx).edit().putStringSet(KEY_UNLOCKED, ids + gift.id).apply()
            cb(Result.Opened(gift)); return
        }
        val app = ctx.applicationContext
        RoomClient.rpc("gift_redeem", JSONObject().put("p_code", code).put("p_device", RoomClient.deviceId(app))) { r ->
            val err = r?.optString("error").orEmpty()
            when {
                r == null -> cb(Result.Problem("network"))
                err == "wrong" -> cb(Result.Wrong)
                err.isNotEmpty() -> cb(Result.Problem(err))
                else -> Thread {
                    val ok = download(app, r)
                    main.post {
                        if (!ok) cb(Result.Problem("download"))
                        else {
                            store(app, r)
                            val g = toGift(r)
                            cb(if (r.optBoolean("already")) Result.Already(g) else Result.Opened(g))
                        }
                    }
                }.start()
            }
        }
    }

    private fun store(ctx: Context, g: JSONObject) {
        val keep = JSONObject().apply {
            listOf("id", "title", "letter", "folder", "version", "chars").forEach { k -> if (g.has(k)) put(k, g.get(k)) }
        }
        saveOnline(ctx, onlineRaw(ctx).filter { it.optString("id") != keep.optString("id") } + keep)
    }

    /** Unduh file karakter (model, tekstur, gambar kecil) ke penyimpanan aplikasi. Dipanggil di thread latar. */
    private fun download(ctx: Context, g: JSONObject): Boolean {
        val folder = g.optString("folder")
        if (!Regex("^[0-9a-f-]{36}$").matches(folder)) return false
        val chars = g.optJSONArray("chars") ?: return false
        for (i in 0 until chars.length()) {
            val c = chars.optJSONObject(i) ?: return false
            val key = c.optString("key")
            if (!Regex("^[a-z0-9]{4,16}$").matches(key)) return false
            val dir = charDir(ctx, key).apply { mkdirs() }
            val files = listOf("model" to "model.glb", "tex" to "tex." + (texExt(c) ?: "none"), "thumb" to "thumb.png")
            for ((field, local) in files) {
                val name = if (c.isNull(field)) "" else c.optString(field)
                if (name.isEmpty() || (field == "tex" && texExt(c) == null)) { if (field == "model") return false; continue }
                if (!Regex("^[a-z0-9._-]{1,60}$").matches(name)) return false
                if (!fetch("$STORAGE$folder/$name", File(dir, local))) return false
            }
        }
        return true
    }

    private fun fetch(url: String, out: File): Boolean = try {
        http.newCall(Request.Builder().url(url).build()).execute().use { res ->
            val body = res.body
            if (!res.isSuccessful || body == null || body.contentLength() > MAX_FILE) return false
            val tmp = File(out.parentFile, out.name + ".part")
            var total = 0L
            body.byteStream().use { inp ->
                tmp.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = inp.read(buf); if (n < 0) break
                        total += n; if (total > MAX_FILE) return false
                        o.write(buf, 0, n)
                    }
                }
            }
            tmp.renameTo(out)
        }
    } catch (e: Exception) { false }

    /** Cek pembaruan gift online yang sudah dibuka (versi baru → unduh ulang). Aman dipanggil kapan saja. */
    fun sync(ctx: Context, onChanged: () -> Unit = {}) {
        val app = ctx.applicationContext
        if (onlineRaw(app).isEmpty()) return
        RoomClient.rpc("gift_sync", JSONObject().put("p_device", RoomClient.deviceId(app))) { r ->
            val arr = r?.optJSONArray("gifts") ?: return@rpc
            val local = onlineRaw(app).associateBy { it.optString("id") }
            val newer = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
                .filter { s -> local[s.optString("id")]?.let { it.optInt("version") < s.optInt("version") } == true }
            if (newer.isEmpty()) return@rpc
            Thread {
                val done = newer.filter { download(app, it) }
                main.post { done.forEach { store(app, it) }; if (done.isNotEmpty()) onChanged() }
            }.start()
        }
    }
}
