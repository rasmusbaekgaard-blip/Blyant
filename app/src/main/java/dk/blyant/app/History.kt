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

/** Toneflade: fyld det sammenhængende lyse område omkring (x, y) med grafit. */
class FillAction(
    val layer: Int,
    val x: Float,
    val y: Float,
    val hardness: Int,
    val tone: Float,
    val color: Int = 0,
    /** Huller i stregerne op til denne bredde (px) lukkes, så tonen ikke løber ud. */
    val gap: Int = 0,
    /** Stram grænse: tryk på hvidt fylder kun det hvide (ikke tidligere toner). */
    val strict: Boolean = true
) : Action()

/** Indsat billede (fx skitse fra referencevinduet) placeret med en matrix. */
class PasteAction(val layer: Int, val image: Bitmap, val matrix: FloatArray) : Action()

object Paste {
    private val multiply = Paper.multiplyPaint()
    private val normal = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)

    fun apply(c: Canvas, a: PasteAction, light: Boolean) {
        c.save()
        c.concat(Matrix().apply { setValues(a.matrix) })
        c.drawBitmap(a.image, 0f, 0f, if (light) normal else multiply)
        c.restore()
    }
}

object Fill {
    private fun lum(c: Int) = (((c shr 16) and 0xFF) * 3 + ((c shr 8) and 0xFF) * 6 + (c and 0xFF)) / 10

    private const val INF = Int.MAX_VALUE / 4

    /** Afstandskort (chamfer 3-4): afstand × 3 til nærmeste 0-pixel. */
    private fun chamfer(d: IntArray, w: Int, h: Int) {
        for (y in 0 until h) {
            val row = y * w
            for (x in 0 until w) {
                val i = row + x
                var v = d[i]
                if (v == 0) continue
                if (x > 0) v = minOf(v, d[i - 1] + 3)
                if (y > 0) {
                    v = minOf(v, d[i - w] + 3)
                    if (x > 0) v = minOf(v, d[i - w - 1] + 4)
                    if (x < w - 1) v = minOf(v, d[i - w + 1] + 4)
                }
                d[i] = v
            }
        }
        for (y in h - 1 downTo 0) {
            val row = y * w
            for (x in w - 1 downTo 0) {
                val i = row + x
                var v = d[i]
                if (v == 0) continue
                if (x < w - 1) v = minOf(v, d[i + 1] + 3)
                if (y < h - 1) {
                    v = minOf(v, d[i + w] + 3)
                    if (x < w - 1) v = minOf(v, d[i + w + 1] + 4)
                    if (x > 0) v = minOf(v, d[i + w - 1] + 4)
                }
                d[i] = v
            }
        }
    }

    fun apply(layer: Bitmap, c: Canvas, a: FillAction, brush: PencilBrush, light: Boolean = false) {
        try {
            applyInner(layer, c, a, brush, light)
        } catch (e: OutOfMemoryError) {
            System.gc()
        }
    }

