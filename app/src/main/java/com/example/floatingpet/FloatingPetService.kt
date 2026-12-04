package com.example.floatingpet

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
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
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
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
import java.util.Calendar
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * Service yang menampilkan karakter hewan melayang di atas aplikasi lain
 * menggunakan WindowManager + TYPE_APPLICATION_OVERLAY.
 *
 * Fitur:
 * - Drag & tap (tap = getar + "Meow!" + suara kustom). Tekan LAMA (>500 ms,
 *   dideteksi via Handler.postDelayed) membuka kotak Chat AI, BUKAN "Meow".
 * - Chat AI: kotak input (EditText + tombol Kirim) tampil sebagai WINDOW
 *   OVERLAY TERPISAH dari karakter. Window pet tidak pernah berubah flag,
 *   sehingga drag/tap tetap berjalan normal saat chat terbuka.
 *   Window chat langsung dibuat focusable (agar EditText bisa menampilkan
 *   keyboard) dengan FLAG_NOT_TOUCH_MODAL (sentuhan di luar kotak tetap
 *   diteruskan ke aplikasi lain) + FLAG_WATCH_OUTSIDE_TOUCH (sentuhan di
 *   luar menutup kotak).
 * - Pesan dikirim dengan OkHttp ke endpoint OpenAI-compatible
 *   (BuildConfig.BASE_URL + BuildConfig.API_KEY dari env, TIDAK di-hardcode),
 *   balasan ditampilkan di gelembung teks di atas karakter.
 * - Gambar kustom dari galeri (prioritas) atau default res/drawable (pet.png / pet.gif),
 *   GIF dianimasikan dengan Glide.
 * - Ukuran karakter dari slider (key: pet_size), update langsung via ACTION_UPDATE_SIZE.
 * - Drag normal: karakter diam di posisi terakhir saat dilepas (tanpa gravitasi),
 *   dan tidak bisa digeser keluar layar.
 * - Saat Chat AI dibuka, karakter otomatis naik ke atas zona keyboard agar tidak
 *   tertutup keyboard, lalu kembali ke posisi semula saat chat ditutup.
 * - Auto-sleep: 5 menit tanpa sentuhan -> tampil "Zzz..." + gambar meredup.
 */
