package dk.blyant.app

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ComposeShader
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.random.Random

object ToolId {
    const val PENCIL = 0
    const val ERASER = 1
    const val SMUDGE = 2
    const val LASSO = 3
    const val KNEAD = 4
    const val FILL = 5
}

/** Materialer for blyant-værktøjet. */
object Media {
    const val PENCIL = 0
    const val STICK = 1
    const val CHARCOAL = 2
    val names = listOf("Blyant", "Grafitstift", "Kul")
}

/** Blyanthårdhed: hårde blyanter er lyse og kornede, bløde er mørke og fyldige. */
class Hardness(
    val name: String,
    val sizeMul: Float,
    val alphaMin: Int,
    val alphaMax: Int,
    val gap: Float,
    val color: Int
)

val HARDNESSES = listOf(
    Hardness("2H", 0.80f, 6, 42, 0.32f, 0x3C3C3C),
    Hardness("HB", 1.00f, 8, 62, 0.22f, 0x2B2B2B),
    Hardness("2B", 1.15f, 10, 84, 0.15f, 0x1F1F1F),
    Hardness("4B", 1.35f, 12, 108, 0.10f, 0x161616),
    Hardness("6B", 1.60f, 14, 138, 0.06f, 0x0D0D0D),
)

/**
 * Én streg: punkter med tryk, hældning og retning (i sidens koordinater).
 * sym: 0 = ingen, 1 = spejl om lodret akse, 2 = om vandret akse, 3 = begge.
 */
class Stroke(
    val tool: Int,
    val size: Float,
    val hardness: Int,
    val strength: Float,
    val seed: Long,
    val tiltStrength: Float = 0.5f,
    val tiltStart: Float = 0.87f,
    val sym: Int = 0,
    val axisX: Float = 0f,
    val axisY: Float = 0f,
    val media: Int = 0
) {
    var xs = FloatArray(128)
        private set
    var ys = FloatArray(128)
        private set
    var ps = FloatArray(128)
        private set
    var ts = FloatArray(128)
        private set
    var os = FloatArray(128)
        private set
    var count = 0
        private set

    val lastX get() = xs[count - 1]
    val lastY get() = ys[count - 1]

    fun add(x: Float, y: Float, p: Float, tilt: Float, orient: Float) {
        if (count == xs.size) {
            val n = count * 2
            xs = xs.copyOf(n); ys = ys.copyOf(n); ps = ps.copyOf(n)
            ts = ts.copyOf(n); os = os.copyOf(n)
        }
        xs[count] = x; ys[count] = y; ps[count] = p; ts[count] = tilt; os[count] = orient
        count++
    }
}

/** Fælles malinger: grafit med papirkorn pr. hårdhed, og et hvidt viskelæder. */
class PencilBrush {
    val graphite: Array<Paint> = Array(HARDNESSES.size) { i -> makeGraphite(HARDNESSES[i], i) }
    val eraser = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    val knead = Paint(Paint.ANTI_ALIAS_FLAG)
    val dust = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF151515.toInt() }

    /** Kul: groft, mørkt korn. */
    val charcoal: Paint = run {
        val n = 192
        val rnd = Random(99)
        val px = IntArray(n * n)
        // klumpet korn: grov støj + fin støj
        val coarse = FloatArray((n / 6 + 2) * (n / 6 + 2)) { rnd.nextFloat() }
        val cw = n / 6 + 2
        for (y in 0 until n) for (x in 0 until n) {
            val c = coarse[(y / 6) * cw + (x / 6)]
            val v = 0.55f * c + 0.45f * rnd.nextFloat()
            val a = if (v < 0.28f) (v * 120).toInt() else (130 + v * 125).toInt()
            px[y * n + x] = (a.coerceIn(0, 255) shl 24) or 0x111111
        }
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = BitmapShader(Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        }
    }

    private fun makeGraphite(h: Hardness, i: Int): Paint {
        val n = 128
        val rnd = Random(7 + i)
        val px = IntArray(n * n) {
            val v = rnd.nextFloat()
            val a = if (v < h.gap) (20 + v / h.gap * 60).toInt()
            else (150 + (v - h.gap) / (1f - h.gap) * 105).toInt()
            (a.coerceIn(0, 255) shl 24) or h.color
        }
        val tex = Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888)
        return Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = BitmapShader(tex, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        }
    }
}

/**
 * Lægger små aftryk langs stregen. Tilfældighed er seedet pr. streg,
 * så fortryd/gendan genskaber stregen helt ens.
 */