    private fun applyInner(layer: Bitmap, c: Canvas, a: FillAction, brush: PencilBrush, light: Boolean) {
        val w = layer.width
        val h = layer.height
        val x0 = a.x.toInt()
        val y0 = a.y.toInt()
        if (x0 !in 0 until w || y0 !in 0 until h) return
        val n = w * h
        val px = IntArray(n)
        layer.getPixels(px, 0, w, 0, 0, w, h)
        val seedIdx = y0 * w + x0
        // Højlyslag: områder afgrænses af gennemsigtighed i stedet for lysstyrke
        fun key(p: Int) = if (light) 255 - ((p ushr 24) and 0xFF) else lum(p)
        val seed = key(px[seedIdx])
        // Trykkes der på (næsten) blankt papir, regnes kun (næsten) blankt med – ellers ville
        // en lys, tidligere tone blive fyldt igen. Ældre toneflader gentages som før.
        val tol = when {
            !a.strict -> 40
            seed >= 238 -> 12
            else -> 30
        }
        val open = BooleanArray(n) { kotlin.math.abs(key(px[it]) - seed) <= tol }

        // 1) Gør stregerne midlertidigt tykkere, så små huller lukkes
        var gapU = a.gap.coerceAtLeast(0) * 3
        var distB: IntArray? = null
        if (gapU > 0) {
            val d = IntArray(n) { if (open[it]) INF else 0 }
            chamfer(d, w, h)
            // Trykket for tæt på en streg (eller i et smalt felt)? Så mindskes lukningen.
            while (gapU > 0 && d[seedIdx] <= gapU) gapU -= 3
            distB = d
        }
        val db = distB
        val mask = ByteArray(n)
        fun pass(i: Int) = mask[i].toInt() == 0 && open[i] && (db == null || gapU <= 0 || db[i] > gapU)

        // 2) Fyld (scanline)
        var stack = IntArray(4096)
        var sp = 0
        fun push(v: Int) {
            if (sp == stack.size) stack = stack.copyOf(stack.size * 2)
            stack[sp++] = v
        }
        push(seedIdx)
        while (sp > 0) {
            val idx = stack[--sp]
            val y = idx / w
            var lx = idx % w
            if (!pass(y * w + lx)) continue
            while (lx > 0 && pass(y * w + lx - 1)) lx--
            var rx = idx % w
            while (rx < w - 1 && pass(y * w + rx + 1)) rx++
            for (x in lx..rx) mask[y * w + x] = 1
            for (ny in intArrayOf(y - 1, y + 1)) {
                if (ny !in 0 until h) continue
                var inSpan = false
                for (x in lx..rx) {
                    val m = pass(ny * w + x)
                    if (m && !inSpan) push(ny * w + x)
                    inSpan = m
                }
            }
        }

        // 3) Lad tonen vokse ud igen helt ind til stregerne (men ikke ud gennem hullerne)
        if (db != null && gapU > 0) {
            val dr = IntArray(n) { if (mask[it].toInt() == 1) 0 else INF }
            chamfer(dr, w, h)
            val reach = gapU + 3
            for (i in 0 until n) if (mask[i].toInt() == 0 && open[i] && dr[i] <= reach) mask[i] = 1
        }

        // 4) Udvid én pixel ind under stregernes bløde kant, og læg tonen
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8)
        val rb = bmp.rowBytes
        val out = ByteArray(rb * h)
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x
            val on = mask[i].toInt() == 1 ||
                (x > 0 && mask[i - 1].toInt() == 1) || (x < w - 1 && mask[i + 1].toInt() == 1) ||
                (y > 0 && mask[i - w].toInt() == 1) || (y < h - 1 && mask[i + w].toInt() == 1)
            if (on) out[y * rb + x] = 0xFF.toByte()
        }
        bmp.copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(out))
        val base = brush.graphite[a.hardness.coerceIn(0, HARDNESSES.size - 1)]
        val paint = if (a.color != 0) brush.tinted(base, a.color, multiply = !light) else android.graphics.Paint(base)
        paint.alpha = (12 + a.tone * 200).toInt().coerceIn(0, 255)
        c.drawBitmap(bmp, 0f, 0f, paint)
        bmp.recycle()
    }
}

object Transforms {
    private val multiply = Paper.multiplyPaint()
    private val normal = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)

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

    fun clearArea(c: Canvas, path: Path) {
        c.save()
        c.clipPath(path)
        c.drawColor(Color.TRANSPARENT, android.graphics.PorterDuff.Mode.CLEAR)
        c.restore()
    }

    /** Klip et område ud af et materialekort (ALPHA_8). */
    fun extractMask(mask: Bitmap, path: Path, r: Rect): Bitmap {
        val src = Bitmap.createBitmap(r.width().coerceAtLeast(1), r.height().coerceAtLeast(1), Bitmap.Config.ALPHA_8)
        val c = Canvas(src)
        c.translate(-r.left.toFloat(), -r.top.toFloat())
        c.clipPath(path)
        c.drawBitmap(mask, 0f, 0f, null)
        return src
    }

    fun placeMask(c: Canvas, src: Bitmap, r: Rect, m: Matrix) {
        c.save()
        c.concat(m)
        c.drawBitmap(src, r.left.toFloat(), r.top.toFloat(), null)
        c.restore()
    }

    fun place(c: Canvas, src: Bitmap, r: Rect, m: Matrix, light: Boolean = false) {
        c.save()
        c.concat(m)
        c.drawBitmap(src, r.left.toFloat(), r.top.toFloat(), if (light) normal else multiply)
        c.restore()
    }

    fun apply(layer: Bitmap, c: Canvas, a: TransformAction, mask: Bitmap? = null, light: Boolean = false) {
        val path = pathOf(a.path)
        val r = boundsOf(path, layer.width, layer.height)
        if (r.width() <= 0 || r.height() <= 0) return
        val m = Matrix().apply { setValues(a.matrix) }
        val src = extract(layer, path, r)
        if (!a.copy) { if (light) clearArea(c, path) else eraseArea(c, path) }
        if (!a.delete) place(c, src, r, m, light)
        src.recycle()
        if (mask != null) {
            val mc = Canvas(mask)
            val ms = extractMask(mask, path, r)
            if (!a.copy) clearArea(mc, path)
            if (!a.delete) placeMask(mc, ms, r, m)
            ms.recycle()
        }
    }
}

