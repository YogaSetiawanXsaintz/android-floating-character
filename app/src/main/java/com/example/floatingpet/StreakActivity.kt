package com.example.floatingpet

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import android.content.res.ColorStateList

/**
 * Halaman Api Cinta: satu kartu per room berdua.
 * Isi: angka streak, status sapaan hari ini (kamu & pasangan), kesempatan bulan ini,
 * tombol Sapa / Nyalakan lagi / Ingatkan pasangan, progres ke warna berikutnya, daftar level.
 */
class StreakActivity : AppCompatActivity() {

    private lateinit var list: LinearLayout
    private val main = Handler(Looper.getMainLooper())
    private var streaks = listOf<StreakInfo>()
    private var loaded = false
    private var busy = false

    private val poll = object : Runnable {
        override fun run() {
            load()
            main.postDelayed(this, 5000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        supportActionBar?.hide()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0D1117"))
            setPadding(dp(18), dp(18), dp(18), dp(18))
        }
        root.addView(label(getString(R.string.streak_title), 22f, "#FFFFFF", true))
        root.addView(label(getString(R.string.streak_rules), 13f, "#8B949E").apply { setPadding(0, dp(6), 0, dp(6)) })
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(list)
        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0D1117"))
            addView(root)
        })
        render()
    }

    override fun onResume() {
        super.onResume()
        main.post(poll)
    }

    override fun onPause() {
        main.removeCallbacks(poll)
        super.onPause()
    }

    private fun load() {
        RoomClient.list(this) { json ->
            if (isFinishing || isDestroyed) return@list
            val arr = json?.optJSONArray("rooms") ?: return@list
            streaks = (0 until arr.length()).mapNotNull { i ->
                val o = arr.getJSONObject(i)
                StreakInfo.parse(o.optString("id"), o.optString("name"), o.optJSONObject("streak"))
            }
            loaded = true
            if (!busy) render()
        }
    }

    private fun render() {
        list.removeAllViews()
        if (!loaded) {
            list.addView(label(getString(R.string.room_loading), 13f, "#8B949E").apply { setPadding(0, dp(20), 0, 0) })
            return
        }
        if (streaks.isEmpty()) {
            list.addView(card(Color.parseColor("#30363D")).apply {
                addView(label("🔥", 34f, "#FFFFFF"))
                addView(label(getString(R.string.streak_empty_title), 16f, "#FFFFFF", true))
                addView(label(getString(R.string.streak_empty_desc), 13f, "#C9D1D9").apply { setPadding(0, dp(6), 0, 0) })
            })
            return
        }
        streaks.forEach { list.addView(streakCard(it)) }
        list.addView(tierLegend())
    }

    private fun streakCard(s: StreakInfo): View {
        val tier = StreakTier.of(s.streak)
        val color = if (s.broken) Color.parseColor("#8B949E") else tier.color
        val hex = String.format("#%06X", 0xFFFFFF and color)
        val c = card(color)

        c.addView(label(getString(R.string.streak_with_fmt, s.partner.ifBlank { "pasangan" }, s.roomName), 13f, "#8B949E"))
        val big = if (s.broken) getString(R.string.streak_big_broken) else "🔥 ${s.streak}"
        c.addView(label(big, 40f, hex, true))
        c.addView(label(
            when {
                s.broken -> getString(R.string.streak_sub_broken_fmt, s.streak)
                s.status == "lost" -> getString(R.string.streak_sub_lost)
                else -> getString(R.string.streak_sub_fmt, tier.name, tier.effect)
            }, 13f, "#C9D1D9"
        ))

        // Status hari ini: kamu & pasangan
        val row = LinearLayout(this).apply { setPadding(0, dp(10), 0, 0) }
        row.addView(statusBox(getString(R.string.room_you), s.meToday, false), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(statusBox(s.partner, s.partnerToday, s.broken && s.partner in s.missed),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(8) })
        c.addView(row)

        // Kesempatan bulan ini
        c.addView(label(getString(R.string.streak_chances_fmt, "●".repeat(s.chances) + "○".repeat((5 - s.chances).coerceAtLeast(0)), s.chances), 13f, hex)
            .apply { setPadding(0, dp(10), 0, 0) })

        // Tombol aksi
        val actions = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(6), 0, 0) }
        if (s.broken) {
            actions.addView(button(
                if (s.chances > 0) getString(R.string.streak_restore_fmt, s.chances) else getString(R.string.streak_no_chances),
                hex, primary = s.chances > 0
            ) { if (s.chances > 0) restore(s) })
        } else if (!s.meToday) {
            actions.addView(button(getString(R.string.streak_greet_now), hex, primary = true) { greet(s) })
        }
        if (!s.partnerToday || s.broken) {
            actions.addView(button(getString(R.string.streak_remind_fmt, s.partner), hex, primary = false) { remind(s) })
        }
        c.addView(actions)

        // Progres ke warna berikutnya
        val next = StreakTier.next(s.streak)
        c.addView(label(
            if (next != null) getString(R.string.streak_progress_fmt, s.streak % 30, next.name, next.effect)
            else getString(R.string.streak_max), 12f, "#8B949E"
        ).apply { setPadding(0, dp(12), 0, dp(4)) })
        c.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 30
            progress = if (next != null) s.streak % 30 else 30
            progressTintList = ColorStateList.valueOf(color)
        })
        if (s.best > s.streak) {
            c.addView(label(getString(R.string.streak_best_fmt, s.best), 12f, "#8B949E").apply { setPadding(0, dp(6), 0, 0) })
        }
        return c
    }

    private fun tierLegend(): View {
        val c = card(Color.parseColor("#30363D"))
        c.addView(label(getString(R.string.streak_tiers_title), 14f, "#FFFFFF", true))
        StreakTier.TIERS.forEachIndexed { i, t ->
            val hex = String.format("#%06X", 0xFFFFFF and t.color)
            c.addView(label(
                "${t.emojis.first()}  ${i * 30}+ hari · ${t.name} · efek ${t.effect}" + if (i == 0) getString(R.string.streak_free) else "",
                13f, hex
            ).apply { setPadding(0, dp(6), 0, 0) })
        }
        return c
    }

    // ---------------- Aksi ----------------

    private fun greet(s: StreakInfo) = act { done ->
        RoomClient.greet(this, s.roomId) { json ->
            done()
            if (json != null && !json.has("error")) toast(
                if (json.optString("status") == "done") getString(R.string.streak_done_fmt, json.optInt("streak"), s.partner)
                else getString(R.string.streak_wait_fmt, s.partner)
            ) else toast(RoomClient.errorText(this, json))
        }
    }

    private fun restore(s: StreakInfo) = act { done ->
        RoomClient.restore(this, s.roomId) { json ->
            done()
            when (json?.optString("error")) {
                null, "" -> toast(getString(R.string.streak_restored_fmt, s.streak))
                "no_chances" -> toast(getString(R.string.streak_no_chances))
                "not_broken" -> toast(getString(R.string.streak_not_broken))
                else -> toast(RoomClient.errorText(this, json))
            }
        }
    }

    private fun remind(s: StreakInfo) = act { done ->
        RoomClient.send(this, s.roomId, getString(R.string.streak_remind_msg)) { json ->
            done()
            toast(if (json?.has("id") == true) getString(R.string.streak_reminded_fmt, s.partner) else RoomClient.errorText(this, json))
        }
    }

    /** Jalankan aksi sekali (cegah dobel ketuk), lalu muat ulang. */
    private fun act(block: (done: () -> Unit) -> Unit) {
        if (busy) return
        busy = true
        block {
            busy = false
            load()
        }
    }

    // ---------------- Tampilan ----------------

    private fun card(stroke: Int) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setColor(Color.parseColor("#161B22"))
            setStroke(dp(2), stroke)
        }
        setPadding(dp(14), dp(12), dp(14), dp(14))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(12) }
    }

    private fun statusBox(name: String, greeted: Boolean, missed: Boolean) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setColor(Color.parseColor("#0D1117")) }
        setPadding(dp(10), dp(8), dp(10), dp(8))
        addView(label(name, 14f, "#FFFFFF", true).apply { maxLines = 1 })
        addView(label(
            when {
                greeted -> getString(R.string.streak_st_done)
                missed -> getString(R.string.streak_st_missed)
                else -> getString(R.string.streak_st_waiting)
            }, 12f, if (greeted) "#39FF88" else if (missed) "#FF7B72" else "#8B949E"
        ))
    }

    private fun button(text: String, hex: String, primary: Boolean, onClick: () -> Unit) = TextView(this).apply {
        this.text = text
        textSize = 14f
        gravity = Gravity.CENTER
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(if (primary) Color.parseColor("#0D1117") else Color.parseColor(hex))
        background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            if (primary) setColor(Color.parseColor(hex)) else { setColor(Color.TRANSPARENT); setStroke(dp(1), Color.parseColor(hex)) }
        }
        setPadding(dp(12), dp(10), dp(12), dp(10))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(8) }
        setOnClickListener { onClick() }
    }

    private fun label(text: String, size: Float, color: String, bold: Boolean = false) = TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(Color.parseColor(color))
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
