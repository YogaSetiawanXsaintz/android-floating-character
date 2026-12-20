package com.example.floatingpet

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Catatan error untuk mencari tahu kenapa aplikasi / karakter tiba-tiba hilang.
 *
 * Dua sumber:
 *  1. Crash biasa (Kotlin/Java) — dicatat langsung saat terjadi.
 *  2. Alasan proses dimatikan dari Android 11+ (ApplicationExitInfo): kehabisan memori,
 *     aplikasi macet (ANR), crash di mesin grafis (native), dimatikan sistem/penghemat baterai.
 *     Yang ini tidak tertangkap oleh pencatat crash biasa.
 *
 * Hanya berisi info teknis (versi, model HP, jejak error); tidak ada data pribadi.
 */
object CrashLog {
    private const val PREFS = "crash_log"
    private const val KEY_LOG = "entries"
    private const val KEY_SEEN_EXIT = "seen_exit_ts"
    private const val KEY_UNREAD = "unread"
    private const val KEY_QUEUE = "queue" // laporan yang belum terkirim ke server
    private const val SEP = "\n\n━━━━━━━━━━\n\n"
    private const val MAX_ENTRIES = 6

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun install(ctx: Context) {
        val app = ctx.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                add(app, "CRASH (thread ${t.name})", Log.getStackTraceString(e).take(3500), sync = true)
            } catch (ignored: Throwable) {
            }
            previous?.uncaughtException(t, e)
        }
    }

    private fun header(kind: String, at: Long) =
        "[$kind] " + SimpleDateFormat("dd MMM HH:mm:ss", Locale("id")).format(Date(at)) +
            " · v${BuildConfig.VERSION_NAME} · ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"

    private fun add(ctx: Context, kind: String, detail: String, at: Long = System.currentTimeMillis(), sync: Boolean = false) {
        val p = prefs(ctx)
        val old = p.getString(KEY_LOG, "").orEmpty().split(SEP).filter { it.isNotBlank() }
        val entries = (listOf(header(kind, at) + "\n" + detail) + old).take(MAX_ENTRIES)
        val q = try { JSONArray(p.getString(KEY_QUEUE, "[]")) } catch (e: Exception) { JSONArray() }
        q.put(JSONObject().put("kind", kind).put("detail", header(kind, at) + "\n" + detail))
        while (q.length() > 10) q.remove(0)
        val ed = p.edit().putString(KEY_LOG, entries.joinToString(SEP)).putBoolean(KEY_UNREAD, true)
            .putString(KEY_QUEUE, q.toString())
        if (sync) ed.commit() else ed.apply()
    }

    /** Ambil alasan proses mati sebelumnya (Android 11+). Panggil saat aplikasi dibuka. */
    fun collectExitReasons(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
        try {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val list = am.getHistoricalProcessExitReasons(ctx.packageName, 0, 10)
            val p = prefs(ctx)
            val seen = p.getLong(KEY_SEEN_EXIT, 0L)
            var newest = seen
            // dari yang lama ke yang baru supaya urutan catatan benar
            for (info in list.sortedBy { it.timestamp }) {
                if (info.timestamp <= seen) continue
                newest = maxOf(newest, info.timestamp)
                val kind = reasonName(info.reason) ?: continue // keluar normal: abaikan
                if (info.reason == ApplicationExitInfo.REASON_CRASH) continue // sudah dicatat oleh install()
                val sb = StringBuilder()
                sb.append(info.description ?: "-")
                sb.append("\nproses: ").append(info.processName)
                sb.append(" · importance ").append(info.importance)
                sb.append(" · memori ").append(info.pss / 1024).append(" MB")
                if (info.reason == ApplicationExitInfo.REASON_ANR || info.reason == ApplicationExitInfo.REASON_CRASH_NATIVE) {
                    try {
                        info.traceInputStream?.bufferedReader()?.use { r ->
                            val txt = r.readText()
                            sb.append("\n").append(txt.take(2500))
                        }
                    } catch (ignored: Throwable) {
                    }
                }
                add(ctx, kind, sb.toString(), info.timestamp)
            }
            if (newest > seen) p.edit().putLong(KEY_SEEN_EXIT, newest).apply()
        } catch (e: Throwable) {
            Log.w("CrashLog", "gagal membaca alasan keluar", e)
        }
    }

    private fun reasonName(r: Int): String? = when (r) {
        ApplicationExitInfo.REASON_CRASH -> "CRASH"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "CRASH NATIVE (grafis/WebView)"
        ApplicationExitInfo.REASON_ANR -> "MACET (ANR)"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "KEHABISAN MEMORI"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "PEMAKAIAN BERLEBIH"
        ApplicationExitInfo.REASON_SIGNALED -> "DIMATIKAN SISTEM (signal)"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "GAGAL MULAI"
        ApplicationExitInfo.REASON_DEPENDENCY_DIED -> "KOMPONEN MATI"
        ApplicationExitInfo.REASON_OTHER -> "LAINNYA"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "DIHENTIKAN PAKSA (pembersih RAM / paksa berhenti)"
        ApplicationExitInfo.REASON_USER_STOPPED -> "DIHENTIKAN PENGGUNA"
        // USER_REQUESTED, USER_STOPPED, EXIT_SELF, PERMISSION_CHANGE, PACKAGE_UPDATED: normal
        else -> null
    }

    @Volatile private var sending = false

    /** Kirim laporan yang tertunda ke server (otomatis, tanpa data pribadi). */
    fun flush(ctx: Context) {
        val app = ctx.applicationContext
        if (sending) return
        val p = prefs(app)
        if (!p.getBoolean("queue_init", false)) {
            // catatan dari versi sebelumnya (sebelum ada kirim otomatis) ikut dikirim sekali
            val q0 = JSONArray()
            text(app).split(SEP).filter { it.isNotBlank() }.take(MAX_ENTRIES).reversed().forEach {
                q0.put(JSONObject().put("kind", it.substringAfter("[").substringBefore("]")).put("detail", it))
            }
            p.edit().putString(KEY_QUEUE, q0.toString()).putBoolean("queue_init", true).commit()
        }
        val q = try { JSONArray(p.getString(KEY_QUEUE, "[]")) } catch (e: Exception) { JSONArray() }
        if (q.length() == 0) return
        val item = q.optJSONObject(0) ?: run { p.edit().putString(KEY_QUEUE, "[]").apply(); return }
        sending = true
        val body = JSONObject()
            .put("p_ver", BuildConfig.VERSION_CODE)
            .put("p_sdk", Build.VERSION.SDK_INT)
            .put("p_device", "${Build.MANUFACTURER} ${Build.MODEL}")
            .put("p_kind", item.optString("kind"))
            .put("p_detail", item.optString("detail"))
        RoomClient.rpc("app_crash_report", body) { r ->
            sending = false
            if (r != null && r.optBoolean("ok", false)) {
                val now = try { JSONArray(p.getString(KEY_QUEUE, "[]")) } catch (e: Exception) { JSONArray() }
                if (now.length() > 0) now.remove(0)
                p.edit().putString(KEY_QUEUE, now.toString()).apply()
                if (now.length() > 0) flush(app)
            }
        }
    }

    /** Catatan tambahan (mis. layanan karakter dihentikan sistem). */
    fun note(ctx: Context, kind: String, detail: String) = add(ctx, kind, detail, sync = true)

    fun text(ctx: Context): String = prefs(ctx).getString(KEY_LOG, "").orEmpty()
    fun hasUnread(ctx: Context) = prefs(ctx).getBoolean(KEY_UNREAD, false) && text(ctx).isNotBlank()
    fun markRead(ctx: Context) = prefs(ctx).edit().putBoolean(KEY_UNREAD, false).apply()
    fun clear(ctx: Context) = prefs(ctx).edit().remove(KEY_LOG).putBoolean(KEY_UNREAD, false).apply()
}
