package com.example.floatingpet

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Service
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.Point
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

class FloatingPetService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var layoutParams: WindowManager.LayoutParams
    private var floatingView: View? = null
    private lateinit var petImage: ImageView
    private lateinit var meowBubble: TextView
    private val mainHandler = Handler(Looper.getMainLooper())

    private var chatWindowView: View? = null
    private var chatEditText: EditText? = null

    private var fallAnimator: ValueAnimator? = null
    private var mediaPlayer: MediaPlayer? = null
    private var isSleeping = false
    private var isDraggingGesture = false

    // Deteksi sentuhan ganda (Double Tap) untuk membuka Chat
    private var lastTapTime: Long = 0
    private val doubleTapTimeout: Long = 300

    private val okHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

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

    @SuppressLint("InflateParams", "ClickableViewAccessibility")
    private fun openChatInput() {
        if (chatWindowView != null) return

        val chatView = LayoutInflater.from(this).inflate(R.layout.floating_chat_input, null)
        val editText = chatView.findViewById<EditText>(R.id.chat_input)
        chatView.findViewById<View>(R.id.btn_send).setOnClickListener { sendChat() }

        editText.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendChat()
                true
            } else {
                false
            }
        }
        
        editText.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_BACK) {
                closeChatInput()
                true
            } else {
                false
            }
        }
        
        chatView.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_OUTSIDE) {
                closeChatInput()
                true
            } else {
                false
            }
        }

        chatView.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)

        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val chatParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                    WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
            val pos = computeChatPosition(chatView.measuredWidth, chatView.measuredHeight)
            x = pos.x
            y = pos.y
        }

        windowManager.addView(chatView, chatParams)
        chatWindowView = chatView
        chatEditText = editText

        editText.requestFocus()
        editText.post {
            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showSoftInput(editText, InputMethodManager.SHOW_IMPLICIT)
        }
        wakeUp()
        resetSleepTimer()
    }

    private fun closeChatInput() {
        val view = chatWindowView ?: return
        chatWindowView = null
        chatEditText?.let { editText ->
            editText.clearFocus()
            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            imm.hideSoftInputFromWindow(editText.windowToken, 0)
        }
        chatEditText = null
        try {
            windowManager.removeView(view)
        } catch (e: Exception) {
            Log.w("FloatingPet", "Kotak chat sudah tidak terpasang", e)
        }
    }

    private fun computeChatPosition(chatWidth: Int, chatHeight: Int): Point {
        val dm = resources.displayMetrics
        val margin = (8 * dm.density).roundToInt()
        val gap = (12 * dm.density).roundToInt()
        val petW = if (petImage.width > 0) petImage.width else (84f * dm.density).roundToInt()
        val petH = if (petImage.height > 0) petImage.height else (84f * dm.density).roundToInt()

        val x = (layoutParams.x + petW / 2 - chatWidth / 2)
            .coerceIn(margin, (dm.widthPixels - chatWidth - margin).coerceAtLeast(margin))

        var y = layoutParams.y - chatHeight - gap
        if (y < 0) y = layoutParams.y + petH + gap
        val imeSafeBottom = (dm.heightPixels * 0.58f).toInt()
        if (y + chatHeight > imeSafeBottom) y = imeSafeBottom - chatHeight
        y = y.coerceIn(0, (dm.heightPixels - chatHeight - margin).coerceAtLeast(0))
        return Point(x, y)
    }

    private fun sendChat() {
        val message = chatEditText?.text?.toString()?.trim().orEmpty()
        if (message.isEmpty()) return

        if (BuildConfig.API_KEY.isBlank()) {
            showBubble(getString(R.string.chat_no_api_key), 4000L)
            return
        }

        closeChatInput()
        wakeUp()
        resetSleepTimer()
        showBubble(getString(R.string.thinking_text), autoHideMs = 0)
        mainHandler.postDelayed(hideBubbleRunnable, 75_000L)

        okHttpClient.dispatcher.cancelAll()

        val requestBody = buildChatRequestBody(message)
        val request = Request.Builder()
            .url(buildChatEndpointUrl())
            .header("Authorization", "Bearer ${BuildConfig.API_KEY}")
            .post(requestBody)
            .build()

        okHttpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                mainHandler.post { showBubble(getString(R.string.chat_failed), 4000L) }
            }

            override fun onResponse(call: Call, response: Response) {
                val reply = try { parseChatReply(response) } catch (e: Exception) { null }
                mainHandler.post { showBubble(reply ?: getString(R.string.chat_failed), 6000L) }
            }
        })
    }

    private fun buildChatRequestBody(message: String): okhttp3.RequestBody {
        val json = JSONObject().apply {
            put("model", BuildConfig.MODEL)
            put("messages", JSONArray().apply {
                put(JSONObject().put("role", "system").put("content", getString(R.string.chat_system_prompt)))
                put(JSONObject().put("role", "user").put("content", message))
            })
            put("temperature", 0.8)
            put("max_tokens", 200)
        }
        return json.toString().toRequestBody("application/json; charset=utf-8".toMediaType())
    }

    private fun buildChatEndpointUrl(): String {
        val base = BuildConfig.BASE_URL.trimEnd('/')
        return if (base.endsWith("/chat/completions")) base else "$base/chat/completions"
    }

    private fun parseChatReply(response: Response): String? {
        response.use { resp ->
            val raw = resp.body?.string() ?: return null
            if (!resp.isSuccessful) {
                Log.e("FloatingPet", "API error ${resp.code}: $raw")
                return null
            }
            return JSONObject(raw).getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content").trim()
        }
    }

    private fun loadPetImage() {
        val customPath = getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getString(KEY_CUSTOM_PET_PATH, null)
        if (customPath != null && File(customPath).exists()) {
            Glide.with(this).load(File(customPath)).signature(ObjectKey(File(customPath).lastModified())).into(petImage)
        } else {
            Glide.with(this).load(R.drawable.pet).into(petImage)
        }
    }

    private fun applyPetSize() {
        val pct = getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getInt(KEY_PET_SIZE, DEFAULT_PET_SIZE).coerceIn(MIN_PET_SIZE, MAX_PET_SIZE)
        val sizePx = (BASE_SIZE_DP * pct / 100f * resources.displayMetrics.density).roundToInt()
        petImage.layoutParams = petImage.layoutParams.apply { width = sizePx; height = sizePx }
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

        petImage.setOnTouchListener { view, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    fallAnimator?.cancel()
                    wakeUp()
                    resetSleepTimer()
                    isDraggingGesture = false
                    meowBubble.animate().cancel()
                    mainHandler.removeCallbacks(hideBubbleRunnable)
                    meowBubble.visibility = View.GONE
                    closeChatInput()

                    initialX = layoutParams.x
                    initialY = layoutParams.y
                    touchDownRawX = event.rawX
                    touchDownRawY = event.rawY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val deltaX = (event.rawX - touchDownRawX).toInt()
                    val deltaY = (event.rawY - touchDownRawY).toInt()
                    
                    if (!isDraggingGesture && (Math.abs(deltaX) > 12 || Math.abs(deltaY) > 12)) {
                        isDraggingGesture = true
                    }
                    if (isDraggingGesture) {
                        resetSleepTimer()
                        layoutParams.x = initialX + deltaX
                        layoutParams.y = initialY + deltaY
                        floatingView?.let { windowManager.updateViewLayout(it, layoutParams) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!isDraggingGesture) {
                        // LOGIKA DOUBLE TAP UNTUK BUKA CHAT
                        val currentTime = System.currentTimeMillis()
                        if (currentTime - lastTapTime < doubleTapTimeout) {
                            // Jika klik dua kali cepat -> Buka Chat
                            vibrate()
                            openChatInput()
                            lastTapTime = 0
                        } else {
                            // Jika klik sekali -> Meow
                            showMeow()
                            lastTapTime = currentTime
                        }
                    } else {
                        startFall()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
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
        if (layoutParams.y >= floorY) return

        fallAnimator?.cancel()
        fallAnimator = ValueAnimator.ofInt(layoutParams.y, floorY).apply {
            duration = 700L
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
        showBubble(getString(R.string.meow_text), 1000L)
        petImage.animate().scaleX(1.2f).scaleY(1.2f).setDuration(120).withEndAction {
            petImage.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
        }.start()
    }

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

    private fun resetSleepTimer() {
        mainHandler.removeCallbacks(sleepRunnable)
        mainHandler.postDelayed(sleepRunnable, 300_000L)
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
        val soundPath = getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getString(KEY_CUSTOM_SOUND_PATH, null)
        if (soundPath.isNullOrBlank() || !File(soundPath).exists()) return

        try {
            mediaPlayer?.release()
            mediaPlayer = MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                setDataSource(soundPath)
                setOnPreparedListener { it.start() }
                setOnCompletionListener { mp ->
                    mp.release()
                    if (mediaPlayer === mp) mediaPlayer = null
                }
                prepareAsync()
            }
        } catch (e: Exception) {
            mediaPlayer?.release()
            mediaPlayer = null
        }
    }

    private fun vibrate() {
        val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (getSystemService(VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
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
        okHttpClient.dispatcher.cancelAll()
        chatWindowView?.let {
            try { windowManager.removeView(it) } catch (e: Exception) {}
        }
        chatWindowView = null
        chatEditText = null
        if (::petImage.isInitialized) Glide.with(applicationContext).clear(petImage)
        floatingView?.let { windowManager.removeView(it) }
        floatingView = null
        isRunning = false
    }

    companion object {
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
        var isRunning = false
    }
}
