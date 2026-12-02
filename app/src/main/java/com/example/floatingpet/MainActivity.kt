package com.example.floatingpet

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

/**
 * Activity utama yang bertugas:
 * 1. Mengecek apakah izin overlay (SYSTEM_ALERT_WINDOW) sudah diberikan.
 * 2. Mengarahkan pengguna ke pengaturan izin bila belum diberikan.
 * 3. Menjalankan / menghentikan FloatingPetService.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var btnStart: Button
    private lateinit var btnStop: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.status_text)
        btnStart = findViewById(R.id.btn_start)
        btnStop = findViewById(R.id.btn_stop)

        btnStart.setOnClickListener {
            if (Settings.canDrawOverlays(this)) {
                startFloatingPet()
            } else {
                // Izin belum ada -> arahkan ke halaman pengaturan izin overlay
                requestOverlayPermission()
            }
        }

        btnStop.setOnClickListener {
            stopService(Intent(this, FloatingPetService::class.java))
            Toast.makeText(this, getString(R.string.pet_stopped), Toast.LENGTH_SHORT).show()
        }
    }

    override fun onResume() {
        super.onResume()
        // Dipanggil ulang setelah user kembali dari halaman pengaturan izin
        refreshUi()
    }

    private fun refreshUi() {
        val granted = Settings.canDrawOverlays(this)
        statusText.text = getString(
            if (granted) R.string.status_granted else R.string.status_not_granted
        )
        btnStart.text = getString(
            if (granted) R.string.btn_show_pet else R.string.btn_grant_permission
        )
    }

    /** Arahkan pengguna ke halaman izin overlay khusus untuk aplikasi ini. */
    private fun requestOverlayPermission() {
        Toast.makeText(this, getString(R.string.permission_hint), Toast.LENGTH_LONG).show()
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        startActivity(intent)
    }

    private fun startFloatingPet() {
        startService(Intent(this, FloatingPetService::class.java))
        Toast.makeText(this, getString(R.string.pet_started), Toast.LENGTH_SHORT).show()
        // Minimize aplikasi agar karakter terlihat melayang di atas aplikasi lain
        moveTaskToBack(true)
    }
}
