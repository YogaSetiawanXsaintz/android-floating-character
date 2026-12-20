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
class HomeActivity : AppCompatActivity() {

    private lateinit var statusText: TextView
    private lateinit var chatStatus: TextView
    private lateinit var imgPreview: ImageView
    private lateinit var swPet: androidx.appcompat.widget.SwitchCompat
    private lateinit var tvCharName: TextView
    private lateinit var tvCharStyle: TextView
    /** true saat sakelar diubah dari kode (bukan oleh jari pengguna). */
    private var settingSwitch = false
    private lateinit var updateChecker: UpdateChecker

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
        // Pastikan semua pengingat terjadwal di alarm sistem (juga pengingat lama dari versi sebelumnya)
        ReminderScheduler.scheduleAll(this)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.status_text)
        chatStatus = findViewById(R.id.chat_status)
        imgPreview = findViewById(R.id.img_preview)
        tvCharName = findViewById(R.id.tv_char_name)
        tvCharStyle = findViewById(R.id.tv_char_style)
        swPet = findViewById(R.id.sw_pet)
        findViewById<android.view.View>(R.id.btn_cat_3d_preview).setOnClickListener {
            startActivity(Intent(this, Cat3DPreviewActivity::class.java))
        }
        // Kartu karakter: ketuk = buka halaman Pilih 3D
        findViewById<android.view.View>(R.id.card_character).setOnClickListener {
            startActivity(Intent(this, Cat3DPreviewActivity::class.java))
        }

        // Versi aplikasi + cek update (otomatis saat dibuka, atau ketuk tulisan versi)
        updateChecker = UpdateChecker(this)
        findViewById<TextView>(R.id.tv_version).apply {
            text = getString(R.string.update_version_fmt, BuildConfig.VERSION_NAME)
            setOnClickListener { updateChecker.check(manual = true) }
            // tekan lama: buka catatan error (untuk dikirim ke pembuat)
            setOnLongClickListener { showCrashLog(force = true); true }
        }
        // Banner "Update tersedia" di paling atas menu utama
        val banner = findViewById<TextView>(R.id.tv_update_banner)
        banner.setOnClickListener { updateChecker.showAvailable() }
        updateChecker.onAvailable = { r ->
            banner.visibility = if (r != null) android.view.View.VISIBLE else android.view.View.GONE
            if (r != null) banner.text = getString(R.string.update_banner_fmt, "1.${r.code}")
        }
        updateChecker.check(manual = false)

        // Notifikasi pesan / sapaan / update walau aplikasi ditutup
        NotifyCenter.apply(this)
        askNotificationOnce()
        findViewById<android.view.View>(R.id.btn_notif).setOnClickListener {
            startActivity(Intent(this, NotifySettingsActivity::class.java))
        }

        // Sakelar di kartu karakter: tampilkan / sembunyikan karakter melayang
        swPet.setOnCheckedChangeListener { _, checked ->
            if (settingSwitch) return@setOnCheckedChangeListener
            if (checked) {
                if (Settings.canDrawOverlays(this)) {
                    startFloatingPet()
                } else {
                    setSwitch(false)
                    requestOverlayPermission()
                }
            } else {
                FloatingPetService.stopByUser = true
                stopService(Intent(this, FloatingPetService::class.java))
                Toast.makeText(this, getString(R.string.pet_stopped), Toast.LENGTH_SHORT).show()
            }
            refreshStateText(checked && Settings.canDrawOverlays(this))
        }

        findViewById<android.view.View>(R.id.btn_pick).setOnClickListener { onPickCharacterClicked() }
        findViewById<android.view.View>(R.id.btn_sound).setOnClickListener { openSoundPicker() }
        // Pengaturan Chat AI (OpenRouter) dipindah ke halaman sendiri yang dikunci PIN
        findViewById<android.view.View>(R.id.btn_ai_settings).setOnClickListener {
            startActivity(Intent(this, AiSettingsActivity::class.java))
        }
        // Ukuran, gerak, warna, teks interaktif & pengingat -> halaman Efek & Interaksi
        findViewById<android.view.View>(R.id.btn_streak).setOnClickListener {
            startActivity(Intent(this, StreakActivity::class.java))
        }
        findViewById<android.view.View>(R.id.btn_moments).setOnClickListener {
            startActivity(Intent(this, MomentsActivity::class.java))
        }
        findViewById<android.view.View>(R.id.btn_gift).setOnClickListener {
            startActivity(Intent(this, GiftActivity::class.java))
        }
        findViewById<android.view.View>(R.id.btn_theme).setOnClickListener {
            startActivity(Intent(this, ThemeActivity::class.java))
        }
        // Simpan warna tema ke room (tema kembar) setiap aplikasi dibuka
        RoomClient.setTheme(this, YfTheme.current(this).id) {}
        findViewById<android.view.View>(R.id.btn_effects).setOnClickListener {
            startActivity(Intent(this, EffectsActivity::class.java))
        }

        loadPreview()
        handleNotifIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
        loadPreview()
        showLastCrashIfAny()
        askVibrationOnce()
        updateChecker.onResume() // lanjut pasang update setelah izin diberikan
        // Gift online yang sudah dibuka: unduh versi baru bila pembuat memperbaruinya
        Recipes.sync(this) // resep efek terbaru dari panel pembuat (tanpa update APK)
        Gifts.sync(this) {
            refreshUi(); loadPreview()
            if (FloatingPetService.isRunning) startService(Intent(this, FloatingPetService::class.java)
                .setAction(FloatingPetService.ACTION_RELOAD_IMAGE))
        }
    }

    /**
     * Sekali saja: tawarkan untuk mematikan getar saat karakter disentuh.
     * Bisa diubah lagi kapan saja di Efek & Interaksi -> Sentuhan.
     */
    private fun askVibrationOnce() {
        if (prefs.getBoolean(FloatingPetService.KEY_VIBRATE_PROMPTED, false)) return
        prefs.edit().putBoolean(FloatingPetService.KEY_VIBRATE_PROMPTED, true).apply()
        AlertDialog.Builder(this)
            .setTitle(R.string.vibrate_prompt_title)
            .setMessage(R.string.vibrate_prompt_message)
            .setPositiveButton(R.string.vibrate_prompt_off) { _, _ ->
                prefs.edit().putBoolean(FloatingPetService.KEY_VIBRATE, false).apply()
                Toast.makeText(this, getString(R.string.vibrate_turned_off), Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.vibrate_prompt_later, null)
            .show()
    }

    /**
     * Jika karakter melayang sempat crash (hilang tiba-tiba), tampilkan error
     * terakhirnya di sini. Tekan "Salin" lalu kirim teksnya untuk dianalisis.
     */
    private fun showLastCrashIfAny() {
        // pindahkan catatan lama (versi sebelumnya) ke catatan baru
        prefs.getString(FloatingPetService.KEY_LAST_CRASH, null)?.let {
            prefs.edit().remove(FloatingPetService.KEY_LAST_CRASH).apply()
        }
        CrashLog.collectExitReasons(this)
        CrashLog.flush(this)
        showCrashLog(force = false)
    }

    /** Catatan error: muncul sendiri bila ada yang baru, atau lewat tekan lama tulisan versi. */
    private fun showCrashLog(force: Boolean) {
        if (!force && !CrashLog.hasUnread(this)) return
        CrashLog.collectExitReasons(this)
        val log = CrashLog.text(this)
        CrashLog.markRead(this)
        if (log.isBlank()) {
            Toast.makeText(this, getString(R.string.crash_none), Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.crash_title)
            .setMessage(getString(R.string.crash_hint_auto) + "\n\n" + log.take(2500))
            .setPositiveButton(R.string.crash_copy) { _, _ ->
                val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Your Friends error", log))
                Toast.makeText(this, getString(R.string.crash_copied), Toast.LENGTH_SHORT).show()
            }
            .setNeutralButton(R.string.crash_clear) { _, _ -> CrashLog.clear(this) }
            .setNegativeButton(R.string.crash_close, null)
            .show()
    }

    private fun refreshUi() {
        val running = FloatingPetService.isRunning && Settings.canDrawOverlays(this)
        setSwitch(running)
        refreshStateText(running)
        refreshChatStatus()
        findViewById<TextView>(R.id.tv_theme_name).text = YfTheme.current(this).name
        val tg = Moments.together(Moments.cached(this).since)
        findViewById<TextView>(R.id.tv_moments_sub).text = if (tg != null) getString(R.string.mom_sub_fmt, tg[0]) else ""
        findViewById<TextView>(R.id.tv_gift_sub).text =
            getString(R.string.menu_gift_sub_fmt, Gifts.unlockedGifts(this).size)
    }

    private fun setSwitch(on: Boolean) {
        settingSwitch = true
        swPet.isChecked = on
        settingSwitch = false
    }

    private fun refreshStateText(running: Boolean) {
        statusText.text = getString(
            when {
                running -> R.string.menu_state_on
                !Settings.canDrawOverlays(this) -> R.string.menu_state_no_permission
                else -> R.string.menu_state_off
            }
        )
        val th = YfTheme.current(this)
        statusText.setTextColor(if (running) th.accent else th.muted)
    }

    /** Status Chat AI: aktif bila ada API key (isian di aplikasi atau bawaan build). */
    private fun refreshChatStatus() {
        val ready = FloatingPetService.resolveApiKey(this).isNotBlank()
        chatStatus.text = getString(if (ready) R.string.menu_chat_on else R.string.menu_chat_off)
        chatStatus.setTextColor(
            if (ready) YfTheme.current(this).ok else Color.parseColor("#FF7B72")
        )
    }

    /** Preview karakter aktif di layar utama (GIF ikut dianimasikan oleh Glide). */
    private fun loadPreview() {
        val customPath = prefs.getString(FloatingPetService.KEY_CUSTOM_PET_PATH, null)
        val customMode = prefs.getString(FloatingPetService.KEY_CHARACTER_MODE, null)
            ?: if (customPath != null) FloatingPetService.MODE_CUSTOM else FloatingPetService.MODE_3D
        if (customMode == FloatingPetService.MODE_CUSTOM && customPath != null && File(customPath).exists()) {
            val file = File(customPath)
            Glide.with(this).load(file)
                .signature(ObjectKey(file.lastModified()))
                .into(imgPreview)
            tvCharName.text = getString(R.string.menu_char_custom)
            tvCharStyle.visibility = android.view.View.GONE
        } else {
            val animal = Yf3d.normalize(prefs.getString(FloatingPetService.KEY_ANIMAL, "cat"))
            val style = Yf3d.normalizeStyle(prefs.getString(FloatingPetService.KEY_STYLE, "normal"))
            val thumb = Yf3d.thumbPath(this, animal, style)
            if (thumb != null) Glide.with(this).load(Uri.parse(thumb)).into(imgPreview)
            else Glide.with(this).load(R.drawable.pet).into(imgPreview)
            tvCharName.text = getString(R.string.menu_char_3d_fmt, Yf3d.name(this, animal))
            tvCharStyle.visibility = android.view.View.VISIBLE
            tvCharStyle.text = Yf3d.styleName(style)
            val (bg, fg) = when (style) {
                "lucu" -> "#3A1830" to "#FF8FC0"
                "ganas" -> "#3A1212" to "#FF6B6B"
                else -> "#232C37" to "#C9D1D9"
            }
            tvCharStyle.background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.parseColor(bg))
                cornerRadius = 7 * resources.displayMetrics.density
            }
            tvCharStyle.setTextColor(Color.parseColor(fg))
        }
    }

    // =====================================================================
    // Fitur: Pilih Karakter Baru dari Galeri
    // =====================================================================

    private fun select3dCharacter() {
        prefs.edit().putString(FloatingPetService.KEY_CHARACTER_MODE, FloatingPetService.MODE_3D).apply()
        loadPreview()
        if (FloatingPetService.isRunning) {
            startService(Intent(this, FloatingPetService::class.java).setAction(FloatingPetService.ACTION_RELOAD_IMAGE))
        }
        Toast.makeText(this, "Karakter 3D berhasil dijadikan karakter aktif.", Toast.LENGTH_SHORT).show()
    }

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
                .putString(FloatingPetService.KEY_CHARACTER_MODE, FloatingPetService.MODE_CUSTOM)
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

    // ---------------- Notifikasi ----------------

    private val askNotifPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { NotifyCenter.apply(this) }

    /** Sekali saja (Android 13+): minta izin notifikasi supaya pesan & sapaan bisa muncul. */
    private fun askNotificationOnce() {
        val prefs = getSharedPreferences(FloatingPetService.PREFS_NAME, MODE_PRIVATE)
        if (Build.VERSION.SDK_INT < 33 || prefs.getBoolean(KEY_NOTIF_ASKED, false)) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        prefs.edit().putBoolean(KEY_NOTIF_ASKED, true).apply()
        askNotifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    /** Dibuka dari notifikasi: tampilkan update, atau buka room lewat karakter melayang. */
    private fun handleNotifIntent(i: Intent?) {
        i ?: return
        if (i.getBooleanExtra(EXTRA_SHOW_UPDATE, false)) {
            i.removeExtra(EXTRA_SHOW_UPDATE)
            updateChecker.check(manual = true)
        }
        val room = i.getStringExtra(NotifyCenter.EXTRA_ROOM) ?: return
        i.removeExtra(NotifyCenter.EXTRA_ROOM)
        NotifyCenter.clearRoom(this, room)
        if (Settings.canDrawOverlays(this)) {
            startService(Intent(this, FloatingPetService::class.java)
                .setAction(FloatingPetService.ACTION_OPEN_ROOM)
                .putExtra(FloatingPetService.EXTRA_ROOM_ID, room))
            moveTaskToBack(true)
        } else {
            requestOverlayPermission()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleNotifIntent(intent)
    }

    companion object {
        /** Extra intent: buka kotak update (dari notifikasi update). */
        const val EXTRA_SHOW_UPDATE = "show_update"
        private const val KEY_NOTIF_ASKED = "notif_permission_asked"
        private const val TAG = "HomeActivity"
        private const val PET_CUSTOM_PREFIX = "pet_custom"
        private const val SOUND_CUSTOM_PREFIX = "sound_custom"
    }
}
