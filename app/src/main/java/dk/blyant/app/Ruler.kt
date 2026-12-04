package dk.blyant.app

import android.graphics.Canvas
import android.graphics.Paint
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/** Lineal i tegningens koordinater. Flyttes med én finger, drejes med to. */
class Ruler {
    var visible = false
    var cx = 0f
    var cy = 0f
    private var raw = 0f
    var angle = 0f
        private set
    var length = 1000f
    val thick = 120f
    private var placedFor = ""

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x5590B4DC }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xCC3F6E9E.toInt(); style = Paint.Style.STROKE; strokeWidth = 2f
    }
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCC2F5A85.toInt(); strokeWidth = 1.5f }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF1F4A75.toInt(); textSize = 34f; textAlign = Paint.Align.CENTER
    }

    fun isPlacedFor(w: Int, h: Int) = placedFor == "${w}x$h"

    fun place(w: Int, h: Int) {
        cx = w / 2f; cy = h / 2f
        raw = 0f; angle = 0f
        length = max(w, h) * 0.8f
        placedFor = "${w}x$h"
    }

    fun rotateBy(delta: Float) {
        raw += delta
        val deg = Math.toDegrees(raw.toDouble())
        val snapped = (deg / 15.0).roundToInt() * 15.0
        angle = if (abs(deg - snapped) < 2.0) Math.toRadians(snapped).toFloat() else raw
    }

    private fun localX(x: Float, y: Float): Float {
        val dx = x - cx; val dy = y - cy
        return dx * cos(angle) + dy * sin(angle)
    }

    private fun localY(x: Float, y: Float): Float {
        val dx = x - cx; val dy = y - cy
        return -dx * sin(angle) + dy * cos(angle)
    }

    fun contains(x: Float, y: Float): Boolean =
        visible && abs(localX(x, y)) <= length / 2 && abs(localY(x, y)) <= thick / 2

    /** -1 = øverste kant, 1 = nederste kant, 0 = ikke tæt på. */
    fun snapEdge(x: Float, y: Float, reach: Float): Int {
        if (!visible) return 0
        if (abs(localX(x, y)) > length / 2 + reach) return 0
        val ly = localY(x, y)
        return when {
            abs(ly + thick / 2) < reach -> -1
            abs(ly - thick / 2) < reach -> 1
            else -> 0
        }
    }

    /** Lægger punktet ind på linealens kant (lige uden for). */
    fun project(x: Float, y: Float, edgeSide: Int, gap: Float, out: FloatArray) {
        val lx = localX(x, y)
        val ly = edgeSide * (thick / 2 + gap)
        out[0] = cx + lx * cos(angle) - ly * sin(angle)
        out[1] = cy + lx * sin(angle) + ly * cos(angle)
    }

    fun draw(c: Canvas) {
        if (!visible) return
        c.save()
        c.translate(cx, cy)
        c.rotate(Math.toDegrees(angle.toDouble()).toFloat())
        val l = length / 2
        val t = thick / 2
        c.drawRect(-l, -t, l, t, fill)
        c.drawRect(-l, -t, l, t, edge)
        var i = 0
        var x = -l
        while (x <= l) {
            val tl = when {
                i % 10 == 0 -> 30f
                i % 5 == 0 -> 20f
                else -> 10f
            }
            c.drawLine(x, -t, x, -t + tl, tick)
            c.drawLine(x, t, x, t - tl, tick)
            x += 10f
            i++
        }
        val deg = ((Math.toDegrees(angle.toDouble()) % 360 + 360) % 360).roundToInt()
        c.drawText("$deg°", 0f, 12f, text)
        c.restore()
    }
}
