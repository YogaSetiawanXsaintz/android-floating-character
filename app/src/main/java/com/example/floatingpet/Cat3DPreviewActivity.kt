package com.example.floatingpet

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.Button
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

/**
 * Preview & Atur Animasi Karakter 3D: pilih hewan (kucing, pug, rubah, babi, llama,
 * sapi, kuda, bebek), putar/zoom, coba animasinya, lalu jadikan karakter aktif.
 */
class Cat3DPreviewActivity : AppCompatActivity() {
    private var preview: WebView? = null
    @Volatile private var selected = "cat"
    @Volatile private var style = "normal"
    @Volatile private var outfit = 0
    @Volatile private var mask = false

    @SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_cat_3d_preview)
        val prefs = getSharedPreferences(FloatingPetService.PREFS_NAME, MODE_PRIVATE)
        selected = Yf3d.normalize(prefs.getString(FloatingPetService.KEY_ANIMAL, "cat"))
        style = Yf3d.normalizeStyle(prefs.getString(FloatingPetService.KEY_STYLE, "normal"))
        outfit = prefs.getInt(Yf3d.KEY_OUTFIT, 0)
        mask = prefs.getBoolean(Yf3d.KEY_MASK, false)
        // Dibuka dari menu Kode Gift: langsung tampilkan karakter yang baru terbuka
        intent.getStringExtra(EXTRA_ANIMAL)?.let { if (Yf3d.isAvailable(this, it)) selected = it }

        findViewById<Button>(R.id.btn_use_3d_cat).setOnClickListener {
            val animal = selected
            val st = style
            prefs.edit()
                .putString(FloatingPetService.KEY_STYLE, st)
                .putInt(Yf3d.KEY_OUTFIT, outfit)
                .putBoolean(Yf3d.KEY_MASK, mask)
                .putString(FloatingPetService.KEY_CHARACTER_MODE, FloatingPetService.MODE_3D)
                .putString(FloatingPetService.KEY_ANIMAL, animal)
                .apply()
            if (FloatingPetService.isRunning) {
                startService(Intent(this, FloatingPetService::class.java)
                    .setAction(FloatingPetService.ACTION_RELOAD_IMAGE))
            }
            val label = if (Yf3d.isChibi(this, animal)) Yf3d.name(this, animal) else "${Yf3d.name(this, animal)} (${Yf3d.styleName(st)})"
            Toast.makeText(this, "$label sekarang menjadi karakter aktif.", Toast.LENGTH_LONG).show()
            finish()
        }

        preview = findViewById(R.id.cat_3d_webview)
        preview?.apply {
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            setLayerType(android.view.View.LAYER_TYPE_HARDWARE, null)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = true
            settings.allowContentAccess = true
            settings.cacheMode = WebSettings.LOAD_DEFAULT
            webChromeClient = WebChromeClient()
            webViewClient = Yf3d.client(this@Cat3DPreviewActivity) { dead ->
                // model terlalu berat untuk HP ini: tutup pratinjau, jangan sampai aplikasi ikut mati
                (dead.parent as? android.view.ViewGroup)?.removeView(dead)
                try { dead.destroy() } catch (e: Exception) {}
                preview = null
                android.widget.Toast.makeText(this@Cat3DPreviewActivity, R.string.render_gone_preview, android.widget.Toast.LENGTH_LONG).show()
                finish()
            }
            addJavascriptInterface(object {
                @JavascriptInterface fun onAnimal(id: String) { selected = Yf3d.normalize(id) }
                @JavascriptInterface fun onStyle(st: String) { style = Yf3d.normalizeStyle(st) }
                @JavascriptInterface fun onOutfit(i: Int) { outfit = i }
                @JavascriptInterface fun onMask(on: Boolean) { mask = on }
                @JavascriptInterface fun onBounds(json: String) {}
                @JavascriptInterface fun openGift(x: String) { runOnUiThread { startActivity(android.content.Intent(this@Cat3DPreviewActivity, GiftActivity::class.java)) } }
            }, "YFAndroid")
            loadDataWithBaseURL(Yf3d.BASE_URL, Yf3d.html(this@Cat3DPreviewActivity, "index.html", selected, style),
                "text/html", "UTF-8", null)
        }
    }

    companion object {
        const val EXTRA_ANIMAL = "extra_animal"
    }

    override fun onDestroy() {
        preview?.apply {
            stopLoading()
            loadUrl("about:blank")
            removeAllViews()
            destroy()
        }
        preview = null
        super.onDestroy()
    }
}
