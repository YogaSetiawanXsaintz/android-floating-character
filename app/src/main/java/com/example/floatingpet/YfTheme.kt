package com.example.floatingpet

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * Tema warna aplikasi (Cyber Blue, Neon Green, Neon Pink, Neon Purple, Royal Gold,
 * Ocean Blue, Clean White, Midnight Dark).
 *
 * Layout aplikasi memakai palet gelap tetap (#0D1117, #161B22, #00E5FF, ...). Mesin ini
 * menelusuri semua view dan mengganti warna palet itu dengan warna tema, jadi semua halaman
 * (juga karakter melayang, room, papan) ikut berganti tanpa menulis ulang tiap layout.
 * Warna asli tiap view disimpan, jadi tema bisa diganti berulang kali.
 */
object YfTheme {
    const val KEY_THEME = "theme_id"
    const val KEY_GLOW = "glow_mode"
    const val GLOW_BODY = "body"
    const val GLOW_RING = "ring"
    const val GLOW_OFF = "off"

    class T(
        val id: String, val name: String, val desc: String,
        val bg: Int, val surface: Int, val surface2: Int, val border: Int,
        val text: Int, val muted: Int, val accent: Int, val onAccent: Int, val ok: Int,
        val neon: Boolean, val light: Boolean
    ) {
        fun hex(c: Int) = String.format("#%06X", 0xFFFFFF and c)
    }

    private fun c(s: String) = Color.parseColor(s)

    val ALL = listOf(
        T("cyber", "Cyber Blue", "Biru neon + ungu, menyala", c("#060A1A"), c("#0D1530"), c("#13204A"), c("#1E3A6E"),
            c("#E8F1FF"), c("#7F93B8"), c("#00E5FF"), c("#00222A"), c("#39FF88"), true, false),
        T("green", "Neon Green", "Hijau neon ala hacker", c("#050F09"), c("#0B1D13"), c("#11281B"), c("#1D4A31"),
            c("#E6FFF0"), c("#7FA893"), c("#39FF88"), c("#00240F"), c("#39FF88"), true, false),
        T("pink", "Neon Pink", "Merah muda menyala", c("#12050E"), c("#220C1B"), c("#2E1126"), c("#5A1E49"),
            c("#FFE8F7"), c("#B585A6"), c("#FF4FD8"), c("#FFFFFF"), c("#7CFFB2"), true, false),
        T("purple", "Neon Purple", "Ungu neon misterius", c("#0B0618"), c("#170F2E"), c("#1E1540"), c("#3E2A78"),
            c("#F1EAFF"), c("#9A8CC2"), c("#B266FF"), c("#FFFFFF"), c("#7CFFB2"), true, false),
        T("gold", "Royal Gold", "Emas mewah di latar hitam", c("#0F0C05"), c("#1E180A"), c("#2A2210"), c("#5A4515"),
            c("#FFF6DC"), c("#B3A16E"), c("#FFC83D"), c("#2A1E00"), c("#9BE15D"), true, false),
        T("blue", "Ocean Blue", "Biru laut, kalem", c("#071224"), c("#0E2140"), c("#14305A"), c("#22487F"),
            c("#E8F2FF"), c("#85A2C9"), c("#3D9BFF"), c("#FFFFFF"), c("#5BE3A0"), false, false),
        T("white", "Clean White", "Terang bersih (mode siang)", c("#F3F6FB"), c("#FFFFFF"), c("#EEF2F8"), c("#DCE3EE"),
            c("#111827"), c("#6B7280"), c("#0A84FF"), c("#FFFFFF"), c("#16A34A"), false, true),
        T("dark", "Midnight Dark", "Gelap polos tanpa cahaya", c("#0D1117"), c("#161B22"), c("#1F2630"), c("#30363D"),
            c("#E6EDF3"), c("#8B949E"), c("#C9D1D9"), c("#0D1117"), c("#7EE787"), false, false)
    )

    fun byId(id: String?): T = ALL.firstOrNull { it.id == id } ?: ALL[0]

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(FloatingPetService.PREFS_NAME, Context.MODE_PRIVATE)

    fun current(ctx: Context): T = byId(prefs(ctx).getString(KEY_THEME, "cyber"))
    fun glowMode(ctx: Context): String = prefs(ctx).getString(KEY_GLOW, GLOW_BODY) ?: GLOW_BODY

    fun save(ctx: Context, id: String) = prefs(ctx).edit().putString(KEY_THEME, id).apply()
    fun saveGlow(ctx: Context, mode: String) = prefs(ctx).edit().putString(KEY_GLOW, mode).apply()

    // ---------------- Pemetaan palet lama -> peran warna ----------------

    private enum class Role { BG, SURFACE, SURFACE2, BORDER, TEXT, MUTED, ACCENT, ON_ACCENT, OK }

    private val bgRoles = mapOf(
        0x0D1117 to Role.BG, 0x10131B to Role.BG,
        0x161B22 to Role.SURFACE,
        0x1F2630 to Role.SURFACE2, 0x21262D to Role.SURFACE2, 0x232C37 to Role.SURFACE2, 0x191F2B to Role.SURFACE2,
        0x30363D to Role.BORDER, 0x484F58 to Role.BORDER,
        0x00E5FF to Role.ACCENT
    )
    private val textRoles = mapOf(
        0xFFFFFF to Role.TEXT, 0xE6EDF3 to Role.TEXT, 0xC9D1D9 to Role.TEXT, 0xB8C1D1 to Role.TEXT,
        0x8B949E to Role.MUTED, 0x6E7681 to Role.MUTED, 0x59636E to Role.MUTED, 0x484F58 to Role.MUTED,
        0x00E5FF to Role.ACCENT, 0x4FC3F7 to Role.ACCENT,
        0x0D1117 to Role.ON_ACCENT,
        0x39FF88 to Role.OK, 0x00E676 to Role.OK
    )

    private fun T.of(r: Role): Int = when (r) {
        Role.BG -> bg; Role.SURFACE -> surface; Role.SURFACE2 -> surface2; Role.BORDER -> border
        Role.TEXT -> text; Role.MUTED -> muted; Role.ACCENT -> accent; Role.ON_ACCENT -> onAccent; Role.OK -> ok
    }

    /** Ganti warna palet lama dengan warna tema, alpha (transparansi) asli dipertahankan. */
    private fun mapColor(color: Int, roles: Map<Int, Role>, t: T): Int? {
        val role = roles[color and 0xFFFFFF] ?: return null
        return (color and 0xFF000000.toInt()) or (t.of(role) and 0xFFFFFF)
    }

    private fun roleOfBg(color: Int): Role? = bgRoles[color and 0xFFFFFF]

    private class State {
        var theme: String? = null
        var origText: ColorStateList? = null
        var appliedText = 0
        var origHint: ColorStateList? = null
        var appliedHint = 0
        var origBg: Drawable? = null
        var appliedBg: Drawable? = null
        var origTint: ColorStateList? = null
        var appliedTint: ColorStateList? = null
        var bgRole: Role? = null
    }

    /** Warnai satu pohon view (halaman, jendela melayang, room, papan) dengan tema aktif. */
    fun applyTree(root: View?, ctx: Context? = null) {
        root ?: return
        val t = current(ctx ?: root.context)
        walk(root, t, root.resources.displayMetrics.density)
    }

    private fun walk(v: View, t: T, density: Float) {
        if (v.getTag(R.id.yf_theme_skip) == true) return
        applyView(v, t, density)
        if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i), t, density)
    }

    private fun applyView(v: View, t: T, density: Float) {
        val st = (v.getTag(R.id.yf_theme_state) as? State) ?: State().also { v.setTag(R.id.yf_theme_state, it) }
        val fresh = st.theme == null

        // ---- Latar ----
        val bg = v.background
        if (fresh || bg !== st.appliedBg) {
            st.origBg = bg
            st.bgRole = null
        }
        val newBg = st.origBg?.let { mapBackground(it, t, density, st) }
        val target = newBg ?: st.origBg
        if (target !== v.background) {
            val l = v.paddingLeft; val tp = v.paddingTop; val r = v.paddingRight; val b = v.paddingBottom
            v.background = target
            v.setPadding(l, tp, r, b)
        }
        st.appliedBg = v.background

        // ---- Warna tombol (backgroundTint) ----
        val tint = v.backgroundTintList
        if (fresh || tint !== st.appliedTint) st.origTint = tint
        val coloredButton = st.origTint != null && mapColor(st.origTint!!.defaultColor, bgRoles, t) == null
        st.origTint?.let { o ->
            val m = mapColor(o.defaultColor, bgRoles, t)
            if (m != null) {
                v.backgroundTintList = ColorStateList.valueOf(m)
                if (roleOfBg(o.defaultColor) == Role.ACCENT) st.bgRole = Role.ACCENT
            }
        }
        st.appliedTint = v.backgroundTintList

        // ---- Teks ----
        if (v is TextView) {
            if (fresh || v.currentTextColor != st.appliedText) st.origText = v.textColors
            val o = st.origText
            if (o != null && !coloredButton) {
                val m = if (st.bgRole == Role.ACCENT && textRoles[o.defaultColor and 0xFFFFFF] != null) t.onAccent
                else mapColor(o.defaultColor, textRoles, t)
                if (m != null && m != v.currentTextColor) v.setTextColor(m)
            }
            st.appliedText = v.currentTextColor
            if (v is EditText) {
                val hint = v.hintTextColors
                if (fresh || v.currentHintTextColor != st.appliedHint) st.origHint = hint
                st.origHint?.let { h -> mapColor(h.defaultColor, textRoles, t)?.let { v.setHintTextColor(it) } }
                if (st.origHint == null || mapColor(st.origHint!!.defaultColor, textRoles, t) == null) v.setHintTextColor(t.muted)
                st.appliedHint = v.currentHintTextColor
            }
        }
        if (v is SwitchCompat && st.theme != t.id) {
            v.trackTintList = ColorStateList(
                arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                intArrayOf(t.accent, t.border)
            )
        }
        st.theme = t.id
    }

    private fun mapBackground(d: Drawable, t: T, density: Float, st: State): Drawable? = when (d) {
        is ColorDrawable -> mapColor(d.color, bgRoles, t)?.let { st.bgRole = roleOfBg(d.color); ColorDrawable(it) }
        is GradientDrawable -> remapShape(d, t, density, false)?.also { st.bgRole = roleOfBg(d.color?.defaultColor ?: 0) }
        is StateListDrawable -> {
            val cur = d.current
            if (cur is GradientDrawable) {
                val normal = remapShape(cur, t, density, false)
                val pressed = remapShape(cur, t, density, true)
                if (normal != null && pressed != null) {
                    st.bgRole = roleOfBg(cur.color?.defaultColor ?: 0)
                    StateListDrawable().apply {
                        addState(intArrayOf(android.R.attr.state_pressed), pressed)
                        addState(intArrayOf(), normal)
                    }
                } else null
            } else null
        }
        else -> null
    }

    private fun remapShape(g: GradientDrawable, t: T, density: Float, pressed: Boolean): GradientDrawable? {
        val solid = g.color?.defaultColor ?: return null
        val mapped = mapColor(solid, bgRoles, t) ?: return null
        val role = roleOfBg(solid)
        return GradientDrawable().apply {
            shape = g.shape
            val radii = try { g.cornerRadii } catch (e: Exception) { null }
            if (radii != null) cornerRadii = radii else cornerRadius = g.cornerRadius
            if (pressed && role != Role.ACCENT) {
                setColor((mapped and 0xFF000000.toInt()) or (t.surface2 and 0xFFFFFF))
                setStroke((1.5f * density).toInt(), t.accent)
            } else {
                setColor(mapped)
                if (role == Role.SURFACE || role == Role.SURFACE2 || role == Role.BG) {
                    // Tema neon: garis tepi menyala tipis; tema lain: garis tepi kalem
                    setStroke(density.toInt().coerceAtLeast(1), if (t.neon) (t.accent and 0xFFFFFF) or 0x66000000 else t.border)
                }
            }
        }
    }

    /** Warna status bar & bar navigasi mengikuti tema. */
    fun applyWindow(a: Activity) {
        val t = current(a)
        a.window.statusBarColor = t.bg
        a.window.navigationBarColor = t.bg
        WindowInsetsControllerCompat(a.window, a.window.decorView).apply {
            isAppearanceLightStatusBars = t.light
            isAppearanceLightNavigationBars = t.light
        }
        (a as? androidx.appcompat.app.AppCompatActivity)?.supportActionBar?.let { bar ->
            bar.setBackgroundDrawable(ColorDrawable(t.surface))
            val title = (bar.title ?: a.title)?.toString().orEmpty()
            bar.title = android.text.SpannableString(title).apply {
                setSpan(android.text.style.ForegroundColorSpan(t.text), 0, length, 0)
            }
        }
    }

    // ---------------- Pasang otomatis ke semua halaman ----------------

    /** Warnai sekarang, lalu warnai juga isi yang muncul belakangan (daftar, pesan, tombol baru). */
    fun attachLive(root: View) {
        applyTree(root)
        if (root.getTag(R.id.yf_theme_listener) != null) return
        var queued = false
        val listener = android.view.ViewTreeObserver.OnGlobalLayoutListener {
            if (!queued) {
                queued = true
                root.post { queued = false; applyTree(root) }
            }
        }
        root.viewTreeObserver.addOnGlobalLayoutListener(listener)
        root.setTag(R.id.yf_theme_listener, listener)
    }

    fun install(app: Application) {
        app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityResumed(a: Activity) {
                applyWindow(a)
                attachLive(a.window.decorView)
            }
            override fun onActivityPaused(a: Activity) {}
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }
}

/** Application: memasang tema ke semua halaman. */
class YfApp : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashLog.install(this)
        YfTheme.install(this)
    }
}
