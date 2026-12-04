package com.example.floatingpet

import android.Manifest
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar

/**
 * Buat / edit pengingat dalam 3 langkah:
 *   1. Apa?   : teks pengingat (+ saran cepat)
 *   2. Kapan? : sekali (hari ini / besok / pilih tanggal), setiap hari, atau hari tertentu + jam
 *   3. Suara  : suara on/off, suara sendiri (mp3/wav), getar. Saat edit ada tombol Hapus.
 * Dibuka dari menu Efek & Interaksi -> Pengingat (tombol + Baru atau Edit).
 */
class ReminderEditActivity : AppCompatActivity() {

    private var step = 1
    private var existing: Reminder? = null

    // Isi formulir
    private var hour = 7
    private var minute = 0
    private var repeat = Reminder.REPEAT_DAILY
    private val date: Calendar = Calendar.getInstance()
    private var days = Reminder.WEEKDAYS
    private var soundPath: String? = null
    private var soundName: String? = null
    private val tempSounds = mutableListOf<String>() // file suara baru yang belum disimpan

    private lateinit var etText: EditText
    private lateinit var tvTextError: View
    private lateinit var tvTime: TextView
    private lateinit var tvDate: TextView
    private lateinit var tvNext: TextView
    private lateinit var tvWhenError: TextView
    private lateinit var swSound: SwitchCompat
    private lateinit var swVibrate: SwitchCompat
    private lateinit var tvSoundName: TextView
    private lateinit var btnTest: TextView
    private val repeatChips = mutableMapOf<String, TextView>()
    private val dateChips = mutableListOf<TextView>()
    private val dayChips = mutableMapOf<Int, TextView>()
    private var player: MediaPlayer? = null