/** Materialekort (ALPHA_8) gemmes komprimeret som rå bytes. */
object MaskIO {
    fun blank(w: Int, h: Int): Bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8)

    fun write(out: OutputStream, b: Bitmap) {
        val buf = java.nio.ByteBuffer.allocate(b.rowBytes * b.height)
        b.copyPixelsToBuffer(buf)
        val d = DataOutputStream(java.util.zip.DeflaterOutputStream(out))
        d.writeInt(b.width); d.writeInt(b.height); d.writeInt(b.rowBytes)
        d.write(buf.array())
        d.flush()
        (d as java.io.FilterOutputStream).close()
    }

    fun read(input: InputStream, w: Int, h: Int): Bitmap? = try {
        val d = DataInputStream(java.util.zip.InflaterInputStream(input))
        val bw = d.readInt(); val bh = d.readInt(); val rb = d.readInt()
        if (bw != w || bh != h) null else {
            val bytes = ByteArray(rb * bh)
            d.readFully(bytes)
            val b = blank(w, h)
            if (b.rowBytes != rb) null else b.also { it.copyPixelsFromBuffer(java.nio.ByteBuffer.wrap(bytes)) }
        }
    } catch (e: Exception) {
        null
    }
}

object History {
    private const val VERSION = 7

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
                    d.writeInt(s.media)
                    d.writeInt(s.color)
                    d.writeInt(s.grain)
                    d.writeBoolean(s.burnish)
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
                is PasteAction -> {
                    d.writeByte(4)
                    d.writeInt(a.layer)
                    a.matrix.forEach { d.writeFloat(it) }
                    val bos = java.io.ByteArrayOutputStream()
                    a.image.compress(Bitmap.CompressFormat.PNG, 100, bos)
                    val bytes = bos.toByteArray()
                    d.writeInt(bytes.size)
                    d.write(bytes)
                }
                is FillAction -> {
                    d.writeByte(3)
                    d.writeInt(a.layer)
                    d.writeFloat(a.x); d.writeFloat(a.y)
                    d.writeInt(a.hardness); d.writeFloat(a.tone)
                    d.writeInt(a.color)
                    d.writeInt(a.gap)
                    d.writeBoolean(a.strict)
                }
            }
        }
        d.flush()
    }

    fun read(input: InputStream): List<Action> {
        val d = DataInputStream(input.buffered())
        val version = d.readInt()
        if (version !in 1..VERSION) return emptyList()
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
                        sym = d.readInt(), axisX = d.readFloat(), axisY = d.readFloat(),
                        media = if (version >= 2) d.readInt() else 0,
                        color = if (version >= 3) d.readInt() else 0,
                        grain = if (version >= 5) d.readInt() else 1,
                        burnish = if (version >= 5) d.readBoolean() else false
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
                3 -> list.add(
                    FillAction(
                        d.readInt(), d.readFloat(), d.readFloat(), d.readInt(), d.readFloat(),
                        if (version >= 3) d.readInt() else 0,
                        if (version >= 4) d.readInt() else 0,
                        if (version >= 6) d.readBoolean() else false
                    )
                )
                4 -> {
                    val layer = d.readInt()
                    val m = FloatArray(9) { d.readFloat() }
                    val n = d.readInt()
                    val bytes = ByteArray(n)
                    d.readFully(bytes)
                    val img = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, n) ?: return list
                    list.add(PasteAction(layer, img, m))
                }
                else -> return list
            }
        }
        return list
    }
}
