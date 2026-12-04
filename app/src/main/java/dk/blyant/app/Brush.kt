package dk.blyant.app

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ComposeShader
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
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
    const val PIPETTE = 6
    const val BLEND = 7
    const val WATER = 8
}

/** Materialer for blyant-værktøjet. */
object Media {
    const val PENCIL = 0
    const val STICK = 1
    const val CHARCOAL = 2
    const val FINELINER = 3
    /** Kun for udtværing: brug materialekortet (husker hvad der ligger på papiret). */
    const val AUTO = 9
    val names = listOf("Blyant", "Grafitstift", "Kul", "Fineliner")
    /** Blæk: gemmes som næsten 0 i materialekortet (tværes ikke ud). */
    const val INK_MARK = 2

    /** Hvor løst materialet sidder (0 = fast, 1 = løst pulver). */
    fun looseness(media: Int, hardness: Int): Float = when (media) {
        CHARCOAL -> if (hardness == 0) 1f else 0.8f // pilekul er løsest
        FINELINER -> INK_MARK / 255f
        STICK -> 0.45f
        else -> floatArrayOf(0.05f, 0.12f, 0.2f, 0.3f, 0.4f)[hardness.coerceIn(0, 4)]
    }
}

/** 24 farveblyanter. 0 = grafit (ingen farve). */
object Palette {
    val colors = intArrayOf(
        0xFFF7E04B.toInt(), 0xFFF5C02C.toInt(), 0xFFC99A3E.toInt(), 0xFFF08A24.toInt(),
        0xFFE2482E.toInt(), 0xFFB8203A.toInt(), 0xFFF2A1B4.toInt(), 0xFFC2307E.toInt(),
        0xFF6E3D9A.toInt(), 0xFFA99BD6.toInt(), 0xFF2C3F9E.toInt(), 0xFF2F6CC0.toInt(),
        0xFF6DB3E8.toInt(), 0xFF1FA6A0.toInt(), 0xFF1E8A55.toInt(), 0xFF5FA83A.toInt(),
        0xFFB5D66A.toInt(), 0xFF6E7A2E.toInt(), 0xFF2F5236.toInt(), 0xFFEFC3A0.toInt(),
        0xFFA0522D.toInt(), 0xFF6B4A2E.toInt(), 0xFF8E98A3.toInt(), 0xFF232323.toInt()
    )
    val names = listOf(
        "Citrongul", "Solgul", "Okker", "Orange", "Zinnober", "Karmin", "Rosa", "Magenta",
        "Violet", "Lavendel", "Ultramarin", "Koboltblå", "Himmelblå", "Turkis", "Smaragd", "Græsgrøn",
        "Lysegrøn", "Oliven", "Mørkegrøn", "Hudfarve", "Br. sienna", "Umbra", "Kold grå", "Sort"
    )

    fun nameOf(color: Int): String {
        if (color == 0) return "Grafit"
        if (color or 0xFF000000.toInt() == Color.WHITE) return "Hvid"
        val i = colors.indexOf(color)
        return if (i >= 0) names[i] else "Egen farve"
    }

    /** Betegnelser for hårdhed afhænger af materialet. Værdien er hårdhedsindeks 0–4. */
    const val SCALE_PENCIL = 0
    const val SCALE_CHARCOAL = 1
    const val SCALE_COLOR = 2

    fun scaleOptions(kind: Int): List<Pair<Int, String>> = when (kind) {
        SCALE_CHARCOAL -> listOf(0 to "Pilekul", 1 to "Hård", 2 to "Mellem", 4 to "Blød")
        SCALE_COLOR -> listOf(1 to "Fast", 3 to "Blød")
        else -> HARDNESSES.mapIndexed { i, h -> i to h.name }
    }

