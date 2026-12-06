package com.example.floatingpet

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Papan Tulis Kecil: area corat-coret dengan jari.
 *
 * Coretan disimpan sebagai garis vektor (bukan gambar), jadi data yang dikirim
 * ke pasangan sangat kecil (hemat kuota & baterai). Format teks:
 *   "RRGGBB:x,y,x,y,...;RRGGBB:x,y,..."
 * dengan x,y = 0..999 relatif terhadap lebar/tinggi papan (rasio tetap 4:3).
 */
class BoardView(context: Context) : View(context) {

    private class Stroke(val color: Int, val pts: MutableList<Int> = mutableListOf())

    private val strokes = mutableListOf<Stroke>()
    private var encodedLength = 0
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private var lastX = -1f
    private var lastY = -1f

    var penColor: Int = Color.parseColor("#2D2230")

    /** Dipanggil setiap kali papan disentuh (untuk mereset timer tidur karakter). */
    var onTouched: (() -> Unit)? = null

    val isEmpty: Boolean get() = strokes.isEmpty()

    fun clear() {
        strokes.clear()
        encodedLength = 0
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, (w * 3f / 4f).roundToInt())
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (width == 0 || height == 0) return false
        onTouched?.invoke()
        val x = event.x.coerceIn(0f, width - 1f)
        val y = event.y.coerceIn(0f, height - 1f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                if (encodedLength > MAX_ENCODED - 40) return true // papan penuh
                strokes.add(Stroke(penColor))
                encodedLength += 8
                addPoint(x, y)
            }
            MotionEvent.ACTION_MOVE -> {
                // Lewati titik yang terlalu rapat supaya data tetap kecil
                if (abs(x - lastX) + abs(y - lastY) >= MIN_STEP_PX) addPoint(x, y)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                addPoint(x, y)
                lastX = -1f; lastY = -1f
            }
        }
        invalidate()
        return true
    }

    private fun addPoint(x: Float, y: Float) {
        val s = strokes.lastOrNull() ?: return
        if (encodedLength > MAX_ENCODED - 10) return
        val nx = (x / width * 999).roundToInt()
        val ny = (y / height * 999).roundToInt()
        val n = s.pts.size
        if (n >= 2 && s.pts[n - 2] == nx && s.pts[n - 1] == ny) return
        s.pts.add(nx); s.pts.add(ny)
        encodedLength += nx.toString().length + ny.toString().length + 2
        lastX = x; lastY = y
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(PAPER)
        drawStrokes(canvas, strokes.map { it.color to it.pts.toIntArray() }, width, height, paint)
    }

    /** Ubah coretan menjadi teks ringkas untuk dikirim ke server. */
    fun encode(): String = strokes.filter { it.pts.size >= 2 }.joinToString(";") { s ->
        String.format("%06X", s.color and 0xFFFFFF) + ":" + s.pts.joinToString(",")
    }

    companion object {
        const val MAX_ENCODED = 11_500
        private const val MIN_STEP_PX = 6f
        val PAPER: Int = Color.parseColor("#FFF7B8")

        /** Baca teks coretan dari pasangan. Data rusak dilewati, tidak membuat crash. */
        fun decode(raw: String?): List<Pair<Int, IntArray>> {
            if (raw.isNullOrBlank()) return emptyList()
            return raw.split(";").mapNotNull { part ->
                try {
                    val i = part.indexOf(':')
                    if (i != 6) return@mapNotNull null
                    val color = Color.parseColor("#" + part.substring(0, 6))
                    val pts = part.substring(7).split(",").map { it.trim().toInt().coerceIn(0, 999) }
                    if (pts.size < 2) null else color to pts.toIntArray()
                } catch (e: Exception) {
                    null
                }
            }
        }

        private fun drawStrokes(canvas: Canvas, list: List<Pair<Int, IntArray>>, w: Int, h: Int, paint: Paint) {
            paint.strokeWidth = (w / 60f).coerceAtLeast(3f)
            list.forEach { (color, pts) ->
                paint.color = color
                val path = Path()
                path.moveTo(pts[0] / 999f * w, pts[1] / 999f * h)
                if (pts.size == 2) path.lineTo(pts[0] / 999f * w + 0.5f, pts[1] / 999f * h)
                var i = 2
                while (i + 1 < pts.size) {
                    path.lineTo(pts[i] / 999f * w, pts[i + 1] / 999f * h)
                    i += 2
                }
                canvas.drawPath(path, paint)
            }
        }

        /** Gambar coretan ke bitmap kecil untuk ditampilkan di dekat karakter. */
        fun render(raw: String?, widthPx: Int): Bitmap? {
            val list = decode(raw)
            if (list.isEmpty() || widthPx <= 0) return null
            val h = (widthPx * 3f / 4f).roundToInt()
            val bmp = Bitmap.createBitmap(widthPx, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.drawColor(PAPER)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeCap = Paint.Cap.ROUND
                strokeJoin = Paint.Join.ROUND
            }
            drawStrokes(canvas, list, widthPx, h, paint)
            return bmp
        }
    }
}
