package com.example.floatingpet

import android.animation.ObjectAnimator
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.bumptech.glide.Glide
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Menu "Kode Gift" (gaya surat cinta): ketik kode rahasia, segel hati pecah, amplop
 * terbuka, surat keluar, lalu kartu karakter muncul. Karakter yang terbuka otomatis
 * masuk ke halaman Pilih 3D.
 */
class GiftActivity : AppCompatActivity() {

    private lateinit var t: YfTheme.T
    private lateinit var stage: FrameLayout
    private lateinit var flap: View
    private lateinit var seal: TextView
    private lateinit var letter: TextView
    private lateinit var input: EditText
    private lateinit var msg: TextView
    private lateinit var counter: TextView
    private lateinit var reveal: LinearLayout
    private lateinit var opened: LinearLayout
    private val main = Handler(Looper.getMainLooper())
    private var wrongCount = 0
    private var lockedUntil = 0L
    private var busy = false

    private fun dp(v: Number) = (v.toFloat() * resources.displayMetrics.density).roundToInt()

    private fun round(fill: Int, radius: Int, stroke: Int? = null, sw: Int = 1) = GradientDrawable().apply {
        setColor(fill); cornerRadius = dp(radius).toFloat(); if (stroke != null) setStroke(dp(sw), stroke)
    }

