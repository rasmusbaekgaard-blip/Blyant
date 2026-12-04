package dk.blyant.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.Rect
import android.os.SystemClock
import android.util.AttributeSet
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import java.util.Locale
import java.util.TreeMap
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Tegnefladen for én side. To lag (skitse og rent), begge uigennemsigtigt hvide,
 * som ganges (MULTIPLY) oven på papir, underlag og mønster.
 */
class DrawingView(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    companion object {
        const val SKETCH = 0
        const val INK = 1
        private const val PERSP_NONE = 0
        private const val PERSP_PENDING = 1
        private const val PERSP_LOCKED = 2
        private const val SEL_NONE = 0
        private const val SEL_MOVE = 1
        private const val SEL_SCALE = 2
        private const val SEL_ROTATE = 3
    }

    private val density = resources.displayMetrics.density

    // ---------- Indstillinger ----------

    var tool = ToolId.PENCIL
        set(value) {
            if (field == ToolId.LASSO && value != ToolId.LASSO) commitSelection()
            field = value
            invalidate()
        }
    var hardness = 1
    var pencilSize = 6f
    var eraserSize = 36f
    var smudgeSize = 40f
    var smudgeStrength = 0.6f
    var gamma = 1f
    var minPressure = 0f
    var smoothing = 0.3f
    var tiltStrength = 0.5f
    var tiltStartDeg = 50f
    var sideButtonMode = 0
    var onlyStylus = true
    var shapesEnabled = true
    var hoverMenuEnabled = false
    var debug = false
        set(value) { field = value; invalidate() }
    var keyButtonHeld = false

    var onHistoryChanged: (() -> Unit)? = null
    var onSelectionChanged: ((Boolean) -> Unit)? = null
    /** Langt tryk med en finger (eller pennen holdt stille i luften): vis hurtigmenu. */
    var onQuickMenu: ((Float, Float) -> Unit)? = null

    var activeLayer = INK
    var sketchVisible = true
        set(value) { field = value; invalidate() }
    var sketchOpacity = 0.6f
        set(value) { field = value; sketchPaint = Paper.sketchPaint(value, sketchBlue); invalidate() }
    var sketchBlue = true
        set(value) { field = value; sketchPaint = Paper.sketchPaint(sketchOpacity, value); invalidate() }
    var underAlpha = 0.5f
        set(value) {
            field = value
            underPaint.alpha = (value * 255).toInt().coerceIn(0, 255)
            dirty = true
            invalidate()
        }
    var paper = Paper.PLAIN
        set(value) { field = value; dirty = true; invalidate() }
    var tone = 0
        set(value) { field = value; dirty = true; invalidate() }
    var texture = false
        set(value) { field = value; invalidate() }

    /** 0 = fra, 1 = lodret akse, 2 = vandret akse, 3 = begge. */
    var symmetry = 0
        set(value) { field = value; invalidate() }

    /** 0 = fra, 1 = ét forsvindingspunkt, 2 = to. */
    var perspective = 0
        set(value) {
            field = value
            val l = layers[INK]
            if (value > 0 && l != null && vpFor != "${l.width}x${l.height}") placeVps(l.width, l.height)
            invalidate()
        }

    var dirty = false
    var locked = false

    val ruler = Ruler()
    var rulerVisible: Boolean
        get() = ruler.visible
        set(value) {
            ruler.visible = value
            val l = layers[INK]
            if (value && l != null && !ruler.isPlacedFor(l.width, l.height)) ruler.place(l.width, l.height)
            invalidate()
        }

    // ---------- Historik ----------

    private val actions = ArrayList<Action>()
    private val redoStack = ArrayList<Action>()
    private val checkpoints = TreeMap<Int, Array<Bitmap>>()
    private var basesDirty = false

    val canUndo get() = (actions.isNotEmpty() || selActive) && current == null
    val canRedo get() = redoStack.isNotEmpty() && current == null && !selActive

    // ---------- Side ----------

    private val layers = arrayOfNulls<Bitmap>(2)
    private val canvases = arrayOfNulls<Canvas>(2)
    private val bases = arrayOfNulls<Bitmap>(2)
    private var under: Bitmap? = null
    private var underState = 0
    private val brush = PencilBrush()

    val hasUnderlay get() = under != null

    // ---------- Visning ----------

    private val viewMatrix = Matrix()
    private val inverse = Matrix()
    private val mv = FloatArray(9)
    private var fitScale = 1f
    private val underPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = 128 }
    private val multiplyPaint = Paper.multiplyPaint()
    private var sketchPaint = Paper.sketchPaint(0.6f, true)
    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x55E0782A; strokeWidth = 1.5f
    }
    private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x99B04FD0.toInt(); strokeWidth = 2f
        pathEffect = DashPathEffect(floatArrayOf(16f, 12f), 0f)
    }
    private val vpPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCCE0782A.toInt() }
    private val selPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF2F6FB0.toInt(); style = Paint.Style.STROKE; strokeWidth = 2f
        pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF2F6FB0.toInt() }
    private val handleFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }

    // ---------- Streg ----------

    private var current: Stroke? = null
    private var painter: StrokePainter? = null
    private var currentLayer = INK
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var currentIsPen = false
    private var lastStylusTime = 0L
    private var hoverButtonHeld = false
    private var rulerEdge = 0
    private val pt = FloatArray(2)
    private val proj = FloatArray(2)

    // Former
    private var snapped = false
    private var holdX = 0f
    private var holdY = 0f
    private val holdRunnable = Runnable { trySnapShape() }

    // Perspektiv
    private val vp1 = PointF()
    private val vp2 = PointF()
    private var vpFor = ""
    private var perspState = PERSP_NONE
    private var perspUx = 0f
    private var perspUy = 0f
    private var vpDrag = -1

    // Markering (lasso)
    private var lassoPts: ArrayList<Float>? = null
    private var lassoPointer = MotionEvent.INVALID_POINTER_ID
    private var selActive = false
    private var selLayer = INK
    private var selPts = FloatArray(0)
    private var selRect = Rect()
    private var selSrc: Bitmap? = null
    private val selMatrix = Matrix()
    private val selStartMatrix = Matrix()
    private var selCopy = false
    private var selDrag = SEL_NONE
    private var selStartX = 0f
    private var selStartY = 0f

    // ---------- Fingre ----------

    private val fingers = LinkedHashMap<Int, PointF>()
    private var gestureActive = false
    private var gestureStart = 0L
    private var gestureMaxPointers = 0
    private var gestureMoved = 0f
    private var lastCx = 0f
    private var lastCy = 0f
    private var lastSpan = 0f
    private var rulerMode = false
    private var lastAngle = 0f
    private var suppressGesture = false
    private var longX = 0f
    private var longY = 0f
    private val longPressRunnable = Runnable {
        if (gestureActive && fingers.size == 1 && gestureMoved < 15f * density) {
            suppressGesture = true
            gestureActive = false
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            onQuickMenu?.invoke(longX, longY)
        }
    }

    // Hurtigmenu med pennen i luften
    private var hoverAnchorX = 0f
    private var hoverAnchorY = 0f
    private val hoverRunnable = Runnable {
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        onQuickMenu?.invoke(hoverAnchorX, hoverAnchorY)
    }

    // ---------- Markør / pentest ----------

    private var cursorX = 0f
    private var cursorY = 0f
    private var cursorVisible = false
    private var cursorTool = ToolId.PENCIL
    private val cursorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        color = Color.argb(150, 80, 80, 80)
    }
    private var debugMotion = "Rør skærmen med pennen…"
    private var debugKey = "Tast: –"
    private val debugText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 15f * density
    }
    private val debugBg = Paint().apply { color = Color.argb(200, 30, 30, 30) }

    private val stylusButtonMask = MotionEvent.BUTTON_STYLUS_PRIMARY or
        MotionEvent.BUTTON_STYLUS_SECONDARY or
        MotionEvent.BUTTON_SECONDARY or
        MotionEvent.BUTTON_TERTIARY

    // =====================================================================
    // Side
    // =====================================================================

    fun setBlankPage(w: Int, h: Int, paperType: Int, toneIdx: Int) {
        fun blank() = Bitmap.createBitmap(max(w, 1), max(h, 1), Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE)
        }
        setPage(PageBitmaps(blank(), blank(), null), paperType, 0.5f, toneIdx)
    }

    fun setPage(pb: PageBitmaps, paperType: Int, uAlpha: Float, toneIdx: Int) {
        removeCallbacks(holdRunnable)
        discardSelection()
        current = null
        painter = null
        activePointerId = MotionEvent.INVALID_POINTER_ID
        for (i in 0..1) {
            layers[i]?.recycle(); bases[i]?.recycle()
        }
        under?.recycle()
        checkpoints.values.forEach { arr -> arr.forEach { it.recycle() } }
        checkpoints.clear()
        actions.clear()
        redoStack.clear()

        layers[SKETCH] = mutable(pb.sketch)
        layers[INK] = mutable(pb.ink)
        for (i in 0..1) canvases[i] = Canvas(layers[i]!!)
        if (pb.baseInk != null && pb.baseSketch != null && pb.actions.isNotEmpty()) {
            bases[SKETCH] = pb.baseSketch
            bases[INK] = pb.baseInk
            actions.addAll(pb.actions)
            basesDirty = false
        } else {
            pb.baseInk?.recycle(); pb.baseSketch?.recycle()
            for (i in 0..1) bases[i] = layers[i]!!.copy(Bitmap.Config.ARGB_8888, false)
            basesDirty = true
        }
        under = pb.under
        underState = 0
        paper = paperType
        tone = toneIdx
        underAlpha = uAlpha
        dirty = false
        locked = false
        val l = layers[INK]!!
        if (ruler.visible && !ruler.isPlacedFor(l.width, l.height)) ruler.place(l.width, l.height)
        if (perspective > 0 && vpFor != "${l.width}x${l.height}") placeVps(l.width, l.height)
        fitToView()
        onHistoryChanged?.invoke()
    }

    private fun mutable(b: Bitmap): Bitmap =
        if (b.isMutable && b.config == Bitmap.Config.ARGB_8888) b
        else b.copy(Bitmap.Config.ARGB_8888, true).also { b.recycle() }

    fun setUnderlay(bmp: Bitmap) {
        under?.recycle()
        under = bmp
        underState = 1
        dirty = true
        invalidate()
    }

    fun removeUnderlay() {
        if (under == null) return
        under?.recycle()
        under = null
        underState = 2
        dirty = true
        invalidate()
    }

    /** Kopi af siden til gem. Lange historikker foldes delvist ind i udgangspunktet. */
    fun snapshotPage(): PageSnapshot? {
        commitSelection()
        val ink = layers[INK] ?: return null
        val sk = layers[SKETCH] ?: return null
        if (actions.size > 150) collapseHistory(actions.size - 100)
        val u = if (underState == 1) under?.copy(Bitmap.Config.ARGB_8888, false) else null
        val st = underState
        underState = 0
        val writeBases = basesDirty && actions.isNotEmpty()
        val snap = PageSnapshot(
            ink.copy(Bitmap.Config.ARGB_8888, false),
            sk.copy(Bitmap.Config.ARGB_8888, false),
            u, st,
            if (writeBases) bases[INK]?.copy(Bitmap.Config.ARGB_8888, false) else null,
            if (writeBases) bases[SKETCH]?.copy(Bitmap.Config.ARGB_8888, false) else null,
            ArrayList(actions)
        )
        if (writeBases) basesDirty = false
        return snap
    }

    private fun collapseHistory(k: Int) {
        for (l in 0..1) {
            val b = bases[l] ?: continue
            val nb = b.copy(Bitmap.Config.ARGB_8888, true)
            replay(l, nb, Canvas(nb), 0, k)
            b.recycle()
            bases[l] = nb
        }
        repeat(k) { actions.removeAt(0) }
        checkpoints.values.forEach { arr -> arr.forEach { it.recycle() } }
        checkpoints.clear()
        basesDirty = true
    }

    fun renderCurrent(o: RenderOpts): Bitmap? {
        commitSelection()
        val ink = layers[INK] ?: return null
        return Paper.renderPage(ink, layers[SKETCH], under, underAlpha, paper, tone, texture, o)
    }

    // =====================================================================
    // Visning
    // =====================================================================

    fun fitToView() {
        val l = layers[INK] ?: return
        if (width == 0 || height == 0) return
        val s = min(width / l.width.toFloat(), height / l.height.toFloat())
        fitScale = s
        viewMatrix.setScale(s, s)
        viewMatrix.postTranslate((width - l.width * s) / 2f, (height - l.height * s) / 2f)
        viewMatrix.invert(inverse)
        invalidate()
    }

    private fun currentScale(): Float {
        viewMatrix.getValues(mv)
        return mv[Matrix.MSCALE_X]
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fitToView()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(0xFFD9D9D9.toInt())
        val ink = layers[INK] ?: return
        val sk = layers[SKETCH]
        val w = ink.width.toFloat()
        val h = ink.height.toFloat()
        val sc = currentScale()
        canvas.save()
        canvas.concat(viewMatrix)
        Paper.drawBackground(canvas, ink.width, ink.height, tone, texture)
        under?.let { canvas.drawBitmap(it, 0f, 0f, underPaint) }
        if (paper != Paper.PLAIN) Paper.draw(canvas, ink.width, ink.height, paper)
        if (sketchVisible && sk != null) canvas.drawBitmap(sk, 0f, 0f, sketchPaint)
        canvas.drawBitmap(ink, 0f, 0f, multiplyPaint)

        // Flydende markering
        val src = selSrc
        if (selActive && src != null) Transforms.place(canvas, src, selRect, selMatrix)

        // Hjælpelinjer
        if (symmetry and 1 != 0) canvas.drawLine(w / 2, 0f, w / 2, h, axisPaint)
        if (symmetry and 2 != 0) canvas.drawLine(0f, h / 2, w, h / 2, axisPaint)
        if (perspective > 0) drawPerspective(canvas, w, h, sc)
        ruler.draw(canvas)

        // Lasso under tegning
        lassoPts?.let { pts ->
            if (pts.size >= 4) {
                val p = Path()
                p.moveTo(pts[0], pts[1])
                var i = 2
                while (i + 1 < pts.size) { p.lineTo(pts[i], pts[i + 1]); i += 2 }
                selPaint.strokeWidth = 2f / sc
                canvas.drawPath(p, selPaint)
            }
        }
        if (selActive) drawSelectionFrame(canvas, sc)
        canvas.restore()

        if (cursorVisible && (cursorTool == ToolId.ERASER || cursorTool == ToolId.SMUDGE)) {
            val r = (if (cursorTool == ToolId.ERASER) eraserSize else smudgeSize) * sc
            canvas.drawCircle(cursorX, cursorY, r, cursorPaint)
        }
        if (debug) {
            val lh = debugText.textSize * 1.4f
            val top = height - lh * 2 - 16f
            canvas.drawRect(0f, top, width.toFloat(), height.toFloat(), debugBg)
            canvas.drawText(debugMotion, 16f, top + lh, debugText)
            canvas.drawText(debugKey, 16f, top + lh * 2, debugText)
        }
    }

    // =====================================================================
    // Perspektiv
    // =====================================================================

    private fun placeVps(w: Int, h: Int) {
        vp1.set(w * 0.5f, h * 0.42f)
        vp2.set(w * 0.95f, h * 0.42f)
        vp1.x = if (perspective == 2) w * 0.05f else w * 0.5f
        vpFor = "${w}x$h"
    }

    private fun drawPerspective(c: Canvas, w: Float, h: Float, sc: Float) {
        val far = max(w, h) * 3
        guidePaint.strokeWidth = 1.5f / sc
        val vps = if (perspective == 2) listOf(vp1, vp2) else listOf(vp1)
        for (vp in vps) {
            for (k in 0 until 36) {
                val a = Math.toRadians(k * 10.0)
                c.drawLine(vp.x, vp.y, vp.x + far * cos(a).toFloat(), vp.y + far * sin(a).toFloat(), guidePaint)
            }
        }
        // Horisont
        if (perspective == 2) {
            val dx = vp2.x - vp1.x
            val dy = vp2.y - vp1.y
            val len = max(hypot(dx, dy), 1f)
            c.drawLine(vp1.x - dx / len * far, vp1.y - dy / len * far, vp2.x + dx / len * far, vp2.y + dy / len * far, axisPaint)
        } else {
            c.drawLine(-far, vp1.y, far, vp1.y, axisPaint)
        }
        val r = 12f / sc
        for (vp in vps) {
            c.drawCircle(vp.x, vp.y, r * 1.6f, handleFill)
            c.drawCircle(vp.x, vp.y, r, vpPaint)
        }
    }

    private fun hitVp(dx: Float, dy: Float): Int {
        if (perspective == 0) return -1
        val reach = 40f * density / currentScale()
        if (hypot(dx - vp1.x, dy - vp1.y) < reach) return 0
        if (perspective == 2 && hypot(dx - vp2.x, dy - vp2.y) < reach) return 1
        return -1
    }

    // =====================================================================
    // Markering
    // =====================================================================

    private fun selCorners(): FloatArray {
        val r = selRect
        val pts = floatArrayOf(
            r.left.toFloat(), r.top.toFloat(), r.right.toFloat(), r.top.toFloat(),
            r.right.toFloat(), r.bottom.toFloat(), r.left.toFloat(), r.bottom.toFloat(),
            r.exactCenterX(), r.exactCenterY()
        )
        selMatrix.mapPoints(pts)
        return pts
    }

    private fun rotateHandle(c: FloatArray, sc: Float): PointF {
        val mx = (c[0] + c[2]) / 2
        val my = (c[1] + c[3]) / 2
        val dx = mx - c[8]
        val dy = my - c[9]
        val len = max(hypot(dx, dy), 1f)
        val off = 44f * density / sc
        return PointF(mx + dx / len * off, my + dy / len * off)
    }

    private fun drawSelectionFrame(canvas: Canvas, sc: Float) {
        val c = selCorners()
        val p = Path().apply {
            moveTo(c[0], c[1]); lineTo(c[2], c[3]); lineTo(c[4], c[5]); lineTo(c[6], c[7]); close()
        }
        selPaint.strokeWidth = 2f / sc
        canvas.drawPath(p, selPaint)
        val r = 9f * density / sc
        for (i in 0 until 4) {
            canvas.drawCircle(c[i * 2], c[i * 2 + 1], r, handleFill)
            canvas.drawCircle(c[i * 2], c[i * 2 + 1], r * 0.7f, handlePaint)
        }
        val rh = rotateHandle(c, sc)
        canvas.drawLine((c[0] + c[2]) / 2, (c[1] + c[3]) / 2, rh.x, rh.y, selPaint)
        canvas.drawCircle(rh.x, rh.y, r, handleFill)
        canvas.drawCircle(rh.x, rh.y, r * 0.7f, handlePaint)
    }

    private fun selHit(dx: Float, dy: Float): Int {
        val sc = currentScale()
        val c = selCorners()
        val reach = 26f * density / sc
        val rh = rotateHandle(c, sc)
        if (hypot(dx - rh.x, dy - rh.y) < reach) return SEL_ROTATE
        for (i in 0 until 4) if (hypot(dx - c[i * 2], dy - c[i * 2 + 1]) < reach) return SEL_SCALE
        val inv = Matrix()
        if (selMatrix.invert(inv)) {
            val q = floatArrayOf(dx, dy)
            inv.mapPoints(q)
            if (selRect.contains(q[0].toInt(), q[1].toInt())) return SEL_MOVE
        }
        return SEL_NONE
    }

    private fun liftSelection(pts: FloatArray) {
        val l = layers[activeLayer] ?: return
        val c = canvases[activeLayer] ?: return
        val path = Transforms.pathOf(pts)
        val r = Transforms.boundsOf(path, l.width, l.height)
        if (r.width() < 4 || r.height() < 4) return
        selSrc = Transforms.extract(l, path, r)
        Transforms.eraseArea(c, path)
        selPts = pts
        selRect = r
        selLayer = activeLayer
        selMatrix.reset()
        selCopy = false
        selActive = true
        onSelectionChanged?.invoke(true)
        onHistoryChanged?.invoke()
    }

    private fun endSelectionState() {
        selSrc?.recycle()
        selSrc = null
        selActive = false
        selDrag = SEL_NONE
        onSelectionChanged?.invoke(false)
        onHistoryChanged?.invoke()
        invalidate()
    }

    /** Lægger markeringen fast (bliver én fortrydbar handling). */
    fun commitSelection() {
        if (!selActive) return
        redrawLayer(selLayer)
        val identity = selMatrix.isIdentity
        if (!(identity && !selCopy)) {
            val m = FloatArray(9)
            selMatrix.getValues(m)
            val a = TransformAction(selLayer, selPts, m, selCopy, false)
            val l = layers[selLayer]
            val c = canvases[selLayer]
            if (l != null && c != null) Transforms.apply(l, c, a)
            actions.add(a)
            redoStack.clear()
            dirty = true
            maybeCheckpoint()
        }
        endSelectionState()
    }

    /** Slet det markerede. */
    fun deleteSelection() {
        if (!selActive) return
        redrawLayer(selLayer)
        val a = TransformAction(selLayer, selPts, FloatArray(9).also { Matrix().getValues(it) }, false, true)
        val l = layers[selLayer]
        val c = canvases[selLayer]
        if (l != null && c != null) Transforms.apply(l, c, a)
        actions.add(a)
        redoStack.clear()
        dirty = true
        endSelectionState()
    }

    /** Lav markeringen om til en kopi (originalen bliver liggende). */
    fun copySelection() {
        if (!selActive) return
        selCopy = true
        redrawLayer(selLayer)
        selMatrix.postTranslate(30f, 30f)
        invalidate()
    }

    /** Annullér markering uden ændringer. */
    private fun discardSelection() {
        if (!selActive) return
        redrawLayer(selLayer)
        endSelectionState()
    }

    val hasSelection get() = selActive

    // =====================================================================
    // Input
    // =====================================================================

    private fun isPen(toolType: Int) =
        toolType == MotionEvent.TOOL_TYPE_STYLUS || toolType == MotionEvent.TOOL_TYPE_ERASER

    private fun calibrate(raw: Float): Float {
        val v = ((raw - minPressure) / max(1f - minPressure, 0.05f)).coerceIn(0f, 1f)
        return v.pow(gamma)
    }

    private fun stylusBits(e: MotionEvent) = (e.buttonState and stylusButtonMask) != 0

    private fun sideTool() = if (sideButtonMode == 1) ToolId.SMUDGE else ToolId.ERASER

    private val sideIsTool get() = sideButtonMode == 0 || sideButtonMode == 1

    private fun toolForPen(e: MotionEvent, i: Int): Int {
        if (e.getToolType(i) == MotionEvent.TOOL_TYPE_ERASER) return ToolId.ERASER
        if (sideIsTool && (stylusBits(e) || keyButtonHeld || hoverButtonHeld)) return sideTool()
        return tool
    }

    /** Sideknap sat til hurtigmenu: åbn ved tryk (stigende flanke). */
    private var lastButtonDown = false

    private fun buttonState(down: Boolean) {
        if (sideButtonMode == 3 && down && !lastButtonDown) {
            if (current != null) {
                paintCurrent()
                finishStroke()
            }
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            onQuickMenu?.invoke(cursorX, cursorY)
        }
        lastButtonDown = down
    }

    private fun toDoc(x: Float, y: Float): FloatArray {
        pt[0] = x
        pt[1] = y
        inverse.mapPoints(pt)
        return pt
    }

    private fun addPoint(e: MotionEvent, i: Int, h: Int) {
        val st = current ?: return
        val pen = isPen(e.getToolType(i))
        val x = if (h >= 0) e.getHistoricalX(i, h) else e.getX(i)
        val y = if (h >= 0) e.getHistoricalY(i, h) else e.getY(i)
        val rawP = if (h >= 0) e.getHistoricalPressure(i, h) else e.getPressure(i)
        val tilt = when {
            !pen || rulerEdge != 0 || perspState != PERSP_NONE -> 0f
            h >= 0 -> e.getHistoricalAxisValue(MotionEvent.AXIS_TILT, i, h)
            else -> e.getAxisValue(MotionEvent.AXIS_TILT, i)
        }
        val orient = when {
            !pen -> 0f
            h >= 0 -> e.getHistoricalAxisValue(MotionEvent.AXIS_ORIENTATION, i, h)
            else -> e.getAxisValue(MotionEvent.AXIS_ORIENTATION, i)
        }
        var p = if (pen) calibrate(rawP) else 0.55f
        if (st.count == 0) p = max(p, 0.05f)
        val d = toDoc(x, y)
        var dx = d[0]
        var dy = d[1]
        when {
            rulerEdge != 0 -> {
                ruler.project(dx, dy, rulerEdge, st.size * 0.5f, proj)
                dx = proj[0]; dy = proj[1]
            }
            perspState != PERSP_NONE && st.count > 0 -> {
                val sx = st.xs[0]
                val sy = st.ys[0]
                if (perspState == PERSP_PENDING) {
                    val mx = dx - sx
                    val my = dy - sy
                    val ml = hypot(mx, my)
                    if (ml < 25f) return // vent til retningen er tydelig
                    lockPerspective(sx, sy, mx / ml, my / ml)
                }
                val t = (dx - sx) * perspUx + (dy - sy) * perspUy
                dx = sx + t * perspUx
                dy = sy + t * perspUy
            }
            st.count > 0 && smoothing > 0f -> {
                val a = 1f - 0.85f * smoothing
                dx = st.lastX + (dx - st.lastX) * a
                dy = st.lastY + (dy - st.lastY) * a
            }
        }
        st.add(dx, dy, p, tilt, orient)
    }

    /** Vælg den perspektivretning, der ligger tættest på bevægelsen. */
    private fun lockPerspective(sx: Float, sy: Float, mx: Float, my: Float) {
        val cands = ArrayList<FloatArray>()
        fun toward(vp: PointF) {
            val vx = vp.x - sx
            val vy = vp.y - sy
            val l = hypot(vx, vy)
            if (l > 1f) cands.add(floatArrayOf(vx / l, vy / l))
        }
        toward(vp1)
        if (perspective == 2) toward(vp2)
        cands.add(floatArrayOf(0f, 1f))
        if (perspective == 1) cands.add(floatArrayOf(1f, 0f))
        var best = cands[0]
        var bestDot = -1f
        for (c in cands) {
            val dot = abs(c[0] * mx + c[1] * my)
            if (dot > bestDot) { bestDot = dot; best = c }
        }
        perspUx = best[0]
        perspUy = best[1]
        perspState = PERSP_LOCKED
    }

    private fun startStroke(e: MotionEvent, i: Int, toolId: Int, pen: Boolean, fromDown: Boolean) {
        val layer = layers[activeLayer] ?: return
        if (activeLayer == SKETCH && !sketchVisible) sketchVisible = true
        val size = when (toolId) {
            ToolId.ERASER -> eraserSize
            ToolId.SMUDGE -> smudgeSize
            else -> pencilSize
        }
        val sym = if (toolId == ToolId.SMUDGE) 0 else symmetry
        val st = Stroke(
            toolId, size, hardness, smudgeStrength, Random.nextLong(),
            tiltStrength, Math.toRadians(tiltStartDeg.toDouble()).toFloat(),
            sym, layer.width / 2f, layer.height / 2f
        )
        current = st
        currentLayer = activeLayer
        painter = StrokePainter(brush, st, layer)
        activePointerId = e.getPointerId(i)
        currentIsPen = pen
        snapped = false
        val d = toDoc(e.getX(i), e.getY(i))
        rulerEdge = if (toolId == ToolId.PENCIL && ruler.visible) ruler.snapEdge(d[0], d[1], 60f) else 0
        perspState = if (toolId == ToolId.PENCIL && perspective > 0 && rulerEdge == 0) PERSP_PENDING else PERSP_NONE
        if (fromDown) requestUnbufferedDispatch(e)
        parent?.requestDisallowInterceptTouchEvent(true)
        addPoint(e, i, -1)
        paintCurrent()
        cursorTool = toolId
        cursorVisible = true
        cursorX = e.getX(i)
        cursorY = e.getY(i)
        if (canSnapShape(st)) {
            holdX = cursorX; holdY = cursorY
            removeCallbacks(holdRunnable)
            postDelayed(holdRunnable, 600)
        }
        onHistoryChanged?.invoke()
    }

    private fun canSnapShape(st: Stroke) =
        shapesEnabled && currentIsPen && st.tool == ToolId.PENCIL && rulerEdge == 0 && perspState == PERSP_NONE

    // ---------- Lasso-input ----------

    private fun lassoDown(e: MotionEvent, i: Int) {
        val d = toDoc(e.getX(i), e.getY(i))
        lassoPointer = e.getPointerId(i)
        if (selActive) {
            val hit = selHit(d[0], d[1])
            if (hit != SEL_NONE) {
                selDrag = hit
                selStartX = d[0]; selStartY = d[1]
                selStartMatrix.set(selMatrix)
                return
            }
            commitSelection()
        }
        lassoPts = arrayListOf(d[0], d[1])
    }

    private fun lassoMove(e: MotionEvent) {
        val i = e.findPointerIndex(lassoPointer)
        if (i < 0) return
        val d = toDoc(e.getX(i), e.getY(i))
        val x = d[0]
        val y = d[1]
        if (selDrag != SEL_NONE) {
            selMatrix.set(selStartMatrix)
            val c = floatArrayOf(selRect.exactCenterX(), selRect.exactCenterY())
            selStartMatrix.mapPoints(c)
            when (selDrag) {
                SEL_MOVE -> selMatrix.postTranslate(x - selStartX, y - selStartY)
                SEL_SCALE -> {
                    val d0 = max(hypot(selStartX - c[0], selStartY - c[1]), 1f)
                    val f = (hypot(x - c[0], y - c[1]) / d0).coerceIn(0.05f, 20f)
                    selMatrix.postScale(f, f, c[0], c[1])
                }
                SEL_ROTATE -> {
                    val a0 = atan2(selStartY - c[1], selStartX - c[0])
                    val a1 = atan2(y - c[1], x - c[0])
                    var deg = Math.toDegrees((a1 - a0).toDouble()).toFloat()
                    val snap = Math.round(deg / 15f) * 15f
                    if (abs(deg - snap) < 2f) deg = snap
                    selMatrix.postRotate(deg, c[0], c[1])
                }
            }
            return
        }
        val pts = lassoPts ?: return
        val lx = pts[pts.size - 2]
        val ly = pts[pts.size - 1]
        if (hypot(x - lx, y - ly) > 3f) { pts.add(x); pts.add(y) }
    }

    private fun lassoUp() {
        if (selDrag != SEL_NONE) {
            selDrag = SEL_NONE
            lassoPointer = MotionEvent.INVALID_POINTER_ID
            return
        }
        val pts = lassoPts
        lassoPts = null
        lassoPointer = MotionEvent.INVALID_POINTER_ID
        if (pts != null && pts.size >= 8) liftSelection(pts.toFloatArray())
    }

    // ---------- Berøring ----------

    override fun onTouchEvent(e: MotionEvent): Boolean {
        logMotion(e)
        if (locked) return true
        val now = SystemClock.uptimeMillis()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                val id = e.getPointerId(i)
                val tt = e.getToolType(i)
                val penLike = isPen(tt) || tt == MotionEvent.TOOL_TYPE_MOUSE
                if (penLike) {
                    lastStylusTime = now
                    removeCallbacks(hoverRunnable)
                    if (sideButtonMode == 3 && (stylusBits(e) || keyButtonHeld)) {
                        buttonState(true)
                        return true
                    }
                    if (current == null && lassoPointer == MotionEvent.INVALID_POINTER_ID) {
                        if (gestureActive || rulerMode || vpDrag >= 0) {
                            endGesture(false)
                            rulerMode = false
                            vpDrag = -1
                            fingers.clear()
                        }
                        val t = if (isPen(tt)) toolForPen(e, i) else tool
                        if (t == ToolId.LASSO) lassoDown(e, i)
                        else startStroke(e, i, t, true, true)
                    } else if (current != null && !currentIsPen) {
                        cancelStroke()
                        startStroke(e, i, if (isPen(tt)) toolForPen(e, i) else tool, true, true)
                    }
                } else if (!(current != null && currentIsPen) && lassoPointer == MotionEvent.INVALID_POINTER_ID &&
                    now - lastStylusTime > 400
                ) {
                    val d = toDoc(e.getX(i), e.getY(i))
                    val first = fingers.isEmpty()
                    if (first && current == null) {
                        vpDrag = hitVp(d[0], d[1])
                        if (vpDrag < 0 && ruler.contains(d[0], d[1])) rulerMode = true
                    }
                    fingers[id] = PointF(e.getX(i), e.getY(i))
                    when {
                        vpDrag >= 0 -> {}
                        rulerMode -> resetRulerBaseline()
                        !onlyStylus && fingers.size == 1 && current == null && !gestureActive -> {
                            if (tool == ToolId.LASSO) lassoDown(e, i) else startStroke(e, i, tool, false, true)
                        }
                        else -> {
                            if (current != null && !currentIsPen) cancelStroke()
                            beginOrUpdateGesture()
                            if (fingers.size == 1) {
                                longX = e.getX(i); longY = e.getY(i)
                                removeCallbacks(longPressRunnable)
                                postDelayed(longPressRunnable, 500)
                            } else {
                                removeCallbacks(longPressRunnable)
                            }
                        }
                    }
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (lassoPointer != MotionEvent.INVALID_POINTER_ID) lassoMove(e)
                val st = current
                if (st != null) {
                    val idx = e.findPointerIndex(activePointerId)
                    if (idx >= 0) {
                        if (currentIsPen) lastStylusTime = now
                        val x = e.getX(idx)
                        val y = e.getY(idx)
                        if (currentIsPen) buttonState(stylusBits(e) || keyButtonHeld)
                        val switchToSide = current != null && currentIsPen && st.tool == ToolId.PENCIL && !snapped &&
                            sideIsTool && (stylusBits(e) || keyButtonHeld)
                        if (switchToSide) {
                            paintCurrent()
                            finishStroke()
                            startStroke(e, idx, sideTool(), true, false)
                        } else if (!snapped && current != null) {
                            for (h in 0 until e.historySize) addPoint(e, idx, h)
                            addPoint(e, idx, -1)
                            paintCurrent()
                            if (hypot(x - holdX, y - holdY) > 10f * density) {
                                holdX = x; holdY = y
                                removeCallbacks(holdRunnable)
                                if (canSnapShape(st)) postDelayed(holdRunnable, 600)
                            }
                        }
                        cursorX = x
                        cursorY = y
                    }
                }
                var any = false
                for (k in 0 until e.pointerCount) {
                    val f = fingers[e.getPointerId(k)]
                    if (f != null) {
                        f.set(e.getX(k), e.getY(k))
                        any = true
                    }
                }
                if (any) {
                    when {
                        vpDrag >= 0 -> {
                            val f = fingers.values.first()
                            val d = toDoc(f.x, f.y)
                            if (vpDrag == 0) vp1.set(d[0], d[1]) else vp2.set(d[0], d[1])
                        }
                        rulerMode -> applyRuler()
                        gestureActive && !suppressGesture -> applyGesture()
                    }
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val i = e.actionIndex
                val id = e.getPointerId(i)
                if (id == lassoPointer) lassoUp()
                if (current != null && id == activePointerId) {
                    if ((e.flags and MotionEvent.FLAG_CANCELED) != 0) {
                        cancelStroke()
                    } else {
                        if (!snapped && isPen(e.getToolType(i)) && e.getPressure(i) > 0f) addPoint(e, i, -1)
                        paintCurrent()
                        finishStroke()
                    }
                }
                if (fingers.remove(id) != null) {
                    removeCallbacks(longPressRunnable)
                    when {
                        vpDrag >= 0 -> if (fingers.isEmpty()) vpDrag = -1
                        rulerMode -> if (fingers.isEmpty()) rulerMode = false else resetRulerBaseline()
                        gestureActive -> {
                            if (fingers.isEmpty()) endGesture(e.actionMasked == MotionEvent.ACTION_UP)
                            else resetGestureBaseline()
                        }
                    }
                    if (fingers.isEmpty()) suppressGesture = false
                }
            }

            MotionEvent.ACTION_CANCEL -> {
                if (current != null) cancelStroke()
                if (lassoPointer != MotionEvent.INVALID_POINTER_ID) {
                    lassoPts = null; selDrag = SEL_NONE; lassoPointer = MotionEvent.INVALID_POINTER_ID
                }
                removeCallbacks(longPressRunnable)
                fingers.clear()
                gestureActive = false
                rulerMode = false
                vpDrag = -1
                suppressGesture = false
            }
        }
        invalidate()
        return true
    }

    override fun onHoverEvent(e: MotionEvent): Boolean {
        logMotion(e)
        val pen = isPen(e.getToolType(0))
        if (pen) lastStylusTime = SystemClock.uptimeMillis()
        when (e.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> {
                hoverButtonHeld = stylusBits(e)
                cursorX = e.x
                cursorY = e.y
                if (pen) buttonState(hoverButtonHeld)
                cursorX = e.x
                cursorY = e.y
                cursorVisible = true
                cursorTool = if (pen) toolForPen(e, 0) else tool
                if (hoverMenuEnabled && pen) {
                    if (e.actionMasked == MotionEvent.ACTION_HOVER_ENTER ||
                        hypot(e.x - hoverAnchorX, e.y - hoverAnchorY) > 8f * density
                    ) {
                        hoverAnchorX = e.x; hoverAnchorY = e.y
                        removeCallbacks(hoverRunnable)
                        postDelayed(hoverRunnable, 1000)
                    }
                }
            }
            MotionEvent.ACTION_HOVER_EXIT -> {
                cursorVisible = false
                hoverButtonHeld = false
                removeCallbacks(hoverRunnable)
            }
        }
        invalidate()
        return true
    }

    override fun onGenericMotionEvent(e: MotionEvent): Boolean {
        val a = e.actionMasked
        if (a == MotionEvent.ACTION_BUTTON_PRESS || a == MotionEvent.ACTION_BUTTON_RELEASE) {
            logMotion(e)
            hoverButtonHeld = stylusBits(e)
            buttonState(hoverButtonHeld)
            if (cursorVisible) cursorTool = if (isPen(e.getToolType(0))) toolForPen(e, 0) else tool
            invalidate()
            return true
        }
        return super.onGenericMotionEvent(e)
    }

    fun onKey(keyCode: Int, down: Boolean): Boolean {
        if (debug) {
            debugKey = "Tast: kode $keyCode (${KeyEvent.keyCodeToString(keyCode)}) ${if (down) "ned" else "op"}"
            invalidate()
        }
        if (keyCode in 308..311) {
            keyButtonHeld = down
            buttonState(down)
            return true
        }
        return false
    }

    private fun logMotion(e: MotionEvent) {
        if (!debug) return
        val i = e.actionIndex.coerceIn(0, e.pointerCount - 1)
        val type = when (e.getToolType(i)) {
            MotionEvent.TOOL_TYPE_STYLUS -> "pen"
            MotionEvent.TOOL_TYPE_ERASER -> "pen-viskelæder"
            MotionEvent.TOOL_TYPE_FINGER -> "finger"
            MotionEvent.TOOL_TYPE_MOUSE -> "mus"
            else -> "ukendt"
        }
        val raw = e.getPressure(i)
        debugMotion = String.format(
            Locale.ROOT,
            "%s  %s  tryk %.2f -> %.2f  hældning %.0f°  retning %.0f°  knapper 0x%X",
            type,
            MotionEvent.actionToString(e.actionMasked).removePrefix("ACTION_"),
            raw, calibrate(raw),
            Math.toDegrees(e.getAxisValue(MotionEvent.AXIS_TILT, i).toDouble()),
            Math.toDegrees(e.getAxisValue(MotionEvent.AXIS_ORIENTATION, i).toDouble()),
            e.buttonState
        )
    }

    // ---------- Former ----------

    private fun trySnapShape() {
        val st = current ?: return
        if (!currentIsPen || st.tool != ToolId.PENCIL || snapped) return
        val pts = Shapes.recognize(st) ?: return
        val ns = Stroke(
            st.tool, st.size, st.hardness, st.strength, st.seed, st.tiltStrength, st.tiltStart,
            st.sym, st.axisX, st.axisY
        )
        var k = 0
        while (k + 2 < pts.size) {
            ns.add(pts[k], pts[k + 1], pts[k + 2], 0f, 0f)
            k += 3
        }
        current = ns
        redrawLayer(currentLayer)
        val layer = layers[currentLayer] ?: return
        painter = StrokePainter(brush, ns, layer).also { p -> canvases[currentLayer]?.let { p.paintNew(it) } }
        snapped = true
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        invalidate()
    }

    // ---------- Fingerbevægelser ----------

    private fun centroid(): Triple<Float, Float, Float> {
        var cx = 0f
        var cy = 0f
        for (p in fingers.values) { cx += p.x; cy += p.y }
        cx /= fingers.size
        cy /= fingers.size
        var span = 0f
        for (p in fingers.values) span += hypot(p.x - cx, p.y - cy)
        return Triple(cx, cy, span / fingers.size)
    }

    private fun twoFingerAngle(): Float {
        val v = fingers.values.toList()
        if (v.size < 2) return 0f
        return atan2(v[1].y - v[0].y, v[1].x - v[0].x)
    }

    private fun resetGestureBaseline() {
        if (fingers.isEmpty()) return
        val (cx, cy, span) = centroid()
        lastCx = cx; lastCy = cy; lastSpan = span
    }

    private fun resetRulerBaseline() {
        if (fingers.isEmpty()) return
        val (cx, cy, _) = centroid()
        lastCx = cx; lastCy = cy
        lastAngle = twoFingerAngle()
    }

    private fun beginOrUpdateGesture() {
        if (!gestureActive) {
            gestureActive = true
            gestureStart = SystemClock.uptimeMillis()
            gestureMaxPointers = 0
            gestureMoved = 0f
        }
        gestureMaxPointers = max(gestureMaxPointers, fingers.size)
        resetGestureBaseline()
    }

    private fun applyGesture() {
        if (fingers.isEmpty()) return
        val (cx, cy, span) = centroid()
        val dx = cx - lastCx
        val dy = cy - lastCy
        gestureMoved += abs(dx) + abs(dy)
        viewMatrix.postTranslate(dx, dy)
        if (fingers.size >= 2 && lastSpan > 10f && span > 10f) {
            val sc = currentScale()
            val target = (sc * span / lastSpan).coerceIn(fitScale * 0.5f, fitScale * 10f)
            val f = target / sc
            viewMatrix.postScale(f, f, cx, cy)
            gestureMoved += abs(span - lastSpan)
        }
        lastCx = cx; lastCy = cy; lastSpan = span
        viewMatrix.invert(inverse)
    }

    private fun applyRuler() {
        if (fingers.isEmpty()) return
        val (cx, cy, _) = centroid()
        val s = currentScale()
        ruler.cx += (cx - lastCx) / s
        ruler.cy += (cy - lastCy) / s
        if (fingers.size >= 2) {
            val a = twoFingerAngle()
            var da = a - lastAngle
            if (da > Math.PI) da -= (2 * Math.PI).toFloat()
            if (da < -Math.PI) da += (2 * Math.PI).toFloat()
            ruler.rotateBy(da)
            lastAngle = a
        }
        lastCx = cx; lastCy = cy
    }

    private fun endGesture(tapAllowed: Boolean) {
        removeCallbacks(longPressRunnable)
        if (tapAllowed && !suppressGesture && SystemClock.uptimeMillis() - gestureStart < 300 && gestureMoved < 40f) {
            when (gestureMaxPointers) {
                2 -> undo()
                3 -> redo()
            }
        }
        gestureActive = false
    }

    // ---------- Streg færdig / annulleret ----------

    private fun paintCurrent() {
        val c = canvases[currentLayer] ?: return
        painter?.paintNew(c)
    }

    private fun finishStroke() {
        removeCallbacks(holdRunnable)
        current?.let { if (it.count > 0) actions.add(StrokeAction(it, currentLayer)) }
        redoStack.clear()
        current = null
        painter = null
        snapped = false
        rulerEdge = 0
        perspState = PERSP_NONE
        activePointerId = MotionEvent.INVALID_POINTER_ID
        if (tool == ToolId.PENCIL && !hoverButtonHeld) cursorVisible = false
        dirty = true
        maybeCheckpoint()
        onHistoryChanged?.invoke()
    }

    private fun cancelStroke() {
        removeCallbacks(holdRunnable)
        val l = currentLayer
        current = null
        painter = null
        snapped = false
        rulerEdge = 0
        perspState = PERSP_NONE
        activePointerId = MotionEvent.INVALID_POINTER_ID
        cursorVisible = false
        redrawLayer(l)
        onHistoryChanged?.invoke()
    }

    // =====================================================================
    // Fortryd / gendan / ryd
    // =====================================================================

    private fun maybeCheckpoint() {
        if (actions.size % 20 != 0) return
        val sk = layers[SKETCH] ?: return
        val ink = layers[INK] ?: return
        checkpoints[actions.size]?.forEach { it.recycle() }
        checkpoints[actions.size] = arrayOf(
            sk.copy(Bitmap.Config.ARGB_8888, false),
            ink.copy(Bitmap.Config.ARGB_8888, false)
        )
        while (checkpoints.size > 3) checkpoints.pollFirstEntry()?.value?.forEach { it.recycle() }
    }

    fun undo() {
        if (current != null) return
        if (selActive) {
            discardSelection()
            return
        }
        if (actions.isEmpty()) return
        redoStack.add(actions.removeAt(actions.size - 1))
        while (checkpoints.isNotEmpty() && checkpoints.lastKey() > actions.size) {
            checkpoints.pollLastEntry()?.value?.forEach { it.recycle() }
        }
        redrawLayer(SKETCH)
        redrawLayer(INK)
        dirty = true
        invalidate()
        onHistoryChanged?.invoke()
    }

    fun redo() {
        if (!canRedo) return
        val a = redoStack.removeAt(redoStack.size - 1)
        actions.add(a)
        applyAction(a)
        dirty = true
        invalidate()
        onHistoryChanged?.invoke()
    }

    private fun applyAction(a: Action) {
        when (a) {
            is StrokeAction -> {
                val l = layers[a.layer]
                val c = canvases[a.layer]
                if (l != null && c != null) StrokePainter(brush, a.stroke, l).paintNew(c)
            }
            is ClearAction -> layers[a.layer]?.eraseColor(Color.WHITE)
            is TransformAction -> {
                val l = layers[a.layer]
                val c = canvases[a.layer]
                if (l != null && c != null) Transforms.apply(l, c, a)
            }
        }
    }

    fun clearLayer(layer: Int = activeLayer) {
        if (current != null) return
        commitSelection()
        val last = actions.lastOrNull()
        if (last is ClearAction && last.layer == layer) return
        actions.add(ClearAction(layer))
        redoStack.clear()
        layers[layer]?.eraseColor(Color.WHITE)
        dirty = true
        invalidate()
        onHistoryChanged?.invoke()
    }

    private fun layerOf(a: Action) = when (a) {
        is StrokeAction -> a.layer
        is ClearAction -> a.layer
        is TransformAction -> a.layer
    }

    private fun replay(layer: Int, bmp: Bitmap, c: Canvas, from: Int, to: Int) {
        for (i in from until to) {
            val a = actions[i]
            if (layerOf(a) != layer) continue
            when (a) {
                is StrokeAction -> StrokePainter(brush, a.stroke, bmp).paintNew(c)
                is ClearAction -> bmp.eraseColor(Color.WHITE)
                is TransformAction -> Transforms.apply(bmp, c, a)
            }
        }
    }

    private fun redrawLayer(layer: Int) {
        val bmp = layers[layer] ?: return
        val c = canvases[layer] ?: return
        val n = actions.size
        var lastClear = -1
        for (i in n - 1 downTo 0) {
            val a = actions[i]
            if (a is ClearAction && a.layer == layer) { lastClear = i; break }
        }
        val cpKey = checkpoints.floorKey(n)
        val start: Int
        if (cpKey != null && cpKey > lastClear) {
            c.drawBitmap(checkpoints[cpKey]!![layer], 0f, 0f, null)
            start = cpKey
        } else if (lastClear >= 0) {
            bmp.eraseColor(Color.WHITE)
            start = lastClear + 1
        } else {
            val b = bases[layer]
            if (b != null) c.drawBitmap(b, 0f, 0f, null) else bmp.eraseColor(Color.WHITE)
            start = 0
        }
        replay(layer, bmp, c, start, n)
    }

    @Suppress("unused")
    private fun dist(ax: Float, ay: Float, bx: Float, by: Float) = sqrt((ax - bx) * (ax - bx) + (ay - by) * (ay - by))
}
