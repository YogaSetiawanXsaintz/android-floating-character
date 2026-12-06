package com.example.floatingpet

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import android.view.animation.DecelerateInterpolator
import org.json.JSONObject
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Api Cinta (love streak) untuk room berisi tepat 2 orang.
 * Streak bertambah setiap hari KEDUANYA menyapa karakter (hari dihitung WIB, di server).
 */
data class StreakInfo(
    val roomId: String,
    val roomName: String,
    val streak: Int,
    val best: Int,
    val status: String,        // none | pending | done | broken | lost
    val meToday: Boolean,
    val partnerToday: Boolean,
    val partner: String,
    val missed: List<String>,  // siapa yang lupa kemarin (bila broken)
    val chances: Int           // kesempatan menyalakan lagi bulan ini (maks 5)
) {
    val broken get() = status == "broken"

    companion object {
        fun parse(roomId: String, roomName: String, o: JSONObject?): StreakInfo? {
            if (o == null) return null
            val missed = o.optJSONArray("missed")
            return StreakInfo(
                roomId = roomId,
                roomName = roomName,
                streak = o.optInt("streak"),
                best = o.optInt("best"),
                status = o.optString("status", "none"),
                meToday = o.optBoolean("me_today"),
                partnerToday = o.optBoolean("partner_today"),
                partner = o.optString("partner").takeUnless { o.isNull("partner") }.orEmpty(),
                missed = (0 until (missed?.length() ?: 0)).map { missed!!.optString(it) },
                chances = o.optInt("chances", 5)
            )
        }
    }
}

/** Level Api Cinta: setiap kelipatan 30 hari warna & efek sentuh berganti. */
object StreakTier {
    data class Tier(val name: String, val color: Int, val emojis: List<String>, val effect: String)

    val TIERS = listOf(
        Tier("Percikan", Color.parseColor("#FF8A3D"), listOf("⭐", "✨"), "bintang"),
        Tier("Merah Muda", Color.parseColor("#FF5C9A"), listOf("💗", "💖", "❤️"), "hati"),
        Tier("Ungu", Color.parseColor("#A970FF"), listOf("🌸", "💮", "🌷"), "kelopak bunga"),
        Tier("Biru Es", Color.parseColor("#4FC3F7"), listOf("❄️", "💎"), "kristal salju"),
        Tier("Emas", Color.parseColor("#FFC83D"), listOf("🎆", "✨", "🌟"), "kembang api"),
        Tier("Pelangi", Color.parseColor("#39FF88"), listOf("🎉", "🌈", "🎊", "💫"), "konfeti pelangi")
    )

    val SICK = listOf("💧")

    fun index(streak: Int) = (streak / 30).coerceIn(0, TIERS.size - 1)
    fun of(streak: Int) = TIERS[index(streak)]
    fun next(streak: Int) = TIERS.getOrNull(index(streak) + 1)
}

/** Lapisan transparan berisi partikel emoji yang memancar dari tengah lalu memudar. */
class ParticleView(context: Context, emojis: List<String>, private val onDone: () -> Unit) : View(context) {

    private class P(val emoji: String, val angle: Double, val dist: Float, val size: Float, val spin: Float)

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val particles = List(14) {
        P(
            emoji = emojis[it % emojis.size],
            angle = Random.nextDouble(0.0, Math.PI * 2),
            dist = (60 + Random.nextInt(60)) * density,
            size = (16 + Random.nextInt(10)) * density,
            spin = Random.nextInt(-90, 90).toFloat()
        )
    }
    private var t = 0f

    private val anim = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 950
        interpolator = DecelerateInterpolator()
        addUpdateListener { t = it.animatedValue as Float; invalidate() }
        addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) = onDone()
        })
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        anim.start()
    }

    override fun onDetachedFromWindow() {
        anim.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        paint.alpha = (255 * (1f - t)).toInt().coerceIn(0, 255)
        for (p in particles) {
            paint.textSize = p.size * (0.7f + 0.5f * t)
            val x = cx + (cos(p.angle) * p.dist * t).toFloat()
            val y = cy + (sin(p.angle) * p.dist * t).toFloat() - 30 * density * t
            canvas.save()
            canvas.rotate(p.spin * t, x, y)
            canvas.drawText(p.emoji, x, y + paint.textSize / 3, paint)
            canvas.restore()
        }
    }
}
