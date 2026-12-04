package com.example.floatingpet

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import com.bumptech.glide.Glide
import com.bumptech.glide.signature.ObjectKey
import java.io.File

/**
 * Halaman "Efek & Interaksi" (model ubin + panel):
 * 4 ubin -> panel naik dari bawah:
 *   1. Warna      : warna gelembung & warna teks
 *   2. Teks       : teks saat di-tap (acak, dipisah koma) & teks saat tidur
 *   3. Gerak      : ukuran karakter & bergerak sendiri
 *   4. Pengingat  : daftar pengingat dari kucing
 *   5. Kepribadian: nama teman, panggilan untuk pengguna & sifat AI
 *   6. Sentuhan   : getar & suara saat karakter disentuh
 * Di bagian atas ada contoh karakter + gelembung yang langsung berubah.
 */
class EffectsActivity : AppCompatActivity() {

    private val prefs by lazy {
        getSharedPreferences(FloatingPetService.PREFS_NAME, MODE_PRIVATE)
    }

    private lateinit var previewBubble: TextView
    private lateinit var previewPet: ImageView
    private lateinit var sheet: View
    private lateinit var sheetDim: View
    private lateinit var sheetTitle: TextView
    private lateinit var panels: List<View>
    private lateinit var rowBubbleColors: LinearLayout
    private lateinit var rowTextColors: LinearLayout
    private lateinit var etTapTexts: EditText
    private lateinit var etSleepText: EditText
    private lateinit var tvSizeLabel: TextView
    private lateinit var sbSize: SeekBar
    private lateinit var tvReminderCount: TextView
    private lateinit var reminderList: LinearLayout
    private lateinit var tvReminderEmpty: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_effects)
        title = getString(R.string.effects_title)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        previewBubble = findViewById(R.id.tv_preview_bubble)
        previewPet = findViewById(R.id.img_effect_pet)
        sheet = findViewById(R.id.sheet)
        sheetDim = findViewById(R.id.sheet_dim)
        sheetTitle = findViewById(R.id.sheet_title)
        panels = listOf(
            findViewById(R.id.panel_colors), findViewById(R.id.panel_texts),
            findViewById(R.id.panel_motion), findViewById(R.id.panel_reminders),
            findViewById(R.id.panel_persona), findViewById(R.id.panel_touch)
        )
        rowBubbleColors = findViewById(R.id.row_bubble_colors)
        rowTextColors = findViewById(R.id.row_text_colors)
        etTapTexts = findViewById(R.id.et_tap_texts)
        etSleepText = findViewById(R.id.et_sleep_text)
        tvSizeLabel = findViewById(R.id.tv_size_label)
        sbSize = findViewById(R.id.sb_size)
        tvReminderCount = findViewById(R.id.tv_tile_reminder_sub)
        reminderList = findViewById(R.id.reminder_list)
        tvReminderEmpty = findViewById(R.id.tv_reminder_empty)

        // Ubin -> buka panel
        val titles = listOf(
            R.string.tile_colors, R.string.tile_texts, R.string.tile_motion,
            R.string.tile_reminders, R.string.tile_persona, R.string.tile_touch
        )
        listOf(
            R.id.tile_colors, R.id.tile_texts, R.id.tile_motion,
            R.id.tile_reminders, R.id.tile_persona, R.id.tile_touch
        )
            .forEachIndexed { index, id ->
                findViewById<View>(id).setOnClickListener { openSheet(index, getString(titles[index])) }
            }
        findViewById<View>(R.id.sheet_close).setOnClickListener { closeSheet() }
        sheetDim.setOnClickListener { closeSheet() }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (sheet.visibility == View.VISIBLE) closeSheet() else finish()
            }
        })

        // Contoh karakter: ketuk untuk melihat teks tap acak
        loadPreviewPet()
        previewPet.setOnClickListener { previewTap() }
        refreshPreviewBubble(FloatingPetService.randomTapText(this))

        setupColors()
        setupTexts()
        setupMotion()
        setupPersona()
        setupTouch()
        findViewById<Button>(R.id.btn_add_reminder).setOnClickListener { openReminderEditor(null) }
        renderReminders()
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    // =====================================================================
    // Panel bawah (bottom sheet sederhana)
    // =====================================================================

    private fun openSheet(index: Int, title: String) {
        sheetTitle.text = title
        panels.forEachIndexed { i, panel -> panel.visibility = if (i == index) View.VISIBLE else View.GONE }
        sheetDim.alpha = 0f
        sheetDim.visibility = View.VISIBLE
        sheetDim.animate().alpha(1f).setDuration(200).start()
        sheet.visibility = View.VISIBLE
        sheet.post {
            sheet.translationY = sheet.height.toFloat()
            sheet.animate().translationY(0f).setDuration(250).start()
        }
    }

    private fun closeSheet() {
        hideKeyboard()
        sheetDim.animate().alpha(0f).setDuration(200).withEndAction { sheetDim.visibility = View.GONE }.start()
        sheet.animate().translationY(sheet.height.toFloat()).setDuration(220)
            .withEndAction { sheet.visibility = View.GONE }.start()
    }

    private fun hideKeyboard() {
        currentFocus?.let {
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
                .hideSoftInputFromWindow(it.windowToken, 0)
            it.clearFocus()
        }
    }

    // =====================================================================
    // Contoh karakter & gelembung
    // =====================================================================

    private fun loadPreviewPet() {
        val customPath = prefs.getString(FloatingPetService.KEY_CUSTOM_PET_PATH, null)
        if (customPath != null && File(customPath).exists()) {
            val file = File(customPath)
            Glide.with(this).load(file).signature(ObjectKey(file.lastModified())).into(previewPet)
        } else {
            Glide.with(this).load(R.drawable.pet).into(previewPet)
        }
    }

    private fun refreshPreviewBubble(text: String) {
        previewBubble.text = text
        FloatingPetService.applyBubbleStyle(this, previewBubble)
    }

    private fun previewTap() {
        refreshPreviewBubble(FloatingPetService.randomTapText(this))
        previewPet.animate().scaleX(1.15f).scaleY(1.15f).setDuration(120).withEndAction {
            previewPet.animate().scaleX(1f).scaleY(1f).setDuration(120).start()
        }.start()
    }

    // =====================================================================
    // 1. Warna gelembung & teks
    // =====================================================================

    private fun setupColors() {
        buildSwatches(rowBubbleColors, BUBBLE_COLORS, FloatingPetService.KEY_BUBBLE_COLOR)
        buildSwatches(rowTextColors, TEXT_COLORS, FloatingPetService.KEY_TEXT_COLOR)
    }

    /** Lingkaran warna; yang terpilih diberi cincin putih. Perubahan langsung tersimpan. */
    private fun buildSwatches(row: LinearLayout, colors: List<String>, prefKey: String) {
        row.removeAllViews()
        val dp = resources.displayMetrics.density
        val selected = if (prefs.contains(prefKey)) prefs.getInt(prefKey, 0) else null
        colors.forEach { hex ->
            val color = Color.parseColor(hex)
            val isSelected = selected == color
            val swatch = View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(color)
                    if (isSelected) setStroke((3 * dp).toInt(), Color.WHITE)
                    else setStroke((1 * dp).toInt(), Color.parseColor("#30363D"))
                }
                contentDescription = hex
                setOnClickListener {
                    prefs.edit().putInt(prefKey, color).apply()
                    buildSwatches(row, colors, prefKey)
                    refreshPreviewBubble(previewBubble.text.toString())
                }
            }
            row.addView(swatch, LinearLayout.LayoutParams((36 * dp).toInt(), (36 * dp).toInt()).apply {
                setMargins((5 * dp).toInt(), (6 * dp).toInt(), (5 * dp).toInt(), (6 * dp).toInt())
            })
        }
    }

    // =====================================================================
    // 2. Teks interaktif
    // =====================================================================

    private fun setupTexts() {
        etTapTexts.setText(FloatingPetService.tapTexts(this).joinToString(", "))
        etSleepText.setText(FloatingPetService.sleepText(this))
        findViewById<Button>(R.id.btn_save_texts).setOnClickListener {
            val tapRaw = etTapTexts.text.toString().trim()
            val sleep = etSleepText.text.toString().trim()
            prefs.edit()
                .putString(FloatingPetService.KEY_TAP_TEXTS, tapRaw)
                .putString(FloatingPetService.KEY_SLEEP_TEXT, sleep)
                .apply()
            etTapTexts.setText(FloatingPetService.tapTexts(this).joinToString(", "))
            etSleepText.setText(FloatingPetService.sleepText(this))
            hideKeyboard()
            refreshPreviewBubble(FloatingPetService.randomTapText(this))
            Toast.makeText(this, getString(R.string.texts_saved), Toast.LENGTH_SHORT).show()
        }
    }

    // =====================================================================
    // 3. Gerak & ukuran
    // =====================================================================

    private fun setupMotion() {
        val min = FloatingPetService.MIN_PET_SIZE
        val max = FloatingPetService.MAX_PET_SIZE
        val saved = prefs.getInt(FloatingPetService.KEY_PET_SIZE, FloatingPetService.DEFAULT_PET_SIZE)
        sbSize.max = max - min
        sbSize.progress = (saved - min).coerceIn(0, max - min)
        tvSizeLabel.text = getString(R.string.size_label_fmt, saved)

        sbSize.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val pct = (progress + min).coerceIn(min, max)
                tvSizeLabel.text = getString(R.string.size_label_fmt, pct)
                prefs.edit().putInt(FloatingPetService.KEY_PET_SIZE, pct).apply()
                // Langsung terapkan ke karakter yang sedang melayang
                if (fromUser && FloatingPetService.isRunning) {
                    startService(
                        Intent(this@EffectsActivity, FloatingPetService::class.java)
                            .setAction(FloatingPetService.ACTION_UPDATE_SIZE)
                    )
                }
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })

        // Gerak sendiri: langsung berlaku (service membaca setelan tiap kali akan bergerak)
        findViewById<SwitchCompat>(R.id.sw_auto_move).apply {
            isChecked = prefs.getBoolean(FloatingPetService.KEY_AUTO_MOVE, true)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean(FloatingPetService.KEY_AUTO_MOVE, checked).apply()
            }
        }
    }

    // =====================================================================
    // Pengingat dari kucing: daftar + tambah / ubah / hapus / aktif-nonaktif
    // =====================================================================

    /** Gambar ulang daftar pengingat: kartu berisi jam, teks, jadwal, suara + Edit / Hapus / saklar. */
    private fun renderReminders() {
        val reminders = ReminderStore.load(this)
        val active = reminders.count { it.enabled }
        tvReminderCount.text = getString(R.string.tile_reminders_sub_fmt, active)
        reminderList.removeAllViews()
        tvReminderEmpty.visibility = if (reminders.isEmpty()) View.VISIBLE else View.GONE
        val dp = resources.displayMetrics.density
        fun px(v: Int) = (v * dp).toInt()

        reminders.forEach { reminder ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_chat_input)
                setPadding(px(12), px(10), px(12), px(10))
                alpha = if (reminder.enabled) 1f else 0.6f
                // Ketuk kartu = edit
                setOnClickListener { openReminderEditor(reminder.id) }
            }

            // Baris atas: jam besar + saklar aktif/nonaktif
            val top = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            top.addView(TextView(this).apply {
                text = reminder.timeLabel()
                setTextColor(Color.WHITE)
                textSize = 20f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            top.addView(SwitchCompat(this).apply {
                isChecked = reminder.enabled
                setOnCheckedChangeListener { _, checked ->
                    val updated = reminder.copy(enabled = checked)
                    if (checked && updated.nextTrigger() == null) {
                        // Pengingat sekali yang tanggalnya sudah lewat: minta pilih tanggal baru
                        isChecked = false
                        Toast.makeText(this@EffectsActivity, R.string.rem_err_past_toggle, Toast.LENGTH_LONG).show()
                        openReminderEditor(reminder.id)
                        return@setOnCheckedChangeListener
                    }
                    ReminderStore.upsert(this@EffectsActivity, updated)
                    reminderList.post { renderReminders() }
                }
            })
            card.addView(top)

            card.addView(TextView(this).apply {
                text = reminder.text
                setTextColor(Color.WHITE)
                textSize = 15f
            })

            val soundLabel = when {
                !reminder.soundOn -> getString(R.string.rem_sound_off_label)
                reminder.soundPath != null -> "♪ " + (reminder.soundName ?: "suara")
                else -> getString(R.string.rem_sound_on_label)
            }
            card.addView(TextView(this).apply {
                text = getString(R.string.rem_card_meta_fmt, reminder.scheduleLabel(this@EffectsActivity), soundLabel)
                setTextColor(Color.parseColor("#8B949E"))
                textSize = 12f
                setPadding(0, px(2), 0, 0)
            })

            // Baris bawah: Edit & Hapus
            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                setPadding(0, px(8), 0, 0)
            }
            fun action(label: Int, danger: Boolean, onClick: () -> Unit) = TextView(this).apply {
                text = getString(label)
                textSize = 13f
                setTextColor(Color.WHITE)
                setBackgroundResource(if (danger) R.drawable.bg_small_btn_danger else R.drawable.bg_small_btn)
                setPadding(px(14), px(7), px(14), px(7))
                setOnClickListener { onClick() }
            }
            actions.addView(action(R.string.rem_edit, false) { openReminderEditor(reminder.id) })
            actions.addView(action(R.string.reminder_delete, true) { confirmDeleteReminder(reminder) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { marginStart = px(8) })
            card.addView(actions)

            reminderList.addView(card, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = px(8) })
        }
    }

    /** Buka halaman 3 langkah. id = null -> pengingat baru. */
    private fun openReminderEditor(id: Long?) {
        startActivity(Intent(this, ReminderEditActivity::class.java).apply {
            if (id != null) putExtra(ReminderEditActivity.EXTRA_ID, id)
        })
    }

    private fun confirmDeleteReminder(reminder: Reminder) {
        AlertDialog.Builder(this)
            .setTitle(R.string.rem_delete_title)
            .setMessage(getString(R.string.rem_delete_msg, reminder.text, reminder.scheduleLabel(this), reminder.timeLabel()))
            .setNegativeButton(R.string.reminder_cancel, null)
            .setPositiveButton(R.string.reminder_delete) { _, _ ->
                ReminderStore.delete(this, reminder.id)
                renderReminders()
                Toast.makeText(this, getString(R.string.reminder_deleted), Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    override fun onResume() {
        super.onResume()
        // Kembali dari halaman edit pengingat -> daftar diperbarui
        if (::reminderList.isInitialized) renderReminders()
    }

    // =====================================================================
    // 5. Kepribadian AI (nama, panggilan, sifat) -> dipakai sebagai persona Chat AI
    // =====================================================================

    private fun setupPersona() {
        val etName = findViewById<EditText>(R.id.et_ai_name)
        val etCall = findViewById<EditText>(R.id.et_ai_call)
        val etTraits = findViewById<EditText>(R.id.et_ai_traits)
        etName.setText(prefs.getString(FloatingPetService.KEY_AI_NAME, "").orEmpty())
        etCall.setText(prefs.getString(FloatingPetService.KEY_AI_CALL, "").orEmpty())
        etTraits.setText(FloatingPetService.aiTraits(this))

        findViewById<Button>(R.id.btn_save_persona).setOnClickListener {
            prefs.edit()
                .putString(FloatingPetService.KEY_AI_NAME, etName.text.toString().trim())
                .putString(FloatingPetService.KEY_AI_CALL, etCall.text.toString().trim())
                .putString(FloatingPetService.KEY_AI_TRAITS, etTraits.text.toString().trim())
                .apply()
            etTraits.setText(FloatingPetService.aiTraits(this))
            hideKeyboard()
            Toast.makeText(this, getString(R.string.persona_saved), Toast.LENGTH_SHORT).show()
        }
    }

    // =====================================================================
    // 6. Sentuhan: getar & suara saat karakter disentuh
    // =====================================================================

    private fun setupTouch() {
        findViewById<SwitchCompat>(R.id.sw_vibrate).apply {
            isChecked = prefs.getBoolean(FloatingPetService.KEY_VIBRATE, true)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean(FloatingPetService.KEY_VIBRATE, checked).apply()
            }
        }
        findViewById<SwitchCompat>(R.id.sw_touch_sound).apply {
            isChecked = prefs.getBoolean(FloatingPetService.KEY_TOUCH_SOUND, true)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean(FloatingPetService.KEY_TOUCH_SOUND, checked).apply()
            }
        }
    }

    companion object {
        // Pilihan warna gelembung & teks
        private val BUBBLE_COLORS = listOf("#FFFFFF", "#161B22", "#00E5FF", "#00E676", "#7C4DFF", "#FFD54F", "#F4C0D1")
        private val TEXT_COLORS = listOf("#5D4037", "#0D1117", "#FFFFFF", "#00E5FF", "#39FF14", "#D81B60", "#7C4DFF")
    }
}