class FloatingPetService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var layoutParams: WindowManager.LayoutParams
    private var floatingView: View? = null
    private lateinit var petImage: ImageView
    private lateinit var meowBubble: TextView
    private lateinit var petBadge: TextView

    // ===== Room chat (kode ajak) =====
    private var roomWindowView: View? = null
    private var roomLastId = 0L
    private var roomUnread = 0
    private var roomHistoryLoaded = false
    private var roomPollInFlight = false
    private var roomOnlineText = ""
    private var roomLeaveArmed = false
    private val roomMessages = mutableListOf<JSONObject>()
    private val mainHandler = Handler(Looper.getMainLooper())

    // Kotak Chat AI: window overlay kedua (terpisah dari window karakter)
    private var chatWindowView: View? = null
    private var chatEditText: EditText? = null

    // Animasi geser karakter (naik saat chat dibuka / turun saat ditutup),
    // posisi Y sebelum diangkat, pemutar suara & status gestur
    private var moveAnimator: ValueAnimator? = null
    private var petYBeforeChat: Int? = null

    // Gerak sendiri (jalan kiri-kanan / lompat kecil) & pengingat
    private var wanderAnimator: ValueAnimator? = null
    private val reminderLastFired = mutableMapOf<Long, String>() // id -> "tanggal jam:menit"
    private var mediaPlayer: MediaPlayer? = null
    private var isSleeping = false
    private var isLongPressed = false
    private var isDraggingGesture = false
    private var isTouching = false
    // true = perubahan tinggi window karena gelembung sudah dikompensasi manual,
    // jadi listener layout tidak boleh menggeser lagi (mencegah posisi dobel)
    private var bubbleShiftHandled = false

    // OkHttp untuk Chat AI (endpoint & key diambil dari BuildConfig, bukan hardcode)
    private val okHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    /**
     * Batas geser jari (piksel) sebelum dianggap drag. Dulu 12 px tetap: di layar
     * HP modern (density 3x) itu cuma ~4dp, jadi getaran jari saat menahan sudah
     * dianggap drag -> tekan lama batal -> Chat AI tidak muncul. Sekarang memakai
     * nilai sistem atau minimal 20dp (mana yang lebih besar).
     */
    private val touchSlopPx by lazy {
        maxOf(
            ViewConfiguration.get(this).scaledTouchSlop,
            (TOUCH_SLOP_DP * resources.displayMetrics.density).roundToInt()
        )
    }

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

        // 1. Inflate layout overlay (pet + tombol X + gelembung teks).
        //    Kotak Chat AI TIDAK berada di layout ini (window terpisah).
        val root = LayoutInflater.from(this).inflate(R.layout.floating_pet_layout, null)
        petImage = root.findViewById(R.id.pet_image)
        meowBubble = root.findViewById(R.id.meow_bubble)
        petBadge = root.findViewById(R.id.pet_badge)
        // Gelembung pesan teman bisa diketuk untuk membuka jendela room
        meowBubble.setOnClickListener { if (roomUnread > 0) openRoomWindow() }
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
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 80   // posisi awal (px dari kiri)
            y = 240  // posisi awal (px dari atas)
        }

        // 3. Tampilkan karakter di atas layar
        installCrashRecorder()

        windowManager.addView(root, layoutParams)
        floatingView = root

        // Gelembung teks berada DI ATAS karakter di layout yang sama. Tanpa ini,
        // setiap kali gelembung muncul (mis. "Sedang berpikir..." setelah Kirim)
        // window membesar ke BAWAH dan karakter terdorong turun, bahkan bisa
        // terdorong keluar layar bila posisinya di bawah. Di sini window
        // digeser ke atas sebesar perubahan tinggi, jadi karakter tetap diam.
        root.addOnLayoutChangeListener { v, _, top, _, bottom, _, oldTop, _, oldBottom ->
            val oldH = oldBottom - oldTop
            val newH = bottom - top
            if (oldH <= 0 || newH == oldH) return@addOnLayoutChangeListener
            if (bubbleShiftHandled) {
                bubbleShiftHandled = false
                return@addOnLayoutChangeListener
            }
            if (isTouching || moveAnimator?.isRunning == true || wanderAnimator?.isRunning == true) {
                return@addOnLayoutChangeListener
            }
            v.post {
                if (floatingView == null) return@post
                val maxY = (resources.displayMetrics.heightPixels - newH).coerceAtLeast(0)
                layoutParams.y = (layoutParams.y - (newH - oldH)).coerceIn(0, maxY)
                windowManager.updateViewLayout(v, layoutParams)
            }
        }

        // 4. Muat gambar (kustom dari galeri, atau default) lalu terapkan ukuran slider
        loadPetImage()
        applyPetSize()

        // 5. Interaksi
        closeButton.setOnClickListener { stopSelf() }
        setupDragAndTap()

        // 6. Mulai timer auto-sleep (5 menit tanpa sentuhan -> tidur)
        resetSleepTimer()

        // 7. Kucing bergerak sendiri sesekali & pengecek pengingat tiap 20 detik
        scheduleWander()
        mainHandler.post(reminderRunnable)
        // 8. Room chat: ambil pesan baru secara berkala (jika sedang di dalam room)
        mainHandler.post(roomPollRunnable)
        isRunning = true
    }

    // =====================================================================
    // Fitur Chat AI: window overlay terpisah + request OkHttp + gelembung
    // =====================================================================

    /**
     * Buka kotak input Chat AI (window overlay KEDUA) di dekat karakter.
     * Kunci perbaikan: window ini dibuat langsung focusable sejak addView(),
     * jadi kita tidak perlu mengubah flag window karakter di tengah gestur
     * tekan lama (perubahan flag saat jari masih menekan membuat Android
     * membatalkan gestur -> kotak tidak muncul / fallback ke tap "Meow").
     */
    @SuppressLint("InflateParams", "ClickableViewAccessibility")
    private fun openChatInput() {
        if (chatWindowView != null) return

        val chatView = LayoutInflater.from(this).inflate(R.layout.floating_chat_input, null)
        val editText = chatView.findViewById<EditText>(R.id.chat_input)
        chatView.findViewById<View>(R.id.btn_send).setOnClickListener { sendChat() }
        val focusTarget = setupChatTabs(chatView, editText)

        // Tombol "Kirim" juga bisa dari keyboard (actionSend)
        editText.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendChat()
                true
            } else {
                false
            }
        }
        // Tombol back menutup kotak Chat AI (window ini sedang memegang fokus)
        editText.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_BACK) {
                closeChatInput()
                true
            } else {
                false
            }
        }
        // Sentuhan di luar kotak (aplikasi lain / karakter) -> tutup kotak
        chatView.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_OUTSIDE) {
                closeChatInput()
                true
            } else {
                false
            }
        }

        // Ukur dulu agar posisi kotak bisa dihitung sebelum dipasang
        chatView.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)

        // Window chat HARUS focusable (TANPA FLAG_NOT_FOCUSABLE) agar EditText
        // menerima keyboard. FLAG_NOT_TOUCH_MODAL meneruskan sentuhan di luar
        // kotak ke window/aplikasi lain; FLAG_WATCH_OUTSIDE_TOUCH melaporkan
        // sentuhan tersebut ke kita agar kotak bisa menutup otomatis.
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
            // Angkat karakter dulu agar tidak tertutup keyboard, lalu letakkan
            // kotak chat relatif terhadap posisi BARU karakter
            val petY = liftPetAboveKeyboard()
            val pos = computeChatPosition(chatView.measuredWidth, chatView.measuredHeight, petY)
            x = pos.x
            y = pos.y
        }

        windowManager.addView(chatView, chatParams)
        chatWindowView = chatView
        chatEditText = editText

        // Fokuskan kolom yang tepat (pesan, atau nama/kode room) lalu tampilkan keyboard
        val target = focusTarget()
        target.requestFocus()
        target.post {
            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showSoftInput(target, InputMethodManager.SHOW_IMPLICIT)
        }
        wakeUp()
        resetSleepTimer()
    }

    /**
     * Tutup kotak input & keyboard. Flag window karakter tidak pernah diubah.
     * restorePet = true -> karakter yang tadi diangkat kembali ke posisi semula.
     */
    private fun closeChatInput(restorePet: Boolean = true) {
        val view = chatWindowView ?: return
        val originalY = petYBeforeChat
        petYBeforeChat = null
        if (restorePet && originalY != null) animatePetTo(originalY)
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
            Log.w(TAG, "Kotak chat sudah tidak terpasang", e)
        }
    }

    /**
     * Keyboard (IME) selalu tampil DI ATAS semua overlay, jadi karakter yang berada
     * di bagian bawah layar akan tertutup keyboard saat mengetik (terlihat seperti
     * "gambar hilang"). Fungsi ini menaikkan karakter ke atas zona keyboard bila
     * perlu, menyimpan posisi lamanya, dan mengembalikan posisi Y tujuan.
     */
    private fun liftPetAboveKeyboard(): Int {
        val view = floatingView ?: return layoutParams.y
        val dm = resources.displayMetrics
        val viewH = if (view.height > 0) view.height else petImage.height
        val safeBottom = (dm.heightPixels * IME_SAFE_BOTTOM_RATIO).toInt()

        // Batas bawah karakter: harus berakhir di atas zona keyboard
        val maxY = (safeBottom - viewH).coerceAtLeast(0)
        if (layoutParams.y <= maxY) return layoutParams.y // sudah aman

        // Naikkan secukupnya saja: tepat di atas zona keyboard
        val target = maxY
        petYBeforeChat = layoutParams.y
        animatePetTo(target)
        return target
    }

    /** Sembunyikan gelembung seketika tanpa membuat karakter bergeser di layar. */
    private fun hideBubbleKeepingPosition() {
        val offset = bubbleOffset() // dihitung SEBELUM disembunyikan
        if (meowBubble.visibility == View.GONE) return
        meowBubble.visibility = View.GONE
        val view = floatingView ?: return
        if (offset <= 0) return
        val maxY = (resources.displayMetrics.heightPixels - (view.height - offset)).coerceAtLeast(0)
        layoutParams.y = (layoutParams.y + offset).coerceIn(0, maxY)
        bubbleShiftHandled = true
        windowManager.updateViewLayout(view, layoutParams)
    }

    /** Tinggi gelembung teks (+ margin) yang sedang tampil di atas karakter. */
    private fun bubbleOffset(): Int {
        if (meowBubble.visibility != View.VISIBLE || meowBubble.height <= 0) return 0
        val margin = (meowBubble.layoutParams as? ViewGroup.MarginLayoutParams)?.bottomMargin ?: 0
        return meowBubble.height + margin
    }

    /**
     * Simpan error terakhir (stack trace) ke SharedPreferences sebelum aplikasi
     * crash, supaya bisa dilihat di layar utama (MainActivity) dan disalin.
     */
    private fun installCrashRecorder() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        if (previous is CrashRecorder) return
        Thread.setDefaultUncaughtExceptionHandler(CrashRecorder(applicationContext, previous))
    }

    private class CrashRecorder(
        private val context: android.content.Context,
        private val previous: Thread.UncaughtExceptionHandler?
    ) : Thread.UncaughtExceptionHandler {
        override fun uncaughtException(t: Thread, e: Throwable) {
            try {
                context.getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE)
                    .edit()
                    .putString(KEY_LAST_CRASH, Log.getStackTraceString(e).take(4000))
                    .commit() // commit (bukan apply) karena proses akan segera mati
            } catch (ignored: Throwable) {
                // jangan sampai pencatat error ikut crash
            }
            previous?.uncaughtException(t, e)
        }
    }

    /** Geser karakter secara halus ke posisi Y tertentu. */
    private fun animatePetTo(targetY: Int) {
        if (floatingView == null) return
        moveAnimator?.cancel()
        moveAnimator = ValueAnimator.ofInt(layoutParams.y + bubbleOffset(), targetY).apply {
            duration = MOVE_DURATION_MS
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                // Posisi target dihitung tanpa gelembung; kurangi tinggi gelembung
                // yang sedang tampil agar karakter tetap di posisi yang benar
                layoutParams.y = ((anim.animatedValue as Int) - bubbleOffset()).coerceAtLeast(0)
                floatingView?.let { windowManager.updateViewLayout(it, layoutParams) }
            }
            start()
        }
    }

    /**
     * Hitung posisi kotak chat: terpusat horizontal terhadap karakter dan
     * utamanya di ATAS karakter; bila tidak muat digeser ke bawah karakter.
     * Bila posisinya jatuh di zona keyboard (IME), kotak diangkat ke zona
     * aman agar tidak tertutup keyboard saat pengguna mulai mengetik.
     */
    private fun computeChatPosition(chatWidth: Int, chatHeight: Int, petY: Int = layoutParams.y): Point {
        val dm = resources.displayMetrics
        val margin = (8 * dm.density).roundToInt()
        val gap = (12 * dm.density).roundToInt()
        val petW = if (petImage.width > 0) petImage.width else (BASE_SIZE_DP * dm.density).roundToInt()
        val petH = if (petImage.height > 0) petImage.height else (BASE_SIZE_DP * dm.density).roundToInt()

        // Horizontal: tengahkan terhadap karakter, jangan keluar dari layar
        val x = (layoutParams.x + petW / 2 - chatWidth / 2)
            .coerceIn(margin, (dm.widthPixels - chatWidth - margin).coerceAtLeast(margin))

        // Vertikal: utamakan di atas karakter, fallback di bawah karakter
        var y = petY - chatHeight - gap
        if (y < 0) y = petY + petH + gap
        // Jangan sampai tertutup keyboard: angkat ke atas zona aman IME
        val imeSafeBottom = (dm.heightPixels * IME_SAFE_BOTTOM_RATIO).toInt()
        if (y + chatHeight > imeSafeBottom) y = imeSafeBottom - chatHeight
        y = y.coerceIn(0, (dm.heightPixels - chatHeight - margin).coerceAtLeast(0))
        return Point(x, y)
    }

    /** Ambil teks dari EditText lalu kirim ke API AI (format OpenAI-compatible). */
    private fun sendChat() {
        val message = chatEditText?.text?.toString()?.trim().orEmpty()
        if (message.isEmpty()) return

        // Mode Room: pesan dikirim ke teman di room, bukan ke AI
        if (RoomClient.chatMode(this) == "room") {
            val code = RoomClient.currentRoom(this) ?: return
            closeChatInput()
            sendRoomMessage(code, message)
            return
        }

        // Bersihkan key dari spasi/enter/karakter tak terlihat yang sering ikut
        // saat copy-paste ke GitHub Secrets. Karakter seperti itu membuat OkHttp
        // melempar IllegalArgumentException di header -> service crash -> karakter hilang.
        val apiKey = resolveApiKey(this)

        // Kotak pertanyaan SELALU ditutup begitu Kirim ditekan (dulu tetap
        // terbuka bila API key kosong, karena return terjadi sebelum ditutup)
        closeChatInput()

        // Jangan panggil API jika API key belum diisi
        if (apiKey.isBlank()) {
            showBubble(getString(R.string.chat_no_api_key), ERROR_BUBBLE_MS)
            return
        }

        wakeUp()
        resetSleepTimer()
        showBubble(getString(R.string.thinking_text), autoHideMs = 0) // loading state
        // Pengaman: kalau respons tak kunjung tiba, gelembung "Sedang berpikir..."
        // menghilang sendiri (tidak menempel selamanya).
        mainHandler.postDelayed(hideBubbleRunnable, REPLY_SAFETY_HIDE_MS)

        // Batalkan request lama yang masih berjalan agar balasan tidak saling menimpa
        okHttpClient.dispatcher.cancelAll()

        // Semua pembuatan request dibungkus try/catch: URL atau header yang tidak
        // valid TIDAK boleh membuat service crash (yang membuat karakter hilang).
        val request = try {
            Request.Builder()
                .url(buildChatEndpointUrl())
                .header("Authorization", "Bearer $apiKey")
                .post(buildChatRequestBody(message))
                .build()
        } catch (e: Exception) {
            Log.e(TAG, "Request Chat AI tidak valid", e)
            mainHandler.removeCallbacks(hideBubbleRunnable)
            showBubble(getString(R.string.chat_bad_config, e.message ?: e.javaClass.simpleName), ERROR_BUBBLE_MS)
            return
        }

        okHttpClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                // Request lama yang sengaja dibatalkan jangan menampilkan pesan error
                if (call.isCanceled()) return
                Log.e(TAG, "Chat AI gagal", e)
                // Tampilkan jenis error jaringan yang sebenarnya, mis.
                // UnknownHostException (tidak ada internet / DNS gagal) atau
                // SocketTimeoutException (server terlalu lama menjawab)
                val detail = "${e.javaClass.simpleName}: ${e.message ?: "-"}".take(140)
                mainHandler.post {
                    if (floatingView == null) return@post // service sudah ditutup
                    showBubble("${getString(R.string.chat_failed)}\n($detail)", ERROR_BUBBLE_MS)
                }
            }

            override fun onResponse(call: Call, response: Response) {
                // Hasil: Pair(teks balasan, true) atau Pair(teks error, false)
                val result: Pair<String, Boolean> = try {
                    val reply = parseChatReply(response)
                    if (reply.isNullOrBlank()) {
                        Pair("${getString(R.string.chat_failed)}\n(balasan AI kosong)", false)
                    } else {
                        Pair(reply, true)
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Gagal membaca balasan API", e)
                    Pair(getString(R.string.chat_api_error, e.message ?: e.javaClass.simpleName), false)
                }
                mainHandler.post {
                    if (floatingView == null) return@post // service sudah ditutup
                    showBubble(result.first, if (result.second) REPLY_BUBBLE_MS else ERROR_BUBBLE_MS)
                }
            }
        })
    }

    /** Susun body JSON standar OpenAI: messages[system, user]. */
    private fun buildChatRequestBody(message: String): okhttp3.RequestBody {
        // PENTING: ambil teks prompt DI LUAR blok JSONArray().apply { }.
        // Di dalam blok itu, getString(...) terbaca sebagai JSONArray.getString(index),
        // sehingga ID resource (angka besar, mis. 2131492913) dipakai sebagai index
        // -> error "Index ... out of range [0..0)". Dulu error ini membuat service
        // crash dan karakter hilang setiap kali tombol Kirim ditekan.
        val systemPrompt = buildSystemPrompt(this@FloatingPetService)
        val json = JSONObject().apply {
            put("model", resolveModel(this@FloatingPetService))
            put("messages", JSONArray().apply {
                // Persona AI: kucing lucu & imut (System Prompt)
                put(
                    JSONObject()
                        .put("role", "system")
                        .put("content", systemPrompt)
                )
                put(
                    JSONObject()
                        .put("role", "user")
                        .put("content", message)
                )
            })
            put("temperature", 0.8)
            val base = resolveBaseUrl(this@FloatingPetService).lowercase()
            when {
                // Z.ai: matikan mode "berpikir" (thinking) agar token tidak habis
                // untuk proses berpikir dan balasan tidak kosong (GLM-4.6 ke atas)
                "z.ai" in base || "bigmodel.cn" in base -> {
                    put("thinking", JSONObject().put("type", "disabled"))
                    put("max_tokens", 300)
                }
                // OpenRouter: banyak model gratis selalu "berpikir" dulu. Minta
                // berpikir sesingkat mungkin & beri ruang token lebih besar
                // supaya masih ada sisa untuk jawaban.
                "openrouter.ai" in base -> {
                    put("reasoning", JSONObject().put("effort", "low").put("exclude", true))
                    put("max_tokens", 1000)
                }
                else -> put("max_tokens", 800)
            }
        }
        return json.toString()
            .toRequestBody("application/json; charset=utf-8".toMediaType())
    }

    /**
     * Susun URL endpoint: BASE_URL dari env (mis. https://api.z.ai/api/paas/v4/)
     * otomatis diberi akhiran /chat/completions (tidak dobel bila sudah lengkap).
     */
    private fun buildChatEndpointUrl(): String {
        val base = resolveBaseUrl(this).trimEnd('/')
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
                // Tampilkan kode error di gelembung agar penyebabnya terlihat
                // (401 = API key salah, 429 = kuota/saldo habis, 404 = URL/model salah)
                // Z.ai mengirim detail error: {"error":{"code":"1211","message":"Unknown Model..."}}
                val detail = try {
                    val err = JSONObject(raw).getJSONObject("error")
                    "${err.optString("code")}: ${err.optString("message")}"
                } catch (e: Exception) {
                    raw.take(120)
                }
                throw IOException("HTTP ${resp.code} - $detail")
            }
            val content = JSONObject(raw)
                .getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .opt("content")
            // content bisa null (mis. model hanya "berpikir" lalu token habis);
            // org.json di Android mengubah null jadi teks "null", jadi dicek manual
            if (content == null || content == JSONObject.NULL) return null
            return content.toString().trim()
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
    // Sentuhan: drag, tap "Meow", tekan lama = Chat AI
    // =====================================================================

    /** Logika drag (geser), tap (klik), tekan lama (Chat AI), dan timer auto-sleep. */
    @SuppressLint("ClickableViewAccessibility")
    private fun setupDragAndTap() {
        var initialX = 0
        var initialY = 0
        var touchDownRawX = 0f
        var touchDownRawY = 0f

        // Tap singkat = efek "Meow" (+ suara kustom bila ada)
        // Tap: kalau ada pesan room yang belum dibaca -> buka room, kalau tidak "Meow!"
        petImage.setOnClickListener {
            if (roomUnread > 0 && RoomClient.currentRoom(this) != null) openRoomWindow() else showMeow()
        }

        petImage.setOnTouchListener { view, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    // Sentuhan apa pun = bangun + hentikan animasi geser yang sedang berjalan
                    moveAnimator?.cancel()
                    stopWander()
                    wakeUp()
                    resetSleepTimer()
                    isLongPressed = false
                    isTouching = true
                    isDraggingGesture = false
                    meowBubble.animate().cancel()
                    mainHandler.removeCallbacks(hideBubbleRunnable)
                    // Gelembung lama disembunyikan sambil menurunkan window setinggi
                    // gelembung. Dulu window tidak diturunkan saat jari menempel,
                    // tapi tetap dinaikkan saat gelembung baru muncul -> setiap tap
                    // berulang membuat karakter makin naik.
                    hideBubbleKeepingPosition()

                    // Kotak chat yang masih terbuka ditutup dulu. Karakter TIDAK
                    // dikembalikan ke posisi lama karena pengguna sedang memegangnya.
                    closeChatInput(restorePet = false)

                    initialX = layoutParams.x
                    initialY = layoutParams.y
                    touchDownRawX = event.rawX
                    touchDownRawY = event.rawY

                    // Tekan lama > 500 ms dideteksi via Handler (bukan GestureDetector
                    // agar mudah dibedakan dari drag pada gestur sentuhan yang sama)
                    mainHandler.postDelayed(longPressRunnable, LONG_PRESS_TIMEOUT_MS)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    // Setelah tekan lama terdeteksi, gerakan jari diabaikan
                    // (tidak berubah menjadi drag, kotak chat tetap terbuka)
                    if (isLongPressed) return@setOnTouchListener true
                    val deltaX = (event.rawX - touchDownRawX).toInt()
                    val deltaY = (event.rawY - touchDownRawY).toInt()
                    // Bedakan antara drag dan tap: kalau jari bergeser > TOUCH_SLOP berarti drag
                    if (!isDraggingGesture && (Math.abs(deltaX) > touchSlopPx || Math.abs(deltaY) > touchSlopPx)) {
                        isDraggingGesture = true
                        mainHandler.removeCallbacks(longPressRunnable) // drag membatalkan tekan lama
                    }
                    if (isDraggingGesture) {
                        resetSleepTimer() // drag juga dihitung sebagai aktivitas
                        floatingView?.let {
                            // Batasi agar karakter tidak bisa digeser keluar layar
                            val dm = resources.displayMetrics
                            val maxX = (dm.widthPixels - it.width).coerceAtLeast(0)
                            val maxY = (dm.heightPixels - it.height).coerceAtLeast(0)
                            layoutParams.x = (initialX + deltaX).coerceIn(0, maxX)
                            layoutParams.y = (initialY + deltaY).coerceIn(0, maxY)
                            windowManager.updateViewLayout(it, layoutParams)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    isTouching = false
                    mainHandler.removeCallbacks(longPressRunnable)
                    when {
                        // Tap biasa: hanya jika bukan drag dan bukan tekan lama
                        !isDraggingGesture && !isLongPressed -> view.performClick()
                        // Drag selesai: karakter diam di posisi terakhir (tanpa gravitasi).
                        // Tekan lama: JANGAN tampilkan "Meow" (kotak Chat AI sudah terbuka)
                        else -> Unit
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    isTouching = false
                    mainHandler.removeCallbacks(longPressRunnable)
                    true
                }
                else -> false
            }
        }
    }

    /**
     * Runnable tekan lama (>500 ms tanpa geser): tandai tekan lama lalu buka
     * kotak Chat AI. "Meow" sengaja TIDAK dipanggil di jalur ini.
     */
    private val longPressRunnable = Runnable {
        if (isDraggingGesture) return@Runnable
        isLongPressed = true
        vibrate() // umpan balik haptic: tekan lama terdeteksi
        openChatInput()
    }

    /** Efek saat karakter di-tap: getar + suara kustom (bila ada) + gelembung "Meow!". */
    private fun showMeow() {
        wakeUp()
        resetSleepTimer()

        // Suara: kustom (custom_sound_path) jika ada, kalau tidak hanya getar bawaan
        vibrate()
        playCustomSound()

        showBubble(randomTapText(this), MEOW_BUBBLE_MS) // teks tap acak dari menu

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
        stopWander() // gelembung muncul -> berhenti bergerak agar posisi tidak kacau
        wakeUp()
        applyBubbleStyle(this, meowBubble) // warna gelembung & teks dari menu Efek & Interaksi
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
        meowBubble.text = sleepText(this)
        applyBubbleStyle(this, meowBubble)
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
    // Room chat: tab "Tanya AI | Room", kode ajak, pesan teman, jendela room
    // =====================================================================

    /**
     * Atur tab Tanya AI / Room di kotak chat. Mengembalikan fungsi yang memilih
     * kolom mana yang perlu difokuskan (kolom pesan, atau nama/kode room).
     */
    private fun setupChatTabs(view: View, editText: EditText): () -> EditText {
        val tabAi = view.findViewById<TextView>(R.id.tab_ai)
        val tabRoom = view.findViewById<TextView>(R.id.tab_room)
        val tvCode = view.findViewById<TextView>(R.id.tv_room_code)
        val inputRow = view.findViewById<View>(R.id.input_row)
        val lobby = view.findViewById<View>(R.id.room_lobby)
        val etNick = view.findViewById<EditText>(R.id.et_room_nick)
        val etCode = view.findViewById<EditText>(R.id.et_room_code)
        val tvError = view.findViewById<TextView>(R.id.tv_room_error)
        val btnJoin = view.findViewById<TextView>(R.id.btn_room_join)
        val btnCreate = view.findViewById<TextView>(R.id.btn_room_create)
        etNick.setText(RoomClient.nick(this))

        fun showError(text: String?) {
            tvError.text = text.orEmpty()
            tvError.visibility = if (text.isNullOrEmpty()) View.GONE else View.VISIBLE
        }

        fun applyMode(mode: String) {
            RoomClient.setChatMode(this, mode)
            val isAi = mode == "ai"
            tabAi.setBackgroundResource(if (isAi) R.drawable.bg_tab_on else R.drawable.bg_tab_off)
            tabAi.setTextColor(Color.parseColor(if (isAi) "#0D1117" else "#8B949E"))
            tabRoom.setBackgroundResource(if (isAi) R.drawable.bg_tab_off else R.drawable.bg_tab_on)
            tabRoom.setTextColor(Color.parseColor(if (isAi) "#8B949E" else "#0D1117"))
            val room = RoomClient.currentRoom(this)
            tvCode.text = if (!isAi && room != null) room else ""
            val needLobby = !isAi && room == null
            inputRow.visibility = if (needLobby) View.GONE else View.VISIBLE
            lobby.visibility = if (needLobby) View.VISIBLE else View.GONE
            editText.hint = getString(if (isAi) R.string.chat_hint else R.string.room_msg_hint)
            showError(null)
        }

        /** Terima kode "YF-7K2Q", "yf7k2q" atau "7K2Q". */
        fun normalizeCode(raw: String): String {
            val clean = raw.uppercase().filter { it.isLetterOrDigit() }
            val body = if (clean.startsWith("YF") && clean.length == 6) clean.drop(2) else clean
            return "YF-$body"
        }

        fun afterEnter(json: JSONObject?, nick: String, button: TextView, label: Int) {
            button.isEnabled = true
            button.text = getString(label)
            val code = json?.optString("code").orEmpty()
            if (code.isNotEmpty()) {
                enterRoom(code, nick)
                applyMode("room")
                editText.requestFocus()
            } else {
                showError(RoomClient.errorText(this, json))
            }
        }

        tabAi.setOnClickListener { applyMode("ai"); editText.requestFocus() }
        tabRoom.setOnClickListener {
            applyMode("room")
            (if (RoomClient.currentRoom(this) == null) etNick else editText).requestFocus()
        }
        btnJoin.setOnClickListener {
            val nick = etNick.text.toString().trim()
            val code = normalizeCode(etCode.text.toString())
            when {
                nick.isEmpty() -> showError(getString(R.string.room_err_nick))
                !Regex("^YF-[A-Z0-9]{4}$").matches(code) -> showError(getString(R.string.room_err_code_format))
                else -> {
                    showError(null)
                    btnJoin.isEnabled = false
                    btnJoin.text = getString(R.string.room_wait)
                    RoomClient.join(this, code, nick) { afterEnter(it, nick, btnJoin, R.string.room_join) }
                }
            }
        }
        btnCreate.setOnClickListener {
            val nick = etNick.text.toString().trim()
            if (nick.isEmpty()) {
                showError(getString(R.string.room_err_nick))
            } else {
                showError(null)
                btnCreate.isEnabled = false
                btnCreate.text = getString(R.string.room_wait)
                RoomClient.create(this, nick) { afterEnter(it, nick, btnCreate, R.string.room_create) }
            }
        }

        applyMode(RoomClient.chatMode(this))
        return {
            if (RoomClient.chatMode(this) == "room" && RoomClient.currentRoom(this) == null) {
                if (etNick.text.isNullOrBlank()) etNick else etCode
            } else {
                editText
            }
        }
    }

    /** Baru masuk / membuat room: simpan, kosongkan riwayat lama, langsung ambil pesan. */
    private fun enterRoom(code: String, nick: String) {
        RoomClient.saveRoom(this, code, nick)
        resetRoomState()
        Toast.makeText(this, getString(R.string.room_joined_fmt, code), Toast.LENGTH_SHORT).show()
        pollRoom()
    }

    private fun resetRoomState() {
        roomLastId = 0L
        roomUnread = 0
        roomHistoryLoaded = false
        roomOnlineText = ""
        roomMessages.clear()
        updateBadge()
    }

    private val roomPollRunnable = object : Runnable {
        override fun run() {
            pollRoom()
            // Lebih sering saat jendela room terbuka
            mainHandler.postDelayed(this, if (roomWindowView != null) ROOM_POLL_OPEN_MS else ROOM_POLL_MS)
        }
    }

    /** Ambil pesan baru dari server (hanya jika sedang di dalam room). */
    private fun pollRoom() {
        val code = RoomClient.currentRoom(this) ?: return
        if (roomPollInFlight) return
        roomPollInFlight = true
        RoomClient.fetch(this, code, roomLastId) { json ->
            roomPollInFlight = false
            if (floatingView == null || code != RoomClient.currentRoom(this)) return@fetch
            if (json == null) return@fetch // jaringan putus: coba lagi di putaran berikutnya
            when {
                json.optString("error") == "not_member" -> handleRoomGone()
                json.has("error") -> Unit
                else -> onRoomData(json)
            }
        }
    }

    private fun onRoomData(json: JSONObject) {
        val arr = json.optJSONArray("messages") ?: JSONArray()
        roomOnlineText = getString(R.string.room_online_fmt, json.optInt("online"), json.optInt("members"))
        val firstLoad = !roomHistoryLoaded
        roomHistoryLoaded = true
        var latestFromOthers: JSONObject? = null
        var newCount = 0
        for (i in 0 until arr.length()) {
            val m = arr.getJSONObject(i)
            val id = m.optLong("id")
            if (id <= roomLastId) continue
            roomLastId = id
            roomMessages.add(m)
            // Riwayat lama saat pertama masuk tidak dihitung sebagai pesan baru
            if (!firstLoad && !m.optBoolean("mine")) {
                newCount++
                latestFromOthers = m
            }
        }
        while (roomMessages.size > ROOM_MAX_KEEP) roomMessages.removeAt(0)

        if (roomWindowView != null) {
            renderRoomMessages()
            updateRoomHeader()
        } else if (newCount > 0 && latestFromOthers != null) {
            roomUnread += newCount
            updateBadge()
            vibrate()
            if (chatWindowView == null) {
                val body = latestFromOthers.optString("body").let { if (it.length > 80) it.take(80) + "…" else it }
                showBubble(getString(R.string.room_bubble_fmt, latestFromOthers.optString("nick"), body), ROOM_BUBBLE_MS)
            }
        }
    }

    /** Room sudah tidak ada (dihapus karena 7 hari tidak aktif / kita bukan anggota lagi). */
    private fun handleRoomGone() {
        RoomClient.saveRoom(this, null)
        RoomClient.setChatMode(this, "ai")
        resetRoomState()
        closeRoomWindow()
        showBubble(getString(R.string.room_err_not_member), ERROR_BUBBLE_MS)
    }

    private fun updateBadge() {
        if (!::petBadge.isInitialized) return
        petBadge.text = if (roomUnread > 9) "9+" else roomUnread.toString()
        petBadge.visibility = if (roomUnread > 0) View.VISIBLE else View.GONE
    }

    private fun sendRoomMessage(code: String, text: String, onSent: (() -> Unit)? = null) {
        RoomClient.send(this, code, text) { json ->
            if (floatingView == null) return@send
            if (json?.has("id") == true) {
                onSent?.invoke()
                if (roomWindowView == null) {
                    showBubble(getString(R.string.room_sent_fmt, text.take(60)), ROOM_SENT_BUBBLE_MS)
                }
                pollRoom()
            } else if (json?.optString("error") == "not_member") {
                handleRoomGone()
            } else {
                showBubble(RoomClient.errorText(this, json), ERROR_BUBBLE_MS)
            }
        }
    }

    /** Jendela room melayang: riwayat pesan + kolom kirim + Bagikan / Kecilkan / Keluar. */
    @SuppressLint("InflateParams")
    private fun openRoomWindow() {
        val code = RoomClient.currentRoom(this) ?: return
        closeChatInput()
        if (roomWindowView != null) return
        roomUnread = 0
        updateBadge()
        mainHandler.removeCallbacks(hideBubbleRunnable)
        hideBubbleKeepingPosition()
        roomLeaveArmed = false

        val view = LayoutInflater.from(this).inflate(R.layout.floating_room_window, null)
        view.findViewById<TextView>(R.id.tv_room_title).text = getString(R.string.room_title_fmt, code)
        val et = view.findViewById<EditText>(R.id.et_room_msg)

        fun send() {
            val text = et.text.toString().trim()
            if (text.isEmpty()) return
            sendRoomMessage(code, text) { et.setText("") }
        }
        view.findViewById<View>(R.id.btn_room_send).setOnClickListener { send() }
        et.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) { send(); true } else false
        }
        et.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_BACK) {
                closeRoomWindow(); true
            } else false
        }
        view.findViewById<View>(R.id.btn_room_min).setOnClickListener { closeRoomWindow() }
        view.findViewById<View>(R.id.btn_room_share).setOnClickListener { shareRoomCode(code) }
        val btnLeave = view.findViewById<TextView>(R.id.btn_room_leave)
        btnLeave.setOnClickListener {
            // Ketuk 2x untuk keluar (mencegah tidak sengaja)
            if (!roomLeaveArmed) {
                roomLeaveArmed = true
                btnLeave.text = getString(R.string.room_leave_confirm)
                mainHandler.postDelayed({
                    roomLeaveArmed = false
                    btnLeave.text = getString(R.string.room_leave)
                }, 3000)
            } else {
                leaveRoom()
            }
        }

        val dm = resources.displayMetrics
        val margin = (14 * dm.density).roundToInt()
        val overlayType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val params = WindowManager.LayoutParams(
            dm.widthPixels - margin * 2,
            (dm.heightPixels * 0.62f).roundToInt(),
            overlayType,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }
        windowManager.addView(view, params)
        roomWindowView = view
        renderRoomMessages()
        updateRoomHeader()
        pollRoom()
    }

    private fun closeRoomWindow() {
        val view = roomWindowView ?: return
        roomWindowView = null
        view.findViewById<EditText>(R.id.et_room_msg)?.let {
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(it.windowToken, 0)
        }
        try {
            windowManager.removeView(view)
        } catch (e: Exception) {
            Log.w(TAG, "Jendela room sudah tidak terpasang", e)
        }
    }

    private fun updateRoomHeader() {
        roomWindowView?.findViewById<TextView>(R.id.tv_room_online)?.text = roomOnlineText
    }

    /** Gambar ulang daftar pesan (maks ROOM_MAX_KEEP), lalu gulir ke bawah. */
    private fun renderRoomMessages() {
        val view = roomWindowView ?: return
        val list = view.findViewById<LinearLayout>(R.id.room_messages)
        list.removeAllViews()
        val dp = resources.displayMetrics.density
        if (roomMessages.isEmpty()) {
            list.addView(TextView(this).apply {
                text = getString(R.string.room_empty_fmt, RoomClient.currentRoom(this@FloatingPetService).orEmpty())
                setTextColor(Color.parseColor("#8B949E"))
                textSize = 12f
                gravity = Gravity.CENTER
                setPadding(0, (24 * dp).toInt(), 0, 0)
            })
        }
        roomMessages.forEach { m ->
            val mine = m.optBoolean("mine")
            val tv = TextView(this).apply {
                textSize = 13f
                setTextColor(Color.WHITE)
                setBackgroundResource(if (mine) R.drawable.bg_msg_me else R.drawable.bg_msg_other)
                setPadding((10 * dp).toInt(), (7 * dp).toInt(), (10 * dp).toInt(), (7 * dp).toInt())
                maxWidth = (resources.displayMetrics.widthPixels * 0.62f).toInt()
                text = if (mine) {
                    m.optString("body")
                } else {
                    val nick = m.optString("nick")
                    SpannableStringBuilder().apply {
                        append(nick)
                        setSpan(StyleSpan(Typeface.BOLD), 0, nick.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        setSpan(ForegroundColorSpan(Color.parseColor("#CECBF6")), 0, nick.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        append("\n").append(m.optString("body"))
                    }
                }
            }
            list.addView(tv, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = if (mine) Gravity.END else Gravity.START
                topMargin = (6 * dp).toInt()
            })
        }
        view.findViewById<ScrollView>(R.id.sv_room).let { sv -> sv.post { sv.fullScroll(View.FOCUS_DOWN) } }
    }

    /** Salin kode ke clipboard lalu buka menu Bagikan (WA, dll). */
    private fun shareRoomCode(code: String) {
        (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager)
            .setPrimaryClip(ClipData.newPlainText("Kode room", code))
        Toast.makeText(this, getString(R.string.room_code_copied, code), Toast.LENGTH_SHORT).show()
        closeRoomWindow() // supaya menu Bagikan tidak tertutup jendela room
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, getString(R.string.room_share_text, code))
        try {
            startActivity(Intent.createChooser(send, getString(R.string.room_share)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            Log.w(TAG, "Tidak bisa membuka menu bagikan", e)
        }
    }

    private fun leaveRoom() {
        val code = RoomClient.currentRoom(this) ?: return
        RoomClient.leave(this, code) { }
        RoomClient.saveRoom(this, null)
        RoomClient.setChatMode(this, "ai")
        resetRoomState()
        closeRoomWindow()
        showBubble(getString(R.string.room_left), ROOM_SENT_BUBBLE_MS)
    }

    // =====================================================================
    // Fitur Gerak Sendiri: sesekali jalan pelan ke kiri-kanan / lompat kecil
    // =====================================================================

    private val wanderRunnable = Runnable {
        doWander()
        scheduleWander()
    }

    /** Jadwalkan gerakan berikutnya secara acak (8-18 detik lagi). */
    private fun scheduleWander() {
        mainHandler.removeCallbacks(wanderRunnable)
        mainHandler.postDelayed(wanderRunnable, Random.nextLong(WANDER_MIN_DELAY_MS, WANDER_MAX_DELAY_MS))
    }

    private fun isAutoMoveEnabled(): Boolean =
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getBoolean(KEY_AUTO_MOVE, true)

    /** Bergerak hanya saat santai: tidak disentuh, tidak tidur, chat & gelembung tertutup. */
    private fun canWander(): Boolean =
        floatingView != null &&
            isAutoMoveEnabled() &&
            !isTouching &&
            !isSleeping &&
            chatWindowView == null &&
            meowBubble.visibility != View.VISIBLE &&
            moveAnimator?.isRunning != true &&
            wanderAnimator?.isRunning != true

    private fun doWander() {
        if (!canWander()) return
        if (Random.nextInt(100) < 65) wanderWalk() else wanderHop()
    }

    /** Hentikan gerakan yang sedang berjalan (posisi dirapikan oleh listener onEnd/onCancel). */
    private fun stopWander() {
        wanderAnimator?.cancel()
        wanderAnimator = null
        if (::petImage.isInitialized) petImage.rotation = 0f
    }

    /** Jalan pelan 40-120dp ke kiri/kanan sambil sedikit bergoyang. */
    private fun wanderWalk() {
        val view = floatingView ?: return
        val dm = resources.displayMetrics
        val maxX = (dm.widthPixels - view.width).coerceAtLeast(0)
        val startX = layoutParams.x.coerceIn(0, maxX)
        val distance = (Random.nextInt(40, 121) * dm.density).roundToInt()
        var dir = if (Random.nextBoolean()) 1 else -1
        // Kalau terlalu dekat tepi layar, balik arah
        if (startX + dir * distance !in 0..maxX) dir = -dir
        val targetX = (startX + dir * distance).coerceIn(0, maxX)
        if (targetX == startX) return

        val durationMs = (kotlin.math.abs(targetX - startX) / (WANDER_SPEED_DP_PER_S * dm.density) * 1000).toLong()
        wanderAnimator = ValueAnimator.ofInt(startX, targetX).apply {
            duration = durationMs.coerceIn(800L, 4000L)
            addUpdateListener { anim ->
                val v = floatingView ?: return@addUpdateListener
                layoutParams.x = anim.animatedValue as Int
                // Goyang kiri-kanan kecil seperti sedang melangkah
                petImage.rotation = (sin(anim.animatedFraction * PI * 8) * 4).toFloat()
                windowManager.updateViewLayout(v, layoutParams)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    petImage.rotation = 0f
                }
            })
            start()
        }
    }

    /** Lompat kecil (1-2 kali) lalu kembali ke posisi semula. */
    private fun wanderHop() {
        val view = floatingView ?: return
        val dm = resources.displayMetrics
        val startY = layoutParams.y
        val hopPx = (WANDER_HOP_DP * dm.density).coerceAtMost(startY.toFloat()) // jangan keluar layar atas
        if (hopPx < 4 * dm.density) return

        wanderAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 420L
            repeatCount = Random.nextInt(0, 2) // 1 atau 2 lompatan
            addUpdateListener { anim ->
                val v = floatingView ?: return@addUpdateListener
                val f = anim.animatedValue as Float
                layoutParams.y = (startY - sin(f * PI) * hopPx).roundToInt()
                windowManager.updateViewLayout(v, layoutParams)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    // Selalu mendarat di posisi semula, juga saat dibatalkan
                    val v = floatingView ?: return
                    layoutParams.y = startY
                    windowManager.updateViewLayout(v, layoutParams)
                }
            })
            start()
        }
    }

    // =====================================================================
    // Fitur Pengingat: teks muncul di gelembung pada jam yang diatur di menu
    // =====================================================================

    private val reminderRunnable = object : Runnable {
        override fun run() {
            checkReminders()
            mainHandler.postDelayed(this, REMINDER_CHECK_MS)
        }
    }

    /** Cek apakah ada pengingat yang jamnya sama dengan sekarang (tiap pengingat 1x per hari). */
    private fun checkReminders() {
        if (floatingView == null) return
        val now = Calendar.getInstance()
        val hour = now.get(Calendar.HOUR_OF_DAY)
        val minute = now.get(Calendar.MINUTE)
        val stamp = "${now.get(Calendar.YEAR)}-${now.get(Calendar.DAY_OF_YEAR)} $hour:$minute"

        val due = ReminderStore.load(this).firstOrNull { r ->
            r.enabled && r.hour == hour && r.minute == minute && reminderLastFired[r.id] != stamp
        } ?: return
        reminderLastFired[due.id] = stamp
        fireReminder(due)
    }

    private fun fireReminder(reminder: Reminder) {
        if (chatWindowView != null) return // sedang mengetik chat: jangan diganggu
        resetSleepTimer()
        vibrate()
        playCustomSound()
        showBubble(reminder.text.ifBlank { getString(R.string.reminder_default_text) }, REMINDER_BUBBLE_MS)
        // Lompat kecil supaya pengingat lebih terlihat
        petImage.animate().scaleX(1.15f).scaleY(1.15f).setDuration(150).withEndAction {
            petImage.animate().scaleX(1f).scaleY(1f).setDuration(150).start()
        }.start()
    }

    // =====================================================================
    // Suara kustom (.mp3/.wav) dengan MediaPlayer
    // =====================================================================

    /** Putar suara kustom dari internal storage; tidak ada -> tetap memakai getar bawaan. */
    private fun playCustomSound() {
        // Bisa dimatikan di menu Efek & Interaksi -> Sentuhan
        if (!getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getBoolean(KEY_TOUCH_SOUND, true)) return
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
        // Bisa dimatikan di menu Efek & Interaksi -> Sentuhan
        if (!getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getBoolean(KEY_VIBRATE, true)) return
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
        moveAnimator?.cancel()
        wanderAnimator?.cancel()
        mediaPlayer?.release()
        mediaPlayer = null
        // Batalkan request Chat AI yang masih berjalan
        okHttpClient.dispatcher.cancelAll()
        // Hapus kotak chat (window kedua) jika masih terpasang
        chatWindowView?.let {
            try {
                windowManager.removeView(it)
            } catch (e: Exception) {
                Log.w(TAG, "Kotak chat sudah tidak terpasang", e)
            }
        }
        chatWindowView = null
        chatEditText = null
        closeRoomWindow()
        if (::petImage.isInitialized) Glide.with(applicationContext).clear(petImage)
        // Wajib: hapus view dari window agar tidak terjadi leak
        floatingView?.let { windowManager.removeView(it) }
        floatingView = null
        isRunning = false
    }

    companion object {
        private const val TAG = "FloatingPetService"
        private const val ROOM_POLL_MS = 5_000L         // cek pesan room tiap 5 detik
        private const val ROOM_POLL_OPEN_MS = 2_500L    // lebih sering saat jendela room terbuka
        private const val ROOM_BUBBLE_MS = 6_000L
        private const val ROOM_SENT_BUBBLE_MS = 2_500L
        private const val ROOM_MAX_KEEP = 150
        private const val WANDER_MIN_DELAY_MS = 8_000L   // jeda acak antar gerakan
        private const val WANDER_MAX_DELAY_MS = 18_000L
        private const val WANDER_SPEED_DP_PER_S = 45f    // kecepatan jalan pelan
        private const val WANDER_HOP_DP = 26f            // tinggi lompatan
        private const val REMINDER_CHECK_MS = 20_000L    // cek pengingat tiap 20 detik
        private const val REMINDER_BUBBLE_MS = 12_000L   // lama gelembung pengingat tampil
        private const val TOUCH_SLOP_DP = 20f      // dp; geser di bawah ini = tap / tekan lama
        private const val MOVE_DURATION_MS = 250L  // durasi animasi naik/turun saat chat dibuka/ditutup
        private const val LONG_PRESS_TIMEOUT_MS = 400L // durasi tekan lama -> Chat AI

        // Durasi tampil gelembung (ms)
        private const val MEOW_BUBBLE_MS = 1000L
        private const val REPLY_BUBBLE_MS = 6000L
        private const val ERROR_BUBBLE_MS = 4000L
        // Pengaman gelembung "Sedang berpikir..." (read timeout 60 dtk + margin)
        private const val REPLY_SAFETY_HIDE_MS = 75_000L
        // Kotak chat diangkat ke atas 58% tinggi layar agar tidak tertutup keyboard
        private const val IME_SAFE_BOTTOM_RATIO = 0.58f

        // Nama file SharedPreferences & key yang dipakai bersama MainActivity
        const val PREFS_NAME = "floating_pet_prefs"
        const val KEY_CUSTOM_PET_PATH = "custom_pet_path"
        const val KEY_CUSTOM_SOUND_PATH = "custom_sound_path"
        const val KEY_PET_SIZE = "pet_size"
        const val KEY_LAST_CRASH = "last_crash"
        const val KEY_API_KEY = "api_key"
        const val KEY_BASE_URL = "base_url"
        const val KEY_MODEL = "model"
        const val KEY_AUTO_MOVE = "auto_move"
        const val KEY_BUBBLE_COLOR = "bubble_color"
        const val KEY_TEXT_COLOR = "bubble_text_color"
        const val KEY_TAP_TEXTS = "tap_texts"
        const val KEY_SLEEP_TEXT = "sleep_text"
        const val KEY_AI_NAME = "ai_name"
        const val KEY_AI_CALL = "ai_call_user"
        const val KEY_AI_TRAITS = "ai_traits"
        const val KEY_VIBRATE = "vibrate_on_touch"
        const val KEY_TOUCH_SOUND = "sound_on_touch"
        const val KEY_VIBRATE_PROMPTED = "vibrate_prompted"

        /** Sifat AI yang diisi pengguna; kosong -> sifat bawaan. */
        fun aiTraits(context: android.content.Context): String =
            context.getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE)
                .getString(KEY_AI_TRAITS, null).orEmpty().trim()
                .ifEmpty { context.getString(R.string.persona_traits_default) }

        /**
         * Persona Chat AI dari menu Kepribadian AI (nama, panggilan, sifat).
         * Tidak lagi memaksa kata "Meong": gaya bicara mengikuti sifat yang diisi.
         */
        fun buildSystemPrompt(context: android.content.Context): String {
            val p = context.getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE)
            val name = p.getString(KEY_AI_NAME, null).orEmpty().trim()
            val call = p.getString(KEY_AI_CALL, null).orEmpty().trim()
            return buildString {
                append("Kamu adalah teman virtual di aplikasi Your Friends")
                if (name.isNotEmpty()) append(" bernama ").append(name)
                append(". ")
                if (call.isNotEmpty()) append("Panggil pengguna dengan sebutan \"").append(call).append("\". ")
                append("Sifat dan gaya bicaramu: ").append(aiTraits(context)).append(". ")
                append("Jawab dalam bahasa Indonesia dengan singkat, maksimal 2-3 kalimat. ")
                append("Jangan gunakan format markdown.")
            }
        }

        /** Daftar teks saat di-tap (dipisah koma di menu). Kosong -> "Meow!". */
        fun tapTexts(context: android.content.Context): List<String> {
            val raw = context.getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE)
                .getString(KEY_TAP_TEXTS, null)
            val list = raw.orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() }
            return list.ifEmpty { listOf(context.getString(R.string.meow_text)) }
        }

        fun randomTapText(context: android.content.Context): String = tapTexts(context).random()

        /** Teks saat tidur. Kosong -> "Zzz...". */
        fun sleepText(context: android.content.Context): String =
            context.getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE)
                .getString(KEY_SLEEP_TEXT, null).orEmpty().trim()
                .ifEmpty { context.getString(R.string.zzz_text) }

        /** Terapkan warna gelembung & teks yang dipilih (jika belum dipilih, pakai bawaan). */
        fun applyBubbleStyle(context: android.content.Context, bubble: TextView) {
            val p = context.getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE)
            if (p.contains(KEY_BUBBLE_COLOR)) {
                (bubble.background?.mutate() as? GradientDrawable)?.setColor(p.getInt(KEY_BUBBLE_COLOR, 0))
            }
            if (p.contains(KEY_TEXT_COLOR)) bubble.setTextColor(p.getInt(KEY_TEXT_COLOR, 0))
        }

        // Preset penyedia AI (format OpenAI-compatible)
        const val ZAI_BASE_URL = "https://api.z.ai/api/paas/v4/"
        const val ZAI_MODEL = "glm-4.7-flash"
        const val OPENROUTER_BASE_URL = "https://openrouter.ai/api/v1/"
        // "openrouter/free" = router gratis resmi OpenRouter: otomatis memilih model
        // gratis yang sedang tersedia, jadi tidak rusak saat model :free tertentu
        // dihentikan (contoh: z-ai/glm-5.3-flash:free sekarang sudah berbayar)
        const val OPENROUTER_MODEL = "openrouter/free"

        /** Alamat API: isian di aplikasi (prioritas), kalau kosong bawaan build. */
        fun resolveBaseUrl(context: android.content.Context): String {
            val saved = context.getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE)
                .getString(KEY_BASE_URL, null).orEmpty().trim()
            return if (saved.isNotBlank()) saved else OPENROUTER_BASE_URL // bawaan: OpenRouter
        }

        /** Nama model: isian di aplikasi (prioritas), kalau kosong bawaan build. */
        fun resolveModel(context: android.content.Context): String {
            val saved = context.getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE)
                .getString(KEY_MODEL, null).orEmpty().trim()
            return if (saved.isNotBlank()) saved else OPENROUTER_MODEL // bawaan: openrouter/free
        }

        /**
         * API key yang dipakai: yang diisi pengguna di aplikasi (prioritas),
         * kalau kosong pakai yang tertanam saat build (env ZAI_API_KEY).
         * Spasi/enter/karakter tak terlihat dibuang supaya header HTTP valid.
         */
        fun resolveApiKey(context: android.content.Context): String {
            val saved = context.getSharedPreferences(PREFS_NAME, android.content.Context.MODE_PRIVATE)
                .getString(KEY_API_KEY, null).orEmpty()
            val raw = if (saved.isNotBlank()) saved else BuildConfig.API_KEY
            return raw.filter { it in '!'..'~' }
        }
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
