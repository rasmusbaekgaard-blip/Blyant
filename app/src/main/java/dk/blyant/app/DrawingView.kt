package dk.blyant.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.random.Random

/**
 * Tegneflade der efterligner en blyant: trykfølsom, med papirkorn.
 * Alt tegnes i et gennemsigtigt lag oven på hvidt; viskelæderet sletter i laget.
 * Hver streg gemmes som punkter, så fortryd/gendan kan genskabe billedet præcist.
 */
class DrawingView(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    enum class Tool { PENCIL, ERASER }

    var tool = Tool.PENCIL
        set(value) { field = value; invalidate() }

    /** Blyantens radius i px ved fuldt tryk. */
    var pencilSize = 3f * resources.displayMetrics.density

    /** Viskelæderets radius i px. */
    var eraserSize = 16f * resources.displayMetrics.density

    /** Når sand, ignoreres fingre og håndflade – kun pennen tegner. */
    var onlyStylus = true

    /** Kaldes når fortryd/gendan-mulighederne ændrer sig. */
    var onHistoryChanged: (() -> Unit)? = null

    // ---------- Historik ----------

    private sealed class Action
    private class StrokeAction(val stroke: Stroke) : Action()
    private object ClearAction : Action()

    private val actions = ArrayList<Action>()
    private val redoStack = ArrayList<Action>()

    val canUndo get() = actions.isNotEmpty() && current == null
    val canRedo get() = redoStack.isNotEmpty() && current == null

    // ---------- Lag ----------

    private var layer: Bitmap? = null
    private var layerCanvas: Canvas? = null

    /** Tidligere tegning, gendannet efter app'en har været lukket. */
    private var base: Bitmap? = null

    private val brush = PencilBrush()

    // ---------- Igangværende streg ----------

    private var current: Stroke? = null
    private var painter: StrokePainter? = null
    private var activePointerId = MotionEvent.INVALID_POINTER_ID

    // Viskelæder-markør (vises når pennen svæver eller visker)
    private var cursorX = 0f
    private var cursorY = 0f
    private var cursorVisible = false
    private var cursorErasing = false
    private val cursorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = resources.displayMetrics.density
        color = Color.argb(140, 80, 80, 80)
    }

    init {
        // Software-lag er ikke nødvendigt; vi tegner selv i et bitmap.
        isFocusable = true
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w <= 0 || h <= 0) return
        // Kvadratisk lag på den længste side, så intet beskæres ved rotation.
        val side = max(w, h)
        val old = layer
        if (old == null || old.width < side) {
            layer = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
            layerCanvas = Canvas(layer!!)
            redrawAll()
            old?.recycle()
        }
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(Color.WHITE)
        layer?.let { canvas.drawBitmap(it, 0f, 0f, null) }
        if (cursorVisible && (tool == Tool.ERASER || cursorErasing)) {
            canvas.drawCircle(cursorX, cursorY, eraserSize, cursorPaint)
        }
    }

    // ---------- Input ----------

    private fun acceptsTool(toolType: Int): Boolean =
        !onlyStylus ||
            toolType == MotionEvent.TOOL_TYPE_STYLUS ||
            toolType == MotionEvent.TOOL_TYPE_ERASER ||
            toolType == MotionEvent.TOOL_TYPE_MOUSE

    private fun pressureAt(e: MotionEvent, index: Int, historyPos: Int = -1): Float {
        val type = e.getToolType(index)
        if (type != MotionEvent.TOOL_TYPE_STYLUS && type != MotionEvent.TOOL_TYPE_ERASER) {
            return 0.55f // finger/mus: fast mellemtryk
        }
        val p = if (historyPos >= 0) e.getHistoricalPressure(index, historyPos) else e.getPressure(index)
        return p.coerceIn(0f, 1f)
    }

    private fun wantsErase(e: MotionEvent, index: Int): Boolean {
        val stylusButtons = MotionEvent.BUTTON_STYLUS_PRIMARY or MotionEvent.BUTTON_STYLUS_SECONDARY
        return tool == Tool.ERASER ||
            e.getToolType(index) == MotionEvent.TOOL_TYPE_ERASER ||
            (e.buttonState and stylusButtons) != 0
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (current != null) return true // tegner allerede med en anden pointer
                val idx = e.actionIndex
                if (!acceptsTool(e.getToolType(idx))) return true // ignorer håndflade/finger
                requestUnbufferedDispatch(e) // lavere latens
                parent?.requestDisallowInterceptTouchEvent(true)

                val erase = wantsErase(e, idx)
                val stroke = Stroke(erase, if (erase) eraserSize else pencilSize, Random.nextLong())
                current = stroke
                painter = StrokePainter(brush, stroke)
                activePointerId = e.getPointerId(idx)
                cursorErasing = erase
                cursorVisible = true
                cursorX = e.getX(idx); cursorY = e.getY(idx)

                stroke.add(e.getX(idx), e.getY(idx), max(pressureAt(e, idx), 0.05f))
                paintCurrent()
                onHistoryChanged?.invoke()
            }

            MotionEvent.ACTION_MOVE -> {
                val stroke = current ?: return true
                val idx = e.findPointerIndex(activePointerId)
                if (idx < 0) return true
                for (h in 0 until e.historySize) {
                    stroke.add(e.getHistoricalX(idx, h), e.getHistoricalY(idx, h), pressureAt(e, idx, h))
                }
                stroke.add(e.getX(idx), e.getY(idx), pressureAt(e, idx))
                cursorX = e.getX(idx); cursorY = e.getY(idx)
                paintCurrent()
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val stroke = current ?: return true
                val idx = e.actionIndex
                if (e.getPointerId(idx) != activePointerId) return true
                if ((e.flags and MotionEvent.FLAG_CANCELED) != 0) {
                    cancelStroke() // systemet vurderede det som håndflade
                } else {
                    val p = pressureAt(e, idx)
                    if (p > 0f) stroke.add(e.getX(idx), e.getY(idx), p)
                    paintCurrent()
                    finishStroke()
                }
            }

            MotionEvent.ACTION_CANCEL -> if (current != null) cancelStroke()
        }
        invalidate()
        return true
    }

    override fun onHoverEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> {
                cursorX = e.x; cursorY = e.y
                cursorVisible = true
                cursorErasing = wantsErase(e, 0)
            }
            MotionEvent.ACTION_HOVER_EXIT -> cursorVisible = false
        }
        invalidate()
        return true
    }

    private fun paintCurrent() {
        val c = layerCanvas ?: return
        painter?.paintNew(c)
    }

    private fun finishStroke() {
        current?.let { actions.add(StrokeAction(it)) }
        redoStack.clear()
        current = null
        painter = null
        activePointerId = MotionEvent.INVALID_POINTER_ID
        if (tool != Tool.ERASER) cursorVisible = false
        onHistoryChanged?.invoke()
    }

    private fun cancelStroke() {
        current = null
        painter = null
        activePointerId = MotionEvent.INVALID_POINTER_ID
        cursorVisible = false
        redrawAll()
        onHistoryChanged?.invoke()
    }

    // ---------- Historik-handlinger ----------

    fun undo() {
        if (!canUndo) return
        redoStack.add(actions.removeAt(actions.size - 1))
        redrawAll()
        invalidate()
        onHistoryChanged?.invoke()
    }

    fun redo() {
        if (!canRedo) return
        val a = redoStack.removeAt(redoStack.size - 1)
        actions.add(a)
        val c = layerCanvas
        if (c != null) {
            when (a) {
                is StrokeAction -> StrokePainter(brush, a.stroke).paintNew(c)
                ClearAction -> layer?.eraseColor(Color.TRANSPARENT)
            }
        }
        invalidate()
        onHistoryChanged?.invoke()
    }

    fun clear() {
        if (current != null) return
        if (actions.lastOrNull() == ClearAction) return
        if (actions.isEmpty() && base == null) return
        actions.add(ClearAction)
        redoStack.clear()
        layer?.eraseColor(Color.TRANSPARENT)
        invalidate()
        onHistoryChanged?.invoke()
    }

    private fun redrawAll() {
        val bmp = layer ?: return
        val c = layerCanvas ?: return
        bmp.eraseColor(Color.TRANSPARENT)
        // Start efter seneste "Ryd" – alt før er alligevel væk.
        val start = actions.indexOfLast { it == ClearAction }
        if (start < 0) base?.let { c.drawBitmap(it, 0f, 0f, null) }
        for (i in (start + 1) until actions.size) {
            val a = actions[i]
            if (a is StrokeAction) StrokePainter(brush, a.stroke).paintNew(c)
        }
    }

    // ---------- Eksport / autogem ----------

    /** Billedet som det ses på skærmen: sort på hvid, i skærmens størrelse. */
    fun exportBitmap(): Bitmap {
        val w = max(width, 1)
        val h = max(height, 1)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(Color.WHITE)
        layer?.let { c.drawBitmap(it, 0f, 0f, null) }
        return out
    }

    /** Kopi af det gennemsigtige lag til autogem. */
    fun snapshotLayer(): Bitmap? = layer?.copy(Bitmap.Config.ARGB_8888, false)

    /** Gendan en tidligere tegning som udgangspunkt (kan viskes ud, men ikke fortrydes væk). */
    fun restoreBase(bmp: Bitmap) {
        base = bmp
        redrawAll()
        invalidate()
    }

    val isEmpty: Boolean
        get() {
            val start = actions.indexOfLast { it == ClearAction }
            val hasStrokes = actions.size > start + 1
            return !hasStrokes && (start >= 0 || base == null)
        }
}

