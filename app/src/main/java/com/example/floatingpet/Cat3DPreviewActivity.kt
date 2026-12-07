package com.example.floatingpet

import android.annotation.SuppressLint
import android.os.Bundle
import android.content.Intent
import android.widget.Button
import android.widget.Toast
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.appcompat.app.AppCompatActivity

/**
 * Preview 3D interaktif untuk model kucing GLB.
 *
 * HTML tetap dibaca dari assets lokal, tetapi diberi base origin HTTPS yang
 * sama dengan host model GLB. Ini menghindari request GLB dari origin file://
 * (Origin: null), yang sering ditolak oleh kebijakan CORS server.
 */
class Cat3DPreviewActivity : AppCompatActivity() {
    private var preview: WebView? = null

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_cat_3d_preview)

        findViewById<Button>(R.id.btn_use_3d_cat).setOnClickListener {
            getSharedPreferences(FloatingPetService.PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putString(FloatingPetService.KEY_CHARACTER_MODE, FloatingPetService.MODE_3D)
                .apply()
            if (FloatingPetService.isRunning) {
                startService(Intent(this, FloatingPetService::class.java)
                    .setAction(FloatingPetService.ACTION_RELOAD_IMAGE))
            }
            Toast.makeText(this, "Kucing 3D sekarang menjadi karakter aktif.", Toast.LENGTH_LONG).show()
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

            val html = assets.open("cat3d/index.html").bufferedReader(Charsets.UTF_8).use { it.readText() }
            // Beri halaman origin HTTPS host model agar permintaan GLB bersifat same-origin.
            loadDataWithBaseURL(
                "https://vinish-models.pages.dev/",
                html,
                "text/html",
                "UTF-8",
                null
            )
        }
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
