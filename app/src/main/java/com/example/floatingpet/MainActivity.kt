package com.example.floatingpet

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.bumptech.glide.Glide
import com.bumptech.glide.signature.ObjectKey
import java.io.File
import java.io.IOException

/**
 * Activity utama yang bertugas:
 * 1. Mengecek apakah izin overlay (SYSTEM_ALERT_WINDOW) sudah diberikan, dan
 *    mengarahkan pengguna ke pengaturan izin bila belum diberikan.
 * 2. Menjalankan / menghentikan FloatingPetService.
 * 3. Memilih gambar/GIF karakter baru dari galeri (Image Picker bawaan Android),
 *    menyimpannya ke internal storage, lalu menyimpan path-nya ke SharedPreferences.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var imgPreview: ImageView
    private lateinit var btnPick: Button
    private lateinit var btnStart: Button
    private lateinit var btnStop: Button

    private val prefs by lazy {
        getSharedPreferences(FloatingPetService.PREFS_NAME, MODE_PRIVATE)
    }

    /** Image Picker bawaan Android (Galeri Foto) — filter hanya gambar (PNG/JPG/GIF/WebP). */
    private val pickImageLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) savePickedImageToInternal(uri)
        }

    /** Request izin galeri secara dinamis (Android 13+: READ_MEDIA_IMAGES). */
    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            // Picker sistem tetap bisa dibuka tanpa izin, jadi lanjutkan apa pun hasilnya
            openImagePicker()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.status_text)
        imgPreview = findViewById(R.id.img_preview)
        btnPick = findViewById(R.id.btn_pick)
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

        btnPick.setOnClickListener { onPickCharacterClicked() }

        loadPreview()
    }

    override fun onResume() {
        super.onResume()
        // Dipanggil ulang setelah user kembali dari halaman pengaturan izin / picker
        refreshUi()
        loadPreview()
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

    /** Preview karakter aktif di layar utama (GIF ikut dianimasikan oleh Glide). */
    private fun loadPreview() {
        val customPath = prefs.getString(FloatingPetService.KEY_CUSTOM_PET_PATH, null)
        if (customPath != null && File(customPath).exists()) {
            val file = File(customPath)
            Glide.with(this).load(file)
                .signature(ObjectKey(file.lastModified()))
                .into(imgPreview)
        } else {
            Glide.with(this).load(R.drawable.pet).into(imgPreview)
        }
    }

    // =====================================================================
    // Fitur: Pilih Karakter Baru dari Galeri
    // =====================================================================

    private fun onPickCharacterClicked() {
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            needed.add(Manifest.permission.READ_MEDIA_IMAGES)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            needed.add(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED)
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            needed.add(Manifest.permission.READ_EXTERNAL_STORAGE)
        }
        val denied = needed.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (denied.isEmpty()) {
            openImagePicker()
        } else {
            // Izin diminta dinamis untuk Android 13+ (dan versi lama)
            permissionLauncher.launch(denied.toTypedArray())
        }
    }

    private fun openImagePicker() {
        pickImageLauncher.launch("image/*")
    }

    /** Salin gambar pilihan pengguna ke internal storage, simpan path ke SharedPreferences. */
    private fun savePickedImageToInternal(uri: Uri) {
        val mime = contentResolver.getType(uri)
        val ext = when (mime) {
            "image/gif" -> "gif"
            "image/jpeg" -> "jpg"
            "image/png" -> "png"
            "image/webp" -> "webp"
            else -> sniffImageExtension(uri) // fallback: deteksi dari magic bytes file
        }
        val declaredImage = mime != null && mime.startsWith("image/")
        if (!declaredImage && ext == null) {
            Toast.makeText(this, getString(R.string.pick_not_image), Toast.LENGTH_SHORT).show()
            return
        }

        try {
            // Hapus file kustom lama agar tidak menumpuk
            filesDir.listFiles()
                ?.filter { it.name.startsWith(PET_CUSTOM_PREFIX) }
                ?.forEach { it.delete() }

            val outFile = File(filesDir, "$PET_CUSTOM_PREFIX.$ext")
            contentResolver.openInputStream(uri)?.use { input ->
                outFile.outputStream().use { output -> input.copyTo(output) }
            } ?: throw IOException("Tidak dapat membuka gambar dari picker")

            // Simpan path ke SharedPreferences (dibaca oleh FloatingPetService)
            prefs.edit()
                .putString(FloatingPetService.KEY_CUSTOM_PET_PATH, outFile.absolutePath)
                .apply()

            Glide.with(this).load(outFile)
                .signature(ObjectKey(outFile.lastModified()))
                .into(imgPreview)
            Toast.makeText(this, getString(R.string.pick_saved), Toast.LENGTH_LONG).show()

            // Jika karakter sedang melayang, perintahkan service memuat ulang gambar
            if (Settings.canDrawOverlays(this)) {
                startService(
                    Intent(this, FloatingPetService::class.java)
                        .setAction(FloatingPetService.ACTION_RELOAD_IMAGE)
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Gagal menyimpan gambar", e)
            Toast.makeText(this, getString(R.string.pick_failed), Toast.LENGTH_SHORT).show()
        }
    }

    /** Deteksi tipe gambar dari header file (GIF87a/GIF89a, PNG, WebP, JPEG). */
    private fun sniffImageExtension(uri: Uri): String? = try {
        contentResolver.openInputStream(uri)?.use { input ->
            val header = ByteArray(12)
            val read = input.read(header)
            val h = header.copyOf(read)
            when {
                read >= 6 && String(h, 0, 6) == "GIF87a" -> "gif"
                read >= 6 && String(h, 0, 6) == "GIF89a" -> "gif"
                read >= 4 && h[0] == 0x89.toByte() && h[1] == 'P'.code.toByte()
                        && h[2] == 'N'.code.toByte() && h[3] == 'G'.code.toByte() -> "png"
                read >= 12 && String(h, 0, 4) == "RIFF" && String(h, 8, 4) == "WEBP" -> "webp"
                read >= 2 && h[0] == 0xFF.toByte() && h[1] == 0xD8.toByte() -> "jpg"
                else -> null
            }
        }
    } catch (e: IOException) {
        Log.e(TAG, "Gagal membaca header file", e)
        null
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

    companion object {
        private const val TAG = "MainActivity"
        private const val PET_CUSTOM_PREFIX = "pet_custom"
    }
}
