package com.example.floatingpet

import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.ImageView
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
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Cek & pasang update dari GitHub Releases.
 *
 * Setiap push ke main, GitHub Actions membuat Release "v1.<nomor>" berisi YourFriends.apk
 * (bertanda tangan kunci tetap). Bila nomornya lebih besar dari versi terpasang:
 *  - menu utama menampilkan banner "Update tersedia" (lewat [onAvailable])
 *  - kotak update muncul dari bawah: versi lama -> baru, ukuran, yang baru, data aman
 *  - APK diunduh di dalam kotak itu, dicek keutuhannya, lalu layar pasang Android dibuka
 * NotifyCenter memakai [fetchLatest] untuk notifikasi update di latar.
 */
class UpdateChecker(private val activity: AppCompatActivity) {

    data class Release(val code: Int, val name: String, val notes: String, val apkUrl: String, val size: Long)

    private val main = Handler(Looper.getMainLooper())
    private val prefs = activity.getSharedPreferences(FloatingPetService.PREFS_NAME, Context.MODE_PRIVATE)
    private var downloadCall: Call? = null
    private var pendingInstall: File? = null
    private var sheet: Dialog? = null
    private var lastRelease: Release? = null

    /** Dipanggil saat diketahui ada / tidak ada update (untuk banner di menu utama). */
    var onAvailable: ((Release?) -> Unit)? = null

    /** manual = true dari tulisan "Cek update", banner, atau notifikasi update. */
    fun check(manual: Boolean) {
        val now = System.currentTimeMillis()
        if (!manual && now - prefs.getLong(KEY_LAST_CHECK, 0L) < AUTO_CHECK_EVERY_MS) {
            // Belum waktunya cek ke server: pakai hasil terakhir untuk banner
            val c = cached(activity)?.takeIf { it.code > BuildConfig.VERSION_CODE }
            lastRelease = c
            onAvailable?.invoke(c)
            return
        }
        prefs.edit().putLong(KEY_LAST_CHECK, now).apply()
        if (manual) toast(R.string.update_checking)
        fetchLatest(activity) { release, failed ->
            if (!alive()) return@fetchLatest
            val newer = release?.takeIf { it.code > BuildConfig.VERSION_CODE }
            lastRelease = newer
            onAvailable?.invoke(newer)
            when {
                failed -> if (manual) toast(R.string.update_failed)
                newer == null -> if (manual) toast(if (release == null) R.string.update_none else R.string.update_latest)
                manual || prefs.getInt(KEY_SKIP, 0) != newer.code -> offer(newer)
            }
        }
    }

    /** Buka kotak update untuk rilis yang sudah ditemukan (dari banner). */
    fun showAvailable() {
        val r = lastRelease
        if (r != null) offer(r) else check(manual = true)
    }

    // ---------------- Kotak update (muncul dari bawah) ----------------

