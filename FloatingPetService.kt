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
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.BounceInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import com.bumptech.glide.Glide
import com.bumptech.glide.signature.ObjectKey
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Service yang menampilkan karakter hewan melayang di atas aplikasi lain
 * menggunakan WindowManager + TYPE_APPLICATION_OVERLAY.
 *
 * Fitur:
 * - Drag & tap (tap = getar + "Meow!" + suara kustom), tekan LAMA = buka kotak Chat AI.
 * - Chat AI: kirim pesan lewat OkHttp ke endpoint OpenAI-compatible
 *   (BuildConfig.BASE_URL + BuildConfig.API_KEY dari env, TIDAK di-hardcode),
 *   balasan ditampilkan di gelembung teks di atas karakter.
 * - Gambar kustom dari galeri (prioritas) atau default res/drawable (pet.png / pet.gif),
 *   GIF dianimasikan dengan Glide.
 * - Ukuran karakter dari slider (key: pet_size), update langsung via ACTION_UPDATE_SIZE.
 * - Gravitasi: dilepas setelah digeser -> jatuh halus lalu memantul di dasar layar.
 * - Auto-sleep: 5 menit tanpa sentuhan -> tampil "Zzz..." + gambar meredup.
 */
class FloatingPetService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var layoutParams: WindowManager.LayoutParams
    private var floatingView: View? = null
    private lateinit var petImage: ImageView
    private lateinit var meowBubble: TextView
    private lateinit var chatInputContainer: View
    private lateinit var chatInput: EditText
    private val mainHandler = Handler(Looper.getMainLooper())

    // Animasi jatuh (gravitasi), pemutar suara & status
    private var fallAnimator: ValueAnimator? = null
    private var mediaPlayer: MediaPlayer? = null
    private var isSleeping = false
    private var isLongPressed = false

    // OkHttp untuk Chat AI (endpoint & key diambil dari BuildConfig, bukan hardcode)
    private val okHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            // Dipanggil saat pengguna memilih gambar baru di MainActivity sambil service berjalan
            ACTION_RELOAD_IMAGE -> if (::petImage.isInitialized) loadPetImage()
            // Dipanggil saat slider ukuran digeser di MainActivity sambil service berjalan
            ACTION_UPDATE_SIZE -> if (::petImage.isInitialized) applyPetSize()
        }
        return START_STICKY
    }

    @SuppressLint("InflateParams", "ClickableViewAccessibility")
    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        // 1. Inflate layout overlay (pet + tombol X + gelembung teks + kotak Chat AI)
        val root = LayoutInflater.from(this).inflate(R.layout.floating_pet_layout, null)
        petImage = root.findViewById(R.id.pet_image)
        meowBubble = root.findViewById(R.id.meow_bubble)
        chatInputContainer = root.findViewById(R.id.chat_input_container)
        chatInput = root.findViewById(R.id.chat_input)
        val closeButton = root.findViewById<ImageView>(R.id.btn_close)
        val sendButton = root.findViewById<ImageView>(R.id.btn_send)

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
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 80   // posisi awal (px dari kiri)
            y = 240  // posisi awal (px dari atas)
        }

        // 3. Tampilkan karakter di atas layar
        windowManager.addView(root, layoutParams)
        floatingView = root

        // 4. Muat gambar (kustom dari galeri, atau default) lalu terapkan ukuran slider
        loadPetImage()
        applyPetSize()

        // 5. Interaksi
        closeButton.setOnClickListener { stopSelf() }
        sendButton.setOnClickListener { sendChat() } // tombol panah "Kirim"
        // Tombol "Kirim" juga bisa dari keyboard (actionSend)
        chatInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendChat()
                true
            } else {
                false
            }
        }
        // Tombol back menutup kotak Chat AI
        chatInput.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_BACK) {
                closeChatInput()
                true
            } else {
                false
            }
        }
        setupDragAndTap()

        // 6. Mulai timer auto-sleep (5 menit tanpa sentuhan -> tidur)
        resetSleepTimer()
        isRunning = true
    }

    // =====================================================================
    // Fitur Chat AI: kotak input melayang + request OkHttp + gelembung balasan
    // =====================================================================

    /** Buka kotak input Chat AI di dekat karakter (dipanggil dari tekan lama). */
    private fun openChatInput() {
        if (chatInputContainer.visibility == View.VISIBLE) return
        chatInputContainer.visibility = View.VISIBLE
        chatInput.setText("")
        chatInput.requestFocus()

        // Window harus FOCUSABLE agar EditText bisa menerima keyboard
        layoutParams.flags = layoutParams.flags and
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        floatingView?.let { windowManager.updateViewLayout(it, layoutParams) }

        // Tampilkan keyboard
        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        chatInput.post {
            imm.showSoftInput(chatInput, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    /** Tutup kotak input & keyboard, kembalikan window ke mode NOT_FOCUSABLE. */
    private fun closeChatInput() {
        if (chatInputContainer.visibility != View.VISIBLE) return
        chatInput.setText("")
        chatInput.clearFocus()

        val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        imm.hideSoftInputFromWindow(chatInput.windowToken, 0)

        chatInputContainer.visibility = View.GONE
        layoutParams.flags = layoutParams.flags or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        floatingView?.let { windowManager.updateViewLayout(it, layoutParams) }
    }

    /** Ambil teks dari EditText lalu kirim ke API AI (format OpenAI-compatible). */
    private fun sendChat() {
        val message = chatInput.text.toString().trim()
        if (message.isEmpty()) return

        // Jangan panggil API jika key belum diset lewat environment variable
        if (BuildConfig.API_KEY.isBlank()) {
            showBubble(getString(R.string.chat_no_api_key), ERROR_BUBBLE_MS)
            return
        }

        closeChatInput()
        wakeUp()
        resetSleepTimer()
        showBubble(getString(R.string.thinking_text), autoHideMs = 0) // loading state

        val requestBody = buildChatRequestBody(message)
        val request = Request.Builder()
            .url(buildChatEndpointUrl())
            .header("Authorization", "Bearer ${BuildConfig.API_KEY}")
            .post(requestBody)
            .build()

        okHttpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                Log.e(TAG, "Chat AI gagal", e)
                mainHandler.post {
                    showBubble(getString(R.string.chat_failed), ERROR_BUBBLE_MS)
                }
            }

            override fun onResponse(call: Call, response: Response) {
                val reply = try {
                    parseChatReply(response)
                } catch (e: Exception) {
                    Log.e(TAG, "Gagal membaca balasan API", e)
                    null
                }
                mainHandler.post {
                    showBubble(
                        reply ?: getString(R.string.chat_failed),
                        REPLY_BUBBLE_MS
                    )
                }
            }
        })
    }

    /** Susun body JSON standar OpenAI: messages[system, user]. */
    private fun buildChatRequestBody(message: String): okhttp3.RequestBody {
        val json = JSONObject().apply {
            put("model", BuildConfig.MODEL)
            put("messages", JSONArray().apply {
                // Persona AI: kucing lucu & imut (System Prompt)
                put(
                    JSONObject()
                        .put("role", "system")
                        .put("content", getString(R.string.chat_system_prompt))
                )
                put(
                    JSONObject()
                        .put("role", "user")
                        .put("content", message)
                )
            })
            put("temperature", 0.8)
            put("max_tokens", 200)
        }
        return json.toString()
            .toRequestBody("application/json; charset=utf-8".toMediaType())
    }

    /**
     * Susun URL endpoint: BASE_URL dari env (mis. https://api.z.ai/api/paas/v4/)
     * otomatis diberi akhiran /chat/completions (tidak dobel bila sudah lengkap).
     */
    private fun buildChatEndpointUrl(): String {
        val base = BuildConfig.BASE_URL.trimEnd('/')
        return if (base.endsWith("/chat/completions")) {
            base
        } else {
            "$base/chat/completions"
        }
    }

    /** Ekstrak teks balasan dari respons JSON: choices[0].message.content. */
    private fun parseChatReply(response: Response): String? {
        response.use { resp ->
            val raw = resp.body?.string() ?: return null
            if (!resp.isSuccessful) {
                Log.e(TAG, "API error ${resp.code}: $raw")
                return null
            }
            return JSONObject(raw)
                .getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .getString("content")
                .trim()
        }
    }

    // =====================================================================
    // Gambar karakter: kustom dari galeri, fallback default, ukuran slider
    // =====================================================================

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

    /**
     * Terapkan ukuran karakter dari slider (key: pet_size).
     * Nilai slider = persen (50-300, default 150); 100% = 84dp (ukuran dasar layout).
     */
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

        // Setelah layout baru terukur, pastikan karakter tidak melewati dasar layar
        floatingView?.post {
            val view = floatingView ?: return@post
            val maxY = (resources.displayMetrics.heightPixels - view.height - 8).coerceAtLeast(0)
            if (layoutParams.y > maxY) {
                layoutParams.y = maxY
                windowManager.updateViewLayout(view, layoutParams)
            }
        }
    }

    // =====================================================================
    // Sentuhan: drag, tap "Meow", tekan lama = Chat AI, gravitasi saat dilepas
    // =====================================================================

    /** Logika drag (geser), tap (klik), tekan lama (Chat AI), dan timer auto-sleep. */
    @SuppressLint("ClickableViewAccessibility")
    private fun setupDragAndTap() {
        var initialX = 0
        var initialY = 0
        var touchDownRawX = 0f
        var touchDownRawY = 0f
        var isDragging = false

        // Tap singkat = efek "Meow" (+ suara kustom bila ada)
        petImage.setOnClickListener { showMeow() }

        petImage.setOnTouchListener { view, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    // Sentuhan apa pun = bangun + batalkan animasi jatuh yang sedang berjalan
                    fallAnimator?.cancel()
                    wakeUp()
                    resetSleepTimer()
                    isLongPressed = false
                    meowBubble.animate().cancel()
                    mainHandler.removeCallbacks(hideBubbleRunnable)
                    meowBubble.visibility = View.GONE

                    initialX = layoutParams.x
                    initialY = layoutParams.y
                    touchDownRawX = event.rawX
                    touchDownRawY = event.rawY
                    isDragging = false

                    // Tekan lama 500 ms -> buka kotak Chat AI
                    mainHandler.postDelayed(longPressRunnable, LONG_PRESS_TIMEOUT_MS)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val deltaX = (event.rawX - touchDownRawX).toInt()
                    val deltaY = (event.rawY - touchDownRawY).toInt()
                    // Bedakan antara drag dan tap: kalau jari bergeser > TOUCH_SLOP berarti drag
                    if (!isDragging && (Math.abs(deltaX) > TOUCH_SLOP || Math.abs(deltaY) > TOUCH_SLOP)) {
                        isDragging = true
                        mainHandler.removeCallbacks(longPressRunnable) // drag membatalkan tekan lama
                    }
                    if (isDragging) {
                        resetSleepTimer() // drag juga dihitung sebagai aktivitas
                        layoutParams.x = initialX + deltaX
                        layoutParams.y = initialY + deltaY
                        floatingView?.let {
                            windowManager.updateViewLayout(it, layoutParams)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    mainHandler.removeCallbacks(longPressRunnable)
                    if (!isDragging && !isLongPressed) {
                        view.performClick() // dianggap tap
                    } else if (isDragging) {
                        // Fitur gravitasi: dilepas di udara -> jatuh & memantul di dasar layar
                        startFall()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    mainHandler.removeCallbacks(longPressRunnable)
                    true
                }
                else -> false
            }
        }
    }

    /** Runnable tekan lama: buka kotak Chat AI di dekat karakter. */
    private val longPressRunnable = Runnable {
        isLongPressed = true
        openChatInput()
    }

    /**
     * Fitur Gravitasi: animasi jatuh halus ke dasar layar dengan BounceInterpolator
     * (akselerasi saat jatuh + memantul sedikit saat menyentuh dasar).
     * Dibatalkan otomatis jika karakter disentuh lagi.
     */
    private fun startFall() {
        val view = floatingView ?: return
        val viewHeight = if (view.height > 0) view.height else petImage.height
        if (viewHeight <= 0) return

        val floorY = (resources.displayMetrics.heightPixels - viewHeight - 8).coerceAtLeast(0)
        if (layoutParams.y >= floorY) return // sudah di dasar layar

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

    /** Efek saat karakter di-tap: getar + suara kustom (bila ada) + gelembung "Meow!". */
    private fun showMeow() {
        wakeUp()
        resetSleepTimer()

        // Suara: kustom (custom_sound_path) jika ada, kalau tidak hanya getar bawaan
        vibrate()
        playCustomSound()

        showBubble(getString(R.string.meow_text), MEOW_BUBBLE_MS)

        // Karakter sedikit memantul (zoom in-out)
        petImage.animate().scaleX(1.2f).scaleY(1.2f).setDuration(120).withEndAction {
            petImage.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
        }.start()
    }

    /**
     * Tampilkan teks di gelembung di atas karakter (Meow / Zzz / "Sedang berpikir..." /
     * balasan Chat AI). autoHideMs = 0 berarti tampil sampai digantikan pesan berikutnya.
     */
    private fun showBubble(text: String, autoHideMs: Long) {
        wakeUp()
        meowBubble.animate().cancel()
        meowBubble.text = text
        meowBubble.visibility = View.VISIBLE
        mainHandler.removeCallbacks(hideBubbleRunnable)
        meowBubble.alpha = 0f
        meowBubble.scaleX = 0.6f
        meowBubble.scaleY = 0.6f
        meowBubble.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(150).start()
        if (autoHideMs > 0) {
            mainHandler.postDelayed(hideBubbleRunnable, autoHideMs)
        }
    }

    private val hideBubbleRunnable = Runnable {
        meowBubble.animate().alpha(0f).scaleX(0.6f).scaleY(0.6f).setDuration(200)
            .withEndAction { meowBubble.visibility = View.GONE }
            .start()
    }

    // =====================================================================
    // Fitur Auto-Sleep: 5 menit tanpa sentuhan -> "Zzz..." + gambar meredup
    // =====================================================================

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
        // Gambar meredup sebagai tanda sedang tidur
        petImage.animate().alpha(0.55f).setDuration(400).start()
    }

    /** Bangunkan karakter: gambar kembali normal & jelas (gelembung ditangani pemanggil). */
    private fun wakeUp() {
        if (!isSleeping) return
        isSleeping = false
        petImage.animate().alpha(1f).setDuration(200).start()
    }

    // =====================================================================
    // Suara kustom (.mp3/.wav) dengan MediaPlayer
    // =====================================================================

    /** Putar suara kustom dari internal storage; tidak ada -> tetap memakai getar bawaan. */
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
                prepareAsync() // tidak memblokir main thread
            }
        } catch (e: Exception) {
            Log.e(TAG, "Gagal memutar suara kustom", e)
            mediaPlayer?.release()
            mediaPlayer = null
        }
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
        fallAnimator?.cancel()
        mediaPlayer?.release()
        mediaPlayer = null
        // Batalkan request Chat AI yang masih berjalan
        okHttpClient.dispatcher.cancelAll()
        Glide.with(applicationContext).clear(petImage)
        // Wajib: hapus view dari window agar tidak terjadi leak
        floatingView?.let { windowManager.removeView(it) }
        floatingView = null
        isRunning = false
    }

    companion object {
        private const val TAG = "FloatingPetService"
        private const val TOUCH_SLOP = 12          // piksel; di bawah ini dianggap tap, bukan drag
        private const val FALL_DURATION_MS = 700L  // durasi animasi jatuh (gravitasi)
        private const val LONG_PRESS_TIMEOUT_MS = 500L // durasi tekan lama -> Chat AI

        // Durasi tampil gelembung (ms)
        private const val MEOW_BUBBLE_MS = 1000L
        private const val REPLY_BUBBLE_MS = 6000L
        private const val ERROR_BUBBLE_MS = 4000L

        // Nama file SharedPreferences & key yang dipakai bersama MainActivity
        const val PREFS_NAME = "floating_pet_prefs"
        const val KEY_CUSTOM_PET_PATH = "custom_pet_path"
        const val KEY_CUSTOM_SOUND_PATH = "custom_sound_path"
        const val KEY_PET_SIZE = "pet_size"
        const val ACTION_RELOAD_IMAGE = "com.example.floatingpet.ACTION_RELOAD_IMAGE"
        const val ACTION_UPDATE_SIZE = "com.example.floatingpet.ACTION_UPDATE_SIZE"

        // Slider ukuran: 50 (kecil) - 300 (besar), default 150; 100% = 84dp
        const val MIN_PET_SIZE = 50
        const val MAX_PET_SIZE = 300
        const val DEFAULT_PET_SIZE = 150
        private const val BASE_SIZE_DP = 84f

        // Auto-sleep: 5 menit tanpa sentuhan
        private const val SLEEP_TIMEOUT_MS = 5 * 60 * 1000L

        // Status service (dipakai MainActivity agar tidak mengirim intent ke service mati)
        var isRunning = false
    }
}
