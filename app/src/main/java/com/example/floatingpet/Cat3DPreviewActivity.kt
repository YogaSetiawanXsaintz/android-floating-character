package com.example.floatingpet

import android.annotation.SuppressLint
import android.os.Bundle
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