    private fun offer(r: Release) {
        if (sheet?.isShowing == true || downloadCall != null) return // cegah kotak / unduhan dobel
        val d = activity.resources.displayMetrics.density
        fun px(v: Int) = (v * d).toInt()

        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(18), px(18), px(18), px(16))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#161B22"))
                val r22 = px(22).toFloat()
                cornerRadii = floatArrayOf(r22, r22, r22, r22, 0f, 0f, 0f, 0f)
                setStroke(px(2), Color.parseColor("#00E5FF"))
            }
        }

        // Kepala: ikon + judul + versi lama -> baru + ukuran
        val head = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
        head.addView(ImageView(activity).apply {
            setImageResource(R.drawable.pet)
            background = GradientDrawable().apply { cornerRadius = px(12).toFloat(); setStroke(px(2), Color.parseColor("#00E5FF")) }
            setPadding(px(4), px(4), px(4), px(4))
        }, LinearLayout.LayoutParams(px(48), px(48)))
        val titles = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(px(12), 0, 0, 0) }
        titles.addView(text(activity.getString(R.string.update_title), 17f, "#FFFFFF", true))
        titles.addView(text(activity.getString(R.string.update_versions_fmt, BuildConfig.VERSION_NAME, "1.${r.code}", mb(r.size)), 12f, "#8B949E"))
        head.addView(titles)
        root.addView(head)

        // Yang baru
        val notes = cleanNotes(r.notes)
        if (notes.isNotEmpty()) {
            root.addView(text(activity.getString(R.string.update_whats_new), 12f, "#8B949E").apply { setPadding(0, px(14), 0, px(4)) })
            notes.forEach { root.addView(text("•  $it", 13f, "#E6EDF3").apply { setPadding(0, px(2), 0, px(2)) }) }
        }

        // Jaminan data aman
        root.addView(text(activity.getString(R.string.update_safe_note), 12f, "#8B949E").apply {
            background = GradientDrawable().apply { cornerRadius = px(10).toFloat(); setColor(Color.parseColor("#0D1117")) }
            setPadding(px(10), px(8), px(10), px(8))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = px(12) })

        // Bagian bawah: tombol, lalu berganti jadi progres unduhan
        val bottom = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(0, px(10), 0, 0) }
        root.addView(bottom)

        val dialog = Dialog(activity)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setContentView(root)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
        }
        dialog.setOnDismissListener { if (sheet === dialog) sheet = null }
        sheet = dialog

        bottom.addView(button(activity.getString(R.string.update_now), true) { download(r, dialog, bottom) })
        bottom.addView(button(activity.getString(R.string.update_later), false) {
            prefs.edit().putInt(KEY_SKIP, r.code).apply()
            dialog.dismiss()
        })
        dialog.show()
    }

    /** Unduh APK di dalam kotak update sambil menampilkan kemajuan. */
    private fun download(r: Release, dialog: Dialog, bottom: LinearLayout) {
        if (downloadCall != null) return
        dialog.setCancelable(false)
        val bar = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply { max = 100 }
        val status = text(activity.getString(R.string.update_downloading_size, "0%", mb(r.size)), 12f, "#8B949E")
        bottom.removeAllViews()
        bottom.addView(text(activity.getString(R.string.update_downloading), 13f, "#FFFFFF"))
        bottom.addView(bar)
        bottom.addView(status)
        bottom.addView(button(activity.getString(R.string.reminder_cancel), false) { downloadCall?.cancel() })

        val dir = File(activity.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() } // buang APK lama
        val out = File(dir, "YourFriends-${r.code}.apk")
        val part = File(dir, "YourFriends-${r.code}.part") // ditulis dulu ke file sementara
        val call = http.newCall(Request.Builder().url(r.apkUrl).header("User-Agent", "YourFriends-App").build())
        downloadCall = call
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                main.post {
                    downloadCall = null
                    dialog.dismiss()
                    if (!call.isCanceled() && alive()) showBroken(r)
                }
            }

            override fun onResponse(call: Call, response: Response) {
                val ok = try {
                    response.use { resp ->
                        val body = resp.body
                        if (!resp.isSuccessful || body == null) return@use false
                        val total = body.contentLength().takeIf { it > 0 } ?: r.size
                        body.byteStream().use { input ->
                            part.outputStream().use { o ->
                                val buf = ByteArray(64 * 1024)
                                var done = 0L
                                var lastPct = -1
                                while (true) {
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    o.write(buf, 0, n)
                                    done += n
                                    val pct = if (total > 0) (done * 100 / total).toInt() else 0
                                    if (pct != lastPct) {
                                        lastPct = pct
                                        val label = mb(done) + " / " + mb(r.size)
                                        main.post {
                                            bar.progress = pct
                                            status.text = activity.getString(R.string.update_downloading_size, "$pct%", label)
                                        }
                                    }
                                }
                            }
                        }
                        part.renameTo(out)
                    }
                } catch (e: Exception) {
                    false // sinyal putus di tengah jalan, dll.
                }
                // Pastikan file utuh & benar-benar APK Your Friends sebelum diserahkan ke Android
                val valid = ok && isValidApk(out, r.size)
                main.post {
                    downloadCall = null
                    if (!alive()) return@post
                    if (valid) {
                        bottom.removeAllViews()
                        bottom.addView(text(activity.getString(R.string.update_verified), 13f, "#39FF88"))
                        main.postDelayed({
                            dialog.dismiss()
                            if (alive()) install(out)
                        }, 700)
                    } else {
                        dialog.dismiss()
                        out.delete(); part.delete()
                        showBroken(r)
                    }
                }
            }
        })
    }

    /** Cek ukuran, tanda "PK" (format zip), dan isi paket (nama aplikasi harus sama). */
    private fun isValidApk(file: File, expectedSize: Long): Boolean {
        if (!file.exists() || file.length() < 100_000) return false
        if (expectedSize > 0 && file.length() != expectedSize) return false
        val head = ByteArray(2)
        file.inputStream().use { if (it.read(head) != 2) return false }
        if (head[0] != 'P'.code.toByte() || head[1] != 'K'.code.toByte()) return false
        val info = try { activity.packageManager.getPackageArchiveInfo(file.path, 0) } catch (e: Exception) { null }
        return info != null && info.packageName == activity.packageName
    }

    /** Unduhan gagal / rusak: tawarkan coba lagi atau unduh lewat browser. */
    private fun showBroken(r: Release) {
        AlertDialog.Builder(activity)
            .setTitle(R.string.update_broken_title)
            .setMessage(R.string.update_broken_msg)
            .setNeutralButton(R.string.update_close, null)
            .setNegativeButton(R.string.update_browser) { _, _ ->
                try {
                    activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(BROWSER_URL)))
                } catch (e: Exception) {
                    toast(R.string.update_failed)
                }
            }
            .setPositiveButton(R.string.update_retry) { _, _ -> offer(r) }
            .show()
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

    // ---------------- Bantuan tampilan ----------------

    private fun text(s: String, size: Float, color: String, bold: Boolean = false) = TextView(activity).apply {
        text = s
        textSize = size
        setTextColor(Color.parseColor(color))
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun button(label: String, primary: Boolean, onClick: () -> Unit): View {
        val d = activity.resources.displayMetrics.density
        return TextView(activity).apply {
            text = label
            textSize = 14f
            gravity = Gravity.CENTER
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.parseColor(if (primary) "#0D1117" else "#C9D1D9"))
            background = GradientDrawable().apply {
                cornerRadius = 12 * d
                if (primary) {
                    setColor(Color.parseColor("#00E5FF"))
                } else {
                    setColor(Color.TRANSPARENT)
                    setStroke((1 * d).toInt(), Color.parseColor("#30363D"))
                }
            }
            setPadding(0, (11 * d).toInt(), 0, (11 * d).toInt())
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = (8 * d).toInt() }
            setOnClickListener { onClick() }
        }
    }

    private fun alive() = !activity.isFinishing && !activity.isDestroyed

    private fun toast(res: Int) = Toast.makeText(activity, res, Toast.LENGTH_SHORT).show()

    companion object {
        private const val LATEST_API =
            "https://api.github.com/repos/YogaSetiawanXsaintz/android-floating-character/releases/latest"
        private const val BROWSER_URL =
            "https://github.com/YogaSetiawanXsaintz/android-floating-character/releases/latest/download/YourFriends.apk"
        private const val KEY_LAST_CHECK = "update_last_check"
        private const val KEY_SKIP = "update_skip_code"
        private const val KEY_CACHE = "update_cache" // rilis terakhir yang ditemukan (JSON)
        private const val AUTO_CHECK_EVERY_MS = 3 * 60 * 60 * 1000L // cek otomatis paling sering 3 jam sekali

        private val http = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
        private val mainHandler = Handler(Looper.getMainLooper())

        /** Ambil rilis terbaru dari GitHub. cb(rilis, gagal) dipanggil di main thread. */
        fun fetchLatest(context: Context, cb: (Release?, Boolean) -> Unit) {
            val app = context.applicationContext
            val req = Request.Builder().url(LATEST_API)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "YourFriends-App")
                .build()
            http.newCall(req).enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    mainHandler.post { cb(null, true) }
                }

                override fun onResponse(call: Call, response: Response) {
                    val release = response.use { r ->
                        if (!r.isSuccessful) null
                        else try { parse(JSONObject(r.body?.string().orEmpty())) } catch (e: Exception) { null }
                    }
                    release?.let { save(app, it) }
                    mainHandler.post { cb(release, false) }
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

        private fun save(context: Context, r: Release) {
            context.getSharedPreferences(FloatingPetService.PREFS_NAME, Context.MODE_PRIVATE).edit().putString(
                KEY_CACHE,
                JSONObject().put("code", r.code).put("name", r.name).put("notes", r.notes)
                    .put("url", r.apkUrl).put("size", r.size).toString()
            ).apply()
        }

        /** Rilis terakhir yang pernah ditemukan (tanpa internet). */
        fun cached(context: Context): Release? = try {
            context.getSharedPreferences(FloatingPetService.PREFS_NAME, Context.MODE_PRIVATE)
                .getString(KEY_CACHE, null)?.let { JSONObject(it) }?.let {
                    Release(it.optInt("code"), it.optString("name"), it.optString("notes"), it.optString("url"), it.optLong("size"))
                }
        } catch (e: Exception) {
            null
        }

        /** Catatan rilis -> daftar poin pendek (tanpa baris kosong / judul merge / atribusi). */
        fun cleanNotes(notes: String): List<String> = notes.lines()
            .map { it.trim().trimStart('-', '*', '•', ' ') }
            .filter {
                it.isNotBlank() && !it.startsWith("Merge pull request") &&
                    !it.startsWith("Co-Authored") && !it.startsWith("Claude-Session") && !it.startsWith("http")
            }
            .take(6)

        fun mb(bytes: Long): String =
            if (bytes > 0) String.format(Locale("id"), "%.1f MB", bytes / 1048576.0) else "APK"
    }
}
