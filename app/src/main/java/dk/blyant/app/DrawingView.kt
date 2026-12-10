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
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * Tegnefladen for én side. Et antal lag (uigennemsigtigt hvide bitmaps), som ganges
 * (MULTIPLY) oven på papir, underlag og mønster — nederste lag først.
 */
class DrawingView(context: Context, attrs: AttributeSet?) : View(context, attrs) {

    companion object {
        private const val PERSP_NONE = 0
        private const val PERSP_PENDING = 1
        private const val PERSP_LOCKED = 2
        private const val SEL_NONE = 0
        private const val SEL_MOVE = 1
        private const val SEL_SCALE = 2
        private const val SEL_ROTATE = 3
        const val MAX_LAYERS = 8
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
    var media = Media.PENCIL
    /** 0 = grafit, ellers farveblyantens farve. */
    var color = 0
    var pencilSize = 6f
    var eraserSize = 36f
    var eraserPressure = false
    var kneadSize = 40f
    var kneadStrength = 0.5f
    var smudgeSize = 40f
    var smudgeStrength = 0.6f
    /** Materiale for udtværing: -1 = følg blyantens materiale. */
    var smudgeMedia = -1
    var blendSize = 30f
    var blendStrength = 0.6f
    var waterSize = 40f
    var waterStrength = 0.6f
    var burnishEnabled = true
    /** Hold pennen stille i begyndelsen af en streg = pipette. */
    var pipetteHold = true
    var fillTone = 0.4f
    var fillGap = 8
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
    var onQuickMenu: ((Float, Float) -> Unit)? = null
    var onMessage: ((String) -> Unit)? = null
    var onLayersChanged: (() -> Unit)? = null
    var onColorPicked: ((Int) -> Unit)? = null
    /** Dobbelttryk med én finger: skift til forrige værktøj. */
    var onSwapTool: (() -> Unit)? = null

    var underAlpha = 0.5f
        set(value) {
            field = value
            underPaint.alpha = (value * 255).toInt().coerceIn(0, 255)
            dirty = true
            invalidateCaches()
        }
    var paper = Paper.PLAIN
        set(value) { field = value; dirty = true; invalidateCaches() }
    var tone = 0
        set(value) { field = value; dirty = true; invalidateCaches() }
    var texture = false
        set(value) { field = value; invalidateCaches() }

    var symmetry = 0
        set(value) { field = value; invalidate() }
    /** Kalejdoskop: antal dele (0 = fra). */
    var kaleido = 0
        set(value) { field = value; invalidate() }
    /** Papirets tand for denne side (0 glat, 1 normal, 2 groft). */
    var grain = 1
        set(value) { field = value; dirty = true }

    /** Løgskræl: forrige side vist svagt under tegningen (flipbog). */
    private var onion: Bitmap? = null
    private val onionPaint = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = 70 }
    fun setOnion(b: Bitmap?) {
        onion?.recycle()
        onion = b
        invalidateCaches()
    }

    // =====================================================================
    // Visningscache (hurtig tegning)
    //  - "Bagtæppe": papir, underlag, mønster, løgskræl og alle lag UNDER det aktive,
    //    samlet i ét billede, der kun bygges om, når noget af det ændrer sig.
    //  - Det aktive lag vises via små fliser, så kun de fliser, pennen har ramt,
    //    sendes til grafikkortet igen – ikke hele laget.
    // =====================================================================

