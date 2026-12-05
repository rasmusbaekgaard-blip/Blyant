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
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.PopupWindow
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
        const val REQ_CAM_UNDER = 4725
        const val REQ_CAM_REF = 4726

        /** Grafittens farve i ikonerne pr. hårdhed (2H lys … 6B næsten sort). */
        val TIP_GRAYS = intArrayOf(
            0xFFA0A0A0.toInt(), 0xFF707070.toInt(), 0xFF4A4A4A.toInt(), 0xFF2A2A2A.toInt(), 0xFF0A0A0A.toInt()
        )
    }

    private lateinit var prefs: Prefs
    private lateinit var store: DrawingStore
    private lateinit var drawing: DrawingView
    private lateinit var frame: FrameLayout
    private lateinit var toolbars: LinearLayout
    private lateinit var showBarsButton: ToolBtn
    private lateinit var selectionBar: LinearLayout

    private lateinit var btnPrev: ToolBtn
    private lateinit var btnPage: TextView
    private lateinit var btnNext: ToolBtn
    private lateinit var btnPencil: ToolBtn
    private lateinit var btnTip: ToolBtn
    private lateinit var btnEraser: ToolBtn
    private lateinit var btnSmudge: ToolBtn
    private lateinit var btnLasso: ToolBtn
    private lateinit var btnKnead: ToolBtn
    private lateinit var btnColor: ToolBtn
    private lateinit var btnFill: ToolBtn
    private lateinit var btnBlend: ToolBtn
    private lateinit var btnWater: ToolBtn
    private lateinit var btnPipette: ToolBtn
    private lateinit var btnLayer: ToolBtn
    private lateinit var btnSketch: ToolBtn
    private lateinit var btnHelpers: ToolBtn
    private lateinit var btnPaper: ToolBtn
    private lateinit var btnRef: ToolBtn
    private lateinit var btnUndo: ToolBtn
    private lateinit var btnRedo: ToolBtn
    private lateinit var btnExport: ToolBtn
    private lateinit var btnMore: ToolBtn

    private var nb: NotebookMeta? = null
    private var pageIndex = 0
    private var loadToken = 0
    private var fullscreen = false
    private var quickMenu: RadialMenu? = null
    private var refWindow: RefWindow? = null
    private var refBitmap: Bitmap? = null
    private var panel: PopupWindow? = null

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
    // Små byggeklodser
    // =====================================================================

    private fun label(text: String) = TextView(this).apply {
        this.text = text
        setTextColor(0xFF333333.toInt())
        textSize = 15f
        setPadding(0, 0, dp(8), 0)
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
            layoutParams = LinearLayout.LayoutParams(dp(220), LinearLayout.LayoutParams.WRAP_CONTENT)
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
        return listOf(label(name).apply { minWidth = dp(110) }, sb, valueTv)
    }

    private fun btn(icon: Icon, text: String, onClick: () -> Unit) = ToolBtn(this, icon, text).apply {
        setOnClickListener { onClick() }
    }

    /** En gruppe af knapper på en afrundet hvid "ø". */
    private fun group(vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = GradientDrawable().apply {
            cornerRadius = 14 * density
            setColor(Color.WHITE)
            setStroke(dp(1), 0xFFDDDDDD.toInt())
        }
        setPadding(dp(4), dp(2), dp(4), dp(2))
        views.forEach { addView(it) }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { marginEnd = dp(8) }
    }

    private fun chipRow(vararg views: View) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        views.forEach { addView(it) }
    }

    private fun sectionTitle(text: String) = TextView(this).apply {
        this.text = text
        setTypeface(typeface, Typeface.BOLD)
        textSize = 14f
        setTextColor(0xFF555555.toInt())
        setPadding(0, dp(12), 0, dp(4))
    }

    // =====================================================================
    // Hovedlinje
    // =====================================================================

    private fun buildUi() {
        frame = FrameLayout(this).apply { keepScreenOn = true }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
        }
        toolbars = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFEEEEEE.toInt())
        }

        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }

        // Notesbog og sider
        btnPrev = btn(Icons.prev(), "Forrige") { goToPage(pageIndex - 1) }
        btnNext = btn(Icons.next(), "Næste") { goToPage(pageIndex + 1) }
        btnPage = TextView(this).apply {
            text = "1/1"
            textSize = 15f
            setTextColor(0xFF222222.toInt())
            gravity = Gravity.CENTER
            minWidth = dp(44)
            setPadding(dp(4), 0, dp(4), 0)
            setOnClickListener { showPageMenu() }
        }
        bar.addView(group(
            btn(Icons.book(), "Notesbøger") { openGallery() },
            btn(Icons.pages(), "Sider") { openPages() },
            btnPrev, btnPage, btnNext,
            btn(Icons.add(), "Ny side") { addPageAfter() }
        ))

        // Værktøjer
        btnPencil = btn(Icons.pencil(), "Blyant") {
            if (drawing.tool == ToolId.PENCIL) showTipPanel() else selectTool(ToolId.PENCIL)
        }
        btnTip = btn(Icons.tip(), "HB") {
            selectTool(ToolId.PENCIL)
            showTipPanel()
        }
        btnEraser = btn(Icons.eraser(), "Viskelæder") {
            if (drawing.tool == ToolId.ERASER) showEraserPanel() else selectTool(ToolId.ERASER)
        }
        btnSmudge = btn(Icons.smudge(), "Udtvær") {
            if (drawing.tool == ToolId.SMUDGE) showSmudgePanel() else selectTool(ToolId.SMUDGE)
        }
        btnColor = btn(Icons.colorDot(0), "Grafit") { showColorPanel() }
        btnKnead = btn(Icons.knead(), "Æltegummi") {
            if (drawing.tool == ToolId.KNEAD) showKneadPanel() else selectTool(ToolId.KNEAD)
        }
        btnBlend = btn(Icons.blender(), "Blender") {
            if (drawing.tool == ToolId.BLEND) showBlendPanel() else selectTool(ToolId.BLEND)
        }
        btnWater = btn(Icons.water(), "Vandpensel") {
            if (drawing.tool == ToolId.WATER) showWaterPanel() else selectTool(ToolId.WATER)
        }
        btnPipette = btn(Icons.pipette(), "Pipette") {
            selectTool(ToolId.PIPETTE)
            toast("Tryk på tegningen for at hente farven")
        }
        btnFill = btn(Icons.fill(), "Tone") {
            if (drawing.tool == ToolId.FILL) showFillPanel() else {
                selectTool(ToolId.FILL)
                toast("Tryk inde i et lukket område for at lægge tone")
            }
        }
        btnLasso = btn(Icons.lasso(), "Markér") {
            selectTool(ToolId.LASSO)
            if (!drawing.hasSelection) toast("Tegn en ring om det, du vil flytte")
        }
        bar.addView(group(btnPencil, btnTip, btnColor, btnEraser, btnKnead, btnSmudge, btnBlend, btnWater, btnFill, btnPipette, btnLasso))

        // Lag
        btnLayer = btn(Icons.layers(), "Lag: Rent") { toggleLayer() }
        btnLayer.setOnLongClickListener { showLayerPanel(); true }
        btnSketch = btn(Icons.eye(), "Skitse") { toggleSketchVisible() }
        bar.addView(group(btnLayer, btnSketch))

        // Hjælpere og papir
        btnHelpers = btn(Icons.helpers(), "Hjælpere") { showHelpersPanel() }
        btnPaper = btn(Icons.paper(), "Papir") { showPaperPanel() }
        btnRef = btn(Icons.image(), "Reference") { toggleReference() }
        bar.addView(group(btnHelpers, btnPaper, btnRef))

        // Fortryd
        btnUndo = btn(Icons.undo(), "Fortryd") { drawing.undo() }
        btnRedo = btn(Icons.redo(), "Gendan") { drawing.redo() }
        bar.addView(group(btnUndo, btnRedo, btn(Icons.trash(), "Ryd") { confirmClear() }))

        // Gem / del / mere
        btnExport = btn(Icons.share(), "Del") { showExportMenu() }
        btnMore = btn(Icons.more(), "Mere") { showMorePanel() }
        bar.addView(group(btn(Icons.save(), "Gem") { quickSave() }, btnExport, btnMore))

        toolbars.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(bar)
        })
        toolbars.addView(View(this).apply { setBackgroundColor(0xFFD0D0D0.toInt()) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)))

        drawing = DrawingView(this, null)
        drawing.onHistoryChanged = { updateButtons() }
        drawing.onSelectionChanged = { active ->
            selectionBar.visibility = if (active) View.VISIBLE else View.GONE
            updateButtons()
        }
        drawing.onMessage = { toast(it) }
        drawing.onColorPicked = picked@{ c ->
            if (c == 0) return@picked
            prefs.lastCustom = c
            pickColor(c)
            if (drawing.tool == ToolId.PIPETTE) selectTool(ToolId.PENCIL)
            toast("Farve hentet")
        }
        drawing.onSwapTool = { swapTool() }
        drawing.onLayersChanged = { updateButtons() }
        drawing.onQuickMenu = { x, y -> if (quickMenu != null) closeQuickMenu() else showQuickMenu(x, y) }
        col.addView(toolbars)
        col.addView(drawing, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        frame.addView(col)

        // Svævende linje til markering
        selectionBar = group(
            btn(Icons.copy(), "Kopiér") { drawing.copySelection() },
            btn(Icons.trash(), "Slet") { drawing.deleteSelection() },
            btn(Icons.check(), "Færdig") { drawing.commitSelection() }
        ).apply {
            elevation = 8 * density
            visibility = View.GONE
        }
        frame.addView(selectionBar, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ).apply { bottomMargin = dp(24) })

        showBarsButton = btn(Icons.fullscreen(), "Værktøjer") { setFullscreen(false) }.apply {
            background = GradientDrawable().apply { cornerRadius = 12 * density; setColor(0xE6FFFFFF.toInt()) }
            elevation = 6 * density
            visibility = View.GONE
        }
        frame.addView(showBarsButton, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END
        ).apply { setMargins(0, dp(12), dp(12), 0) })

        setContentView(frame)
    }

    private fun applyPrefs() {
        drawing.hardness = prefs.hardness
        drawing.color = prefs.color
        applyScaleHardness()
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
        drawing.media = prefs.media
        drawing.eraserPressure = prefs.eraserPressure
        drawing.kneadSize = prefs.kneadSize
        drawing.kneadStrength = prefs.kneadStrength
        drawing.fillTone = prefs.fillTone
        drawing.fillGap = prefs.fillGap
        drawing.blendSize = prefs.blendSize
        drawing.blendStrength = prefs.blendStrength
        drawing.waterSize = prefs.waterSize
        drawing.waterStrength = prefs.waterStrength
        drawing.burnishEnabled = prefs.burnish
        drawing.pipetteHold = prefs.pipetteHold
        drawing.smudgeMedia = prefs.smudgeMedia
        drawing.texture = prefs.texture
        drawing.hoverMenuEnabled = prefs.hoverMenu
        selectTool(drawing.tool)
    }

    private fun selectTool(t: Int) {
        drawing.tool = t
        updateButtons()
    }

    private fun updateButtons() {
        recordToolState()
        btnPencil.selectedState = drawing.tool == ToolId.PENCIL
        btnEraser.selectedState = drawing.tool == ToolId.ERASER
        btnSmudge.selectedState = drawing.tool == ToolId.SMUDGE
        btnLasso.selectedState = drawing.tool == ToolId.LASSO
        refreshTip()
        val al = drawing.activeLayer
        btnLayer.label = "Lag: " + (al?.name ?: "–").take(10)
        btnLayer.selectedState = al?.isSketch == true
        btnSketch.icon = if (drawing.sketchVisible) Icons.eye() else Icons.eyeOff()
        btnSketch.label = if (drawing.sketchVisible) "Skitse vist" else "Skitse skjult"
        btnSketch.isEnabled = drawing.hasSketchLayer
        btnKnead.selectedState = drawing.tool == ToolId.KNEAD
        btnFill.selectedState = drawing.tool == ToolId.FILL
        btnBlend.selectedState = drawing.tool == ToolId.BLEND
        btnWater.selectedState = drawing.tool == ToolId.WATER
        btnPipette.selectedState = drawing.tool == ToolId.PIPETTE
        btnHelpers.selectedState = drawing.rulerVisible || drawing.symmetry != 0 || drawing.perspective != 0 || drawing.kaleido != 0 ||
            drawing.gridDivisions != 0 || drawing.flipped
        btnPaper.label = Paper.names[drawing.paper]
        btnRef.selectedState = refWindow != null
        btnUndo.isEnabled = drawing.canUndo
        btnRedo.isEnabled = drawing.canRedo
        val n = nb?.pages?.size ?: 1
        btnPage.text = "${pageIndex + 1}/$n"
        btnPrev.isEnabled = pageIndex > 0
        btnNext.isEnabled = pageIndex < n - 1
    }

    // ---------- Hårdhedsskala pr. materiale ----------

    private fun scaleKind() = when {
        drawing.media == Media.FINELINER -> -1
        drawing.media == Media.CHARCOAL -> Palette.SCALE_CHARCOAL
        drawing.color != 0 -> Palette.SCALE_COLOR
        else -> Palette.SCALE_PENCIL
    }

    /** Hent den gemte hårdhed for det aktuelle materiale. */
    private fun applyScaleHardness() {
        drawing.hardness = when (scaleKind()) {
            Palette.SCALE_CHARCOAL -> prefs.hardCharcoal
            Palette.SCALE_COLOR -> prefs.hardColor
            else -> prefs.hardness
        }
    }

    private fun setScaleHardness(v: Int) {
        drawing.hardness = v
        when (scaleKind()) {
            Palette.SCALE_CHARCOAL -> prefs.hardCharcoal = v
            Palette.SCALE_COLOR -> prefs.hardColor = v
            else -> prefs.hardness = v
        }
    }

    private fun refreshTip() {
        val h = drawing.hardness.coerceIn(0, HARDNESSES.size - 1)
        btnTip.icon = when {
            drawing.media == Media.FINELINER -> Icons.fineliner()
            drawing.color != 0 -> Icons.tip(drawing.color)
            drawing.media == Media.STICK -> Icons.stick()
            drawing.media == Media.CHARCOAL -> Icons.charcoal()
            else -> Icons.tip(TIP_GRAYS[h])
        }
        btnColor.icon = Icons.colorDot(drawing.color)
        btnColor.label = Palette.nameOf(drawing.color)
        val grade = Palette.gradeName(scaleKind(), drawing.hardness)
        val nm = when {
            drawing.media == Media.FINELINER -> "Fineliner"
            drawing.media == Media.CHARCOAL -> if (grade == "Pilekul") "Pilekul" else "Kul $grade".lowercase().replaceFirstChar { it.uppercase() }
            drawing.color != 0 -> Palette.nameOf(drawing.color)
            else -> grade
        }
        btnTip.label = "$nm · ${drawing.pencilSize.roundToInt()}"
    }

    private fun tiltLabel(v: Float): String =
        if (v < 0.01f) "Fra" else "${(v * 100).roundToInt()} %"

    // =====================================================================
    // Paneler
    // =====================================================================

    private fun showPanel(anchor: View, title: String, build: (LinearLayout) -> Unit) {
        panel?.dismiss()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(16))
        }
        col.addView(TextView(this).apply {
            text = title
            setTypeface(typeface, Typeface.BOLD)
            textSize = 17f
            setTextColor(0xFF111111.toInt())
        })
        build(col)
        val scroll = ScrollView(this).apply { addView(col) }
        val pw = PopupWindow(scroll, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, true)
        pw.setBackgroundDrawable(GradientDrawable().apply {
            cornerRadius = 16 * density
            setColor(Color.WHITE)
            setStroke(dp(1), 0xFFDADADA.toInt())
        })
        pw.elevation = 16 * density
        pw.isOutsideTouchable = true
        pw.setOnDismissListener { if (panel === pw) panel = null }
        panel = pw
        pw.showAsDropDown(anchor, 0, dp(6))
    }

    private fun chip(icon: Icon, text: String, selected: Boolean, onClick: () -> Unit) =
        btn(icon, text, onClick).apply { selectedState = selected }

    /** "Blyantspids": hårdhed, størrelse, skravering og favoritter med levende prøve. */
    private fun showTipPanel() {
        showPanel(btnTip, "Blyantspids") { col ->
            val preview = StrokePreview(this).apply {
                hardness = drawing.hardness
                size = drawing.pencilSize
                tiltStrength = drawing.tiltStrength
                media = drawing.media
                color = drawing.color
                background = GradientDrawable().apply {
                    cornerRadius = 8 * density; setColor(Color.WHITE); setStroke(dp(1), 0xFFE0E0E0.toInt())
                }
            }
            col.addView(sectionTitle("Farve  (tryk for at vælge)"))
            val tipDots = ArrayList<ColorDot>()
            fun tipDot(c: Int): ColorDot = ColorDot(this, c).apply {
                selectedState = drawing.color == c
                setOnClickListener {
                    val kindBefore = scaleKind()
                    pickColor(c)
                    tipDots.forEach { d -> d.selectedState = d.color == c }
                    preview.color = c
                    if (scaleKind() != kindBefore) showTipPanel()
                }
            }.also { tipDots.add(it) }
            // Grafit, hvid, egen farve og gemte farver
            val quickRow = chipRow()
            val quickColors = (listOf(0, Color.WHITE, prefs.lastCustom) + prefs.customColors).distinct()
            for (c in quickColors) {
                quickRow.addView(tipDot(c), LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(4) })
            }
            quickRow.addView(RainbowDot(this).apply { setOnClickListener { showColorPanel() } },
                LinearLayout.LayoutParams(dp(40), dp(40)))
            col.addView(quickRow)
            // De 24 farveblyanter
            for (rowIdx in 0 until 3) {
                val row = chipRow()
                for (k in 0 until 8) {
                    row.addView(tipDot(Palette.colors[rowIdx * 8 + k]),
                        LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(4) })
                }
                col.addView(row)
            }
            col.addView(sectionTitle("Materiale"))
            val mChips = ArrayList<ToolBtn>()
            val mIcons = listOf(Icons.tip(TIP_GRAYS[drawing.hardness.coerceIn(0, 4)]), Icons.stick(), Icons.charcoal(), Icons.fineliner())
            Media.names.forEachIndexed { i, n ->
                mChips.add(chip(mIcons[i], n, drawing.media == i) {
                    drawing.media = i
                    prefs.media = i
                    applyScaleHardness()
                    refreshTip()
                    showTipPanel()
                })
            }
            col.addView(chipRow(*mChips.toTypedArray()))
            val kind = scaleKind()
            if (drawing.color != 0 && drawing.media != Media.FINELINER) {
                col.addView(switch("Polering: hårdt tryk lukker papirets korn", drawing.burnishEnabled) {
                    drawing.burnishEnabled = it; prefs.burnish = it
                })
            }
            if (kind >= 0) col.addView(sectionTitle(when (kind) {
                Palette.SCALE_CHARCOAL -> "Kultype  (pilekul er lyst og løst, blødt kul er mørkt)"
                Palette.SCALE_COLOR -> "Stift"
                else -> "Hårdhed"
            }))
            val chips = ArrayList<ToolBtn>()
            val row = chipRow()
            val options = if (kind >= 0) Palette.scaleOptions(kind) else emptyList()
            options.forEachIndexed { k, (hv, label) ->
                val icon = when (kind) {
                    Palette.SCALE_CHARCOAL -> Icons.charcoal()
                    Palette.SCALE_COLOR -> Icons.tip(drawing.color)
                    else -> Icons.tip(TIP_GRAYS[hv])
                }
                val nearest = options.minByOrNull { kotlin.math.abs(it.first - drawing.hardness) }?.first
                val c = chip(icon, label, nearest == hv) {
                    setScaleHardness(hv)
                    chips.forEachIndexed { j, b -> b.selectedState = j == k }
                    preview.hardness = hv
                    refreshTip()
                }
                chips.add(c)
                row.addView(c)
            }
            col.addView(row)
            col.addView(sectionTitle("Prøve (let → hårdt tryk, til sidst skråt)"))
            col.addView(preview, LinearLayout.LayoutParams(dp(420), dp(80)))
            col.addView(sectionTitle("Spids"))
            col.addView(chipRow(*slider("Størrelse", 2f, 30f, drawing.pencilSize, { "%.0f".format(it) }) {
                drawing.pencilSize = it; prefs.pencilSize = it
                preview.size = it
                refreshTip()
            }.toTypedArray()))
            col.addView(chipRow(*slider("Skravering", 0f, 1f, drawing.tiltStrength, ::tiltLabel) {
                drawing.tiltStrength = it; prefs.tiltStrength = it
                preview.tiltStrength = it
            }.toTypedArray()))
            col.addView(sectionTitle("Favoritter  (tryk = brug · hold = gem nuværende)"))
            val favRow = chipRow()
            for (i in 0 until 4) {
                val (icon, text) = favVisual(prefs.getFav(i))
                favRow.addView(btn(icon, text) { applyFav(i); panel?.dismiss() }.apply {
                    setOnLongClickListener { saveFav(i); showTipPanel(); true }
                })
            }
            col.addView(favRow)
        }
    }

    private fun showEraserPanel() {
        showPanel(btnEraser, "Viskelæder") { col ->
            col.addView(chipRow(*slider("Størrelse", 8f, 150f, drawing.eraserSize, { "%.0f".format(it) }) {
                drawing.eraserSize = it; prefs.eraserSize = it
            }.toTypedArray()))
            col.addView(switch("Trykfølsomt (let tryk visker lidt)", drawing.eraserPressure) {
                drawing.eraserPressure = it; prefs.eraserPressure = it
            })
            col.addView(hint("Æltegummiet ved siden af løfter grafitten blødt i stedet for at fjerne den."))
        }
    }

    private fun showSmudgePanel() {
        showPanel(btnSmudge, "Udtvær") { col ->
            col.addView(sectionTitle("Udtvær som"))
            val follow = "Automatisk"
            val opts = listOf(-1 to follow, Media.PENCIL to "Blyant", Media.STICK to "Grafitstift", Media.CHARCOAL to "Kul")
            val icons = listOf(Icons.smudge(), Icons.tip(TIP_GRAYS[drawing.hardness.coerceIn(0, 4)]), Icons.stick(), Icons.charcoal())
            val chips = ArrayList<ToolBtn>()
            opts.forEachIndexed { i, (v, t) ->
                chips.add(chip(icons[i], t, drawing.smudgeMedia == v) {
                    drawing.smudgeMedia = v
                    prefs.smudgeMedia = v
                    chips.forEachIndexed { k, b -> b.selectedState = k == i }
                })
            }
            col.addView(chipRow(*chips.toTypedArray()))
            col.addView(hint("Automatisk: appen husker, hvad der ligger på papiret. Blyant sidder fast og tværes kun lidt ud; kul er løst pulver, der spredes bredt og slæbes langt. Vælg et materiale for at tvinge opførslen."))
            col.addView(chipRow(*slider("Størrelse", 10f, 150f, drawing.smudgeSize, { "%.0f".format(it) }) {
                drawing.smudgeSize = it; prefs.smudgeSize = it
            }.toTypedArray()))
            col.addView(chipRow(*slider("Styrke", 0.1f, 1f, drawing.smudgeStrength, { "${(it * 100).roundToInt()} %" }) {
                drawing.smudgeStrength = it; prefs.smudgeStrength = it
            }.toTypedArray()))
        }
    }

    private fun showBlendPanel() {
        showPanel(btnBlend, "Blender") { col ->
            col.addView(hint("Den farveløse blyant: smelter farver og grafit sammen og fylder papirets korn uden at tvære ud."))
            col.addView(chipRow(*slider("Størrelse", 8f, 120f, drawing.blendSize, { "%.0f".format(it) }) {
                drawing.blendSize = it; prefs.blendSize = it
            }.toTypedArray()))
            col.addView(chipRow(*slider("Styrke", 0.05f, 1f, drawing.blendStrength, { "${(it * 100).roundToInt()} %" }) {
                drawing.blendStrength = it; prefs.blendStrength = it
            }.toTypedArray()))
        }
    }

    private fun showWaterPanel() {
        showPanel(btnWater, "Vandpensel") { col ->
            col.addView(hint("Akvarel: opløser stregerne – især farveblyant – til bløde, flydende felter."))
            col.addView(chipRow(*slider("Størrelse", 10f, 150f, drawing.waterSize, { "%.0f".format(it) }) {
                drawing.waterSize = it; prefs.waterSize = it
            }.toTypedArray()))
            col.addView(chipRow(*slider("Vand", 0.05f, 1f, drawing.waterStrength, { "${(it * 100).roundToInt()} %" }) {
                drawing.waterStrength = it; prefs.waterStrength = it
            }.toTypedArray()))
        }
    }

    // ---------- Forrige værktøj ----------

    private data class ToolState(val tool: Int, val media: Int, val color: Int, val hardness: Int)

    private var curState: ToolState? = null
    private var prevState: ToolState? = null

    private fun recordToolState() {
        val now = ToolState(drawing.tool, drawing.media, drawing.color, drawing.hardness)
        if (now != curState) {
            if (curState != null) prevState = curState
            curState = now
        }
    }

    private fun swapTool() {
        val p = prevState ?: run { toast("Intet forrige værktøj endnu"); return }
        drawing.media = p.media; prefs.media = p.media
        drawing.color = p.color; prefs.color = p.color
        setScaleHardness(p.hardness)
        selectTool(p.tool)
        toast("Skiftet til forrige værktøj")
    }

    // ---------- Kamera ----------

    @Suppress("DEPRECATION")
    private fun takePhoto(req: Int) {
        try {
            val dir = File(cacheDir, "camera").apply { mkdirs() }
            val f = File(dir, "foto.jpg")
            val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.fileprovider", f)
            val i = Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE).apply {
                putExtra(android.provider.MediaStore.EXTRA_OUTPUT, uri)
                addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivityForResult(i, req)
        } catch (e: Exception) {
            toast("Kunne ikke åbne kameraet")
        }
    }

    private fun cameraFile() = File(File(cacheDir, "camera"), "foto.jpg")

    // ---------- Flipbog ----------

    private fun loadOnion() {
        val m = nb
        if (!prefs.onion || m == null || pageIndex == 0) {
            drawing.setOnion(null)
            return
        }
        val copy = m.copy()
        val prev = copy.pages[pageIndex - 1]
        val token = loadToken
        io.execute {
            val full = try {
                store.renderPage(copy, prev, RenderOpts(false, false, false, false), false)
            } catch (e: Throwable) { null } ?: return@execute
            val half = Bitmap.createScaledBitmap(full, (full.width / 2).coerceAtLeast(1), (full.height / 2).coerceAtLeast(1), true)
            full.recycle()
            runOnUiThread { if (token == loadToken) drawing.setOnion(half) else half.recycle() }
        }
    }

    private fun playFlipbook() {
        val m = nb ?: return
        savePage()
        val copy = m.copy()
        if (copy.pages.size < 2) {
            toast("Flipbogen skal have mindst to sider")
            return
        }
        val frames = ArrayList<Bitmap>()
        val img = android.widget.ImageView(this).apply {
            setBackgroundColor(Color.WHITE)
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
        }
        val handler = android.os.Handler(mainLooper)
        var idx = 0
        var running = true
        val tick = object : Runnable {
            override fun run() {
                if (!running) return
                if (frames.isNotEmpty()) {
                    img.setImageBitmap(frames[idx % frames.size])
                    idx++
                }
                handler.postDelayed(this, (1000 / prefs.fps.coerceIn(1, 30)).toLong())
            }
        }
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(8)) }
        col.addView(img, LinearLayout.LayoutParams(dp(640), dp(420)))
        col.addView(chipRow(*slider("Billeder/sek", 1f, 24f, prefs.fps.toFloat(), { "${it.roundToInt()}" }) {
            prefs.fps = it.roundToInt()
        }.toTypedArray()))
        val dlg = AlertDialog.Builder(this)
            .setTitle("Flipbog (${copy.pages.size} sider)")
            .setView(col)
            .setPositiveButton("Luk", null)
            .create()
        dlg.setOnDismissListener {
            running = false
            handler.removeCallbacks(tick)
            frames.forEach { it.recycle() }
            frames.clear()
        }
        dlg.show()
        handler.post(tick)
        val opts = RenderOpts(true, true, false, false)
        val tex = drawing.texture
        io.execute {
            for (p in copy.pages.take(60)) {
                if (!running) break
                try {
                    val full = store.renderPage(copy, p, opts, tex)
                    val w = 1000
                    val h = (full.height.toLong() * w / full.width).toInt().coerceAtLeast(1)
                    val small = Bitmap.createScaledBitmap(full, w, h, true)
                    full.recycle()
                    runOnUiThread { if (running) frames.add(small) else small.recycle() }
                } catch (e: Throwable) {
                    break
                }
            }
        }
    }

    private fun showKneadPanel() {
        showPanel(btnKnead, "Æltegummi") { col ->
            col.addView(hint("Løfter grafitten gradvist – godt til lys og bløde overgange."))
            col.addView(chipRow(*slider("Størrelse", 8f, 150f, drawing.kneadSize, { "%.0f".format(it) }) {
                drawing.kneadSize = it; prefs.kneadSize = it
            }.toTypedArray()))
            col.addView(chipRow(*slider("Styrke", 0.05f, 1f, drawing.kneadStrength, { "${(it * 100).roundToInt()} %" }) {
                drawing.kneadStrength = it; prefs.kneadStrength = it
            }.toTypedArray()))
        }
    }

    private fun showFillPanel() {
        showPanel(btnFill, "Toneflade") { col ->
            col.addView(hint("Tryk inde i et lukket område. Tonen bruger blyantens hårdhed (${HARDNESSES[drawing.hardness.coerceIn(0, 4)].name})."))
            col.addView(chipRow(*slider("Tone", 0.05f, 1f, drawing.fillTone, { "${(it * 100).roundToInt()} %" }) {
                drawing.fillTone = it; prefs.fillTone = it
            }.toTypedArray()))
            col.addView(chipRow(*slider("Luk huller", 0f, 25f, drawing.fillGap.toFloat(), {
                if (it < 0.5f) "Fra" else "${it.roundToInt()} px"
            }) {
                drawing.fillGap = it.roundToInt(); prefs.fillGap = it.roundToInt()
            }.toTypedArray()))
            col.addView(hint("Små åbninger i stregerne op til denne bredde lukkes, så tonen ikke løber ud. Løber den stadig ud, så skru op; fylder den ikke helt ud i smalle hjørner, så skru ned."))
        }
    }

    private fun showLayerPanel() {
        showPanel(btnLayer, "Lag") { col ->
            col.addView(hint("Øverst i listen ligger øverst på papiret. Tryk på et navn for at tegne på laget."))
            // Øverste lag først i listen
            for (l in drawing.layerMetas.reversed()) {
                val active = l.id == drawing.activeLayerId
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(4), dp(2), dp(4), dp(2))
                    background = if (active) GradientDrawable().apply {
                        cornerRadius = 10 * density; setColor(0xFFD6E4F5.toInt())
                    } else null
                }
                row.addView(btn(if (l.visible) Icons.eye() else Icons.eyeOff(), if (l.visible) "Vist" else "Skjult") {
                    drawing.updateLayer(l.id) { it.visible = !it.visible }
                    showLayerPanel()
                })
                row.addView(btn(if (l.locked) Icons.lock() else Icons.unlock(), if (l.locked) "Låst" else "Åben") {
                    drawing.updateLayer(l.id) { it.locked = !it.locked }
                    showLayerPanel()
                })
                row.addView(TextView(this).apply {
                    text = l.name + (if (l.isSketch) "  (blå)" else "") +
                        (if (l.isLight) "  (${LayerMeta.blendNames[l.blend.coerceIn(0, 5)].substringBefore(" ")})" else "") +
                        "   ${(l.opacity * 100).roundToInt()} %"
                    textSize = 16f
                    setTextColor(0xFF111111.toInt())
                    if (active) setTypeface(typeface, Typeface.BOLD)
                    setPadding(dp(10), dp(10), dp(10), dp(10))
                    setOnClickListener { drawing.setActiveLayer(l.id); updateButtons(); showLayerPanel() }
                }, LinearLayout.LayoutParams(dp(220), LinearLayout.LayoutParams.WRAP_CONTENT))
                val moreBtn = btn(Icons.more(), "Mere") {}
                moreBtn.setOnClickListener { v -> showLayerMenu(v, l) }
                row.addView(moreBtn)
                col.addView(row)
            }
            col.addView(chipRow(
                btn(Icons.add(), "Nyt lag") {
                    if (drawing.addLayer() == null) toast("Højst ${DrawingView.MAX_LAYERS} lag")
                    showLayerPanel()
                },
                btn(Icons.colorDot(0xFFE2482E.toInt()), "Nyt farvelag") {
                    val l = drawing.addLayer(light = true)
                    if (l == null) toast("Højst ${DrawingView.MAX_LAYERS} lag")
                    else {
                        drawing.updateLayer(l.id) { m -> m.name = "Farvelag"; m.blend = 3 }
                        toast("Farvelag med blanding \"Farve\": mal farve oven på en blyanttegning")
                    }
                    showLayerPanel()
                }
            ))
            col.addView(sectionTitle("Underlag (foto eller PDF-side)"))
            if (drawing.hasUnderlay) {
                col.addView(chipRow(*slider("Styrke", 0.05f, 1f, drawing.underAlpha, { "${(it * 100).roundToInt()} %" }) {
                    drawing.underAlpha = it
                }.toTypedArray()))
            }
            col.addView(chipRow(
                btn(Icons.image(), "Importér foto") { panel?.dismiss(); pickImage() },
                btn(Icons.trash(), "Fjern underlag") { drawing.removeUnderlay() }
            ))
        }
    }

    private fun showLayerMenu(anchor: View, l: LayerMeta) {
        val menu = PopupMenu(this, anchor)
        menu.menu.add(0, 0, 0, "Omdøb")
        menu.menu.add(0, 1, 1, "Synlighed …")
        if (l.isLight) menu.menu.add(0, 8, 2, "Blanding …")
        else menu.menu.add(0, 2, 2, if (l.isSketch) "Vis som almindeligt lag" else "Vis som blå skitse")
        menu.menu.add(0, 3, 3, "Flyt op")
        menu.menu.add(0, 4, 4, "Flyt ned")
        menu.menu.add(0, 5, 5, "Duplikér")
        menu.menu.add(0, 6, 6, "Ryd")
        menu.menu.add(0, 7, 7, "Slet lag")
        menu.setOnMenuItemClickListener {
            when (it.itemId) {
                0 -> {
                    val input = android.widget.EditText(this).apply { setText(l.name); setSingleLine() }
                    AlertDialog.Builder(this).setTitle("Omdøb lag")
                        .setView(LinearLayout(this).apply { setPadding(dp(24), dp(8), dp(24), 0); addView(input) })
                        .setNegativeButton("Annullér", null)
                        .setPositiveButton("Gem") { _, _ ->
                            drawing.updateLayer(l.id) { m -> m.name = input.text.toString().trim().ifEmpty { m.name } }
                            updateButtons(); showLayerPanel()
                        }.show()
                }
                1 -> {
                    val col = dialogColumn()
                    col.addView(row(slider("Synlighed", 0.05f, 1f, l.opacity, { v -> "${(v * 100).roundToInt()} %" }) { v ->
                        drawing.updateLayer(l.id) { m -> m.opacity = v }
                    }))
                    showDialog("Synlighed: ${l.name}", col)
                }
                2 -> drawing.updateLayer(l.id) { m -> m.tint = if (m.isSketch) 0 else 1 }
                3 -> drawing.moveLayer(l.id, 1)
                4 -> drawing.moveLayer(l.id, -1)
                5 -> if (drawing.duplicateLayer(l.id) == null) toast("Højst ${DrawingView.MAX_LAYERS} lag")
                6 -> drawing.clearLayer(l.id)
                8 -> AlertDialog.Builder(this).setTitle("Blanding for \"${l.name}\"")
                    .setItems(LayerMeta.blendNames.toTypedArray()) { _, which ->
                        drawing.updateLayer(l.id) { m -> m.blend = which }
                        showLayerPanel()
                    }.show()
                7 -> AlertDialog.Builder(this).setTitle("Slet laget \"${l.name}\"?")
                    .setMessage("Laget og dets fortrydhistorik slettes.")
                    .setNegativeButton("Annullér", null)
                    .setPositiveButton("Slet") { _, _ ->
                        if (!drawing.deleteLayer(l.id)) toast("En side skal have mindst ét lag")
                        updateButtons(); showLayerPanel()
                    }.show()
            }
            updateButtons()
            if (it.itemId in 2..6) showLayerPanel()
            true
        }
        menu.show()
    }

    private fun showHelpersPanel() {
        showPanel(btnHelpers, "Hjælpere") { col ->
            col.addView(sectionTitle("Lineal og former"))
            lateinit var ruler: ToolBtn
            lateinit var shapes: ToolBtn
            ruler = chip(Icons.ruler(), "Lineal", drawing.rulerVisible) {
                toggleRuler(); ruler.selectedState = drawing.rulerVisible
            }
            shapes = chip(Icons.shapes(), "Former", drawing.shapesEnabled) {
                drawing.shapesEnabled = !drawing.shapesEnabled
                prefs.shapes = drawing.shapesEnabled
                shapes.selectedState = drawing.shapesEnabled
            }
            col.addView(chipRow(ruler, shapes))
            col.addView(hint("Former: hold pennen stille et øjeblik i slutningen af stregen."))

            col.addView(sectionTitle("Symmetri"))
            val symChips = ArrayList<ToolBtn>()
            listOf("Fra", "Lodret", "Vandret", "Begge").forEachIndexed { i, t ->
                symChips.add(chip(Icons.symmetry(), t, drawing.symmetry == i) {
                    drawing.symmetry = i
                    symChips.forEachIndexed { k, b -> b.selectedState = k == i }
                    updateButtons()
                })
            }
            col.addView(chipRow(*symChips.toTypedArray()))

            col.addView(sectionTitle("Perspektiv"))
            val pChips = ArrayList<ToolBtn>()
            listOf("Fra", "1 punkt", "2 punkter").forEachIndexed { i, t ->
                pChips.add(chip(Icons.perspective(), t, drawing.perspective == i) {
                    drawing.perspective = i
                    pChips.forEachIndexed { k, b -> b.selectedState = k == i }
                    updateButtons()
                })
            }
            col.addView(chipRow(*pChips.toTypedArray()))
            col.addView(hint("Flyt de orange forsvindingspunkter med en finger."))

            col.addView(sectionTitle("Proportionsgitter (kommer ikke med ved eksport)"))
            val gChips = ArrayList<ToolBtn>()
            listOf(0 to "Fra", 3 to "3 × 3", 4 to "4 × 4", 8 to "8 × 8").forEachIndexed { i, (v, t) ->
                gChips.add(chip(Icons.grid(), t, drawing.gridDivisions == v) {
                    drawing.gridDivisions = v
                    gChips.forEachIndexed { k, b -> b.selectedState = k == i }
                    updateButtons()
                })
            }
            col.addView(chipRow(*gChips.toTypedArray()))

            col.addView(sectionTitle("Visning"))
            lateinit var flip: ToolBtn
            flip = chip(Icons.flip(), "Spejlvend", drawing.flipped) {
                drawing.toggleFlip()
                flip.selectedState = drawing.flipped
                updateButtons()
            }
            col.addView(chipRow(
                flip,
                btn(Icons.fitView(), "Tilpas / ret op") { drawing.fitToView() },
                btn(Icons.fullscreen(), "Fuld skærm") { panel?.dismiss(); setFullscreen(true) }
            ))
            col.addView(hint("Drej lærredet med to fingre. Det klikker på plads ved 0°, 90°, 180° og 270°."))

            col.addView(sectionTitle("Kalejdoskop"))
            val kChips = ArrayList<ToolBtn>()
            listOf(0 to "Fra", 3 to "3", 4 to "4", 6 to "6", 8 to "8", 12 to "12").forEachIndexed { i, (v, t) ->
                kChips.add(chip(Icons.kaleido(), t, drawing.kaleido == v) {
                    drawing.kaleido = v
                    kChips.forEachIndexed { k, b -> b.selectedState = k == i }
                    updateButtons()
                })
            }
            col.addView(chipRow(*kChips.toTypedArray()))
            col.addView(hint("Spejler alt, du tegner, i det valgte antal dele omkring midten."))

            col.addView(sectionTitle("Flipbog (siderne som animation)"))
            lateinit var onionChip: ToolBtn
            onionChip = chip(Icons.layers(), "Løgskræl", prefs.onion) {
                prefs.onion = !prefs.onion
                onionChip.selectedState = prefs.onion
                loadOnion()
            }
            col.addView(chipRow(
                onionChip,
                btn(Icons.play(), "Afspil") { panel?.dismiss(); playFlipbook() }
            ))
            col.addView(hint("Løgskræl viser forrige side svagt under den, du tegner på."))
        }
    }

    private fun showPaperPanel() {
        showPanel(btnPaper, "Papir") { col ->
            col.addView(sectionTitle("Type (denne side)"))
            val swatches = ArrayList<PaperSwatch>()
            var row = chipRow()
            Paper.names.forEachIndexed { i, n ->
                if (i > 0 && i % 4 == 0) { col.addView(row); row = chipRow() }
                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(dp(4), dp(4), dp(4), dp(4))
                }
                val sw = PaperSwatch(this, i, drawing.tone).apply { selectedState = drawing.paper == i }
                swatches.add(sw)
                cell.addView(sw, LinearLayout.LayoutParams(dp(96), dp(64)))
                cell.addView(TextView(this).apply { text = n; textSize = 11f; gravity = Gravity.CENTER })
                cell.setOnClickListener {
                    drawing.paper = i
                    prefs.defaultPaper = i
                    swatches.forEachIndexed { k, s -> s.selectedState = k == i }
                    updateButtons()
                }
                row.addView(cell)
            }
            col.addView(row)

            col.addView(sectionTitle("Farve"))
            val tones = ArrayList<ToneSwatch>()
            val toneRow = chipRow()
            Paper.toneNames.forEachIndexed { i, n ->
                val cell = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(dp(6), dp(4), dp(6), dp(4))
                }
                val t = ToneSwatch(this, i).apply { selectedState = drawing.tone == i }
                tones.add(t)
                cell.addView(t, LinearLayout.LayoutParams(dp(44), dp(44)))
                cell.addView(TextView(this).apply { text = n; textSize = 11f; gravity = Gravity.CENTER })
                cell.setOnClickListener {
                    drawing.tone = i
                    prefs.defaultTone = i
                    tones.forEachIndexed { k, s -> s.selectedState = k == i }
                    showPaperPanel() // genopfrisk prøverne i den nye farve
                }
                toneRow.addView(cell)
            }
            col.addView(toneRow)
            col.addView(switch("Papirstruktur", drawing.texture) {
                drawing.texture = it; prefs.texture = it
            })

            col.addView(sectionTitle("Papirets tand (denne side)"))
            val gChips = ArrayList<ToolBtn>()
            listOf("Glat", "Normal", "Groft").forEachIndexed { i, t ->
                gChips.add(chip(Icons.paper(), t, drawing.grain == i) {
                    drawing.grain = i
                    gChips.forEachIndexed { k, b -> b.selectedState = k == i }
                })
            }
            col.addView(chipRow(*gChips.toTypedArray()))
            col.addView(hint("Glat papir giver fint korn, groft papir (fx akvarelpapir) giver tydelige huller i stregen."))
        }
    }

    private fun showMorePanel() {
        showPanel(btnMore, "Mere") { col ->
            col.addView(sectionTitle("Notesbog"))
            col.addView(chipRow(
                btn(Icons.book(), "Ny notesbog") { panel?.dismiss(); newNotebook() },
                btn(Icons.image(), "Foto som underlag") { panel?.dismiss(); pickImage() },
                btn(Icons.import(), "Importér PDF") { panel?.dismiss(); pickPdf() },
                btn(Icons.camera(), "Foto som underlag") { panel?.dismiss(); takePhoto(REQ_CAM_UNDER) }
            ))
            col.addView(sectionTitle("Visning"))
            col.addView(chipRow(
                btn(Icons.fitView(), "Tilpas") { drawing.fitToView() },
                btn(Icons.fullscreen(), "Fuld skærm") { panel?.dismiss(); setFullscreen(true) }
            ))
            col.addView(sectionTitle("App"))
            col.addView(chipRow(
                btn(Icons.settings(), "Indstillinger") { panel?.dismiss(); showSettings() }
            ))
        }
    }

    // ---------- Fri farvevalg ----------

    private var lastLayerToast = 0L

    /** Vælg farve. Lyse farver lægges på et dækkende højlyslag, så de kan ses på farvet papir. */
    private fun pickColor(c: Int, fromWheel: Boolean = false) {
        val kindBefore = scaleKind()
        drawing.color = c
        prefs.color = c
        if (scaleKind() != kindBefore) applyScaleHardness()
        if (drawing.tool != ToolId.PENCIL && drawing.tool != ToolId.FILL) selectTool(ToolId.PENCIL)
        val now = System.currentTimeMillis()
        if (PencilBrush.isLight(c)) {
            val al = drawing.activeLayer
            if (al?.isLight != true) {
                val created = drawing.ensureLightLayer()
                if (now - lastLayerToast > 3000) {
                    toast(if (created) "Lyse farver tegnes på det nye lag \"Højlys\", så de dækker papiret"
                    else "Tegner på laget \"Højlys\"")
                    lastLayerToast = now
                }
            }
        } else if (drawing.activeLayer?.isLight == true && !fromWheel) {
            drawing.layerMetas.lastOrNull { !it.isLight && !it.isSketch }?.let {
                drawing.setActiveLayer(it.id)
                if (now - lastLayerToast > 3000) { toast("Tilbage på laget \"${it.name}\""); lastLayerToast = now }
            }
        }
        refreshTip()
        updateButtons()
    }

    private fun showColorPanel() {
        showPanel(btnColor, "Farve") { col ->
            col.addView(hint("Farver blandes som farveblyanter: gul over blå bliver grøn. Lyse farver og hvid dækker i stedet – de tegnes på laget Højlys."))
            val dots = ArrayList<ColorDot>()
            fun mark(c: Int) = dots.forEach { it.selectedState = it.color == c }
            fun dot(c: Int, label: String? = null): View {
                val d = ColorDot(this, c).apply {
                    selectedState = drawing.color == c
                    setOnClickListener { pickColor(c); mark(c) }
                    contentDescription = label
                }
                dots.add(d)
                return d
            }

            // Grafit, hvid og den levende egen farve
            col.addView(sectionTitle("Hurtigt"))
            val quick = chipRow()
            quick.addView(dot(0, "Grafit"), LinearLayout.LayoutParams(dp(44), dp(44)))
            quick.addView(TextView(this).apply { text = "Grafit   "; textSize = 13f })
            quick.addView(dot(Color.WHITE, "Hvid"), LinearLayout.LayoutParams(dp(44), dp(44)))
            quick.addView(TextView(this).apply { text = "Hvid   "; textSize = 13f })
            var customDot = ColorDot(this, prefs.lastCustom)
            val customHolder = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            fun setCustomDot(c: Int) {
                customHolder.removeView(customDot)
                dots.remove(customDot)
                customDot = ColorDot(this, c).apply {
                    selectedState = drawing.color == c
                    setOnClickListener { pickColor(prefs.lastCustom); mark(prefs.lastCustom) }
                }
                dots.add(customDot)
                customHolder.addView(customDot, 0, LinearLayout.LayoutParams(dp(44), dp(44)))
            }
            customHolder.addView(TextView(this).apply { text = "Egen farve (følger hjulet)"; textSize = 13f })
            setCustomDot(prefs.lastCustom)
            quick.addView(customHolder)
            col.addView(quick)

            // 24 faste
            col.addView(sectionTitle("Farveblyanter"))
            for (rowIdx in 0 until 3) {
                val row = chipRow()
                for (k in 0 until 8) {
                    val i = rowIdx * 8 + k
                    row.addView(dot(Palette.colors[i], Palette.names[i]), LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(4) })
                }
                col.addView(row)
            }

            // Gemte farver
            col.addView(sectionTitle("Gemte farver  (hold for at fjerne)"))
            val saved = chipRow()
            for (c in prefs.customColors) {
                val d = dot(c)
                d.setOnLongClickListener {
                    prefs.customColors = prefs.customColors - c
                    showColorPanel()
                    true
                }
                saved.addView(d, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(4) })
            }
            saved.addView(btn(Icons.save(), "Gem egen farve") {
                val c = prefs.lastCustom or 0xFF000000.toInt()
                prefs.customColors = (prefs.customColors - c + c).takeLast(10)
                showColorPanel()
            })
            col.addView(saved)

            // Farvehjul
            col.addView(sectionTitle("Farvehjul"))
            val wheel = ColorWheelView(this, prefs.lastCustom) { c ->
                prefs.lastCustom = c
                setCustomDot(c)
                pickColor(c, fromWheel = true)
                mark(c)
            }
            col.addView(wheel, LinearLayout.LayoutParams(dp(300), dp(350)))
        }
    }

    // ---------- Favoritter ----------

    private fun favVisual(s: String?): Pair<Icon, String> {
        val f = s?.split(";")
        if (f == null || f.size < 4) return Icons.add() to "Tom"
        val size = f[2].toFloatOrNull()?.roundToInt() ?: 0
        return when (f[0].toIntOrNull()) {
            ToolId.ERASER -> Icons.eraser() to "Visk $size"
            ToolId.SMUDGE -> Icons.smudge() to "Udtv $size"
            else -> {
                val h = (f[1].toIntOrNull() ?: 1).coerceIn(0, HARDNESSES.size - 1)
                val med = f.getOrNull(4)?.toIntOrNull() ?: 0
                val col = f.getOrNull(5)?.toIntOrNull() ?: 0
                val ic = when {
                    col != 0 -> Icons.tip(col)
                    med == Media.STICK -> Icons.stick()
                    med == Media.CHARCOAL -> Icons.charcoal()
                    else -> Icons.tip(TIP_GRAYS[h])
                }
                val nm = when {
                    col != 0 -> Palette.nameOf(col)
                    med == Media.CHARCOAL -> "Kul"
                    else -> HARDNESSES[h].name
                }
                ic to "$nm · $size"
            }
        }
    }

    private fun saveFav(i: Int) {
        val t = if (drawing.tool == ToolId.LASSO || drawing.tool == ToolId.FILL || drawing.tool == ToolId.KNEAD) ToolId.PENCIL else drawing.tool
        val size = when (t) {
            ToolId.ERASER -> drawing.eraserSize
            ToolId.SMUDGE -> drawing.smudgeSize
            else -> drawing.pencilSize
        }
        prefs.setFav(i, "$t;${drawing.hardness};$size;${drawing.tiltStrength};${drawing.media};${drawing.color}")
        toast("Favorit ${i + 1} gemt")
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
                drawing.pencilSize = size; prefs.pencilSize = size
                f.getOrNull(3)?.toFloatOrNull()?.let { drawing.tiltStrength = it; prefs.tiltStrength = it }
                f.getOrNull(4)?.toIntOrNull()?.let { drawing.media = it; prefs.media = it }
                (f.getOrNull(5)?.toIntOrNull() ?: 0).let { drawing.color = it; prefs.color = it }
                setScaleHardness(h)
            }
        }
        selectTool(t)
    }

    // ---------- Hurtigmenu ----------

    private fun showQuickMenu(x: Float, y: Float) {
        closeQuickMenu()
        panel?.dismiss()
        val loc = IntArray(2)
        drawing.getLocationInWindow(loc)
        val floc = IntArray(2)
        frame.getLocationInWindow(floc)
        val fx = x + loc[0] - floc[0]
        val fy = y + loc[1] - floc[1]
        val h = drawing.hardness.coerceIn(0, HARDNESSES.size - 1)
        val items = listOf(
            RadialItem("Forrige", Icons.swap()) { swapTool() },
            RadialItem("Blyant", Icons.pencil()) { selectTool(ToolId.PENCIL) },
            RadialItem("Pipette", Icons.pipette()) { selectTool(ToolId.PIPETTE) },
            RadialItem("Spids", Icons.tip(TIP_GRAYS[h])) { selectTool(ToolId.PENCIL); showTipPanel() },
            RadialItem("Farve", Icons.colorDot(drawing.color)) { showColorPanel() },
            RadialItem("Viskelæder", Icons.eraser()) { selectTool(ToolId.ERASER) },
            RadialItem("Udtvær", Icons.smudge()) { selectTool(ToolId.SMUDGE) },
            RadialItem("Æltegummi", Icons.knead()) { selectTool(ToolId.KNEAD) },
            RadialItem("Tone", Icons.fill()) { selectTool(ToolId.FILL) },
            RadialItem("Markér", Icons.lasso()) { selectTool(ToolId.LASSO) },
            RadialItem("Fortryd", Icons.undo()) { drawing.undo() },
            RadialItem("Gendan", Icons.redo()) { drawing.redo() },
            RadialItem("Ryd lag", Icons.trash()) { drawing.clearLayer(); toast("Ryddet – kan fortrydes") },
            RadialItem("Skift lag", Icons.layers()) { toggleLayer() },
            RadialItem(if (drawing.sketchVisible) "Skjul skitse" else "Vis skitse",
                if (drawing.sketchVisible) Icons.eyeOff() else Icons.eye()) { toggleSketchVisible() },
            RadialItem("Favorit 1", favVisual(prefs.getFav(0)).first) { applyFav(0) }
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
            onCamera = { takePhoto(REQ_CAM_REF) },
            onCopySketch = { bmp ->
                drawing.commitSelection()
                val sk = drawing.ensureSketchLayer()
                if (sk == null) toast("Skitselaget er låst – skitsen sættes ind på det aktive lag")
                updateButtons()
                if (drawing.pasteFloating(bmp)) {
                    selectTool(ToolId.LASSO)
                    toast("Skitsen er sat ind på skitselaget: flyt, skalér eller drej den – tryk Færdig, når den sidder rigtigt")
                }
            },
            onUseAsUnderlay = { src ->
                val m = nb
                if (m != null) {
                    val copy = src.copy(Bitmap.Config.ARGB_8888, false)
                    io.execute {
                        val out = fitOnWhite(copy, m.width, m.height)
                        copy.recycle()
                        runOnUiThread {
                            drawing.setUnderlay(out)
                            drawing.underAlpha = 0.5f
                            toast("Referencen er lagt som underlag (styrke under Lag)")
                        }
                    }
                }
            },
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
        updateButtons()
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

    // ---------- Små skift ----------

    private fun confirmClear() {
        val name = drawing.activeLayer?.name ?: "laget"
        PopupMenu(this, btnRedo).apply {
            menu.add(0, 0, 0, "Ryd laget \"$name\"")
            menu.add(0, 1, 1, "Ryd alle lag")
            setOnMenuItemClickListener {
                if (it.itemId == 0) drawing.clearLayer()
                else drawing.clearAllLayers()
                toast("Ryddet – kan fortrydes")
                true
            }
            show()
        }
    }

    private fun toggleLayer() {
        val l = drawing.cycleActiveLayer() ?: return
        toast("Tegner på \"${l.name}\"")
        updateButtons()
    }

    private fun toggleSketchVisible() {
        if (!drawing.hasSketchLayer) {
            toast("Siden har intet skitselag")
            return
        }
        drawing.toggleSketchLayers()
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

    private fun newNotebook(folder: String = "") {
        savePage()
        val (w, h) = pageSize()
        val m = store.create(w, h, prefs.defaultPaper)
        m.folder = folder
        nb = m
        pageIndex = 0
        loadToken++
        prefs.currentId = m.id
        m.pages[0].tone = prefs.defaultTone
        drawing.setBlankPage(w, h, m.pages[0])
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
        val pc = p.copy()
        drawing.locked = true
        updateButtons()
        io.execute {
            val pb = store.loadPage(id, w, h, pc, withHistory = true)
            runOnUiThread {
                if (token != loadToken) {
                    pb.recycle()
                } else {
                    drawing.setPage(pb, pc)
                    loadOnion()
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
        p.grain = drawing.grain
        p.layers = snap.layerMetas.map { it.copy() }.toMutableList()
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
        val p = PageMeta(
            store.newPageId(), drawing.paper, false, 0.5f, drawing.tone,
            drawing.layerMetas.map { LayerMeta(it.id, it.name, true, false, it.opacity, it.tint) }.toMutableList()
        )
        m.pages.add(pageIndex + 1, p)
        pageIndex++
        loadToken++
        drawing.setBlankPage(m.width, m.height, p)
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

    private fun showImportMenu() {
        val menu = PopupMenu(this, btnMore)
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
                    data?.getBooleanExtra("new", false) == true -> newNotebook(data.getStringExtra("folder") ?: "")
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
            REQ_CAM_UNDER -> if (resultCode == RESULT_OK && cameraFile().exists()) importImage(Uri.fromFile(cameraFile()))
            REQ_CAM_REF -> if (resultCode == RESULT_OK && cameraFile().exists()) {
                val keep = File(filesDir, "reference.jpg")
                try {
                    cameraFile().copyTo(keep, overwrite = true)
                    prefs.refUri = Uri.fromFile(keep).toString()
                    showReference()
                    loadReference(Uri.fromFile(keep))
                    updateButtons()
                } catch (e: Exception) {
                    toast("Kunne ikke gemme fotoet")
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
        prefs.exportBackground, prefs.exportUnder, prefs.exportSketch, prefs.exportCrop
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
            refreshTip()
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

        col.addView(header("Pipette"))
        col.addView(switch("Hold pennen stille i begyndelsen af en streg = hent farve", drawing.pipetteHold) {
            drawing.pipetteHold = it; prefs.pipetteHold = it
        })
        col.addView(hint("Dobbelttryk med én finger skifter til det forrige værktøj."))

        col.addView(header("Hurtigmenu"))
        col.addView(hint("Åbnes ved at trykke på pennens sideknap (se nedenfor) eller ved at holde en finger stille på papiret i et halvt sekund."))
        col.addView(switch("Åbn også menuen, når pennen holdes stille i luften (1 sek.)", drawing.hoverMenuEnabled) {
            drawing.hoverMenuEnabled = it; prefs.hoverMenu = it
        })

        col.addView(header("Pennens sideknap"))
        val group = RadioGroup(this)
        listOf("Hold inde = viskelæder", "Hold inde = udtvær", "Ingen funktion", "Tryk = åbn hurtigmenu").forEachIndexed { i, s ->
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
