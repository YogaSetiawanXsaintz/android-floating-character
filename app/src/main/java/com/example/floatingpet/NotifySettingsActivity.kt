package com.example.floatingpet

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat

/**
 * Pengaturan notifikasi: saklar pesan room, Api Cinta & pasangan, update, dan
 * "Tetap aktif di latar". Juga mengingatkan izin notifikasi & izin berjalan di latar.
 */
class NotifySettingsActivity : AppCompatActivity() {

    private lateinit var body: LinearLayout
    private val askNotif = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        NotifyCenter.apply(this)
        render()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        supportActionBar?.hide()
        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(24))
        }
        setContentView(ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#0D1117"))
            addView(body)
        })
    }

    override fun onResume() {
        super.onResume()
        render() // perbarui status izin setelah kembali dari pengaturan HP
    }

    private fun render() {
        body.removeAllViews()
        body.addView(label(getString(R.string.nset_title), 22f, "#FFFFFF", true))
        body.addView(label(getString(R.string.nset_desc), 13f, "#8B949E").apply { setPadding(0, dp(6), 0, dp(8)) })

        // Izin notifikasi Android 13+
        if (!NotifyCenter.canPost(this)) {
            body.addView(warn(getString(R.string.nset_perm_off), getString(R.string.nset_perm_btn)) {
                if (Build.VERSION.SDK_INT >= 33 &&
                    ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                ) {
                    askNotif.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    openAppNotifSettings()
                }
            })
        }

        body.addView(toggle(NotifyCenter.KEY_MSG, getString(R.string.nset_msg), getString(R.string.nset_msg_desc)))
        body.addView(toggle(NotifyCenter.KEY_COUPLE, getString(R.string.nset_couple), getString(R.string.nset_couple_desc)))
        // Kirim gerakan ke pasangan
        body.addView(toggle(Gestures.KEY_RECEIVE, getString(R.string.gset_receive), getString(R.string.gset_receive_desc)))
        body.addView(toggle(Gestures.KEY_QUIET, getString(R.string.gset_quiet), getString(R.string.gset_quiet_desc), def = false))
        body.addView(toggle(NotifyCenter.KEY_UPDATE, getString(R.string.nset_update), getString(R.string.nset_update_desc)))
        body.addView(toggle(NotifyCenter.KEY_BACKGROUND, getString(R.string.nset_bg), getString(R.string.nset_bg_desc)))

        // Izin berjalan di latar (optimasi baterai)
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        if (NotifyCenter.isOn(this, NotifyCenter.KEY_BACKGROUND) && !pm.isIgnoringBatteryOptimizations(packageName)) {
            body.addView(warn(getString(R.string.nset_battery), getString(R.string.nset_battery_btn)) { askIgnoreBattery() })
        }
        body.addView(label(getString(R.string.nset_oem_tip), 12f, "#8B949E").apply { setPadding(0, dp(14), 0, 0) })
        body.addView(label(getString(R.string.nset_pet_note), 12f, "#8B949E").apply { setPadding(0, dp(10), 0, 0) })
    }

    private fun toggle(key: String, title: String, desc: String, def: Boolean = true): LinearLayout {
        val row = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(12), dp(10), dp(12))
            background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(Color.parseColor("#161B22")) }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(10) }
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(label(title, 15f, "#FFFFFF", true))
        texts.addView(label(desc, 12f, "#8B949E").apply { setPadding(0, dp(2), 0, 0) })
        row.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val sw = SwitchCompat(this).apply {
            isChecked = NotifyCenter.isOn(this@NotifySettingsActivity, key, def)
            setOnCheckedChangeListener { _, on ->
                NotifyCenter.setOn(this@NotifySettingsActivity, key, on)
                if (on && !NotifyCenter.canPost(this@NotifySettingsActivity) && Build.VERSION.SDK_INT >= 33) {
                    askNotif.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                body.post { render() }
            }
        }
        row.addView(sw)
        row.setOnClickListener { sw.toggle() }
        return row
    }

    private fun warn(text: String, button: String, onClick: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(12), dp(14), dp(12))
        background = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(Color.parseColor("#2A1F0D"))
            setStroke(dp(1), Color.parseColor("#FF8A3D"))
        }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(10) }
        addView(label(text, 13f, "#FFD8B0"))
        addView(label(button, 14f, "#FF8A3D", true).apply {
            setPadding(0, dp(8), 0, 0)
            setOnClickListener { onClick() }
        })
    }

    @SuppressLint("BatteryLife")
    private fun askIgnoreBattery() {
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            try { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (ignored: Exception) {}
        }
    }

    private fun openAppNotifSettings() {
        try {
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        } catch (e: Exception) {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
    }

    private fun label(text: String, size: Float, color: String, bold: Boolean = false) = TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(Color.parseColor(color))
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