    private var backdrop: Bitmap? = null
    private var backdropDirty = true
    private var backdropFailed = false
    private val tileSize = 256
    private var tiles: Array<Bitmap?> = emptyArray()
    private var tileCanvases: Array<Canvas?> = emptyArray()
    private var tileDirty = BooleanArray(0)
    private var tilesX = 0
    private var tilesY = 0
    private var tilesFor = Int.MIN_VALUE
    private val copyPaint = Paint().apply { xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.SRC) }
    private val srcRect = Rect()
    private val dstRect = Rect()

    /** Noget andet end en igangværende streg er ændret: byg cachen om. */
    private fun invalidateCaches() {
        backdropDirty = true
        tileDirty.fill(true)
        invalidate()
    }

    private fun freeCaches() {
        backdrop?.recycle(); backdrop = null
        tiles.forEach { it?.recycle() }
        tiles = emptyArray(); tileCanvases = emptyArray(); tileDirty = BooleanArray(0)
        tilesFor = Int.MIN_VALUE
        backdropDirty = true
    }

    private fun rebuildBackdrop(activeIdx: Int) {
        if (backdropFailed) return
        try {
            val b = backdrop?.takeIf { it.width == pageW && it.height == pageH }
                ?: Bitmap.createBitmap(pageW, pageH, Bitmap.Config.ARGB_8888).also { backdrop?.recycle(); backdrop = it }
            val c = Canvas(b)
            Paper.drawBackground(c, pageW, pageH, tone, texture)
            under?.let { c.drawBitmap(it, 0f, 0f, underPaint) }
            if (paper != Paper.PLAIN) Paper.draw(c, pageW, pageH, paper)
            onion?.let { c.drawBitmap(it, null, android.graphics.RectF(0f, 0f, pageW.toFloat(), pageH.toFloat()), onionPaint) }
            for (k in 0 until activeIdx) {
                val l = layerMetas[k]
                if (!l.visible) continue
                layers[l.id]?.let { c.drawBitmap(it, 0f, 0f, paintFor(l)) }
            }
            backdropDirty = false
        } catch (e: OutOfMemoryError) {
            backdrop?.recycle(); backdrop = null
            backdropFailed = true
        }
    }

    private fun ensureTiles(): Boolean {
        if (tilesFor == activeLayerId && tiles.isNotEmpty()) return true
        tiles.forEach { it?.recycle() }
        try {
            tilesX = (pageW + tileSize - 1) / tileSize
            tilesY = (pageH + tileSize - 1) / tileSize
            val n = tilesX * tilesY
            tiles = Array(n) { i ->
                val tw = minOf(tileSize, pageW - (i % tilesX) * tileSize)
                val th = minOf(tileSize, pageH - (i / tilesX) * tileSize)
                Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
            }
            tileCanvases = Array(n) { Canvas(tiles[it]!!) }
            tileDirty = BooleanArray(n) { true }
            tilesFor = activeLayerId
            return true
        } catch (e: OutOfMemoryError) {
            tiles.forEach { it?.recycle() }
            tiles = emptyArray(); tileCanvases = emptyArray(); tileDirty = BooleanArray(0)
            tilesFor = Int.MIN_VALUE
            return false
        }
    }

    private fun markDirty(l: Float, t: Float, r: Float, b: Float) {
        if (tileDirty.isEmpty()) return
        val x0 = (l / tileSize).toInt().coerceIn(0, tilesX - 1)
        val x1 = (r / tileSize).toInt().coerceIn(0, tilesX - 1)
        val y0 = (t / tileSize).toInt().coerceIn(0, tilesY - 1)
        val y1 = (b / tileSize).toInt().coerceIn(0, tilesY - 1)
        for (y in y0..y1) for (x in x0..x1) tileDirty[y * tilesX + x] = true
    }

    /** Tegn det aktive lag via fliserne (kun ramte fliser kopieres). */
    private fun drawActiveTiles(canvas: Canvas, master: Bitmap, paint: Paint) {
        for (i in tiles.indices) {
            val tile = tiles[i] ?: continue
            val tx = (i % tilesX) * tileSize
            val ty = (i / tilesX) * tileSize
            if (tileDirty[i]) {
                srcRect.set(tx, ty, tx + tile.width, ty + tile.height)
                dstRect.set(0, 0, tile.width, tile.height)
                tileCanvases[i]?.drawBitmap(master, srcRect, dstRect, copyPaint)
                tileDirty[i] = false
            }
            canvas.drawBitmap(tile, tx.toFloat(), ty.toFloat(), paint)
        }
    }
    var perspective = 0
        set(value) {
            field = value
            if (value > 0 && pageW > 0 && vpFor != "${pageW}x$pageH") placeVps(pageW, pageH)
            invalidate()
        }
    /** Proportionsgitter: 0 = fra, ellers antal felter pr. side. */
    var gridDivisions = 0
        set(value) { field = value; invalidate() }

    /** Visningen spejlvendt (kun visning, ikke tegningen). */
    var flipped = false
        private set

    var dirty = false
    var locked = false

    val ruler = Ruler()
    var rulerVisible: Boolean
        get() = ruler.visible
        set(value) {
            ruler.visible = value
            if (value && pageW > 0 && !ruler.isPlacedFor(pageW, pageH)) ruler.place(pageW, pageH)
            invalidate()
        }

    // ---------- Lag ----------

    /** Lagene på siden, nederst først. Ejet af visningen; kopieres ved gem. */
    val layerMetas = ArrayList<LayerMeta>()
    private val layers = HashMap<Int, Bitmap>()
    private val canvases = HashMap<Int, Canvas>()
    private val bases = HashMap<Int, Bitmap>()
    /** Materialekort pr. lag (hvor løst sidder materialet). */
    private val masks = HashMap<Int, Bitmap>()
    private val maskBases = HashMap<Int, Bitmap>()
    private val layerPaints = HashMap<Int, Paint>()
    var activeLayerId = LayerMeta.INK
    private var pageW = 0
    private var pageH = 0

    val activeLayer: LayerMeta? get() = layerMetas.firstOrNull { it.id == activeLayerId }

    // ---------- Historik ----------

    private val actions = ArrayList<Action>()
    private val redoStack = ArrayList<Action>()
    /** Fortryd-punkter pr. lag: actions-indeks → (lag, materialekort). Kun det berørte lag gemmes. */
    private val checkpoints = HashMap<Int, TreeMap<Int, Pair<Bitmap, Bitmap?>>>()
    private val sinceCheckpoint = HashMap<Int, Int>()

    private fun clearCheckpoints() {
        checkpoints.values.forEach { m -> m.values.forEach { (a, b) -> a.recycle(); b?.recycle() } }
        checkpoints.clear()
        sinceCheckpoint.clear()
    }

    // ---------- Hurtig fortryd: felter gemt før hver handling ----------

    /** Kopier af de felter (256 × 256), en handling har ændret – som de så ud før. */
    private class Patch(val layer: Int) {
        val tiles = HashMap<Int, Bitmap>()
        val maskTiles = HashMap<Int, Bitmap>()
        var bytes = 0L
        fun recycle() {
            tiles.values.forEach { it.recycle() }
            maskTiles.values.forEach { it.recycle() }
            tiles.clear(); maskTiles.clear()
        }
    }

    private val patches = java.util.IdentityHashMap<Action, Patch>()
    /** Ved fortryd: (før-felter, efter-felter), så gendan også er øjeblikkelig. */
    private val redoPatches = java.util.IdentityHashMap<Action, Pair<Patch, Patch>>()
    private var currentPatch: Patch? = null
    private var selBackup: Patch? = null
    private var patchBytes = 0L
    private val patchBudget = 140L * 1024 * 1024
    private val ptSize = 256

    private fun tilesAcross() = (pageW + ptSize - 1) / ptSize
    private fun tilesDown() = (pageH + ptSize - 1) / ptSize

    /** Gem (én gang pr. handling) de felter, der ligger i området – før de ændres. */
    private fun savePatchArea(p: Patch, l: Float, t: Float, r: Float, b: Float) {
        val bmp = layers[p.layer] ?: return
        val mask = masks[p.layer]
        val nx = tilesAcross()
        val x0 = (l / ptSize).toInt().coerceIn(0, nx - 1)
        val x1 = (r / ptSize).toInt().coerceIn(0, nx - 1)
        val y0 = (t / ptSize).toInt().coerceIn(0, tilesDown() - 1)
        val y1 = (b / ptSize).toInt().coerceIn(0, tilesDown() - 1)
        try {
            for (ty in y0..y1) for (tx in x0..x1) {
                val idx = ty * nx + tx
                if (p.tiles.containsKey(idx)) continue
                val x = tx * ptSize
                val y = ty * ptSize
                val w = minOf(ptSize, pageW - x)
                val h = minOf(ptSize, pageH - y)
                p.tiles[idx] = Bitmap.createBitmap(bmp, x, y, w, h)
                p.bytes += w.toLong() * h * 4
                if (mask != null) {
                    p.maskTiles[idx] = Bitmap.createBitmap(mask, x, y, w, h)
                    p.bytes += w.toLong() * h
                }
            }
        } catch (e: OutOfMemoryError) {
            dropAllPatches()
            p.recycle()
            p.bytes = -1 // ugyldig: fortryd falder tilbage til gentegning
        }
    }

    private fun savePatchAll(p: Patch) = savePatchArea(p, 0f, 0f, pageW.toFloat(), pageH.toFloat())

    private fun restorePatch(p: Patch) {
        val c = canvases[p.layer] ?: return
        val mask = masks[p.layer]
        val mc = mask?.let { Canvas(it) }
        val nx = tilesAcross()
        for ((idx, tile) in p.tiles) {
            val x = (idx % nx) * ptSize
            val y = (idx / nx) * ptSize
            c.drawBitmap(tile, x.toFloat(), y.toFloat(), copyPaint)
            p.maskTiles[idx]?.let { mc?.drawBitmap(it, x.toFloat(), y.toFloat(), copyPaint) }
            if (p.layer == activeLayerId) markDirty(x.toFloat(), y.toFloat(), (x + tile.width - 1).toFloat(), (y + tile.height - 1).toFloat())
        }
        if (p.layer != activeLayerId) backdropDirty = true
        invalidate()
    }

    /** Samme felter som p, men med det nuværende indhold. */
    private fun capturePatch(p: Patch): Patch {
        val q = Patch(p.layer)
        val nx = tilesAcross()
        for (idx in p.tiles.keys) {
            val x = (idx % nx) * ptSize
            val y = (idx / nx) * ptSize
            savePatchArea(q, x.toFloat(), y.toFloat(), x.toFloat(), y.toFloat())
            if (q.bytes < 0) break
        }
        return q
    }

    private fun attachPatch(a: Action, p: Patch?) {
        if (p == null || p.bytes <= 0) { p?.recycle(); return }
        patches[a] = p
        patchBytes += p.bytes
        // Hold hukommelsen nede: ældste handlinger mister deres felter først
        var i = 0
        while (patchBytes > patchBudget && i < actions.size) {
            patches.remove(actions[i])?.let { patchBytes -= it.bytes; it.recycle() }
            i++
        }
    }

    private fun clearRedo() {
        redoStack.clear()
        redoPatches.values.forEach { (a, b) -> a.recycle(); b.recycle() }
        redoPatches.clear()
    }

    private fun dropAllPatches() {
        patches.values.forEach { it.recycle() }
        patches.clear()
        redoPatches.values.forEach { (a, b) -> a.recycle(); b.recycle() }
        redoPatches.clear()
        patchBytes = 0
    }
    private var basesDirty = false

    val canUndo get() = (actions.isNotEmpty() || selActive) && current == null
    val canRedo get() = redoStack.isNotEmpty() && current == null && !selActive

    // ---------- Side ----------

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
    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x55E0782A; strokeWidth = 1.5f }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x887E57C2.toInt(); strokeWidth = 1.5f }
    private val axisPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x99B04FD0.toInt(); strokeWidth = 2f
    }
    private val vpPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCCE0782A.toInt() }
    private val selPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF2F6FB0.toInt(); style = Paint.Style.STROKE; strokeWidth = 2f
        pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF2F6FB0.toInt() }
    private val handleFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val badgeText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textSize = 13f * resources.displayMetrics.density
    }
    private val badgeBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xCC7E57C2.toInt() }

    // ---------- Streg ----------

    private var current: Stroke? = null
    private var painter: StrokePainter? = null
    private var currentLayer = LayerMeta.INK
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var currentIsPen = false
    private var lastStylusTime = 0L
    private var hoverButtonHeld = false
    private var rulerEdge = 0
    private val pt = FloatArray(2)
    private val proj = FloatArray(2)

    private var snapped = false
    private var holdX = 0f
    private var holdY = 0f
    private val holdRunnable = Runnable { trySnapShape() }

    private val vp1 = PointF()
    private val vp2 = PointF()
    private var vpFor = ""
    private var perspState = PERSP_NONE
    private var perspUx = 0f
    private var perspUy = 0f
    private var vpDrag = -1

    private var lassoPts: ArrayList<Float>? = null
    private var lassoPointer = MotionEvent.INVALID_POINTER_ID
    private var selActive = false
    private var selLayer = LayerMeta.INK
    private var selPts = FloatArray(0)
    private var selRect = Rect()
    private var selSrc: Bitmap? = null
    private val selMatrix = Matrix()
    private val selStartMatrix = Matrix()
    private var selCopy = false
    /** Markeringen er et indsat billede (ikke løftet fra laget). */
    private var selPaste = false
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
    private var lastGestureAngle = 0f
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

    private fun blank(w: Int, h: Int) = Bitmap.createBitmap(max(w, 1), max(h, 1), Bitmap.Config.ARGB_8888).apply {
        eraseColor(Color.WHITE)
    }

    fun setBlankPage(w: Int, h: Int, page: PageMeta) {
        // Højlys-/farvelag er gennemsigtige; almindelige lag er hvide
        val map = page.layers.associate {
            it.id to if (it.isLight) Bitmap.createBitmap(max(w, 1), max(h, 1), Bitmap.Config.ARGB_8888) else blank(w, h)
        }
        setPage(PageBitmaps(map, null), page)
    }

    /**
     * Reparation: et gennemsigtigt lag (Højlys/farvelag), der ved en fejl er blevet helt
     * hvidt og dækkende, skjuler alt under sig. Har laget ikke én eneste gennemsigtig pixel,
     * gøres de rent hvide pixels gennemsigtige igen. Returnerer true, hvis der blev repareret.
     */
    private fun repairLightLayer(b: Bitmap): Boolean {
        if (!b.isMutable) return false
        val w = b.width
        val h = b.height
        val row = IntArray(w)
        for (y in 0 until h) {
            b.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) if ((row[x] ushr 24) != 0xFF) return false
        }
        for (y in 0 until h) {
            b.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) if (row[x] == -1) row[x] = 0
            b.setPixels(row, 0, w, 0, y, w, 1)
        }
        return true
    }

    fun setPage(pb: PageBitmaps, page: PageMeta) {
        var repaired = false
        removeCallbacks(holdRunnable)
        discardSelection()
        current = null
        painter = null
        activePointerId = MotionEvent.INVALID_POINTER_ID
        layers.values.forEach { it.recycle() }
        bases.values.forEach { it.recycle() }
        masks.values.forEach { it.recycle() }
        maskBases.values.forEach { it.recycle() }
        layers.clear(); canvases.clear(); bases.clear(); layerPaints.clear(); masks.clear(); maskBases.clear()
        under?.recycle()
        clearCheckpoints()
        actions.clear()
        clearRedo()
        dropAllPatches()
        currentPatch?.recycle(); currentPatch = null
        selBackup?.recycle(); selBackup = null

        freeCaches()
        backdropFailed = false
        layerMetas.clear()
        layerMetas.addAll(page.layers.map { it.copy() })
        val ref = pb.layers.values.firstOrNull()
        pageW = ref?.width ?: 1
        pageH = ref?.height ?: 1
        for (l in layerMetas) {
            val src = pb.layers[l.id]
            val b = if (src != null && src.width == pageW && src.height == pageH) mutable(src)
            else {
                src?.recycle()
                if (l.isLight) Bitmap.createBitmap(pageW, pageH, Bitmap.Config.ARGB_8888) else blank(pageW, pageH)
            }
            if (l.isLight && repairLightLayer(b)) {
                repaired = true
                onMessage?.invoke("Et hvidt dækkende lag (\"${l.name}\") skjulte tegningen – det er gjort gennemsigtigt igen")
            }
            layers[l.id] = b
            canvases[l.id] = Canvas(b)
            val m = pb.masks[l.id]
            masks[l.id] = if (m != null && m.width == pageW && m.height == pageH && m.isMutable) m
            else { m?.recycle(); MaskIO.blank(pageW, pageH) }
        }
        val pbBases = pb.bases
        if (pbBases != null && pb.actions.isNotEmpty() && layerMetas.all { pbBases.containsKey(it.id) }) {
            val fixed = HashMap(pbBases)
            for (l in layerMetas) if (l.isLight) {
                val src = fixed[l.id] ?: continue
                val m = if (src.isMutable) src else src.copy(Bitmap.Config.ARGB_8888, true).also { src.recycle() }
                if (repairLightLayer(m)) { repaired = true; basesDirty = true }
                fixed[l.id] = m
            }
            bases.putAll(fixed)
            actions.addAll(pb.actions)
            for (l in layerMetas) {
                maskBases[l.id] = pb.maskBases?.get(l.id) ?: MaskIO.blank(pageW, pageH)
            }
            basesDirty = false
        } else {
            pbBases?.values?.forEach { it.recycle() }
            pb.maskBases?.values?.forEach { it.recycle() }
            for (l in layerMetas) {
                bases[l.id] = layers[l.id]!!.copy(Bitmap.Config.ARGB_8888, false)
                maskBases[l.id] = masks[l.id]!!.copy(Bitmap.Config.ALPHA_8, false)
            }
            basesDirty = true
        }
        if (layerMetas.none { it.id == activeLayerId }) {
            activeLayerId = layerMetas.lastOrNull { !it.isSketch }?.id ?: layerMetas.last().id
        }
        under = pb.under
        underState = 0
        paper = page.paper
        tone = page.tone
        grain = page.grain
        underAlpha = page.underAlpha
        dirty = false
        if (repaired) { dirty = true; basesDirty = true }
        locked = false
        if (ruler.visible && !ruler.isPlacedFor(pageW, pageH)) ruler.place(pageW, pageH)
        if (perspective > 0 && vpFor != "${pageW}x$pageH") placeVps(pageW, pageH)
        fitToView()
        onHistoryChanged?.invoke()
        onLayersChanged?.invoke()
    }

    private fun mutable(b: Bitmap): Bitmap =
        if (b.isMutable && b.config == Bitmap.Config.ARGB_8888) b
        else b.copy(Bitmap.Config.ARGB_8888, true).also { b.recycle() }

    fun setUnderlay(bmp: Bitmap) {
        invalidateCaches()
        under?.recycle()
        under = bmp
        underState = 1
        dirty = true
        invalidate()
    }

    fun removeUnderlay() {
        invalidateCaches()
        if (under == null) return
        under?.recycle()
        under = null
        underState = 2
        dirty = true
        invalidate()
    }

    fun snapshotPage(): PageSnapshot? {
        commitSelection()
        if (layers.isEmpty()) return null
        if (actions.size > 150) collapseHistory(actions.size - 100)
        val u = if (underState == 1) under?.copy(Bitmap.Config.ARGB_8888, false) else null
        val st = underState
        underState = 0
        val writeBases = basesDirty && actions.isNotEmpty()
        val snap = PageSnapshot(
            layerMetas.associate { it.id to layers[it.id]!!.copy(Bitmap.Config.ARGB_8888, false) },
            layerMetas.map { it.copy() },
            u, st,
            if (writeBases) layerMetas.associate { it.id to bases[it.id]!!.copy(Bitmap.Config.ARGB_8888, false) } else null,
            ArrayList(actions),
            layerMetas.associate { it.id to masks[it.id]!!.copy(Bitmap.Config.ALPHA_8, false) },
            if (writeBases) layerMetas.associate { it.id to maskBases[it.id]!!.copy(Bitmap.Config.ALPHA_8, false) } else null
        )
        if (writeBases) basesDirty = false
        return snap
    }

    private fun collapseHistory(k: Int) {
        for (l in layerMetas) {
            val b = bases[l.id] ?: continue
            val nb = b.copy(Bitmap.Config.ARGB_8888, true)
            val mb = (maskBases[l.id] ?: MaskIO.blank(pageW, pageH)).copy(Bitmap.Config.ALPHA_8, true)
            replay(l.id, nb, Canvas(nb), 0, k, mb)
            b.recycle()
            maskBases[l.id]?.recycle()
            bases[l.id] = nb
            maskBases[l.id] = mb
        }
        repeat(k) { patches.remove(actions[0])?.let { patchBytes -= it.bytes; it.recycle() }; actions.removeAt(0) }
        clearCheckpoints()
        basesDirty = true
    }

    fun renderCurrent(o: RenderOpts): Bitmap? {
        commitSelection()
        if (layers.isEmpty()) return null
        val list = layerMetas.map { it to layers[it.id]!! }
        return Paper.renderPage(pageW, pageH, list, under, underAlpha, paper, tone, texture, o)
    }

    // =====================================================================
    // Lag-håndtering
    // =====================================================================

    private fun layersChanged() {
        layerPaints.clear()
        invalidateCaches()
        dirty = true
        invalidate()
        onLayersChanged?.invoke()
        onHistoryChanged?.invoke()
    }

    fun cycleActiveLayer(): LayerMeta? {
        commitSelection()
        if (layerMetas.isEmpty()) return null
        val i = layerMetas.indexOfFirst { it.id == activeLayerId }
        val next = layerMetas[(i - 1 + layerMetas.size) % layerMetas.size] // nedad, så Streg → Skitse
        activeLayerId = next.id
        invalidateCaches()
        if (!next.visible) { next.visible = true; layersChanged() }
        onLayersChanged?.invoke()
        return next
    }

    fun setActiveLayer(id: Int) {
        commitSelection()
        activeLayerId = id
        invalidateCaches()
        onLayersChanged?.invoke()
    }

    private fun isLightLayer(id: Int) = layerMetas.firstOrNull { it.id == id }?.isLight == true
    private fun clearColor(id: Int) = if (isLightLayer(id)) Color.TRANSPARENT else Color.WHITE

    /**
     * Sørg for et højlyslag (øverst) og gør det aktivt. Lyse farver som hvid kan kun ses
     * på farvet papir, hvis de dækker. Returnerer true, hvis laget blev oprettet nu.
     */
    fun ensureLightLayer(): Boolean {
        val existing = layerMetas.firstOrNull { it.isLight }
        if (existing != null) {
            if (activeLayerId != existing.id) setActiveLayer(existing.id)
            if (!existing.visible) { existing.visible = true; layersChanged() }
            return false
        }
        val l = addLayer(light = true) ?: return false
        // læg det øverst
        layerMetas.remove(l)
        layerMetas.add(l)
        layersChanged()
        return true
    }

    /**
     * Gør skitselaget aktivt (opretter det nederst, hvis siden ikke har et).
     * Returnerer laget, eller null hvis det ikke kunne bruges.
     */
    fun ensureSketchLayer(): LayerMeta? {
        var sk = layerMetas.firstOrNull { it.isSketch }
        if (sk == null) {
            val l = addLayer() ?: return null
            l.name = "Skitse"
            l.tint = 1
            l.opacity = 0.6f
            layerMetas.remove(l)
            layerMetas.add(0, l)
            sk = l
        }
        if (sk.locked) return null
        if (!sk.visible) sk.visible = true
        activeLayerId = sk.id
        layersChanged()
        return sk
    }

    fun addLayer(light: Boolean = false): LayerMeta? {
        if (layerMetas.size >= MAX_LAYERS || pageW == 0) return null
        commitSelection()
        val id = (layerMetas.maxOfOrNull { it.id } ?: 1) + 1
        val l = if (light) LayerMeta(id, "Højlys", tint = 2) else LayerMeta(id, "Lag ${layerMetas.size + 1}")
        val b = if (light) Bitmap.createBitmap(pageW, pageH, Bitmap.Config.ARGB_8888) else blank(pageW, pageH)
        layers[id] = b
        canvases[id] = Canvas(b)
        bases[id] = b.copy(Bitmap.Config.ARGB_8888, false)
        masks[id] = MaskIO.blank(pageW, pageH)
        maskBases[id] = MaskIO.blank(pageW, pageH)
        basesDirty = true
        val idx = layerMetas.indexOfFirst { it.id == activeLayerId }
        layerMetas.add(if (idx >= 0) idx + 1 else layerMetas.size, l)
        activeLayerId = id
        layersChanged()
        return l
    }

    fun duplicateLayer(id: Int): LayerMeta? {
        if (layerMetas.size >= MAX_LAYERS) return null
        commitSelection()
        val src = layerMetas.firstOrNull { it.id == id } ?: return null
        val nid = (layerMetas.maxOfOrNull { it.id } ?: 1) + 1
        val l = src.copy().let { LayerMeta(nid, it.name + " (kopi)", it.visible, false, it.opacity, it.tint) }
        val b = layers[id]!!.copy(Bitmap.Config.ARGB_8888, true)
        layers[nid] = b
        canvases[nid] = Canvas(b)
        bases[nid] = b.copy(Bitmap.Config.ARGB_8888, false)
        masks[nid] = (masks[id] ?: MaskIO.blank(pageW, pageH)).copy(Bitmap.Config.ALPHA_8, true)
        maskBases[nid] = masks[nid]!!.copy(Bitmap.Config.ALPHA_8, false)
        basesDirty = true
        layerMetas.add(layerMetas.indexOf(src) + 1, l)
        activeLayerId = nid
        layersChanged()
        return l
    }

    /** Sletter laget (kan ikke fortrydes; dets historik fjernes). */
    fun deleteLayer(id: Int): Boolean {
        if (layerMetas.size <= 1) return false
        commitSelection()
        val l = layerMetas.firstOrNull { it.id == id } ?: return false
        layerMetas.remove(l)
        layers.remove(id)?.recycle()
        canvases.remove(id)
        bases.remove(id)?.recycle()
        masks.remove(id)?.recycle()
        maskBases.remove(id)?.recycle()
        dropAllPatches()
        actions.removeAll { layerOf(it) == id }
        redoStack.removeAll { layerOf(it) == id }
        clearCheckpoints()
        basesDirty = true
        if (activeLayerId == id) activeLayerId = layerMetas.last().id
        layersChanged()
        return true
    }

    fun moveLayer(id: Int, delta: Int) {
        val i = layerMetas.indexOfFirst { it.id == id }
        if (i < 0) return
        val j = (i + delta).coerceIn(0, layerMetas.size - 1)
        if (i == j) return
        val l = layerMetas.removeAt(i)
        layerMetas.add(j, l)
        layersChanged()
    }

    fun updateLayer(id: Int, block: (LayerMeta) -> Unit) {
        layerMetas.firstOrNull { it.id == id }?.let(block)
        layersChanged()
    }

    /** Vis/skjul alle skitselag. Returnerer ny tilstand. */
    fun toggleSketchLayers(): Boolean {
        val sk = layerMetas.filter { it.isSketch }
        if (sk.isEmpty()) return false
        val show = sk.none { it.visible }
        sk.forEach { it.visible = show }
        if (!show && activeLayer?.isSketch == true) {
            activeLayerId = layerMetas.lastOrNull { !it.isSketch }?.id ?: activeLayerId
        }
        layersChanged()
        return show
    }

    val sketchVisible get() = layerMetas.any { it.isSketch && it.visible }
    val hasSketchLayer get() = layerMetas.any { it.isSketch }

    private fun paintFor(l: LayerMeta): Paint =
        layerPaints.getOrPut(l.id) { Paper.layerPaint(l) }

    // =====================================================================
    // Visning
    // =====================================================================

    fun fitToView() {
        if (pageW == 0 || width == 0 || height == 0) return
        val s = min(width / pageW.toFloat(), height / pageH.toFloat())
        fitScale = s
        viewMatrix.setScale(s, s)
        viewMatrix.postTranslate((width - pageW * s) / 2f, (height - pageH * s) / 2f)
        if (flipped) viewMatrix.postScale(-1f, 1f, width / 2f, height / 2f)
        viewMatrix.invert(inverse)
        invalidate()
    }

    fun toggleFlip() {
        flipped = !flipped
        viewMatrix.postScale(-1f, 1f, width / 2f, height / 2f)
        viewMatrix.invert(inverse)
        invalidate()
    }

    private fun currentScale(): Float {
        viewMatrix.getValues(mv)
        return hypot(mv[Matrix.MSCALE_X], mv[Matrix.MSKEW_Y])
    }

    private fun currentRotationDeg(): Float {
        viewMatrix.getValues(mv)
        val sx = if (flipped) -mv[Matrix.MSCALE_X] else mv[Matrix.MSCALE_X]
        val ky = if (flipped) -mv[Matrix.MSKEW_Y] else mv[Matrix.MSKEW_Y]
        return Math.toDegrees(atan2(ky.toDouble(), sx.toDouble())).toFloat()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fitToView()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(0xFFD9D9D9.toInt())
        if (layers.isEmpty()) return
        val w = pageW.toFloat()
        val h = pageH.toFloat()
        val sc = currentScale()
        canvas.save()
        canvas.concat(viewMatrix)
        val activeIdx = layerMetas.indexOfFirst { it.id == activeLayerId }.coerceAtLeast(0)
        if (backdropDirty) rebuildBackdrop(activeIdx)
        val bd = backdrop
        val useCache = bd != null && !backdropDirty
        if (useCache) {
            canvas.drawBitmap(bd!!, 0f, 0f, null)
        } else {
            Paper.drawBackground(canvas, pageW, pageH, tone, texture)
            under?.let { canvas.drawBitmap(it, 0f, 0f, underPaint) }
            if (paper != Paper.PLAIN) Paper.draw(canvas, pageW, pageH, paper)
            onion?.let { canvas.drawBitmap(it, null, android.graphics.RectF(0f, 0f, w, h), onionPaint) }
        }
        for ((k, l) in layerMetas.withIndex()) {
            if (useCache && k < activeIdx) continue
            if (!l.visible) continue
            val b = layers[l.id] ?: continue
            if (k == activeIdx && ensureTiles()) drawActiveTiles(canvas, b, paintFor(l))
            else canvas.drawBitmap(b, 0f, 0f, paintFor(l))
            if (selActive && selLayer == l.id) selSrc?.let { Transforms.place(canvas, it, selRect, selMatrix, l.isLight) }
        }

        if (gridDivisions > 0) {
            gridPaint.strokeWidth = 1.5f / sc
            for (k in 1 until gridDivisions) {
                val x = w * k / gridDivisions
                val y = h * k / gridDivisions
                canvas.drawLine(x, 0f, x, h, gridPaint)
                canvas.drawLine(0f, y, w, y, gridPaint)
            }
        }
        if (kaleido > 0) {
            val far = max(w, h)
            for (k in 0 until kaleido) {
                val a = 2 * Math.PI * k / kaleido
                canvas.drawLine(w / 2, h / 2, w / 2 + far * cos(a).toFloat(), h / 2 + far * sin(a).toFloat(), axisPaint)
            }
        } else {
            if (symmetry and 1 != 0) canvas.drawLine(w / 2, 0f, w / 2, h, axisPaint)
            if (symmetry and 2 != 0) canvas.drawLine(0f, h / 2, w, h / 2, axisPaint)
        }
        axisPaint.strokeWidth = 2f / sc
        if (perspective > 0) drawPerspective(canvas, w, h, sc)
        ruler.draw(canvas)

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

        // Mærkat når visningen er spejlvendt eller drejet
        val rot = currentRotationDeg().roundToInt()
        val badge = listOfNotNull(if (flipped) "Spejlvendt" else null, if (rot != 0) "Drejet $rot°" else null)
        if (badge.isNotEmpty()) {
            val t = badge.joinToString(" · ")
            val tw = badgeText.measureText(t)
            val pad = 8f * density
            canvas.drawRoundRect(pad, pad, pad * 3 + tw, pad * 2 + badgeText.textSize + pad, pad, pad, badgeBg)
            canvas.drawText(t, pad * 2, pad * 2 + badgeText.textSize - 2, badgeText)
        }

        if (cursorVisible && cursorTool in listOf(ToolId.ERASER, ToolId.SMUDGE, ToolId.KNEAD, ToolId.BLEND, ToolId.WATER)) {
            val r = when (cursorTool) {
                ToolId.ERASER -> eraserSize
                ToolId.KNEAD -> kneadSize
                ToolId.BLEND -> blendSize
                ToolId.WATER -> waterSize
                else -> smudgeSize
            } * sc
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
        vp1.set(if (perspective == 2) w * 0.05f else w * 0.5f, h * 0.42f)
        vp2.set(w * 0.95f, h * 0.42f)
        vpFor = "${w}x$h"
    }

    private fun drawPerspective(c: Canvas, w: Float, h: Float, sc: Float) {
        val far = max(w, h) * 1.5f
        c.save()
        c.clipRect(0f, 0f, w, h)
        guidePaint.strokeWidth = 1.5f / sc
        val vps = if (perspective == 2) listOf(vp1, vp2) else listOf(vp1)
        for (vp in vps) {
            for (k in 0 until 24) {
                val a = Math.toRadians(k * 15.0)
                c.drawLine(vp.x, vp.y, vp.x + far * cos(a).toFloat(), vp.y + far * sin(a).toFloat(), guidePaint)
            }
        }
        if (perspective == 2) {
            val dx = vp2.x - vp1.x
            val dy = vp2.y - vp1.y
            val len = max(hypot(dx, dy), 1f)
            c.drawLine(vp1.x - dx / len * far, vp1.y - dy / len * far, vp2.x + dx / len * far, vp2.y + dy / len * far, axisPaint)
        } else {
            c.drawLine(-far, vp1.y, far, vp1.y, axisPaint)
        }
        c.restore()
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
        invalidateCaches()
        val l = layers[activeLayerId] ?: return
        val c = canvases[activeLayerId] ?: return
        val path = Transforms.pathOf(pts)
        val r = Transforms.boundsOf(path, l.width, l.height)
        if (r.width() < 4 || r.height() < 4) return
        selBackup?.recycle()
        selBackup = Patch(activeLayerId).also { savePatchArea(it, r.left.toFloat(), r.top.toFloat(), r.right.toFloat(), r.bottom.toFloat()) }
        selSrc = Transforms.extract(l, path, r)
        if (isLightLayer(activeLayerId)) Transforms.clearArea(c, path) else Transforms.eraseArea(c, path)
        masks[activeLayerId]?.let { Transforms.clearArea(Canvas(it), path) }
        selPts = pts
        selRect = r
        selLayer = activeLayerId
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

    /**
     * Indsæt et billede (fx skitse fra referencevinduet) som flydende markering,
     * der kan flyttes, skaleres og drejes, før den lægges fast.
     */
    fun pasteFloating(bmp: Bitmap): Boolean {
        commitSelection()
        if (layerLockedMessage() || pageW == 0) { bmp.recycle(); return false }
        selSrc = bmp
        selRect = Rect(0, 0, bmp.width, bmp.height)
        selPts = floatArrayOf(0f, 0f, bmp.width.toFloat(), 0f, bmp.width.toFloat(), bmp.height.toFloat(), 0f, bmp.height.toFloat())
        selLayer = activeLayerId
        val s = minOf(pageW * 0.6f / bmp.width, pageH * 0.6f / bmp.height, 4f)
        selMatrix.setScale(s, s)
        selMatrix.postTranslate((pageW - bmp.width * s) / 2f, (pageH - bmp.height * s) / 2f)
        selCopy = false
        selPaste = true
        selBackup?.recycle(); selBackup = null
        selActive = true
        onSelectionChanged?.invoke(true)
        onHistoryChanged?.invoke()
        invalidateCaches()
        return true
    }

    /** Læg det indsatte billede fast som én fortrydbar handling. */
    private fun commitPaste(keepFloating: Boolean) {
        val src = selSrc ?: return
        val l = layers[selLayer] ?: return
        val c = canvases[selLayer] ?: return
        val m = FloatArray(9)
        selMatrix.getValues(m)
        val a = PasteAction(selLayer, if (keepFloating) src.copy(Bitmap.Config.ARGB_8888, false) else src, m)
        val bounds = android.graphics.RectF(0f, 0f, src.width.toFloat(), src.height.toFloat())
        selMatrix.mapRect(bounds)
        val patch = Patch(selLayer).also { savePatchArea(it, bounds.left - 2, bounds.top - 2, bounds.right + 2, bounds.bottom + 2) }
        Paste.apply(c, a, isLightLayer(selLayer))
        actions.add(a)
        clearRedo()
        attachPatch(a, patch)
        dirty = true
        maybeCheckpoint(selLayer)
        invalidateCaches()
        if (!keepFloating) {
            selSrc = null // ejes nu af handlingen
            selPaste = false
            endSelectionState()
        } else {
            selMatrix.postTranslate(30f, 30f)
            onHistoryChanged?.invoke()
        }
    }

    /** Læg laget tilbage, som det var før markeringen blev løftet (hurtigt). */
    private fun restoreBeforeLift() {
        val b = selBackup
        if (b != null && b.bytes > 0) restorePatch(b) else redrawLayer(selLayer)
    }

    fun commitSelection() {
        if (!selActive) return
        if (selPaste) { commitPaste(keepFloating = false); return }
        restoreBeforeLift()
        if (!(selMatrix.isIdentity && !selCopy)) {
            val m = FloatArray(9)
            selMatrix.getValues(m)
            val a = TransformAction(selLayer, selPts, m, selCopy, false)
            val l = layers[selLayer]
            val c = canvases[selLayer]
            if (l != null && c != null) Transforms.apply(l, c, a, masks[selLayer], isLightLayer(selLayer))
            actions.add(a)
            clearRedo()
            attachPatch(a, selBackup)
            selBackup = null
            dirty = true
            maybeCheckpoint(selLayer)
        }
        selBackup?.recycle(); selBackup = null
        endSelectionState()
    }

    fun deleteSelection() {
        if (!selActive) return
        if (selPaste) { selPaste = false; endSelectionState(); return }
        restoreBeforeLift()
        val a = TransformAction(selLayer, selPts, FloatArray(9).also { Matrix().getValues(it) }, false, true)
        val l = layers[selLayer]
        val c = canvases[selLayer]
        if (l != null && c != null) Transforms.apply(l, c, a, masks[selLayer], isLightLayer(selLayer))
        actions.add(a)
        clearRedo()
        attachPatch(a, selBackup)
        selBackup = null
        dirty = true
        endSelectionState()
    }

    fun copySelection() {
        if (!selActive) return
        if (selPaste) { commitPaste(keepFloating = true); return }
        selCopy = true
        restoreBeforeLift()
        selMatrix.postTranslate(30f, 30f)
        invalidate()
    }

    private fun discardSelection() {
        if (!selActive) return
        if (selPaste) { selPaste = false; endSelectionState(); return }
        restoreBeforeLift()
        selBackup?.recycle(); selBackup = null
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
        var orient = when {
            !pen -> 0f
            h >= 0 -> e.getHistoricalAxisValue(MotionEvent.AXIS_ORIENTATION, i, h)
            else -> e.getAxisValue(MotionEvent.AXIS_ORIENTATION, i)
        }
        // Retningen følger papiret, når visningen er drejet/spejlvendt
        val rot = Math.toRadians(currentRotationDeg().toDouble()).toFloat()
        orient = if (flipped) -(orient - rot) else orient - rot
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
                    if (ml < 25f) return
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

    private fun layerLockedMessage(): Boolean {
        val l = activeLayer ?: return true
        if (l.locked) {
            onMessage?.invoke("Laget \"${l.name}\" er låst")
            return true
        }
        if (!l.visible) {
            l.visible = true
            layersChanged()
        }
        return false
    }

    /** Er der noget tegnet på laget omkring punktet? */
    private fun layerHasContent(id: Int, x: Float, y: Float, r: Float): Boolean {
        val b = layers[id] ?: return false
        val light = isLightLayer(id)
        val step = (r / 2f).coerceAtLeast(2f)
        var dy = -r
        while (dy <= r) {
            var dx = -r
            while (dx <= r) {
                val xi = (x + dx).toInt()
                val yi = (y + dy).toInt()
                if (xi in 0 until b.width && yi in 0 until b.height) {
                    val p = b.getPixel(xi, yi)
                    val has = if (light) Color.alpha(p) > 20
                    else minOf(Color.red(p), Color.green(p), Color.blue(p)) < 235
                    if (has) return true
                }
                dx += step
            }
            dy += step
        }
        return false
    }

    /**
     * Udtvær, blender og vandpensel virker på det aktive lag. Er det tomt her,
     * men et andet synligt lag har streger, så skiftes der automatisk til det.
     */
    private fun pickLayerForBlendTool(e: MotionEvent, i: Int, toolId: Int) {
        if (toolId != ToolId.SMUDGE && toolId != ToolId.BLEND && toolId != ToolId.WATER) return
        val d = toDoc(e.getX(i), e.getY(i))
        val x = d[0]
        val y = d[1]
        val r = when (toolId) { ToolId.SMUDGE -> smudgeSize; ToolId.BLEND -> blendSize; else -> waterSize }
        if (layerHasContent(activeLayerId, x, y, r)) return
        val other = layerMetas.reversed().firstOrNull { it.visible && !it.locked && it.id != activeLayerId && layerHasContent(it.id, x, y, r) }
            ?: return
        activeLayerId = other.id
        invalidateCaches()
        onLayersChanged?.invoke()
        onMessage?.invoke("Arbejder på laget \"${other.name}\"")
    }

    private fun startStroke(e: MotionEvent, i: Int, toolId: Int, pen: Boolean, fromDown: Boolean) {
        pickLayerForBlendTool(e, i, toolId)
        if (layerLockedMessage()) return
        val layer = layers[activeLayerId] ?: return
        val size = when (toolId) {
            ToolId.ERASER -> eraserSize
            ToolId.SMUDGE -> smudgeSize
            ToolId.KNEAD -> kneadSize
            ToolId.BLEND -> blendSize
            ToolId.WATER -> waterSize
            else -> pencilSize
        }
        val strength = when (toolId) {
            ToolId.ERASER -> if (eraserPressure) 1f else 0f
            ToolId.KNEAD -> kneadStrength
            ToolId.BLEND -> blendStrength
            ToolId.WATER -> waterStrength
            else -> smudgeStrength
        }
        val sym = when {
            toolId == ToolId.SMUDGE -> 0
            kaleido > 0 -> 100 + kaleido
            else -> symmetry
        }
        val st = Stroke(
            toolId, size, hardness, strength, Random.nextLong(),
            tiltStrength, Math.toRadians(tiltStartDeg.toDouble()).toFloat(),
            sym, pageW / 2f, pageH / 2f,
            when (toolId) {
                ToolId.PENCIL -> media
                ToolId.SMUDGE -> if (smudgeMedia < 0) Media.AUTO else smudgeMedia
                else -> 0
            },
            if (toolId == ToolId.PENCIL) color else 0,
            grain,
            toolId == ToolId.PENCIL && burnishEnabled && color != 0
        )
        current = st
        currentLayer = activeLayerId
        dirtyFrom = 0
        currentPatch?.recycle()
        currentPatch = Patch(activeLayerId)
        painter = StrokePainter(brush, st, layer, masks[activeLayerId], isLightLayer(activeLayerId))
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
        if (pipetteHold && pen && toolId == ToolId.PENCIL) {
            pipX = cursorX; pipY = cursorY
            removeCallbacks(pipetteRunnable)
            postDelayed(pipetteRunnable, 800)
        }
        onHistoryChanged?.invoke()
    }

    // ---------- Pipette ----------

    private var pipX = 0f
    private var pipY = 0f
    private val pipetteRunnable = Runnable {
        val st = current ?: return@Runnable
        if (!currentIsPen || st.tool != ToolId.PENCIL || snapped) return@Runnable
        cancelStroke()
        val d = toDoc(pipX, pipY)
        val c = sampleColor(d[0], d[1])
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        onColorPicked?.invoke(c)
    }

    /** Farven, som den ses på papiret i punktet (alle synlige lag lagt sammen). */
    fun sampleColor(x: Float, y: Float): Int {
        val xi = x.toInt()
        val yi = y.toInt()
        if (xi !in 0 until pageW || yi !in 0 until pageH) return 0
        var r = Color.red(Paper.toneColor(tone)) / 255f
        var g = Color.green(Paper.toneColor(tone)) / 255f
        var b = Color.blue(Paper.toneColor(tone)) / 255f
        under?.let { u ->
            if (xi < u.width && yi < u.height) {
                val p = u.getPixel(xi, yi)
                val a = underAlpha
                r = r * (1 - a) + Color.red(p) / 255f * a
                g = g * (1 - a) + Color.green(p) / 255f * a
                b = b * (1 - a) + Color.blue(p) / 255f * a
            }
        }
        for (l in layerMetas) {
            if (!l.visible) continue
            val p = layers[l.id]?.getPixel(xi, yi) ?: continue
            val pr = Color.red(p) / 255f
            val pg = Color.green(p) / 255f
            val pb = Color.blue(p) / 255f
            if (l.isLight) {
                val a = Color.alpha(p) / 255f * l.opacity
                r = r * (1 - a) + pr * a; g = g * (1 - a) + pg * a; b = b * (1 - a) + pb * a
            } else {
                val a = l.opacity
                r *= (1 - a) + pr * a; g *= (1 - a) + pg * a; b *= (1 - a) + pb * a
            }
        }
        return Color.rgb((r * 255).toInt().coerceIn(0, 255), (g * 255).toInt().coerceIn(0, 255), (b * 255).toInt().coerceIn(0, 255))
    }

    private fun canSnapShape(st: Stroke) =
        shapesEnabled && currentIsPen && st.tool == ToolId.PENCIL && rulerEdge == 0 && perspState == PERSP_NONE

    /** Toneflade ved tryk. */
    private fun fillAt(e: MotionEvent, i: Int) {
        if (layerLockedMessage()) return
        val l = layers[activeLayerId] ?: return
        val c = canvases[activeLayerId] ?: return
        val d = toDoc(e.getX(i), e.getY(i))
        if (d[0] < 0 || d[1] < 0 || d[0] >= pageW || d[1] >= pageH) return
        val a = FillAction(activeLayerId, d[0], d[1], hardness, fillTone, color, fillGap)
        val patch = Patch(activeLayerId).also { savePatchAll(it) }
        Fill.apply(l, c, a, brush, isLightLayer(activeLayerId))
        invalidateCaches()
        actions.add(a)
        clearRedo()
        attachPatch(a, patch)
        dirty = true
        maybeCheckpoint(activeLayerId)
        onHistoryChanged?.invoke()
        invalidate()
    }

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
        if (activeLayer?.locked == true) {
            onMessage?.invoke("Laget er låst")
            lassoPointer = MotionEvent.INVALID_POINTER_ID
            return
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

    private fun beginPenAction(e: MotionEvent, i: Int, t: Int, pen: Boolean) {
        when (t) {
            ToolId.LASSO -> lassoDown(e, i)
            ToolId.FILL -> fillAt(e, i)
            ToolId.PIPETTE -> {
                val d = toDoc(e.getX(i), e.getY(i))
                onColorPicked?.invoke(sampleColor(d[0], d[1]))
            }
            else -> startStroke(e, i, t, pen, true)
        }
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
                        beginPenAction(e, i, if (isPen(tt)) toolForPen(e, i) else tool, true)
                    } else if (current != null && !currentIsPen) {
                        cancelStroke()
                        beginPenAction(e, i, if (isPen(tt)) toolForPen(e, i) else tool, true)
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
                            beginPenAction(e, i, tool, false)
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
                            if (hypot(x - pipX, y - pipY) > 6f * density) removeCallbacks(pipetteRunnable)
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
        // Gentegn kun, når markøren faktisk vises (viskelæder m.fl.) eller pentest er slået til
        val showsCursor = cursorTool in listOf(ToolId.ERASER, ToolId.SMUDGE, ToolId.KNEAD, ToolId.BLEND, ToolId.WATER)
        if (debug || showsCursor || wasCursor != showsCursor || e.actionMasked == MotionEvent.ACTION_HOVER_EXIT) invalidate()
        wasCursor = showsCursor && cursorVisible
        return true
    }

    private var wasCursor = false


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
            st.sym, st.axisX, st.axisY, st.media, st.color
        )
        var k = 0
        while (k + 2 < pts.size) {
            ns.add(pts[k], pts[k + 1], pts[k + 2], 0f, 0f)
            k += 3
        }
        current = ns
        val cp = currentPatch
        if (cp != null && cp.bytes >= 0) {
            restorePatch(cp)
            var l = Float.MAX_VALUE; var t = Float.MAX_VALUE; var r = -Float.MAX_VALUE; var b = -Float.MAX_VALUE
            for (i in 0 until ns.count) {
                l = minOf(l, ns.xs[i]); r = maxOf(r, ns.xs[i]); t = minOf(t, ns.ys[i]); b = maxOf(b, ns.ys[i])
            }
            val pad = ns.size * 14f + 12f
            if (ns.sym != 0) savePatchAll(cp) else savePatchArea(cp, l - pad, t - pad, r + pad, b + pad)
            if (currentLayer == activeLayerId) markDirty(l - pad, t - pad, r + pad, b + pad)
        } else redrawLayer(currentLayer)
        dirtyFrom = ns.count
        val layer = layers[currentLayer] ?: return
        painter = StrokePainter(brush, ns, layer, masks[currentLayer], isLightLayer(currentLayer)).also { p -> canvases[currentLayer]?.let { p.paintNew(it) } }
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
        lastGestureAngle = twoFingerAngle()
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

    private fun angleDelta(a: Float, b: Float): Float {
        var d = a - b
        if (d > Math.PI) d -= (2 * Math.PI).toFloat()
        if (d < -Math.PI) d += (2 * Math.PI).toFloat()
        return d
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
            // Drej lærredet, med lille "hak" ved 0°, 90°, 180° og 270°
            val a = twoFingerAngle()
            val da = Math.toDegrees(angleDelta(a, lastGestureAngle).toDouble()).toFloat()
            lastGestureAngle = a
            if (abs(da) > 0.01f) {
                val before = currentRotationDeg()
                var after = before + (if (flipped) -da else da)
                val snap = Math.round(after / 90f) * 90f
                if (abs(after - snap) < 4f) after = snap
                val apply = if (flipped) -(after - before) else after - before
                viewMatrix.postRotate(apply, cx, cy)
                gestureMoved += abs(da) * 2
            }
        }
        lastCx = cx; lastCy = cy; lastSpan = span
        viewMatrix.invert(inverse)
    }

    private fun applyRuler() {
        if (fingers.isEmpty()) return
        val (cx, cy, _) = centroid()
        val dPrev = toDoc(lastCx, lastCy).copyOf()
        val dNow = toDoc(cx, cy)
        ruler.cx += dNow[0] - dPrev[0]
        ruler.cy += dNow[1] - dPrev[1]
        if (fingers.size >= 2) {
            val a = twoFingerAngle()
            val da = angleDelta(a, lastAngle)
            ruler.rotateBy(if (flipped) -da else da)
            lastAngle = a
        }
        lastCx = cx; lastCy = cy
    }

    private var lastOneFingerTap = 0L

    private fun endGesture(tapAllowed: Boolean) {
        removeCallbacks(longPressRunnable)
        val now = SystemClock.uptimeMillis()
        if (tapAllowed && !suppressGesture && now - gestureStart < 300 && gestureMoved < 40f) {
            when (gestureMaxPointers) {
                1 -> {
                    if (now - lastOneFingerTap < 350) {
                        lastOneFingerTap = 0
                        onSwapTool?.invoke()
                    } else lastOneFingerTap = now
                }
                2 -> undo()
                3 -> redo()
            }
        }
        gestureActive = false
    }

    // ---------- Streg færdig / annulleret ----------

    private var dirtyFrom = 0

    private fun paintCurrent() {
        val c = canvases[currentLayer] ?: return
        val st = current
        if (st == null) { painter?.paintNew(c); invalidateCaches(); return }
        if (dirtyFrom > st.count) dirtyFrom = 0
        val from = (dirtyFrom - 1).coerceAtLeast(0)
        if (from >= st.count) { painter?.paintNew(c); return }
        var l = Float.MAX_VALUE; var t = Float.MAX_VALUE; var r = -Float.MAX_VALUE; var b = -Float.MAX_VALUE
        for (i in from until st.count) {
            l = minOf(l, st.xs[i]); r = maxOf(r, st.xs[i])
            t = minOf(t, st.ys[i]); b = maxOf(b, st.ys[i])
        }
        // Radius kan blive stor (skrå grafitstift, kulstøv) – derfor rigelig margen
        val pad = st.size * 14f + 12f
        // Gem felterne FØR de ændres, så fortryd blot kan lægge dem tilbage
        currentPatch?.let { p ->
            if (p.bytes >= 0) {
                if (st.sym != 0) savePatchAll(p) else savePatchArea(p, l - pad, t - pad, r + pad, b + pad)
            }
        }
        painter?.paintNew(c)
        dirtyFrom = st.count
        if (currentLayer != activeLayerId) { invalidateCaches(); return }
        if (st.sym != 0) { tileDirty.fill(true); invalidate(); return }
        markDirty(l - pad, t - pad, r + pad, b + pad)
    }

    private fun finishStroke() {
        removeCallbacks(holdRunnable)
        removeCallbacks(pipetteRunnable)
        val st = current
        if (st != null && st.count > 0) {
            val a = StrokeAction(st, currentLayer)
            actions.add(a)
            clearRedo()
            attachPatch(a, currentPatch)
        } else currentPatch?.recycle()
        currentPatch = null
        current = null
        painter = null
        snapped = false
        rulerEdge = 0
        perspState = PERSP_NONE
        activePointerId = MotionEvent.INVALID_POINTER_ID
        if (tool == ToolId.PENCIL && !hoverButtonHeld) cursorVisible = false
        dirty = true
        maybeCheckpoint(currentLayer)
        onHistoryChanged?.invoke()
    }

    private fun cancelStroke() {
        removeCallbacks(holdRunnable)
        removeCallbacks(pipetteRunnable)
        val l = currentLayer
        current = null
        painter = null
        snapped = false
        rulerEdge = 0
        perspState = PERSP_NONE
        activePointerId = MotionEvent.INVALID_POINTER_ID
        cursorVisible = false
        val cp = currentPatch
        currentPatch = null
        if (cp != null && cp.bytes >= 0) { restorePatch(cp); cp.recycle() } else { cp?.recycle(); redrawLayer(l) }
        onHistoryChanged?.invoke()
    }

    // =====================================================================
    // Fortryd / gendan / ryd
    // =====================================================================

    private fun maybeCheckpoint(layerId: Int) {
        val n = (sinceCheckpoint[layerId] ?: 0) + 1
        if (n < 25) {
            sinceCheckpoint[layerId] = n
            return
        }
        sinceCheckpoint[layerId] = 0
        val l = layers[layerId] ?: return
        try {
            val map = checkpoints.getOrPut(layerId) { TreeMap() }
            map[actions.size]?.let { (a, b) -> a.recycle(); b?.recycle() }
            map[actions.size] = l.copy(Bitmap.Config.ARGB_8888, false) to masks[layerId]?.copy(Bitmap.Config.ALPHA_8, false)
            while (map.size > 2) map.pollFirstEntry()?.value?.let { (a, b) -> a.recycle(); b?.recycle() }
        } catch (e: OutOfMemoryError) {
            clearCheckpoints()
        }
    }

    fun undo() {
        if (current != null) return
        if (selActive) {
            discardSelection()
            return
        }
        if (actions.isEmpty()) return
        val a = actions.removeAt(actions.size - 1)
        redoStack.add(a)
        for (m in checkpoints.values) {
            while (m.isNotEmpty() && m.lastKey() > actions.size) {
                m.pollLastEntry()?.value?.let { (x, y) -> x.recycle(); y?.recycle() }
            }
        }
        val p = patches.remove(a)
        if (p != null) {
            // Øjeblikkelig: læg de gemte felter tilbage (ingen gentegning)
            patchBytes -= p.bytes
            val after = capturePatch(p)
            restorePatch(p)
            if (after.bytes > 0) redoPatches[a] = p to after else { after.recycle(); p.recycle() }
        } else {
            redrawLayer(layerOf(a))
        }
        dirty = true
        invalidate()
        onHistoryChanged?.invoke()
    }

    fun redo() {
        if (!canRedo) return
        val a = redoStack.removeAt(redoStack.size - 1)
        actions.add(a)
        val pair = redoPatches.remove(a)
        if (pair != null) {
            restorePatch(pair.second)
            pair.second.recycle()
            attachPatch(a, pair.first)
        } else {
            val before = Patch(layerOf(a)).also { savePatchAll(it) }
            applyAction(a)
            attachPatch(a, before)
        }
        dirty = true
        invalidate()
        onHistoryChanged?.invoke()
    }

    private fun applyAction(a: Action) {
        invalidateCaches()
        val id = layerOf(a)
        val l = layers[id] ?: return
        val c = canvases[id] ?: return
        val m = masks[id]
        when (a) {
            is StrokeAction -> StrokePainter(brush, a.stroke, l, m, isLightLayer(id)).paintNew(c)
            is ClearAction -> { l.eraseColor(clearColor(id)); m?.eraseColor(0) }
            is TransformAction -> Transforms.apply(l, c, a, m, isLightLayer(id))
            is PasteAction -> Paste.apply(c, a, isLightLayer(id))
            is FillAction -> Fill.apply(l, c, a, brush, isLightLayer(id))
        }
    }

    fun clearLayer(id: Int = activeLayerId) {
        if (current != null) return
        invalidateCaches()
        commitSelection()
        if (layerMetas.firstOrNull { it.id == id }?.locked == true) {
            onMessage?.invoke("Laget er låst")
            return
        }
        val last = actions.lastOrNull()
        if (last is ClearAction && last.layer == id) return
        val a = ClearAction(id)
        val before = Patch(id).also { savePatchAll(it) }
        actions.add(a)
        clearRedo()
        attachPatch(a, before)
        layers[id]?.eraseColor(clearColor(id))
        masks[id]?.eraseColor(0)
        dirty = true
        invalidate()
        onHistoryChanged?.invoke()
    }

    fun clearAllLayers() {
        layerMetas.filter { !it.locked }.forEach { clearLayer(it.id) }
    }

    private fun layerOf(a: Action) = when (a) {
        is StrokeAction -> a.layer
        is ClearAction -> a.layer
        is TransformAction -> a.layer
        is PasteAction -> a.layer
        is FillAction -> a.layer
    }

    private fun replay(layer: Int, bmp: Bitmap, c: Canvas, from: Int, to: Int, mask: Bitmap?) {
        for (i in from until to) {
            val a = actions[i]
            if (layerOf(a) != layer) continue
            when (a) {
                is StrokeAction -> StrokePainter(brush, a.stroke, bmp, mask, isLightLayer(layer)).paintNew(c)
                is ClearAction -> { bmp.eraseColor(clearColor(layer)); mask?.eraseColor(0) }
                is TransformAction -> Transforms.apply(bmp, c, a, mask, isLightLayer(layer))
                is PasteAction -> Paste.apply(c, a, isLightLayer(layer))
                is FillAction -> Fill.apply(bmp, c, a, brush, isLightLayer(layer))
            }
        }
    }

    private fun redrawLayer(layer: Int) {
        try {
            redrawLayerInner(layer)
        } catch (e: OutOfMemoryError) {
            // Frigør fortryd-punkter og prøv igen én gang
            clearCheckpoints()
            System.gc()
            try {
                redrawLayerInner(layer)
            } catch (e2: OutOfMemoryError) {
                onMessage?.invoke("Ikke nok hukommelse til at fortryde")
            }
        }
    }

    private fun redrawLayerInner(layer: Int) {
        invalidateCaches()
        val bmp = layers[layer] ?: return
        val c = canvases[layer] ?: return
        val n = actions.size
        var lastClear = -1
        for (i in n - 1 downTo 0) {
            val a = actions[i]
            if (a is ClearAction && a.layer == layer) { lastClear = i; break }
        }
        val cpMap = checkpoints[layer]
        val cpKey = cpMap?.floorKey(n)
        val cp = cpKey?.let { cpMap[it]?.first }
        val cpMask = cpKey?.let { cpMap[it]?.second }
        val mask = masks[layer]
        val mc = mask?.let { Canvas(it) }
        fun setMask(src: Bitmap?) {
            mask?.eraseColor(0)
            if (src != null) mc?.drawBitmap(src, 0f, 0f, null)
        }
        val start: Int
        if (cpKey != null && cp != null && cpKey > lastClear) {
            bmp.eraseColor(Color.TRANSPARENT)
            c.drawBitmap(cp, 0f, 0f, null)
            setMask(cpMask)
            start = cpKey
        } else if (lastClear >= 0) {
            bmp.eraseColor(clearColor(layer))
            setMask(null)
            start = lastClear + 1
        } else {
            val b = bases[layer]
            if (b != null) {
                bmp.eraseColor(Color.TRANSPARENT)
                c.drawBitmap(b, 0f, 0f, null)
            } else bmp.eraseColor(clearColor(layer))
            setMask(maskBases[layer])
            start = 0
        }
        replay(layer, bmp, c, start, n, mask)
        invalidate()
    }
}
