package dk.blyant.app

import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import kotlin.math.max
import kotlin.math.min

/** Papirtyper og sammensætning af det endelige billede. */
object Paper {
    const val PLAIN = 0
    const val LINES = 1
    const val GRID = 2
    const val DOTS = 3
    val names = listOf("Hvid", "Linjer", "Tern", "Prikker")

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFB9D3EE.toInt(); strokeWidth = 2f }
    private val margin = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFEDA5A5.toInt(); strokeWidth = 2f }
    private val grid = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFD5DEE8.toInt(); strokeWidth = 2f }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFAEB7C2.toInt(); strokeWidth = 5f; strokeCap = Paint.Cap.ROUND
    }
    private var dotsKey = ""
    private var dots = FloatArray(0)

    fun draw(c: Canvas, w: Int, h: Int, type: Int) {
        val fw = w.toFloat(); val fh = h.toFloat()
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
        }
    }

    private val multiply = Paint(Paint.FILTER_BITMAP_FLAG).apply { blendMode = BlendMode.MULTIPLY }

    /** Laver det billede, der eksporteres: med/uden papirmønster, evt. beskåret. */
    fun render(layer: Bitmap, paper: Int, withBackground: Boolean, crop: Boolean): Bitmap {
        val r = if (crop) contentBounds(layer) else Rect(0, 0, layer.width, layer.height)
        val out = Bitmap.createBitmap(r.width(), r.height(), Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.translate(-r.left.toFloat(), -r.top.toFloat())
        c.drawColor(Color.WHITE)
        if (withBackground && paper != PLAIN) {
            draw(c, layer.width, layer.height, paper)
            c.drawBitmap(layer, 0f, 0f, multiply)
        } else {
            c.drawBitmap(layer, 0f, 0f, null)
        }
        return out
    }

    /** Område med streger + lidt luft. Hele siden hvis den er tom. */
    fun contentBounds(layer: Bitmap, pad: Int = 40): Rect {
        val w = layer.width; val h = layer.height
        val row = IntArray(w)
        var minX = w; var minY = h; var maxX = -1; var maxY = -1
        for (y in 0 until h) {
            layer.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                val c = row[x]
                val dark = min(min((c shr 16) and 0xFF, (c shr 8) and 0xFF), c and 0xFF) < 240
                if (dark) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    maxY = y
                }
            }
        }
        if (maxX < 0) return Rect(0, 0, w, h)
        return Rect(max(0, minX - pad), max(0, minY - pad), min(w, maxX + pad + 1), min(h, maxY + pad + 1))
    }
}
