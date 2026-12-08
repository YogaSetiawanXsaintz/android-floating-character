package com.example.floatingpet

import android.app.DatePickerDialog
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputFilter
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.util.Calendar
import kotlin.math.roundToInt

/**
 * Hari-hari kita: lama bersama + momen spesial (dibagi berdua lewat room, atau hanya di HP ini).
 */
class MomentsActivity : AppCompatActivity() {

    private lateinit var t: YfTheme.T
    private lateinit var col: LinearLayout
    private var data: Moments.Data? = null
    private var rooms = listOf<Pair<String, String>>() // id, nama (room berisi >= 2 orang)
    private var status = ""

    // isian form
    private var newIcon = "🎂"
    private var newDay: String? = null
    private var draftName = ""
    private var draftYearly = true
    private var formError = ""

    private fun dp(v: Number) = (v.toFloat() * resources.displayMetrics.density).roundToInt()
    private fun round(fill: Int, radius: Int, stroke: Int? = null, sw: Int = 1) = GradientDrawable().apply {
        setColor(fill); cornerRadius = dp(radius).toFloat(); if (stroke != null) setStroke(dp(sw), stroke)
    }
    private fun tv(s: CharSequence, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s; textSize = size; setTextColor(color); if (bold) setTypeface(typeface, Typeface.BOLD)
    }
    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(12), dp(14), dp(12))
        background = round(t.surface, 16, t.border)
    }
    private fun LinearLayout.addTop(v: View, top: Int = 10) =
        addView(v, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) })
    private fun chip(text: String, on: Boolean, click: () -> Unit) = tv(text, 13f, if (on) t.onAccent else t.text, on).apply {
        setPadding(dp(12), dp(7), dp(12), dp(7))
        background = if (on) round(t.accent, 16) else round(t.surface2, 16, t.border)
        setOnClickListener { click() }
    }
    private fun button(text: String, primary: Boolean = true, click: () -> Unit) =
        tv(text, 14f, if (primary) t.onAccent else t.text, true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(11), dp(10), dp(11))
            background = if (primary) round(t.accent, 12) else round(t.surface2, 12, t.accent)
            setOnClickListener { click() }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        supportActionBar?.title = getString(R.string.menu_moments)
        t = YfTheme.current(this)
        val scroll = ScrollView(this).apply { setBackgroundColor(t.bg); setTag(R.id.yf_theme_skip, true) }
        col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(28)) }
        scroll.addView(col)
        setContentView(scroll)
        data = Moments.cached(this)
        render()
        RoomClient.list(this) { json ->
            val arr = json?.optJSONArray("rooms")
            if (arr != null) {
                rooms = (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    if (o.optInt("members") >= 2) o.optString("id") to o.optString("name") else null
                }
                // Pertama kali: otomatis pakai room berdua pertama
                if (Moments.roomId(this).isEmpty() && !getSharedPreferences(FloatingPetService.PREFS_NAME, MODE_PRIVATE)
                        .contains(Moments.KEY_ROOM) && rooms.isNotEmpty()) Moments.setRoom(this, rooms[0].first)
            }
            reload()
        }
    }

    private fun reload() {
        status = getString(R.string.mom_loading)
        render()
        Moments.load(this) { d, err ->
            status = when (err) {
                null -> ""
                "network" -> getString(R.string.mom_err_net)
                "not_member", "room_gone" -> { Moments.setRoom(this, ""); getString(R.string.mom_local_note) }
                else -> err
            }
            if (d != null) data = d
            render()
        }
    }

    private fun render() {
        col.removeAllViews()
        val d = data ?: Moments.Data(null, emptyList())
        val room = Moments.roomId(this)

        // ---------- Simpan di ----------
        col.addView(tv(getString(R.string.mom_save_in), 12.5f, t.muted))
        val chips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        rooms.forEach { (id, name) ->
            chips.addView(chip("💞 $name", id == room) { Moments.setRoom(this, id); reload() },
                LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })
        }
        chips.addView(chip(getString(R.string.mom_only_here), room.isEmpty()) { Moments.setRoom(this, ""); reload() })
        col.addTop(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(chips) }, 6)
        col.addView(tv(if (status.isNotEmpty()) status else getString(if (room.isEmpty()) R.string.mom_local_note else R.string.mom_shared_note),
            11.5f, t.muted).apply { setPadding(0, dp(4), 0, 0) })

        // ---------- Lama bersama ----------
        val c1 = card().apply { gravity = Gravity.CENTER_HORIZONTAL }
        val tg = Moments.together(d.since)
        if (tg != null) {
            c1.addView(tv(getString(R.string.mom_together), 13f, t.muted))
            c1.addView(tv(tg[0].toString(), 40f, t.accent, true).apply { if (t.neon) setShadowLayer(dp(10).toFloat(), 0f, 0f, t.accent) })
            c1.addView(tv(getString(R.string.mom_days_since_fmt, Moments.pretty(Moments.parseDay(d.since!!)!!)), 13f, t.muted))
            c1.addView(tv(getString(R.string.mom_ymd_fmt, tg[1], tg[2], tg[3]), 11.5f, t.muted).apply { setPadding(0, dp(2), 0, 0) })
        }
        c1.addTop(button(getString(if (tg == null) R.string.mom_set_since else R.string.mom_change_since), tg == null) { pickSince(d) })
        col.addTop(c1, 12)

        // ---------- Momen berikutnya ----------
        val c2 = card()
        c2.addView(tv(getString(R.string.mom_next), 15f, t.text, true))
        val ups = Moments.upcoming(d)
        if (ups.isEmpty()) c2.addTop(tv(getString(R.string.mom_empty), 13f, t.muted), 6)
        ups.forEach { u ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, dp(8), 0, dp(8)) }
            row.addView(tv(u.m.icon, 20f, t.text))
            val mid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            mid.addView(tv(u.m.name, 14f, t.text))
            mid.addView(tv(Moments.pretty(u.date) + if (u.m.yearly) " · " + getString(R.string.mom_yearly) else "", 11.5f, t.muted))
            row.addView(mid, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) })
            row.addView(tv(if (u.daysLeft == 0) getString(R.string.mom_today) else getString(R.string.mom_left_fmt, u.daysLeft),
                14f, if (t.light) t.accent else 0xFFFF4FD8.toInt(), true))
            if (!u.m.auto) row.addView(tv("✕", 15f, t.muted).apply {
                setPadding(dp(12), dp(4), dp(2), dp(4))
                setOnClickListener { confirmDelete(u.m) }
            })
            c2.addView(row)
        }
        col.addTop(c2, 12)

        // ---------- Tambah momen ----------
        val c3 = card()
        c3.addView(tv(getString(R.string.mom_add), 15f, t.text, true))
        val icons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        listOf("🎂", "💍", "✈️", "🎓", "🌙", "🎁", "💗").forEach { ic ->
            icons.addView(tv(ic, 20f, t.text).apply {
                gravity = Gravity.CENTER
                setPadding(dp(8), dp(4), dp(8), dp(4))
                background = if (ic == newIcon) round(t.accent and 0x55FFFFFF, 10, t.accent) else null
                setOnClickListener { newIcon = ic; render() }
            })
        }
        c3.addTop(HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false; addView(icons) }, 6)
        val name = EditText(this).apply {
            setText(draftName); hint = getString(R.string.mom_name_hint)
            setHintTextColor(t.muted); setTextColor(t.text); textSize = 14f
            filters = arrayOf(InputFilter.LengthFilter(40)); isSingleLine = true
            background = round(t.bg, 10, t.border); setPadding(dp(10), dp(9), dp(10), dp(9))
            addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(s: android.text.Editable?) { draftName = s?.toString().orEmpty(); formError = "" }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        c3.addTop(name, 8)
        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row2.addView(button(newDay?.let { Moments.pretty(Moments.parseDay(it)!!) } ?: getString(R.string.mom_pick_date), false) {
            pickDay(newDay) { newDay = it; formError = ""; render() }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        row2.addView(CheckBox(this).apply {
            text = getString(R.string.mom_yearly); setTextColor(t.text); isChecked = draftYearly
            buttonTintList = android.content.res.ColorStateList.valueOf(t.accent)
            setOnCheckedChangeListener { _, on -> draftYearly = on }
        }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        c3.addTop(row2, 8)
        if (formError.isNotEmpty()) c3.addTop(tv(formError, 12.5f, 0xFFFF6B8A.toInt()), 6)
        c3.addTop(button(getString(R.string.mom_save)) { save() }, 8)
        col.addTop(c3, 12)
    }

    private fun pickDay(current: String?, maxToday: Boolean = false, cb: (String) -> Unit) {
        val c = current?.let { Moments.parseDay(it) } ?: Calendar.getInstance()
        DatePickerDialog(this, { _, y, m, d ->
            cb(String.format("%04d-%02d-%02d", y, m + 1, d))
        }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH)).apply {
            if (maxToday) datePicker.maxDate = System.currentTimeMillis()
        }.show()
    }

    private fun pickSince(d: Moments.Data) {
        pickDay(d.since, maxToday = true) { day ->
            val room = Moments.roomId(this)
            val nd = d.copy(since = day)
            if (room.isEmpty()) { Moments.saveLocal(this, nd); data = nd; render(); return@pickDay }
            RoomClient.momentsSetSince(this, room, day) { json ->
                if (json != null && json.optBoolean("ok")) { data = nd; Moments.saveCache(this, nd); render() }
                else { status = getString(R.string.mom_err_net); render() }
            }
        }
    }

    private fun save() {
        val nm = draftName.trim()
        val day = newDay
        formError = when {
            nm.isEmpty() -> getString(R.string.mom_err_name)
            day == null -> getString(R.string.mom_err_date)
            !draftYearly && Moments.parseDay(day)!!.before(Moments.today()) -> getString(R.string.mom_err_past)
            else -> ""
        }
        if (formError.isNotEmpty() || day == null) { render(); return }
        val d = data ?: Moments.Data(null, emptyList())
        val room = Moments.roomId(this)
        fun done(id: Long) {
            val nd = d.copy(moments = d.moments + Moments.M(id, newIcon, nm, day, draftYearly))
            data = nd
            if (room.isEmpty()) Moments.saveLocal(this, nd) else Moments.saveCache(this, nd)
            draftName = ""; newDay = null
            render()
        }
        if (room.isEmpty()) { done(System.currentTimeMillis()); return }
        RoomClient.momentsAdd(this, room, newIcon, nm, day, draftYearly) { json ->
            when {
                json != null && json.optBoolean("ok") -> done(json.optLong("id"))
                json?.optString("error") == "limit" -> { formError = getString(R.string.mom_err_limit); render() }
                else -> { formError = getString(R.string.mom_err_net); render() }
            }
        }
    }

    private fun confirmDelete(m: Moments.M) {
        AlertDialog.Builder(this)
            .setMessage(getString(R.string.mom_delete_q, m.name))
            .setPositiveButton(R.string.mom_delete) { _, _ ->
                val d = data ?: return@setPositiveButton
                val nd = d.copy(moments = d.moments.filterNot { it.id == m.id && it.name == m.name })
                val room = Moments.roomId(this)
                if (room.isEmpty()) { Moments.saveLocal(this, nd); data = nd; render(); return@setPositiveButton }
                RoomClient.momentsDelete(this, room, m.id) { json ->
                    if (json != null && json.optBoolean("ok")) { data = nd; Moments.saveCache(this, nd); render() }
                    else { status = getString(R.string.mom_err_net); render() }
                }
            }
            .setNegativeButton(R.string.mom_cancel, null)
            .show()
    }
}
