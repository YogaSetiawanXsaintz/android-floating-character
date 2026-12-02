package com.example.floatingpet

import android.annotation.SuppressLint
import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView
import com.bumptech.glide.Glide
import com.bumptech.glide.signature.ObjectKey
import java.io.File

/**
 * Service yang menampilkan karakter hewan melayang di atas aplikasi lain
 * menggunakan WindowManager + TYPE_APPLICATION_OVERLAY.
 *
 * Fitur:
 * - Bisa digeser (drag); tap singkat = getar + gelembung "Meow!" + animasi memantul.
 * - Tombol "X" kecil di pojok untuk menutup service.
 * - Animasi GIF didukung (dimuat dengan Glide).
 * - Prioritas gambar: kustom dari galeri (path di SharedPreferences) ->
 *   jika tidak ada, fallback ke default res/drawable (pet.png / pet.gif).
 */
class FloatingPetService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var layoutParams: WindowManager.LayoutParams
    private var floatingView: View? = null
    private lateinit var petImage: ImageView
    private lateinit var meowBubble: TextView
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Dipanggil saat pengguna memilih karakter baru di MainActivity sambil service berjalan
        if (intent?.action == ACTION_RELOAD_IMAGE && ::petImage.isInitialized) {
            loadPetImage()
        }
        return START_STICKY
    }

    @SuppressLint("InflateParams", "ClickableViewAccessibility")
    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        // 1. Inflate layout overlay (pet + tombol X + gelembung teks)
        val root = LayoutInflater.from(this).inflate(R.layout.floating_pet_layout, null)
        petImage = root.findViewById(R.id.pet_image)
        meowBubble = root.findViewById(R.id.meow_bubble)
        val closeButton = root.findViewById<ImageView>(R.id.btn_close)

        // 2. Siapkan parameter window overlay
        //    API 26+ memakai TYPE_APPLICATION_OVERLAY, di bawahnya TYPE_PHONE
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        layoutParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, // sentuhan di luar karakter tetap diteruskan ke aplikasi lain
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 80   // posisi awal (px dari kiri)
            y = 240  // posisi awal (px dari atas)
        }

        // 3. Tampilkan karakter di atas layar
        windowManager.addView(root, layoutParams)
        floatingView = root

        // 4. Muat gambar karakter (GIF otomatis dianimasikan oleh Glide)
        loadPetImage()

        // 5. Interaksi: tombol X menutup service, sentuhan pada karakter = drag / tap
        closeButton.setOnClickListener {
            stopSelf() // mematikan karakter & service
        }
        setupDragAndTap()
    }

    /**
     * Logika pemuatan gambar (BUKAN hardcode ke satu file):
     * 1. Cek SharedPreferences -> jika ada gambar kustom pilihan pengguna dan file-nya
     *    masih ada di internal storage, muat gambar itu (GIF/PNG/JPG/WebP).
     * 2. Jika belum ada / file hilang -> gunakan default dari res/drawable (pet.png,
     *    atau pet.gif jika nanti diganti; Glide otomatis menganimasikan GIF).
     */
    private fun loadPetImage() {
        val customPath = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .getString(KEY_CUSTOM_PET_PATH, null)
        if (customPath != null && File(customPath).exists()) {
            val file = File(customPath)
            Glide.with(this).load(file)
                .signature(ObjectKey(file.lastModified())) // cegah cache lama saat gambar diganti
                .into(petImage)
        } else {
            Glide.with(this).load(R.drawable.pet).into(petImage)
        }
    }

    /** Logika drag (geser) dan tap (klik) pada karakter. */
    @SuppressLint("ClickableViewAccessibility")
    private fun setupDragAndTap() {
        var initialX = 0
        var initialY = 0
        var touchDownRawX = 0f
        var touchDownRawY = 0f
        var isDragging = false

        // Tap singkat = efek "Meow"
        petImage.setOnClickListener { showMeow() }

        petImage.setOnTouchListener { view, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initialX = layoutParams.x
                    initialY = layoutParams.y
                    touchDownRawX = event.rawX
                    touchDownRawY = event.rawY
                    isDragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val deltaX = (event.rawX - touchDownRawX).toInt()
                    val deltaY = (event.rawY - touchDownRawY).toInt()
                    // Bedakan antara drag dan tap: kalau jari bergeser > TOUCH_SLOP berarti drag
                    if (!isDragging && (Math.abs(deltaX) > TOUCH_SLOP || Math.abs(deltaY) > TOUCH_SLOP)) {
                        isDragging = true
                    }
                    if (isDragging) {
                        layoutParams.x = initialX + deltaX
                        layoutParams.y = initialY + deltaY
                        floatingView?.let {
                            windowManager.updateViewLayout(it, layoutParams)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    // Jika tidak pernah melewati batas drag, anggap sebagai tap
                    if (!isDragging) view.performClick()
                    true
                }
                else -> false
            }
        }
    }

    /** Efek saat karakter di-tap: getar + gelembung "Meow!" + animasi memantul. */
    private fun showMeow() {
        vibrate()

        // Gelembung teks "Meow!" muncul di atas karakter
        meowBubble.text = getString(R.string.meow_text)
        meowBubble.visibility = View.VISIBLE
        meowBubble.alpha = 0f
        meowBubble.scaleX = 0.6f
        meowBubble.scaleY = 0.6f
        meowBubble.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(150).start()

        // Karakter sedikit memantul (zoom in-out)
        petImage.animate().scaleX(1.2f).scaleY(1.2f).setDuration(120).withEndAction {
            petImage.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
        }.start()

        // Sembunyikan gelembung setelah 1 detik
        mainHandler.removeCallbacks(hideBubbleRunnable)
        mainHandler.postDelayed(hideBubbleRunnable, 1000)
    }

    private val hideBubbleRunnable = Runnable {
        meowBubble.animate().alpha(0f).scaleX(0.6f).scaleY(0.6f).setDuration(200)
            .withEndAction { meowBubble.visibility = View.GONE }
            .start()
    }

    /** Getar pendek 60 ms (kompatibel untuk semua versi Android). */
    private fun vibrate() {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val manager = getSystemService(VIBRATOR_MANAGER_SERVICE) as VibratorManager
            manager.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            getSystemService(VIBRATOR_SERVICE) as Vibrator
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            vibrator.vibrate(VibrationEffect.createOneShot(60, VibrationEffect.DEFAULT_AMPLITUDE))
        } else {
            @Suppress("DEPRECATION")
            vibrator.vibrate(60)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacksAndMessages(null)
        Glide.with(applicationContext).clear(petImage)
        // Wajib: hapus view dari window agar tidak terjadi leak
        floatingView?.let { windowManager.removeView(it) }
        floatingView = null
    }

    companion object {
        private const val TOUCH_SLOP = 12 // piksel; di bawah ini dianggap tap, bukan drag

        // Nama file SharedPreferences & key path gambar kustom (dipakai bersama MainActivity)
        const val PREFS_NAME = "floating_pet_prefs"
        const val KEY_CUSTOM_PET_PATH = "custom_pet_path"

        // Action untuk memuat ulang gambar saat service sedang berjalan
        const val ACTION_RELOAD_IMAGE = "com.example.floatingpet.ACTION_RELOAD_IMAGE"
    }
}
