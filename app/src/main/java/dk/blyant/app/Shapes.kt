package dk.blyant.app

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Genkender en håndtegnet streg som lige linje, cirkel/ellipse eller rektangel.
 * Returnerer de rene punkter som tripler (x, y, tryk), eller null.
 */
object Shapes {

    fun recognize(s: Stroke): FloatArray? {
        val n = s.count
        if (n < 6) return null
        val xs = s.xs
        val ys = s.ys
        var len = 0f
        var pSum = 0f
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        for (i in 0 until n) {
            if (i > 0) len += hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1])
            pSum += s.ps[i]
            minX = min(minX, xs[i]); maxX = max(maxX, xs[i])
            minY = min(minY, ys[i]); maxY = max(maxY, ys[i])
        }
        if (len < 40f) return null
        val p = (pSum / n).coerceIn(0.15f, 1f)
        val x0 = xs[0]; val y0 = ys[0]
        val x1 = xs[n - 1]; val y1 = ys[n - 1]
        val chord = hypot(x1 - x0, y1 - y0)

        // Lige linje
        if (chord > 0.8f * len) {
            var maxDev = 0f
            for (i in 0 until n) {
                val dev = abs((x1 - x0) * (y0 - ys[i]) - (x0 - xs[i]) * (y1 - y0)) / chord
                maxDev = max(maxDev, dev)
            }
            if (maxDev < max(8f, chord * 0.06f)) return line(x0, y0, x1, y1, p)
        }

        // Lukkede former
        if (chord > 0.25f * len) return null
        val w = maxX - minX
        val h = maxY - minY
        if (w < 20f || h < 20f) return null
        val cx = (minX + maxX) / 2f
        val cy = (minY + maxY) / 2f
        val rx = w / 2f
        val ry = h / 2f
        var ellErr = 0f
        var rectErr = 0f
        val m = min(w, h)
        for (i in 0 until n) {
            val nx = (xs[i] - cx) / rx
            val ny = (ys[i] - cy) / ry
            ellErr += abs(sqrt(nx * nx + ny * ny) - 1f)
            val d = minOf(abs(xs[i] - minX), abs(xs[i] - maxX), abs(ys[i] - minY), abs(ys[i] - maxY))
            rectErr += d / m
        }
        ellErr /= n
        rectErr /= n
        if (rectErr < 0.05f && rectErr < ellErr * 0.8f) return rect(minX, minY, maxX, maxY, p)
        if (ellErr < 0.12f) {
            return if (abs(rx - ry) / max(rx, ry) < 0.15f) {
                val r = (rx + ry) / 2f
                ellipse(cx, cy, r, r, p)
            } else ellipse(cx, cy, rx, ry, p)
        }
        return null
    }

    private fun line(x0: Float, y0: Float, x1: Float, y1: Float, p: Float): FloatArray {
        val out = ArrayList<Float>()
        addSeg(out, x0, y0, x1, y1, p, true)
        return out.toFloatArray()
    }

    private fun addSeg(out: ArrayList<Float>, x0: Float, y0: Float, x1: Float, y1: Float, p: Float, includeEnd: Boolean) {
        val d = hypot(x1 - x0, y1 - y0)
        val steps = max(1, (d / 4f).toInt())
        val last = if (includeEnd) steps else steps - 1
        for (k in 0..last) {
            val f = k / steps.toFloat()
            out.add(x0 + (x1 - x0) * f); out.add(y0 + (y1 - y0) * f); out.add(p)
        }
    }

    private fun rect(l: Float, t: Float, r: Float, b: Float, p: Float): FloatArray {
        val out = ArrayList<Float>()
        addSeg(out, l, t, r, t, p, false)
        addSeg(out, r, t, r, b, p, false)
        addSeg(out, r, b, l, b, p, false)
        addSeg(out, l, b, l, t, p, true)
        return out.toFloatArray()
    }

    private fun ellipse(cx: Float, cy: Float, rx: Float, ry: Float, p: Float): FloatArray {
        val per = (2 * PI * sqrt((rx * rx + ry * ry) / 2.0)).toFloat()
        val steps = max(48, (per / 4f).toInt())
        val out = FloatArray((steps + 1) * 3)
        for (k in 0..steps) {
            val a = 2 * PI * k / steps - PI / 2
            out[k * 3] = cx + rx * cos(a).toFloat()
            out[k * 3 + 1] = cy + ry * sin(a).toFloat()
            out[k * 3 + 2] = p
        }
        return out
    }
}
