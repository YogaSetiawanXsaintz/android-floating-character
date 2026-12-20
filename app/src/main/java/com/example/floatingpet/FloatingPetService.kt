package com.example.floatingpet

import android.animation.Animator
import android.animation.ObjectAnimator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import android.widget.HorizontalScrollView
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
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
import android.view.animation.LinearInterpolator
import android.os.SystemClock
import android.webkit.JavascriptInterface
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
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import com.bumptech.glide.Glide
import com.bumptech.glide.load.resource.gif.GifDrawable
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
import kotlin.math.cos
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * Service yang menampilkan karakter melayang di atas aplikasi lain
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
 * - Papan Tulis Bersama: tekan lama karakter -> tab "Papan" (bila punya room berdua),
 *   coretan & pesan singkat muncul di dekat karakter pasangan.
 * - Rindu: tombol hati di bawah karakter -> HP pasangan bergetar dengan pola detak
 *   jantung dan karakternya bangun membawa papan "Pacarmu kangen nih...".
 * - Hemat baterai: cek server makin jarang saat karakter tidur / layar mati / mode
 *   hemat daya, gerak sendiri & animasi GIF berhenti saat tidak perlu.
 */
class FloatingPetService : Service() {

    private lateinit var windowManager: WindowManager
    private lateinit var layoutParams: WindowManager.LayoutParams
    private var floatingView: View? = null
    private lateinit var petImage: ImageView
    private lateinit var pet3dView: WebView
    // Menu efek melingkar (tekan lama -> tab Efek). Hilang begitu satu efek dipilih.
    private var effectMenuView: View? = null
    private var effectPage = 0
    private var effectTab = "mv"
    private var pendingBubble: Pair<CharSequence, Long>? = null
    private val effectMenuTimeout = Runnable { closeEffectMenu() }
    private lateinit var meowBubble: TextView
    private lateinit var petBadge: TextView
    private lateinit var streakBadge: TextView

    // ===== Api Cinta (love streak) =====
    private var sickAnimator: ObjectAnimator? = null
    private var effectView: View? = null
    private var brokenNotified = setOf<String>()   // room yang sudah diberi tahu "api padam"
    private var greetInFlight = false

    private lateinit var roomActions: View

    // ===== Papan Tulis Bersama & Rindu =====
    private lateinit var noteCard: View
    private lateinit var noteImage: ImageView
    private lateinit var noteText: TextView
    private lateinit var noteFrom: TextView
    private lateinit var missButton: TextView
    /** Bingkai karakter (gambar / WebView 3D + tombol kecil di pojoknya). */
    private lateinit var petFrame: View
    /** Bagian kosong (transparan) di kiri/atas/kanan/bawah kotak 3D, pecahan 0..1 dari yf3d.js. */
    @Volatile private var petBounds = floatArrayOf(0f, 0f, 0f, 0f)
    /** Hewan 3D yang aktif (cat, pug, fox, pig, llama, cow, horse, duck). */
    private var currentAnimal = "cat"
    /** Gaya karakter 3D: normal, lucu, ganas. */
    private var currentStyle = "normal"
    private var lastPetInnerX = Int.MIN_VALUE
    private var stackGravity = Gravity.CENTER_HORIZONTAL
    private var dragInitialX = 0
    private var dragInitialY = 0
    private var lastTouchRawX = 0f
    private var lastTouchRawY = 0f
    private var lastFacingAt = 0L
    private var lastFacingDir = 0
    /** Mode "Lihat 3D": geser jari memutar model, bukan memindahkan karakter. */
    private var view3dMode = false
    private val exitView3dRunnable = Runnable {
        view3dMode = false
        js3d("YF.endView()")
    }
    private var boardWindowView: View? = null
    private var boardView: BoardView? = null
    private var boardTargetIdx = 0
    private var boardSending = false
    private val boardKnownNote = mutableMapOf<String, Long>() // id room -> id coretan terakhir yang sudah tampil
    private val boardKnownMiss = mutableMapOf<String, Long>() // id room -> id rindu terakhir yang sudah diterima
    private var missSending = false

