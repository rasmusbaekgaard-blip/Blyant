package dk.blyant.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PointF
import android.os.SystemClock
import android.util.AttributeSet
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import java.util.Locale
import java.util.TreeMap
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.random.Random

/**
 * Tegnefladen. Tegningen er et uigennemsigtigt hvidt bitmap ("papiret"),
 * som vises med MULTIPLY oven på et evt. papirmønster, så linjer/tern
 * ligger under grafitten og ikke viskes ud.
 */
class DrawingView(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    // ---------- Indstillinger (sættes fra aktiviteten) ----------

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

    /** 0 = hold for viskelæder, 1 = hold for udtværing, 2 = ingen. */
    var sideButtonMode = 0
    var onlyStylus = true
    var debug = false
        set(value) { field = value; invalidate() }

    /** Sættes når pennens knap kommer som tastetryk. */
    var keyButtonHeld = false

    var onHistoryChanged: (() -> Unit)? = null

    var paper = Paper.PLAIN
        set(value) { field = value; dirty = true; invalidate() }

    /** Ændret siden sidste gem. */
    var dirty = false

    // ---------- Historik ----------

    private sealed class Action
    private class StrokeAction(val stroke: Stroke) : Action()
    private object ClearAction : Action()

    private val actions = ArrayList<Action>()
    private val redoStack = ArrayList<Action>()
    private val checkpoints = TreeMap<Int, Bitmap>()

    val canUndo get() = actions.isNotEmpty() && current == null
    val canRedo get() = redoStack.isNotEmpty() && current == null

    // ---------- Dokument ----------

    private var layer: Bitmap? = null
    private var layerCanvas: Canvas? = null
    private var base: Bitmap? = null
    private val brush = PencilBrush()

    val hasDocument get() = layer != null

    // ---------- Visning (zoom/flyt) ----------

    private val viewMatrix = Matrix()
    private val inverse = Matrix()
    private val mv = FloatArray(9)
    private var fitScale = 1f

    private val pagePaint = Paint().apply { color = Color.WHITE }
    private val layerPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val multiplyPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply { blendMode = BlendMode.MULTIPLY }

    // ---------- Igangværende streg ----------

    private var current: Stroke? = null
    private var painter: StrokePainter? = null
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var currentIsPen = false
    private var lastStylusTime = 0L
    private var hoverButtonHeld = false
    private val pt = FloatArray(2)

    // ---------- Fingre ----------

    private val fingers = HashMap<Int, PointF>()
    private var gestureActive = false
    private var gestureStart = 0L
    private var gestureMaxPointers = 0
    private var gestureMoved = 0f
    private var lastCx = 0f
    private var lastCy = 0f
    private var lastSpan = 0f

    // ---------- Markør og pentest ----------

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
    // Dokument
    // =====================================================================

    fun newDocument(w: Int, h: Int, paperType: Int) {
        val bmp = Bitmap.createBitmap(max(w, 1), max(h, 1), Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.WHITE)
        setDocument(bmp, paperType)
    }

    fun loadDocument(bmp: Bitmap, paperType: Int) {
        val m = if (bmp.isMutable && bmp.config == Bitmap.Config.ARGB_8888) bmp
        else bmp.copy(Bitmap.Config.ARGB_8888, true).also { bmp.recycle() }
        setDocument(m, paperType)
    }

    private fun setDocument(bmp: Bitmap, paperType: Int) {
        current = null
        painter = null
        activePointerId = MotionEvent.INVALID_POINTER_ID
        layer?.recycle()
        base?.recycle()
        checkpoints.values.forEach { it.recycle() }
        checkpoints.clear()
        actions.clear()
        redoStack.clear()
        layer = bmp
        layerCanvas = Canvas(bmp)
        base = bmp.copy(Bitmap.Config.ARGB_8888, false)
        paper = paperType
        dirty = false
        fitToView()
        onHistoryChanged?.invoke()
    }

    /** Kopi af tegningen (til gem/eksport på baggrundstråd). */
    fun snapshot(): Bitmap? = layer?.copy(Bitmap.Config.ARGB_8888, false)

    // =====================================================================
    // Visning
    // =====================================================================

    fun fitToView() {
        val l = layer ?: return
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
        val l = layer ?: return
        canvas.save()
        canvas.concat(viewMatrix)
        canvas.drawRect(0f, 0f, l.width.toFloat(), l.height.toFloat(), pagePaint)
        if (paper != Paper.PLAIN) {
            Paper.draw(canvas, l.width, l.height, paper)
            canvas.drawBitmap(l, 0f, 0f, multiplyPaint)
        } else {
            canvas.drawBitmap(l, 0f, 0f, layerPaint)
        }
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
            !pen -> 0f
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
        if (st.count > 0 && smoothing > 0f) {
            val a = 1f - 0.85f * smoothing
            dx = st.lastX + (dx - st.lastX) * a
            dy = st.lastY + (dy - st.lastY) * a
        }
        st.add(dx, dy, p, tilt, orient)
    }

    private fun startStroke(e: MotionEvent, i: Int, toolId: Int, pen: Boolean, fromDown: Boolean) {
        val l = layer ?: return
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
        painter = StrokePainter(brush, st, l)
        activePointerId = e.getPointerId(i)
        currentIsPen = pen
        if (fromDown) requestUnbufferedDispatch(e)
        parent?.requestDisallowInterceptTouchEvent(true)
        addPoint(e, i, -1)
        paintCurrent()
        cursorTool = toolId
        cursorVisible = true
        cursorX = e.getX(i)
        cursorY = e.getY(i)
        onHistoryChanged?.invoke()
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        logMotion(e)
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
                        if (gestureActive) {
                            endGesture(false)
                            fingers.clear()
                        }
                        startStroke(e, i, if (isPen(tt)) toolForPen(e, i) else tool, true, true)
                    }
                } else if (!(current != null && currentIsPen) && now - lastStylusTime > 400) {
                    // Finger (og ikke håndflade mens pennen er i brug)
                    fingers[id] = PointF(e.getX(i), e.getY(i))
                    if (!onlyStylus && fingers.size == 1 && current == null && !gestureActive) {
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
                        val switchToSide = currentIsPen && st.tool == ToolId.PENCIL &&
                            sideButtonMode != 2 && (stylusBits(e) || keyButtonHeld)
                        if (switchToSide) {
                            // Knappen blev trykket midt i stregen: skift til viskelæder/udtværing.
                            paintCurrent()
                            finishStroke()
                            startStroke(e, idx, sideTool(), true, false)
                        } else {
                            for (h in 0 until e.historySize) addPoint(e, idx, h)
                            addPoint(e, idx, -1)
                            paintCurrent()
                        }
                        cursorX = e.getX(idx)
                        cursorY = e.getY(idx)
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
                if (gestureActive && any) applyGesture()
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val i = e.actionIndex
                val id = e.getPointerId(i)
                if (current != null && id == activePointerId) {
                    if ((e.flags and MotionEvent.FLAG_CANCELED) != 0) {
                        cancelStroke()
                    } else {
                        if (isPen(e.getToolType(i)) && e.getPressure(i) > 0f) addPoint(e, i, -1)
                        paintCurrent()
                        finishStroke()
                    }
                }
                if (fingers.remove(id) != null && gestureActive) {
                    if (fingers.isEmpty()) endGesture(e.actionMasked == MotionEvent.ACTION_UP)
                    else resetGestureBaseline()
                }
            }

            MotionEvent.ACTION_CANCEL -> {
                if (current != null) cancelStroke()
                fingers.clear()
                gestureActive = false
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

    /** Pennens knap som tastetryk (Android 14+: koderne 308–311). */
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

    // ---------- Fingerbevægelser ----------

    private fun resetGestureBaseline() {
        if (fingers.isEmpty()) return
        var cx = 0f
        var cy = 0f
        for (p in fingers.values) { cx += p.x; cy += p.y }
        cx /= fingers.size
        cy /= fingers.size
        var span = 0f
        for (p in fingers.values) span += hypot(p.x - cx, p.y - cy)
        lastCx = cx
        lastCy = cy
        lastSpan = span / fingers.size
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
        var cx = 0f
        var cy = 0f
        for (p in fingers.values) { cx += p.x; cy += p.y }
        cx /= fingers.size
        cy /= fingers.size
        var span = 0f
        for (p in fingers.values) span += hypot(p.x - cx, p.y - cy)
        span /= fingers.size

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
        lastCx = cx
        lastCy = cy
        lastSpan = span
        viewMatrix.invert(inverse)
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

    // ---------- Streg færdig/annulleret ----------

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
        if (tool == ToolId.PENCIL && !hoverButtonHeld) cursorVisible = false
        dirty = true
        maybeCheckpoint()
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

    // =====================================================================
    // Fortryd / gendan / ryd
    // =====================================================================

    private fun maybeCheckpoint() {
        val l = layer ?: return
        if (actions.size % 20 == 0) {
            checkpoints[actions.size]?.recycle()
            checkpoints[actions.size] = l.copy(Bitmap.Config.ARGB_8888, false)
            while (checkpoints.size > 4) checkpoints.pollFirstEntry()?.value?.recycle()
        }
    }

    fun undo() {
        if (!canUndo) return
        redoStack.add(actions.removeAt(actions.size - 1))
        while (checkpoints.isNotEmpty() && checkpoints.lastKey() > actions.size) {
            checkpoints.pollLastEntry()?.value?.recycle()
        }
        redrawAll()
        dirty = true
        invalidate()
        onHistoryChanged?.invoke()
    }

    fun redo() {
        if (!canRedo) return
        val a = redoStack.removeAt(redoStack.size - 1)
        actions.add(a)
        val c = layerCanvas
        val l = layer
        if (c != null && l != null) {
            if (a is StrokeAction) StrokePainter(brush, a.stroke, l).paintNew(c)
            else l.eraseColor(Color.WHITE)
        }
        dirty = true
        invalidate()
        onHistoryChanged?.invoke()
    }

    fun clear() {
        if (current != null) return
        if (actions.lastOrNull() === ClearAction) return
        actions.add(ClearAction)
        redoStack.clear()
        layer?.eraseColor(Color.WHITE)
        dirty = true
        invalidate()
        onHistoryChanged?.invoke()
    }

    private fun redrawAll() {
        val l = layer ?: return
        val c = layerCanvas ?: return
        val n = actions.size
        val lastClear = actions.indexOfLast { it === ClearAction }
        val cpKey = checkpoints.floorKey(n)
        val start: Int
        if (cpKey != null && cpKey > lastClear) {
            c.drawBitmap(checkpoints[cpKey]!!, 0f, 0f, null)
            start = cpKey
        } else if (lastClear >= 0) {
            l.eraseColor(Color.WHITE)
            start = lastClear + 1
        } else {
            val b = base
            if (b != null) c.drawBitmap(b, 0f, 0f, null) else l.eraseColor(Color.WHITE)
            start = 0
        }
        for (i in start until n) {
            val a = actions[i]
            if (a is StrokeAction) StrokePainter(brush, a.stroke, l).paintNew(c)
        }
    }
}