    fun gradeName(kind: Int, hardness: Int): String =
        scaleOptions(kind).minByOrNull { kotlin.math.abs(it.first - hardness) }?.second ?: ""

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
 * color: 0 = grafit, ellers farveblyant (ARGB).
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
    val media: Int = 0,
    val color: Int = 0,
    /** Papirets tand: 0 glat, 1 normal, 2 groft. */
    val grain: Int = 1,
    /** Polering: hårdt tryk med farve lukker papirkornet. */
    val burnish: Boolean = false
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

/** Fælles malinger: grafit med papirkorn pr. hårdhed, kul, viskelæder. */
class PencilBrush {
    private val graphiteTex: Array<Bitmap> = Array(HARDNESSES.size) { i -> makeGraphiteTex(HARDNESSES[i], i) }
    val graphite: Array<Paint> = Array(HARDNESSES.size) { i -> texPaint(graphiteTex[i], 1f) }
    private val grainPaints = HashMap<String, Paint>()
    val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF141414.toInt() }

    private fun texPaint(tex: Bitmap, scale: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = BitmapShader(tex, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply {
            if (scale != 1f) setLocalMatrix(Matrix().apply { setScale(scale, scale) })
        }
    }

    /** Tekstur skaleret efter papirets tand (glat = fint korn, groft = stort korn). */
    fun paperPaint(media: Int, hardIdx: Int, grain: Int): Paint {
        val scale = when (grain) { 0 -> 0.55f; 2 -> 1.9f; else -> 1f }
        if (scale == 1f) return if (media == Media.CHARCOAL) charcoal else graphite[hardIdx]
        val key = "$media/$hardIdx/$grain"
        return grainPaints.getOrPut(key) {
            texPaint(if (media == Media.CHARCOAL) charcoalTex else graphiteTex[hardIdx], scale)
        }
    }
    val eraser = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    val knead = Paint(Paint.ANTI_ALIAS_FLAG)
    val dust = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF151515.toInt() }

    private val charcoalTex: Bitmap = run {
        val n = 192
        val rnd = Random(99)
        val px = IntArray(n * n)
        val cw = n / 6 + 2
        val coarse = FloatArray(cw * cw) { rnd.nextFloat() }
        for (y in 0 until n) for (x in 0 until n) {
            val c = coarse[(y / 6) * cw + (x / 6)]
            val v = 0.55f * c + 0.45f * rnd.nextFloat()
            val a = if (v < 0.28f) (v * 120).toInt() else (130 + v * 125).toInt()
            px[y * n + x] = (a.coerceIn(0, 255) shl 24) or 0x111111
        }
        Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888)
    }
    val charcoal: Paint = texPaint(charcoalTex, 1f)

    private fun makeGraphiteTex(h: Hardness, i: Int): Bitmap {
        val n = 128
        val rnd = Random(7 + i)
        val px = IntArray(n * n) {
            val v = rnd.nextFloat()
            val a = if (v < h.gap) (20 + v / h.gap * 60).toInt()
            else (150 + (v - h.gap) / (1f - h.gap) * 105).toInt()
            (a.coerceIn(0, 255) shl 24) or h.color
        }
        return Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888)
    }

    /**
     * Farvet udgave af en tekstur: kornet bevares, farven udskiftes, og den lægges på
     * med MULTIPLY — som gennemsigtige farveblyanter (gul over blå bliver grøn).
     */
    fun tinted(base: Paint, color: Int, multiply: Boolean = true) = Paint(base).apply {
        colorFilter = PorterDuffColorFilter(color or 0xFF000000.toInt(), PorterDuff.Mode.SRC_IN)
        if (multiply) blendMode = BlendMode.MULTIPLY
    }

    companion object {
        /** Lys farve? (hvid, lyse pasteller) — skal dække i stedet for at blandes. */
        fun isLight(color: Int): Boolean {
        if (color == 0) return false
            val l = 0.299f * Color.red(color) + 0.587f * Color.green(color) + 0.114f * Color.blue(color)
            return l > 215f
        }
    }
}

/**
 * Lægger små aftryk langs stregen og opdaterer lagets materialekort (mask).
 * Tilfældighed er seedet pr. streg, så fortryd/gendan genskaber stregen helt ens.
 */
