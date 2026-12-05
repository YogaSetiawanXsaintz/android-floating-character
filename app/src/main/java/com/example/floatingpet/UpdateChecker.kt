package com.example.floatingpet

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Cek update otomatis dari GitHub Releases.
 *
 * Setiap push ke main, GitHub Actions membuat Release "v1.<nomor>" berisi YourFriends.apk
 * (bertanda tangan kunci tetap). Aplikasi membandingkan nomor itu dengan versinya sendiri;
 * bila lebih baru, muncul kotak "Update tersedia" -> unduh di dalam aplikasi -> layar pasang Android.
 */
class UpdateChecker(private val activity: AppCompatActivity) {

    data class Release(val code: Int, val name: String, val notes: String, val apkUrl: String, val size: Long)

    private val main = Handler(Looper.getMainLooper())
    private val prefs = activity.getSharedPreferences(FloatingPetService.PREFS_NAME, Context.MODE_PRIVATE)
    private var downloadCall: Call? = null
    private var pendingInstall: File? = null

    /** manual = true dari tombol "Cek update" (selalu cek & beri tahu hasilnya). */
    fun check(manual: Boolean) {
        val now = System.currentTimeMillis()
        if (!manual && now - prefs.getLong(KEY_LAST_CHECK, 0L) < AUTO_CHECK_EVERY_MS) return
        prefs.edit().putLong(KEY_LAST_CHECK, now).apply()
        if (manual) toast(R.string.update_checking)

        val req = Request.Builder().url(LATEST_API)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "YourFriends-App")
            .build()
        http.newCall(req).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                main.post { if (manual && alive()) toast(R.string.update_failed) }
            }

            override fun onResponse(call: Call, response: Response) {
                val release = response.use { r ->
                    if (!r.isSuccessful) null else try { parse(JSONObject(r.body?.string().orEmpty())) } catch (e: Exception) { null }
                }
                main.post {
                    if (!alive()) return@post
                    when {
                        release == null -> if (manual) toast(R.string.update_none)
                        release.code <= BuildConfig.VERSION_CODE -> if (manual) toast(R.string.update_latest)
                        !manual && prefs.getInt(KEY_SKIP, 0) == release.code -> Unit // pengguna pilih "Nanti" untuk versi ini
                        else -> offer(release)
                    }
                }
            }
        })
    }

    private fun parse(o: JSONObject): Release? {
        val tag = o.optString("tag_name") // contoh: v1.95
        val code = tag.substringAfterLast('.').toIntOrNull() ?: return null
        val assets = o.optJSONArray("assets") ?: return null
        for (i in 0 until assets.length()) {
            val a = assets.getJSONObject(i)
            if (a.optString("name").endsWith(".apk")) {
                return Release(
                    code = code,
                    name = o.optString("name").ifBlank { tag },
                    notes = o.optString("body").trim(),
                    apkUrl = a.optString("browser_download_url"),
                    size = a.optLong("size")
                )
            }
        }
        return null
    }

    private fun offer(r: Release) {
        val notes = r.notes.lines().filter { it.isNotBlank() }.take(8).joinToString("\n")
        AlertDialog.Builder(activity)
            .setTitle(R.string.update_title)
            .setMessage(
                activity.getString(R.string.update_msg_fmt, "1.${r.code}", BuildConfig.VERSION_NAME) +
                    (if (notes.isNotEmpty()) "\n\n" + activity.getString(R.string.update_whats_new) + "\n" + notes else "")
            )
            .setNegativeButton(R.string.update_later) { _, _ -> prefs.edit().putInt(KEY_SKIP, r.code).apply() }
            .setPositiveButton(R.string.update_now) { _, _ -> download(r) }
            .show()
    }

    /** Unduh APK ke cache aplikasi sambil menampilkan kemajuan. */
    private fun download(r: Release) {
        val dp = activity.resources.displayMetrics.density
        val bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        val label = TextView(activity).apply { text = activity.getString(R.string.update_downloading_size, mb(r.size)) }
        val box = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((24 * dp).toInt(), (12 * dp).toInt(), (24 * dp).toInt(), 0)
            addView(label)
            addView(bar)
        }
        val dialog = AlertDialog.Builder(activity)
            .setTitle(R.string.update_downloading)
            .setView(box)
            .setCancelable(false)
            .setNegativeButton(R.string.reminder_cancel) { _, _ -> downloadCall?.cancel() }
            .show()

        val dir = File(activity.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() } // buang APK lama
        val out = File(dir, "YourFriends-${r.code}.apk")
        val call = http.newCall(Request.Builder().url(r.apkUrl).header("User-Agent", "YourFriends-App").build())
        downloadCall = call
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                main.post {
                    dialog.dismiss()
                    if (!call.isCanceled() && alive()) toast(R.string.update_failed)
                }
            }

            override fun onResponse(call: Call, response: Response) {
                val ok = response.use { resp ->
                    val body = resp.body
                    if (!resp.isSuccessful || body == null) return@use false
                    val total = body.contentLength().takeIf { it > 0 } ?: r.size
                    body.byteStream().use { input ->
                        out.outputStream().use { o ->
                            val buf = ByteArray(64 * 1024)
                            var done = 0L
                            var lastPct = -1
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                o.write(buf, 0, n)
                                done += n
                                val pct = if (total > 0) (done * 100 / total).toInt() else 0
                                if (pct != lastPct) { lastPct = pct; main.post { bar.progress = pct } }
                            }
                        }
                    }
                    true
                }
                main.post {
                    dialog.dismiss()
                    if (!alive()) return@post
                    if (ok) install(out) else toast(R.string.update_failed)
                }
            }
        })
    }

    /** Buka layar pasang Android. Android 8+ perlu izin "Pasang aplikasi tak dikenal" sekali. */
    private fun install(file: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.packageManager.canRequestPackageInstalls()) {
            pendingInstall = file
            Toast.makeText(activity, R.string.update_allow_install, Toast.LENGTH_LONG).show()
            try {
                activity.startActivity(
                    Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}"))
                )
            } catch (e: Exception) {
                pendingInstall = null
            }
            return
        }
        pendingInstall = null
        try {
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", file)
            activity.startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            toast(R.string.update_failed)
        }
    }

    /** Panggil dari onResume: lanjut pasang setelah pengguna memberi izin. */
    fun onResume() {
        val f = pendingInstall ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || activity.packageManager.canRequestPackageInstalls()) {
            if (f.exists()) install(f) else pendingInstall = null
        }
    }

    private fun alive() = !activity.isFinishing && !activity.isDestroyed

    private fun toast(res: Int) = Toast.makeText(activity, res, Toast.LENGTH_SHORT).show()

    private fun mb(bytes: Long) = if (bytes > 0) String.format(java.util.Locale.US, "%.1f MB", bytes / 1048576.0) else "APK"

    companion object {
        private const val LATEST_API =
            "https://api.github.com/repos/YogaSetiawanXsaintz/android-floating-character/releases/latest"
        private const val KEY_LAST_CHECK = "update_last_check"
        private const val KEY_SKIP = "update_skip_code"
        private const val AUTO_CHECK_EVERY_MS = 3 * 60 * 60 * 1000L // cek otomatis paling sering 3 jam sekali

        private val http = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }
}
