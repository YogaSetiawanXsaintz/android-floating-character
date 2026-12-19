package com.example.floatingpet

import android.content.Context
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient

/**
 * Data & helper bersama untuk karakter hewan 3D (layar melayang + halaman preview).
 *
 * Halaman HTML dimuat dengan origin https://vinish-models.pages.dev/ (supaya model kucing
 * dari host itu same-origin). File lokal (three.js, mesin yf3d.js, model GLB hewan lain)
 * diminta lewat /yf-local/... dan dilayani langsung dari assets/cat3d/ di APK, jadi
 * hewan selain kucing tetap tampil walau tanpa internet.
 */
object Yf3d {
    const val BASE_URL = "https://vinish-models.pages.dev/"
    private const val LOCAL_PREFIX = "/yf-local/"

    val ORDER = listOf("robot", "nabila", "nala", "cat", "pug", "shiba", "husky", "wolf", "fox", "pig", "sheep", "llama", "cow", "bull", "horse", "zebra", "deer", "duck")
    val STYLES = listOf("normal", "lucu", "ganas")
    /** Karakter rahasia: hanya muncul setelah dibuka lewat menu Kode Gift. */
    val SECRET = setOf("nala", "nabila", "robot")
    const val KEY_OUTFIT = "chibi_outfit"
    const val KEY_MASK = "chibi_mask"

    /** Karakter dengan gerakan sendiri (chibi / model dipotong), tanpa gaya Lucu/Ganas. */
    fun isChibi(ctx: Context, id: String) = id in SECRET || Gifts.onlineChar(ctx, id)?.engine.let { it == "parted" || it == "rig" }
    fun isOnline(id: String) = id.startsWith("g_")
    fun isAvailable(ctx: Context, id: String) =
        if (isOnline(id)) Gifts.onlineChar(ctx, id) != null else id !in SECRET || id in Gifts.unlockedAnimals(ctx)

    fun styleName(st: String): String = when (st) { "lucu" -> "Lucu"; "ganas" -> "Ganas"; else -> "Normal" }
    fun normalizeStyle(st: String?): String = if (st != null && st in STYLES) st else "normal"

    fun name(ctx: Context, id: String): String = Gifts.onlineChar(ctx, id)?.name ?: name(id)

    fun name(id: String): String = when (id) {
        "pug" -> "Anjing Pug"
        "fox" -> "Rubah"
        "pig" -> "Babi"
        "llama" -> "Llama"
        "cow" -> "Sapi"
        "horse" -> "Kuda"
        "duck" -> "Bebek"
        "shiba" -> "Shiba Inu"
        "husky" -> "Husky"
        "wolf" -> "Serigala"
        "sheep" -> "Domba"
        "bull" -> "Banteng"
        "zebra" -> "Zebra"
        "deer" -> "Rusa"
        "nala" -> "Nala"
        "nabila" -> "Nabila"
        "robot" -> "Robot V1"
        else -> "Kucing"
    }

    fun sound(ctx: Context, id: String): String = Gifts.onlineChar(ctx, id)?.sound ?: sound(id)

    fun sound(id: String): String = when (id) {
        "pug" -> "Guk guk!"
        "fox" -> "Yip!"
        "pig" -> "Oink oink!"
        "llama" -> "Mmmh!"
        "cow" -> "Mooo!"
        "horse" -> "Hiiih!"
        "duck" -> "Kwek kwek!"
        "shiba" -> "Wan wan!"
        "husky" -> "Guk!"
        "wolf" -> "Auuuu!"
        "sheep" -> "Mbeeek!"
        "bull" -> "Mhoooo!"
        "zebra" -> "Hiiih!"
        "deer" -> "Mbeek!"
        "nala" -> "Haii! 💗"
        "nabila" -> "Hehe 🌸"
        "robot" -> "Bip bup! 🤖"
        else -> "Meong!"
    }

    /** Efek animasi yang dimiliki tiap hewan (sama dengan daftar fx di yf3d.js). */
    fun effects(ctx: Context, id: String): List<String> =
        Gifts.onlineChar(ctx, id)?.fx?.filter { it != "Idle" } ?: effects(id)

    fun effects(id: String): List<String> = when (id) {
        "cat" -> listOf("Idle", "Walk", "Trot", "Run", "Sit", "Meow")
        "fox", "husky", "shiba", "deer" -> listOf("Idle", "Look", "Walk", "Run", "Jump", "Eat")
        "wolf" -> listOf("Idle", "Look", "Walk", "Run", "Jump", "Attack")
        "bull" -> listOf("Idle", "Walk", "Run", "Jump", "Attack", "Eat")
        "sheep", "zebra" -> listOf("Idle", "Walk", "Trot", "Jump", "Sound")
        // Lingkaran efek karakter chibi (berhalaman, semua gerakan)
        "nala" -> listOf("Wave", "Dance", "Selfie", "Clap", "Shy", "Hug", "Sleep", "Love", "Walk", "Run", "Jump")
        "nabila" -> listOf("Wave", "Thumb", "Pout", "Rose", "Look", "Dance", "Selfie", "Clap", "Shy", "Hug", "Sleep", "Love", "Walk", "Run", "Jump")
        "robot" -> listOf("Wave", "Nod", "Dance", "Robo", "Cheer", "Spin", "Kiss", "Laugh", "Think", "Bow", "Clap", "Salute", "Love", "Star", "Fly", "Shock", "Sad", "Angry", "Sleep", "Jump", "Walk")
        else -> listOf("Idle", "Walk", "Run", "Jump", "Sound")
    }