/** Én streg: punkter med tryk. */
class Stroke(val erase: Boolean, val size: Float, val seed: Long) {
    var xs = FloatArray(128)
        private set
    var ys = FloatArray(128)
        private set
    var ps = FloatArray(128)
        private set
    var count = 0
        private set

    fun add(x: Float, y: Float, p: Float) {
        if (count == xs.size) {
            xs = xs.copyOf(count * 2)
            ys = ys.copyOf(count * 2)
            ps = ps.copyOf(count * 2)
        }
        xs[count] = x; ys[count] = y; ps[count] = p
        count++
    }
}

/** Fælles maling: grafit med papirkorn og et viskelæder. */
class PencilBrush {
    val graphite: Paint
    val eraser = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        color = Color.BLACK
    }

    init {
        // Papirkorn: en flise med tilfældig gennemsigtighed, låst til lærredet
        // (ligesom papirets struktur), så grafitten "fanger" på toppene.
        val n = 128
        val rnd = Random(7)
        val px = IntArray(n * n) {
            val v = rnd.nextFloat()
            val a = if (v < 0.18f) (30 + v * 300).toInt() else (150 + v * 105).toInt()
            (a.coerceIn(0, 255) shl 24) or 0x1C1C1C
        }
        val tex = Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888)
        graphite = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = BitmapShader(tex, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        }
    }
}

