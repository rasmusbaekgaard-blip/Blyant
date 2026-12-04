package dk.blyant.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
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
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.random.Random

/**
 * Tegnefladen for én side. To lag (skitse og rent), begge uigennemsigtigt hvide,
 * som ganges (MULTIPLY) oven på underlag og papirmønster.
 */
class DrawingView(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    companion object {
        const val SKETCH = 0
        const val INK = 1
    }

    // ---------- Indstillinger ----------

    var tool = ToolId.PENCIL
        set(value) { field = value; invalidate() }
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
    var debug = false
        set(value) { field = value; invalidate() }
    var keyButtonHeld = false
    var onHistoryChanged: (() -> Unit)? = null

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

    var dirty = false

    /** Mens en side indlæses, ignoreres berøring. */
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

    private sealed class Action
    private class StrokeAction(val stroke: Stroke, val layer: Int) : Action()
    private class ClearAction(val layer: Int) : Action()

    private val actions = ArrayList<Action>()
    private val redoStack = ArrayList<Action>()
    private val checkpoints = TreeMap<Int, Array<Bitmap>>()

    val canUndo get() = actions.isNotEmpty() && current == null
    val canRedo get() = redoStack.isNotEmpty() && current == null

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
    private val pagePaint = Paint().apply { color = Color.WHITE }
    private val underPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = 128 }
    private val multiplyPaint = Paper.multiplyPaint()
    private var sketchPaint = Paper.sketchPaint(0.6f, true)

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

    // Former: hold pennen stille
    private var snapped = false
    private var holdX = 0f
    private var holdY = 0f
    private val holdRunnable = Runnable { trySnapShape() }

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

    // ---------- Markør / pentest ----------

    private var cursorX = 0f
    private var cursorY = 0f
    private var cursorVisible = false
    private var cursorTool = ToolId.PENCIL
    private val cursorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * resources.displayMetrics.density
        color = Color.argb(150, 80, 80, 80)
    }
    private var debugMotion = "Rør skærmen med pennen…"
    private var debugKey = "Tast: –"
    private val debugText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 15f * resources.displayMetrics.density
    }
    private val debugBg = Paint().apply { color = Color.argb(200, 30, 30, 30) }

    private val stylusButtonMask = MotionEvent.BUTTON_STYLUS_PRIMARY or
        MotionEvent.BUTTON_STYLUS_SECONDARY or
        MotionEvent.BUTTON_SECONDARY or
        MotionEvent.BUTTON_TERTIARY

    // =====================================================================
    // Side
    // =====================================================================

    fun setBlankPage(w: Int, h: Int, paperType: Int) {
        fun blank() = Bitmap.createBitmap(max(w, 1), max(h, 1), Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE)
        }
        setPage(blank(), blank(), null, paperType, 0.5f)
    }

    fun setPage(ink: Bitmap, sketch: Bitmap, underlay: Bitmap?, paperType: Int, uAlpha: Float) {
        removeCallbacks(holdRunnable)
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

        layers[SKETCH] = mutable(sketch)
        layers[INK] = mutable(ink)
        for (i in 0..1) {
            canvases[i] = Canvas(layers[i]!!)
            bases[i] = layers[i]!!.copy(Bitmap.Config.ARGB_8888, false)
        }
        under = underlay
        underState = 0
        paper = paperType
        underAlpha = uAlpha
        dirty = false
        locked = false
        val l = layers[INK]!!
        if (ruler.visible && !ruler.isPlacedFor(l.width, l.height)) ruler.place(l.width, l.height)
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

    fun snapshotPage(): PageSnapshot? {
        val ink = layers[INK] ?: return null
        val sk = layers[SKETCH] ?: return null
        val u = if (underState == 1) under?.copy(Bitmap.Config.ARGB_8888, false) else null
        val st = underState
        underState = 0
        return PageSnapshot(
            ink.copy(Bitmap.Config.ARGB_8888, false),
            sk.copy(Bitmap.Config.ARGB_8888, false),
            u, st
        )
    }

    fun renderCurrent(o: RenderOpts): Bitmap? {
        val ink = layers[INK] ?: return null
        return Paper.renderPage(ink, layers[SKETCH], under, underAlpha, paper, o)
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
        canvas.save()
        canvas.concat(viewMatrix)
        canvas.drawRect(0f, 0f, ink.width.toFloat(), ink.height.toFloat(), pagePaint)
        under?.let { canvas.drawBitmap(it, 0f, 0f, underPaint) }
        if (paper != Paper.PLAIN) Paper.draw(canvas, ink.width, ink.height, paper)
        if (sketchVisible && sk != null) canvas.drawBitmap(sk, 0f, 0f, sketchPaint)
        canvas.drawBitmap(ink, 0f, 0f, multiplyPaint)
        ruler.draw(canvas)
        canvas.restore()

        if (cursorVisible && cursorTool != ToolId.PENCIL) {
            val r = (if (cursorTool == ToolId.ERASER) eraserSize else smudgeSize) * currentScale()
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

    private fun toolForPen(e: MotionEvent, i: Int): Int {
        if (e.getToolType(i) == MotionEvent.TOOL_TYPE_ERASER) return ToolId.ERASER
        if (sideButtonMode != 2 && (stylusBits(e) || keyButtonHeld || hoverButtonHeld)) return sideTool()
        return tool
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
            !pen || rulerEdge != 0 -> 0f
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
        if (rulerEdge != 0) {
            ruler.project(dx, dy, rulerEdge, st.size * 0.5f, proj)
            dx = proj[0]; dy = proj[1]
        } else if (st.count > 0 && smoothing > 0f) {
            val a = 1f - 0.85f * smoothing
            dx = st.lastX + (dx - st.lastX) * a
            dy = st.lastY + (dy - st.lastY) * a
        }
        st.add(dx, dy, p, tilt, orient)
    }

    private fun startStroke(e: MotionEvent, i: Int, toolId: Int, pen: Boolean, fromDown: Boolean) {
        val layer = layers[activeLayer] ?: return
        if (activeLayer == SKETCH && !sketchVisible) sketchVisible = true
        val size = when (toolId) {
            ToolId.ERASER -> eraserSize
            ToolId.SMUDGE -> smudgeSize
            else -> pencilSize
        }
        val st = Stroke(
            toolId, size, hardness, smudgeStrength, Random.nextLong(),
            tiltStrength, Math.toRadians(tiltStartDeg.toDouble()).toFloat()
        )
        current = st
        currentLayer = activeLayer
        painter = StrokePainter(brush, st, layer)
        activePointerId = e.getPointerId(i)
        currentIsPen = pen
        snapped = false
        val d = toDoc(e.getX(i), e.getY(i))
        rulerEdge = if (toolId == ToolId.PENCIL && ruler.visible) ruler.snapEdge(d[0], d[1], 60f) else 0
        if (fromDown) requestUnbufferedDispatch(e)
        parent?.requestDisallowInterceptTouchEvent(true)
        addPoint(e, i, -1)
        paintCurrent()
        cursorTool = toolId
        cursorVisible = true
        cursorX = e.getX(i)
        cursorY = e.getY(i)
        if (shapesEnabled && pen && toolId == ToolId.PENCIL && rulerEdge == 0) {
            holdX = cursorX; holdY = cursorY
            removeCallbacks(holdRunnable)
            postDelayed(holdRunnable, 600)
        }
        onHistoryChanged?.invoke()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        logMotion(e)
        if (locked) return true
        val now = SystemClock.uptimeMillis()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex
                val id = e.getPointerId(i)
                val tt = e.getToolType(i)
                if (isPen(tt) || tt == MotionEvent.TOOL_TYPE_MOUSE) {
                    lastStylusTime = now
                    if (current == null || !currentIsPen) {
                        if (current != null) cancelStroke()
                        if (gestureActive || rulerMode) {
                            endGesture(false)
                            rulerMode = false
                            fingers.clear()
                        }
                        startStroke(e, i, if (isPen(tt)) toolForPen(e, i) else tool, true, true)
                    }
                } else if (!(current != null && currentIsPen) && now - lastStylusTime > 400) {
                    val d = toDoc(e.getX(i), e.getY(i))
                    if (fingers.isEmpty() && current == null && ruler.contains(d[0], d[1])) rulerMode = true
                    fingers[id] = PointF(e.getX(i), e.getY(i))
                    if (rulerMode) {
                        resetRulerBaseline()
                    } else if (!onlyStylus && fingers.size == 1 && current == null && !gestureActive) {
                        startStroke(e, i, tool, false, true)
                    } else {
                        if (current != null && !currentIsPen) cancelStroke()
                        beginOrUpdateGesture()
                    }
                }
            }

            MotionEvent.ACTION_MOVE -> {
                val st = current
                if (st != null) {
                    val idx = e.findPointerIndex(activePointerId)
                    if (idx >= 0) {
                        if (currentIsPen) lastStylusTime = now
                        val x = e.getX(idx)
                        val y = e.getY(idx)
                        val switchToSide = currentIsPen && st.tool == ToolId.PENCIL && !snapped &&
                            sideButtonMode != 2 && (stylusBits(e) || keyButtonHeld)
                        if (switchToSide) {
                            paintCurrent()
                            finishStroke()
                            startStroke(e, idx, sideTool(), true, false)
                        } else if (!snapped) {
                            for (h in 0 until e.historySize) addPoint(e, idx, h)
                            addPoint(e, idx, -1)
                            paintCurrent()
                            if (hypot(x - holdX, y - holdY) > 10f * resources.displayMetrics.density) {
                                holdX = x; holdY = y
                                removeCallbacks(holdRunnable)
                                if (shapesEnabled && currentIsPen && st.tool == ToolId.PENCIL && rulerEdge == 0) {
                                    postDelayed(holdRunnable, 600)
                                }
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
                    if (rulerMode) applyRuler() else if (gestureActive) applyGesture()
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val i = e.actionIndex
                val id = e.getPointerId(i)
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
                    if (rulerMode) {
                        if (fingers.isEmpty()) rulerMode = false else resetRulerBaseline()
                    } else if (gestureActive) {
                        if (fingers.isEmpty()) endGesture(e.actionMasked == MotionEvent.ACTION_UP)
                        else resetGestureBaseline()
                    }
                }
            }

            MotionEvent.ACTION_CANCEL -> {
                if (current != null) cancelStroke()
                fingers.clear()
                gestureActive = false
                rulerMode = false
            }
        }
        invalidate()
        return true
    }

    override fun onHoverEvent(e: MotionEvent): Boolean {
        logMotion(e)
        if (isPen(e.getToolType(0))) lastStylusTime = SystemClock.uptimeMillis()
        when (e.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE -> {
                hoverButtonHeld = stylusBits(e)
                cursorX = e.x
                cursorY = e.y
                cursorVisible = true
                cursorTool = if (isPen(e.getToolType(0))) toolForPen(e, 0) else tool
            }
            MotionEvent.ACTION_HOVER_EXIT -> {
                cursorVisible = false
                hoverButtonHeld = false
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
        val ns = Stroke(st.tool, st.size, st.hardness, st.strength, st.seed, st.tiltStrength, st.tiltStart)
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
        if (tapAllowed && SystemClock.uptimeMillis() - gestureStart < 300 && gestureMoved < 40f) {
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
        current?.let { actions.add(StrokeAction(it, currentLayer)) }
        redoStack.clear()
        current = null
        painter = null
        snapped = false
        rulerEdge = 0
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
        if (!canUndo) return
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
        when (a) {
            is StrokeAction -> {
                val l = layers[a.layer]
                val c = canvases[a.layer]
                if (l != null && c != null) StrokePainter(brush, a.stroke, l).paintNew(c)
            }
            is ClearAction -> layers[a.layer]?.eraseColor(Color.WHITE)
        }
        dirty = true
        invalidate()
        onHistoryChanged?.invoke()
    }

    /** Rydder et lag (standard: det aktive). Kan fortrydes. */
    fun clearLayer(layer: Int = activeLayer) {
        if (current != null) return
        val last = actions.lastOrNull()
        if (last is ClearAction && last.layer == layer) return
        actions.add(ClearAction(layer))
        redoStack.clear()
        layers[layer]?.eraseColor(Color.WHITE)
        dirty = true
        invalidate()
        onHistoryChanged?.invoke()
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
        for (i in start until n) {
            val a = actions[i]
            if (a is StrokeAction && a.layer == layer) StrokePainter(brush, a.stroke, bmp).paintNew(c)
        }
    }
}
