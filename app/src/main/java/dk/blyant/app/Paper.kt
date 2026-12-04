package dk.blyant.app

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.random.Random

/** Papirtyper, papirfarver og sammensætning af det endelige billede. */
object Paper {
    const val PLAIN = 0
    const val LINES = 1
    const val GRID = 2
    const val DOTS = 3
    const val WRITING = 4
    const val MUSIC = 5
    const val ISO = 6
    const val MM = 7
    const val COMIC = 8
    const val STORYBOARD = 9
    const val MARGIN = 10
    val names = listOf(
        "Blank", "Linjer", "Tern", "Prikker", "Skrivelinjer", "Nodepapir", "Isometrisk", "Millimeter",
        "Tegneserie", "Storyboard", "Skitsebog"
    )
    private val frame = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF9AA6B2.toInt(); strokeWidth = 3f; style = Paint.Style.STROKE
    }
    private val captionLine = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFC9D3DD.toInt(); strokeWidth = 2f }

    val toneNames = listOf("Hvid", "Creme", "Kraft", "Grå", "Blålig")
    private val toneColors = intArrayOf(
        Color.WHITE, 0xFFF5EEDC.toInt(), 0xFFDCC7A3.toInt(), 0xFFE3E3E3.toInt(), 0xFFE8EEF5.toInt()
    )

    fun toneColor(i: Int) = toneColors[i.coerceIn(0, toneColors.size - 1)]

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFB9D3EE.toInt(); strokeWidth = 2f }
    private val lineStrong = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF8FB3DA.toInt(); strokeWidth = 2.5f }
    private val dashed = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFB9D3EE.toInt(); strokeWidth = 2f
        pathEffect = DashPathEffect(floatArrayOf(12f, 10f), 0f)
    }
    private val margin = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFEDA5A5.toInt(); strokeWidth = 2f }
    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFD5DEE8.toInt(); strokeWidth = 2f }
    private val mmMinor = Paint().apply { color = 0xFFEDF1F5.toInt(); strokeWidth = 1f }
    private val mmMid = Paint().apply { color = 0xFFDCE4EC.toInt(); strokeWidth = 1.5f }
    private val mmMajor = Paint().apply { color = 0xFFC3D2E1.toInt(); strokeWidth = 2f }
    private val staff = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF9AA6B2.toInt(); strokeWidth = 2f }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFAEB7C2.toInt(); strokeWidth = 5f; strokeCap = Paint.Cap.ROUND
    }
    private var dotsKey = ""
    private var dots = FloatArray(0)

    private val texturePaint: Paint by lazy {
        val n = 256
        val rnd = Random(11)
        val px = IntArray(n * n) {
            val v = rnd.nextFloat()
            val a = (v * v * 34).toInt()
            (a shl 24) or 0x3A2E1E
        }
        Paint().apply {
            shader = BitmapShader(
                Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888),
                Shader.TileMode.REPEAT, Shader.TileMode.REPEAT
            )
        }
    }
    private val tonePaint = Paint()

    /** Papirets farve og evt. struktur. */
    fun drawBackground(c: Canvas, w: Int, h: Int, tone: Int, texture: Boolean) {
        tonePaint.color = toneColor(tone)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), tonePaint)
        if (texture) c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), texturePaint)
    }

    @Synchronized
    fun draw(c: Canvas, w: Int, h: Int, type: Int) {
        val fw = w.toFloat()
        val fh = h.toFloat()
        when (type) {
            LINES -> {
                val s = fh / 22f
                var y = s * 2
                while (y < fh) { c.drawLine(0f, y, fw, y, line); y += s }
                val mx = fw * 0.07f
                c.drawLine(mx, 0f, mx, fh, margin)
            }
            GRID -> {
                val s = fh / 36f
                var x = s
                while (x < fw) { c.drawLine(x, 0f, x, fh, grid); x += s }
                var y = s
                while (y < fh) { c.drawLine(0f, y, fw, y, grid); y += s }
            }
            DOTS -> {
                val key = "${w}x$h"
                if (key != dotsKey) {
                    val s = fh / 36f
                    val pts = ArrayList<Float>()
                    var y = s
                    while (y < fh) {
                        var x = s
                        while (x < fw) { pts.add(x); pts.add(y); x += s }
                        y += s
                    }
                    dots = pts.toFloatArray()
                    dotsKey = key
                }
                c.drawPoints(dots, dot)
            }
            WRITING -> {
                // Skrivelinjer: topline, stiplet midterlinje og grundlinje
                val u = fh / 30f
                var y = u * 2
                while (y + 2 * u < fh) {
                    c.drawLine(0f, y, fw, y, line)
                    c.drawLine(0f, y + u, fw, y + u, dashed)
                    c.drawLine(0f, y + 2 * u, fw, y + 2 * u, lineStrong)
                    y += 3.2f * u
                }
            }
            MUSIC -> {
                val sp = fh / 80f
                var y = sp * 8
                while (y + 4 * sp < fh - sp * 4) {
                    for (k in 0 until 5) c.drawLine(fw * 0.04f, y + k * sp, fw * 0.96f, y + k * sp, staff)
                    y += sp * 12
                }
            }
            ISO -> {
                val l = fh / 24f
                val vx = l * sqrt(3f) / 2f
                val t = 1f / sqrt(3f)
                var x = 0f
                while (x <= fw) { c.drawLine(x, 0f, x, fh, grid); x += vx }
                // Linjer på +30° og -30°
                val span = fw * t
                var k = -span
                while (k <= fh + span) {
                    c.drawLine(0f, k, fw, k + fw * t, grid)
                    c.drawLine(0f, k, fw, k - fw * t, grid)
                    k += l
                }
            }
            COMIC -> {
                // 3 rækker; øverste og nederste delt i to, midterste én bred ramme
                val m = fw * 0.04f
                val g = fw * 0.02f
                val rowH = (fh - 2 * m - 2 * g) / 3f
                val colW = (fw - 2 * m - g) / 2f
                for (r in 0 until 3) {
                    val t = m + r * (rowH + g)
                    if (r == 1) c.drawRect(m, t, fw - m, t + rowH, frame)
                    else {
                        c.drawRect(m, t, m + colW, t + rowH, frame)
                        c.drawRect(m + colW + g, t, fw - m, t + rowH, frame)
                    }
                }
            }
            STORYBOARD -> {
                // 3 × 2 billedfelter med to tekstlinjer under hvert
                val m = fw * 0.04f
                val g = fw * 0.03f
                val cols = 3
                val rows = 2
                val cellW = (fw - 2 * m - (cols - 1) * g) / cols
                val cellH = (fh - 2 * m - (rows - 1) * g) / rows
                val picH = minOf(cellW * 9f / 16f, cellH * 0.7f)
                for (r in 0 until rows) for (k in 0 until cols) {
                    val l = m + k * (cellW + g)
                    val t = m + r * (cellH + g)
                    c.drawRect(l, t, l + cellW, t + picH, frame)
                    val ly = t + picH + (cellH - picH) * 0.4f
                    c.drawLine(l, ly, l + cellW, ly, captionLine)
                    c.drawLine(l, ly + (cellH - picH) * 0.3f, l + cellW, ly + (cellH - picH) * 0.3f, captionLine)
                }
            }
            MARGIN -> {
                val m = minOf(fw, fh) * 0.06f
                c.drawRect(m, m, fw - m, fh - m, captionLine)
            }
            MM -> {
                val s = 10f
                var i = 0
                var x = 0f
                while (x <= fw) {
                    c.drawLine(x, 0f, x, fh, if (i % 10 == 0) mmMajor else if (i % 5 == 0) mmMid else mmMinor)
                    x += s; i++
                }
                i = 0
                var y = 0f
                while (y <= fh) {
                    c.drawLine(0f, y, fw, y, if (i % 10 == 0) mmMajor else if (i % 5 == 0) mmMid else mmMinor)
                    y += s; i++
                }
            }
        }
    }

    fun multiplyPaint() = Paint(Paint.FILTER_BITMAP_FLAG).apply { blendMode = BlendMode.MULTIPLY }

    /** Skitselaget: ganges på, med gennemsigtighed og evt. farvet blåt. */
    fun sketchPaint(opacity: Float, blue: Boolean) = Paint(Paint.FILTER_BITMAP_FLAG).apply {
        blendMode = BlendMode.MULTIPLY
        alpha = (opacity * 255).toInt().coerceIn(0, 255)
        if (blue) {
            colorFilter = ColorMatrixColorFilter(
                ColorMatrix(
                    floatArrayOf(
                        0.75f, 0f, 0f, 0f, 64f,
                        0f, 0.5f, 0f, 0f, 128f,
                        0f, 0f, 0f, 0f, 255f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
        }
    }

    /** Maling for et lag: ganges på, med gennemsigtighed og evt. blå skitsefarve. */
    fun layerPaint(l: LayerMeta): Paint = when {
        l.isSketch -> sketchPaint(l.opacity, true)
        l.isLight -> Paint(Paint.FILTER_BITMAP_FLAG).apply {
            alpha = (l.opacity * 255).toInt().coerceIn(0, 255)
            when (l.blend) {
                1 -> blendMode = BlendMode.MULTIPLY
                2 -> blendMode = BlendMode.SCREEN
                3 -> blendMode = BlendMode.COLOR
                4 -> blendMode = BlendMode.OVERLAY
                5 -> blendMode = BlendMode.DARKEN
            }
        }
        else -> Paint(Paint.FILTER_BITMAP_FLAG).apply {
            blendMode = BlendMode.MULTIPLY
            alpha = (l.opacity * 255).toInt().coerceIn(0, 255)
        }
    }

    /** Sætter en side sammen: papir, underlag, mønster og synlige lag (nederst først). */
    fun renderPage(
        w: Int, h: Int, layers: List<Pair<LayerMeta, Bitmap>>, under: Bitmap?, underAlpha: Float,
        paperType: Int, tone: Int, texture: Boolean, o: RenderOpts
    ): Bitmap {
        val used = layers.filter { (l, _) -> l.visible && (o.sketch || !l.isSketch) }
        val r = if (o.crop) contentBounds(w, h, used.map { it.second to it.first.isLight }) else Rect(0, 0, w, h)
        val out = Bitmap.createBitmap(r.width(), r.height(), Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.translate(-r.left.toFloat(), -r.top.toFloat())
        if (o.paper) drawBackground(c, w, h, tone, texture) else c.drawColor(Color.WHITE)
        if (o.under && under != null) {
            c.drawBitmap(under, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG).apply {
                alpha = (underAlpha * 255).toInt().coerceIn(0, 255)
            })
        }
        if (o.paper && paperType != PLAIN) draw(c, w, h, paperType)
        for ((l, b) in used) c.drawBitmap(b, 0f, 0f, layerPaint(l))
        return out
    }

    /** Område med streger + lidt luft. Hele siden hvis den er tom. */
    fun contentBounds(w: Int, h: Int, bitmaps: List<Pair<Bitmap, Boolean>>, pad: Int = 40): Rect {
        val row = IntArray(w)
        var minX = w; var minY = h; var maxX = -1; var maxY = -1
        for ((bmp, isLight) in bitmaps) {
            for (y in 0 until h) {
                bmp.getPixels(row, 0, w, 0, y, w, 1)
                for (x in 0 until w) {
                    val c = row[x]
                    val dark = if (isLight) ((c ushr 24) and 0xFF) > 20
                    else min(min((c shr 16) and 0xFF, (c shr 8) and 0xFF), c and 0xFF) < 240
                    if (dark) {
                        if (x < minX) minX = x
                        if (x > maxX) maxX = x
                        if (y < minY) minY = y
                        if (y > maxY) maxY = y
                    }
                }
            }
        }
        if (maxX < 0) return Rect(0, 0, w, h)
        return Rect(max(0, minX - pad), max(0, minY - pad), min(w, maxX + pad + 1), min(h, maxY + pad + 1))
    }
}