    fun normalize(id: String?): String =
        if (id != null && (id in ORDER || Regex("^g_[a-z0-9]{4,16}$").matches(id))) id else "cat"

    fun html(ctx: Context, file: String, animal: String, style: String = "normal"): String {
        val p = ctx.getSharedPreferences(FloatingPetService.PREFS_NAME, Context.MODE_PRIVATE)
        val unlocked = Gifts.unlockedAnimals(ctx).joinToString(",", "[", "]") { "\"$it\"" }
        val a = normalize(animal).let { if (isAvailable(ctx, it)) it else "cat" }
        var h = ctx.assets.open("cat3d/$file").bufferedReader(Charsets.UTF_8).use { it.readText() }
            .replace("__ANIMAL__", a)
            .replace("__STYLE__", normalizeStyle(style))
            .replace("__OUTFIT__", p.getInt(KEY_OUTFIT, 0).toString())
            .replace("__MASK__", p.getBoolean(KEY_MASK, false).toString())
            .replace("__UNLOCKED__", unlocked)
            .replace("__ONLINE__", Gifts.onlineJs(ctx))
            .replace("__RECIPES__", Recipes.json(ctx))
        if (file == "index.html") {
            // Halaman preview ikut tema warna aplikasi
            val t = YfTheme.current(ctx)
            fun x(c: Int) = t.hex(c)
            val css = "<style>html,body{background:${x(t.bg)}!important;color:${x(t.text)}}" +
                ".chip{background:${x(t.surface)};border-color:${x(t.border)};color:${x(t.muted)}}" +
                ".chip.active{border-color:${x(t.accent)};color:${x(t.accent)}}" +
                "#styles{background:${x(t.surface)}}.st{color:${x(t.muted)}}.st.active{background:${x(t.surface2)};color:${x(t.text)}}" +
                "button{background:${x(t.surface)};border-color:${x(t.border)};color:${x(t.text)}}" +
                "button.active{background:${x(t.accent)};border-color:${x(t.accent)};color:${x(t.onAccent)}}" +
                "#status{color:${x(t.text)};text-shadow:none}#hint,#credit{color:${x(t.muted)}}</style></head>"
            h = h.replace("</head>", css).replace("background:0x10131b", "background:0x" + x(t.bg).removePrefix("#"))
        }
        return h
    }

    /** Gambar kecil hewan untuk menu utama (assets/cat3d/thumbs/<id>_<gaya>.png), null = tidak ada. */
    fun thumbPath(ctx: Context, id: String, style: String): String? {
        Gifts.onlineChar(ctx, id)?.let { c ->
            val f = java.io.File(Gifts.charDir(ctx, c.key), "thumb.png")
            return if (c.hasThumb && f.exists()) android.net.Uri.fromFile(f).toString() else null
        }
        val path = "cat3d/thumbs/${normalize(id)}_${if (isChibi(ctx, id)) "normal" else normalizeStyle(style)}.png"
        return try { ctx.assets.open(path).close(); "file:///android_asset/$path" } catch (e: Exception) { null }
    }

    /** WebViewClient yang melayani /yf-local/... dari assets. */
    /**
     * [onGone]: dipanggil bila proses gambar WebView mati (mis. memori habis karena model terlalu berat).
     * Tanpa penanganan ini Android ikut menutup seluruh aplikasi.
     */
    fun client(ctx: Context, onGone: ((WebView) -> Unit)? = null): WebViewClient = object : WebViewClient() {
        override fun onRenderProcessGone(view: WebView?, detail: android.webkit.RenderProcessGoneDetail?): Boolean {
            val v = view ?: return true
            if (onGone != null) onGone(v)
            else {
                (v.parent as? android.view.ViewGroup)?.removeView(v)
                try { v.destroy() } catch (e: Exception) {}
            }
            return true
        }

        override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
            val url = request?.url ?: return null
            val path = url.path ?: return null
            if (url.host != "vinish-models.pages.dev" || !path.startsWith(LOCAL_PREFIX)) return null
            val rel = path.removePrefix(LOCAL_PREFIX)
            if (rel.contains("..")) return null
            return try {
                // Karakter gift online: /yf-local/gift/<key>/<file> dari penyimpanan aplikasi
                val gm = Regex("^gift/([a-z0-9]{4,16})/(model\\.glb|thumb\\.png|tex\\.(jpg|png|webp))$").matchEntire(rel)
                val stream = if (gm != null) java.io.File(Gifts.charDir(ctx, gm.groupValues[1]), gm.groupValues[2]).inputStream()
                    else ctx.assets.open("cat3d/$rel")
                val mime = when {
                    rel.endsWith(".js") -> "application/javascript"
                    rel.endsWith(".glb") -> "model/gltf-binary"
                    rel.endsWith(".json") || rel.endsWith(".gltf") -> "application/json"
                    rel.endsWith(".html") -> "text/html"
                    rel.endsWith(".png") -> "image/png"
                    rel.endsWith(".jpg") || rel.endsWith(".jpeg") -> "image/jpeg"
                    rel.endsWith(".webp") -> "image/webp"
                    else -> "application/octet-stream"
                }
                WebResourceResponse(mime, if (mime.startsWith("application/j") || mime == "text/html") "UTF-8" else null,
                    200, "OK", mapOf("Access-Control-Allow-Origin" to "*", "Cache-Control" to "max-age=86400"), stream)
            } catch (e: Exception) {
                WebResourceResponse("text/plain", "UTF-8", 404, "Not Found", emptyMap(), "".byteInputStream())
            }
        }
    }
}
