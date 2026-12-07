package com.example.floatingpet

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import kotlin.math.roundToInt

/**
 * Halaman Tema warna: pilih tema, bingkai menyala karakter, dan samakan ikon aplikasi.
 * Dibangun dengan kode (bukan XML) supaya langsung digambar ulang dengan warna tema baru.
 */
class ThemeActivity : AppCompatActivity() {

    private lateinit var scroll: ScrollView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        supportActionBar?.title = getString(R.string.theme_title)
        scroll = ScrollView(this)
        scroll.setTag(R.id.yf_theme_skip, true) // digambar sendiri dengan warna tema
        setContentView(scroll)
        build()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()

    private fun rounded(fill: Int, stroke: Int? = null, radius: Int = 16, strokeW: Int = 1) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radius).toFloat()
        if (stroke != null) setStroke(dp(strokeW), stroke)
    }

    private fun text(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun build() {
        val t = YfTheme.current(this)
        YfTheme.applyWindow(this)
        supportActionBar?.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(t.bg))
        scroll.setBackgroundColor(t.bg)
        scroll.removeAllViews()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(24))
        }
        scroll.addView(col)

        // ---------- Tema ----------
        col.addView(text(getString(R.string.theme_pick), 13f, t.muted))
        YfTheme.ALL.chunked(2).forEach { pair ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEachIndexed { i, th ->
                val sel = th.id == t.id
                val card = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), dp(10), dp(12), dp(10))
                    background = rounded(th.bg, if (sel) t.accent else th.border, 14, if (sel) 2 else 1)
                    setOnClickListener { choose(th.id) }
                }
                card.addView(text((if (sel) "✓ " else "") + th.name, 14f, th.text, true))
                card.addView(View(this).apply { background = rounded(th.accent, null, 4) },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8)).apply { topMargin = dp(6); bottomMargin = dp(4) })
                card.addView(text(th.desc, 11.5f, th.muted))
                row.addView(card, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (i == 0) marginEnd = dp(5) else marginStart = dp(5)
                })
            }
            if (pair.size == 1) row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            col.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(10) })
        }

        // ---------- Bingkai menyala ----------
        col.addView(text(getString(R.string.glow_title), 13f, t.muted), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(22) })
        val glow = YfTheme.glowMode(this)
        val glowRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf(YfTheme.GLOW_BODY to R.string.glow_body, YfTheme.GLOW_RING to R.string.glow_ring, YfTheme.GLOW_OFF to R.string.glow_off)
            .forEachIndexed { i, (mode, label) ->
                val on = mode == glow
                val b = text(getString(label), 13f, if (on) t.onAccent else t.text, on).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(6), dp(11), dp(6), dp(11))
                    background = if (on) rounded(t.accent, null, 12) else rounded(t.surface, t.border, 12)
                    setOnClickListener {
                        YfTheme.saveGlow(this@ThemeActivity, mode)
                        notifyService()
                        build()
                    }
                }
                glowRow.addView(b, LinearLayout.LayoutParams(0, -2, 1f).apply {
                    if (i > 0) marginStart = dp(8)
                })
            }
        col.addView(glowRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        col.addView(text(getString(R.string.glow_hint), 11.5f, t.muted), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6) })

        // ---------- Ikon aplikasi ----------
        col.addView(text(getString(R.string.icon_title), 13f, t.muted), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(22) })
        val iconRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = rounded(t.surface, t.border, 14)
        }
        val curIcon = currentIconTheme(this)
        iconRow.addView(ImageView(this).apply {
            setImageResource(iconRes(curIcon))
        }, LinearLayout.LayoutParams(dp(52), dp(52)))
        val iconText = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        iconText.addView(text(getString(R.string.icon_now_fmt, YfTheme.byId(curIcon).name), 14f, t.text, true))
        iconText.addView(text(getString(if (curIcon == t.id) R.string.icon_same else R.string.icon_differs), 11.5f, t.muted))
        iconRow.addView(iconText, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
        col.addView(iconRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        if (curIcon != t.id) {
            col.addView(text(getString(R.string.icon_match_btn, t.name), 14f, t.onAccent, true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(13), dp(8), dp(13))
                background = rounded(t.accent, null, 14)
                setOnClickListener { confirmIcon(t) }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }

        // ---------- Room berdua ----------
        col.addView(text(getString(R.string.twin_title), 13f, t.muted), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(22) })
        col.addView(text(getString(R.string.twin_desc), 12.5f, t.text).apply {
            setPadding(dp(12), dp(12), dp(12), dp(12))
            background = rounded(t.surface, t.border, 14)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    }

    private fun choose(id: String) {
        YfTheme.save(this, id)
        RoomClient.setTheme(this, id) {}
        notifyService()
        build()
    }

    private fun notifyService() {
        if (FloatingPetService.isRunning) {
            startService(Intent(this, FloatingPetService::class.java).setAction(FloatingPetService.ACTION_THEME_CHANGED))
        }
    }

    private fun confirmIcon(t: YfTheme.T) {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.icon_match_btn, t.name))
            .setMessage(R.string.icon_warn)
            .setPositiveButton(R.string.icon_change) { _, _ ->
                setIcon(this, t.id)
                Toast.makeText(this, getString(R.string.icon_changed_fmt, t.name), Toast.LENGTH_LONG).show()
                build()
            }
            .setNegativeButton(R.string.icon_cancel, null)
            .show()
    }

    companion object {
        private val ALIAS = mapOf(
            "cyber" to "MainActivity", "green" to "LauncherGreen", "pink" to "LauncherPink",
            "purple" to "LauncherPurple", "gold" to "LauncherGold", "blue" to "LauncherBlue",
            "white" to "LauncherWhite", "dark" to "LauncherDark"
        )

        private fun cn(ctx: Context, alias: String) = ComponentName(ctx, "com.example.floatingpet.$alias")

        fun iconRes(id: String): Int = when (id) {
            "green" -> R.mipmap.ic_launcher_green
            "pink" -> R.mipmap.ic_launcher_pink
            "purple" -> R.mipmap.ic_launcher_purple
            "gold" -> R.mipmap.ic_launcher_gold
            "blue" -> R.mipmap.ic_launcher_blue
            "white" -> R.mipmap.ic_launcher_white
            "dark" -> R.mipmap.ic_launcher_dark
            else -> R.mipmap.ic_launcher_cyber
        }

        /** Tema ikon yang sedang aktif di peluncur. */
        fun currentIconTheme(ctx: Context): String {
            val pm = ctx.packageManager
            ALIAS.forEach { (theme, alias) ->
                val st = pm.getComponentEnabledSetting(cn(ctx, alias))
                val enabled = st == PackageManager.COMPONENT_ENABLED_STATE_ENABLED ||
                    (st == PackageManager.COMPONENT_ENABLED_STATE_DEFAULT && theme == "cyber")
                if (enabled) return theme
            }
            return "cyber"
        }

        /** Aktifkan ikon tema [id] dulu, baru matikan yang lain (supaya selalu ada satu ikon). */
        fun setIcon(ctx: Context, id: String) {
            val pm = ctx.packageManager
            val target = ALIAS[id] ?: return
            pm.setComponentEnabledSetting(cn(ctx, target), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
            ALIAS.values.filter { it != target }.forEach {
                pm.setComponentEnabledSetting(cn(ctx, it), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
            }
        }
    }
}