    // ===== Hemat baterai =====
    private var screenOn = true
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> onScreenChanged(false)
                Intent.ACTION_SCREEN_ON, Intent.ACTION_USER_PRESENT -> onScreenChanged(true)
            }
        }
    }

    // ===== Room chat (banyak room) =====
    private var rooms = listOf<RoomInfo>()
    private var roomsLoaded = false
    private val roomKnownLast = mutableMapOf<String, Long>() // id room -> id pesan terakhir yang sudah diketahui
    private var roomListInFlight = false
    private var roomFetchInFlight: String? = null
    private var roomWindowView: View? = null
    private var roomMode = RoomMode.LIST
    private var roomMenuOpen = false
    private var openRoomId: String? = null
    private var openRoomName = ""
    private var openRoomOwner = false
    private var openLastId = 0L
    private var openHistoryLoaded = false
    private var openOnline = 0
    private var openMembers = 0
    private var openPeople = JSONArray()
    private val openMessages = mutableListOf<JSONObject>()
    private var bubbleTarget: ReplyTarget? = null   // pesan room yang sedang tampil di gelembung
    private var replyTarget: ReplyTarget? = null    // pesan yang sedang dibalas di kotak chat
    private var shareCodeShown: String? = null      // kode asli, hanya selama layar Bagikan terbuka
    private var confirmTitle = ""
    private var confirmMessage = ""
    private var confirmAction = ""
    private var confirmDanger = false
    private var confirmOnYes: (() -> Unit)? = null
    private var confirmReturnMode = RoomMode.LIST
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
            // Dipanggil saat pengguna memilih gambar baru di HomeActivity sambil service berjalan
            ACTION_RELOAD_IMAGE -> if (::petImage.isInitialized) loadPetImage()
            // Tema warna / bingkai menyala diganti di halaman Tema warna
            ACTION_THEME_CHANGED -> if (::petImage.isInitialized) applyServiceTheme()
            // Dipanggil saat slider ukuran digeser di HomeActivity sambil service berjalan
            ACTION_UPDATE_SIZE -> if (::petImage.isInitialized) applyPetSize()
            // Dibuka dari notifikasi pesan room
            ACTION_OPEN_ROOM -> intent.getStringExtra(EXTRA_ROOM_ID)?.let { id ->
                mainHandler.post { if (floatingView != null) openRoomWindow(id) }
            }
        }
        goForegroundPet()
        return START_STICKY
    }

    /**
     * Jadikan layanan depan (notifikasi diam di laci notifikasi). Tanpa ini Android / penghemat
     * baterai (Xiaomi, Oppo, Vivo, Samsung) mematikan karakter saat aplikasi ditutup dari "terbaru"
     * atau setelah beberapa menit — karakter & aplikasi seperti "keluar sendiri" tanpa crash.
     */
    private fun goForegroundPet() {
        try {
            NotifyCenter.createChannels(this)
            val open = android.app.PendingIntent.getActivity(
                this, ID_PET_FG, Intent(this, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT
            )
            val n = androidx.core.app.NotificationCompat.Builder(this, NotifyCenter.CH_BG)
                .setSmallIcon(R.drawable.ic_bell)
                .setContentTitle(getString(R.string.pet_fg_title))
                .setContentText(getString(R.string.pet_fg_text))
                .setPriority(androidx.core.app.NotificationCompat.PRIORITY_MIN)
                .setOngoing(true)
                .setShowWhen(false)
                .setContentIntent(open)
                .build()
            androidx.core.app.ServiceCompat.startForeground(
                this, ID_PET_FG, n,
                if (Build.VERSION.SDK_INT >= 34) android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
            )
        } catch (e: Exception) {
            Log.w(TAG, "Tidak bisa jadi layanan depan", e)
        }
    }

    private var trimNoted = false
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (!trimNoted && level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL &&
            level != android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            trimNoted = true
            val rt = Runtime.getRuntime()
            CrashLog.note(this, "MEMORI HP HAMPIR PENUH", "trim level $level · heap ${(rt.totalMemory() - rt.freeMemory()) / 1048576} MB")
        }
    }

    @SuppressLint("InflateParams", "ClickableViewAccessibility")
    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager

        // 1. Inflate layout overlay (pet + tombol X + gelembung teks).
        //    Kotak Chat AI TIDAK berada di layout ini (window terpisah).
        val root = LayoutInflater.from(this).inflate(R.layout.floating_pet_layout, null)
        petImage = root.findViewById(R.id.pet_image)
        pet3dView = root.findViewById(R.id.pet_3d_view)
        meowBubble = root.findViewById(R.id.meow_bubble)
        Recipes.sync(this)
        CrashLog.collectExitReasons(this)
        CrashLog.flush(this)
        petBadge = root.findViewById(R.id.pet_badge)
        streakBadge = root.findViewById(R.id.streak_badge)
        streakBadge.setOnClickListener { openStreakPage() }
        roomActions = root.findViewById(R.id.room_actions)
        // Gelembung pesan room: ketuk gelembung / "Buka room" = buka room itu, "Balas" = balas langsung
        meowBubble.setOnClickListener {
            if (roomActions.visibility == View.VISIBLE) bubbleTarget?.let { openRoomWindow(it.roomId) }
        }
        root.findViewById<View>(R.id.btn_bubble_open).setOnClickListener { bubbleTarget?.let { openRoomWindow(it.roomId) } }
        root.findViewById<View>(R.id.btn_bubble_reply).setOnClickListener { replyFromBubble() }
        noteCard = root.findViewById(R.id.note_card)
        noteImage = root.findViewById(R.id.note_image)
        noteText = root.findViewById(R.id.note_text)
        noteFrom = root.findViewById(R.id.note_from)
        noteCard.setOnClickListener { noteCard.visibility = View.GONE }
        missButton = root.findViewById(R.id.btn_miss)
        missButton.setOnClickListener { sendMiss() }
        petFrame = root.findViewById(R.id.pet_frame)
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
            // NO_LIMITS: bagian transparan di sekitar model 3D boleh keluar layar,
            // jadi badan karakter bisa menempel sampai pojok / tepi layar.
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 80   // posisi awal (px dari kiri)
            y = 240  // posisi awal (px dari atas)
        }

        // 3. Tampilkan karakter di atas layar
        windowManager.addView(root, layoutParams)
        floatingView = root

        // Gelembung teks berada DI ATAS karakter di layout yang sama. Tanpa ini,
        // setiap kali gelembung muncul (mis. "Sedang berpikir..." setelah Kirim)
        // window membesar ke BAWAH dan karakter terdorong turun, bahkan bisa
        // terdorong keluar layar bila posisinya di bawah. Di sini window
        // digeser ke atas sebesar perubahan tinggi, jadi karakter tetap diam.
        root.addOnLayoutChangeListener { v, _, top, _, bottom, _, oldTop, _, oldBottom ->
            // Horizontal: lebar window ikut lebar gelembung. Window digeser sebesar
            // perubahan posisi karakter di dalamnya, jadi karakter tidak ikut bergeser.
            val inner = petInnerX()
            val dx = if (lastPetInnerX == Int.MIN_VALUE) 0 else inner - lastPetInnerX
            lastPetInnerX = inner
            val oldH = oldBottom - oldTop
            val newH = bottom - top
            var dy = 0
            if (oldH > 0 && newH != oldH) {
                if (bubbleShiftHandled) bubbleShiftHandled = false
                else if (!(isTouching || moveAnimator?.isRunning == true || wanderAnimator?.isRunning == true)) dy = newH - oldH
            }
            if (dx == 0 && dy == 0) return@addOnLayoutChangeListener
            dragInitialX -= dx
            v.post {
                if (floatingView == null) return@post
                layoutParams.x -= dx
                if (dy != 0) {
                    val maxY = (resources.displayMetrics.heightPixels - newH).coerceAtLeast(0)
                    layoutParams.y = (layoutParams.y - dy).coerceIn(0, maxY)
                }
                wmUpdate(v, layoutParams)
            }
        }

        // 4. Muat gambar (kustom dari galeri, atau default) lalu terapkan ukuran slider
        loadPetImage()
        applyPetSize()
        meowBubble.setTag(R.id.yf_theme_skip, true)
        applyServiceTheme()
        RoomClient.setTheme(this, YfTheme.current(this).id) {}

        // 5. Interaksi
        closeButton.setOnClickListener { stopByUser = true; stopSelf() }
        setupDragAndTap()

        // 6. Mulai timer auto-sleep (5 menit tanpa sentuhan -> tidur)
        resetSleepTimer()

        // 7. Karakter bergerak sendiri sesekali (pengingat kini lewat alarm sistem)
        scheduleWander()
        // 8. Room chat: cek pesan baru dari semua room secara berkala
        mainHandler.post(roomPollRunnable)
        // 9. Hemat baterai: tahu kapan layar mati / nyala
        registerScreenReceiver()
        isRunning = true
        instance = this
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
    private fun openChatInput(reply: ReplyTarget? = null) {
        if (chatWindowView != null) return
        replyTarget = reply

        val chatView = LayoutInflater.from(this).inflate(R.layout.floating_chat_input, null)
        val editText = chatView.findViewById<EditText>(R.id.chat_input)
        chatView.findViewById<View>(R.id.btn_send).setOnClickListener { sendChat() }
        setupChatTabs(chatView, editText, reply)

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
        YfTheme.attachLive(chatView)
        chatEditText = editText

        // Fokuskan kolom pesan lalu tampilkan keyboard
        val target = editText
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
        replyTarget = null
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
        roomActions.visibility = View.GONE
        val view = floatingView ?: return
        if (offset <= 0) return
        val maxY = (resources.displayMetrics.heightPixels - (view.height - offset)).coerceAtLeast(0)
        layoutParams.y = (layoutParams.y + offset).coerceIn(0, maxY)
        bubbleShiftHandled = true
        wmUpdate(view, layoutParams)
    }

    /** Tinggi gelembung teks (+ margin) yang sedang tampil di atas karakter. */
    private fun bubbleOffset(): Int {
        if (meowBubble.visibility != View.VISIBLE || meowBubble.height <= 0) return 0
        val margin = (meowBubble.layoutParams as? ViewGroup.MarginLayoutParams)?.bottomMargin ?: 0
        var extra = 0
        if (roomActions.visibility == View.VISIBLE && roomActions.height > 0) {
            extra = roomActions.height + ((roomActions.layoutParams as? ViewGroup.MarginLayoutParams)?.bottomMargin ?: 0)
        }
        return meowBubble.height + margin + extra
    }

    /** Geser/ubah jendela dengan aman: abaikan bila jendela sudah dilepas (dulu bisa crash -> karakter hilang). */
    private fun wmUpdate(v: View?, p: ViewGroup.LayoutParams) {
        if (v == null) return
        try { windowManager.updateViewLayout(v, p) } catch (e: Exception) { Log.w(TAG, "updateViewLayout dilewati", e) }
    }

    /**
     * Simpan error terakhir (stack trace) ke SharedPreferences sebelum aplikasi
     * crash, supaya bisa dilihat di layar utama (HomeActivity) dan disalin.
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
                floatingView?.let { wmUpdate(it, layoutParams) }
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

        // Mode balas dari gelembung: pesan dikirim ke room asal pesan, bukan ke AI
        replyTarget?.let { target ->
            closeChatInput()
            sendRoomMessage(target.roomId, message)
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
        val p = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val customPath = p.getString(KEY_CUSTOM_PET_PATH, null)
        val mode = p.getString(KEY_CHARACTER_MODE, null)
            ?: if (customPath != null) MODE_CUSTOM else MODE_3D

        petBounds = floatArrayOf(0f, 0f, 0f, 0f)
        if (mode == MODE_CUSTOM && customPath != null && File(customPath).exists()) {
            pet3dView.visibility = View.GONE
            applyBoundsToButtons()
            petFrame.post { updateGlow() }
            petImage.alpha = 1f
            val file = File(customPath)
            Glide.with(this).load(file)
                .signature(ObjectKey(file.lastModified()))
                .into(petImage)
        } else {
            // Karakter utama adalah model kucing 3D yang sama dengan halaman preview.
            Glide.with(this).clear(petImage)
            petImage.setImageDrawable(null)
            petImage.alpha = 0f
            pet3dView.visibility = View.VISIBLE
            pet3dView.setBackgroundColor(Color.TRANSPARENT)
            pet3dView.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            pet3dView.settings.javaScriptEnabled = true
            pet3dView.settings.domStorageEnabled = true
            pet3dView.settings.allowFileAccess = true
            pet3dView.settings.cacheMode = WebSettings.LOAD_DEFAULT
            pet3dView.webChromeClient = WebChromeClient()
            // three.js, mesin yf3d & model hewan dilayani dari assets APK (/yf-local/...)
            pet3dView.webViewClient = Yf3d.client(this) { dead -> onRenderGone(dead) }
            pet3dView.addJavascriptInterface(petJs, "YFAndroid")
            currentAnimal = Yf3d.normalize(p.getString(KEY_ANIMAL, "cat"))
            currentStyle = Yf3d.normalizeStyle(p.getString(KEY_STYLE, "normal"))
            pet3dView.loadDataWithBaseURL(
                Yf3d.BASE_URL,
                Yf3d.html(this, "floating.html", currentAnimal, currentStyle),
                "text/html",
                "UTF-8",
                null
            )
        }
    }

    private var lastRenderGone = 0L

    /**
     * Proses gambar 3D mati (biasanya memori habis karena model gift terlalu berat).
     * WebView lama tidak bisa dipakai lagi: ganti dengan yang baru supaya aplikasi tidak ikut tertutup.
     * Karakter gift online / mati 2× dalam semenit → kembali ke Kucing agar tidak berulang.
     */
    private fun onRenderGone(dead: WebView) {
        val parent = dead.parent as? ViewGroup ?: return
        val idx = parent.indexOfChild(dead)
        val lp = dead.layoutParams
        parent.removeView(dead)
        try { dead.destroy() } catch (e: Exception) {}
        val fresh = WebView(this).apply { id = R.id.pet_3d_view; layoutParams = lp }
        parent.addView(fresh, idx)
        pet3dView = fresh
        pet3dView.setOnTouchListener { _, event ->
            petImage.dispatchTouchEvent(MotionEvent.obtain(event))
            true
        }
        val now = SystemClock.elapsedRealtime()
        if (Yf3d.isOnline(currentAnimal) || now - lastRenderGone < 60_000) {
            val name = Yf3d.name(this, currentAnimal)
            getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().putString(KEY_ANIMAL, "cat").apply()
            Toast.makeText(this, getString(R.string.render_gone_fallback, name), Toast.LENGTH_LONG).show()
        }
        lastRenderGone = now
        loadPetImage()
        applyPetSize()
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
        pet3dView.layoutParams = pet3dView.layoutParams.apply { width = sizePx; height = sizePx }
        pet3dView.requestLayout()
        applyBoundsToButtons()
        petFrame.post { updateGlow() }

        // Setelah layout baru terukur, pastikan karakter tidak melewati dasar layar
        floatingView?.post {
            val view = floatingView ?: return@post
            val maxY = (resources.displayMetrics.heightPixels - view.height - 8).coerceAtLeast(0)
            if (layoutParams.y > maxY) {
                layoutParams.y = maxY
                wmUpdate(view, layoutParams)
            }
        }
    }

    private fun play3dAnimation(name: String) {
        if (!::pet3dView.isInitialized || pet3dView.visibility != View.VISIBLE) return
        pet3dView.evaluateJavascript("window.playCatAnimation && window.playCatAnimation('$name');", null)
        wakeUp()
        resetSleepTimer()
    }

    /** Jalankan perintah ke mesin 3D (window.YF) tanpa membangunkan karakter. */
    private fun js3d(code: String) {
        if (!::pet3dView.isInitialized || pet3dView.visibility != View.VISIBLE) return
        pet3dView.evaluateJavascript("try{window.YF&&$code}catch(e){}", null)
    }

    private fun is3dActive(): Boolean = ::pet3dView.isInitialized && pet3dView.visibility == View.VISIBLE

    /** Karakter 3D menghadap arah gerak: 1 = kanan, -1 = kiri (dikirim maksimal tiap 300 ms). */
    private fun face3d(dir: Int) {
        if (dir == 0 || !is3dActive()) return
        val now = SystemClock.uptimeMillis()
        if (dir == lastFacingDir && now - lastFacingAt < 300) return
        lastFacingDir = dir
        lastFacingAt = now
        js3d("YF.setFacing($dir)")
    }

    /** Dipanggil halaman 3D (thread JS): ukuran bagian transparan di sekitar badan hewan. */
    private val petJs = object {
        @JavascriptInterface
        fun onBounds(json: String) {
            try {
                val o = JSONObject(json)
                fun f(k: String) = o.optDouble(k, 0.0).toFloat().coerceIn(0f, 0.45f)
                petBounds = floatArrayOf(f("left"), f("top"), f("right"), f("bottom"))
            } catch (e: Exception) {
                return
            }
            mainHandler.post { applyBoundsToButtons(); updateGlow() }
        }

        @JavascriptInterface
        fun onAnimal(id: String) {}
    }

    private fun petInnerX(): Int {
        if (!::petFrame.isInitialized) return 0
        return petFrame.left + ((petFrame.parent as? View)?.left ?: 0)
    }

    private fun petInnerY(): Int {
        if (!::petFrame.isInitialized) return 0
        return petFrame.top + ((petFrame.parent as? View)?.top ?: 0)
    }

    private fun activeBounds(): FloatArray = if (is3dActive()) petBounds else floatArrayOf(0f, 0f, 0f, 0f)

    /** Tombol X & tombol Rindu menempel ke badan hewan, bukan ke pojok kotak transparan. */
    private fun applyBoundsToButtons() {
        val view = floatingView ?: return
        val size = pet3dView.layoutParams?.width?.takeIf { it > 0 } ?: return
        val b = activeBounds()
        (missButton.layoutParams as? FrameLayout.LayoutParams)?.let {
            it.marginEnd = (b[2] * size * 0.75f).roundToInt() + dp(2)
            it.bottomMargin = (b[3] * size * 0.75f).roundToInt() + dp(2)
            missButton.layoutParams = it
        }
        view.findViewById<View>(R.id.btn_close)?.let { c ->
            (c.layoutParams as? FrameLayout.LayoutParams)?.let {
                it.marginEnd = (b[2] * size * 0.75f).roundToInt() + dp(2)
                it.topMargin = (b[1] * size * 0.75f).roundToInt() + dp(2)
                c.layoutParams = it
            }
        }
    }

    /**
     * Batas posisi window [minX, maxX, minY, maxY]. Bagian transparan kotak 3D dan
     * ruang kosong di samping karakter boleh keluar layar, jadi badan hewan bisa
     * menempel ke tepi & pojok layar.
     */
    private fun windowRange(): IntArray {
        val v = floatingView ?: return intArrayOf(0, 0, 0, 0)
        val dm = resources.displayMetrics
        val innerX = petInnerX()
        val innerY = petInnerY()
        val pw = petFrame.width
        val ph = petFrame.height
        val b = activeBounds()
        val slackL = innerX + (b[0] * pw * 0.85f).toInt()
        val slackR = (v.width - innerX - pw).coerceAtLeast(0) + (b[2] * pw * 0.85f).toInt()
        // Ke atas hanya bila tidak ada gelembung di atas karakter
        val slackT = if (innerY <= 0) (b[1] * ph * 0.85f).toInt() else 0
        val slackB = (v.height - innerY - ph).coerceAtLeast(0) + (b[3] * ph * 0.85f).toInt()
        val minX = -slackL
        val maxX = (dm.widthPixels - v.width + slackR).coerceAtLeast(minX)
        val minY = -slackT
        val maxY = (dm.heightPixels - v.height + slackB).coerceAtLeast(minY)
        return intArrayOf(minX, maxX, minY, maxY)
    }

    /**
     * Gelembung teks rata kiri saat karakter di tepi kiri, rata kanan di tepi kanan,
     * tengah selain itu, supaya gelembung tidak terpotong dan karakter tidak bergeser.
     */
    private fun updateStackGravity() {
        val root = floatingView as? LinearLayout ?: return
        if (!::petFrame.isInitialized || petFrame.width <= 0) return
        val w = resources.displayMetrics.widthPixels
        val cx = layoutParams.x + petInnerX() + petFrame.width / 2
        val g = when {
            cx < w * 0.3f -> Gravity.START
            cx > w * 0.7f -> Gravity.END
            else -> Gravity.CENTER_HORIZONTAL
        }
        if (g != stackGravity) {
            stackGravity = g
            root.gravity = g
        }
    }

    /** Mode Lihat 3D: geser jari untuk memutar hewan ke segala arah. */
    private fun startView3d() {
        if (!is3dActive()) return
        stopWander()
        view3dMode = true
        wakeUp()
        resetSleepTimer()
        showBubble(getString(R.string.view3d_hint), 3500L)
        mainHandler.removeCallbacks(exitView3dRunnable)
        mainHandler.postDelayed(exitView3dRunnable, 10_000L)
    }

    // =====================================================================
    // Sentuhan: drag, tap "Meow", tekan lama = Chat AI
    // =====================================================================

    /** Logika drag (geser), tap (klik), tekan lama (Chat AI), dan timer auto-sleep. */
    @SuppressLint("ClickableViewAccessibility")
    private fun setupDragAndTap() {
        var touchDownRawX = 0f
        var touchDownRawY = 0f

        // Tap singkat = efek "Meow" (+ suara kustom bila ada)
        // Tap: kalau ada pesan room yang belum dibaca -> buka room, kalau tidak "Meow!"
        petImage.setOnClickListener { onPetTap() }

        pet3dView.setOnTouchListener { _, event ->
            petImage.dispatchTouchEvent(MotionEvent.obtain(event))
            true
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

                    dragInitialX = layoutParams.x
                    dragInitialY = layoutParams.y
                    touchDownRawX = event.rawX
                    touchDownRawY = event.rawY
                    lastTouchRawX = event.rawX
                    lastTouchRawY = event.rawY
                    if (view3dMode) mainHandler.removeCallbacks(exitView3dRunnable)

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
                    val stepX = event.rawX - lastTouchRawX
                    val stepY = event.rawY - lastTouchRawY
                    lastTouchRawX = event.rawX
                    lastTouchRawY = event.rawY
                    // Bedakan antara drag dan tap: kalau jari bergeser > TOUCH_SLOP berarti drag
                    if (!isDraggingGesture && (Math.abs(deltaX) > touchSlopPx || Math.abs(deltaY) > touchSlopPx)) {
                        isDraggingGesture = true
                        mainHandler.removeCallbacks(longPressRunnable) // drag membatalkan tekan lama
                        hideFxChip()
                    }
                    if (isDraggingGesture && view3dMode) {
                        // Mode Lihat 3D: geser = memutar model, karakter tidak berpindah
                        resetSleepTimer()
                        val d = resources.displayMetrics.density
                        js3d("YF.view(${stepX / d}, ${stepY / d})")
                    } else if (isDraggingGesture) {
                        resetSleepTimer() // drag juga dihitung sebagai aktivitas
                        if (abs(stepX) > dp(2)) face3d(if (stepX > 0) 1 else -1)
                        floatingView?.let {
                            // Badan karakter tetap di layar; bagian transparan boleh keluar
                            val r = windowRange()
                            layoutParams.x = (dragInitialX + deltaX).coerceIn(r[0], r[1])
                            layoutParams.y = (dragInitialY + deltaY).coerceIn(r[2], r[3])
                            wmUpdate(it, layoutParams)
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    isTouching = false
                    mainHandler.removeCallbacks(longPressRunnable)
                    if (view3dMode) mainHandler.postDelayed(exitView3dRunnable, 5000L)
                    else if (isDraggingGesture) updateStackGravity()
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
                    if (view3dMode) mainHandler.postDelayed(exitView3dRunnable, 5000L)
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
        showFxChip() // ✨ kecil 3,5 dtk: ketuk untuk membuka lingkaran Gerakan / Efek

        // Karakter sedikit memantul (zoom in-out)
        val target = if (pet3dView.visibility == View.VISIBLE) pet3dView else petImage
        target.animate().scaleX(1.14f).scaleY(1.14f).setDuration(120).withEndAction {
            target.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
        }.start()
    }

    /**
     * Tampilkan teks di gelembung di atas karakter (Meow / Zzz / "Sedang berpikir..." /
     * balasan Chat AI). autoHideMs = 0 berarti tampil sampai digantikan pesan berikutnya.
     */
    private fun showBubble(text: CharSequence, autoHideMs: Long) {
        if (effectMenuView != null) { pendingBubble = text to (if (autoHideMs > 0) autoHideMs else ROOM_BUBBLE_MS); return }
        stopWander() // gelembung muncul -> berhenti bergerak agar posisi tidak kacau
        wakeUp()
        resetSignStyle()
        applyBubbleStyle(this, meowBubble) // warna gelembung & teks dari menu Efek & Interaksi
        meowBubble.animate().cancel()
        meowBubble.text = text
        meowBubble.visibility = View.VISIBLE
        roomActions.visibility = View.GONE // tombol Balas hanya untuk pesan room (dipasang oleh pemanggil)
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
            .withEndAction {
                meowBubble.visibility = View.GONE
                roomActions.visibility = View.GONE
            }
            .start()
    }

    // =====================================================================
    // Fitur Auto-Sleep: 5 menit tanpa sentuhan -> "Zzz..." + gambar meredup
    // =====================================================================

    private fun resetSleepTimer() {
        mainHandler.removeCallbacks(sleepRunnable)
        mainHandler.postDelayed(sleepRunnable, if (isBatterySaving()) SLEEP_TIMEOUT_SAVER_MS else SLEEP_TIMEOUT_MS)
    }

    private val sleepRunnable = Runnable {
        isSleeping = true
        meowBubble.animate().cancel()
        meowBubble.text = sleepText(this)
        roomActions.visibility = View.GONE
        resetSignStyle()
        applyBubbleStyle(this, meowBubble)
        meowBubble.visibility = View.VISIBLE
        meowBubble.alpha = 1f
        meowBubble.scaleX = 1f
        meowBubble.scaleY = 1f
        // Gambar meredup sebagai tanda sedang tidur
        petImage.animate().alpha(0.55f).setDuration(400).start()
        // Hemat baterai: animasi GIF berhenti saat tidur
        updateGifAnimation()
    }

    /** Bangunkan karakter: gambar kembali normal & jelas (gelembung ditangani pemanggil). */
    private fun wakeUp() {
        if (!isSleeping) return
        isSleeping = false
        petImage.animate().alpha(1f).setDuration(200).start()
        updateGifAnimation()
    }

    // =====================================================================
    // Api Cinta: lencana streak, robot demam, sapa harian, efek sentuh per level
    // =====================================================================

    /** Room berdua yang ditampilkan di lencana: yang padam dulu, lalu streak tertinggi. */
    private fun mainStreak(): StreakInfo? {
        val all = rooms.mapNotNull { it.streak }
        return all.firstOrNull { it.broken } ?: all.maxByOrNull { it.streak }
    }

    /** Perbarui lencana "🔥 N Hari", lingkaran warna level, dan keadaan demam. */
    private fun updateStreakUi(notify: Boolean) {
        if (!::streakBadge.isInitialized) return
        val s = mainStreak()
        if (s == null) {
            streakBadge.visibility = View.GONE
            petImage.background = null
            petImage.setPadding(0, 0, 0, 0)
            setSick(false)
            return
        }
        val tier = StreakTier.of(s.streak)
        val color = if (s.broken) Color.parseColor("#8B949E") else tier.color
        streakBadge.text = if (s.broken) getString(R.string.streak_badge_broken) else getString(R.string.streak_badge_fmt, s.streak)
        streakBadge.background = GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setColor(color) }
        streakBadge.visibility = View.VISIBLE
        // Lingkaran warna level di sekeliling karakter (gambar sedikit dikecilkan agar lingkaran terlihat)
        petImage.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setStroke(dp(3), color)
        }
        petImage.setPadding(dp(5), dp(5), dp(5), dp(5))

        val brokenNow = rooms.mapNotNull { it.streak }.filter { it.broken }
        setSick(brokenNow.isNotEmpty())
        val fresh = brokenNow.filter { it.roomId !in brokenNotified }
        brokenNotified = brokenNow.map { it.roomId }.toSet()
        if (notify && fresh.isNotEmpty() && chatWindowView == null && roomWindowView == null) {
            vibrate()
            showBubble(sickText(fresh.first()), REMINDER_BUBBLE_MS)
        } else if (!notify && fresh.isNotEmpty()) {
            // Baru dibuka & api sedang padam: tetap beri tahu sekali
            mainHandler.postDelayed({ if (floatingView != null) showBubble(sickText(fresh.first()), REMINDER_BUBBLE_MS) }, 1500)
        }
    }

    private fun sickText(s: StreakInfo): String {
        val who = s.missed.joinToString(" & ").ifBlank { getString(R.string.streak_someone) }
        return getString(R.string.streak_sick_fmt, who, s.chances)
    }

    /** Robot demam: warna pucat + bergoyang. */
    private fun setSick(on: Boolean) {
        if (on) {
            petImage.colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0.15f) })
            if (sickAnimator == null) {
                sickAnimator = ObjectAnimator.ofFloat(petImage, "rotation", -6f, 6f).apply {
                    duration = 600
                    repeatCount = ValueAnimator.INFINITE
                    repeatMode = ValueAnimator.REVERSE
                    start()
                }
            }
        } else {
            petImage.colorFilter = null
            sickAnimator?.cancel()
            sickAnimator = null
            petImage.rotation = 0f
        }
    }

    /** Ketuk karakter: efek sentuh, lalu sapa Api Cinta (sekali sehari), atau buka room / Meow. */
    private fun onPetTap() {
        playTouchEffect()
        if (greetCouples()) return
        openUnreadRoomOrMeow()
    }

    /**
     * Sapa semua room berdua yang belum disapa hari ini. true bila ada yang disapa
     * (atau api sedang padam dan perlu dinyalakan dulu) sehingga gelembung sudah diisi.
     */
    private fun greetCouples(): Boolean {
        val couples = rooms.mapNotNull { it.streak }.filter { !it.meToday }
        if (couples.isEmpty() || greetInFlight) return false
        // Api padam & masih ada kesempatan: minta dinyalakan dulu supaya streak tidak hilang
        couples.firstOrNull { it.broken && it.chances > 0 }?.let {
            wakeUp(); resetSleepTimer(); vibrate()
            showBubble(sickText(it), REMINDER_BUBBLE_MS)
            return true
        }
        greetInFlight = true
        var pending = couples.size
        val results = mutableListOf<StreakInfo>()
        couples.forEach { c ->
            RoomClient.greet(this, c.roomId) { json ->
                StreakInfo.parse(c.roomId, c.roomName, json?.takeIf { !it.has("error") })?.let { results.add(it) }
                if (--pending > 0) return@greet
                greetInFlight = false
                if (floatingView == null || results.isEmpty()) return@greet
                val byId = results.associateBy { it.roomId }
                rooms = rooms.map { r -> byId[r.id]?.let { r.copy(streak = it) } ?: r }
                updateStreakUi(notify = false)
                showGreetBubble(results.maxByOrNull { it.streak }!!)
            }
        }
        wakeUp(); resetSleepTimer(); vibrate(); playCustomSound()
        petImage.animate().scaleX(1.2f).scaleY(1.2f).setDuration(120).withEndAction {
            petImage.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
        }.start()
        return true
    }

    private fun showGreetBubble(s: StreakInfo) {
        val text = if (s.status == "done") {
            val base = getString(R.string.streak_done_fmt, s.streak, s.partner)
            if (s.streak > 0 && s.streak % 30 == 0) {
                val t = StreakTier.of(s.streak)
                base + "\n" + getString(R.string.streak_tier_up_fmt, t.name, t.effect)
            } else base
        } else {
            getString(R.string.streak_wait_fmt, s.partner)
        }
        showBubble(text, REPLY_BUBBLE_MS)
    }

    /** Efek partikel di sekitar karakter sesuai level (bintang gratis sejak awal; demam = air mata). */
    private fun playTouchEffect() {
        val s = mainStreak()
        val emojis = if (s?.broken == true) StreakTier.SICK else StreakTier.of(s?.streak ?: 0).emojis
        effectView?.let { old -> try { windowManager.removeView(old) } catch (e: Exception) {} }
        effectView = null
        val loc = IntArray(2)
        petImage.getLocationOnScreen(loc)
        val size = dp(260)
        lateinit var view: View
        view = ParticleView(this, emojis) {
            mainHandler.post {
                if (effectView === view) effectView = null
                try { windowManager.removeView(view) } catch (e: Exception) {}
            }
        }
        val params = WindowManager.LayoutParams(
            size, size, overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = loc[0] + petImage.width / 2 - size / 2
            y = loc[1] + petImage.height / 2 - size / 2
        }
        try {
            windowManager.addView(view, params)
            effectView = view
        } catch (e: Exception) {
            Log.w(TAG, "Efek sentuh gagal ditampilkan", e)
        }
    }

    private fun openStreakPage() {
        try {
            startActivity(Intent(this, StreakActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            Log.w(TAG, "Tidak bisa membuka halaman Api Cinta", e)
        }
    }

    // =====================================================================
    // Room chat: banyak room, gelembung berlabel room + Balas, jendela room
    // =====================================================================

    /** Ringkasan satu room dari server (kode room TIDAK pernah ada di sini). */
    private data class RoomInfo(
        val id: String,
        val name: String,
        val owner: Boolean,
        val online: Int,
        val members: Int,
        val unread: Int,
        val lastId: Long,
        val lastNick: String,
        val lastBody: String,
        val lastMine: Boolean,
        val streak: StreakInfo? = null, // Api Cinta (hanya room berisi tepat 2 orang)
        val noteId: Long = 0L,          // id coretan terbaru dari orang lain
        val missId: Long = 0L,          // id rindu terbaru dari orang lain
        val missNick: String = ""
    )

    /** Pesan yang sedang dibalas dari gelembung karakter. */
    private data class ReplyTarget(val roomId: String, val roomName: String, val nick: String, val body: String)

    private enum class RoomMode { LIST, CHAT, ONLINE, SHARE, RENAME, CREATE, JOIN, CONFIRM }

    /**
     * Atur tab di kotak chat. Tab "Room" langsung membuka daftar room.
     * Pada mode balas (dari gelembung), tab disembunyikan dan muncul "Balas ke …".
     */
    private fun setupChatTabs(view: View, editText: EditText, reply: ReplyTarget?) {
        val tabsRow = view.findViewById<View>(R.id.tabs_row)
        val replyTo = view.findViewById<TextView>(R.id.tv_reply_to)
        if (reply != null) {
            tabsRow.visibility = View.GONE
            replyTo.visibility = View.VISIBLE
            replyTo.text = SpannableStringBuilder().apply {
                append(getString(R.string.room_reply_to))
                val s = length
                append(reply.roomName)
                setSpan(ForegroundColorSpan(Color.parseColor("#00E5FF")), s, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(StyleSpan(Typeface.BOLD), s, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                append("\n").append(reply.nick).append(": ").append(reply.body.take(80))
            }
            editText.hint = getString(R.string.room_reply_hint)
            return
        }
        view.findViewById<View>(R.id.tab_ai).setOnClickListener { editText.requestFocus() }
        view.findViewById<View>(R.id.tab_room).setOnClickListener { openRoomWindow(null) }
        // Tab "Papan": buka Papan Tulis Kecil (hanya untuk room berdua)
        view.findViewById<View>(R.id.tab_board).setOnClickListener { openBoard() }
        // Tab "Efek": tombol efek melingkari karakter
        view.findViewById<View>(R.id.tab_effect).setOnClickListener { openEffectMenu() }
        view.findViewById<View>(R.id.tab_gesture).setOnClickListener { openGesturePanel() }
    }

    // =====================================================================
    // Menu efek melingkar: 6 tombol bulat di sekeliling karakter.
    // Begitu satu efek dipilih semua tombol langsung hilang agar tidak
    // menghalangi gerakan. Tidak memilih apa pun -> tertutup sendiri 6 detik.
    // =====================================================================

    private data class EffectItem(val emoji: String, val label: String, val key: String)

    private fun animalEmoji(id: String): String = when (id) {
        "pug" -> "🐶"; "fox" -> "🦊"; "pig" -> "🐷"; "llama" -> "🦙"
        "cow" -> "🐮"; "horse" -> "🐴"; "duck" -> "🦆"; "nala" -> "👧"; "nabila" -> "🧕"; "robot" -> "🤖"
        else -> if (id.startsWith("g_")) "🎁" else "🐱"
    }

    private fun effectItems(is3d: Boolean): List<EffectItem> {
        if (!is3d) return listOf(
            // Karakter gambar / GIF milik sendiri tidak punya animasi 3D: efek gerak sederhana
            EffectItem("⬆️", getString(R.string.fx_hop), "hop"),
            EffectItem("〰️", getString(R.string.fx_shake), "shake"),
            EffectItem("🔄", getString(R.string.fx_spin), "spin"),
            EffectItem("💓", getString(R.string.fx_pulse), "pulse"),
            EffectItem("✨", getString(R.string.fx_sparkle), "sparkle"),
            EffectItem("🎵", getString(R.string.fx_meow), "meow")
        )
        val fx = Yf3d.effects(this, currentAnimal).map { k ->
            when (k) {
                "Idle" -> EffectItem(animalEmoji(currentAnimal), getString(R.string.fx_idle), k)
                "Walk" -> EffectItem("🚶", getString(R.string.fx_walk), k)
                "Trot" -> EffectItem("🐾", getString(R.string.fx_trot), k)
                "Run" -> EffectItem("⚡", getString(R.string.fx_run), k)
                "Sit" -> EffectItem("🪑", getString(R.string.fx_sit), k)
                "Meow" -> EffectItem("🎵", getString(R.string.fx_meow), k)
                "Look" -> if (currentAnimal == "nabila") EffectItem("🫡", getString(R.string.fx_lookfar), k) else EffectItem("👀", getString(R.string.fx_look), k)
                "Jump" -> EffectItem("⬆️", getString(R.string.fx_jump), k)
                "Eat" -> EffectItem("🍎", getString(R.string.fx_eat), k)
                "Attack" -> EffectItem("💥", getString(R.string.fx_attack), k)
                "Wave" -> EffectItem("👋", getString(R.string.fx_wave), k)
                "Dance" -> EffectItem("💃", getString(R.string.fx_dance), k)
                "Selfie" -> EffectItem("🤳", getString(R.string.fx_selfie), k)
                "Clap" -> EffectItem("👏", getString(R.string.fx_clap), k)
                "Shy" -> EffectItem("☺️", getString(R.string.fx_shy), k)
                "Hug" -> EffectItem("🤗", getString(R.string.fx_hug), k)
                "Sleep" -> EffectItem("😴", getString(R.string.fx_sleep), k)
                "Love" -> EffectItem("💗", getString(R.string.fx_love), k)
                "Thumb" -> EffectItem("👍", getString(R.string.fx_thumb), k)
                "Pout" -> EffectItem("😗", getString(R.string.fx_pout), k)
                "Rose" -> EffectItem("🌹", getString(R.string.fx_rose), k)
                "TailWag" -> EffectItem("🦊", getString(R.string.fx_tailwag), k)
                "TailFan" -> EffectItem("🪭", getString(R.string.fx_tailfan), k)
                "Ears" -> EffectItem("👂", getString(R.string.fx_ears), k)
                "TailSpin" -> EffectItem("💫", getString(R.string.fx_tailspin), k)
                "TailWave" -> EffectItem("🌊", getString(R.string.fx_tailwave), k)
                "Howl" -> EffectItem("🌙", getString(R.string.fx_howl), k)
                "Stretch" -> EffectItem("🙆", getString(R.string.fx_stretch), k)
                "Chase" -> EffectItem("🔁", getString(R.string.fx_chase), k)
                "Scratch" -> EffectItem("🐾", getString(R.string.fx_scratch), k)
                "Swim" -> EffectItem("🐟", getString(R.string.fx_swim), k)
                "Wiggle" -> EffectItem("〰️", getString(R.string.fx_wiggle), k)
                "Puff" -> EffectItem("🐡", getString(R.string.fx_puff), k)
                "FloatSleep" -> EffectItem("🫧", getString(R.string.fx_floatsleep), k)
                "Sway" -> EffectItem("🍃", getString(R.string.fx_sway), k)
                "Bloom" -> EffectItem("🌸", getString(R.string.fx_bloom), k)
                "TopSpin" -> EffectItem("🌀", getString(R.string.fx_topspin), k)
                "Wilt" -> EffectItem("🥀", getString(R.string.fx_wilt), k)
                "Nod" -> EffectItem("🙂", getString(R.string.fx_nod), k)
                "Salute" -> EffectItem("🫡", getString(R.string.fx_salute), k)
                "Shock" -> EffectItem("😲", getString(R.string.fx_shock), k)
                "Sad" -> EffectItem("😢", getString(R.string.fx_sad), k)
                "Fly" -> EffectItem("🚀", getString(R.string.fx_fly), k)
                "Robo" -> EffectItem("🤖", getString(R.string.fx_robo), k)
                "Spin" -> EffectItem("🌀", getString(R.string.fx_twirl), k)
                "Bow" -> EffectItem("🙇", getString(R.string.fx_bow), k)
                "Cheer" -> EffectItem("🙌", getString(R.string.fx_cheer), k)
                "Think" -> EffectItem("🤔", getString(R.string.fx_think), k)
                "Laugh" -> EffectItem("😂", getString(R.string.fx_laugh), k)
                "Kiss" -> EffectItem("😘", getString(R.string.fx_kiss), k)
                "Angry" -> EffectItem("😤", getString(R.string.fx_angry), k)
                "Star" -> EffectItem("✨", getString(R.string.fx_star), k)
                "Bounce" -> EffectItem("🟢", getString(R.string.fx_bounce), k)
                "Jelly" -> EffectItem("🍮", getString(R.string.fx_jelly), k)
                "Float" -> EffectItem("👻", getString(R.string.fx_float), k)
                "Roll" -> EffectItem("🔵", getString(R.string.fx_roll), k)
                "Shake" -> EffectItem("🙅", getString(R.string.fx_shake_head), k)
                "Peek" -> EffectItem("🫣", getString(R.string.fx_peek), k)
                "Flip" -> EffectItem("🤸", getString(R.string.fx_flip), k)
                else -> EffectItem("🔊", getString(R.string.fx_sound), k)
            }
        }
        // Semua efek karakter + Putar 360° + Lihat 3D (lingkaran berhalaman)
        return (fx + EffectItem("🔄", getString(R.string.fx_spin360), "Spin360") +
            EffectItem("🧊", getString(R.string.fx_view3d), "View3D"))
    }

    /**
     * Sudut tiap tombol di lingkaran berjari-jari [r] sekitar (cx, cy). Hanya memakai bagian
     * lingkaran yang masih di dalam layar: di tengah layar lingkaran penuh, di tepi jadi
     * setengah lingkaran, di pojok jadi seperempat. null = tidak muat di radius ini.
     */
    private fun ringAngles(cx: Float, cy: Float, r: Float, btn: Int, n: Int): List<Double>? {
        val dm = resources.displayMetrics
        val pad = dp(4)
        val top = dp(26) // kira-kira tinggi status bar
        val steps = 180
        val step = 2 * PI / steps
        val ok = BooleanArray(steps) { i ->
            val a = -PI / 2 + i * step
            val x = cx + cos(a) * r
            val y = cy + sin(a) * r
            x >= btn / 2 + pad && x <= dm.widthPixels - btn / 2 - pad &&
                y >= top + btn / 2 && y <= dm.heightPixels - btn / 2 - pad
        }
        val minGap = btn * 1.08 / r
        if (ok.all { it }) {
            if (2 * PI / n < minGap) return null
            return List(n) { i -> -PI / 2 + i * 2 * PI / n }
        }
        // Busur bersambung terpanjang (lingkaran berputar)
        var bestStart = -1
        var bestLen = 0
        for (st in 0 until steps) {
            if (!ok[st] || ok[(st - 1 + steps) % steps]) continue
            var len = 0
            while (len < steps && ok[(st + len) % steps]) len++
            if (len > bestLen) { bestLen = len; bestStart = st }
        }
        if (bestStart < 0) return null
        val span = (bestLen - 1) * step
        if (n > 1 && span < (n - 1) * minGap) return null
        val gap = if (n > 1) minOf(span / (n - 1), btn * 1.5 / r) else 0.0
        val mid = -PI / 2 + bestStart * step + span / 2
        return List(n) { i -> mid + (i - (n - 1) / 2.0) * gap }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun openEffectMenu(page: Int = 0, tab: String = effectTab) {
        closeChatInput()
        closeEffectMenu()
        hideFxChip()
        floatingView ?: return
        val is3d = is3dActive()
        // kata-kata disembunyikan selama lingkaran terbuka (tidak bertumpuk); pesan baru menunggu
        if (meowBubble.visibility == View.VISIBLE && pendingBubble == null) { mainHandler.removeCallbacks(hideBubbleRunnable); meowBubble.visibility = View.GONE; roomActions.visibility = View.GONE }
        val recipes = if (is3d) Recipes.list(this) else emptyList()
        effectTab = if (is3d && tab == "fx") "fx" else "mv"
        val target: View = if (is3d) pet3dView else petImage
        val loc = IntArray(2)
        target.getLocationOnScreen(loc)
        val b = activeBounds()
        // Lingkaran mengikuti badan yang terlihat, bukan kotak transparan 3D
        val visW = target.width * (1 - b[0] - b[2])
        val visH = target.height * (1 - b[1] - b[3])
        val cx = loc[0] + target.width * b[0] + visW / 2f
        val cy = loc[1] + target.height * b[1] + visH / 2f
        val btn = dp(42)
        // Berhalaman: 7 efek per halaman + tombol "Lainnya" supaya semua gerakan bisa dipilih
        val all = if (effectTab == "fx") recipes.mapIndexed { i, r -> EffectItem(r.optString("icon", "✨").take(8), r.optString("name", "Efek").take(20), "recipe:$i") }
            .ifEmpty { listOf(EffectItem("✨", getString(R.string.fx_tab_empty), "__none")) }
            else effectItems(is3d)
        val per = 7
        val pages = if (all.size <= per + 1) 1 else (all.size + per - 1) / per
        effectPage = if (pages == 1) 0 else ((page % pages) + pages) % pages
        val items = if (pages == 1) all else all.drop(effectPage * per).take(per) +
            EffectItem(if (effectPage < pages - 1) "⋯" else "↩",
                getString(if (effectPage < pages - 1) R.string.effect_more else R.string.effect_first) + " ${effectPage + 1}/$pages", "__more")
        var radius = maxOf(visW, visH) / 2f + btn * 0.6f
        var angles: List<Double>? = null
        for (i in 0 until 16) {
            angles = ringAngles(cx, cy, radius, btn, items.size)
            if (angles != null) break
            radius += dp(8)
        }
        val finalAngles = angles ?: List(items.size) { i -> -PI / 2 + i * 2 * PI / items.size }

        // Window selebar layar: tombol diletakkan di koordinat layar, ketuk di luar = tutup
        val frame = FrameLayout(this)
        items.forEachIndexed { i, item ->
            val angle = finalAngles[i]
            val bt = TextView(this).apply {
                text = item.emoji + "\n" + item.label
                textSize = 8f
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                setLineSpacing(0f, 0.85f)
                maxLines = 2
                val th = YfTheme.current(this@FloatingPetService)
                setTextColor(th.text)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor((th.surface and 0xFFFFFF) or 0xF2000000.toInt())
                    setStroke(dp(2), th.accent)
                }
                scaleX = 0.3f; scaleY = 0.3f; alpha = 0f
                if (item.key == "__more") background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor((th.surface and 0xFFFFFF) or 0xF2000000.toInt())
                    setStroke(dp(2), 0xFFFF4FD8.toInt(), dp(4).toFloat(), dp(3).toFloat())
                }
                setOnClickListener {
                    if (item.key == "__more") { openEffectMenu(effectPage + 1); return@setOnClickListener }
                    if (item.key == "__none") return@setOnClickListener
                    closeEffectMenu()          // tombol langsung hilang
                    runEffect(item.key, is3d)  // lalu karakter bergerak bebas
                }
            }
            frame.addView(bt, FrameLayout.LayoutParams(btn, btn).apply {
                leftMargin = (cx + cos(angle) * radius - btn / 2).roundToInt()
                topMargin = (cy + sin(angle) * radius - btn / 2).roundToInt()
            })
            bt.animate().scaleX(1f).scaleY(1f).alpha(1f).setStartDelay(i * 30L).setDuration(170).start()
        }
        // Tombol tab di tengah: 🦴 Gerakan / ✨ Efek (efek = resep dari panel, khusus karakter 3D)
        if (is3d) {
            val th = YfTheme.current(this)
            val seg = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(3), dp(3), dp(3), dp(3))
                background = GradientDrawable().apply { cornerRadius = dp(16).toFloat(); setColor((th.surface and 0xFFFFFF) or 0xF0000000.toInt()); setStroke(dp(1), th.accent) }
            }
            listOf("mv" to "🦴", "fx" to "✨").forEach { (k, e) ->
                seg.addView(TextView(this).apply {
                    text = e; textSize = 15f; gravity = Gravity.CENTER
                    val on = k == effectTab
                    setTextColor(if (on) 0xFF00222A.toInt() else th.text)
                    background = GradientDrawable().apply { cornerRadius = dp(13).toFloat(); setColor(if (on) th.accent else 0) }
                    setOnClickListener { if (k != effectTab) openEffectMenu(0, k) }
                }, LinearLayout.LayoutParams(dp(38), dp(30)))
            }
            frame.addView(seg, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT).apply {
                leftMargin = (cx - dp(41)).roundToInt(); topMargin = (cy - dp(18)).roundToInt()
            })
        }
        // Geser kiri/kanan = pindah halaman, ketuk di luar = tutup
        var downX = 0f
        frame.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> downX = e.rawX
                MotionEvent.ACTION_UP -> {
                    val dx = e.rawX - downX
                    if (pages > 1 && kotlin.math.abs(dx) > dp(40)) openEffectMenu(effectPage + if (dx < 0) 1 else -1, effectTab)
                    else closeEffectMenu()
                }
            }
            true
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 0
            y = 0
        }
        try {
            windowManager.addView(frame, params)
            effectMenuView = frame
            // Koreksi bila window tidak tepat mulai di (0,0) layar
            frame.post {
                val o = IntArray(2)
                frame.getLocationOnScreen(o)
                if (o[0] != 0 || o[1] != 0) {
                    frame.translationX = -o[0].toFloat()
                    frame.translationY = -o[1].toFloat()
                }
            }
            wakeUp()
            resetSleepTimer()
            mainHandler.postDelayed(effectMenuTimeout, 6000)
        } catch (e: Exception) {
            Log.w(TAG, "Menu efek gagal ditampilkan", e)
        }
    }

    private fun closeEffectMenu() {
        mainHandler.removeCallbacks(effectMenuTimeout)
        val v = effectMenuView ?: return
        effectMenuView = null
        try { windowManager.removeView(v) } catch (e: Exception) {}
        // gelembung yang datang selama lingkaran terbuka ditampilkan sekarang
        pendingBubble?.let { (t, ms) -> pendingBubble = null; mainHandler.postDelayed({ if (floatingView != null) showBubble(t, ms) }, 250) }
    }

    // ---- Tombol ✨ kecil setelah karakter diketuk (cara ketuk C) ----
    private var fxChipView: View? = null
    private val fxChipTimeout = Runnable { hideFxChip() }

    private fun showFxChip() {
        hideFxChip()
        val fv = floatingView ?: return
        val target: View = if (is3dActive()) pet3dView else petImage
        val loc = IntArray(2); target.getLocationOnScreen(loc)
        val b = activeBounds()
        val right = loc[0] + target.width * (1 - b[2])
        val top = loc[1] + target.height * b[1]
        val size = dp(38)
        val th = YfTheme.current(this)
        val chip = TextView(this).apply {
            text = "✨"; textSize = 17f; gravity = Gravity.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(th.accent); setStroke(dp(2), 0x66FFFFFF) }
            elevation = dp(4).toFloat()
            scaleX = 0.4f; scaleY = 0.4f; alpha = 0f
            setOnClickListener {
                hideFxChip()
                mainHandler.removeCallbacks(hideBubbleRunnable); meowBubble.visibility = View.GONE; roomActions.visibility = View.GONE
                openEffectMenu(0, "mv")
            }
        }
        val dm = resources.displayMetrics
        val params = WindowManager.LayoutParams(size, size, overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (right - size * 0.3f).roundToInt().coerceIn(0, dm.widthPixels - size)
            y = (top - size * 0.2f).roundToInt().coerceIn(0, dm.heightPixels - size)
        }
        try {
            windowManager.addView(chip, params); fxChipView = chip
            chip.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(160).start()
            mainHandler.postDelayed(fxChipTimeout, 3500)
        } catch (e: Exception) { Log.w(TAG, "Tombol efek gagal ditampilkan", e) }
    }

    private fun hideFxChip() {
        mainHandler.removeCallbacks(fxChipTimeout)
        val v = fxChipView ?: return
        fxChipView = null
        try { windowManager.removeView(v) } catch (e: Exception) {}
    }

    /** Jalankan efek: animasi 3D untuk kucing 3D, atau gerak sederhana untuk gambar/GIF. */
    private fun runEffect(key: String, is3d: Boolean) {
        if (key.startsWith("recipe:")) {
            val r = Recipes.list(this).getOrNull(key.removePrefix("recipe:").toIntOrNull() ?: -1) ?: return
            wakeUp(); resetSleepTimer()
            js3d("YF.playRecipe(${r})")
            mainHandler.postDelayed({ if (floatingView != null) showBubble(r.optString("icon", "✨") + " " + r.optString("name", ""), 1800L) }, 250)
            return
        }
        if (is3d) {
            when (key) {
                "Spin360" -> { wakeUp(); resetSleepTimer(); js3d("YF.spin()") }
                "View3D" -> startView3d()
                "Walk", "Trot", "Run" -> { play3dAnimation(key); strollEffect(key) }
                "Meow", "Sound" -> {
                    play3dAnimation(key)
                    playCustomSound()
                    showBubble(if (currentStyle == "ganas") "Grrr!" else Yf3d.sound(this, currentAnimal), 2500L)
                }
                else -> play3dAnimation(key)
            }
            return
        }
        wakeUp()
        resetSleepTimer()
        val v = petImage
        v.animate().cancel()
        when (key) {
            "hop" -> v.animate().translationY(-dp(26).toFloat()).setDuration(180).withEndAction {
                v.animate().translationY(0f).setDuration(220).start()
            }.start()
            "shake" -> ObjectAnimator.ofFloat(v, "rotation", 0f, -14f, 14f, -10f, 10f, 0f).setDuration(600).start()
            "spin" -> v.animate().rotationBy(360f).setDuration(600).withEndAction { v.rotation = 0f }.start()
            "pulse" -> v.animate().scaleX(1.3f).scaleY(1.3f).setDuration(200).withEndAction {
                v.animate().scaleX(1f).scaleY(1f).setDuration(250).start()
            }.start()
            "sparkle" -> playTouchEffect()
            "meow" -> showMeow()
        }
    }

    /**
     * Efek Jalan / Lari kecil / Lari: karakter benar-benar berpindah ke kiri-kanan
     * selama ~5,5 detik, berbalik di tepi layar dan selalu menghadap arah geraknya.
     */
    private fun strollEffect(key: String) {
        floatingView ?: return
        stopWander()
        moveAnimator?.cancel()
        val speed = when (key) { "Run" -> 170f; "Trot" -> 110f; else -> 60f } * resources.displayMetrics.density
        var dir = if (Random.nextBoolean()) 1 else -1
        var x = layoutParams.x.toFloat()
        var last = -1L
        wanderAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 5500L
            interpolator = LinearInterpolator()
            addUpdateListener { anim ->
                val v = floatingView ?: return@addUpdateListener
                val t = anim.currentPlayTime
                val dt = if (last < 0) 16L else (t - last).coerceIn(0L, 100L)
                last = t
                val r = windowRange()
                x += dir * speed * dt / 1000f
                if (x <= r[0]) { x = r[0].toFloat(); dir = 1 } else if (x >= r[1]) { x = r[1].toFloat(); dir = -1 }
                layoutParams.x = x.roundToInt()
                face3d(dir)
                wmUpdate(v, layoutParams)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    js3d("YF.play('Idle')")
                    updateStackGravity()
                }
            })
            start()
        }
    }

    // ================= Kirim gerakan ke pasangan =================

    private var gestureView: View? = null
    private var gestureRoom: String? = null
    private var gesturePeople = JSONArray()
    private var gestureMuted = setOf<String>()
    private var gestureTo = ""
    private var gestureStatus = ""
    private var gesturePollAt = 0L
    private var gesturePlaying = false

    private fun isInteractive() = (getSystemService(POWER_SERVICE) as PowerManager).isInteractive

    /** Cek gerakan masuk (paling sering tiap 8 detik). Layar mati -> notifikasi. */
    private fun checkGestures() {
        val now = SystemClock.elapsedRealtime()
        if (now - gesturePollAt < 8000) return
        gesturePollAt = now
        Gestures.poll(this) { fresh ->
            if (floatingView == null) return@poll
            if (!isInteractive()) fresh.forEach { Gestures.notify(this, it) }
            playPendingGestures()
        }
    }

    /** Putar gerakan yang menunggu satu per satu (jeda 4,5 detik). */
    private fun playPendingGestures() {
        if (floatingView == null || gesturePlaying || !isInteractive()) return
        val item = Gestures.takeNext(this) ?: return
        val g = Gestures.byKey(item.gesture) ?: return
        gesturePlaying = true
        wakeUp(); resetSleepTimer()
        stopWander()
        showBubble(getString(R.string.gesture_bubble_fmt, item.from, "${g.emoji} ${g.label}"), 4000L)
        when {
            is3dActive() && Yf3d.isChibi(this, currentAnimal) -> play3dAnimation(g.fx)
            is3dActive() -> play3dAnimation(if (Yf3d.effects(this, currentAnimal).contains("Jump")) "Jump" else "Sound")
            else -> runEffect("hop", false)
        }
        mainHandler.postDelayed({ gesturePlaying = false; playPendingGestures() }, 4500)
    }

    /** Hari spesial (Hari-hari kita): karakter merayakan sekali saat layar menyala. */
    private fun maybeCelebrate() {
        if (floatingView == null || !isInteractive() || gesturePlaying) return
        val what = Moments.takeCelebration(this) ?: return
        wakeUp(); resetSleepTimer(); stopWander()
        showBubble(getString(R.string.mom_celebrate_fmt, what), 5000L)
        when {
            is3dActive() && Yf3d.isChibi(this, currentAnimal) -> { play3dAnimation("Dance"); mainHandler.postDelayed({ play3dAnimation("Love") }, 4200) }
            is3dActive() -> play3dAnimation("Jump")
            else -> runEffect("sparkle", false)
        }
    }

    private fun closeGesturePanel() {
        val v = gestureView ?: return
        gestureView = null
        try { windowManager.removeView(v) } catch (e: Exception) {}
    }

    /** Panel "Kirim gerakan": pilih room/orang, ketuk gerakan; atur terima/bisukan per orang. */
    private fun openGesturePanel() {
        closeChatInput()
        closeEffectMenu()
        closeGesturePanel()
        val pairRooms = rooms.filter { it.members >= 2 }
        if (gestureRoom == null || pairRooms.none { it.id == gestureRoom }) {
            gestureRoom = pairRooms.firstOrNull()?.id; gesturePeople = JSONArray(); gestureMuted = emptySet(); gestureTo = ""
        }
        val t = YfTheme.current(this)
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(12))
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor((t.surface and 0xFFFFFF) or 0xF5000000.toInt())
                setStroke(dp(if (t.neon) 2 else 1), t.accent)
            }
            setTag(R.id.yf_theme_skip, true)
        }
        val params = WindowManager.LayoutParams(
            (resources.displayMetrics.widthPixels * 0.92f).roundToInt(), WindowManager.LayoutParams.WRAP_CONTENT, overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; y = dp(24) }
        panel.setOnTouchListener { _, e -> if (e.action == MotionEvent.ACTION_OUTSIDE) closeGesturePanel(); false }
        try { windowManager.addView(panel, params); gestureView = panel } catch (e: Exception) { return }
        renderGesturePanel()
        loadGestureRoom()
    }

    private fun loadGestureRoom() {
        val id = gestureRoom ?: return
        RoomClient.fetch(this, id, Long.MAX_VALUE / 2) { json ->
            if (gestureView == null || id != gestureRoom) return@fetch
            gesturePeople = json?.optJSONArray("people") ?: JSONArray()
            renderGesturePanel()
        }
        RoomClient.gestureMutes(this, id) { json ->
            if (gestureView == null || id != gestureRoom) return@gestureMutes
            val arr = json?.optJSONArray("muted") ?: JSONArray()
            gestureMuted = (0 until arr.length()).map { arr.optString(it) }.toSet()
            renderGesturePanel()
        }
    }

    private fun renderGesturePanel() {
        val panel = gestureView as? LinearLayout ?: return
        val t = YfTheme.current(this)
        panel.removeAllViews()
        fun txt(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
            text = s; textSize = size; setTextColor(color); if (bold) setTypeface(typeface, Typeface.BOLD)
        }
        fun chip(s: String, on: Boolean, click: () -> Unit) = txt(s, 12f, if (on) t.onAccent else t.text, on).apply {
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); if (on) setColor(t.accent) else { setColor(t.surface2); setStroke(1, t.border) } }
            setOnClickListener { click() }
        }
        val head = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(txt(getString(R.string.gesture_title), 15f, t.text, true), LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(txt("✕", 18f, t.muted).apply { setPadding(dp(10), 0, dp(4), 0); setOnClickListener { closeGesturePanel() } })
        panel.addView(head)

        val pairRooms = rooms.filter { it.members >= 2 }
        if (pairRooms.isEmpty()) {
            panel.addView(txt(getString(R.string.gesture_no_room), 13f, t.muted).apply { setPadding(0, dp(8), 0, dp(4)) })
            return
        }
        // room & penerima
        val others = (0 until gesturePeople.length()).mapNotNull { gesturePeople.optJSONObject(it) }
            .filterNot { it.optBoolean("me") }.map { it.optString("nick") }
        val chips = LinearLayout(this)
        pairRooms.forEach { r ->
            chips.addView(chip("💞 ${r.name}", r.id == gestureRoom) {
                gestureRoom = r.id; gesturePeople = JSONArray(); gestureMuted = emptySet(); gestureTo = ""; gestureStatus = ""
                renderGesturePanel(); loadGestureRoom()
            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        }
        val room = pairRooms.firstOrNull { it.id == gestureRoom }
        if (room != null && room.members > 2 && others.isNotEmpty()) {
            if (gestureTo !in others) gestureTo = others.first()
            others.forEach { n -> chips.addView(chip("→ $n", n == gestureTo) { gestureTo = n; renderGesturePanel() },
                LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) }) }
        }
        panel.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips) },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        val target = if (room != null && room.members > 2) gestureTo else others.firstOrNull().orEmpty()
        if (target.isNotEmpty()) panel.addView(txt(getString(R.string.gesture_to_fmt, target), 12f, t.muted).apply { setPadding(0, dp(4), 0, 0) })

        // tombol gerakan 4 x 2
        Gestures.ALL.chunked(4).forEach { rowItems ->
            val row = LinearLayout(this)
            rowItems.forEach { g ->
                row.addView(txt("${g.emoji}\n${g.label}", 10.5f, t.text).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(2), dp(7), dp(2), dp(7))
                    background = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(t.surface2); setStroke(1, t.border) }
                    setOnClickListener { sendGesture(g) }
                }, LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(dp(3), dp(3), dp(3), dp(3)) })
            }
            panel.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        }
        if (gestureStatus.isNotEmpty()) panel.addView(txt(gestureStatus, 12f, t.muted).apply { gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0) },
            LinearLayout.LayoutParams(-1, -2))

        // terima / bisukan per orang
        if (others.isNotEmpty()) {
            val mrow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            mrow.addView(txt(getString(R.string.gesture_mute_title), 11.5f, t.muted), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
            others.forEach { n ->
                val muted = n in gestureMuted
                mrow.addView(chip((if (muted) "🔕 " else "🔔 ") + n, !muted) {
                    val id = gestureRoom ?: return@chip
                    RoomClient.gestureMute(this, id, n, !muted) { json ->
                        if (json?.optBoolean("ok") == true) {
                            gestureMuted = if (muted) gestureMuted - n else gestureMuted + n
                            renderGesturePanel()
                        }
                    }
                }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
            }
            panel.addView(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(mrow) },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
    }

    private fun sendGesture(g: Gestures.G) {
        val id = gestureRoom ?: return
        val room = rooms.firstOrNull { it.id == id }
        val to = if (room != null && room.members > 2) gestureTo else ""
        // karakter sendiri ikut bergerak
        when {
            is3dActive() && Yf3d.isChibi(this, currentAnimal) -> play3dAnimation(if (g.fx == "Sleep") "Wave" else g.fx)
            is3dActive() -> play3dAnimation("Jump")
            else -> runEffect("hop", false)
        }
        RoomClient.gestureSend(this, id, to, g.key) { json ->
            gestureStatus = when {
                json?.optBoolean("ok") == true -> getString(R.string.gesture_sent_fmt, "${g.emoji} ${g.label}")
                json?.optString("error") == "too_fast" -> getString(R.string.gesture_err_fast)
                json?.optString("error") == "limit" -> getString(R.string.gesture_err_limit)
                json?.optString("error") == "no_target" -> getString(R.string.gesture_err_target)
                json?.optString("error") == "not_member" || json?.optString("error") == "room_gone" -> { handleRoomGone(id); getString(R.string.gesture_err_target) }
                else -> getString(R.string.gesture_err)
            }
            renderGesturePanel()
        }
    }

    private val roomPollRunnable = object : Runnable {
        override fun run() {
            pollRoomList()
            if (isRoomOpen(openRoomId)) fetchOpenRoom()
            checkGestures()
            Moments.checkReminders(this@FloatingPetService)
            maybeCelebrate()
            updateGifAnimation()
            // Lebih sering saat jendela room terbuka, makin jarang saat tidur / layar mati / hemat daya
            mainHandler.postDelayed(this, pollDelay())
        }
    }

    /** true bila isi room ini sedang dibuka di jendela room (pesannya tidak perlu gelembung). */
    private fun isRoomOpen(roomId: String?): Boolean =
        roomId != null && roomWindowView != null && openRoomId == roomId &&
            roomMode != RoomMode.LIST && roomMode != RoomMode.CREATE && roomMode != RoomMode.JOIN

    /** Ambil daftar semua room milik / yang diikuti HP ini + pesan terakhir tiap room. */
    private fun pollRoomList() {
        if (roomListInFlight) return
        roomListInFlight = true
        RoomClient.list(this) { json ->
            roomListInFlight = false
            if (floatingView == null) return@list
            val arr = json?.optJSONArray("rooms") ?: return@list
            val list = (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                RoomInfo(
                    id = o.optString("id"),
                    name = o.optString("name"),
                    owner = o.optBoolean("owner"),
                    online = o.optInt("online"),
                    members = o.optInt("members"),
                    unread = if (isRoomOpen(o.optString("id"))) 0 else o.optInt("unread"),
                    lastId = o.optLong("last_id", 0L),
                    lastNick = o.optString("last_nick").takeUnless { o.isNull("last_nick") }.orEmpty(),
                    lastBody = o.optString("last_body").takeUnless { o.isNull("last_body") }.orEmpty(),
                    lastMine = o.optBoolean("last_mine"),
                    streak = StreakInfo.parse(o.optString("id"), o.optString("name"), o.optJSONObject("streak")),
                    noteId = o.optLong("note_id", 0L),
                    missId = o.optLong("miss_id", 0L),
                    missNick = o.optString("miss_nick").takeUnless { o.isNull("miss_nick") }.orEmpty()
                )
            }
            val firstLoad = !roomsLoaded
            roomsLoaded = true
            // Pesan baru dari orang lain (bukan room yang sedang dibuka) -> gelembung
            var newest: RoomInfo? = null
            list.forEach { r ->
                val prev = roomKnownLast[r.id]
                if (!firstLoad && prev != null && r.lastId > prev && !r.lastMine && !isRoomOpen(r.id) && newest == null) {
                    newest = r
                }
                roomKnownLast[r.id] = maxOf(prev ?: 0L, r.lastId)
            }
            roomKnownLast.keys.retainAll(list.map { it.id }.toSet())
            // Room yang sedang dibuka sudah dihapus pemiliknya / kita dikeluarkan
            val open = openRoomId
            if (open != null && list.none { it.id == open } && roomMode != RoomMode.CREATE && roomMode != RoomMode.JOIN) {
                rooms = list
                handleRoomGone(open)
                return@list
            }
            rooms = list
            updateBadge()
            updateStreakUi(notify = !firstLoad)
            if (roomWindowView != null && roomMode == RoomMode.LIST) renderRoomWindow()
            val boardShown = handleBoardUpdates(list, firstLoad)
            if (!boardShown) newest?.let { showRoomBubble(it) }
        }
    }

    /** Gelembung karakter: label nama room + "Nama: pesan" + tombol Balas / Buka room. */
    private fun showRoomBubble(r: RoomInfo) {
        updateBadge()
        vibrate()
        if (chatWindowView != null) return // sedang mengetik: cukup angka merah + getar
        val target = ReplyTarget(r.id, r.name, r.lastNick, r.lastBody)
        bubbleTarget = target
        val others = rooms.count { it.id != r.id && it.unread > 0 }
        val text = SpannableStringBuilder().apply {
            append(r.name)
            setSpan(ForegroundColorSpan(Color.parseColor("#00E5FF")), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(StyleSpan(Typeface.BOLD), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            append("\n")
            val s = length
            append(r.lastNick).append(": ")
            setSpan(StyleSpan(Typeface.BOLD), s, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            append(r.lastBody.let { if (it.length > 80) it.take(80) + "…" else it })
            if (others > 0) append("\n").append(getString(R.string.room_bubble_others_fmt, others))
        }
        showBubble(text, ROOM_BUBBLE_MS)
        roomActions.visibility = View.VISIBLE
    }

    /** Tombol "Balas" di gelembung: buka kotak kecil untuk membalas langsung ke room itu. */
    private fun replyFromBubble() {
        val target = bubbleTarget ?: return
        markRoomSeen(target.roomId)
        mainHandler.removeCallbacks(hideBubbleRunnable)
        hideBubbleKeepingPosition()
        openChatInput(target)
    }

    /** Anggap pesan terakhir room ini sudah dilihat (angka merah berkurang). */
    private fun markRoomSeen(roomId: String) {
        roomKnownLast[roomId]?.let { RoomClient.markRead(this, roomId, it) }
        rooms = rooms.map { if (it.id == roomId) it.copy(unread = 0) else it }
        updateBadge()
    }

    private fun updateBadge() {
        if (!::petBadge.isInitialized) return
        val total = rooms.sumOf { if (isRoomOpen(it.id)) 0 else it.unread }
        petBadge.text = if (total > 9) "9+" else total.toString()
        petBadge.visibility = if (total > 0) View.VISIBLE else View.GONE
    }

    /** Ketuk karakter: 1 room ada pesan baru -> buka room itu; beberapa room -> daftar room. */
    private fun openUnreadRoomOrMeow() {
        val unread = rooms.filter { it.unread > 0 }
        when {
            unread.size == 1 -> openRoomWindow(unread[0].id)
            unread.size > 1 -> openRoomWindow(null)
            else -> showMeow()
        }
    }

    private fun sendRoomMessage(roomId: String, text: String, onSent: (() -> Unit)? = null) {
        val roomName = rooms.firstOrNull { it.id == roomId }?.name ?: openRoomName
        RoomClient.send(this, roomId, text) { json ->
            if (floatingView == null) return@send
            val err = json?.optString("error").orEmpty()
            when {
                json?.has("id") == true -> {
                    onSent?.invoke()
                    if (!isRoomOpen(roomId)) {
                        showBubble(getString(R.string.room_sent_fmt, roomName), ROOM_SENT_BUBBLE_MS)
                    } else {
                        fetchOpenRoom()
                    }
                }
                err == "not_member" || err == "room_gone" -> handleRoomGone(roomId)
                else -> roomToast(RoomClient.errorText(this, json))
            }
        }
    }

    private fun roomToast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    /** Room dihapus pemilik / kita bukan anggota lagi: hapus dari daftar. */
    private fun handleRoomGone(roomId: String, message: String = getString(R.string.room_err_not_member)) {
        RoomClient.forgetRoom(this, roomId)
        roomKnownLast.remove(roomId)
        rooms = rooms.filterNot { it.id == roomId }
        if (bubbleTarget?.roomId == roomId) bubbleTarget = null
        if (openRoomId == roomId) {
            openRoomId = null
            if (roomWindowView != null) showRoomMode(RoomMode.LIST)
        }
        updateBadge()
        roomToast(message)
    }

    // ---------------- Jendela room ----------------

    /** Buka jendela room. roomId = null -> daftar room, selain itu langsung isi room tersebut. */
    @SuppressLint("InflateParams", "ClickableViewAccessibility")
    private fun openRoomWindow(roomId: String?) {
        closeChatInput()
        mainHandler.removeCallbacks(hideBubbleRunnable)
        hideBubbleKeepingPosition()
        if (roomWindowView == null) {
            val view = LayoutInflater.from(this).inflate(R.layout.floating_room_window, null)
            val et = view.findViewById<EditText>(R.id.et_room_msg)
            fun send() {
                val id = openRoomId ?: return
                val text = et.text.toString().trim()
                if (text.isEmpty()) return
                sendRoomMessage(id, text) { et.setText("") }
            }
            view.findViewById<View>(R.id.btn_room_send).setOnClickListener { send() }
            et.setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND) { send(); true } else false
            }
            val backKey = View.OnKeyListener { _, keyCode, event ->
                if (event.action == KeyEvent.ACTION_UP && keyCode == KeyEvent.KEYCODE_BACK) { roomBack(); true }
                else keyCode == KeyEvent.KEYCODE_BACK
            }
            et.setOnKeyListener(backKey)
            view.setOnKeyListener(backKey)
            view.findViewById<View>(R.id.btn_room_back).setOnClickListener { roomBack() }
            view.findViewById<View>(R.id.btn_room_min).setOnClickListener { closeRoomWindow() }
            view.findViewById<View>(R.id.btn_room_menu).setOnClickListener {
                roomMenuOpen = !roomMenuOpen
                renderRoomMenu()
            }
            view.findViewById<View>(R.id.tv_room_online).setOnClickListener {
                if (roomMode == RoomMode.CHAT) showRoomMode(RoomMode.ONLINE)
            }

            val dm = resources.displayMetrics
            val margin = (12 * dm.density).roundToInt()
            val params = WindowManager.LayoutParams(
                dm.widthPixels - margin * 2,
                (dm.heightPixels * 0.66f).roundToInt(),
                overlayType(),
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.CENTER
                softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            }
            windowManager.addView(view, params)
            roomWindowView = view
            YfTheme.attachLive(view)
            view.requestFocus()
        }
        if (roomId != null) enterRoom(roomId) else showRoomMode(RoomMode.LIST)
        pollRoomList()
    }

    private fun overlayType(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
    } else {
        @Suppress("DEPRECATION")
        WindowManager.LayoutParams.TYPE_PHONE
    }

    /** Pilih room yang sedang dikelola/dibuka (riwayat lama dikosongkan bila ganti room). */
    private fun selectRoom(roomId: String) {
        val info = rooms.firstOrNull { it.id == roomId }
        if (openRoomId != roomId) {
            openRoomId = roomId
            openMessages.clear()
            openLastId = 0L
            openHistoryLoaded = false
            openPeople = JSONArray()
            openOnline = info?.online ?: 0
            openMembers = info?.members ?: 0
        }
        openRoomName = info?.name ?: openRoomName
        openRoomOwner = info?.owner ?: openRoomOwner
    }

    /** Masuk ke isi satu room. */
    private fun enterRoom(roomId: String) {
        NotifyCenter.clearRoom(this, roomId) // notifikasi pesan room ini sudah tidak perlu
        selectRoom(roomId)
        markRoomSeen(roomId)
        showRoomMode(RoomMode.CHAT)
        fetchOpenRoom()
    }

    /** Ambil pesan baru + daftar anggota (siapa online) untuk room yang sedang dibuka. */
    private fun fetchOpenRoom() {
        val id = openRoomId ?: return
        if (roomFetchInFlight == id) return
        roomFetchInFlight = id
        RoomClient.fetch(this, id, openLastId) { json ->
            if (roomFetchInFlight == id) roomFetchInFlight = null
            if (floatingView == null || id != openRoomId || json == null) return@fetch
            val err = json.optString("error")
            if (err == "not_member" || err == "room_gone") { handleRoomGone(id); return@fetch }
            if (json.has("error")) return@fetch

            openRoomName = json.optString("name", openRoomName)
            openRoomOwner = json.optBoolean("owner")
            openPeople = json.optJSONArray("people") ?: JSONArray()
            openOnline = json.optInt("online")
            openMembers = json.optInt("members")
            val arr = json.optJSONArray("messages") ?: JSONArray()
            var added = 0
            for (i in 0 until arr.length()) {
                val m = arr.getJSONObject(i)
                val mid = m.optLong("id")
                if (mid <= openLastId) continue
                openLastId = mid
                openMessages.add(m)
                added++
            }
            while (openMessages.size > ROOM_MAX_KEEP) openMessages.removeAt(0)
            val firstLoad = !openHistoryLoaded
            openHistoryLoaded = true
            if (openLastId > 0) {
                RoomClient.markRead(this, id, openLastId)
                roomKnownLast[id] = maxOf(roomKnownLast[id] ?: 0L, openLastId)
            }
            if (roomWindowView == null) return@fetch
            when (roomMode) {
                RoomMode.CHAT -> {
                    updateRoomHeader()
                    if (added > 0 || firstLoad) renderRoomBody()
                }
                RoomMode.ONLINE -> { updateRoomHeader(); renderRoomBody() }
                else -> Unit
            }
        }
    }

    private fun closeRoomWindow() {
        val view = roomWindowView ?: return
        mainHandler.removeCallbacks(clearShareRunnable)
        shareCodeShown = null
        roomWindowView = null
        roomMenuOpen = false
        view.findViewById<EditText>(R.id.et_room_msg)?.let {
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(it.windowToken, 0)
        }
        try {
            windowManager.removeView(view)
        } catch (e: Exception) {
            Log.w(TAG, "Jendela room sudah tidak terpasang", e)
        }
        updateBadge()
    }

    /** Tombol kembali (‹ atau tombol back HP). */
    private fun roomBack() {
        when (roomMode) {
            RoomMode.LIST -> closeRoomWindow()
            RoomMode.CHAT, RoomMode.CREATE, RoomMode.JOIN -> showRoomMode(RoomMode.LIST)
            RoomMode.CONFIRM -> showRoomMode(confirmReturnMode)
            else -> showRoomMode(RoomMode.CHAT)
        }
    }

    private fun showRoomMode(mode: RoomMode) {
        if (roomMode == RoomMode.SHARE && mode != RoomMode.SHARE) {
            // Kode hanya boleh terlihat di layar Bagikan: begitu ditinggal, dihapus dari memori
            shareCodeShown = null
            mainHandler.removeCallbacks(clearShareRunnable)
        }
        roomMode = mode
        roomMenuOpen = false
        renderRoomWindow()
    }

    private fun renderRoomWindow() {
        val view = roomWindowView ?: return
        val back = view.findViewById<View>(R.id.btn_room_back)
        val menu = view.findViewById<View>(R.id.btn_room_menu)
        val input = view.findViewById<View>(R.id.room_input_row)
        back.visibility = if (roomMode == RoomMode.LIST) View.INVISIBLE else View.VISIBLE
        menu.visibility = if (roomMode == RoomMode.CHAT) View.VISIBLE else View.GONE
        input.visibility = if (roomMode == RoomMode.CHAT) View.VISIBLE else View.GONE
        if (roomMode != RoomMode.CHAT) {
            view.findViewById<EditText>(R.id.et_room_msg)?.let {
                (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(it.windowToken, 0)
            }
        }
        updateRoomHeader()
        renderRoomMenu()
        renderRoomBody()
    }

    private fun updateRoomHeader() {
        val view = roomWindowView ?: return
        val title = view.findViewById<TextView>(R.id.tv_room_title)
        val sub = view.findViewById<TextView>(R.id.tv_room_online)
        when (roomMode) {
            RoomMode.LIST -> {
                title.text = getString(R.string.room_list_title)
                sub.text = getString(R.string.room_list_sub)
            }
            RoomMode.CHAT -> {
                title.text = openRoomName
                sub.text = getString(R.string.room_online_tap_fmt, openOnline)
            }
            RoomMode.ONLINE -> {
                title.text = getString(R.string.room_members_title_fmt, openRoomName)
                sub.text = getString(R.string.room_online_of_fmt, openOnline, openMembers)
            }
            RoomMode.CREATE -> { title.text = getString(R.string.room_create); sub.text = "" }
            RoomMode.JOIN -> { title.text = getString(R.string.room_join_title); sub.text = "" }
            else -> { title.text = openRoomName; sub.text = "" }
        }
    }

    /** Baris menu ⋮ di isi room. Pemilik: kelola room. Anggota: keluar. */
    private fun renderRoomMenu() {
        val view = roomWindowView ?: return
        val scroll = view.findViewById<View>(R.id.room_menu_scroll)
        val bar = view.findViewById<LinearLayout>(R.id.room_menu_bar)
        bar.removeAllViews()
        if (!roomMenuOpen || roomMode != RoomMode.CHAT) { scroll.visibility = View.GONE; return }
        scroll.visibility = View.VISIBLE
        fun item(label: Int, danger: Boolean = false, onClick: () -> Unit) {
            bar.addView(smallButton(getString(label), danger, onClick), LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(6) })
        }
        item(R.string.room_share_code) { requestShareCode() }
        item(R.string.room_members) { showRoomMode(RoomMode.ONLINE) }
        if (openRoomOwner) {
            item(R.string.room_rename) { showRoomMode(RoomMode.RENAME) }
            item(R.string.room_rotate) {
                confirmRoom(getString(R.string.room_rotate_q), getString(R.string.room_rotate_msg), getString(R.string.room_rotate_do), false) {
                    val id = openRoomId ?: return@confirmRoom
                    RoomClient.rotateCode(this, id) { json ->
                        if (json?.optBoolean("ok") == true) roomToast(getString(R.string.room_rotated))
                        else roomToast(RoomClient.errorText(this, json))
                        if (roomWindowView != null && openRoomId == id) showRoomMode(RoomMode.CHAT)
                    }
                }
            }
            item(R.string.room_delete, danger = true) { confirmDeleteRoom(openRoomId, openRoomName) }
        } else {
            item(R.string.room_leave_room, danger = true) { confirmLeaveRoom(openRoomId, openRoomName) }
        }
    }

    private fun confirmDeleteRoom(roomId: String?, name: String) {
        roomId ?: return
        selectRoom(roomId)
        openRoomName = name
        confirmRoom(
            getString(R.string.room_delete_q_fmt, name),
            getString(R.string.room_delete_msg), getString(R.string.room_delete_do), true
        ) {
            RoomClient.delete(this, roomId) { json ->
                if (json?.optBoolean("ok") == true) handleRoomGone(roomId, getString(R.string.room_deleted))
                else { roomToast(RoomClient.errorText(this, json)); if (roomWindowView != null) showRoomMode(confirmReturnMode) }
            }
        }
    }

    private fun confirmLeaveRoom(roomId: String?, name: String) {
        roomId ?: return
        selectRoom(roomId)
        openRoomName = name
        confirmRoom(
            getString(R.string.room_leave_q_fmt, name),
            getString(R.string.room_leave_msg), getString(R.string.room_leave_room), true
        ) {
            RoomClient.leave(this, roomId) { json ->
                if (json?.optBoolean("ok") == true) handleRoomGone(roomId, getString(R.string.room_left))
                else { roomToast(RoomClient.errorText(this, json)); if (roomWindowView != null) showRoomMode(confirmReturnMode) }
            }
        }
    }

    private fun confirmRoom(title: String, message: String, action: String, danger: Boolean, onYes: () -> Unit) {
        confirmTitle = title
        confirmMessage = message
        confirmAction = action
        confirmDanger = danger
        confirmOnYes = onYes
        confirmReturnMode = roomMode
        showRoomMode(RoomMode.CONFIRM)
    }

    /** Minta kode asli dari server (hanya untuk anggota), lalu tampilkan di layar Bagikan. */
    private fun requestShareCode(roomId: String? = openRoomId) {
        val id = roomId ?: return
        RoomClient.shareCode(this, id) { json ->
            val code = json?.optString("code").orEmpty()
            if (code.isEmpty()) { roomToast(RoomClient.errorText(this, json)); return@shareCode }
            if (roomWindowView == null) return@shareCode
            selectRoom(id)
            shareCodeShown = code
            showRoomMode(RoomMode.SHARE)
            mainHandler.removeCallbacks(clearShareRunnable)
            mainHandler.postDelayed(clearShareRunnable, SHARE_VISIBLE_MS)
        }
    }

    private val clearShareRunnable = Runnable {
        if (roomMode == RoomMode.SHARE) showRoomMode(RoomMode.CHAT)
        shareCodeShown = null
    }

    /** Gambar isi tengah jendela room sesuai tampilan yang aktif. */
    private fun renderRoomBody() {
        val view = roomWindowView ?: return
        val body = view.findViewById<LinearLayout>(R.id.room_body)
        body.removeAllViews()
        when (roomMode) {
            RoomMode.LIST -> renderRoomList(body)
            RoomMode.CHAT -> renderRoomMessages(body)
            RoomMode.ONLINE -> renderRoomPeople(body)
            RoomMode.SHARE -> renderShare(body)
            RoomMode.RENAME -> renderRename(body)
            RoomMode.CREATE -> renderCreateOrJoin(body, create = true)
            RoomMode.JOIN -> renderCreateOrJoin(body, create = false)
            RoomMode.CONFIRM -> renderConfirm(body)
        }
        val sv = view.findViewById<ScrollView>(R.id.sv_room)
        sv.post { if (roomMode == RoomMode.CHAT) sv.fullScroll(View.FOCUS_DOWN) else sv.scrollTo(0, 0) }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

    private fun label(text: CharSequence, size: Float = 13f, color: String = "#FFFFFF", bold: Boolean = false) =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(Color.parseColor(color))
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    private fun smallButton(text: String, danger: Boolean = false, onClick: () -> Unit) = TextView(this).apply {
        this.text = text
        textSize = 12f
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        setBackgroundResource(if (danger) R.drawable.bg_small_btn_danger else R.drawable.bg_small_btn)
        setPadding(dp(12), dp(7), dp(12), dp(7))
        setOnClickListener { onClick() }
    }

    private fun primaryButton(text: String, onClick: () -> Unit) = TextView(this).apply {
        this.text = text
        textSize = 14f
        gravity = Gravity.CENTER
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(Color.parseColor("#0D1117"))
        setBackgroundResource(R.drawable.bg_tab_on)
        setPadding(dp(12), dp(10), dp(12), dp(10))
        setOnClickListener { onClick() }
    }

    private fun field(hint: Int, value: String, maxLen: Int, caps: Int) = EditText(this).apply {
        setText(value)
        this.hint = getString(hint)
        setHintTextColor(Color.parseColor("#6E7681"))
        setTextColor(Color.WHITE)
        textSize = 14f
        setBackgroundResource(R.drawable.bg_room_field)
        setPadding(dp(10), dp(9), dp(10), dp(9))
        inputType = android.text.InputType.TYPE_CLASS_TEXT or caps
        filters = arrayOf(android.text.InputFilter.LengthFilter(maxLen))
        setSingleLine(true)
    }

    private fun LinearLayout.addWithTop(v: View, top: Int, weight: Boolean = false) {
        addView(v, LinearLayout.LayoutParams(
            if (weight) 0 else ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, if (weight) 1f else 0f
        ).apply { topMargin = dp(top) })
    }

    /** Daftar room: kartu per room (kode selalu tersamar) + Buka / Bagikan / Hapus atau Keluar. */
    private fun renderRoomList(body: LinearLayout) {
        if (rooms.isEmpty()) {
            body.addWithTop(label(getString(R.string.room_list_empty), 13f, "#8B949E").apply {
                gravity = Gravity.CENTER
            }, 18)
        }
        rooms.forEach { r ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_room_field)
                setPadding(dp(10), dp(9), dp(10), dp(9))
                setOnClickListener { enterRoom(r.id) }
            }
            val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            top.addView(label(r.name, 14f, bold = true).apply { maxLines = 1 },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (r.unread > 0) {
                top.addView(label(if (r.unread > 99) "99+" else r.unread.toString(), 11f, bold = true).apply {
                    setBackgroundResource(R.drawable.bg_badge)
                    setPadding(dp(7), dp(1), dp(7), dp(1))
                })
            }
            top.addView(label(getString(if (r.owner) R.string.room_badge_owner else R.string.room_badge_member), 11f,
                if (r.owner) "#00E5FF" else "#8B949E").apply { setPadding(dp(8), 0, 0, 0) })
            card.addView(top)
            card.addView(label(getString(R.string.room_card_meta_fmt, r.online, r.members), 12f, "#8B949E"))
            if (r.lastBody.isNotEmpty()) {
                val who = if (r.lastMine) getString(R.string.room_you) else r.lastNick
                card.addView(label("$who: ${r.lastBody}", 12f, "#C9D1D9").apply {
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
            }
            val actions = LinearLayout(this).apply { setPadding(0, dp(7), 0, 0) }
            actions.addView(smallButton(getString(R.string.room_open)) { enterRoom(r.id) })
            actions.addView(smallButton(getString(R.string.room_share)) { requestShareCode(r.id) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(6) })
            actions.addView(
                if (r.owner) smallButton(getString(R.string.room_delete_short), true) { confirmDeleteRoom(r.id, r.name) }
                else smallButton(getString(R.string.room_leave), true) { confirmLeaveRoom(r.id, r.name) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(6) }
            )
            card.addView(actions)
            body.addWithTop(card, 8)
        }
        val row = LinearLayout(this)
        row.addWithTop(primaryButton(getString(R.string.room_create_plus)) { showRoomMode(RoomMode.CREATE) }, 0, weight = true)
        row.addView(smallButton(getString(R.string.room_join_code)) { showRoomMode(RoomMode.JOIN) }.apply {
            textSize = 14f
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) })
        body.addWithTop(row, 14)
    }

    /** Isi room: pesan teman (kiri, dengan nama) & pesan sendiri (kanan). */
    private fun renderRoomMessages(list: LinearLayout) {
        if (openMessages.isEmpty()) {
            list.addWithTop(label(
                getString(if (openHistoryLoaded) R.string.room_empty else R.string.room_loading), 12f, "#8B949E"
            ).apply { gravity = Gravity.CENTER }, 24)
        }
        // Tema kembar: warna gelembung = tema pengirim (dari daftar anggota, terbaru)
        val themeByNick = HashMap<String, String>()
        val myTheme = YfTheme.current(this).id
        for (i in 0 until openPeople.length()) {
            val p = openPeople.optJSONObject(i) ?: continue
            val th = p.optString("theme").takeUnless { p.isNull("theme") || it.isBlank() } ?: continue
            themeByNick[p.optString("nick")] = th
        }
        openMessages.forEach { m ->
            val mine = m.optBoolean("mine")
            val senderTheme = if (mine) myTheme else
                themeByNick[m.optString("nick")] ?: m.optString("theme").takeUnless { m.isNull("theme") || it.isBlank() }
            val st = senderTheme?.let { YfTheme.byId(it) }
            val tv = TextView(this).apply {
                textSize = 13f
                setTag(R.id.yf_theme_skip, true)
                setTextColor(st?.onAccent ?: Color.WHITE)
                background = GradientDrawable().apply {
                    setColor(st?.accent ?: Color.parseColor(if (mine) "#0F5C4A" else "#21262D"))
                    val r = dp(14).toFloat(); val s4 = dp(4).toFloat()
                    cornerRadii = if (mine) floatArrayOf(r, r, r, r, s4, s4, r, r) else floatArrayOf(r, r, r, r, r, r, s4, s4)
                }
                setPadding(dp(10), dp(7), dp(10), dp(7))
                maxWidth = (resources.displayMetrics.widthPixels * 0.62f).toInt()
                text = if (mine) {
                    m.optString("body")
                } else {
                    val nick = m.optString("nick")
                    SpannableStringBuilder().apply {
                        append(nick)
                        setSpan(StyleSpan(Typeface.BOLD), 0, nick.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        setSpan(ForegroundColorSpan(st?.onAccent ?: Color.parseColor("#39FF88")), 0, nick.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        append("\n").append(m.optString("body"))
                    }
                }
            }
            list.addView(tv, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = if (mine) Gravity.END else Gravity.START
                topMargin = dp(6)
            })
        }
    }

    /** Daftar anggota: Online (titik hijau) dulu, lalu Offline dengan "terakhir dilihat". */
    private fun renderRoomPeople(body: LinearLayout) {
        val people = (0 until openPeople.length()).map { openPeople.getJSONObject(it) }
        if (people.isEmpty()) {
            body.addWithTop(label(getString(R.string.room_loading), 12f, "#8B949E"), 12)
            return
        }
        listOf(true, false).forEach { online ->
            val group = people.filter { it.optBoolean("online") == online }
            if (group.isEmpty()) return@forEach
            body.addWithTop(label(getString(if (online) R.string.room_online_group else R.string.room_offline_group), 12f, "#8B949E"), 10)
            group.forEach { p ->
                val row = LinearLayout(this).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(7), 0, dp(7))
                }
                row.addView(View(this).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.parseColor(if (online) "#39FF88" else "#484F58"))
                    }
                }, LinearLayout.LayoutParams(dp(9), dp(9)).apply { marginEnd = dp(10) })
                val name = SpannableStringBuilder(p.optString("nick"))
                if (p.optBoolean("me")) name.append("  ").append(getString(R.string.room_you_tag))
                if (p.optBoolean("owner")) name.append("  ").append(getString(R.string.room_owner_tag))
                val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                col.addView(label(name, 14f, if (online) "#FFFFFF" else "#8B949E"))
                if (!online) col.addView(label(seenAgo(p.optLong("seen_ago")), 11f, "#6E7681"))
                row.addView(col)
                body.addView(row)
            }
        }
    }

    private fun seenAgo(seconds: Long): String = when {
        seconds < 60 -> getString(R.string.room_seen_now)
        seconds < 3600 -> getString(R.string.room_seen_min_fmt, seconds / 60)
        seconds < 86400 -> getString(R.string.room_seen_hour_fmt, seconds / 3600)
        else -> getString(R.string.room_seen_day_fmt, seconds / 86400)
    }

    /** Layar Bagikan: satu-satunya tempat kode asli terlihat, tertutup otomatis 30 detik. */
    private fun renderShare(body: LinearLayout) {
        val code = shareCodeShown
        if (code == null) { showRoomMode(RoomMode.CHAT); return }
        body.addWithTop(label(getString(R.string.room_share_desc), 12f, "#8B949E"), 4)
        body.addWithTop(label(code, 24f, "#00E5FF", bold = true).apply {
            gravity = Gravity.CENTER
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setBackgroundResource(R.drawable.bg_room_field)
            setPadding(dp(8), dp(14), dp(8), dp(14))
            setTextIsSelectable(false)
        }, 12)
        val row = LinearLayout(this)
        row.addWithTop(smallButton(getString(R.string.room_copy)) {
            (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager)
                .setPrimaryClip(ClipData.newPlainText(getString(R.string.room_code_label), code))
            roomToast(getString(R.string.room_code_copied))
        }.apply { textSize = 14f; setPadding(dp(12), dp(10), dp(12), dp(10)) }, 0, weight = true)
        row.addView(primaryButton(getString(R.string.room_send_code)) {
            val name = openRoomName
            closeRoomWindow() // supaya menu Bagikan (WA, dll) tidak tertutup jendela room
            val send = Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, getString(R.string.room_share_text, name, code))
            try {
                startActivity(Intent.createChooser(send, getString(R.string.room_share)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) {
                Log.w(TAG, "Tidak bisa membuka menu bagikan", e)
            }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) })
        body.addWithTop(row, 12)
        body.addWithTop(label(getString(R.string.room_share_autoclose), 11f, "#6E7681").apply { gravity = Gravity.CENTER }, 12)
    }

    private fun renderRename(body: LinearLayout) {
        val et = field(R.string.room_name_hint, openRoomName, 30, android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        body.addWithTop(label(getString(R.string.room_rename), 12f, "#8B949E"), 4)
        body.addWithTop(et, 6)
        body.addWithTop(primaryButton(getString(R.string.reminder_save)) {
            val id = openRoomId ?: return@primaryButton
            val name = et.text.toString().trim()
            if (name.isEmpty()) { et.error = getString(R.string.room_err_name); return@primaryButton }
            RoomClient.rename(this, id, name) { json ->
                if (json?.optBoolean("ok") == true) {
                    openRoomName = name
                    rooms = rooms.map { if (it.id == id) it.copy(name = name) else it }
                    roomToast(getString(R.string.room_renamed))
                    if (roomWindowView != null) showRoomMode(RoomMode.CHAT)
                } else roomToast(RoomClient.errorText(this, json))
            }
        }, 12)
        et.requestFocus()
    }

    /** Buat room baru (nama panggilan + nama room) atau gabung pakai kode. */
    private fun renderCreateOrJoin(body: LinearLayout, create: Boolean) {
        val etNick = field(R.string.room_nick_hint, RoomClient.nick(this), 24, android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        val etSecond = if (create) field(R.string.room_name_hint, "", 30, android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        else field(R.string.room_code_hint, "", 14, android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS).apply {
            typeface = Typeface.MONOSPACE
        }
        val tvError = label("", 12f, "#FF7B72").apply { visibility = View.GONE }
        fun error(t: String?) { tvError.text = t.orEmpty(); tvError.visibility = if (t == null) View.GONE else View.VISIBLE }

        body.addWithTop(label(getString(if (create) R.string.room_create_desc else R.string.room_join_desc), 12f, "#8B949E"), 4)
        body.addWithTop(etNick, 10)
        body.addWithTop(etSecond, 8)
        body.addWithTop(tvError, 6)
        lateinit var btn: TextView
        btn = primaryButton(getString(if (create) R.string.room_create else R.string.room_join)) {
            val nick = etNick.text.toString().trim()
            val second = etSecond.text.toString().trim()
            val code = if (create) null else RoomClient.normalizeCode(second)
            when {
                nick.isEmpty() -> { error(getString(R.string.room_err_nick)); return@primaryButton }
                create && second.isEmpty() -> { error(getString(R.string.room_err_name)); return@primaryButton }
                !create && code == null -> { error(getString(R.string.room_err_code_format)); return@primaryButton }
            }
            error(null)
            btn.isEnabled = false
            btn.text = getString(R.string.room_wait)
            val done: (JSONObject?) -> Unit = done@{ json ->
                btn.isEnabled = true
                btn.text = getString(if (create) R.string.room_create else R.string.room_join)
                val id = json?.optString("id").orEmpty()
                if (id.isEmpty()) { error(RoomClient.errorText(this, json)); return@done }
                RoomClient.saveNick(this, nick)
                val info = RoomInfo(id, json!!.optString("name"), json.optBoolean("owner"), 1, 1, 0, 0L, "", "", false)
                rooms = listOf(info) + rooms.filterNot { it.id == id }
                roomKnownLast[id] = roomKnownLast[id] ?: 0L
                if (roomWindowView == null) return@done
                roomToast(getString(if (create) R.string.room_created_fmt else R.string.room_joined_fmt, info.name))
                enterRoom(id)
            }
            if (create) RoomClient.create(this, nick, second, done) else RoomClient.join(this, code!!, nick, done)
        }
        body.addWithTop(btn, 10)
        (if (etNick.text.isNullOrBlank()) etNick else etSecond).requestFocus()
    }

    private fun renderConfirm(body: LinearLayout) {
        body.addWithTop(label(confirmTitle, 16f, bold = true), 8)
        body.addWithTop(label(confirmMessage, 13f, "#C9D1D9"), 6)
        val row = LinearLayout(this)
        row.addWithTop(smallButton(getString(R.string.reminder_cancel)) { roomBack() }.apply {
            textSize = 14f; setPadding(dp(12), dp(10), dp(12), dp(10))
        }, 0, weight = true)
        row.addView(smallButton(confirmAction, confirmDanger) {
            val action = confirmOnYes
            confirmOnYes = null
            action?.invoke()
        }.apply { textSize = 14f; setPadding(dp(12), dp(10), dp(12), dp(10)) },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) })
        body.addWithTop(row, 16)
    }

    // =====================================================================
    // Papan Tulis Bersama & Notifikasi Rindu (hanya untuk room berdua)
    // =====================================================================

    /** Room berisi tepat 2 orang (pasangan). */
    private fun couples(): List<RoomInfo> = rooms.filter { it.streak != null }

    private fun partnerName(r: RoomInfo): String = r.streak?.partner?.takeIf { it.isNotBlank() } ?: r.name

    private fun boardSeenPrefs(): JSONObject = try {
        JSONObject(getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getString(KEY_BOARD_SEEN, null) ?: "{}")
    } catch (e: Exception) {
        JSONObject()
    }

    private fun saveBoardSeen(roomId: String, noteId: Long) {
        val seen = boardSeenPrefs()
        if (seen.optLong(roomId, 0L) >= noteId) return
        seen.put(roomId, noteId)
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit().putString(KEY_BOARD_SEEN, seen.toString()).apply()
    }

    /**
     * Dipanggil setiap room_list datang. Server hanya mengirim ID coretan & rindu terbaru
     * (bukan isinya), jadi data polling tetap kecil. Isi coretan diambil sekali saja saat
     * ID-nya berubah. true bila gelembung rindu sudah ditampilkan.
     */
    private fun handleBoardUpdates(list: List<RoomInfo>, firstLoad: Boolean): Boolean {
        missButton.visibility = if (list.any { it.streak != null }) View.VISIBLE else View.GONE
        var shown = false
        val seen = boardSeenPrefs()
        list.filter { it.streak != null }.forEach { r ->
            // Rindu baru dari pasangan
            val prevMiss = boardKnownMiss[r.id]
            if (!firstLoad && prevMiss != null && r.missId > prevMiss && !shown) {
                onMissReceived(r)
                shown = true
            }
            boardKnownMiss[r.id] = maxOf(prevMiss ?: 0L, r.missId)

            // Coretan baru dari pasangan (yang belum pernah tampil di HP ini)
            val prevNote = boardKnownNote[r.id] ?: seen.optLong(r.id, 0L)
            if (r.noteId > prevNote) fetchNote(r, notify = !firstLoad)
            boardKnownNote[r.id] = maxOf(prevNote, r.noteId)
        }
        val ids = list.map { it.id }.toSet()
        boardKnownMiss.keys.retainAll(ids)
        boardKnownNote.keys.retainAll(ids)
        return shown
    }

    private fun fetchNote(r: RoomInfo, notify: Boolean) {
        RoomClient.latestNote(this, r.id) { json ->
            if (floatingView == null || json == null || json.has("error")) return@latestNote
            val id = json.optLong("id", 0L)
            if (id <= 0L) return@latestNote
            val nick = json.optString("nick").ifBlank { partnerName(r) }
            val body = json.optString("body").takeUnless { json.isNull("body") }.orEmpty()
            val strokes = json.optString("strokes").takeUnless { json.isNull("strokes") }.orEmpty()
            showNote(nick, body, strokes)
            saveBoardSeen(r.id, id)
            if (notify && chatWindowView == null && boardWindowView == null) {
                vibrate()
                showBubble(getString(R.string.board_new_fmt, nick), ROOM_BUBBLE_MS)
            }
        }
    }

    /** Tampilkan coretan / pesan singkat pasangan di kertas kuning dekat karakter. */
    private fun showNote(nick: String, body: String, strokes: String) {
        val bmp = BoardView.render(strokes, dp(BOARD_PREVIEW_DP))
        if (bmp != null) {
            noteImage.setImageBitmap(bmp)
            noteImage.visibility = View.VISIBLE
        } else {
            noteImage.setImageDrawable(null)
            noteImage.visibility = View.GONE
        }
        noteText.text = body
        noteText.visibility = if (body.isNotBlank()) View.VISIBLE else View.GONE
        noteFrom.text = getString(R.string.board_from_fmt, nick)
        stopWander()
        noteCard.visibility = View.VISIBLE
    }

    /** Rindu masuk: getar pola detak jantung + karakter bangun membawa papan. */
    private fun onMissReceived(r: RoomInfo) {
        wakeUp()
        resetSleepTimer()
        vibrateMiss()
        val nick = r.missNick.ifBlank { partnerName(r) }
        showBubble(getString(R.string.miss_sign) + "\n" + getString(R.string.miss_from_fmt, nick), MISS_SIGN_MS)
        // Gelembung diubah jadi papan kayu
        meowBubble.background = GradientDrawable().apply {
            cornerRadius = dp(8).toFloat()
            setColor(Color.parseColor("#C98A4E"))
            setStroke(dp(2), Color.parseColor("#8A5524"))
        }
        meowBubble.setTextColor(Color.parseColor("#FFF8EA"))
        bubbleIsSign = true
        petImage.animate().scaleX(1.25f).scaleY(1.25f).setDuration(140).withEndAction {
            petImage.animate().scaleX(1f).scaleY(1f).setDuration(140).withEndAction {
                petImage.animate().scaleX(1.15f).scaleY(1.15f).setDuration(120).withEndAction {
                    petImage.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
                }.start()
            }.start()
        }.start()
    }

    private var bubbleIsSign = false

    /** Kembalikan gelembung ke tampilan biasa setelah dipakai sebagai papan rindu. */
    private fun resetSignStyle() {
        if (!bubbleIsSign) return
        bubbleIsSign = false
        styleBubble()
    }

    /** Gelembung teks mengikuti tema: latar tema, garis tepi warna aksen. */
    private fun styleBubble() {
        if (bubbleIsSign) return
        val t = YfTheme.current(this)
        meowBubble.background = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(if (t.light) Color.WHITE else t.surface)
            setStroke(dp(if (t.neon) 2 else 1), t.accent)
        }
        meowBubble.setTextColor(t.text)
    }

    /** Terapkan tema ke semua jendela melayang + bingkai menyala karakter. */
    private fun applyServiceTheme() {
        styleBubble()
        YfTheme.applyTree(floatingView)
        YfTheme.applyTree(chatWindowView)
        YfTheme.applyTree(roomWindowView)
        YfTheme.applyTree(boardWindowView)
        if (roomWindowView != null && openRoomId != null) fetchOpenRoom()
        updateGlow()
    }

    private var glowAnimator: ObjectAnimator? = null

    /**
     * Bingkai menyala: "Di badan" = cahaya mengikuti bentuk hewan 3D (filter di halaman 3D),
     * "Lingkaran" = cincin menyala di belakang karakter, "Mati" = tanpa cahaya.
     * Gambar/GIF milik sendiri memakai lingkaran untuk pilihan "Di badan".
     */
    private fun updateGlow() {
        if (!::petFrame.isInitialized) return
        val t = YfTheme.current(this)
        var mode = YfTheme.glowMode(this)
        val is3d = is3dActive()
        if (mode == YfTheme.GLOW_BODY && !is3d) mode = YfTheme.GLOW_RING
        val hex = t.hex(t.accent)
        if (::pet3dView.isInitialized) {
            val f = if (mode == YfTheme.GLOW_BODY) "drop-shadow(0 0 2px $hex) drop-shadow(0 0 7px $hex)" else "none"
            pet3dView.evaluateJavascript("try{document.body.style.filter='$f'}catch(e){}", null)
        }
        val frame = petFrame as? FrameLayout ?: return
        var ring = frame.findViewById<View>(R.id.glow_ring)
        if (mode != YfTheme.GLOW_RING) {
            glowAnimator?.cancel(); glowAnimator = null
            ring?.visibility = View.GONE
            return
        }
        if (ring == null) {
            ring = View(this).apply { id = R.id.glow_ring }
            frame.addView(ring, 0, FrameLayout.LayoutParams(1, 1))
        }
        val target: View = if (is3d) pet3dView else petImage
        val size = target.layoutParams?.width?.takeIf { it > 0 } ?: dp(120)
        val b = activeBounds()
        val visW = size * (1 - b[0] - b[2])
        val visH = size * (1 - b[1] - b[3])
        val d = (maxOf(visW, visH) * 1.08f).roundToInt().coerceAtMost(size)
        val cx = size * b[0] + visW / 2f
        val cy = size * b[1] + visH / 2f
        ring.layoutParams = FrameLayout.LayoutParams(d, d).apply {
            gravity = Gravity.TOP or Gravity.START
            leftMargin = (cx - d / 2f).roundToInt().coerceAtLeast(0)
            topMargin = (cy - d / 2f).roundToInt().coerceAtLeast(0)
        }
        // Tiga lingkaran bertumpuk: garis terang + dua lapis cahaya pudar
        fun oval(inset: Int, width: Int, alpha: Int) = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.TRANSPARENT)
            setStroke(width, (t.accent and 0xFFFFFF) or (alpha shl 24))
        }
        ring.background = android.graphics.drawable.LayerDrawable(arrayOf(
            oval(0, dp(7), 0x22), oval(0, dp(4), 0x44), oval(0, dp(2), 0xFF)
        )).apply {
            setLayerInset(1, dp(2), dp(2), dp(2), dp(2))
            setLayerInset(2, dp(3), dp(3), dp(3), dp(3))
        }
        ring.visibility = View.VISIBLE
        if (glowAnimator == null) {
            glowAnimator = ObjectAnimator.ofFloat(ring, "alpha", 0.55f, 1f).apply {
                duration = 1000
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                start()
            }
        } else glowAnimator?.target = ring
    }

    /** Getar khusus rindu (selalu aktif, terpisah dari setelan getar saat disentuh). */
    private fun vibrateMiss() {
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                (getSystemService(VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(VIBRATOR_SERVICE) as Vibrator
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator.vibrate(VibrationEffect.createWaveform(MISS_PATTERN, -1))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(MISS_PATTERN, -1)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Getar rindu gagal", e)
        }
    }

    /** Tombol hati: kirim rindu ke semua room berdua. */
    private fun sendMiss() {
        wakeUp()
        resetSleepTimer()
        val targets = couples()
        if (targets.isEmpty()) {
            roomToast(getString(R.string.board_no_couple))
            return
        }
        if (missSending) return
        missSending = true
        missButton.animate().scaleX(1.35f).scaleY(1.35f).setDuration(140).withEndAction {
            missButton.animate().scaleX(1f).scaleY(1f).setDuration(140).start()
        }.start()
        vibrate()
        var pending = targets.size
        val sentTo = mutableListOf<String>()
        var lastError: JSONObject? = null
        targets.forEach { r ->
            RoomClient.sendMiss(this, r.id) cb@{ json ->
                if (json != null && !json.has("error")) sentTo.add(partnerName(r)) else lastError = json
                if (--pending > 0) return@cb
                missSending = false
                if (floatingView == null) return@cb
                if (sentTo.isNotEmpty()) {
                    showBubble(getString(R.string.miss_sent_fmt, sentTo.joinToString(" & ")), ROOM_SENT_BUBBLE_MS)
                } else {
                    roomToast(RoomClient.errorText(this, lastError))
                }
            }
        }
    }

    /** Buka Papan Tulis Kecil (window overlay terpisah, bisa diketik). */
    @SuppressLint("InflateParams", "ClickableViewAccessibility")
    private fun openBoard() {
        if (boardWindowView != null) return
        val targets = couples()
        if (targets.isEmpty()) {
            roomToast(getString(R.string.board_no_couple))
            return
        }
        stopWander()
        wakeUp()
        resetSleepTimer()
        closeChatInput()
        if (boardTargetIdx >= targets.size) boardTargetIdx = 0

        val view = LayoutInflater.from(this).inflate(R.layout.floating_board, null)
        val board = BoardView(this).apply { onTouched = { resetSleepTimer() } }
        view.findViewById<ViewGroup>(R.id.board_holder).addView(
            board, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )

        // Tujuan: nama pasangan (ketuk untuk ganti bila punya lebih dari satu room berdua)
        val targetText = view.findViewById<TextView>(R.id.board_target)
        fun renderTarget() {
            val name = partnerName(targets[boardTargetIdx])
            targetText.text = if (targets.size > 1) getString(R.string.board_to_switch_fmt, name)
            else getString(R.string.board_to_fmt, name)
        }
        renderTarget()
        if (targets.size > 1) targetText.setOnClickListener {
            boardTargetIdx = (boardTargetIdx + 1) % targets.size
            renderTarget()
        }

        // Pilihan warna pena
        val colorRow = view.findViewById<LinearLayout>(R.id.board_colors)
        val swatches = mutableListOf<View>()
        fun paintSwatch(v: View, color: Int, selected: Boolean) {
            v.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(color)
                setStroke(dp(if (selected) 3 else 1), Color.parseColor(if (selected) "#FFFFFF" else "#30363D"))
            }
        }
        PEN_COLORS.forEachIndexed { i, hex ->
            val color = Color.parseColor(hex)
            val sw = View(this)
            paintSwatch(sw, color, i == 0)
            sw.setOnClickListener {
                board.penColor = color
                swatches.forEachIndexed { j, other -> paintSwatch(other, Color.parseColor(PEN_COLORS[j]), j == i) }
            }
            swatches.add(sw)
            colorRow.addView(sw, i, LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(8) })
        }
        board.penColor = Color.parseColor(PEN_COLORS[0])

        val et = view.findViewById<EditText>(R.id.board_text)
        view.findViewById<View>(R.id.board_clear).setOnClickListener { board.clear() }
        view.findViewById<View>(R.id.board_close).setOnClickListener { closeBoard() }
        view.findViewById<View>(R.id.board_send).setOnClickListener { sendBoard() }
        et.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) { sendBoard(); true } else false
        }
        et.setOnKeyListener { _, keyCode, event ->
            if (event.action == KeyEvent.ACTION_DOWN && keyCode == KeyEvent.KEYCODE_BACK) { closeBoard(); true } else false
        }

        // Focusable (agar bisa mengetik), sentuhan di luar papan tetap diteruskan ke aplikasi lain
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN or
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN
        }
        try {
            windowManager.addView(view, params)
            boardWindowView = view
            YfTheme.attachLive(view)
            boardView = board
        } catch (e: Exception) {
            Log.w(TAG, "Papan tulis gagal dibuka", e)
        }
    }

    private fun closeBoard() {
        val view = boardWindowView ?: return
        try {
            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            imm.hideSoftInputFromWindow(view.windowToken, 0)
        } catch (e: Exception) {}
        try { windowManager.removeView(view) } catch (e: Exception) {}
        boardWindowView = null
        boardView = null
    }

    private fun sendBoard() {
        val view = boardWindowView ?: return
        val board = boardView ?: return
        val targets = couples()
        if (targets.isEmpty()) {
            closeBoard()
            roomToast(getString(R.string.board_no_couple))
            return
        }
        val target = targets[boardTargetIdx.coerceIn(0, targets.size - 1)]
        val et = view.findViewById<EditText>(R.id.board_text)
        val text = et.text.toString().trim()
        val strokes = board.encode()
        if (text.isEmpty() && strokes.isEmpty()) {
            roomToast(getString(R.string.board_empty))
            return
        }
        if (strokes.length > 12_000) {
            roomToast(getString(R.string.board_too_big))
            return
        }
        if (boardSending) return
        boardSending = true
        val sendBtn = view.findViewById<View>(R.id.board_send)
        sendBtn.alpha = 0.5f
        RoomClient.sendNote(this, target.id, text, strokes) { json ->
            boardSending = false
            sendBtn.alpha = 1f
            if (floatingView == null) return@sendNote
            val err = json?.optString("error").orEmpty()
            when {
                json != null && err.isEmpty() -> {
                    closeBoard()
                    showBubble(getString(R.string.board_sent_fmt, partnerName(target)), ROOM_SENT_BUBBLE_MS)
                }
                err == "not_member" || err == "room_gone" -> { closeBoard(); handleRoomGone(target.id) }
                else -> roomToast(RoomClient.errorText(this, json))
            }
        }
    }

    // =====================================================================
    // Hemat baterai
    // =====================================================================

    /** Mode hemat daya Android menyala, atau baterai <= 20% dan tidak sedang dicas. */
    private fun isBatterySaving(): Boolean = try {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        val bm = getSystemService(BATTERY_SERVICE) as BatteryManager
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        pm.isPowerSaveMode || (pct in 1..LOW_BATTERY_PCT && !bm.isCharging)
    } catch (e: Exception) {
        false
    }

    /** Jeda cek server: makin jarang saat tidak dibutuhkan. */
    private fun pollDelay(): Long = when {
        !screenOn -> ROOM_POLL_SCREEN_OFF_MS
        roomWindowView != null || boardWindowView != null -> ROOM_POLL_OPEN_MS
        isBatterySaving() -> ROOM_POLL_SAVER_MS
        isSleeping -> ROOM_POLL_SLEEP_MS
        else -> ROOM_POLL_MS
    }

    /** GIF karakter hanya bergerak saat layar nyala, karakter bangun & tidak mode hemat. */
    private fun updateGifAnimation() {
        if (!::petImage.isInitialized) return
        val gif = petImage.drawable as? GifDrawable ?: return
        val shouldRun = screenOn && !isSleeping && !isBatterySaving()
        if (shouldRun && !gif.isRunning) gif.start()
        else if (!shouldRun && gif.isRunning) gif.stop()
    }

    private fun registerScreenReceiver() {
        screenOn = try { (getSystemService(POWER_SERVICE) as PowerManager).isInteractive } catch (e: Exception) { true }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(screenReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(screenReceiver, filter)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Tidak bisa memantau layar", e)
        }
    }

    /** Layar mati: berhenti bergerak & cek server tiap 1 menit saja. Layar nyala: langsung cek. */
    private fun onScreenChanged(on: Boolean) {
        if (screenOn == on || floatingView == null) return
        screenOn = on
        mainHandler.removeCallbacks(roomPollRunnable)
        if (on) {
            mainHandler.post(roomPollRunnable)
            mainHandler.postDelayed({ playPendingGestures(); maybeCelebrate() }, 1200)
            scheduleWander()
        } else {
            stopWander()
            mainHandler.removeCallbacks(wanderRunnable)
            mainHandler.postDelayed(roomPollRunnable, ROOM_POLL_SCREEN_OFF_MS)
        }
        updateGifAnimation()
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
            screenOn &&
            !isBatterySaving() &&
            !isTouching &&
            !isSleeping &&
            !view3dMode &&
            effectMenuView == null &&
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
        floatingView ?: return
        val dm = resources.displayMetrics
        val r = windowRange()
        val startX = layoutParams.x.coerceIn(r[0], r[1])
        val distance = (Random.nextInt(40, 121) * dm.density).roundToInt()
        var dir = if (Random.nextBoolean()) 1 else -1
        // Kalau terlalu dekat tepi layar, balik arah
        if (startX + dir * distance !in r[0]..r[1]) dir = -dir
        val targetX = (startX + dir * distance).coerceIn(r[0], r[1])
        if (targetX == startX) return
        val walkDir = if (targetX > startX) 1 else -1
        // Hewan 3D berjalan sungguhan sambil menghadap arah jalannya
        js3d("YF.play('Walk')")

        val durationMs = (kotlin.math.abs(targetX - startX) / (WANDER_SPEED_DP_PER_S * dm.density) * 1000).toLong()
        wanderAnimator = ValueAnimator.ofInt(startX, targetX).apply {
            duration = durationMs.coerceIn(800L, 4000L)
            addUpdateListener { anim ->
                val v = floatingView ?: return@addUpdateListener
                layoutParams.x = anim.animatedValue as Int
                face3d(walkDir)
                // Goyang kiri-kanan kecil seperti sedang melangkah
                petImage.rotation = (sin(anim.animatedFraction * PI * 8) * 4).toFloat()
                wmUpdate(v, layoutParams)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    petImage.rotation = 0f
                    js3d("YF.play('Idle')")
                    updateStackGravity()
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
                wmUpdate(v, layoutParams)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    // Selalu mendarat di posisi semula, juga saat dibatalkan
                    val v = floatingView ?: return
                    layoutParams.y = startY
                    wmUpdate(v, layoutParams)
                }
            })
            start()
        }
    }

    // =====================================================================
    // Fitur Pengingat: teks muncul di gelembung pada jam yang diatur di menu
    // =====================================================================

    /**
     * Dipanggil ReminderReceiver saat alarm pengingat berbunyi dan karakter sedang tampil:
     * teks pengingat muncul di gelembung + karakter melompat kecil.
     * (Suara, getar & notifikasi sudah diurus ReminderReceiver.)
     */
    fun showReminderBubble(text: String) {
        if (floatingView == null || chatWindowView != null) return
        resetSleepTimer()
        showBubble(text, REMINDER_BUBBLE_MS)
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
        if (!stopByUser) CrashLog.note(this, "KARAKTER DIHENTIKAN SISTEM", "layanan karakter ditutup tanpa perintah pengguna")
        stopByUser = false
        closeEffectMenu()
        hideFxChip()
        closeGesturePanel()
        super.onDestroy()
        mainHandler.removeCallbacksAndMessages(null)
        try { unregisterReceiver(screenReceiver) } catch (e: Exception) {}
        closeBoard()
        sickAnimator?.cancel()
        effectView?.let { try { windowManager.removeView(it) } catch (e: Exception) {} }
        effectView = null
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
        if (::pet3dView.isInitialized) {
            pet3dView.stopLoading()
            pet3dView.loadUrl("about:blank")
            pet3dView.removeAllViews()
            pet3dView.destroy()
        }
        // Wajib: hapus view dari window agar tidak terjadi leak
        floatingView?.let { try { windowManager.removeView(it) } catch (e: Exception) {} }
        floatingView = null
        isRunning = false
        if (instance === this) instance = null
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
        private const val SHARE_VISIBLE_MS = 30_000L     // kode room hanya terlihat 30 detik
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

        // Nama file SharedPreferences & key yang dipakai bersama HomeActivity
        const val PREFS_NAME = "floating_pet_prefs"
        const val KEY_CUSTOM_PET_PATH = "custom_pet_path"
        const val KEY_CHARACTER_MODE = "character_mode"
        /** Hewan 3D pilihan: cat, pug, fox, pig, llama, cow, horse, duck. */
        const val KEY_ANIMAL = "animal_3d"
        /** Gaya karakter 3D: normal, lucu, ganas. */
        const val KEY_STYLE = "style_3d"
        const val MODE_BUILT_IN = "built_in"
        const val MODE_3D = "3d"
        const val MODE_CUSTOM = "custom"
        const val KEY_CUSTOM_SOUND_PATH = "custom_sound_path"
        const val KEY_PET_SIZE = "pet_size"
        const val KEY_LAST_CRASH = "last_crash"
        private const val ID_PET_FG = 3001
        /** true bila pengguna sendiri yang mematikan karakter (tombol X / sakelar di menu). */
        @Volatile var stopByUser = false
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
        const val KEY_BOARD_SEEN = "board_seen_notes" // {roomId: id coretan terakhir yang sudah tampil}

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
        const val ACTION_THEME_CHANGED = "com.example.floatingpet.ACTION_THEME_CHANGED"
        const val ACTION_OPEN_ROOM = "com.example.floatingpet.ACTION_OPEN_ROOM"
        const val EXTRA_ROOM_ID = "room_id"

        // Slider ukuran: 50 (kecil) - 300 (besar), default 150; 100% = 84dp
        const val MIN_PET_SIZE = 50
        const val MAX_PET_SIZE = 300
        const val DEFAULT_PET_SIZE = 150
        private const val BASE_SIZE_DP = 120f

        // Auto-sleep: 5 menit tanpa sentuhan
        private const val SLEEP_TIMEOUT_MS = 5 * 60 * 1000L
        private const val SLEEP_TIMEOUT_SAVER_MS = 60 * 1000L     // mode hemat: tidur setelah 1 menit
        private const val ROOM_POLL_SLEEP_MS = 15_000L            // karakter tidur: cek tiap 15 detik
        private const val ROOM_POLL_SAVER_MS = 20_000L            // mode hemat daya: tiap 20 detik
        private const val ROOM_POLL_SCREEN_OFF_MS = 60_000L       // layar mati: tiap 1 menit (rindu tetap masuk)
        private const val LOW_BATTERY_PCT = 20
        private const val MISS_SIGN_MS = 10_000L
        private const val BOARD_PREVIEW_DP = 138
        private val MISS_PATTERN = longArrayOf(0, 120, 90, 120, 260, 120, 90, 380) // detak jantung
        private val PEN_COLORS = listOf("#2D2230", "#E0245E", "#2F6BE0", "#1FAE4B")

        // Status service (dipakai HomeActivity agar tidak mengirim intent ke service mati)
        var isRunning = false

        /** Service yang sedang berjalan (dipakai ReminderReceiver untuk gelembung pengingat). */
        var instance: FloatingPetService? = null
            private set
    }
}
