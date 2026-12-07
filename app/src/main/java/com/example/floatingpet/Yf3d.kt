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

    val ORDER = listOf("cat", "pug", "fox", "pig", "llama", "cow", "horse", "duck")

    fun name(id: String): String = when (id) {
        "pug" -> "Anjing Pug"
        "fox" -> "Rubah"
        "pig" -> "Babi"
        "llama" -> "Llama"
        "cow" -> "Sapi"
        "horse" -> "Kuda"
        "duck" -> "Bebek"
        else -> "Kucing"
    }

    fun sound(id: String): String = when (id) {
        "pug" -> "Guk guk!"
        "fox" -> "Yip!"
        "pig" -> "Oink oink!"
        "llama" -> "Mmmh!"
        "cow" -> "Mooo!"
        "horse" -> "Hiiih!"
        "duck" -> "Kwek kwek!"
        else -> "Meong!"
    }

    /** Efek animasi yang dimiliki tiap hewan (sama dengan daftar fx di yf3d.js). */
    fun effects(id: String): List<String> = when (id) {
        "cat" -> listOf("Idle", "Walk", "Trot", "Run", "Sit", "Meow")
        "fox" -> listOf("Idle", "Look", "Walk", "Run", "Jump", "Eat")
        else -> listOf("Idle", "Walk", "Run", "Jump", "Sound")
    }

    fun normalize(id: String?): String = if (id != null && id in ORDER) id else "cat"

    fun html(ctx: Context, file: String, animal: String): String =
        ctx.assets.open("cat3d/$file").bufferedReader(Charsets.UTF_8).use { it.readText() }
            .replace("__ANIMAL__", normalize(animal))

    /** WebViewClient yang melayani /yf-local/... dari assets. */
    fun client(ctx: Context): WebViewClient = object : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? {
            val url = request?.url ?: return null
            val path = url.path ?: return null
            if (url.host != "vinish-models.pages.dev" || !path.startsWith(LOCAL_PREFIX)) return null
            val rel = path.removePrefix(LOCAL_PREFIX)
            if (rel.contains("..")) return null
            return try {
                val stream = ctx.assets.open("cat3d/$rel")
                val mime = when {
                    rel.endsWith(".js") -> "application/javascript"
                    rel.endsWith(".glb") -> "model/gltf-binary"
                    rel.endsWith(".json") || rel.endsWith(".gltf") -> "application/json"
                    rel.endsWith(".html") -> "text/html"
                    rel.endsWith(".png") -> "image/png"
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
