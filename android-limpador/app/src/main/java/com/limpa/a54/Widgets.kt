package com.limpa.a54

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.util.TypedValue
import android.view.View

// ---------- Paleta ----------
val BG = 0xFF0D0F13.toInt()
val SURFACE = 0xFF151920.toInt()
val SURFACE2 = 0xFF1B2029.toInt()
val SURFACE3 = 0xFF0A0C10.toInt()
val BORDER = 0xFF262C37.toInt()
val TXT = 0xFFE8ECF2.toInt()
val SUB = 0xFF8B93A3.toInt()
val DIM = 0xFF5D6574.toInt()
val ACCENT = 0xFF3D8BFF.toInt()
val DANGER = 0xFFF0566A.toInt()
val OK = 0xFF3CCB7F.toInt()
val WARN = 0xFFF5B748.toInt()
val TRACK = 0xFF232934.toInt()
val APPS_COLOR = 0xFF7C8CF8.toInt()
val SYSTEM_COLOR = 0xFF4A5262.toInt()

val MONO: Typeface = Typeface.MONOSPACE
val MEDIUM: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

fun withAlpha(color: Int, alpha: Int) = (color and 0x00FFFFFF) or (alpha shl 24)

/** Barra horizontal com vários segmentos coloridos (ou um só, como medidor). */
class SegmentBar(ctx: Context) : View(ctx) {
    var segments: List<Pair<Float, Int>> = emptyList()
        set(v) { field = v; invalidate() }
    var trackColor = TRACK
    /** largura mínima (px) de um segmento > 0, pra não sumir */
    var minSegment = ctx.resources.displayMetrics.density * 2

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private val clip = Path()

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val rad = h / 2
        r.set(0f, 0f, w, h)
        p.color = trackColor
        c.drawRoundRect(r, rad, rad, p)
        clip.reset()
        clip.addRoundRect(r, rad, rad, Path.Direction.CW)
        c.save()
        c.clipPath(clip)
        val gap = if (segments.size > 1) resources.displayMetrics.density else 0f
        var x = 0f
        for ((f, col) in segments) {
            if (f <= 0f || x >= w) continue
            val sw = maxOf(f.coerceIn(0f, 1f) * w, minSegment)
            p.color = col
            c.drawRect(x, 0f, minOf(x + sw - gap, w), h, p)
            x += sw
        }
        c.restore()
    }
}

/** Gráfico de rosca com texto no centro. */
class DonutView(ctx: Context) : View(ctx) {
    var segments: List<Pair<Float, Int>> = emptyList()
        set(v) { field = v; invalidate() }
    var centerTop = ""
    var centerBottom = ""

    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.BUTT }
    private val big = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = TXT; typeface = Typeface.create(MONO, Typeface.BOLD); textAlign = Paint.Align.CENTER
    }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = SUB; typeface = MEDIUM; textAlign = Paint.Align.CENTER; letterSpacing = 0.12f
    }
    private val oval = RectF()

    private fun sp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    override fun onDraw(c: Canvas) {
        val size = minOf(width, height).toFloat()
        val stroke = size * 0.12f
        val cx = width / 2f
        val cy = height / 2f
        val rad = size / 2 - stroke / 2
        oval.set(cx - rad, cy - rad, cx + rad, cy + rad)
        arc.strokeWidth = stroke
        arc.color = TRACK
        c.drawArc(oval, 0f, 360f, false, arc)
        var start = -90f
        val gap = if (segments.count { it.first > 0 } > 1) 1.2f else 0f
        for ((f, col) in segments) {
            if (f <= 0f) continue
            val sweep = maxOf(f.coerceIn(0f, 1f) * 360f, 1.5f)
            arc.color = col
            c.drawArc(oval, start, maxOf(sweep - gap, 0.5f), false, arc)
            start += sweep
        }
        big.textSize = sp(20f)
        small.textSize = sp(9f)
        c.drawText(centerTop, cx, cy + sp(4f), big)
        c.drawText(centerBottom, cx, cy + sp(18f), small)
    }
}

/** FrameLayout sempre quadrado (altura = largura), para as células da grade. */
class SquareFrame(ctx: Context) : android.widget.FrameLayout(ctx) {
    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) = super.onMeasure(widthMeasureSpec, widthMeasureSpec)
}
