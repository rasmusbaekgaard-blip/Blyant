package dk.blyant.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class RadialItem(val label: String, val icon: Icon?, val action: () -> Unit)

/** Rund hurtigmenu. Tryk (eller træk og slip) på et felt; tryk udenfor for at lukke. */
class RadialMenu(
    context: Context,
    private var cx: Float,
    private var cy: Float,
    private val items: List<RadialItem>,
    private val onClose: () -> Unit
) : View(context) {

    private val d = resources.displayMetrics.density
    private val main = Handler(Looper.getMainLooper())
    private val outer = 165f * d
    private val inner = 46f * d
    private var hovered = -1

    private val dim = Paint().apply { color = 0x22000000 }
    private val slice = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xF2FFFFFF.toInt() }
    private val sliceHot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFCFE0F5.toInt() }
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFB8B8B8.toInt(); style = Paint.Style.STROKE; strokeWidth = 1.5f * d
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF1A1A1A.toInt(); textSize = 12f * d; textAlign = Paint.Align.CENTER
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        cx = cx.coerceIn(outer + 8 * d, w - outer - 8 * d)
        cy = cy.coerceIn(outer + 8 * d, h - outer - 8 * d)
    }

    private val sweep get() = 360f / items.size

    override fun onDraw(c: Canvas) {
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), dim)
        val o = RectF(cx - outer, cy - outer, cx + outer, cy + outer)
        val n = RectF(cx - inner, cy - inner, cx + inner, cy + inner)
        for (i in items.indices) {
            val start = -90f - sweep / 2 + i * sweep
            val p = Path().apply {
                arcTo(o, start, sweep)
                arcTo(n, start + sweep, -sweep)
                close()
            }
            c.drawPath(p, if (i == hovered) sliceHot else slice)
            c.drawPath(p, border)
            val mid = Math.toRadians((start + sweep / 2).toDouble())
            val r = (outer + inner) / 2
            val tx = cx + r * cos(mid).toFloat()
            val my = cy + r * sin(mid).toFloat()
            val ic = items[i].icon
            if (ic != null) {
                val s = (24 * d).toInt()
                ic.color = if (i == hovered) 0xFF1F4F85.toInt() else 0xFF2B2B2B.toInt()
                ic.setBounds((tx - s / 2).toInt(), (my - s + 2 * d).toInt(), (tx + s / 2).toInt(), (my + 2 * d).toInt())
                ic.draw(c)
                c.drawText(items[i].label, tx, my + text.textSize + 4 * d, text)
            } else {
                c.drawText(items[i].label, tx, my + text.textSize / 3, text)
            }
        }
        c.drawCircle(cx, cy, inner - 6 * d, slice)
        c.drawText("×", cx, cy + text.textSize / 2, text)
    }

    private fun indexAt(x: Float, y: Float): Int {
        val r = hypot(x - cx, y - cy)
        if (r < inner || r > outer) return -1
        var a = Math.toDegrees(atan2((y - cy).toDouble(), (x - cx).toDouble())) + 90 + sweep / 2
        a = ((a % 360) + 360) % 360
        return (a / sweep).toInt().coerceIn(0, items.size - 1)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                hovered = indexAt(e.x, e.y)
                invalidate()
            }
            MotionEvent.ACTION_UP -> {
                val i = indexAt(e.x, e.y)
                val action = if (i >= 0) items[i].action else null
                // Menuen må ikke fjernes, mens den selv behandler berøringen – vent til bagefter.
                main.post {
                    onClose()
                    action?.invoke()
                }
            }
            MotionEvent.ACTION_CANCEL -> main.post { onClose() }
        }
        return true
    }

    @Suppress("unused")
    private val full = 2 * PI
}
