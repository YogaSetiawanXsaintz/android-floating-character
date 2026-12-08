package com.example.floatingpet

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.RemoteInput
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Notifikasi Your Friends walau aplikasi ditutup / karakter tidak ditampilkan.
 *
 * - [NotifyService]: layanan latar (wajib 1 notifikasi kecil "Your Friends aktif"),
 *   cek server tiap ±30 detik. Saklar "Tetap aktif di latar".
 * - Cadangan: alarm Android tiap ±15 menit ([NotifyReceiver]), tetap jalan walau saklar latar mati.
 * - Jenis notifikasi (masing-masing punya saklar):
 *     pesan room (bisa Balas & Tandai dibaca), Api Cinta & pasangan (sapaan, api padam,
 *     api mau padam, rindu, coretan Papan; bisa Sapa balik), dan update aplikasi.
 * - Saat karakter melayang tampil, pesan/rindu/coretan tidak dinotifikasi (sudah muncul di gelembung).
 */
object NotifyCenter {
    private const val TAG = "NotifyCenter"

    const val KEY_MSG = "notif_msg"
    const val KEY_COUPLE = "notif_couple"
    const val KEY_UPDATE = "notif_update"
    const val KEY_BACKGROUND = "notif_background"
    private const val KEY_STATE = "notif_state"            // {roomId: {m, x, n, g, b, w}}
    private const val KEY_UPDATE_NOTIFIED = "notif_update_code"
    private const val KEY_UPDATE_LAST = "notif_update_last"
    private const val UPDATE_EVERY_MS = 3 * 60 * 60 * 1000L
    private const val NEAR_HOUR = 20 // mulai jam 20.00 WIB ingatkan api yang mau padam

    const val CH_MSG = "yf_pesan"
    const val CH_COUPLE = "yf_pasangan"
    const val CH_UPDATE = "yf_update"
    const val CH_BG = "yf_latar"

    const val ID_FOREGROUND = 3000
    const val ID_UPDATE = 3001

    const val EXTRA_ROOM = "notif_room"
    const val EXTRA_ROOM_NAME = "notif_room_name"
    const val EXTRA_LAST_ID = "notif_last_id"
    const val EXTRA_NOTIF_ID = "notif_id"
    const val REPLY_KEY = "notif_reply_text"

    const val ACTION_REPLY = "com.example.floatingpet.NOTIF_REPLY"
    const val ACTION_READ = "com.example.floatingpet.NOTIF_READ"
    const val ACTION_GREET = "com.example.floatingpet.NOTIF_GREET"
    const val ACTION_DISMISS = "com.example.floatingpet.NOTIF_DISMISS"
    const val ACTION_TICK = "com.example.floatingpet.NOTIF_TICK"

    private val main = Handler(Looper.getMainLooper())
    private var running = false

    private fun prefs(c: Context) = c.getSharedPreferences(FloatingPetService.PREFS_NAME, Context.MODE_PRIVATE)
    fun isOn(c: Context, key: String, def: Boolean = true) = prefs(c).getBoolean(key, def)
    fun setOn(c: Context, key: String, on: Boolean) {
        prefs(c).edit().putBoolean(key, on).apply()
        apply(c)
    }

