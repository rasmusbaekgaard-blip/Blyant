package dk.blyant.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import kotlin.math.ceil
import kotlin.math.floor

/** Handlinger i historikken. Gemmes pr. side, så fortryd overlever sideskift og genstart. */
sealed class Action
class StrokeAction(val stroke: Stroke, val layer: Int) : Action()
class ClearAction(val layer: Int) : Action()

/** Flyt/skalér/drej/kopiér/slet et markeret område (polygon i sidens koordinater). */
class TransformAction(
    val layer: Int,
    val path: FloatArray,
    val matrix: FloatArray,
    val copy: Boolean,
    val delete: Boolean
) : Action()

object Transforms {
    private val multiply = Paper.multiplyPaint()

    fun pathOf(pts: FloatArray): Path = Path().apply {
        if (pts.size >= 2) moveTo(pts[0], pts[1])
        var i = 2
        while (i + 1 < pts.size) { lineTo(pts[i], pts[i + 1]); i += 2 }
        close()
    }

    fun boundsOf(path: Path, w: Int, h: Int): Rect {
        val b = RectF()
        path.computeBounds(b, true)
        return Rect(
            floor(b.left).toInt().coerceIn(0, w), floor(b.top).toInt().coerceIn(0, h),
            ceil(b.right).toInt().coerceIn(0, w), ceil(b.bottom).toInt().coerceIn(0, h)
        )
    }

    /** Klip området ud af laget (gennemsigtigt uden for markeringen). */
    fun extract(layer: Bitmap, path: Path, r: Rect): Bitmap {
        val src = Bitmap.createBitmap(r.width().coerceAtLeast(1), r.height().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val c = Canvas(src)
        c.translate(-r.left.toFloat(), -r.top.toFloat())
        c.clipPath(path)
        c.drawBitmap(layer, 0f, 0f, null)
        return src
    }

    fun eraseArea(c: Canvas, path: Path) {
        c.save()
        c.clipPath(path)
        c.drawColor(Color.WHITE)
        c.restore()
    }

    fun place(c: Canvas, src: Bitmap, r: Rect, m: Matrix) {
        c.save()
        c.concat(m)
        c.drawBitmap(src, r.left.toFloat(), r.top.toFloat(), multiply)
        c.restore()
    }

    fun apply(layer: Bitmap, c: Canvas, a: TransformAction) {
        val path = pathOf(a.path)
        val r = boundsOf(path, layer.width, layer.height)
        if (r.width() <= 0 || r.height() <= 0) return
        val src = extract(layer, path, r)
        if (!a.copy) eraseArea(c, path)
        if (!a.delete) place(c, src, r, Matrix().apply { setValues(a.matrix) })
        src.recycle()
    }
}

object History {
    private const val VERSION = 1

    fun write(out: OutputStream, actions: List<Action>) {
        val d = DataOutputStream(out.buffered())
        d.writeInt(VERSION)
        d.writeInt(actions.size)
        for (a in actions) {
            when (a) {
                is StrokeAction -> {
                    val s = a.stroke
                    d.writeByte(0)
                    d.writeInt(a.layer)
                    d.writeInt(s.tool); d.writeFloat(s.size); d.writeInt(s.hardness)
                    d.writeFloat(s.strength); d.writeLong(s.seed)
                    d.writeFloat(s.tiltStrength); d.writeFloat(s.tiltStart)
                    d.writeInt(s.sym); d.writeFloat(s.axisX); d.writeFloat(s.axisY)
                    d.writeInt(s.count)
                    for (i in 0 until s.count) {
                        d.writeFloat(s.xs[i]); d.writeFloat(s.ys[i]); d.writeFloat(s.ps[i])
                        d.writeFloat(s.ts[i]); d.writeFloat(s.os[i])
                    }
                }
                is ClearAction -> {
                    d.writeByte(1)
                    d.writeInt(a.layer)
                }
                is TransformAction -> {
                    d.writeByte(2)
                    d.writeInt(a.layer)
                    d.writeInt(a.path.size)
                    a.path.forEach { d.writeFloat(it) }
                    a.matrix.forEach { d.writeFloat(it) }
                    d.writeBoolean(a.copy)
                    d.writeBoolean(a.delete)
                }
            }
        }
        d.flush()
    }

    fun read(input: InputStream): List<Action> {
        val d = DataInputStream(input.buffered())
        if (d.readInt() != VERSION) return emptyList()
        val n = d.readInt()
        val list = ArrayList<Action>(n)
        repeat(n) {
            when (d.readByte().toInt()) {
                0 -> {
                    val layer = d.readInt()
                    val s = Stroke(
                        tool = d.readInt(), size = d.readFloat(), hardness = d.readInt(),
                        strength = d.readFloat(), seed = d.readLong(),
                        tiltStrength = d.readFloat(), tiltStart = d.readFloat(),
                        sym = d.readInt(), axisX = d.readFloat(), axisY = d.readFloat()
                    )
                    val c = d.readInt()
                    repeat(c) {
                        s.add(d.readFloat(), d.readFloat(), d.readFloat(), d.readFloat(), d.readFloat())
                    }
                    list.add(StrokeAction(s, layer))
                }
                1 -> list.add(ClearAction(d.readInt()))
                2 -> {
                    val layer = d.readInt()
                    val pn = d.readInt()
                    val path = FloatArray(pn) { d.readFloat() }
                    val m = FloatArray(9) { d.readFloat() }
                    list.add(TransformAction(layer, path, m, d.readBoolean(), d.readBoolean()))
                }
                else -> return list
            }
        }
        return list
    }
}