class StrokePainter(
    private val brush: PencilBrush,
    private val s: Stroke,
    private val layer: Bitmap
) {
    private var painted = 0
    private var leftover = 0f
    private val rnd = Random(s.seed)
    private val hardIdx = s.hardness.coerceIn(0, HARDNESSES.size - 1)
    private val hard = HARDNESSES[hardIdx]

    private var bufR = 0
    private var buf: Bitmap? = null
    private var bufCanvas: Canvas? = null
    private val pickupPaint = Paint()
    private val smudgePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shaderMatrix = Matrix()

    private fun tiltAmount(t: Float): Float =
        if (s.tiltStrength <= 0f) 0f
        else ((t - s.tiltStart) / 0.5f).coerceIn(0f, 1f) * s.tiltStrength

    private val mediaMul = when (s.media) {
        Media.STICK -> 2.2f
        Media.CHARCOAL -> 1.7f
        else -> 1f
    }

    /**
     * Udtværing pr. materiale:
     *  - blyant: grafit sidder fast – kort, svag udtværing der mest blødgør kanten
     *  - grafitstift: midt imellem
     *  - kul: løst pulver – bred, langt slæbende udtværing der spreder og lysner
     */
    private val smudgeRadiusMul = when (s.media) {
        Media.CHARCOAL -> 1.35f
        Media.STICK -> 1.1f
        else -> 0.85f
    }
    private val smudgeDeposit = when (s.media) {
        Media.CHARCOAL -> 1.15f
        Media.STICK -> 0.85f
        else -> 0.55f
    }
    /** Hvor meget ny farve "fingeren" samler op pr. aftryk: lavt = slæber langt. */
    private val smudgePickup = when (s.media) {
        Media.CHARCOAL -> 40
        Media.STICK -> 80
        else -> 150
    }
    private val smudgeCore = when (s.media) {
        Media.CHARCOAL -> 0.15f
        Media.STICK -> 0.35f
        else -> 0.5f
    }

    private fun radius(p: Float): Float = when (s.tool) {
        ToolId.ERASER -> s.size * (0.75f + 0.25f * p)
        ToolId.SMUDGE -> s.size * smudgeRadiusMul * (0.6f + 0.4f * p)
        ToolId.KNEAD -> s.size * (0.6f + 0.4f * p)
        else -> s.size * hard.sizeMul * mediaMul * (0.35f + 0.65f * p)
    }

    private fun spacing(p: Float): Float {
        val f = when (s.tool) {
            ToolId.ERASER, ToolId.KNEAD -> 0.25f
            ToolId.SMUDGE -> 0.15f
            else -> if (s.media == Media.STICK) 0.2f else 0.3f
        }
        return max(0.5f, radius(p) * f)
    }

    fun paintNew(c: Canvas) {
        while (painted < s.count) {
            val i = painted
            val x = s.xs[i]; val y = s.ys[i]; val p = s.ps[i]; val t = s.ts[i]; val o = s.os[i]
            if (i == 0) {
                dab(c, x, y, p, t, o)
                leftover = spacing(p)
            } else {
                val x0 = s.xs[i - 1]; val y0 = s.ys[i - 1]; val p0 = s.ps[i - 1]; val t0 = s.ts[i - 1]
                val dist = hypot(x - x0, y - y0)
                var d = leftover
                while (d <= dist) {
                    val f = if (dist > 0f) d / dist else 1f
                    val pp = p0 + (p - p0) * f
                    dab(c, x0 + (x - x0) * f, y0 + (y - y0) * f, pp, t0 + (t - t0) * f, o)
                    d += spacing(pp)
                }
                leftover = d - dist
            }
            painted++
        }
    }

    private fun dab(c: Canvas, x: Float, y: Float, p: Float, tilt: Float, orient: Float) {
        if (s.tool == ToolId.SMUDGE) {
            smudge(c, x, y, p)
            return
        }
        one(c, x, y, p, tilt, orient)
        if (s.sym and 1 != 0) one(c, 2 * s.axisX - x, y, p, tilt, -orient)
        if (s.sym and 2 != 0) one(c, x, 2 * s.axisY - y, p, tilt, (PI - orient).toFloat())
        if (s.sym == 3) one(c, 2 * s.axisX - x, 2 * s.axisY - y, p, tilt, (orient + PI).toFloat())
    }

    private fun one(c: Canvas, x: Float, y: Float, p: Float, tilt: Float, orient: Float) {
        when (s.tool) {
            ToolId.ERASER -> {
                // strength > 0.5 = trykfølsomt viskelæder
                brush.eraser.alpha = if (s.strength > 0.5f) (30 + 225 * p).toInt().coerceIn(0, 255) else 255
                c.drawCircle(x, y, radius(p), brush.eraser)
            }
            ToolId.KNEAD -> knead(c, x, y, p)
            else -> pencil(c, x, y, p, tilt, orient)
        }
    }

    /** Æltegummi: løfter grafitten gradvist (blød hvid kant). */
    private fun knead(c: Canvas, x: Float, y: Float, p: Float) {
        val r = max(radius(p), 1f)
        val white = Color.WHITE
        brush.knead.shader = RadialGradient(
            x, y, r, intArrayOf(white, white, 0x00FFFFFF), floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP
        )
        brush.knead.alpha = ((6 + 40 * p) * (0.3f + 1.4f * s.strength)).toInt().coerceIn(1, 255)
        c.drawCircle(x, y, r, brush.knead)
    }

    private fun pencil(c: Canvas, x: Float, y: Float, p: Float, tilt: Float, orient: Float) {
        val r = radius(p)
        val ta = tiltAmount(tilt)
        val paint = if (s.media == Media.CHARCOAL) brush.charcoal else brush.graphite[hardIdx]
        var a = hard.alphaMin + (hard.alphaMax - hard.alphaMin) * p
        a *= when (s.media) {
            Media.CHARCOAL -> 1.5f
            Media.STICK -> 0.75f
            else -> 1f
        }
        a *= (1f - 0.55f * ta)
        paint.alpha = a.toInt().coerceIn(0, 255)
        val jit = when (s.media) {
            Media.CHARCOAL -> 0.6f
            Media.STICK -> 0.15f
            else -> 0.35f
        }
        val cx = x + (rnd.nextFloat() - 0.5f) * r * jit
        val cy = y + (rnd.nextFloat() - 0.5f) * r * jit
        if (s.media == Media.CHARCOAL && rnd.nextFloat() < 0.35f) {
            // kulstøv omkring stregen
            repeat(1 + rnd.nextInt(3)) {
                brush.dust.alpha = (20 + rnd.nextInt(60))
                c.drawCircle(
                    x + (rnd.nextFloat() - 0.5f) * r * 3.6f,
                    y + (rnd.nextFloat() - 0.5f) * r * 3.6f,
                    0.6f + rnd.nextFloat() * 1.2f, brush.dust
                )
            }
        }
        if (ta < 0.05f) {
            c.drawCircle(cx, cy, r, paint)
        } else {
            val rx = r * (1f + 2.5f * ta)
            c.save()
            c.rotate(Math.toDegrees(orient.toDouble()).toFloat() - 90f, cx, cy)
            c.drawOval(cx - rx, cy - r, cx + rx, cy + r, paint)
            c.restore()
        }
    }

    private fun smudge(c: Canvas, x: Float, y: Float, p: Float) {
        if (buf == null) {
            bufR = ceil(s.size * smudgeRadiusMul).toInt() + 2
            val b = Bitmap.createBitmap(bufR * 2, bufR * 2, Bitmap.Config.ARGB_8888)
            buf = b
            bufCanvas = Canvas(b).also {
                it.drawColor(Color.WHITE)
                it.drawBitmap(layer, bufR - x, bufR - y, null)
            }
            return
        }
        val b = buf!!
        val r = max(radius(p), 1f)
        val strength = (s.strength * smudgeDeposit * (0.4f + 0.6f * p)).coerceIn(0f, 1f)
        shaderMatrix.setTranslate(x - bufR, y - bufR)
        val bs = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(shaderMatrix)
        }
        val black = 0xFF000000.toInt()
        val mask = RadialGradient(
            x, y, r, intArrayOf(black, black, 0), floatArrayOf(0f, smudgeCore, 1f), Shader.TileMode.CLAMP
        )
        smudgePaint.shader = ComposeShader(bs, mask, PorterDuff.Mode.DST_IN)
        smudgePaint.alpha = (strength * 255).toInt()
        c.drawCircle(x, y, r, smudgePaint)
        pickupPaint.alpha = smudgePickup
        bufCanvas!!.drawBitmap(layer, bufR - x, bufR - y, pickupPaint)
        if (s.media == Media.CHARCOAL) {
            // Kulstøv: fingeren mister lidt pigment og efterlader enkelte korn
            bufCanvas!!.drawColor(0x0AFFFFFF)
            if (rnd.nextFloat() < 0.25f) {
                brush.dust.alpha = 15 + rnd.nextInt(35)
                c.drawCircle(x + (rnd.nextFloat() - 0.5f) * r * 2.4f, y + (rnd.nextFloat() - 0.5f) * r * 2.4f,
                    0.6f + rnd.nextFloat(), brush.dust)
            }
        }
    }
}
