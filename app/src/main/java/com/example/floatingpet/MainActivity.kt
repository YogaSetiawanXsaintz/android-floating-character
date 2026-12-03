package com.example.floatingpet

import android.Manifest
import android.app.TimePickerDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.EditText
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import com.bumptech.glide.Glide
import com.bumptech.glide.signature.ObjectKey
import java.io.File
import java.io.IOException

/**
 * Activity utama yang bertugas:
 * 1. Mengecek & meminta izin overlay (SYSTEM_ALERT_WINDOW) via pengaturan.
 * 2. Menjalankan / menghentikan FloatingPetService.
 * 3. Memilih gambar/GIF karakter baru dari galeri (internal storage + SharedPreferences).
 * 4. Memilih suara kustom (.mp3/.wav) dari file picker (key: custom_sound_path).
 * 5. Slider "Ukuran Karakter" (50-300, default 150) -> SharedPreferences (key: pet_size),
 *    dan mengirim Intent ACTION_UPDATE_SIZE ke service agar ukuran langsung berubah.
 * 6. Kolom API key Chat AI (disimpan di HP) + status Chat AI.
 *
 * Tema: Dark Mode (#0D1117) dengan aksen neon (dibuat inline di activity_main.xml).
 */
class MainActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var chatStatus: TextView
    private lateinit var etApiKey: EditText
    private lateinit var etBaseUrl: EditText
    private lateinit var etModel: EditText
    private lateinit var reminderList: LinearLayout
    private lateinit var tvReminderEmpty: TextView
    private lateinit var imgPreview: ImageView
    private lateinit var btnPick: Button
    private lateinit var btnSound: Button
    private lateinit var btnStart: Button
    private lateinit var btnStop: Button
    private lateinit var tvSizeLabel: TextView
    private lateinit var sbSize: SeekBar

    private val prefs by lazy {
        getSharedPreferences(FloatingPetService.PREFS_NAME, MODE_PRIVATE)
    }

    /** Picker gambar (PNG/JPG/GIF) dari galeri. */
    private val pickImageLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) savePickedImageToInternal(uri)
        }

    /** Picker audio khusus (.mp3 / .wav). */
    private val pickSoundLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) savePickedSoundToInternal(uri)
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
        chatStatus = findViewById(R.id.chat_status)
        etApiKey = findViewById(R.id.et_api_key)
        etBaseUrl = findViewById(R.id.et_base_url)
        etModel = findViewById(R.id.et_model)
        reminderList = findViewById(R.id.reminder_list)
        tvReminderEmpty = findViewById(R.id.tv_reminder_empty)

        // Tombol gerak sendiri: langsung berlaku (service membaca setelan tiap kali akan bergerak)
        findViewById<SwitchCompat>(R.id.sw_auto_move).apply {
            isChecked = prefs.getBoolean(FloatingPetService.KEY_AUTO_MOVE, true)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean(FloatingPetService.KEY_AUTO_MOVE, checked).apply()
            }
        }

        // Pengingat: tambah lewat pilih jam -> isi teks
        findViewById<Button>(R.id.btn_add_reminder).setOnClickListener { pickReminderTime(null) }
        renderReminders()
        imgPreview = findViewById(R.id.img_preview)
        btnPick = findViewById(R.id.btn_pick)
        btnSound = findViewById(R.id.btn_sound)
        btnStart = findViewById(R.id.btn_start)
        btnStop = findViewById(R.id.btn_stop)
        tvSizeLabel = findViewById(R.id.tv_size_label)
        sbSize = findViewById(R.id.sb_size)

        btnStart.setOnClickListener {
            if (Settings.canDrawOverlays(this)) {
                startFloatingPet()
            } else {
                requestOverlayPermission()
            }
        }

        btnStop.setOnClickListener {
            stopService(Intent(this, FloatingPetService::class.java))
            Toast.makeText(this, getString(R.string.pet_stopped), Toast.LENGTH_SHORT).show()
        }

        btnPick.setOnClickListener { onPickCharacterClicked() }
        btnSound.setOnClickListener { openSoundPicker() }
        findViewById<Button>(R.id.btn_save_key).setOnClickListener { saveApiKey() }
        etApiKey.setText(prefs.getString(FloatingPetService.KEY_API_KEY, "").orEmpty())
        etBaseUrl.setText(FloatingPetService.resolveBaseUrl(this))
        etModel.setText(FloatingPetService.resolveModel(this))
        findViewById<Button>(R.id.btn_preset_zai).setOnClickListener {
            applyPreset(FloatingPetService.ZAI_BASE_URL, FloatingPetService.ZAI_MODEL)
        }
        findViewById<Button>(R.id.btn_preset_openrouter).setOnClickListener {
            applyPreset(FloatingPetService.OPENROUTER_BASE_URL, FloatingPetService.OPENROUTER_MODEL)
        }

        setupSizeSlider()
        loadPreview()
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
        loadPreview()
        showLastCrashIfAny()
    }

    /**
     * Jika karakter melayang sempat crash (hilang tiba-tiba), tampilkan error
     * terakhirnya di sini. Tekan "Salin" lalu kirim teksnya untuk dianalisis.
     */
    private fun showLastCrashIfAny() {
        val crash = prefs.getString(FloatingPetService.KEY_LAST_CRASH, null) ?: return
        prefs.edit().remove(FloatingPetService.KEY_LAST_CRASH).apply()
        AlertDialog.Builder(this)
            .setTitle(R.string.crash_title)
            .setMessage(crash.take(1500))
            .setPositiveButton(R.string.crash_copy) { _, _ ->
                val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("FloatingPet error", crash))
                Toast.makeText(this, getString(R.string.crash_copied), Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.crash_close, null)
            .show()
    }

    private fun refreshUi() {
        val granted = Settings.canDrawOverlays(this)
        statusText.text = getString(
            if (granted) R.string.status_granted else R.string.status_not_granted
        )
        btnStart.text = getString(
            if (granted) R.string.btn_show_pet else R.string.btn_grant_permission
        )
        refreshChatStatus()
    }

    /**
     * Simpan API key yang ditempel pengguna. Dikosongkan = kembali memakai key
     * bawaan build (jika ada). Disimpan di SharedPreferences (hanya di HP ini).
     */
    private fun saveApiKey() {
        val key = etApiKey.text.toString().filter { it in '!'..'~' }
        val baseUrl = etBaseUrl.text.toString().trim()
        val model = etModel.text.toString().trim()

        if (baseUrl.isNotEmpty() && !baseUrl.startsWith("https://") && !baseUrl.startsWith("http://")) {
            etBaseUrl.error = getString(R.string.base_url_invalid)
            return
        }
        // Peringatan umum: key OpenRouter (sk-or-...) tapi alamat bukan OpenRouter
        if (key.startsWith("sk-or-") && !baseUrl.contains("openrouter.ai")) {
            etBaseUrl.error = getString(R.string.openrouter_key_mismatch)
            return
        }

        prefs.edit()
            .putString(FloatingPetService.KEY_API_KEY, key)
            .putString(FloatingPetService.KEY_BASE_URL, baseUrl)
            .putString(FloatingPetService.KEY_MODEL, model)
            .apply()
        etApiKey.setText(key)
        etApiKey.clearFocus(); etBaseUrl.clearFocus(); etModel.clearFocus()
        val imm = getSystemService(INPUT_METHOD_SERVICE) as android.view.inputmethod.InputMethodManager
        imm.hideSoftInputFromWindow(etApiKey.windowToken, 0)
        Toast.makeText(
            this,
            getString(if (key.isEmpty()) R.string.api_key_cleared else R.string.api_key_saved),
            Toast.LENGTH_SHORT
        ).show()
        refreshChatStatus()
    }

    // =====================================================================
    // Pengingat dari kucing: daftar + tambah / ubah / hapus / aktif-nonaktif
    // =====================================================================

    /** Gambar ulang daftar pengingat dari penyimpanan. */
    private fun renderReminders() {
        val reminders = ReminderStore.load(this)
        reminderList.removeAllViews()
        tvReminderEmpty.visibility = if (reminders.isEmpty()) android.view.View.VISIBLE else android.view.View.GONE
        val dp = resources.displayMetrics.density

        reminders.forEach { reminder ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundResource(R.drawable.bg_chat_input)
                setPadding((8 * dp).toInt(), (4 * dp).toInt(), (4 * dp).toInt(), (4 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = (6 * dp).toInt() }
            }

            // Aktif / nonaktif tanpa menghapus
            val check = CheckBox(this).apply {
                isChecked = reminder.enabled
                buttonTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#00E5FF"))
                setOnCheckedChangeListener { _, checked ->
                    updateReminder(reminder.copy(enabled = checked))
                }
            }

            // Jam + teks; diketuk untuk mengubah
            val label = TextView(this).apply {
                text = "${reminder.timeLabel()}  •  ${reminder.text}"
                setTextColor(if (reminder.enabled) Color.WHITE else Color.parseColor("#8B949E"))
                textSize = 14f
                setPadding((4 * dp).toInt(), (10 * dp).toInt(), (4 * dp).toInt(), (10 * dp).toInt())
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { askReminderText(reminder, reminder.hour, reminder.minute) }
            }

            val delete = Button(this).apply {
                text = getString(R.string.reminder_delete)
                isAllCaps = false
                textSize = 12f
                setTextColor(Color.WHITE)
                backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#B3261E"))
                setOnClickListener { deleteReminder(reminder) }
            }

            row.addView(check)
            row.addView(label)
            row.addView(delete)
            reminderList.addView(row)
        }
    }

    /** Langkah 1: pilih jam (24 jam). existing = null berarti pengingat baru. */
    private fun pickReminderTime(existing: Reminder?) {
        val startHour = existing?.hour ?: 7
        val startMinute = existing?.minute ?: 0
        TimePickerDialog(this, { _, hour, minute ->
            askReminderText(existing, hour, minute)
        }, startHour, startMinute, true).show()
    }

    /** Langkah 2: isi / ubah teks pengingat. */
    private fun askReminderText(existing: Reminder?, hour: Int, minute: Int) {
        val timeLabel = Reminder(0, hour, minute, "").timeLabel()
        val dp = resources.displayMetrics.density
        val input = EditText(this).apply {
            setText(existing?.text ?: getString(R.string.reminder_default_text))
            hint = getString(R.string.reminder_text_hint)
            setSelection(text.length)
            maxLines = 3
        }
        val container = LinearLayout(this).apply {
            setPadding((20 * dp).toInt(), (8 * dp).toInt(), (20 * dp).toInt(), 0)
            addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        val builder = AlertDialog.Builder(this)
            .setTitle(getString(R.string.reminder_dialog_title, timeLabel))
            .setView(container)
            .setPositiveButton(R.string.reminder_save, null) // diatur di bawah agar bisa validasi
            .setNegativeButton(R.string.reminder_cancel, null)
        if (existing != null) {
            // Saat mengubah: tombol tengah untuk mengganti jam
            builder.setNeutralButton(R.string.reminder_change_time) { _, _ -> pickReminderTime(existing) }
        }
        val dialog = builder.create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val text = input.text.toString().trim()
                if (text.isEmpty()) {
                    input.error = getString(R.string.reminder_empty_text)
                    return@setOnClickListener
                }
                val updated = existing?.copy(hour = hour, minute = minute, text = text)
                    ?: Reminder(System.currentTimeMillis(), hour, minute, text, true)
                updateReminder(updated)
                Toast.makeText(this, getString(R.string.reminder_saved, updated.timeLabel()), Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
        }
        dialog.show()
    }

    /** Simpan (tambah baru atau ganti yang id-nya sama) lalu gambar ulang daftar. */
    private fun updateReminder(reminder: Reminder) {
        val list = ReminderStore.load(this)
        val index = list.indexOfFirst { it.id == reminder.id }
        if (index >= 0) list[index] = reminder else list.add(reminder)
        ReminderStore.save(this, list)
        reminderList.post { renderReminders() }
    }

    private fun deleteReminder(reminder: Reminder) {
        val list = ReminderStore.load(this).filterNot { it.id == reminder.id }
        ReminderStore.save(this, list)
        renderReminders()
        Toast.makeText(this, getString(R.string.reminder_deleted), Toast.LENGTH_SHORT).show()
    }

    /** Isi kolom alamat & model dengan preset penyedia AI (belum disimpan). */
    private fun applyPreset(baseUrl: String, model: String) {
        etBaseUrl.setText(baseUrl)
        etModel.setText(model)
        etBaseUrl.error = null
        Toast.makeText(this, getString(R.string.preset_filled), Toast.LENGTH_SHORT).show()
    }

    /** Status Chat AI: aktif bila ada API key (isian di aplikasi atau bawaan build). */
    private fun refreshChatStatus() {
        val ready = FloatingPetService.resolveApiKey(this).isNotBlank()
        chatStatus.text = getString(
            if (ready) R.string.chat_status_ready else R.string.chat_status_no_key
        )
        chatStatus.setTextColor(
            if (ready) Color.parseColor("#00E676") else Color.parseColor("#FF7B72")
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
            filesDir.listFiles()
                ?.filter { it.name.startsWith(PET_CUSTOM_PREFIX) }
                ?.forEach { it.delete() }

            val outFile = File(filesDir, "$PET_CUSTOM_PREFIX.$ext")
            contentResolver.openInputStream(uri)?.use { input ->
                outFile.outputStream().use { output -> input.copyTo(output) }
            } ?: throw IOException("Tidak dapat membuka gambar dari picker")

            prefs.edit()
                .putString(FloatingPetService.KEY_CUSTOM_PET_PATH, outFile.absolutePath)
                .apply()

            Glide.with(this).load(outFile)
                .signature(ObjectKey(outFile.lastModified()))
                .into(imgPreview)
            Toast.makeText(this, getString(R.string.pick_saved), Toast.LENGTH_LONG).show()

            // Jika karakter sedang melayang, perintahkan service memuat ulang gambar
            if (FloatingPetService.isRunning) {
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

    // =====================================================================
    // Fitur: Ganti Suara (.mp3 / .wav)
    // =====================================================================

    private fun openSoundPicker() {
        // File picker bawaan Android; filter file audio
        pickSoundLauncher.launch("audio/*")
    }

    /** Salin file suara ke internal storage, simpan path-nya ke SharedPreferences. */
    private fun savePickedSoundToInternal(uri: Uri) {
        val mime = contentResolver.getType(uri)
        if (mime != null && !mime.startsWith("audio/")) {
            Toast.makeText(this, getString(R.string.sound_not_audio), Toast.LENGTH_SHORT).show()
            return
        }
        val ext = if (mime != null && mime.contains("wav")) "wav" else "mp3"

        try {
            // Hapus file suara kustom lama agar tidak menumpuk
            filesDir.listFiles()
                ?.filter { it.name.startsWith(SOUND_CUSTOM_PREFIX) }
                ?.forEach { it.delete() }

            val outFile = File(filesDir, "$SOUND_CUSTOM_PREFIX.$ext")
            contentResolver.openInputStream(uri)?.use { input ->
                outFile.outputStream().use { output -> input.copyTo(output) }
            } ?: throw IOException("Tidak dapat membuka file audio dari picker")

            prefs.edit()
                .putString(FloatingPetService.KEY_CUSTOM_SOUND_PATH, outFile.absolutePath)
                .apply()

            Toast.makeText(this, getString(R.string.sound_saved), Toast.LENGTH_LONG).show()
            // Tidak perlu reload service: suara dibaca setiap kali karakter di-tap
        } catch (e: Exception) {
            Log.e(TAG, "Gagal menyimpan suara", e)
            Toast.makeText(this, getString(R.string.sound_failed), Toast.LENGTH_SHORT).show()
        }
    }

    // =====================================================================
    // Fitur: Slider Ukuran Karakter (50-300, default 150)
    // =====================================================================

    private fun setupSizeSlider() {
        val saved = prefs.getInt(FloatingPetService.KEY_PET_SIZE, FloatingPetService.DEFAULT_PET_SIZE)
        sbSize.progress = (saved - MIN_SIZE).coerceIn(0, MAX_SIZE - MIN_SIZE)
        updateSizeLabel(saved)

        sbSize.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val pct = (progress + MIN_SIZE).coerceIn(MIN_SIZE, MAX_SIZE)
                updateSizeLabel(pct)
                // Simpan setiap perubahan ke SharedPreferences
                prefs.edit().putInt(FloatingPetService.KEY_PET_SIZE, pct).apply()
                // Langsung terapkan ke karakter yang sedang melayang
                if (fromUser && FloatingPetService.isRunning) {
                    startService(
                        Intent(this@MainActivity, FloatingPetService::class.java)
                            .setAction(FloatingPetService.ACTION_UPDATE_SIZE)
                    )
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit

            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
    }

    private fun updateSizeLabel(pct: Int) {
        tvSizeLabel.text = getString(R.string.size_label_fmt, pct)
    }

    // =====================================================================
    // Izin overlay & start service
    // =====================================================================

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
        moveTaskToBack(true)
    }

    companion object {
        private const val TAG = "MainActivity"
        private const val PET_CUSTOM_PREFIX = "pet_custom"
        private const val SOUND_CUSTOM_PREFIX = "sound_custom"
        private const val MIN_SIZE = 50   // ukuran minimum (50%)
        private const val MAX_SIZE = 300  // ukuran maksimum (300%)
    }
}