class StrokePainter(
    private val brush: PencilBrush,
    private val s: Stroke,
    private val layer: Bitmap,
    mask: Bitmap? = null,
    /** Højlyslag: gennemsigtigt lag, hvor farver dækker (hvid kridt på farvet papir). */
    private val light: Boolean = false
) {
    private var painted = 0
    private var leftover = 0f
    private val rnd = Random(s.seed)
    private val hardIdx = s.hardness.coerceIn(0, HARDNESSES.size - 1)
    private val hard = HARDNESSES[hardIdx]

    // Materialekort
    private val maskBmp = mask
    private val maskCanvas = mask?.let { Canvas(it) }
    private val maskSet = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC) }
    private val maskLift = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT) }
    private val loose = Media.looseness(s.media, s.hardness)

    // Maling til blyant (grafit eller farve)
    private val basePaint = if (s.media == Media.FINELINER) brush.ink else brush.paperPaint(s.media, hardIdx, s.grain)
    private val drawPaint = when {
        s.media == Media.FINELINER -> Paint(brush.ink).apply {
            if (s.color != 0) { color = s.color or 0xFF000000.toInt(); if (!light) blendMode = BlendMode.MULTIPLY }
        }
        s.color != 0 -> brush.tinted(basePaint, s.color, multiply = !light)
        else -> basePaint
    }
    /** Polering: ensfarvet (uden korn) så hullerne i papiret lukkes. */
    private val burnishPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (s.color != 0) s.color or 0xFF000000.toInt() else Color.BLACK
        if (!light) blendMode = BlendMode.MULTIPLY
    }
    private val lift = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT) }
    private val dustPaint = if (s.color != 0) Paint(brush.dust).apply { color = s.color } else brush.dust

    // Udtværing
    private var bufR = 0
    private var buf: Bitmap? = null
    private var bufCanvas: Canvas? = null
    private val pickupPaint = Paint()
    private val smudgePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    /** Mørkner kun: skubber pigment ud i lysere områder uden at viske ud. */
    private val smudgeDark = Paint(Paint.ANTI_ALIAS_FLAG).apply { blendMode = BlendMode.DARKEN }
    private val pickupDark = Paint().apply { blendMode = BlendMode.DARKEN }
    private val shaderMatrix = Matrix()

    private val mediaMul = when (s.media) {
        Media.STICK -> 2.2f
        Media.CHARCOAL -> 1.7f
        else -> 1f
    }

    private fun tiltAmount(t: Float): Float =
        if (s.tiltStrength <= 0f) 0f
        else ((t - s.tiltStart) / 0.5f).coerceIn(0f, 1f) * s.tiltStrength

    /** Udtværing: hvor løst er materialet her? (0 = blyant, 1 = kul) */
    private fun smudgeLoose(x: Float, y: Float): Float {
        if (s.media != Media.AUTO) return Media.looseness(s.media, 1)
        val m = maskBmp ?: return 0.12f
        val xi = x.toInt()
        val yi = y.toInt()
        if (xi !in 0 until m.width || yi !in 0 until m.height) return 0.12f
        val raw = Color.alpha(m.getPixel(xi, yi))
        if (raw in 1..4) return -1f // blæk
        return (raw / 255f).coerceAtLeast(0.12f)
    }

    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

    private fun radius(p: Float): Float = when (s.tool) {
        ToolId.ERASER -> s.size * (0.75f + 0.25f * p)
        ToolId.SMUDGE, ToolId.KNEAD, ToolId.BLEND -> s.size * (0.6f + 0.4f * p)
        ToolId.WATER -> s.size * (0.7f + 0.3f * p)
        else -> if (s.media == Media.FINELINER) s.size * 0.5f * (0.85f + 0.15f * p)
        else s.size * hard.sizeMul * mediaMul * (0.35f + 0.65f * p)
    }

    private fun spacing(p: Float): Float {
        val f = when (s.tool) {
            ToolId.ERASER, ToolId.KNEAD -> 0.25f
            ToolId.SMUDGE -> 0.15f
            ToolId.BLEND, ToolId.WATER -> 0.3f
            else -> when (s.media) {
                Media.STICK -> 0.2f
                Media.FINELINER -> 0.12f
                else -> 0.3f
            }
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
        if (s.sym >= 100) {
            // Kalejdoskop: n drejede kopier + spejlinger omkring midten
            val n = (s.sym - 100).coerceIn(2, 24)
            val dx = x - s.axisX
            val dy = y - s.axisY
            for (k in 0 until n) {
                val a = (2 * PI * k / n).toFloat()
                val ca = kotlin.math.cos(a)
                val sa = kotlin.math.sin(a)
                one(c, s.axisX + dx * ca - dy * sa, s.axisY + dx * sa + dy * ca, p, tilt, orient + a)
                // spejlet (om x-aksen) og drejet
                one(c, s.axisX + dx * ca + dy * sa, s.axisY + dx * sa - dy * ca, p, tilt, -orient + a)
            }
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
                val a = if (s.strength > 0.5f) (30 + 225 * p).toInt().coerceIn(0, 255) else 255
                val r = radius(p)
                if (light) {
                    lift.shader = null
                    lift.alpha = a
                    c.drawCircle(x, y, r, lift)
                } else {
                    brush.eraser.alpha = a
                    c.drawCircle(x, y, r, brush.eraser)
                }
                maskCanvas?.let { maskLift.alpha = a; it.drawCircle(x, y, r, maskLift) }
            }
            ToolId.KNEAD -> knead(c, x, y, p)
            ToolId.BLEND -> blur(c, x, y, p, water = false)
            ToolId.WATER -> blur(c, x, y, p, water = true)
            else -> pencil(c, x, y, p, tilt, orient)
        }
    }

    private val blurPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val blurDark = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { blendMode = BlendMode.DARKEN }
    private val blurMul = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { blendMode = BlendMode.MULTIPLY }
    private val waterCarry = Paint(Paint.ANTI_ALIAS_FLAG).apply { blendMode = BlendMode.DARKEN }

    /**
     * Blender (farveløs blyant): smelter farverne sammen og fylder papirets korn.
     * Vandpensel (akvarel): opløser stregerne til bløde, flydende felter.
     */
    private fun blur(c: Canvas, x: Float, y: Float, p: Float, water: Boolean) {
        val r = max(radius(p), 2f)
        val left = (x - r * 1.3f).toInt().coerceAtLeast(0)
        val top = (y - r * 1.3f).toInt().coerceAtLeast(0)
        val right = (x + r * 1.3f).toInt().coerceAtMost(layer.width)
        val bottom = (y + r * 1.3f).toInt().coerceAtMost(layer.height)
        val w = right - left
        val h = bottom - top
        if (w < 4 || h < 4) return
        val f = if (water) 7 else 4
        val sw = (w / f).coerceAtLeast(1)
        val sh = (h / f).coerceAtLeast(1)
        val region = Bitmap.createBitmap(layer, left, top, w, h)
        val small = Bitmap.createScaledBitmap(region, sw, sh, true)
        region.recycle()
        val m = Matrix().apply {
            setScale(w / sw.toFloat(), h / sh.toFloat())
            postTranslate(left.toFloat(), top.toFloat())
        }
        val bs = BitmapShader(small, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(m) }
        val black = 0xFF000000.toInt()
        val mask = RadialGradient(x, y, r, intArrayOf(black, black, 0), floatArrayOf(0f, if (water) 0.55f else 0.35f, 1f), Shader.TileMode.CLAMP)
        val sh2 = ComposeShader(bs, mask, PorterDuff.Mode.DST_IN)
        val st = s.strength.coerceIn(0.05f, 1f)
        if (water) {
            if (light) {
                blurPaint.shader = sh2
                blurPaint.alpha = (st * (0.45f + 0.5f * p) * 255).toInt().coerceIn(0, 255)
                c.drawCircle(x, y, r, blurPaint)
            } else {
                // Pigmentet opløses: det flyder ud i det hvide (mørkner kun), korn fyldes,
                // og farven bliver lidt mere mættet – som akvarelblyant med vand.
                blurDark.shader = sh2
                blurDark.alpha = (st * (0.55f + 0.45f * p) * 255).toInt().coerceIn(0, 255)
                c.drawCircle(x, y, r * 1.1f, blurDark)
                blurMul.shader = sh2
                blurMul.alpha = (st * 0.18f * 255).toInt().coerceIn(0, 255)
                c.drawCircle(x, y, r, blurMul)
                blurPaint.shader = sh2
                blurPaint.alpha = (st * 0.2f * 255).toInt().coerceIn(0, 255)
                c.drawCircle(x, y, r, blurPaint)
                // Penslen trækker opløst farve med sig
                carryWater(c, x, y, r, st)
            }
        } else {
            if (!light) {
                blurDark.shader = sh2
                blurDark.alpha = (st * (0.3f + 0.6f * p) * 255).toInt().coerceIn(0, 255)
                c.drawCircle(x, y, r, blurDark)
            }
            blurPaint.shader = sh2
            blurPaint.alpha = (st * (0.2f + 0.3f * p) * 255).toInt().coerceIn(0, 255)
            c.drawCircle(x, y, r, blurPaint)
        }
        small.recycle()
    }

    private fun knead(c: Canvas, x: Float, y: Float, p: Float) {
        val r = max(radius(p), 1f)
        val white = Color.WHITE
        brush.knead.shader = RadialGradient(
            x, y, r, intArrayOf(white, white, 0x00FFFFFF), floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP
        )
        // Løst materiale (kul, især pilekul) løftes lettere end fast grafit
        val l = maskBmp?.let { m ->
            val xi = x.toInt(); val yi = y.toInt()
            if (xi in 0 until m.width && yi in 0 until m.height) Color.alpha(m.getPixel(xi, yi)) / 255f else 0f
        } ?: 0f
        val a = ((6 + 40 * p) * (0.3f + 1.4f * s.strength) * lerp(0.7f, 1.6f, l)).toInt().coerceIn(1, 255)
        if (light) {
            lift.shader = brush.knead.shader
            lift.alpha = a
            c.drawCircle(x, y, r, lift)
        } else {
            brush.knead.alpha = a
            c.drawCircle(x, y, r, brush.knead)
        }
        // Æltegummiet tager det løse materiale først
        maskCanvas?.let { maskLift.alpha = (a * 2).coerceAtMost(255); it.drawCircle(x, y, r * 0.8f, maskLift) }
    }

    private fun carryWater(c: Canvas, x: Float, y: Float, r: Float, st: Float) {
        val rr = r.toInt().coerceAtLeast(2)
        if (buf == null) {
            bufR = (s.size * 1.2f).toInt() + 2
            val b = Bitmap.createBitmap(bufR * 2, bufR * 2, Bitmap.Config.ARGB_8888)
            buf = b
            bufCanvas = Canvas(b).also {
                it.drawColor(Color.WHITE)
                it.drawBitmap(layer, bufR - x, bufR - y, null)
            }
            return
        }
        val b = buf!!
        val rad = rr.toFloat().coerceAtMost(bufR.toFloat())
        shaderMatrix.setTranslate(x - bufR, y - bufR)
        val bs = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(shaderMatrix) }
        val black = 0xFF000000.toInt()
        val mask = RadialGradient(x, y, rad, intArrayOf(black, 0), floatArrayOf(0.3f, 1f), Shader.TileMode.CLAMP)
        waterCarry.shader = ComposeShader(bs, mask, PorterDuff.Mode.DST_IN)
        waterCarry.alpha = (st * 0.45f * 255).toInt().coerceIn(0, 255)
        c.drawCircle(x, y, rad, waterCarry)
        // Vandet fortyndes: penslen samler lidt op og bliver gradvist lysere
        pickupPaint.alpha = 110
        bufCanvas!!.drawBitmap(layer, bufR - x, bufR - y, pickupPaint)
        bufCanvas!!.drawColor(0x0CFFFFFF)
    }

    private fun pencil(c: Canvas, x: Float, y: Float, p: Float, tilt: Float, orient: Float) {
        if (s.media == Media.FINELINER) {
            val rr = radius(p)
            drawPaint.alpha = 255
            c.drawCircle(x, y, rr, drawPaint)
            maskCanvas?.let { maskSet.alpha = Media.INK_MARK; it.drawCircle(x, y, rr, maskSet) }
            return
        }
        val r = radius(p)
        val ta = tiltAmount(tilt)
        val paint = drawPaint
        var a = hard.alphaMin + (hard.alphaMax - hard.alphaMin) * p
        a *= when (s.media) {
            Media.CHARCOAL -> 1.5f
            Media.STICK -> 0.75f
            else -> 1f
        }
        if (s.color != 0) a *= 1.6f // farveblyant: lyse farver skal kunne ses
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
            repeat(1 + rnd.nextInt(3)) {
                dustPaint.alpha = (20 + rnd.nextInt(60))
                c.drawCircle(
                    x + (rnd.nextFloat() - 0.5f) * r * 3.6f,
                    y + (rnd.nextFloat() - 0.5f) * r * 3.6f,
                    0.6f + rnd.nextFloat() * 1.2f, dustPaint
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
        if (s.burnish && s.color != 0 && p > 0.8f) {
            burnishPaint.alpha = ((p - 0.8f) * 5f * 110).toInt().coerceIn(0, 255)
            c.drawCircle(cx, cy, r * 0.9f, burnishPaint)
        }
        // Husk materialet: det øverste tydelige lag bestemmer, hvordan det tværes ud
        if (p > 0.2f) maskCanvas?.let {
            maskSet.alpha = (loose * 255).toInt().coerceIn(0, 255)
            it.drawCircle(cx, cy, r, maskSet)
        }
    }

    private fun smudge(c: Canvas, x: Float, y: Float, p: Float) {
        // Blyant sidder fast (kort, svag udtværing); kul er løst pulver (bred, slæber langt)
        val lr = smudgeLoose(x, y)
        val ink = lr < 0f
        val l = if (ink) 0.12f else lr
        val rMul = lerp(0.85f, 1.35f, l)
        if (buf == null) {
            bufR = ceil(s.size * 1.35f).toInt() + 2
            val b = Bitmap.createBitmap(bufR * 2, bufR * 2, Bitmap.Config.ARGB_8888)
            buf = b
            bufCanvas = Canvas(b).also {
                if (!light) it.drawColor(Color.WHITE)
                it.drawBitmap(layer, bufR - x, bufR - y, null)
            }
            return
        }
        val b = buf!!
        val r = max(radius(p) * rMul, 1f).coerceAtMost(bufR.toFloat())
        val strength = (s.strength * lerp(0.55f, 1.15f, l) * (0.4f + 0.6f * p) * (if (ink) 0.08f else 1f)).coerceIn(0f, 1f)
        shaderMatrix.setTranslate(x - bufR, y - bufR)
        val bs = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
            setLocalMatrix(shaderMatrix)
        }
        val black = 0xFF000000.toInt()
        val mask = RadialGradient(
            x, y, r, intArrayOf(black, black, 0), floatArrayOf(0f, lerp(0.5f, 0.15f, l), 1f), Shader.TileMode.CLAMP
        )
        val sh = ComposeShader(bs, mask, PorterDuff.Mode.DST_IN)
        // To dele: en mørknende del, der spreder pigmentet, og en blandende del, der blødgør.
        // Blyant blødgør mest; kul spreder mest og løfter kun lidt.
        smudgeDark.shader = sh
        smudgeDark.alpha = if (light) 0 else (strength * lerp(0.35f, 0.95f, l) * 255).toInt().coerceIn(0, 255)
        if (smudgeDark.alpha > 0) c.drawCircle(x, y, r, smudgeDark)
        smudgePaint.shader = sh
        smudgePaint.alpha = (strength * (if (light) 0.8f else lerp(0.45f, 0.12f, l)) * 255).toInt().coerceIn(0, 255)
        c.drawCircle(x, y, r, smudgePaint)
        // Fingeren samler op: blyant skifter hurtigt farve, kul bliver "beskidt" og holder på pigmentet
        pickupPaint.alpha = lerp(150f, 60f, l).toInt()
        bufCanvas!!.drawBitmap(layer, bufR - x, bufR - y, pickupPaint)
        pickupDark.alpha = if (light) 0 else lerp(0f, 140f, l).toInt()
        if (pickupDark.alpha > 0) bufCanvas!!.drawBitmap(layer, bufR - x, bufR - y, pickupDark)
        if (l > 0.6f && !light) {
            bufCanvas!!.drawColor(0x04FFFFFF)
            if (rnd.nextFloat() < 0.25f) {
                brush.dust.alpha = 15 + rnd.nextInt(35)
                c.drawCircle(
                    x + (rnd.nextFloat() - 0.5f) * r * 2.4f, y + (rnd.nextFloat() - 0.5f) * r * 2.4f,
                    0.6f + rnd.nextFloat(), brush.dust
                )
            }
        }
    }
}