    private fun tv(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    /** Tutup amplop berbentuk segitiga. */
    private inner class FlapView(ctx: Context, val color: Int) : View(ctx) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = this@FlapView.color }
        override fun onDraw(c: Canvas) {
            val p = Path().apply { moveTo(0f, 0f); lineTo(width.toFloat(), 0f); lineTo(width / 2f, height.toFloat()); close() }
            c.drawPath(p, paint)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        supportActionBar?.title = getString(R.string.gift_title)
        t = YfTheme.current(this)
        val scroll = ScrollView(this).apply { setBackgroundColor(t.bg); setTag(R.id.yf_theme_skip, true) }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(10), dp(18), dp(28)) }
        scroll.addView(col)
        setContentView(scroll)

        // ---------- Amplop ----------
        stage = FrameLayout(this)
        col.addView(stage, LinearLayout.LayoutParams(-1, dp(230)))
        val envW = dp(210); val envH = dp(130)
        letter = tv("", 14f, Color.parseColor("#5A1E49")).apply {
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(14), dp(14), dp(14))
            background = round(Color.parseColor("#FFF6FB"), 10)
            elevation = dp(6).toFloat()
            visibility = View.INVISIBLE
        }
        stage.addView(letter, FrameLayout.LayoutParams(dp(190), dp(120), Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(60) })
        val envColor = Color.parseColor("#2B1752")
        val body = View(this).apply { background = round(envColor, 12, t.accent, 1); elevation = dp(4).toFloat() }
        stage.addView(body, FrameLayout.LayoutParams(envW, envH, Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(90) })
        flap = FlapView(this, Color.parseColor("#3E2A78")).apply { elevation = dp(5).toFloat() }
        stage.addView(flap, FrameLayout.LayoutParams(envW, dp(70), Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(90) })
        seal = tv("❤", 18f, Color.WHITE).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#FF4F7B")) }
            elevation = dp(7).toFloat()
        }
        stage.addView(seal, FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(136) })

        col.addView(tv(getString(R.string.gift_heading), 17f, t.text, true).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(-1, -2))
        col.addView(tv(getString(R.string.gift_sub), 13f, t.muted).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })

        // ---------- Isian kode ----------
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        input = EditText(this).apply {
            hint = getString(R.string.gift_hint)
            setHintTextColor(t.muted); setTextColor(t.text); textSize = 15f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_DONE
            background = round(t.surface, 12, t.border, 1)
            setPadding(dp(12), dp(11), dp(12), dp(11))
            setOnEditorActionListener { _, a, _ -> if (a == EditorInfo.IME_ACTION_DONE) { tryCode(); true } else false }
        }
        row.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(tv(getString(R.string.gift_open), 15f, t.onAccent, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(18), dp(11), dp(18), dp(11))
            background = round(t.accent, 12)
            setOnClickListener { tryCode() }
        }, LinearLayout.LayoutParams(-2, -1).apply { marginStart = dp(8) })
        col.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
        msg = tv("", 13f, t.muted).apply { gravity = Gravity.CENTER; minHeight = dp(22) }
        col.addView(msg, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        counter = tv("", 12f, t.muted).apply { gravity = Gravity.CENTER }
        col.addView(counter, LinearLayout.LayoutParams(-1, -2))

        // ---------- Kartu karakter yang baru terbuka ----------
        reveal = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        col.addView(reveal, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })

        // ---------- Daftar gift yang sudah terbuka ----------
        opened = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(opened, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })
        refreshLists()
    }

    private fun refreshLists() {
        val got = Gifts.unlockedGifts(this)
        counter.text = getString(R.string.gift_counter_fmt, got.size)
        opened.removeAllViews()
        if (got.isEmpty()) return
        opened.addView(tv(getString(R.string.gift_opened_title), 13f, t.muted))
        got.forEach { g -> opened.addView(card(g, false), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }) }
    }

    /** Kartu gift: surat + karakter-karakternya + tombol pakai. */
    private fun card(g: Gifts.Gift, big: Boolean): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = round(t.surface, 16, t.accent, if (big) 2 else 1)
        }
        box.addView(tv((if (big) "✨ " else "💌 ") + g.title + (if (big) " terbuka! ✨" else ""), 15f, t.accent, true))
        box.addView(tv("“${g.letter}”", 13f, t.text).apply { setPadding(0, dp(4), 0, dp(6)) })
        g.animals.forEach { id ->
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val img = ImageView(this).apply { background = round(t.surface2, 12); setPadding(dp(2), dp(2), dp(2), dp(2)) }
            Yf3d.thumbPath(this, id, "normal")?.let { Glide.with(this).load(android.net.Uri.parse(it)).into(img) }
            r.addView(img, LinearLayout.LayoutParams(dp(56), dp(56)))
            val nm = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            nm.addView(tv(Yf3d.name(this, id) + " 3D", 14f, t.text, true))
            nm.addView(tv(getString(R.string.gift_in_menu), 11.5f, t.muted))
            r.addView(nm, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) })
            r.addView(tv(getString(R.string.gift_use), 13f, t.onAccent, true).apply {
                setPadding(dp(12), dp(8), dp(12), dp(8))
                background = round(t.accent, 10)
                setOnClickListener {
                    startActivity(Intent(this@GiftActivity, Cat3DPreviewActivity::class.java)
                        .putExtra(Cat3DPreviewActivity.EXTRA_ANIMAL, id))
                }
            })
            box.addView(r, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }
        return box
    }

    private fun tryCode() {
        val code = input.text.toString()
        if (code.isBlank()) { error(getString(R.string.gift_empty)); return }
        val now = SystemClock.elapsedRealtime()
        if (now < lockedUntil) { error(getString(R.string.gift_wait_fmt, ((lockedUntil - now) / 1000 + 1).toInt())); return }
        if (busy) return
        busy = true
        msg.setTextColor(t.muted); msg.text = getString(R.string.gift_checking)
        Gifts.redeem(this, code) { r ->
            busy = false
            if (isFinishing || isDestroyed) return@redeem
            when (r) {
                is Gifts.Result.Wrong -> {
                    wrongCount++
                    if (wrongCount >= 3) { wrongCount = 0; lockedUntil = SystemClock.elapsedRealtime() + 30_000 }
                    error(getString(R.string.gift_wrong))
                }
                is Gifts.Result.Problem -> error(getString(when (r.reason) {
                    "too_many_tries", "busy" -> R.string.gift_err_limit
                    "expired" -> R.string.gift_err_expired
                    "full" -> R.string.gift_err_full
                    "download" -> R.string.gift_err_download
                    else -> R.string.gift_err_network
                }))
                is Gifts.Result.Already -> { hideKeyboard(); playOpen(r.gift, false) }
                is Gifts.Result.Opened -> { hideKeyboard(); playOpen(r.gift, true) }
            }
        }
    }

    private fun error(text: String) {
        msg.setTextColor(Color.parseColor("#FF6B8A")); msg.text = text
        ObjectAnimator.ofFloat(input, "translationX", 0f, -dp(10).toFloat(), dp(10).toFloat(), -dp(8).toFloat(), dp(8).toFloat(), 0f)
            .setDuration(400).start()
    }

    private fun hideKeyboard() {
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(input.windowToken, 0)
    }

    /** Animasi: segel pecah → tutup amplop terbuka → surat naik → hati → kartu karakter. */
    private fun playOpen(g: Gifts.Gift, fresh: Boolean) {
        msg.setTextColor(t.ok)
        msg.text = getString(if (fresh) R.string.gift_ok else R.string.gift_already)
        seal.animate().scaleX(1.7f).scaleY(1.7f).alpha(0f).setDuration(350).start()
        flap.pivotY = 0f
        flap.animate().rotationX(180f).setStartDelay(250).setDuration(550).start()
        letter.text = getString(R.string.gift_letter_fmt, g.letter)
        letter.alpha = 0f; letter.translationY = dp(60).toFloat(); letter.scaleX = 0.85f; letter.scaleY = 0.85f
        letter.visibility = View.VISIBLE
        letter.animate().alpha(1f).translationY(-dp(40).toFloat()).scaleX(1f).scaleY(1f)
            .setStartDelay(750).setDuration(700).withEndAction { hearts() }.start()
        main.postDelayed({
            reveal.removeAllViews()
            reveal.addView(card(g, true))
            reveal.visibility = View.VISIBLE
            reveal.alpha = 0f; reveal.scaleX = 0.8f; reveal.scaleY = 0.8f
            reveal.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(420).start()
            refreshLists()
            // Karakter melayang yang sedang aktif ikut tahu ada karakter baru
            if (FloatingPetService.isRunning) startService(Intent(this, FloatingPetService::class.java)
                .setAction(FloatingPetService.ACTION_RELOAD_IMAGE))
        }, 2100)
    }

    private fun hearts() {
        repeat(12) { i ->
            val h = tv(if (i % 3 == 0) "✨" else "💗", 18f + Random.nextInt(8), Color.WHITE)
            stage.addView(h, FrameLayout.LayoutParams(-2, -2).apply {
                leftMargin = Random.nextInt(dp(20), stage.width.coerceAtLeast(dp(60)) - dp(30))
                topMargin = dp(150) + Random.nextInt(dp(40))
            })
            h.animate().translationY(-dp(160 + Random.nextInt(60)).toFloat()).alpha(0f)
                .setStartDelay(i * 70L).setDuration(1600).withEndAction { stage.removeView(h) }.start()
        }
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}
