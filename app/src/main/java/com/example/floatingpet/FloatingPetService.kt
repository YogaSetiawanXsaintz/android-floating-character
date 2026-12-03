package com.example.floatingpet

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.BounceInterpolator
import android.widget.ImageView
import android.widget.TextView
import com.bumptech.glide.Glide
import com.bumptech.glide.signature.ObjectKey
import java.io.File
import kotlin.math.roundToInt

class FloatingPetService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var layoutParams: WindowManager.LayoutParams
    private var floatingView: View? = null
    private lateinit var petImage: ImageView
    private lateinit var meowBubble: TextView
    private val mainHandler = Handler(Looper.getMainLooper())

    private var fallAnimator: ValueAnimator? = null
    private var mediaPlayer: MediaPlayer? = null
    private var isSleeping = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_RELOAD_IMAGE -> if (::petImage.isInitialized) loadPetImage()
            ACTION_UPDATE_SIZE -> if (::petImage.isInitialized) applyPetSize()
        }
        return START_STICKY
    }

    @SuppressLint("InflateParams", "ClickableViewAccessibility")
    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        val root = LayoutInflater.from(this).inflate(R.layout.floating_pet_layout, null)
        petImage = root.findViewById(R.id.pet_image)
        meowBubble = root.findViewById(R.id.meow_bubble)
        val closeButton = root.findViewById<ImageView>(R.id.btn_close)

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
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 80
            y = 240
        }

        windowManager.addView(root, layoutParams)
        floatingView = root

        loadPetImage()
        applyPetSize()

        closeButton.setOnClickListener { stopSelf() }
        setupDragAndTap()

        resetSleepTimer()
        isRunning = true
    }

    private fun loadPetImage() {
        val customPath = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .getString(KEY_CUSTOM_PET_PATH, null)
        if (customPath != null && File(customPath).exists()) {
            val file = File(customPath)
            Glide.with(this).load(file)
                .signature(ObjectKey(file.lastModified()))
                .into(petImage)
        } else {
            Glide.with(this).load(R.drawable.pet).into(petImage)
        }
    }

    private fun applyPetSize() {
        val pct = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .getInt(KEY_PET_SIZE, DEFAULT_PET_SIZE)
            .coerceIn(MIN_PET_SIZE, MAX_PET_SIZE)
        val sizePx = (BASE_SIZE_DP * pct / 100f * resources.displayMetrics.density).roundToInt()
        petImage.layoutParams = petImage.layoutParams.apply {
            width = sizePx
            height = sizePx
        }
        petImage.requestLayout()

        floatingView?.post {
            val view = floatingView ?: return@post
            val maxY = (resources.displayMetrics.heightPixels - view.height - 8).coerceAtLeast(0)
            if (layoutParams.y > maxY) {
                layoutParams.y = maxY
                windowManager.updateViewLayout(view, layoutParams)
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupDragAndTap() {
        var initialX = 0
        var initialY = 0
        var touchDownRawX = 0f
        var touchDownRawY = 0f
        var isDragging = false

        petImage.setOnClickListener { showMeow() }

        petImage.setOnTouchListener { view, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    // Hentikan gravitasi saat disentuh
                    fallAnimator?.cancel()
                    wakeUp()
                    resetSleepTimer()
                    meowBubble.animate().cancel()
                    mainHandler.removeCallbacks(hideBubbleRunnable)
                    meowBubble.visibility = View.GONE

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
                    
                    if (!isDragging && (Math.abs(deltaX) > TOUCH_SLOP || Math.abs(deltaY) > TOUCH_SLOP)) {
                        isDragging = true
                    }
                    if (isDragging) {
                        resetSleepTimer()
                        
                        // Perbaikan: Pastikan posisi bisa digeser bebas ke atas
                        var newX = initialX + deltaX
                        var newY = initialY + deltaY
                        
                        // Batasan minimal (agar tidak keluar layar atas/kiri)
                        if (newY < 0) newY = 0
                        if (newX < 0) newX = 0
                        
                        layoutParams.x = newX
                        layoutParams.y = newY
                        
                        floatingView?.let {
                            windowManager.updateViewLayout(it, layoutParams)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!isDragging) {
                        view.performClick()
                    } else {
                        // Gravitasi berjalan HANYA setelah dilepas
                        startFall()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun startFall() {
        val view = floatingView ?: return
        val viewHeight = if (view.height > 0) view.height else petImage.height
        if (viewHeight <= 0) return

        val floorY = (resources.displayMetrics.heightPixels - viewHeight - 8).coerceAtLeast(0)
        
        // Perbaikan: Jika posisi Y sudah di bawah lantai, paksa naik dulu sebelum jatuh
        if (layoutParams.y >= floorY) {
            layoutParams.y = floorY - 10
            floatingView?.let { windowManager.updateViewLayout(it, layoutParams) }
        }

        fallAnimator?.cancel()
        fallAnimator = ValueAnimator.ofInt(layoutParams.y, floorY).apply {
            duration = FALL_DURATION_MS
            interpolator = BounceInterpolator()
            addUpdateListener { anim ->
                layoutParams.y = anim.animatedValue as Int
                floatingView?.let { windowManager.updateViewLayout(it, layoutParams) }
            }
            start()
        }
    }

    private fun showMeow() {
        wakeUp()
        resetSleepTimer()
        vibrate()
        playCustomSound()

        meowBubble.animate().cancel()
        meowBubble.text = getString(R.string.meow_text)
        meowBubble.visibility = View.VISIBLE
        meowBubble.alpha = 0f
        meowBubble.scaleX = 0.6f
        meowBubble.scaleY = 0.6f
        meowBubble.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(150).start()

        petImage.animate().scaleX(1.2f).scaleY(1.2f).setDuration(120).withEndAction {
            petImage.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
        }.start()

        mainHandler.removeCallbacks(hideBubbleRunnable)
        mainHandler.postDelayed(hideBubbleRunnable, 1000)
    }

    private val hideBubbleRunnable = Runnable {
        meowBubble.animate().alpha(0f).scaleX(0.6f).scaleY(0.6f).setDuration(200)
            .withEndAction { meowBubble.visibility = View.GONE }
            .start()
    }

    private fun resetSleepTimer() {
        mainHandler.removeCallbacks(sleepRunnable)
        mainHandler.postDelayed(sleepRunnable, SLEEP_TIMEOUT_MS)
    }

    private val sleepRunnable = Runnable {
        isSleeping = true
        meowBubble.animate().cancel()
        meowBubble.text = getString(R.string.zzz_text)
        meowBubble.visibility = View.VISIBLE
        meowBubble.alpha = 1f
        meowBubble.scaleX = 1f
        meowBubble.scaleY = 1f
        petImage.animate().alpha(0.55f).setDuration(400).start()
    }

    private fun wakeUp() {
        if (!isSleeping) return
        isSleeping = false
        petImage.animate().alpha(1f).setDuration(200).start()
    }

    private fun playCustomSound() {
        val soundPath = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .getString(KEY_CUSTOM_SOUND_PATH, null)
        if (soundPath.isNullOrBlank() || !File(soundPath).exists()) return

        try {
            mediaPlayer?.release()
            mediaPlayer = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                setDataSource(soundPath)
                setOnPreparedListener { it.start() }
                setOnCompletionListener { mp ->
                    mp.release()
                    if (mediaPlayer === mp) mediaPlayer = null
                }
                prepareAsync()
            }
        } catch (e: Exception) {
            Log.e("FloatingPet", "Gagal memutar suara kustom", e)
            mediaPlayer?.release()
            mediaPlayer = null
        }
    }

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
        fallAnimator?.cancel()
        mediaPlayer?.release()
        mediaPlayer = null
        Glide.with(applicationContext).clear(petImage)
        floatingView?.let { windowManager.removeView(it) }
        floatingView = null
        isRunning = false
    }

    companion object {
        private const val TOUCH_SLOP = 12
        private const val FALL_DURATION_MS = 700L

        const val PREFS_NAME = "floating_pet_prefs"
        const val KEY_CUSTOM_PET_PATH = "custom_pet_path"
        const val KEY_CUSTOM_SOUND_PATH = "custom_sound_path"
        const val KEY_PET_SIZE = "pet_size"
        const val ACTION_RELOAD_IMAGE = "com.example.floatingpet.ACTION_RELOAD_IMAGE"
        const val ACTION_UPDATE_SIZE = "com.example.floatingpet.ACTION_UPDATE_SIZE"

        const val MIN_PET_SIZE = 50
        const val MAX_PET_SIZE = 300
        const val DEFAULT_PET_SIZE = 150
        private const val BASE_SIZE_DP = 84f

        private const val SLEEP_TIMEOUT_MS = 5 * 60 * 1000L
        var isRunning = false
    }
}
