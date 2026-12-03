package com.example.floatingpet

import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.security.MessageDigest

/**
 * Halaman "Pengaturan Chat AI" (khusus OpenRouter) yang dikunci PIN 4 angka.
 *
 * - Pertama kali dibuka: buat PIN baru (diketik 2x untuk konfirmasi).
 * - Berikutnya: harus memasukkan PIN untuk melihat/mengubah pengaturan.
 * - Isi kolom API key, alamat & model disembunyikan (titik-titik) tapi tetap teks biasa.
 * - Halaman langsung tertutup (terkunci lagi) begitu ditinggalkan.
 *
 * PIN disimpan sebagai hash SHA-256 (bukan angka aslinya).
 * Lupa PIN? Ketuk "Lupa PIN?" -> PIN direset. Demi keamanan, API key, alamat & model
 * ikut dihapus, lalu buat PIN baru dan isi ulang API key.
 */
class AiSettingsActivity : AppCompatActivity() {

    private enum class PinMode { ENTER, CREATE, CONFIRM }

    private lateinit var pinPanel: View
    private lateinit var settingsPanel: View
    private lateinit var tvPinTitle: TextView
    private lateinit var tvPinMessage: TextView
    private lateinit var tvForgotPin: TextView
    private lateinit var pinDots: List<View>
    private lateinit var etApiKey: EditText
    private lateinit var etBaseUrl: EditText
    private lateinit var etModel: EditText

    private var pinMode = PinMode.ENTER
    private var typedPin = ""
    private var firstPin = ""
    private var unlocked = false

    private val prefs by lazy {
        getSharedPreferences(FloatingPetService.PREFS_NAME, MODE_PRIVATE)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_ai_settings)
        title = getString(R.string.ai_settings_title)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        pinPanel = findViewById(R.id.pin_panel)
        settingsPanel = findViewById(R.id.settings_panel)
        tvPinTitle = findViewById(R.id.tv_pin_title)
        tvPinMessage = findViewById(R.id.tv_pin_message)
        tvForgotPin = findViewById(R.id.tv_forgot_pin)
        tvForgotPin.setOnClickListener { confirmResetPin() }
        pinDots = listOf(
            findViewById(R.id.pin_dot_1), findViewById(R.id.pin_dot_2),
            findViewById(R.id.pin_dot_3), findViewById(R.id.pin_dot_4)
        )
        etApiKey = findViewById(R.id.et_api_key)
        etBaseUrl = findViewById(R.id.et_base_url)
        etModel = findViewById(R.id.et_model)
        findViewById<Button>(R.id.btn_save_ai).setOnClickListener { saveSettings() }

        buildKeypad(findViewById(R.id.keypad))

