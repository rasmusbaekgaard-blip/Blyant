package dk.blyant.app

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Button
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
import kotlin.math.roundToInt

class MainActivity : BaseExportActivity() {

    companion object {
        const val REQ_GALLERY = 4720
    }

    private lateinit var prefs: Prefs
    private lateinit var store: DrawingStore
    private lateinit var drawing: DrawingView
    private lateinit var optionsRow: LinearLayout
    private lateinit var btnPencil: Button
    private lateinit var btnEraser: Button
    private lateinit var btnSmudge: Button
    private lateinit var btnUndo: Button
    private lateinit var btnRedo: Button
    private lateinit var btnPaper: Button
    private lateinit var btnExport: Button

    private var currentId: String? = null

    private val selectedBg = 0xFFD2D2D2.toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        store = DrawingStore(this)
        buildUi()
        applyPrefs()
        hideStatusBar()
        drawing.doOnLayout { openInitial() }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideStatusBar()
    }

    override fun onStop() {
        super.onStop()
        saveCurrent()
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
            layoutParams = LinearLayout.LayoutParams(dp(220), LinearLayout.LayoutParams.WRAP_CONTENT)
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

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            keepScreenOn = true
        }

        // Række 1: værktøjer og handlinger
        val row1 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), 0, dp(6), 0)
        }
        btnPencil = toolButton("Blyant") { selectTool(ToolId.PENCIL) }
        btnEraser = toolButton("Viskelæder") { selectTool(ToolId.ERASER) }
        btnSmudge = toolButton("Udtvær") { selectTool(ToolId.SMUDGE) }
        btnUndo = toolButton("Fortryd") { drawing.undo() }
        btnRedo = toolButton("Gendan") { drawing.redo() }
        btnPaper = toolButton("Papir") { cyclePaper() }
        btnExport = toolButton("Eksportér…") { showExportMenu() }

        row1.addView(toolButton("Tegninger") { openGallery() })
        row1.addView(toolButton("+ Ny") { newDrawing() })
        row1.addView(separator())
        row1.addView(btnPencil); row1.addView(btnEraser); row1.addView(btnSmudge)
        row1.addView(separator())
        row1.addView(btnUndo); row1.addView(btnRedo)
        row1.addView(toolButton("Ryd") { drawing.clear() })
        row1.addView(separator())
        row1.addView(btnPaper)
        row1.addView(toolButton("Tilpas") { drawing.fitToView() })
        row1.addView(separator())
        row1.addView(toolButton("Gem") { quickSave() })
        row1.addView(btnExport)
        row1.addView(toolButton("Indstillinger") { showSettings() })

        root.addView(HorizontalScrollView(this).apply {
            setBackgroundColor(0xFFF0F0F0.toInt())
            isHorizontalScrollBarEnabled = false
            addView(row1, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(56)))
        })

        // Række 2: indstillinger for det valgte værktøj
        optionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), 0, dp(6), 0)
        }
        root.addView(HorizontalScrollView(this).apply {
            setBackgroundColor(0xFFF7F7F7.toInt())
            isHorizontalScrollBarEnabled = false
            addView(optionsRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(50)))
        })
        root.addView(View(this).apply { setBackgroundColor(0xFFD0D0D0.toInt()) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)))

        drawing = DrawingView(this, null)
        root.addView(drawing, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        drawing.onHistoryChanged = { updateButtons() }

        setContentView(root)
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
        selectTool(drawing.tool)
    }

    private fun selectTool(t: Int) {
        drawing.tool = t
        buildOptions()
        updateButtons()
    }

    private fun buildOptions() {
        optionsRow.removeAllViews()
        when (drawing.tool) {
            ToolId.PENCIL -> {
                optionsRow.addView(label("Hårdhed"))
                HARDNESSES.forEachIndexed { i, h ->
                    optionsRow.addView(toolButton(h.name) {
                        drawing.hardness = i
                        prefs.hardness = i
                        buildOptions()
                    }.apply {
                        minWidth = dp(52)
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
            text = "   To fingre: knib = zoom · tryk = fortryd · tre fingre: tryk = gendan"
            setTextColor(0xFF888888.toInt())
            textSize = 13f
        })
    }

    private fun updateButtons() {
        btnPencil.setBackgroundColor(if (drawing.tool == ToolId.PENCIL) selectedBg else Color.TRANSPARENT)
        btnEraser.setBackgroundColor(if (drawing.tool == ToolId.ERASER) selectedBg else Color.TRANSPARENT)
        btnSmudge.setBackgroundColor(if (drawing.tool == ToolId.SMUDGE) selectedBg else Color.TRANSPARENT)
        btnUndo.isEnabled = drawing.canUndo
        btnUndo.alpha = if (drawing.canUndo) 1f else 0.35f
        btnRedo.isEnabled = drawing.canRedo
        btnRedo.alpha = if (drawing.canRedo) 1f else 0.35f
        btnPaper.text = "Papir: ${Paper.names[drawing.paper]}"
    }

    private fun cyclePaper() {
        val next = (drawing.paper + 1) % Paper.names.size
        drawing.paper = next
        prefs.defaultPaper = next
        updateButtons()
    }

    private fun hideStatusBar() {
        window.insetsController?.let {
            it.hide(WindowInsets.Type.statusBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    // =====================================================================
    // Tegninger: åbn, ny, gem
    // =====================================================================

    private fun openInitial() {
        val id = prefs.currentId
        if (id != null && store.exists(id)) openDrawing(id) else newDrawing()
    }

    private fun newDrawing() {
        saveCurrent()
        val id = store.newId()
        currentId = id
        prefs.currentId = id
        val w = if (drawing.width > 0) drawing.width else resources.displayMetrics.widthPixels
        val h = if (drawing.height > 0) drawing.height else resources.displayMetrics.heightPixels
        drawing.newDocument(w, h, prefs.defaultPaper)
        updateButtons()
    }

    private fun openDrawing(id: String) {
        saveCurrent()
        io.execute {
            val r = store.load(id)
            runOnUiThread {
                if (r != null) {
                    currentId = id
                    prefs.currentId = id
                    drawing.loadDocument(r.first, r.second.paper)
                    updateButtons()
                } else {
                    newDrawing()
                }
            }
        }
    }

    private fun saveCurrent() {
        if (!drawing.dirty) return
        val id = currentId ?: return
        val snap = drawing.snapshot() ?: return
        val paper = drawing.paper
        drawing.dirty = false
        io.execute {
            try {
                store.save(id, snap, paper)
            } catch (_: Exception) {
            } finally {
                snap.recycle()
            }
        }
    }

    private fun openGallery() {
        saveCurrent()
        @Suppress("DEPRECATION")
        startActivityForResult(
            Intent(this, GalleryActivity::class.java).putExtra("current", currentId),
            REQ_GALLERY
        )
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        when (requestCode) {
            REQ_GALLERY -> {
                val deleted = data?.getStringArrayExtra("deleted")?.toSet() ?: emptySet()
                val open = data?.getStringExtra("open")
                when {
                    data?.getBooleanExtra("new", false) == true -> {
                        if (currentId in deleted) drawing.dirty = false
                        newDrawing()
                    }
                    open != null -> {
                        if (currentId in deleted) drawing.dirty = false
                        openDrawing(open)
                    }
                    currentId in deleted -> {
                        drawing.dirty = false
                        newDrawing()
                    }
                }
            }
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

    /** Laver eksportbilledet på baggrundstråd og kalder block dér. */
    private fun withExport(block: (Bitmap, String) -> Unit) {
        val snap = drawing.snapshot() ?: return
        val paper = drawing.paper
        val bg = prefs.exportBackground
        val crop = prefs.exportCrop
        val name = fileBase()
        io.execute {
            val out = Paper.render(snap, paper, bg, crop)
            snap.recycle()
            try {
                block(out, name)
            } catch (e: Exception) {
                toast("Noget gik galt: ${e.message}")
            }
        }
    }

    private fun quickSave() {
        saveCurrent()
        withExport { bmp, name ->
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
        val items = listOf(
            "Gem PNG i Billeder",
            "Gem PNG i… (Drive, Filer)",
            "Gem PDF i… (Drive, Filer)",
            "Del som PNG",
            "Del som PDF",
            "Send på mail",
            "Print"
        )
        items.forEachIndexed { i, s -> menu.menu.add(0, i, i, s) }
        menu.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                0 -> quickSave()
                1 -> withExport { bmp, name ->
                    runOnUiThread {
                        createDocument("image/png", "$name.png") { out ->
                            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                        }
                    }
                }
                2 -> withExport { bmp, name ->
                    runOnUiThread {
                        createDocument("application/pdf", "$name.pdf") { out ->
                            writePdf(out, listOf({ bmp }))
                        }
                    }
                }
                3 -> withExport { bmp, name ->
                    val f = writePng(bmp, File(exportDir(true), "$name.png"))
                    bmp.recycle()
                    runOnUiThread { shareFiles(listOf(f), "image/png") }
                }
                4 -> withExport { bmp, name ->
                    val f = File(exportDir(true), "$name.pdf")
                    f.outputStream().use { writePdf(it, listOf({ bmp })) }
                    runOnUiThread { shareFiles(listOf(f), "application/pdf") }
                }
                5 -> withExport { bmp, name ->
                    val f = writePng(bmp, File(exportDir(true), "$name.png"))
                    bmp.recycle()
                    runOnUiThread { mailFile(f, "image/png") }
                }
                6 -> withExport { bmp, name ->
                    runOnUiThread { printBitmap(bmp, name) }
                }
            }
            true
        }
        menu.show()
    }

    // =====================================================================
    // Indstillinger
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

    private fun showSettings() {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(16))
        }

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

        col.addView(header("Pennens sideknap"))
        val group = RadioGroup(this)
        listOf("Hold inde = viskelæder", "Hold inde = udtvær", "Ingen funktion").forEachIndexed { i, s ->
            group.addView(RadioButton(this).apply {
                id = 100 + i
                text = s
                textSize = 15f
            })
        }
        group.check(100 + drawing.sideButtonMode)
        group.setOnCheckedChangeListener { _, checkedId ->
            drawing.sideButtonMode = checkedId - 100
            prefs.sideButton = checkedId - 100
        }
        col.addView(group)
        col.addView(hint(
            "Virker knappen ikke? Slå \"Pentest\" til nedenfor og hold knappen inde, mens pennen svæver " +
                "eller tegner. Hvis \"knapper\" bliver ved med at vise 0x0 og der ikke kommer nogen tast, " +
                "har tablettens egne pen-indstillinger knappen – sæt den til \"Ingen\" dér."
        ))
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

        AlertDialog.Builder(this)
            .setTitle("Indstillinger")
            .setView(ScrollView(this).apply { addView(col) })
            .setPositiveButton("Luk", null)
            .show()
    }

    private fun tiltLabel(v: Float): String =
        if (v < 0.01f) "Fra" else "${(v * 100).roundToInt()} %"

    private fun folderText(): String {
        val f = prefs.autoFolder ?: return "Ingen mappe valgt"
        return "Valgt: " + (Uri.parse(f).lastPathSegment?.substringAfter(':') ?: f)
    }
}
