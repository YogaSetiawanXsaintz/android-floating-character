package com.example.floatingpet

import android.annotation.SuppressLint
import android.os.Bundle
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.appcompat.app.AppCompatActivity

/**
 * Preview 3D interaktif untuk model kucing GLB.
 * Render menggunakan WebGL/Three.js di WebView agar tidak mengubah toolchain
 * Gradle/Kotlin aplikasi yang sudah ada.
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
            loadUrl("file:///android_asset/cat3d/index.html")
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