    fun canPost(c: Context): Boolean =
        (Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(c, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            NotificationManagerCompat.from(c).areNotificationsEnabled()

    /** Terapkan pengaturan: nyalakan / matikan layanan latar, pasang alarm cadangan. */
    fun apply(c: Context) {
        val ctx = c.applicationContext
        createChannels(ctx)
        val anyOn = isOn(ctx, KEY_MSG) || isOn(ctx, KEY_COUPLE) || isOn(ctx, KEY_UPDATE)
        if (anyOn && isOn(ctx, KEY_BACKGROUND)) {
            try {
                ContextCompat.startForegroundService(ctx, Intent(ctx, NotifyService::class.java))
            } catch (e: Exception) {
                Log.w(TAG, "Layanan latar belum bisa dinyalakan sekarang", e) // dicoba lagi oleh alarm
            }
        } else {
            ctx.stopService(Intent(ctx, NotifyService::class.java))
        }
        scheduleAlarm(ctx, anyOn)
    }

    private fun scheduleAlarm(c: Context, on: Boolean) {
        val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = PendingIntent.getBroadcast(
            c, 7001, Intent(c, NotifyReceiver::class.java).setAction(ACTION_TICK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        am.cancel(pi)
        if (on) {
            am.setInexactRepeating(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + AlarmManager.INTERVAL_FIFTEEN_MINUTES,
                AlarmManager.INTERVAL_FIFTEEN_MINUTES, pi
            )
        }
    }

    fun createChannels(c: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(NotificationChannel(CH_MSG, c.getString(R.string.nch_msg), NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CH_COUPLE, c.getString(R.string.nch_couple), NotificationManager.IMPORTANCE_HIGH))
        nm.createNotificationChannel(NotificationChannel(CH_UPDATE, c.getString(R.string.nch_update), NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(CH_BG, c.getString(R.string.nch_bg), NotificationManager.IMPORTANCE_MIN).apply {
            setShowBadge(false)
        })
    }

    private fun todayWib(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
        timeZone = TimeZone.getTimeZone("Asia/Jakarta")
    }.format(Date())

    private fun hourWib(): Int = Calendar.getInstance(TimeZone.getTimeZone("Asia/Jakarta")).get(Calendar.HOUR_OF_DAY)

    /**
     * Satu kali pengecekan: ambil daftar room dari server, bandingkan dengan yang sudah
     * diketahui, lalu tampilkan notifikasi yang perlu. done() dipanggil setelah selesai.
     */
    fun runOnce(c: Context, done: () -> Unit = {}) {
        val ctx = c.applicationContext
        if (running) { done(); return }
        running = true
        checkUpdate(ctx)
        val wantRooms = isOn(ctx, KEY_MSG) || isOn(ctx, KEY_COUPLE)
        if (!wantRooms || prefs(ctx).getString(RoomClient.KEY_DEVICE_ID, null) == null) {
            running = false; done(); return
        }
        // Gerakan dari pasangan saat karakter melayang tidak aktif: tampilkan sebagai notifikasi,
        // lalu diputar begitu karakter ditampilkan lagi.
        if (!FloatingPetService.isRunning) Gestures.poll(ctx) { fresh -> fresh.forEach { Gestures.notify(ctx, it) } }
        Moments.checkReminders(ctx)
        RoomClient.list(ctx) { json ->
            try {
                json?.optJSONArray("rooms")?.let { handleRooms(ctx, it) }
            } catch (e: Exception) {
                Log.w(TAG, "Gagal memproses notifikasi", e)
            } finally {
                running = false
                done()
            }
        }
    }

    private fun handleRooms(c: Context, arr: org.json.JSONArray) {
        val state = try { JSONObject(prefs(c).getString(KEY_STATE, null) ?: "{}") } catch (e: Exception) { JSONObject() }
        val fresh = JSONObject()
        val petShowing = FloatingPetService.isRunning
        val post = canPost(c)
        val today = todayWib()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val id = o.optString("id")
            val name = o.optString("name")
            val known = state.optJSONObject(id)
            val s = known ?: JSONObject()
            val lastId = o.optLong("last_id", 0L)
            val missId = o.optLong("miss_id", 0L)
            val noteId = o.optLong("note_id", 0L)

            // ---- Pesan room ----
            if (known != null && lastId > s.optLong("m") && !o.optBoolean("last_mine") && o.optInt("unread") > 0 &&
                !petShowing && post && isOn(c, KEY_MSG)
            ) {
                postMessage(c, id, name, o.optString("last_nick"), o.optString("last_body"), o.optInt("unread"), lastId)
            }
            s.put("m", maxOf(lastId, s.optLong("m")))

            val streak = StreakInfo.parse(id, name, o.optJSONObject("streak"))
            val couple = isOn(c, KEY_COUPLE) && post
            if (streak != null) {
                val partner = streak.partner.ifBlank { name }
                // ---- Rindu & coretan Papan (karakter sudah menampilkannya bila tampil) ----
                if (known != null && missId > s.optLong("x") && couple && !petShowing) {
                    postCouple(c, id, name, 2, c.getString(R.string.notif_miss_title_fmt, o.optString("miss_nick").ifBlank { partner }),
                        c.getString(R.string.notif_miss_text), greetAction = false)
                }
                if (known != null && noteId > s.optLong("n") && couple && !petShowing) {
                    postCouple(c, id, name, 3, c.getString(R.string.notif_note_title_fmt, partner),
                        c.getString(R.string.notif_note_text), greetAction = false)
                }
                // ---- Sapaan pasangan (sekali sehari) ----
                if (streak.partnerToday && !streak.meToday && !streak.broken && s.optString("g") != today && couple) {
                    val next = if (streak.status == "pending") streak.streak + 1 else 1
                    postCouple(c, id, name, 1, c.getString(R.string.notif_greet_title_fmt, partner),
                        c.getString(R.string.notif_greet_text_fmt, next), greetAction = true)
                    s.put("g", today)
                }
                // ---- Api padam (sekali sehari) ----
                if (streak.broken && s.optString("b") != today && couple) {
                    val who = streak.missed.joinToString(" & ").ifBlank { partner }
                    postCouple(c, id, name, 1, c.getString(R.string.notif_broken_title),
                        c.getString(R.string.notif_broken_text_fmt, who, streak.streak, streak.chances), greetAction = false)
                    s.put("b", today)
                }
                // ---- Api mau padam: sudah malam & aku belum menyapa (sekali sehari) ----
                if (streak.status == "pending" && !streak.meToday && hourWib() >= NEAR_HOUR && s.optString("w") != today && couple) {
                    postCouple(c, id, name, 1, c.getString(R.string.notif_near_title_fmt, streak.streak),
                        c.getString(R.string.notif_near_text), greetAction = true)
                    s.put("w", today)
                }
                // Sudah menyapa -> bersihkan notifikasi sapaan
                if (streak.meToday) NotificationManagerCompat.from(c).cancel(coupleId(id, 1))
            }
            s.put("x", maxOf(missId, s.optLong("x")))
            s.put("n", maxOf(noteId, s.optLong("n")))
            fresh.put(id, s)
        }
        prefs(c).edit().putString(KEY_STATE, fresh.toString()).apply()
    }

    private fun msgId(roomId: String) = 1000 + (roomId.hashCode() and 0x7ffff)
    private fun coupleId(roomId: String, kind: Int) = 600000 + kind * 100000 + (roomId.hashCode() and 0xffff)

    private fun openIntent(c: Context, req: Int, extras: Intent.() -> Unit): PendingIntent =
        PendingIntent.getActivity(
            c, req,
            Intent(c, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP).apply(extras),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

    private fun actionIntent(c: Context, action: String, req: Int, mutable: Boolean, extras: Intent.() -> Unit): PendingIntent =
        PendingIntent.getBroadcast(
            c, req, Intent(c, NotifyReceiver::class.java).setAction(action).apply(extras),
            PendingIntent.FLAG_UPDATE_CURRENT or
                (if (mutable && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE)
        )

    @Suppress("MissingPermission")
    private fun postMessage(c: Context, roomId: String, roomName: String, nick: String, body: String, unread: Int, lastId: Long) {
        val nid = msgId(roomId)
        val title = if (unread > 1) c.getString(R.string.notif_msg_title_many_fmt, roomName, unread) else roomName
        val text = "$nick: $body"
        val put: Intent.() -> Unit = {
            putExtra(EXTRA_ROOM, roomId); putExtra(EXTRA_ROOM_NAME, roomName)
            putExtra(EXTRA_LAST_ID, lastId); putExtra(EXTRA_NOTIF_ID, nid)
        }
        val reply = NotificationCompat.Action.Builder(
            R.drawable.ic_send, c.getString(R.string.notif_reply),
            actionIntent(c, ACTION_REPLY, nid, true, put)
        ).addRemoteInput(RemoteInput.Builder(REPLY_KEY).setLabel(c.getString(R.string.notif_reply_hint_fmt, roomName)).build())
            .setAllowGeneratedReplies(true).build()
        val n = NotificationCompat.Builder(c, CH_MSG)
            .setSmallIcon(R.drawable.ic_bell)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
            .setContentIntent(openIntent(c, nid, put))
            .addAction(reply)
            .addAction(R.drawable.ic_bell, c.getString(R.string.notif_mark_read), actionIntent(c, ACTION_READ, nid + 1, false, put))
            .build()
        NotificationManagerCompat.from(c).notify(nid, n)
    }

    @Suppress("MissingPermission")
    private fun postCouple(c: Context, roomId: String, roomName: String, kind: Int, title: String, text: String, greetAction: Boolean) {
        val nid = coupleId(roomId, kind)
        val put: Intent.() -> Unit = {
            putExtra(EXTRA_ROOM, roomId); putExtra(EXTRA_ROOM_NAME, roomName); putExtra(EXTRA_NOTIF_ID, nid)
        }
        val open = PendingIntent.getActivity(
            c, nid, Intent(c, StreakActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val b = NotificationCompat.Builder(c, CH_COUPLE)
            .setSmallIcon(R.drawable.ic_bell)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(open)
        if (greetAction) {
            b.addAction(R.drawable.ic_bell, c.getString(R.string.notif_greet_back), actionIntent(c, ACTION_GREET, nid, false, put))
        }
        b.addAction(R.drawable.ic_bell, c.getString(R.string.notif_open_streak), open)
        NotificationManagerCompat.from(c).notify(nid, b.build())
    }

    /** Cek update di latar (paling sering 3 jam sekali), beri notifikasi sekali per versi. */
    private fun checkUpdate(c: Context) {
        if (!isOn(c, KEY_UPDATE) || !canPost(c)) return
        val now = System.currentTimeMillis()
        if (now - prefs(c).getLong(KEY_UPDATE_LAST, 0L) < UPDATE_EVERY_MS) return
        prefs(c).edit().putLong(KEY_UPDATE_LAST, now).apply()
        UpdateChecker.fetchLatest(c) { r, _ ->
            if (r == null || r.code <= BuildConfig.VERSION_CODE || prefs(c).getInt(KEY_UPDATE_NOTIFIED, 0) == r.code) return@fetchLatest
            prefs(c).edit().putInt(KEY_UPDATE_NOTIFIED, r.code).apply()
            postUpdate(c, r)
        }
    }

    @Suppress("MissingPermission")
    fun postUpdate(c: Context, r: UpdateChecker.Release) {
        val open = openIntent(c, ID_UPDATE) { putExtra(HomeActivity.EXTRA_SHOW_UPDATE, true) }
        val notes = UpdateChecker.cleanNotes(r.notes).take(3).joinToString("\n") { "• $it" }
        val text = c.getString(R.string.notif_update_text_fmt, BuildConfig.VERSION_NAME, "1.${r.code}", UpdateChecker.mb(r.size))
        val n = NotificationCompat.Builder(c, CH_UPDATE)
            .setSmallIcon(R.drawable.ic_bell)
            .setContentTitle(c.getString(R.string.notif_update_title_fmt, "1.${r.code}"))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(if (notes.isBlank()) text else "$text\n$notes"))
            .setAutoCancel(true)
            .setContentIntent(open)
            .addAction(R.drawable.ic_bell, c.getString(R.string.update_now), open)
            .addAction(R.drawable.ic_bell, c.getString(R.string.update_later),
                actionIntent(c, ACTION_DISMISS, ID_UPDATE, false) { putExtra(EXTRA_NOTIF_ID, ID_UPDATE) })
            .build()
        NotificationManagerCompat.from(c).notify(ID_UPDATE, n)
    }

    /** Notifikasi kecil wajib untuk layanan latar. */
    fun foregroundNotification(c: Context) = NotificationCompat.Builder(c, CH_BG)
        .setSmallIcon(R.drawable.ic_bell)
        .setContentTitle(c.getString(R.string.notif_fg_title))
        .setContentText(c.getString(R.string.notif_fg_text))
        .setPriority(NotificationCompat.PRIORITY_MIN)
        .setOngoing(true)
        .setShowWhen(false)
        .setContentIntent(
            PendingIntent.getActivity(
                c, ID_FOREGROUND, Intent(c, NotifySettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
        )
        .build()

    /** Ganti notifikasi dengan pesan singkat (mis. "Terkirim"), lalu hilang sendiri. */
    @Suppress("MissingPermission")
    fun postShort(c: Context, nid: Int, channel: String, title: String, text: String) {
        if (!canPost(c)) return
        val n = NotificationCompat.Builder(c, channel)
            .setSmallIcon(R.drawable.ic_bell)
            .setContentTitle(title)
            .setContentText(text)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setAutoCancel(true)
            .setTimeoutAfter(4000)
            .build()
        NotificationManagerCompat.from(c).notify(nid, n)
        main.postDelayed({ NotificationManagerCompat.from(c).cancel(nid) }, 4000)
    }

    /** Pengingat Hari-hari kita (H-1 & hari H). Ketuk = buka halaman Hari-hari kita. */
    fun postInfo(c: Context, nid: Int, title: String, text: String) {
        if (!canPost(c) || !isOn(c, KEY_COUPLE)) return
        createChannels(c)
        val pi = PendingIntent.getActivity(c, nid,
            Intent(c, MomentsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(c, CH_COUPLE)
            .setSmallIcon(R.drawable.ic_bell)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()
        NotificationManagerCompat.from(c).notify(nid, n)
    }

    /** Gerakan dari pasangan (saat layar mati / karakter tidak tampil). Ketuk = buka aplikasi. */
    fun postGesture(c: Context, from: String, what: String) {
        if (!canPost(c)) return
        createChannels(c)
        val nid = 5000 + (from.hashCode() and 0xfff)
        val n = NotificationCompat.Builder(c, CH_COUPLE)
            .setSmallIcon(R.drawable.ic_bell)
            .setContentTitle("💞 $from")
            .setContentText(c.getString(R.string.gesture_notif_fmt, what))
            .setAutoCancel(true)
            .setContentIntent(openIntent(c, nid) {})
            .build()
        NotificationManagerCompat.from(c).notify(nid, n)
    }

    /** Hapus notifikasi pesan room ini (dipanggil saat room dibuka di aplikasi). */
    fun clearRoom(c: Context, roomId: String) = NotificationManagerCompat.from(c).cancel(msgId(roomId))
}

/**
 * Layanan latar: cek server tiap ±30 detik (±60 detik saat layar mati).
 * Tetap berjalan walau aplikasi dihapus dari daftar aplikasi terbaru.
 */
class NotifyService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            NotifyCenter.runOnce(this@NotifyService)
            val screenOn = (getSystemService(POWER_SERVICE) as PowerManager).isInteractive
            handler.postDelayed(this, if (screenOn) 30_000L else 60_000L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private var started = false

    /** Wajib dipanggil setiap kali layanan dinyalakan (termasuk saat sudah berjalan). */
    private fun goForeground(): Boolean = try {
        ServiceCompat.startForeground(
            this, NotifyCenter.ID_FOREGROUND, NotifyCenter.foregroundNotification(this),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        )
        true
    } catch (e: Exception) {
        Log.w("NotifyService", "Tidak bisa jadi layanan latar", e)
        false
    }

    override fun onCreate() {
        super.onCreate()
        NotifyCenter.createChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!goForeground()) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (!started) {
            started = true
            handler.post(tick)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }
}

/** Tombol di notifikasi (Balas, Tandai dibaca, Sapa balik, Nanti), alarm cadangan, dan boot. */
class NotifyReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val c = context.applicationContext
        val roomId = intent.getStringExtra(NotifyCenter.EXTRA_ROOM)
        val roomName = intent.getStringExtra(NotifyCenter.EXTRA_ROOM_NAME).orEmpty()
        val nid = intent.getIntExtra(NotifyCenter.EXTRA_NOTIF_ID, 0)
        when (intent.action) {
            NotifyCenter.ACTION_REPLY -> {
                val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(NotifyCenter.REPLY_KEY)?.toString()?.trim()
                if (roomId == null || text.isNullOrEmpty()) { NotificationManagerCompat.from(c).cancel(nid); return }
                val pending = goAsync()
                RoomClient.send(c, roomId, text) { json ->
                    if (json?.has("id") == true) {
                        RoomClient.markRead(c, roomId, json.optLong("id"))
                        NotifyCenter.postShort(c, nid, NotifyCenter.CH_MSG, c.getString(R.string.notif_sent_fmt, roomName), text)
                    } else {
                        NotifyCenter.postShort(c, nid, NotifyCenter.CH_MSG, c.getString(R.string.notif_send_failed), RoomClient.errorText(c, json))
                    }
                    pending.finish()
                }
            }
            NotifyCenter.ACTION_READ -> {
                if (roomId != null) RoomClient.markRead(c, roomId, intent.getLongExtra(NotifyCenter.EXTRA_LAST_ID, 0L))
                NotificationManagerCompat.from(c).cancel(nid)
            }
            NotifyCenter.ACTION_GREET -> {
                if (roomId == null) return
                val pending = goAsync()
                RoomClient.greet(c, roomId) { json ->
                    val s = StreakInfo.parse(roomId, roomName, json?.takeIf { !it.has("error") })
                    if (s != null) {
                        val msg = if (s.status == "done") c.getString(R.string.streak_done_fmt, s.streak, s.partner)
                        else c.getString(R.string.streak_wait_fmt, s.partner)
                        NotifyCenter.postShort(c, nid, NotifyCenter.CH_COUPLE, c.getString(R.string.notif_greeted), msg)
                    } else {
                        NotifyCenter.postShort(c, nid, NotifyCenter.CH_COUPLE, c.getString(R.string.notif_send_failed), RoomClient.errorText(c, json))
                    }
                    pending.finish()
                }
            }
            NotifyCenter.ACTION_DISMISS -> NotificationManagerCompat.from(c).cancel(nid)
            NotifyCenter.ACTION_TICK -> {
                // Alarm cadangan tiap ±15 menit: cek sekali & coba hidupkan lagi layanan latar
                NotifyCenter.apply(c)
                val pending = goAsync()
                NotifyCenter.runOnce(c) { pending.finish() }
            }
            else -> NotifyCenter.apply(c) // boot / aplikasi diperbarui
        }
    }
}