/**
 * Lægger små "aftryk" langs stregen. Lyst tryk = smal og lys streg,
 * hårdt tryk = bred og mørk. Overlappende aftryk bygger mørket op som grafit.
 * Tilfældigheden er seedet pr. streg, så fortryd genskaber stregen helt ens.
 */
class StrokePainter(private val brush: PencilBrush, private val s: Stroke) {
    private var painted = 0
    private var leftover = 0f
    private val rnd = Random(s.seed)

    private fun curve(p: Float) = p.pow(0.85f)

    private fun radius(p: Float): Float =
        if (s.erase) s.size * (0.75f + 0.25f * p)
        else s.size * (0.35f + 0.65f * curve(p))

    private fun spacing(p: Float): Float =
        max(0.5f, radius(p) * if (s.erase) 0.25f else 0.3f)

    fun paintNew(c: Canvas) {
        while (painted < s.count) {
            val i = painted
            val x = s.xs[i]; val y = s.ys[i]; val p = s.ps[i]
            if (i == 0) {
                dab(c, x, y, p)
                leftover = spacing(p)
            } else {
                val x0 = s.xs[i - 1]; val y0 = s.ys[i - 1]; val p0 = s.ps[i - 1]
                val dist = hypot(x - x0, y - y0)
                var t = leftover
                while (t <= dist) {
                    val f = if (dist > 0f) t / dist else 1f
                    val pp = p0 + (p - p0) * f
                    dab(c, x0 + (x - x0) * f, y0 + (y - y0) * f, pp)
                    t += spacing(pp)
                }
                leftover = t - dist
            }
            painted++
        }
    }

    private fun dab(c: Canvas, x: Float, y: Float, p: Float) {
        val r = radius(p)
        if (s.erase) {
            c.drawCircle(x, y, r, brush.eraser)
            return
        }
        val cp = curve(p)
        brush.graphite.alpha = (10 + 85 * cp).toInt().coerceIn(0, 255)
        val jx = (rnd.nextFloat() - 0.5f) * r * 0.35f
        val jy = (rnd.nextFloat() - 0.5f) * r * 0.35f
        c.drawCircle(x + jx, y + jy, r, brush.graphite)
    }
}