        // Belum punya PIN -> buat dulu; sudah punya -> minta PIN
        pinMode = if (prefs.getString(KEY_PIN_HASH, null).isNullOrEmpty()) PinMode.CREATE else PinMode.ENTER
        showPinPanel()
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    /** Begitu halaman ditinggalkan (pindah aplikasi / layar mati), langsung tutup = terkunci lagi. */
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) finish()
    }

    // =====================================================================
    // PIN
    // =====================================================================

    /** Keypad 3x4: 1-9, (kosong), 0, hapus. Dibuat dari kode agar layout tetap ringkas. */
    private fun buildKeypad(container: LinearLayout) {
        val keys = listOf("1", "2", "3", "4", "5", "6", "7", "8", "9", "", "0", "⌫")
        val dp = resources.displayMetrics.density
        keys.chunked(3).forEach { rowKeys ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            rowKeys.forEach { key ->
                val button = Button(this).apply {
                    text = key
                    textSize = 22f
                    setTextColor(Color.WHITE)
                    setBackgroundResource(R.drawable.bg_chat_input)
                    visibility = if (key.isEmpty()) View.INVISIBLE else View.VISIBLE
                    setOnClickListener { onKeyPressed(key) }
                }
                row.addView(
                    button,
                    LinearLayout.LayoutParams(0, (60 * dp).toInt(), 1f).apply {
                        setMargins((6 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt(), (6 * dp).toInt())
                    }
                )
            }
            container.addView(row)
        }
    }

    private fun onKeyPressed(key: String) {
        if (key == "⌫") {
            typedPin = typedPin.dropLast(1)
        } else if (typedPin.length < PIN_LENGTH) {
            typedPin += key
        }
        tvPinMessage.text = ""
        updateDots()
        if (typedPin.length == PIN_LENGTH) {
            // Jeda singkat agar titik ke-4 sempat terlihat
            tvPinTitle.postDelayed({ onPinComplete(typedPin) }, 150)
        }
    }

    private fun onPinComplete(pin: String) {
        when (pinMode) {
            PinMode.CREATE -> {
                firstPin = pin
                pinMode = PinMode.CONFIRM
                showPinPanel()
            }
            PinMode.CONFIRM -> {
                if (pin == firstPin) {
                    prefs.edit().putString(KEY_PIN_HASH, hash(pin)).apply()
                    Toast.makeText(this, getString(R.string.pin_created), Toast.LENGTH_SHORT).show()
                    showSettingsPanel()
                } else {
                    pinMode = PinMode.CREATE
                    showPinPanel(getString(R.string.pin_mismatch))
                }
            }
            PinMode.ENTER -> {
                if (hash(pin) == prefs.getString(KEY_PIN_HASH, null)) {
                    showSettingsPanel()
                } else {
                    showPinPanel(getString(R.string.pin_wrong))
                }
            }
        }
    }

    private fun showPinPanel(message: String = "") {
        typedPin = ""
        updateDots()
        tvPinTitle.text = getString(
            when (pinMode) {
                PinMode.ENTER -> R.string.pin_enter
                PinMode.CREATE -> R.string.pin_create
                PinMode.CONFIRM -> R.string.pin_confirm
            }
        )
        tvPinMessage.text = message
        // "Lupa PIN?" hanya muncul saat diminta memasukkan PIN yang sudah ada
        tvForgotPin.visibility = if (pinMode == PinMode.ENTER) View.VISIBLE else View.GONE
        pinPanel.visibility = View.VISIBLE
        settingsPanel.visibility = View.GONE
    }

    /**
     * Lupa PIN: reset PIN. Supaya orang lain tidak bisa memakai fitur ini untuk
     * mengintip API key, API key + alamat + model ikut dihapus.
     */
    private fun confirmResetPin() {
        AlertDialog.Builder(this)
            .setTitle(R.string.pin_reset_title)
            .setMessage(R.string.pin_reset_message)
            .setPositiveButton(R.string.pin_reset_confirm) { _, _ ->
                prefs.edit()
                    .remove(KEY_PIN_HASH)
                    .remove(FloatingPetService.KEY_API_KEY)
                    .remove(FloatingPetService.KEY_BASE_URL)
                    .remove(FloatingPetService.KEY_MODEL)
                    .apply()
                Toast.makeText(this, getString(R.string.pin_reset_done), Toast.LENGTH_LONG).show()
                pinMode = PinMode.CREATE
                showPinPanel()
            }
            .setNegativeButton(R.string.reminder_cancel, null)
            .show()
    }

    private fun updateDots() {
        pinDots.forEachIndexed { i, dot ->
            dot.setBackgroundResource(if (i < typedPin.length) R.drawable.bg_pin_dot_on else R.drawable.bg_pin_dot_off)
        }
    }

    private fun hash(pin: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(("floatingpet:$pin").toByteArray())
            .joinToString("") { "%02x".format(it) }

    // =====================================================================
    // Pengaturan OpenRouter
    // =====================================================================

    private fun showSettingsPanel() {
        unlocked = true
        etApiKey.setText(prefs.getString(FloatingPetService.KEY_API_KEY, "").orEmpty())
        etBaseUrl.setText(FloatingPetService.resolveBaseUrl(this))
        etModel.setText(FloatingPetService.resolveModel(this))
        pinPanel.visibility = View.GONE
        settingsPanel.visibility = View.VISIBLE
    }

    private fun saveSettings() {
        if (!unlocked) return
        val key = etApiKey.text.toString().filter { it in '!'..'~' }
        // Kolom kosong = pakai bawaan OpenRouter
        val baseUrl = etBaseUrl.text.toString().trim().ifEmpty { FloatingPetService.OPENROUTER_BASE_URL }
        val model = etModel.text.toString().trim().ifEmpty { FloatingPetService.OPENROUTER_MODEL }

        if (!baseUrl.startsWith("https://") && !baseUrl.startsWith("http://")) {
            etBaseUrl.error = getString(R.string.base_url_invalid)
            return
        }

        prefs.edit()
            .putString(FloatingPetService.KEY_API_KEY, key)
            .putString(FloatingPetService.KEY_BASE_URL, baseUrl)
            .putString(FloatingPetService.KEY_MODEL, model)
            .apply()

        etApiKey.setText(key)
        etBaseUrl.setText(baseUrl)
        etModel.setText(model)
        currentFocus?.let {
            (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager)
                .hideSoftInputFromWindow(it.windowToken, 0)
            it.clearFocus()
        }
        Toast.makeText(
            this,
            getString(if (key.isEmpty()) R.string.api_key_cleared else R.string.api_key_saved),
            Toast.LENGTH_SHORT
        ).show()
    }

    companion object {
        private const val PIN_LENGTH = 4
        private const val KEY_PIN_HASH = "ai_settings_pin_hash"
    }
}
