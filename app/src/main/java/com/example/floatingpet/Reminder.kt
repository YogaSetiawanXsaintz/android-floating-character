package com.example.floatingpet

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Satu pengingat. Jenis pengulangan:
 * - "once"  : sekali pada tanggal tertentu (year/month/day)
 * - "daily" : setiap hari
 * - "days"  : hari tertentu tiap minggu (days = bitmask 1 shl Calendar.DAY_OF_WEEK)
 * Pengingat berulang terus selama masih ada (belum dihapus) dan aktif.
 */
data class Reminder(
    val id: Long,
    val hour: Int,
    val minute: Int,
    val text: String,
    val enabled: Boolean = true,
    val repeat: String = REPEAT_DAILY,
    val year: Int = 0,
    val month: Int = 0, // 0 = Januari (seperti Calendar)
    val day: Int = 0,
    val days: Int = 0,
    val soundOn: Boolean = true,
    val soundPath: String? = null,
    val soundName: String? = null,
    val vibrate: Boolean = true
) {
    /** Jam dalam format 24 jam, mis. "07:05". */
    fun timeLabel(): String = String.format(Locale.US, "%02d:%02d", hour, minute)

    fun hasDay(dow: Int): Boolean = days and (1 shl dow) != 0

    /** Waktu bunyi berikutnya (millis), atau null bila tidak akan berbunyi lagi. */
    fun nextTrigger(now: Long = System.currentTimeMillis()): Long? {
        val c = Calendar.getInstance().apply {
            timeInMillis = now
            set(Calendar.HOUR_OF_DAY, hour)
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        when (repeat) {
            REPEAT_ONCE -> {
                c.set(year, month, day)
                return if (c.timeInMillis > now) c.timeInMillis else null
            }
            REPEAT_DAYS -> {
                if (days == 0) return null
                for (i in 0..7) {
                    if (hasDay(c.get(Calendar.DAY_OF_WEEK)) && c.timeInMillis > now) return c.timeInMillis
                    c.add(Calendar.DAY_OF_YEAR, 1)
                }
                return null
            }
            else -> {
                if (c.timeInMillis <= now) c.add(Calendar.DAY_OF_YEAR, 1)
                return c.timeInMillis
            }
        }
    }

    /** Ringkasan jadwal, mis. "Setiap hari", "Sen, Rab, Jum", "Sekali · 12 Des 2026". */
    fun scheduleLabel(context: Context): String = when (repeat) {
        REPEAT_ONCE -> {
            val c = Calendar.getInstance().apply { set(year, month, day) }
            context.getString(R.string.rem_once_fmt, SimpleDateFormat("d MMM yyyy", LOCALE_ID).format(c.time))
        }
        REPEAT_DAYS -> {
            if (days == WEEKDAYS) context.getString(R.string.rem_weekdays)
            else DAY_ORDER.filter { hasDay(it) }.joinToString(", ") { shortDay(context, it) }
        }
        else -> context.getString(R.string.rem_daily)
    }

    companion object {
        const val REPEAT_ONCE = "once"
        const val REPEAT_DAILY = "daily"
        const val REPEAT_DAYS = "days"
        val LOCALE_ID: Locale = Locale("id", "ID")

        /** Urutan Senin..Minggu */
        val DAY_ORDER = listOf(
            Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY, Calendar.THURSDAY,
            Calendar.FRIDAY, Calendar.SATURDAY, Calendar.SUNDAY
        )
        val WEEKDAYS = listOf(
            Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY, Calendar.THURSDAY, Calendar.FRIDAY
        ).fold(0) { acc, d -> acc or (1 shl d) }

        fun shortDay(context: Context, dow: Int): String =
            context.resources.getStringArray(R.array.rem_day_short)[DAY_ORDER.indexOf(dow)]
    }
}

/**
 * Penyimpanan daftar pengingat di SharedPreferences (format JSON).
 * Data lama (hanya jam + teks) otomatis dibaca sebagai "setiap hari".
 */
object ReminderStore {
    private const val KEY_REMINDERS = "reminders"

    fun load(context: Context): MutableList<Reminder> {
        val raw = context.getSharedPreferences(FloatingPetService.PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_REMINDERS, null) ?: return mutableListOf()
        return try {
            val arr = JSONArray(raw)
            val list = mutableListOf<Reminder>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(
                    Reminder(
                        id = o.optLong("id", System.currentTimeMillis() + i),
                        hour = o.optInt("hour", 0).coerceIn(0, 23),
                        minute = o.optInt("minute", 0).coerceIn(0, 59),
                        text = o.optString("text", ""),
                        enabled = o.optBoolean("enabled", true),
                        repeat = o.optString("repeat", Reminder.REPEAT_DAILY),
                        year = o.optInt("year", 0),
                        month = o.optInt("month", 0),
                        day = o.optInt("day", 0),
                        days = o.optInt("days", 0),
                        soundOn = o.optBoolean("soundOn", true),
                        soundPath = o.optString("soundPath", "").ifBlank { null },
                        soundName = o.optString("soundName", "").ifBlank { null },
                        vibrate = o.optBoolean("vibrate", true)
                    )
                )
            }
            list.sortedWith(compareBy({ it.hour }, { it.minute })).toMutableList()
        } catch (e: Exception) {
            mutableListOf() // data rusak -> anggap kosong, jangan sampai crash
        }
    }

    fun save(context: Context, list: List<Reminder>) {
        val arr = JSONArray()
        list.sortedWith(compareBy({ it.hour }, { it.minute })).forEach { r ->
            arr.put(
                JSONObject()
                    .put("id", r.id)
                    .put("hour", r.hour)
                    .put("minute", r.minute)
                    .put("text", r.text)
                    .put("enabled", r.enabled)
                    .put("repeat", r.repeat)
                    .put("year", r.year)
                    .put("month", r.month)
                    .put("day", r.day)
                    .put("days", r.days)
                    .put("soundOn", r.soundOn)
                    .put("soundPath", r.soundPath ?: "")
                    .put("soundName", r.soundName ?: "")
                    .put("vibrate", r.vibrate)
            )
        }
        context.getSharedPreferences(FloatingPetService.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_REMINDERS, arr.toString()).apply()
    }

    fun get(context: Context, id: Long): Reminder? = load(context).firstOrNull { it.id == id }

    /** Tambah baru / ganti yang id-nya sama, lalu jadwalkan ulang alarmnya. */
    fun upsert(context: Context, reminder: Reminder) {
        val list = load(context)
        val index = list.indexOfFirst { it.id == reminder.id }
        if (index >= 0) list[index] = reminder else list.add(reminder)
        save(context, list)
        ReminderScheduler.schedule(context, reminder)
    }

    /** Hapus pengingat: alarm dibatalkan & file suaranya ikut dihapus. */
    fun delete(context: Context, id: Long) {
        val list = load(context)
        val target = list.firstOrNull { it.id == id } ?: return
        save(context, list.filterNot { it.id == id })
        ReminderScheduler.cancel(context, id)
        target.soundPath?.let { File(it).delete() }
    }
}