    private val pickSound = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importSound(uri)
    }
    private val askNotif = registerForActivityResult(ActivityResultContracts.RequestPermission()) { finishAfterSave() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_reminder_edit)
        supportActionBar?.hide()

        val id = intent.getLongExtra(EXTRA_ID, 0L)
        existing = if (id != 0L) ReminderStore.get(this, id) else null
        existing?.let { r ->
            hour = r.hour; minute = r.minute; repeat = r.repeat
            if (r.repeat == Reminder.REPEAT_ONCE) date.set(r.year, r.month, r.day)
            if (r.days != 0) days = r.days
            soundPath = r.soundPath; soundName = r.soundName
        }

        findViewById<TextView>(R.id.tv_rem_title).text =
            getString(if (existing != null) R.string.rem_title_edit else R.string.rem_title_new)

        etText = findViewById(R.id.et_rem_text)
        tvTextError = findViewById(R.id.tv_rem_text_error)
        tvTime = findViewById(R.id.tv_rem_time)
        tvDate = findViewById(R.id.tv_rem_date)
        tvNext = findViewById(R.id.tv_rem_next)
        tvWhenError = findViewById(R.id.tv_rem_when_error)
        swSound = findViewById(R.id.sw_rem_sound)
        swVibrate = findViewById(R.id.sw_rem_vibrate)
        tvSoundName = findViewById(R.id.tv_rem_sound_name)
        btnTest = findViewById(R.id.btn_rem_sound_test)

        etText.setText(existing?.text.orEmpty())
        etText.setSelection(etText.text.length)
        etText.setOnFocusChangeListener { _, _ -> tvTextError.visibility = View.GONE }
        swSound.isChecked = existing?.soundOn ?: true
        swVibrate.isChecked = existing?.vibrate ?: true

        setupSuggestions()
        setupWhen()
        setupSound()

        findViewById<TextView>(R.id.btn_rem_back).setOnClickListener { goBack() }
        findViewById<TextView>(R.id.btn_rem_next).setOnClickListener { goNext() }
        findViewById<TextView>(R.id.btn_rem_delete).apply {
            visibility = if (existing != null) View.VISIBLE else View.GONE
            setOnClickListener { confirmDelete() }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = goBack()
        })
        showStep(1)
    }

    // ---------------- Langkah & navigasi ----------------

    private fun showStep(n: Int) {
        step = n
        findViewById<View>(R.id.rem_step1).visibility = if (n == 1) View.VISIBLE else View.GONE
        findViewById<View>(R.id.rem_step2).visibility = if (n == 2) View.VISIBLE else View.GONE
        findViewById<View>(R.id.rem_step3).visibility = if (n == 3) View.VISIBLE else View.GONE
        listOf(R.id.step_bar1, R.id.step_bar2, R.id.step_bar3).forEachIndexed { i, bar ->
            findViewById<View>(bar).setBackgroundColor(Color.parseColor(if (i < n) "#00E5FF" else "#30363D"))
        }
        findViewById<TextView>(R.id.tv_rem_step).text = getString(
            R.string.rem_step_fmt, n,
            getString(listOf(R.string.rem_step_what, R.string.rem_step_when, R.string.rem_step_sound)[n - 1])
        )
        findViewById<TextView>(R.id.btn_rem_back).text = getString(if (n == 1) R.string.reminder_cancel else R.string.rem_back)
        findViewById<TextView>(R.id.btn_rem_next).text = getString(if (n == 3) R.string.reminder_save else R.string.rem_next)
        if (n == 2) refreshWhen()
        if (n != 3) stopTest()
    }

    private fun goBack() {
        if (step > 1) showStep(step - 1) else discardAndFinish()
    }

    private fun goNext() {
        when (step) {
            1 -> {
                if (etText.text.toString().trim().isEmpty()) {
                    tvTextError.visibility = View.VISIBLE
                    return
                }
                showStep(2)
            }
            2 -> if (validateWhen()) showStep(3)
            else -> save()
        }
    }

    // ---------------- Langkah 1: Apa? ----------------

    private fun setupSuggestions() {
        val box = findViewById<LinearLayout>(R.id.rem_suggest_box)
        val items = resources.getStringArray(R.array.rem_suggestions)
        items.toList().chunked(3).forEach { rowItems ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            rowItems.forEach { s ->
                row.addView(chip(s, false).apply {
                    setOnClickListener {
                        etText.setText(s)
                        etText.setSelection(s.length)
                        tvTextError.visibility = View.GONE
                    }
                }, chipParams())
            }
            box.addView(row)
        }
    }

    // ---------------- Langkah 2: Kapan? ----------------

    private fun setupWhen() {
        val repeatRow = findViewById<LinearLayout>(R.id.rem_repeat_row)
        listOf(
            Reminder.REPEAT_ONCE to R.string.rem_repeat_once,
            Reminder.REPEAT_DAILY to R.string.rem_daily,
            Reminder.REPEAT_DAYS to R.string.rem_repeat_days
        ).forEach { (key, label) ->
            val c = chip(getString(label), false).apply { setOnClickListener { repeat = key; refreshWhen() } }
            repeatChips[key] = c
            repeatRow.addView(c, chipParams(weight = true))
        }

        tvTime.setOnClickListener {
            TimePickerDialog(this, { _, h, m -> hour = h; minute = m; refreshWhen() }, hour, minute, true).show()
        }

        val dateRow = findViewById<LinearLayout>(R.id.rem_date_row)
        listOf(R.string.rem_today, R.string.rem_tomorrow, R.string.rem_pick_date).forEachIndexed { i, label ->
            val c = chip(getString(label), false).apply {
                setOnClickListener {
                    when (i) {
                        0 -> setDateOffset(0)
                        1 -> setDateOffset(1)
                        else -> DatePickerDialog(this@ReminderEditActivity, { _, y, mo, d ->
                            date.set(y, mo, d); refreshWhen()
                        }, date.get(Calendar.YEAR), date.get(Calendar.MONTH), date.get(Calendar.DAY_OF_MONTH)).apply {
                            datePicker.minDate = System.currentTimeMillis() - 1000
                        }.show()
                    }
                }
            }
            dateChips.add(c)
            dateRow.addView(c, chipParams(weight = true))
        }

        val daysRow = findViewById<LinearLayout>(R.id.rem_days_row)
        Reminder.DAY_ORDER.forEach { dow ->
            val c = chip(Reminder.shortDay(this, dow), false).apply {
                setPadding(0, paddingTop, 0, paddingBottom)
                setOnClickListener { days = days xor (1 shl dow); refreshWhen() }
            }
            dayChips[dow] = c
            daysRow.addView(c, chipParams(weight = true))
        }

        // Pengingat baru jenis "sekali": bawaan hari ini (atau besok bila jamnya sudah lewat)
        if (existing?.repeat != Reminder.REPEAT_ONCE) {
            setDateOffset(0, refresh = false)
        }
    }

    private fun setDateOffset(offset: Int, refresh: Boolean = true) {
        val c = Calendar.getInstance()
        c.add(Calendar.DAY_OF_YEAR, offset)
        date.set(c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH))
        if (refresh) refreshWhen()
    }

    private fun dateOffsetFromToday(): Int? {
        val today = Calendar.getInstance()
        for (i in 0..1) {
            val c = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, i) }
            if (c.get(Calendar.YEAR) == date.get(Calendar.YEAR) && c.get(Calendar.DAY_OF_YEAR) == date.get(Calendar.DAY_OF_YEAR)) return i
        }
        return if (date.before(today)) null else 2
    }

    private fun refreshWhen() {
        repeatChips.forEach { (k, c) -> setChip(c, k == repeat) }
        tvTime.text = draft().timeLabel()
        findViewById<View>(R.id.rem_once_box).visibility = if (repeat == Reminder.REPEAT_ONCE) View.VISIBLE else View.GONE
        findViewById<View>(R.id.rem_days_box).visibility = if (repeat == Reminder.REPEAT_DAYS) View.VISIBLE else View.GONE
        val off = dateOffsetFromToday()
        dateChips.forEachIndexed { i, c -> setChip(c, off == i || (i == 2 && off == 2)) }
        tvDate.text = SimpleDateFormat("EEEE, d MMMM yyyy", Reminder.LOCALE_ID).format(date.time)
        dayChips.forEach { (dow, c) -> setChip(c, days and (1 shl dow) != 0) }
        tvWhenError.visibility = View.GONE
        val next = draft().nextTrigger()
        tvNext.text = if (next != null) {
            getString(R.string.rem_next_fmt, SimpleDateFormat("EEEE, d MMM yyyy · HH:mm", Reminder.LOCALE_ID).format(next))
        } else ""
    }

    private fun validateWhen(): Boolean {
        val msg = when {
            repeat == Reminder.REPEAT_DAYS && days == 0 -> getString(R.string.rem_err_days)
            repeat == Reminder.REPEAT_ONCE && draft().nextTrigger() == null -> getString(R.string.rem_err_past)
            else -> null
        }
        tvWhenError.text = msg.orEmpty()
        tvWhenError.visibility = if (msg == null) View.GONE else View.VISIBLE
        return msg == null
    }

    // ---------------- Langkah 3: Suara ----------------

    private fun setupSound() {
        swSound.setOnCheckedChangeListener { _, _ -> refreshSound() }
        findViewById<TextView>(R.id.btn_rem_sound_pick).setOnClickListener {
            stopTest()
            pickSound.launch(arrayOf("audio/*"))
        }
        findViewById<TextView>(R.id.btn_rem_sound_default).setOnClickListener {
            stopTest()
            soundPath = null; soundName = null
            refreshSound()
        }
        btnTest.setOnClickListener { if (player != null) stopTest() else playTest() }
        refreshSound()
    }

    private fun refreshSound() {
        val on = swSound.isChecked
        val box = findViewById<View>(R.id.rem_sound_box)
        box.alpha = if (on) 1f else 0.4f
        listOf(R.id.btn_rem_sound_pick, R.id.btn_rem_sound_default, R.id.btn_rem_sound_test).forEach {
            findViewById<View>(it).isEnabled = on
        }
        tvSoundName.text = if (soundPath != null) "♪ ${soundName ?: "suara.mp3"}" else getString(R.string.rem_sound_default_name)
        if (!on) stopTest()
    }

    /** Salin file suara pilihan pengguna ke penyimpanan aplikasi (maks 5 MB). */
    private fun importSound(uri: Uri) {
        try {
            var name = "suara"
            var size = -1L
            contentResolver.query(uri, null, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    c.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let { name = c.getString(it) ?: name }
                    c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 }?.let { size = c.getLong(it) }
                }
            }
            if (size > MAX_SOUND_BYTES) {
                Toast.makeText(this, R.string.rem_sound_too_big, Toast.LENGTH_LONG).show()
                return
            }
            val ext = name.substringAfterLast('.', "mp3").lowercase().filter { it.isLetterOrDigit() }.take(5)
            val dir = File(filesDir, "reminder_sounds").apply { mkdirs() }
            val out = File(dir, "s_${System.currentTimeMillis()}.$ext")
            contentResolver.openInputStream(uri)?.use { input ->
                out.outputStream().use { o ->
                    val copied = input.copyTo(o)
                    if (copied > MAX_SOUND_BYTES) throw IllegalStateException("too big")
                }
            } ?: throw IllegalStateException("no stream")
            tempSounds.add(out.absolutePath)
            soundPath = out.absolutePath
            soundName = name
            refreshSound()
        } catch (e: Exception) {
            Toast.makeText(this, R.string.rem_sound_failed, Toast.LENGTH_LONG).show()
        }
    }

    private fun playTest() {
        stopTest()
        try {
            val uri = soundPath?.let { Uri.fromFile(File(it)) }
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION) ?: return
            player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
                )
                setDataSource(this@ReminderEditActivity, uri)
                setOnPreparedListener { it.start() }
                setOnCompletionListener { stopTest() }
                setOnErrorListener { _, _, _ -> stopTest(); true }
                prepareAsync()
            }
            btnTest.text = getString(R.string.rem_sound_stop)
            btnTest.postDelayed({ stopTest() }, 10_000)
        } catch (e: Exception) {
            stopTest()
            Toast.makeText(this, R.string.rem_sound_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun stopTest() {
        player?.let { try { it.release() } catch (ignored: Exception) {} }
        player = null
        if (::btnTest.isInitialized) btnTest.text = getString(R.string.rem_sound_test)
    }

    // ---------------- Simpan / hapus ----------------

    private fun draft(): Reminder = Reminder(
        id = existing?.id ?: 0L,
        hour = hour,
        minute = minute,
        text = etText.text.toString().trim(),
        enabled = true,
        repeat = repeat,
        year = date.get(Calendar.YEAR),
        month = date.get(Calendar.MONTH),
        day = date.get(Calendar.DAY_OF_MONTH),
        days = if (repeat == Reminder.REPEAT_DAYS) days else 0,
        soundOn = swSound.isChecked,
        soundPath = soundPath,
        soundName = soundName,
        vibrate = swVibrate.isChecked
    )

    private fun save() {
        if (!validateWhen()) { showStep(2); return }
        stopTest()
        val r = draft().copy(id = existing?.id ?: System.currentTimeMillis())
        // File suara lama yang tidak dipakai lagi dibuang
        existing?.soundPath?.takeIf { it != r.soundPath }?.let { File(it).delete() }
        tempSounds.filter { it != r.soundPath }.forEach { File(it).delete() }
        tempSounds.clear()
        ReminderStore.upsert(this, r)
        Toast.makeText(this, getString(R.string.reminder_saved, r.timeLabel()), Toast.LENGTH_SHORT).show()

        // Izin notifikasi (Android 13+) supaya pengingat muncul walau karakter ditutup
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            askNotif.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            finishAfterSave()
        }
    }

    /** Bila HP belum mengizinkan alarm tepat waktu, arahkan ke pengaturannya sekali. */
    private fun finishAfterSave() {
        if (!ReminderScheduler.canExact(this) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Toast.makeText(this, R.string.rem_exact_hint, Toast.LENGTH_LONG).show()
            try {
                startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
            } catch (ignored: Exception) {}
        }
        finish()
    }

    private fun confirmDelete() {
        val r = existing ?: return
        AlertDialog.Builder(this)
            .setTitle(R.string.rem_delete_title)
            .setMessage(getString(R.string.rem_delete_msg, r.text, r.scheduleLabel(this), r.timeLabel()))
            .setNegativeButton(R.string.reminder_cancel, null)
            .setPositiveButton(R.string.reminder_delete) { _, _ ->
                stopTest()
                tempSounds.forEach { File(it).delete() }
                ReminderStore.delete(this, r.id)
                Toast.makeText(this, R.string.reminder_deleted, Toast.LENGTH_SHORT).show()
                finish()
            }
            .show()
    }

    private fun discardAndFinish() {
        stopTest()
        tempSounds.forEach { File(it).delete() }
        finish()
    }

    override fun onDestroy() {
        stopTest()
        super.onDestroy()
    }

    // ---------------- Chip ----------------

    private fun chip(text: String, on: Boolean): TextView = TextView(this).apply {
        this.text = text
        textSize = 13f
        gravity = Gravity.CENTER
        val dp = resources.displayMetrics.density
        setPadding((12 * dp).toInt(), (8 * dp).toInt(), (12 * dp).toInt(), (8 * dp).toInt())
        setChip(this, on)
    }

    private fun setChip(c: TextView, on: Boolean) {
        c.setBackgroundResource(if (on) R.drawable.bg_tab_on else R.drawable.bg_tab_off)
        c.setTextColor(Color.parseColor(if (on) "#0D1117" else "#C9D1D9"))
    }

    private fun chipParams(weight: Boolean = false): LinearLayout.LayoutParams {
        val dp = resources.displayMetrics.density
        return LinearLayout.LayoutParams(
            if (weight) 0 else ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, if (weight) 1f else 0f
        ).apply { setMargins((3 * dp).toInt(), (6 * dp).toInt(), (3 * dp).toInt(), 0) }
    }

    companion object {
        const val EXTRA_ID = "reminder_id"
        private const val MAX_SOUND_BYTES = 5L * 1024 * 1024
    }
}
