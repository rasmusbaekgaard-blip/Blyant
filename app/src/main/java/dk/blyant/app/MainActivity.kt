package dk.blyant.app

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import androidx.core.view.doOnLayout
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class MainActivity : BaseExportActivity() {

    companion object {
        const val REQ_GALLERY = 4720
        const val REQ_IMAGE = 4721
        const val REQ_PDF = 4722
        const val REQ_PAGES = 4723
        const val REQ_REF = 4724
    }

    private lateinit var prefs: Prefs
    private lateinit var store: DrawingStore
    private lateinit var drawing: DrawingView
    private lateinit var toolbars: LinearLayout
    private lateinit var showBarsButton: Button
    private lateinit var optionsRow: LinearLayout
    private lateinit var btnPencil: Button
    private lateinit var btnEraser: Button
    private lateinit var btnSmudge: Button
    private lateinit var btnLasso: Button
    private lateinit var btnUndo: Button
    private lateinit var btnRedo: Button
    private lateinit var btnPaper: Button
    private lateinit var btnExport: Button
    private lateinit var btnImport: Button
    private lateinit var btnPage: Button
    private lateinit var btnPrev: Button
    private lateinit var btnNext: Button
    private lateinit var btnLayer: Button
    private lateinit var btnRuler: Button
    private lateinit var btnSketch: Button

    private var nb: NotebookMeta? = null
    private var pageIndex = 0
    private var loadToken = 0
    private var fullscreen = false
    private lateinit var frame: FrameLayout
    private lateinit var btnSym: Button
    private lateinit var btnPersp: Button
    private lateinit var btnRef: Button
    private var quickMenu: RadialMenu? = null
    private var refWindow: RefWindow? = null
    private var refBitmap: Bitmap? = null

    private val selectedBg = 0xFFD2D2D2.toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        store = DrawingStore(this)
        buildUi()
        applyPrefs()
        applySystemBars()
        drawing.doOnLayout {
            openInitial()
            if (prefs.refVisible) showReference()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applySystemBars()
    }

    override fun onStop() {
        super.onStop()
        savePage()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN || event.action == KeyEvent.ACTION_UP) {
            if (drawing.onKey(event.keyCode, event.action == KeyEvent.ACTION_DOWN)) return true
        }
        return super.dispatchKeyEvent(event)
    }

    // =====================================================================
    // Brugerflade
    // =====================================================================

    private fun separator() = View(this).apply {
        setBackgroundColor(0xFFC8C8C8.toInt())
        layoutParams = LinearLayout.LayoutParams(dp(1), dp(32)).apply {
            marginStart = dp(6); marginEnd = dp(6)
        }
    }

    private fun label(text: String) = TextView(this).apply {
        this.text = text
        setTextColor(0xFF333333.toInt())
        textSize = 15f
        setPadding(dp(12), 0, dp(6), 0)
    }

    private fun slider(
        name: String, lo: Float, hi: Float, value: Float,
        fmt: (Float) -> String, onChange: (Float) -> Unit
    ): List<View> {
        val valueTv = TextView(this).apply {
            text = fmt(value)
            minWidth = dp(52)
            setTextColor(0xFF333333.toInt())
            textSize = 15f
        }
        val sb = SeekBar(this).apply {
            max = 1000
            progress = (((value - lo) / (hi - lo)) * 1000).roundToInt().coerceIn(0, 1000)
            layoutParams = LinearLayout.LayoutParams(dp(200), LinearLayout.LayoutParams.WRAP_CONTENT)
            // Forhindr at værktøjslinjen scroller, mens skyderen trækkes.
            setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE ->
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                }
                false
            }
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                    val v = lo + (hi - lo) * p / 1000f
                    valueTv.text = fmt(v)
                    if (fromUser) onChange(v)
                }
                override fun onStartTrackingTouch(s: SeekBar) {}
                override fun onStopTrackingTouch(s: SeekBar) {}
            })
        }
        return listOf(label(name), sb, valueTv)
    }

    private fun scrollRow(row: LinearLayout, bg: Int, h: Int) = HorizontalScrollView(this).apply {
        setBackgroundColor(bg)
        isHorizontalScrollBarEnabled = false
        addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(h)))
    }

    private fun hRow() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(6), 0, dp(6), 0)
    }

    private fun buildUi() {
        frame = FrameLayout(this).apply { keepScreenOn = true }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
        }
        toolbars = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val row1 = hRow()
        btnPrev = toolButton("◀") { goToPage(pageIndex - 1) }.apply { minWidth = dp(44) }
        btnPage = toolButton("Side 1/1") { showPageMenu() }
        btnNext = toolButton("▶") { goToPage(pageIndex + 1) }.apply { minWidth = dp(44) }
        btnPencil = toolButton("Blyant") { selectTool(ToolId.PENCIL) }
        btnEraser = toolButton("Viskelæder") { selectTool(ToolId.ERASER) }
        btnSmudge = toolButton("Udtvær") { selectTool(ToolId.SMUDGE) }
        btnLasso = toolButton("Markér") { selectTool(ToolId.LASSO) }
        btnLayer = toolButton("Lag: Rent") { toggleLayer() }
        btnRuler = toolButton("Lineal") { toggleRuler() }
        btnSketch = toolButton("Skitse: vist") { toggleSketchVisible() }
        btnUndo = toolButton("Fortryd") { drawing.undo() }
        btnRedo = toolButton("Gendan") { drawing.redo() }
        btnPaper = toolButton("Papir…") { showPaperMenu() }
        btnSym = toolButton("Symmetri: fra") { cycleSymmetry() }
        btnPersp = toolButton("Perspektiv: fra") { cyclePerspective() }
        btnRef = toolButton("Reference") { toggleReference() }
        btnExport = toolButton("Eksportér…") { showExportMenu() }
        btnImport = toolButton("Importér…") { showImportMenu() }

        row1.addView(toolButton("Notesbøger") { openGallery() })
        row1.addView(toolButton("+ Ny") { newNotebook() })
        row1.addView(separator())
        row1.addView(btnPrev); row1.addView(btnPage); row1.addView(btnNext)
        row1.addView(toolButton("+ Side") { addPageAfter() })
        row1.addView(toolButton("Sider") { openPages() })
        row1.addView(separator())
        row1.addView(btnPencil); row1.addView(btnEraser); row1.addView(btnSmudge); row1.addView(btnLasso)
        row1.addView(separator())
        row1.addView(btnLayer)
        row1.addView(btnSketch)
        row1.addView(toolButton("Lag…") { showLayerDialog() })
        row1.addView(btnRuler)
        row1.addView(btnSym)
        row1.addView(btnPersp)
        row1.addView(btnRef)
        row1.addView(separator())
        row1.addView(btnUndo); row1.addView(btnRedo)
        row1.addView(toolButton("Ryd") { drawing.clearLayer() })
        row1.addView(separator())
        row1.addView(btnPaper)
        row1.addView(toolButton("Tilpas") { drawing.fitToView() })
        row1.addView(toolButton("Fuld skærm") { setFullscreen(true) })
        row1.addView(separator())
        row1.addView(toolButton("Gem") { quickSave() })
        row1.addView(btnExport)
        row1.addView(btnImport)
        row1.addView(toolButton("Indstillinger") { showSettings() })

        optionsRow = hRow()
        toolbars.addView(scrollRow(row1, 0xFFF0F0F0.toInt(), 56))
        toolbars.addView(scrollRow(optionsRow, 0xFFF7F7F7.toInt(), 50))
        toolbars.addView(View(this).apply { setBackgroundColor(0xFFD0D0D0.toInt()) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)))

        drawing = DrawingView(this, null)
        drawing.onHistoryChanged = { updateButtons() }
        drawing.onSelectionChanged = { if (drawing.tool == ToolId.LASSO) buildOptions() }
        drawing.onQuickMenu = { x, y -> showQuickMenu(x, y) }
        col.addView(toolbars)
        col.addView(drawing, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        frame.addView(col)

        showBarsButton = toolButton("Værktøjer") { setFullscreen(false) }.apply {
            setBackgroundColor(0xCCF0F0F0.toInt())
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, dp(44), Gravity.TOP or Gravity.END
            ).apply { setMargins(0, dp(10), dp(10), 0) }
        }
        frame.addView(showBarsButton)
        setContentView(frame)
    }

    private fun applyPrefs() {
        drawing.hardness = prefs.hardness
        drawing.pencilSize = prefs.pencilSize
        drawing.eraserSize = prefs.eraserSize
        drawing.smudgeSize = prefs.smudgeSize
        drawing.smudgeStrength = prefs.smudgeStrength
        drawing.gamma = prefs.gamma
        drawing.minPressure = prefs.minPressure
        drawing.smoothing = prefs.smoothing
        drawing.tiltStrength = prefs.tiltStrength
        drawing.tiltStartDeg = prefs.tiltStartDeg
        drawing.sideButtonMode = prefs.sideButton
        drawing.onlyStylus = prefs.onlyStylus
        drawing.debug = prefs.debug
        drawing.shapesEnabled = prefs.shapes
        drawing.sketchVisible = prefs.sketchVisible
        drawing.sketchOpacity = prefs.sketchOpacity
        drawing.sketchBlue = prefs.sketchBlue
        drawing.texture = prefs.texture
        drawing.hoverMenuEnabled = prefs.hoverMenu
        selectTool(drawing.tool)
    }

    private fun selectTool(t: Int) {
        drawing.tool = t
        buildOptions()
        updateButtons()
    }

    // ---------- Favoritter ----------

    private fun favLabel(s: String?): String {
        if (s == null) return "+"
        val f = s.split(";")
        if (f.size < 4) return "+"
        val size = f[2].toFloatOrNull()?.roundToInt() ?: 0
        return when (f[0].toIntOrNull()) {
            ToolId.ERASER -> "Visk $size"
            ToolId.SMUDGE -> "Udtv $size"
            else -> "${HARDNESSES.getOrNull(f[1].toIntOrNull() ?: 1)?.name ?: "HB"} $size"
        }
    }

    private fun saveFav(i: Int) {
        val size = when (drawing.tool) {
            ToolId.ERASER -> drawing.eraserSize
            ToolId.SMUDGE -> drawing.smudgeSize
            else -> drawing.pencilSize
        }
        prefs.setFav(i, "${drawing.tool};${drawing.hardness};$size;${drawing.tiltStrength}")
        toast("Favorit ${i + 1} gemt")
        buildOptions()
    }

    private fun applyFav(i: Int) {
        val s = prefs.getFav(i)
        if (s == null) { saveFav(i); return }
        val f = s.split(";")
        val t = f.getOrNull(0)?.toIntOrNull() ?: return
        val size = f.getOrNull(2)?.toFloatOrNull() ?: return
        when (t) {
            ToolId.ERASER -> { drawing.eraserSize = size; prefs.eraserSize = size }
            ToolId.SMUDGE -> { drawing.smudgeSize = size; prefs.smudgeSize = size }
            else -> {
                val h = f.getOrNull(1)?.toIntOrNull() ?: 1
                drawing.hardness = h; prefs.hardness = h
                drawing.pencilSize = size; prefs.pencilSize = size
                f.getOrNull(3)?.toFloatOrNull()?.let { drawing.tiltStrength = it; prefs.tiltStrength = it }
            }
        }
        selectTool(t)
    }

    private fun buildOptions() {
        optionsRow.removeAllViews()
        optionsRow.addView(label("Favoritter"))
        for (i in 0 until 4) {
            optionsRow.addView(toolButton(favLabel(prefs.getFav(i))) { applyFav(i) }.apply {
                minWidth = dp(64)
                setOnLongClickListener { saveFav(i); true }
            })
        }
        optionsRow.addView(separator())
        when (drawing.tool) {
            ToolId.PENCIL -> {
                HARDNESSES.forEachIndexed { i, h ->
                    optionsRow.addView(toolButton(h.name) {
                        drawing.hardness = i
                        prefs.hardness = i
                        buildOptions()
                    }.apply {
                        minWidth = dp(48)
                        setBackgroundColor(if (drawing.hardness == i) selectedBg else Color.TRANSPARENT)
                    })
                }
                slider("Størrelse", 2f, 30f, drawing.pencilSize, { "%.0f".format(it) }) {
                    drawing.pencilSize = it; prefs.pencilSize = it
                }.forEach { optionsRow.addView(it) }
                slider("Skravering", 0f, 1f, drawing.tiltStrength, ::tiltLabel) {
                    drawing.tiltStrength = it; prefs.tiltStrength = it
                }.forEach { optionsRow.addView(it) }
            }
            ToolId.ERASER -> {
                slider("Størrelse", 8f, 150f, drawing.eraserSize, { "%.0f".format(it) }) {
                    drawing.eraserSize = it; prefs.eraserSize = it
                }.forEach { optionsRow.addView(it) }
            }
            ToolId.LASSO -> {
                val has = drawing.hasSelection
                listOf(
                    toolButton("Kopiér") { drawing.copySelection() },
                    toolButton("Slet markering") { drawing.deleteSelection() },
                    toolButton("Færdig") { drawing.commitSelection() }
                ).forEach {
                    it.isEnabled = has
                    it.alpha = if (has) 1f else 0.35f
                    optionsRow.addView(it)
                }
                optionsRow.addView(label(
                    if (has) "Træk indeni = flyt · hjørner = skalér · håndtag = drej"
                    else "Tegn en ring om det, du vil flytte"
                ))
            }
            ToolId.SMUDGE -> {
                slider("Størrelse", 10f, 150f, drawing.smudgeSize, { "%.0f".format(it) }) {
                    drawing.smudgeSize = it; prefs.smudgeSize = it
                }.forEach { optionsRow.addView(it) }
                slider("Styrke", 0.1f, 1f, drawing.smudgeStrength, { "${(it * 100).roundToInt()} %" }) {
                    drawing.smudgeStrength = it; prefs.smudgeStrength = it
                }.forEach { optionsRow.addView(it) }
            }
        }
        optionsRow.addView(TextView(this).apply {
            text = "   Favorit: tryk = brug, hold = gem  ·  2 fingre: tryk = fortryd  ·  3 fingre: gendan"
            setTextColor(0xFF888888.toInt())
            textSize = 13f
        })
    }

    private fun updateButtons() {
        btnPencil.setBackgroundColor(if (drawing.tool == ToolId.PENCIL) selectedBg else Color.TRANSPARENT)
        btnEraser.setBackgroundColor(if (drawing.tool == ToolId.ERASER) selectedBg else Color.TRANSPARENT)
        btnSmudge.setBackgroundColor(if (drawing.tool == ToolId.SMUDGE) selectedBg else Color.TRANSPARENT)
        btnLasso.setBackgroundColor(if (drawing.tool == ToolId.LASSO) selectedBg else Color.TRANSPARENT)
        btnSym.text = "Symmetri: " + listOf("fra", "lodret", "vandret", "begge")[drawing.symmetry]
        btnSym.setBackgroundColor(if (drawing.symmetry != 0) selectedBg else Color.TRANSPARENT)
        btnPersp.text = "Perspektiv: " + listOf("fra", "1 punkt", "2 punkter")[drawing.perspective]
        btnPersp.setBackgroundColor(if (drawing.perspective != 0) selectedBg else Color.TRANSPARENT)
        btnRef.setBackgroundColor(if (refWindow != null) selectedBg else Color.TRANSPARENT)
        btnRuler.setBackgroundColor(if (drawing.rulerVisible) selectedBg else Color.TRANSPARENT)
        btnLayer.text = if (drawing.activeLayer == DrawingView.SKETCH) "Lag: Skitse" else "Lag: Rent"
        btnLayer.setBackgroundColor(if (drawing.activeLayer == DrawingView.SKETCH) 0xFFCFE0F5.toInt() else Color.TRANSPARENT)
        btnSketch.text = if (drawing.sketchVisible) "Skitse: vist" else "Skitse: skjult"
        btnSketch.setBackgroundColor(if (drawing.sketchVisible) Color.TRANSPARENT else 0xFFFFE2B8.toInt())
        btnUndo.isEnabled = drawing.canUndo
        btnUndo.alpha = if (drawing.canUndo) 1f else 0.35f
        btnRedo.isEnabled = drawing.canRedo
        btnRedo.alpha = if (drawing.canRedo) 1f else 0.35f
        btnPaper.text = "Papir: ${Paper.names[drawing.paper]}"
        val n = nb?.pages?.size ?: 1
        btnPage.text = "Side ${pageIndex + 1}/$n"
        btnPrev.alpha = if (pageIndex > 0) 1f else 0.35f
        btnNext.alpha = if (pageIndex < n - 1) 1f else 0.35f
    }

    private fun showPaperMenu() {
        val menu = PopupMenu(this, btnPaper)
        Paper.names.forEachIndexed { i, n ->
            menu.menu.add(1, i, i, (if (drawing.paper == i) "✓ " else "    ") + n)
        }
        Paper.toneNames.forEachIndexed { i, n ->
            menu.menu.add(2, 100 + i, 100 + i, (if (drawing.tone == i) "✓ " else "    ") + "Farve: $n")
        }
        menu.menu.add(3, 200, 200, (if (drawing.texture) "✓ " else "    ") + "Papirstruktur")
        menu.setOnMenuItemClickListener {
            when {
                it.itemId < 100 -> { drawing.paper = it.itemId; prefs.defaultPaper = it.itemId }
                it.itemId < 200 -> { drawing.tone = it.itemId - 100; prefs.defaultTone = it.itemId - 100 }
                else -> { drawing.texture = !drawing.texture; prefs.texture = drawing.texture }
            }
            updateButtons()
            true
        }
        menu.show()
    }

    private fun cycleSymmetry() {
        drawing.symmetry = (drawing.symmetry + 1) % 4
        updateButtons()
    }

    private fun cyclePerspective() {
        drawing.perspective = (drawing.perspective + 1) % 3
        if (drawing.perspective == 1) toast("Træk i det orange punkt med en finger for at flytte det")
        updateButtons()
    }

    // ---------- Hurtigmenu ----------

    private fun showQuickMenu(x: Float, y: Float) {
        closeQuickMenu()
        val loc = IntArray(2)
        drawing.getLocationInWindow(loc)
        val floc = IntArray(2)
        frame.getLocationInWindow(floc)
        val fx = x + loc[0] - floc[0]
        val fy = y + loc[1] - floc[1]
        val items = listOf<Pair<String, () -> Unit>>(
            "Blyant" to { selectTool(ToolId.PENCIL) },
            "Viskelæder" to { selectTool(ToolId.ERASER) },
            "Udtvær" to { selectTool(ToolId.SMUDGE) },
            "Markér" to { selectTool(ToolId.LASSO) },
            "Fortryd" to { drawing.undo() },
            "Gendan" to { drawing.redo() },
            "Skift lag" to { toggleLayer() },
            "Skitse ±" to { toggleSketchVisible() }
        )
        val m = RadialMenu(this, fx, fy, items) { closeQuickMenu() }
        quickMenu = m
        frame.addView(m, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    }

    private fun closeQuickMenu() {
        quickMenu?.let { frame.removeView(it) }
        quickMenu = null
    }

    // ---------- Referencevindue ----------

    private fun toggleReference() {
        if (refWindow != null) {
            frame.removeView(refWindow)
            refWindow = null
            refBitmap?.recycle(); refBitmap = null
            prefs.refVisible = false
        } else {
            showReference()
            if (prefs.refUri == null) pickReference()
        }
        updateButtons()
    }

    private fun showReference() {
        if (refWindow != null) return
        val w = RefWindow(this,
            onPick = { pickReference() },
            onClose = { toggleReference() },
            onMoved = { x, y, ww, hh -> prefs.refX = x; prefs.refY = y; prefs.refW = ww; prefs.refH = hh }
        )
        val ww = if (prefs.refW > 0) prefs.refW else dp(360)
        val hh = if (prefs.refH > 0) prefs.refH else dp(300)
        val lp = FrameLayout.LayoutParams(ww, hh).apply {
            leftMargin = if (prefs.refX >= 0) prefs.refX else (frame.width - ww - dp(16)).coerceAtLeast(0)
            topMargin = if (prefs.refY >= 0) prefs.refY else dp(130)
        }
        frame.addView(w, lp)
        refWindow = w
        prefs.refVisible = true
        prefs.refUri?.let { loadReference(Uri.parse(it)) }
    }

    @Suppress("DEPRECATION")
    private fun pickReference() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "image/*"
        }
        try { startActivityForResult(i, REQ_REF) } catch (e: Exception) { toast("Ingen filvælger fundet") }
    }

    private fun loadReference(uri: Uri) {
        io.execute {
            try {
                val src = ImageDecoder.createSource(contentResolver, uri)
                val img = ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val longSide = max(info.size.width, info.size.height)
                    decoder.setTargetSampleSize(max(1, longSide / 1600))
                }
                runOnUiThread {
                    val w = refWindow
                    if (w == null) img.recycle() else {
                        refBitmap?.recycle()
                        refBitmap = img
                        w.setBitmap(img)
                    }
                }
            } catch (e: Exception) {
                toast("Kunne ikke vise referencebilledet")
            }
        }
    }

    // ---------- Sideoversigt ----------

    private fun openPages() {
        val m = nb ?: return
        savePage()
        val copy = m.copy()
        val pid = m.pages[pageIndex].id
        // Sørg for at notesbogen findes på disken, før oversigten åbner
        io.execute {
            store.writeMeta(copy)
            runOnUiThread {
                @Suppress("DEPRECATION")
                startActivityForResult(
                    Intent(this, PagesActivity::class.java).putExtra("notebook", copy.id).putExtra("page", pid),
                    REQ_PAGES
                )
            }
        }
    }

    private fun toggleLayer() {
        drawing.activeLayer = if (drawing.activeLayer == DrawingView.INK) DrawingView.SKETCH else DrawingView.INK
        if (drawing.activeLayer == DrawingView.SKETCH && !drawing.sketchVisible) {
            drawing.sketchVisible = true; prefs.sketchVisible = true
        }
        updateButtons()
    }

    private fun toggleSketchVisible() {
        drawing.sketchVisible = !drawing.sketchVisible
        prefs.sketchVisible = drawing.sketchVisible
        if (!drawing.sketchVisible && drawing.activeLayer == DrawingView.SKETCH) {
            drawing.activeLayer = DrawingView.INK // tegn ikke på et skjult lag
        }
        updateButtons()
    }

    private fun toggleRuler() {
        drawing.rulerVisible = !drawing.rulerVisible
        if (drawing.rulerVisible) toast("Lineal: træk med én finger, drej med to. Tegn langs kanten.")
        updateButtons()
    }

    private fun setFullscreen(on: Boolean) {
        fullscreen = on
        toolbars.visibility = if (on) View.GONE else View.VISIBLE
        showBarsButton.visibility = if (on) View.VISIBLE else View.GONE
        applySystemBars()
    }

    private fun applySystemBars() {
        window.insetsController?.let {
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (fullscreen) it.hide(WindowInsets.Type.systemBars())
            else {
                it.hide(WindowInsets.Type.statusBars())
                it.show(WindowInsets.Type.navigationBars())
            }
        }
    }

    private fun tiltLabel(v: Float): String =
        if (v < 0.01f) "Fra" else "${(v * 100).roundToInt()} %"

    // =====================================================================
    // Notesbøger og sider
    // =====================================================================

    private fun openInitial() {
        val id = prefs.currentId
        io.execute {
            val m = id?.let { store.read(it) }
            runOnUiThread { if (m != null) openNotebook(m, 0) else newNotebook() }
        }
    }

    private fun pageSize(): Pair<Int, Int> {
        val w = if (drawing.width > 0) drawing.width else resources.displayMetrics.widthPixels
        val h = if (drawing.height > 0) drawing.height else resources.displayMetrics.heightPixels
        return w to h
    }

    private fun newNotebook() {
        savePage()
        val (w, h) = pageSize()
        val m = store.create(w, h, prefs.defaultPaper)
        nb = m
        pageIndex = 0
        loadToken++
        prefs.currentId = m.id
        m.pages[0].tone = prefs.defaultTone
        drawing.setBlankPage(w, h, m.pages[0].paper, m.pages[0].tone)
        updateButtons()
    }

    private fun openNotebook(m: NotebookMeta, index: Int) {
        savePage()
        nb = m
        pageIndex = index.coerceIn(0, m.pages.size - 1)
        prefs.currentId = m.id
        loadPage()
    }

    private fun loadPage() {
        val m = nb ?: return
        val p = m.pages[pageIndex]
        val token = ++loadToken
        val id = m.id; val w = m.width; val h = m.height
        val pid = p.id; val hasUnder = p.hasUnder; val paper = p.paper; val ua = p.underAlpha; val tone = p.tone
        drawing.locked = true
        updateButtons()
        io.execute {
            val pb = store.loadPage(id, w, h, pid, hasUnder, withHistory = true)
            runOnUiThread {
                if (token != loadToken) {
                    pb.recycle()
                } else {
                    drawing.setPage(pb, paper, ua, tone)
                    updateButtons()
                }
            }
        }
    }

    private fun savePage() {
        val m = nb ?: return
        if (!drawing.dirty || drawing.locked) return
        val snap = drawing.snapshotPage() ?: return
        val p = m.pages[pageIndex]
        p.paper = drawing.paper
        p.underAlpha = drawing.underAlpha
        p.tone = drawing.tone
        if (snap.underState == 1) p.hasUnder = true
        if (snap.underState == 2) p.hasUnder = false
        val copy = m.copy()
        val idx = pageIndex
        drawing.dirty = false
        io.execute {
            try {
                store.savePage(copy, idx, snap)
            } catch (_: Exception) {
            } finally {
                snap.recycle()
            }
        }
    }

    private fun goToPage(i: Int) {
        val m = nb ?: return
        if (i < 0 || i >= m.pages.size || i == pageIndex) return
        savePage()
        pageIndex = i
        loadPage()
    }

    private fun addPageAfter() {
        val m = nb ?: return
        savePage()
        val p = PageMeta(store.newPageId(), drawing.paper, false, 0.5f, drawing.tone)
        m.pages.add(pageIndex + 1, p)
        pageIndex++
        loadToken++
        drawing.setBlankPage(m.width, m.height, p.paper, p.tone)
        val copy = m.copy()
        io.execute { store.writeMeta(copy) }
        updateButtons()
    }

    private fun showPageMenu() {
        val m = nb ?: return
        val menu = PopupMenu(this, btnPage)
        menu.menu.add(0, 0, 0, "Ny side efter denne")
        menu.menu.add(0, 1, 1, "Slet denne side")
        menu.menu.add(0, 2, 2, "Første side")
        menu.menu.add(0, 3, 3, "Sidste side")
        menu.setOnMenuItemClickListener {
            when (it.itemId) {
                0 -> addPageAfter()
                1 -> deletePage()
                2 -> goToPage(0)
                3 -> goToPage(m.pages.size - 1)
            }
            true
        }
        menu.show()
    }

    private fun deletePage() {
        val m = nb ?: return
        if (m.pages.size <= 1) {
            toast("Notesbogen har kun én side – brug \"Ryd\" i stedet")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Slet side ${pageIndex + 1}?")
            .setMessage("Siden og alt på den slettes. Det kan ikke fortrydes.")
            .setNegativeButton("Annullér", null)
            .setPositiveButton("Slet") { _, _ ->
                val removed = m.pages.removeAt(pageIndex)
                drawing.dirty = false
                pageIndex = min(pageIndex, m.pages.size - 1)
                val copy = m.copy()
                io.execute { store.deletePage(copy, removed.id) }
                loadPage()
            }
            .show()
    }

    private fun openGallery() {
        savePage()
        @Suppress("DEPRECATION")
        startActivityForResult(
            Intent(this, GalleryActivity::class.java).putExtra("current", nb?.id),
            REQ_GALLERY
        )
    }

    // =====================================================================
    // Lag og underlag
    // =====================================================================

    private fun header(text: String) = TextView(this).apply {
        this.text = text
        setTypeface(typeface, Typeface.BOLD)
        textSize = 17f
        setTextColor(0xFF111111.toInt())
        setPadding(0, dp(16), 0, dp(4))
    }

    private fun hint(text: String) = TextView(this).apply {
        this.text = text
        textSize = 13f
        setTextColor(0xFF777777.toInt())
    }

    private fun row(views: List<View>) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        views.forEach { addView(it) }
    }

    private fun switch(text: String, checked: Boolean, onChange: (Boolean) -> Unit) = Switch(this).apply {
        this.text = text
        textSize = 15f
        isChecked = checked
        setPadding(0, dp(6), 0, dp(6))
        setOnCheckedChangeListener { _, c -> onChange(c) }
    }

    private fun dialogColumn() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(24), dp(8), dp(24), dp(16))
    }

    private fun showDialog(title: String, col: LinearLayout) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(ScrollView(this).apply { addView(col) })
            .setPositiveButton("Luk", null)
            .show()
    }

    private fun showLayerDialog() {
        val col = dialogColumn()
        col.addView(header("Tegn på"))
        val group = RadioGroup(this)
        group.addView(RadioButton(this).apply { id = 200; text = "Rent lag"; textSize = 15f })
        group.addView(RadioButton(this).apply { id = 201; text = "Skitselag (under det rene)"; textSize = 15f })
        group.check(if (drawing.activeLayer == DrawingView.SKETCH) 201 else 200)
        group.setOnCheckedChangeListener { _, id ->
            drawing.activeLayer = if (id == 201) DrawingView.SKETCH else DrawingView.INK
            updateButtons()
        }
        col.addView(group)

        col.addView(header("Skitselag"))
        col.addView(switch("Vis skitselag", drawing.sketchVisible) {
            drawing.sketchVisible = it; prefs.sketchVisible = it
            updateButtons()
        })
        col.addView(switch("Vis skitsen i blå", drawing.sketchBlue) {
            drawing.sketchBlue = it; prefs.sketchBlue = it
        })
        col.addView(row(slider("Synlighed", 0.1f, 1f, drawing.sketchOpacity, { "${(it * 100).roundToInt()} %" }) {
            drawing.sketchOpacity = it; prefs.sketchOpacity = it
        }))
        col.addView(row(listOf(
            toolButton("Ryd skitselag") { drawing.clearLayer(DrawingView.SKETCH) },
            toolButton("Ryd rent lag") { drawing.clearLayer(DrawingView.INK) }
        )))
        col.addView(hint("Begge kan fortrydes med Fortryd."))

        col.addView(header("Underlag (foto eller PDF-side)"))
        if (drawing.hasUnderlay) {
            col.addView(row(slider("Styrke", 0.05f, 1f, drawing.underAlpha, { "${(it * 100).roundToInt()} %" }) {
                drawing.underAlpha = it
            }))
        } else {
            col.addView(hint("Siden har intet underlag."))
        }
        col.addView(row(listOf(
            toolButton("Importér foto…") { pickImage() },
            toolButton("Fjern underlag") { drawing.removeUnderlay() }
        )))
        showDialog("Lag", col)
    }

    private fun showImportMenu() {
        val menu = PopupMenu(this, btnImport)
        menu.menu.add(0, 0, 0, "Foto som underlag på denne side")
        menu.menu.add(0, 1, 1, "PDF som ny notesbog (fx arbejdsark)")
        menu.setOnMenuItemClickListener {
            when (it.itemId) {
                0 -> pickImage()
                1 -> pickPdf()
            }
            true
        }
        menu.show()
    }

    @Suppress("DEPRECATION")
    private fun pickImage() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "image/*"
        }
        try { startActivityForResult(i, REQ_IMAGE) } catch (e: Exception) { toast("Ingen filvælger fundet") }
    }

    @Suppress("DEPRECATION")
    private fun pickPdf() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE); type = "application/pdf"
        }
        try { startActivityForResult(i, REQ_PDF) } catch (e: Exception) { toast("Ingen filvælger fundet") }
    }

    private fun fitOnWhite(img: Bitmap, w: Int, h: Int): Bitmap {
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        c.drawColor(Color.WHITE)
        val s = min(w / img.width.toFloat(), h / img.height.toFloat())
        val dw = img.width * s
        val dh = img.height * s
        c.drawBitmap(img, null, RectF((w - dw) / 2f, (h - dh) / 2f, (w + dw) / 2f, (h + dh) / 2f),
            Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    private fun importImage(uri: Uri) {
        val m = nb ?: return
        val w = m.width
        val h = m.height
        io.execute {
            try {
                val src = ImageDecoder.createSource(contentResolver, uri)
                val img = ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    decoder.setTargetSampleSize(max(1, min(info.size.width / w, info.size.height / h)))
                }
                val out = fitOnWhite(img, w, h)
                img.recycle()
                runOnUiThread {
                    drawing.setUnderlay(out)
                    drawing.underAlpha = 0.5f
                    toast("Underlag sat. Juster styrken under \"Lag…\"")
                }
            } catch (e: Exception) {
                toast("Kunne ikke læse billedet")
            }
        }
    }

    private fun displayName(uri: Uri): String? = try {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    } catch (e: Exception) {
        null
    }

    private fun importPdf(uri: Uri) {
        savePage()
        val title = displayName(uri)?.removeSuffix(".pdf")?.removeSuffix(".PDF") ?: "PDF"
        toast("Importerer PDF…")
        io.execute {
            try {
                val pfd = contentResolver.openFileDescriptor(uri, "r") ?: throw IllegalStateException()
                val r = PdfRenderer(pfd)
                try {
                    val count = min(r.pageCount, 80)
                    if (count == 0) throw IllegalStateException()
                    val first = r.openPage(0)
                    val aspect = first.width / first.height.toFloat()
                    first.close()
                    val w: Int
                    val h: Int
                    if (aspect < 1f) { h = 2400; w = (2400 * aspect).roundToInt() }
                    else { w = 2400; h = (2400 / aspect).roundToInt() }
                    val m = store.create(w, h, Paper.PLAIN)
                    m.title = title
                    m.pages.clear()
                    for (i in 0 until count) {
                        val page = r.openPage(i)
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(Color.WHITE)
                        val s = min(w / page.width.toFloat(), h / page.height.toFloat())
                        val mx = Matrix().apply {
                            setScale(s, s)
                            postTranslate((w - page.width * s) / 2f, (h - page.height * s) / 2f)
                        }
                        page.render(bmp, null, mx, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        page.close()
                        val p = PageMeta(store.newPageId(), Paper.PLAIN, true, 1f)
                        store.saveUnder(m.id, p.id, bmp)
                        bmp.recycle()
                        m.pages.add(p)
                    }
                    store.writeMeta(m)
                    store.writeThumb(m)
                    runOnUiThread {
                        openNotebook(m, 0)
                        toast("PDF importeret: $count sider")
                    }
                } finally {
                    r.close()
                    pfd.close()
                }
            } catch (e: Exception) {
                toast("Kunne ikke importere PDF'en")
            }
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        when (requestCode) {
            REQ_GALLERY -> {
                val deleted = data?.getStringArrayExtra("deleted")?.toSet() ?: emptySet()
                val open = data?.getStringExtra("open")
                val cur = nb?.id
                if (cur != null && cur in deleted) drawing.dirty = false
                when {
                    data?.getBooleanExtra("new", false) == true -> newNotebook()
                    open != null -> io.execute {
                        val m = store.read(open)
                        runOnUiThread { if (m != null) openNotebook(m, 0) else newNotebook() }
                    }
                    cur != null && cur in deleted -> newNotebook()
                    cur != null -> io.execute {
                        // Titel kan være ændret i oversigten
                        val t = store.read(cur)?.title
                        runOnUiThread { if (t != null && nb?.id == cur) nb?.title = t }
                    }
                }
            }
            REQ_IMAGE -> data?.data?.let { if (resultCode == RESULT_OK) importImage(it) }
            REQ_REF -> data?.data?.let { uri ->
                if (resultCode == RESULT_OK) {
                    try {
                        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    } catch (_: Exception) {
                    }
                    prefs.refUri = uri.toString()
                    showReference()
                    loadReference(uri)
                    updateButtons()
                }
            }
            REQ_PAGES -> {
                val m = nb
                val pid = data?.getStringExtra("page")
                if (m != null && data?.getBooleanExtra("changed", false) == true) {
                    io.execute {
                        val fresh = store.read(m.id)
                        runOnUiThread {
                            if (fresh != null) {
                                drawing.dirty = false
                                nb = null
                                openNotebook(fresh, fresh.pages.indexOfFirst { it.id == pid }.coerceAtLeast(0))
                            }
                        }
                    }
                } else if (m != null && pid != null) {
                    val idx = m.pages.indexOfFirst { it.id == pid }
                    if (idx >= 0) goToPage(idx)
                }
            }
            REQ_PDF -> data?.data?.let { if (resultCode == RESULT_OK) importPdf(it) }
            REQ_TREE -> {
                val uri = data?.data
                if (resultCode == RESULT_OK && uri != null) {
                    contentResolver.takePersistableUriPermission(
                        uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    )
                    prefs.autoFolder = uri.toString()
                    toast("Auto-eksportmappe valgt")
                }
            }
            else -> super.onActivityResult(requestCode, resultCode, data)
        }
    }

    // =====================================================================
    // Eksport
    // =====================================================================

    private fun renderOpts() = RenderOpts(
        prefs.exportBackground, prefs.exportUnder, prefs.exportSketch, prefs.exportCrop,
        drawing.sketchOpacity, drawing.sketchBlue
    )

    private fun notebookName(): String {
        val t = nb?.title.orEmpty().trim()
        return if (t.isNotEmpty()) t.replace(Regex("[^\\p{L}\\p{N} ._-]"), "") else fileBase()
    }

    /** Aktuel side som billede; block køres på baggrundstråden. */
    private fun withPage(block: (Bitmap, String) -> Unit) {
        val bmp = drawing.renderCurrent(renderOpts()) ?: return
        val name = fileBase()
        io.execute {
            try { block(bmp, name) } catch (e: Exception) { toast("Noget gik galt: ${e.message}") }
        }
    }

    /** Hele notesbogen som PDF-fil i cache; block køres på baggrundstråden. */
    private fun withNotebookPdf(block: (File, String) -> Unit) {
        val m = nb ?: return
        savePage()
        val copy = m.copy()
        val opts = renderOpts()
        val tex = drawing.texture
        val name = notebookName()
        io.execute {
            try {
                val f = File(exportDir(true), "$name.pdf")
                f.outputStream().use { out ->
                    writePdf(out, copy.pages.map { p -> { store.renderPage(copy, p, opts, tex) } })
                }
                block(f, name)
            } catch (e: Exception) {
                toast("Noget gik galt: ${e.message}")
            }
        }
    }

    private fun quickSave() {
        savePage()
        withPage { bmp, name ->
            val ok = saveToGallery(bmp, name)
            var msg = if (ok) "Gemt i Billeder/Blyant" else "Kunne ikke gemme"
            prefs.autoFolder?.let {
                msg += if (writeToTree(Uri.parse(it), bmp, name)) " + auto-mappe" else " (auto-mappe fejlede)"
            }
            bmp.recycle()
            toast(msg)
        }
    }

    private fun showExportMenu() {
        val menu = PopupMenu(this, btnExport)
        listOf(
            "Side: gem PNG i Billeder",
            "Side: gem PNG i… (Drive, Filer)",
            "Side: del som PNG",
            "Side: send på mail",
            "Side: print",
            "Notesbog: gem PDF i… (Drive, Filer)",
            "Notesbog: del som PDF",
            "Notesbog: send PDF på mail",
            "Notesbog: print"
        ).forEachIndexed { i, s -> menu.menu.add(0, i, i, s) }
        menu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                0 -> quickSave()
                1 -> withPage { bmp, name ->
                    runOnUiThread {
                        createDocument("image/png", "$name.png") { out ->
                            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                        }
                    }
                }
                2 -> withPage { bmp, name ->
                    val f = writePng(bmp, File(exportDir(true), "$name.png"))
                    bmp.recycle()
                    runOnUiThread { shareFiles(listOf(f), "image/png") }
                }
                3 -> withPage { bmp, name ->
                    val f = writePng(bmp, File(exportDir(true), "$name.png"))
                    bmp.recycle()
                    runOnUiThread { mailFile(f, "image/png") }
                }
                4 -> withPage { bmp, name -> runOnUiThread { printBitmap(bmp, name) } }
                5 -> withNotebookPdf { f, name ->
                    runOnUiThread {
                        createDocument("application/pdf", "$name.pdf") { out ->
                            f.inputStream().use { it.copyTo(out) }
                        }
                    }
                }
                6 -> withNotebookPdf { f, _ -> runOnUiThread { shareFiles(listOf(f), "application/pdf") } }
                7 -> withNotebookPdf { f, _ -> runOnUiThread { mailFile(f, "application/pdf") } }
                8 -> withNotebookPdf { f, name -> runOnUiThread { printPdf(f, name) } }
            }
            true
        }
        menu.show()
    }

    // =====================================================================
    // Indstillinger
    // =====================================================================

    private fun showSettings() {
        val col = dialogColumn()

        col.addView(header("Pen og tryk"))
        col.addView(row(slider("Tryk-kurve", 0.4f, 2.5f, drawing.gamma, { "%.2f".format(it) }) {
            drawing.gamma = it; prefs.gamma = it
        }))
        col.addView(hint("Lavere = mørkere streg ved let tryk. Højere = du skal trykke hårdere."))
        col.addView(row(slider("Minimumstryk", 0f, 0.3f, drawing.minPressure, { "%.2f".format(it) }) {
            drawing.minPressure = it; prefs.minPressure = it
        }))
        col.addView(hint("Tryk under dette tæller som ingenting (fjerner spøgelsesstreger)."))
        col.addView(row(slider("Stabilisering", 0f, 1f, drawing.smoothing, { "${(it * 100).roundToInt()} %" }) {
            drawing.smoothing = it; prefs.smoothing = it
        }))
        col.addView(hint("Udglatter rystede streger. Høj værdi giver blødere, men lidt forsinkede linjer."))

        col.addView(header("Skravering (pennen holdt skråt)"))
        col.addView(row(slider("Styrke", 0f, 1f, drawing.tiltStrength, ::tiltLabel) {
            drawing.tiltStrength = it; prefs.tiltStrength = it
            buildOptions()
        }))
        col.addView(hint("Hvor meget stregen bliver bredere og lysere, når pennen hælder. 0 = slået fra."))
        col.addView(row(slider("Starter ved", 20f, 70f, drawing.tiltStartDeg, { "${it.roundToInt()}°" }) {
            drawing.tiltStartDeg = it; prefs.tiltStartDeg = it
        }))
        col.addView(hint(
            "Hældningen, hvor skraveringen går i gang. Hold pennen, som du normalt skriver, og se " +
                "vinklen i Pentest – sæt værdien lidt over den, så tynde linjer forbliver tynde."
        ))

        col.addView(header("Former"))
        col.addView(switch("Hold pennen stille i slutningen af en streg = ret linje/cirkel/firkant", drawing.shapesEnabled) {
            drawing.shapesEnabled = it; prefs.shapes = it
        })

        col.addView(header("Hurtigmenu"))
        col.addView(hint("Hold en finger stille på papiret i et halvt sekund for at åbne den runde menu."))
        col.addView(switch("Åbn også menuen, når pennen holdes stille i luften (1 sek.)", drawing.hoverMenuEnabled) {
            drawing.hoverMenuEnabled = it; prefs.hoverMenu = it
        })

        col.addView(header("Pennens sideknap"))
        val group = RadioGroup(this)
        listOf("Hold inde = viskelæder", "Hold inde = udtvær", "Ingen funktion").forEachIndexed { i, s ->
            group.addView(RadioButton(this).apply { id = 100 + i; text = s; textSize = 15f })
        }
        group.check(100 + drawing.sideButtonMode)
        group.setOnCheckedChangeListener { _, checkedId ->
            drawing.sideButtonMode = checkedId - 100
            prefs.sideButton = checkedId - 100
        }
        col.addView(group)
        col.addView(switch("Pentest (vis pen-data nederst)", drawing.debug) {
            drawing.debug = it; prefs.debug = it
        })

        col.addView(header("Fingre"))
        col.addView(switch("Kun pen tegner (fingre zoomer og flytter)", drawing.onlyStylus) {
            drawing.onlyStylus = it; prefs.onlyStylus = it
        })

        col.addView(header("Eksport"))
        col.addView(switch("Medtag papirmønster (linjer/tern/prikker)", prefs.exportBackground) {
            prefs.exportBackground = it
        })
        col.addView(switch("Medtag underlag (foto/PDF)", prefs.exportUnder) { prefs.exportUnder = it })
        col.addView(switch("Medtag skitselag", prefs.exportSketch) { prefs.exportSketch = it })
        col.addView(switch("Beskær tom kant", prefs.exportCrop) { prefs.exportCrop = it })

        val folderTv = hint(folderText())
        col.addView(header("Auto-eksportmappe"))
        col.addView(hint("\"Gem\" lægger også en kopi i denne mappe (fx en mappe, der synkroniseres)."))
        col.addView(folderTv)
        col.addView(row(listOf(
            toolButton("Vælg mappe") {
                try {
                    @Suppress("DEPRECATION")
                    startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_TREE)
                } catch (e: Exception) {
                    toast("Ingen mappevælger fundet")
                }
            },
            toolButton("Fjern") {
                prefs.autoFolder = null
                folderTv.text = folderText()
            }
        )))
        showDialog("Indstillinger", col)
    }

    private fun folderText(): String {
        val f = prefs.autoFolder ?: return "Ingen mappe valgt"
        return "Valgt: " + (Uri.parse(f).lastPathSegment?.substringAfter(':') ?: f)
    }
}