/** Menjadwalkan alarm sistem, jadi pengingat tetap berbunyi walau karakter ditutup. */
object ReminderScheduler {
    private const val ACTION_FIRE = "com.example.floatingpet.REMINDER_FIRE"
    const val EXTRA_ID = "reminder_id"

    private fun pending(context: Context, id: Long, create: Boolean): PendingIntent? {
        val intent = Intent(context, ReminderReceiver::class.java)
            .setAction(ACTION_FIRE)
            .setData(Uri.parse("reminder://$id"))
            .putExtra(EXTRA_ID, id)
        val flags = PendingIntent.FLAG_IMMUTABLE or
            (if (create) PendingIntent.FLAG_UPDATE_CURRENT else PendingIntent.FLAG_NO_CREATE)
        return PendingIntent.getBroadcast(context, (id xor (id ushr 32)).toInt(), intent, flags)
    }

    fun canExact(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).canScheduleExactAlarms()

    fun schedule(context: Context, r: Reminder) {
        cancel(context, r.id)
        if (!r.enabled) return
        val at = r.nextTrigger() ?: return
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = pending(context, r.id, true) ?: return
        try {
            if (canExact(context)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    fun cancel(context: Context, id: Long) {
        val pi = pending(context, id, false) ?: return
        (context.getSystemService(Context.ALARM_SERVICE) as AlarmManager).cancel(pi)
        pi.cancel()
    }

    fun scheduleAll(context: Context) {
        ReminderStore.load(context).forEach { schedule(context, it) }
    }

    fun isFire(intent: Intent) = intent.action == ACTION_FIRE
}

/**
 * Dipanggil sistem saat jam pengingat tiba (atau setelah HP dinyalakan ulang).
 * Menampilkan notifikasi + gelembung di karakter (bila tampil) + suara & getar.
 */
class ReminderReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (!ReminderScheduler.isFire(intent)) {
            // Boot / jam diubah / aplikasi diperbarui / izin alarm berubah -> jadwalkan ulang
            ReminderScheduler.scheduleAll(context)
            return
        }
        val id = intent.getLongExtra(ReminderScheduler.EXTRA_ID, 0L)
        val r = ReminderStore.get(context, id) ?: return // sudah dihapus -> diam
        if (!r.enabled) return

        // Sekali: setelah berbunyi jadi nonaktif. Berulang: jadwalkan berikutnya.
        if (r.repeat == Reminder.REPEAT_ONCE) {
            ReminderStore.upsert(context, r.copy(enabled = false))
        } else {
            ReminderScheduler.schedule(context, r)
        }

        val text = r.text.ifBlank { context.getString(R.string.reminder_default_text) }
        showNotification(context, r, text)
        FloatingPetService.instance?.showReminderBubble(text)
        if (r.vibrate) vibrate(context)
        if (r.soundOn) playSound(context, r, goAsync())
    }

    private fun showNotification(context: Context, r: Reminder, text: String) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            // Kanal tanpa suara: suara diputar sendiri (bisa suara pilihan pengguna / dimatikan)
            val ch = NotificationChannel(CHANNEL_ID, context.getString(R.string.rem_channel), NotificationManager.IMPORTANCE_HIGH)
            ch.setSound(null, null)
            ch.enableVibration(false)
            nm.createNotificationChannel(ch)
        }
        val open = PendingIntent.getActivity(
            context, 0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_bell)
            .setContentTitle(context.getString(R.string.rem_notif_title, r.timeLabel()))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setSilent(true)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        nm.notify((r.id xor (r.id ushr 32)).toInt(), n)
    }

    private fun vibrate(context: Context) {
        val v = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            v.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 300, 150, 300), -1))
        } else {
            @Suppress("DEPRECATION")
            v.vibrate(longArrayOf(0, 300, 150, 300), -1)
        }
    }

    private fun playSound(context: Context, r: Reminder, done: BroadcastReceiver.PendingResult) {
        val handler = Handler(Looper.getMainLooper())
        var finished = false
        var player: MediaPlayer? = null
        fun finish() {
            if (finished) return
            finished = true
            try { player?.release() } catch (ignored: Exception) {}
            done.finish()
        }
        try {
            val custom = r.soundPath?.let { File(it) }?.takeIf { it.exists() }
            val uri = custom?.let { Uri.fromFile(it) }
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                setDataSource(context, uri)
                setOnPreparedListener { it.start() }
                setOnCompletionListener { finish() }
                setOnErrorListener { _, _, _ -> finish(); true }
                prepareAsync()
            }
            handler.postDelayed({ finish() }, MAX_SOUND_MS) // suara panjang dipotong
        } catch (e: Exception) {
            Log.w("ReminderReceiver", "Gagal memutar suara pengingat", e)
            finish()
        }
    }

    companion object {
        private const val CHANNEL_ID = "reminders"
        private const val MAX_SOUND_MS = 20_000L
    }
}
