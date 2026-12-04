package dk.blyant.app

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Oversigt over notesbøger med mapper, søgning, favoritter, sortering og omslag.
 * Tryk = åbn. Langt tryk = vælg flere.
 */
class GalleryActivity : BaseExportActivity() {

    private lateinit var store: DrawingStore
    private lateinit var prefs: Prefs
    private val all = ArrayList<NotebookMeta>()
    private val items = ArrayList<NotebookMeta>()
    private val selected = LinkedHashSet<String>()
    private val thumbs = HashMap<String, Bitmap>()
    private val deleted = ArrayList<String>()
    private var selecting = false
    private var currentId: String? = null
    private var folderFilter: String? = null // null = alle
    private var favOnly = false
    private var query = ""

    private lateinit var adapter: Adapter
    private lateinit var titleTv: TextView
    private lateinit var folderRow: LinearLayout
    private lateinit var btnSelect: ToolBtn
    private lateinit var btnFav: ToolBtn
    private lateinit var btnSort: ToolBtn
    private lateinit var selectionBar: LinearLayout
    private lateinit var btnRename: ToolBtn
    private lateinit var btnCover: ToolBtn
    private lateinit var selectionButtons: List<ToolBtn>

    private val dateFmt = SimpleDateFormat("d. MMM yyyy  HH:mm", Locale("da", "DK"))
    private val sortNames = listOf("Senest ændret", "Navn", "Nyeste først", "Ældste først")

    private fun btn(icon: Icon, text: String, onClick: () -> Unit) = ToolBtn(this, icon, text).apply {
        setOnClickListener { onClick() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = DrawingStore(this)
        prefs = Prefs(this)
        currentId = intent.getStringExtra("current")

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFEDEDED.toInt())
        }

        // Øverste linje
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        titleTv = TextView(this).apply {
            textSize = 18f
            setTextColor(0xFF111111.toInt())
            setPadding(dp(12), 0, dp(12), 0)
        }
        val search = EditText(this).apply {
            hint = "Søg i notesbøger"
            setSingleLine()
            textSize = 15f
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    query = s?.toString()?.trim().orEmpty()
                    applyFilter()
                }
            })
        }
        btnFav = btn(Icons.star(true), "Favoritter") {
            favOnly = !favOnly
            btnFav.selectedState = favOnly
            applyFilter()
        }
        btnSort = btn(Icons.sort(), sortNames[prefs.gallerySort]) { showSortMenu() }
        btnSelect = btn(Icons.check(), "Vælg") { setSelecting(!selecting) }

        bar.addView(btn(Icons.prev(), "Tilbage") { finish() })
        bar.addView(btn(Icons.add(), "Ny notesbog") {
            finishWith(Intent().putExtra("new", true).putExtra("folder", folderFilter ?: ""))
        })
        bar.addView(titleTv)
        bar.addView(search, LinearLayout.LayoutParams(dp(260), LinearLayout.LayoutParams.WRAP_CONTENT))
        bar.addView(btnFav)
        bar.addView(btnSort)
        bar.addView(btnSelect)
        root.addView(HorizontalScrollView(this).apply {
            setBackgroundColor(0xFFF0F0F0.toInt())
            isHorizontalScrollBarEnabled = false
            addView(bar)
        })

        // Mapper
        folderRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(4), dp(8), dp(4))
        }
        root.addView(HorizontalScrollView(this).apply {
            setBackgroundColor(0xFFF6F6F6.toInt())
            isHorizontalScrollBarEnabled = false
            addView(folderRow)
        })

        adapter = Adapter()
        val grid = GridView(this).apply {
            numColumns = GridView.AUTO_FIT
            columnWidth = dp(250)
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            horizontalSpacing = dp(12)
            verticalSpacing = dp(12)
            setPadding(dp(12), dp(12), dp(12), dp(90))
            clipToPadding = false
            this.adapter = this@GalleryActivity.adapter
            setOnItemClickListener { _, _, pos, _ ->
                val id = items[pos].id
                if (selecting) toggle(id) else finishWith(Intent().putExtra("open", id))
            }
            setOnItemLongClickListener { _, _, pos, _ ->
                if (!selecting) setSelecting(true)
                toggle(items[pos].id)
                true
            }
        }
        val frame = android.widget.FrameLayout(this)
        frame.addView(grid)

        // Svævende linje med handlinger på valgte
        btnRename = btn(Icons.pencil(), "Omdøb") { renameSelected() }
        btnCover = btn(Icons.image(), "Omslag") { coverSelected() }
        selectionButtons = listOf(
            btnRename,
            btn(Icons.book(), "Flyt til mappe") { moveSelected() },
            btnCover,
            btn(Icons.star(true), "Favorit") { favoriteSelected() },
            btn(Icons.save(), "PDF") { pdfSelected() },
            btn(Icons.share(), "Del") { shareSelected(false) },
            btn(Icons.share(), "Mail") { shareSelected(true) },
            btn(Icons.trash(), "Slet") { deleteSelected() }
        )
        selectionBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), dp(2), dp(6), dp(2))
            background = GradientDrawable().apply {
                cornerRadius = 14 * density; setColor(Color.WHITE); setStroke(dp(1), 0xFFDDDDDD.toInt())
            }
            elevation = 8 * density
            selectionButtons.forEach { addView(it) }
            visibility = View.GONE
        }
        frame.addView(selectionBar, android.widget.FrameLayout.LayoutParams(
            android.widget.FrameLayout.LayoutParams.WRAP_CONTENT, android.widget.FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ).apply { bottomMargin = dp(16) })
        root.addView(frame, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        updateBar()
        reload()
    }

    private fun finishWith(i: Intent) {
        setResult(RESULT_OK, i.putExtra("deleted", deleted.toTypedArray()))
        super.finish()
    }

    override fun finish() {
        setResult(RESULT_OK, Intent().putExtra("deleted", deleted.toTypedArray()))
        super.finish()
    }

    // ---------- Data ----------

    private fun reload() {
        io.execute {
            val list = store.list()
            runOnUiThread {
                all.clear()
                all.addAll(list)
                buildFolderRow()
                applyFilter()
                loadThumbs()
            }
        }
    }

    private fun allFolders(): List<String> =
        (all.map { it.folder }.filter { it.isNotBlank() } + prefs.folders).distinct().sortedBy { it.lowercase() }

    private fun applyFilter() {
        val q = query.lowercase()
        var list = all.filter { m ->
            (folderFilter == null || m.folder == folderFilter) &&
                (!favOnly || m.favorite) &&
                (q.isEmpty() || m.title.lowercase().contains(q) || m.folder.lowercase().contains(q))
        }
        list = when (prefs.gallerySort) {
            1 -> list.sortedBy { it.title.ifBlank { "zzz" }.lowercase() }
            2 -> list.sortedByDescending { it.id }
            3 -> list.sortedBy { it.id }
            else -> list.sortedByDescending { it.updated }
        }
        // Favoritter øverst
        list = list.sortedByDescending { it.favorite }
        items.clear()
        items.addAll(list)
        selected.retainAll(items.map { it.id }.toSet())
        adapter.notifyDataSetChanged()
        updateBar()
    }

    private fun loadThumbs(force: Collection<String> = emptyList()) {
        force.forEach { thumbs.remove(it)?.recycle() }
        val missing = all.map { it.id }.filter { !thumbs.containsKey(it) }
        io.execute {
            for (id in missing) {
                val t = store.thumb(id) ?: continue
                runOnUiThread {
                    thumbs[id] = t
                    adapter.notifyDataSetChanged()
                }
            }
        }
    }

    private fun saveMetas(metas: List<NotebookMeta>, rethumb: Boolean = false) {
        val copies = metas.map { it.copy() }
        io.execute {
            copies.forEach {
                store.writeMeta(it, touch = false)
                if (rethumb) store.writeThumb(it)
            }
            runOnUiThread {
                applyFilter()
                if (rethumb) loadThumbs(copies.map { it.id })
            }
        }
    }

    // ---------- Mapper ----------

    private fun folderChip(text: String, active: Boolean, onClick: () -> Unit, onLong: (() -> Unit)? = null) =
        TextView(this).apply {
            this.text = text
            textSize = 14f
            setTextColor(if (active) Color.WHITE else 0xFF333333.toInt())
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = 18 * density
                setColor(if (active) 0xFF2F6FB0.toInt() else Color.WHITE)
                setStroke(dp(1), 0xFFCCCCCC.toInt())
            }
            setOnClickListener { onClick() }
            onLong?.let { l -> setOnLongClickListener { l(); true } }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = dp(8) }
        }

    private fun buildFolderRow() {
        folderRow.removeAllViews()
        folderRow.addView(TextView(this).apply {
            text = "Mapper:"
            textSize = 14f
            setTextColor(0xFF666666.toInt())
            setPadding(dp(4), 0, dp(10), 0)
        })
        folderRow.addView(folderChip("Alle (${all.size})", folderFilter == null, {
            folderFilter = null; buildFolderRow(); applyFilter()
        }))
        val loose = all.count { it.folder.isBlank() }
        folderRow.addView(folderChip("Uden mappe ($loose)", folderFilter == "", {
            folderFilter = ""; buildFolderRow(); applyFilter()
        }))
        for (f in allFolders()) {
            val n = all.count { it.folder == f }
            folderRow.addView(folderChip("$f ($n)", folderFilter == f, {
                folderFilter = f; buildFolderRow(); applyFilter()
            }, { folderMenu(f) }))
        }
        folderRow.addView(folderChip("+ Ny mappe", false, { newFolder(null) }))
    }

    private fun askName(title: String, initial: String, done: (String) -> Unit) {
        val input = EditText(this).apply { setText(initial); setSingleLine() }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setView(LinearLayout(this).apply {
                setPadding(dp(24), dp(8), dp(24), 0)
                addView(input, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            })
            .setNegativeButton("Annullér", null)
            .setPositiveButton("OK") { _, _ ->
                val t = input.text.toString().trim()
                if (t.isNotEmpty()) done(t)
            }
            .show()
    }

    /** Opret mappe; hvis then != null, flyttes de valgte notesbøger dertil. */
    private fun newFolder(then: ((String) -> Unit)?) {
        askName("Ny mappe", "") { name ->
            prefs.folders = prefs.folders + name
            buildFolderRow()
            then?.invoke(name)
        }
    }

    private fun folderMenu(f: String) {
        val anchor = folderRow.getChildAt(0)
        val menu = PopupMenu(this, anchor)
        menu.menu.add(0, 0, 0, "Omdøb mappen \"$f\"")
        menu.menu.add(0, 1, 1, "Slet mappen (notesbøgerne bevares)")
        menu.setOnMenuItemClickListener {
            when (it.itemId) {
                0 -> askName("Omdøb mappe", f) { name ->
                    prefs.folders = prefs.folders - f + name
                    val changed = all.filter { m -> m.folder == f }
                    changed.forEach { m -> m.folder = name }
                    if (folderFilter == f) folderFilter = name
                    buildFolderRow()
                    saveMetas(changed)
                }
                1 -> {
                    prefs.folders = prefs.folders - f
                    val changed = all.filter { m -> m.folder == f }
                    changed.forEach { m -> m.folder = "" }
                    if (folderFilter == f) folderFilter = null
                    buildFolderRow()
                    saveMetas(changed)
                }
            }
            true
        }
        menu.show()
    }

    private fun showSortMenu() {
        val menu = PopupMenu(this, btnSort)
        sortNames.forEachIndexed { i, n -> menu.menu.add(0, i, i, (if (prefs.gallerySort == i) "✓ " else "    ") + n) }
        menu.setOnMenuItemClickListener {
            prefs.gallerySort = it.itemId
            btnSort.label = sortNames[it.itemId]
            applyFilter()
            true
        }
        menu.show()
    }

    // ---------- Valg ----------

    private fun setSelecting(on: Boolean) {
        selecting = on
        if (!on) selected.clear()
        adapter.notifyDataSetChanged()
        updateBar()
    }

    private fun toggle(id: String) {
        if (!selected.add(id)) selected.remove(id)
        adapter.notifyDataSetChanged()
        updateBar()
    }

    private fun updateBar() {
        titleTv.text = if (selecting) "${selected.size} valgt" else "Notesbøger"
        btnSelect.label = if (selecting) "Færdig" else "Vælg"
        btnSelect.selectedState = selecting
        selectionBar.visibility = if (selecting) View.VISIBLE else View.GONE
        selectionButtons.forEach {
            it.isEnabled = if (it === btnRename || it === btnCover) selected.size == 1 else selected.isNotEmpty()
        }
    }

    private fun titleOf(m: NotebookMeta) = m.title.ifBlank { "Notesbog" }

    private fun safeName(m: NotebookMeta) =
        titleOf(m).replace(Regex("[^\\p{L}\\p{N} ._-]"), "") + "_" + m.id.take(15)

    private fun selectedMetas() = items.filter { it.id in selected }

    private fun opts() = RenderOpts(prefs.exportBackground, prefs.exportUnder, prefs.exportSketch, prefs.exportCrop)

    private fun renameSelected() {
        val m = selectedMetas().singleOrNull() ?: return
        askName("Omdøb notesbog", m.title) { t ->
            m.title = t
            saveMetas(listOf(m), rethumb = m.coverType == 1)
        }
    }

    private fun moveSelected() {
        val metas = selectedMetas()
        if (metas.isEmpty()) return
        val folders = allFolders()
        val labels = listOf("Uden mappe") + folders + listOf("+ Ny mappe…")
        AlertDialog.Builder(this)
            .setTitle("Flyt ${metas.size} notesbog${if (metas.size == 1) "" else "er"} til")
            .setItems(labels.toTypedArray()) { _, which ->
                fun moveTo(f: String) {
                    metas.forEach { it.folder = f }
                    buildFolderRow()
                    saveMetas(metas)
                }
                when (which) {
                    0 -> moveTo("")
                    labels.size - 1 -> newFolder { moveTo(it) }
                    else -> moveTo(folders[which - 1])
                }
            }
            .show()
    }

    private fun favoriteSelected() {
        val metas = selectedMetas()
        if (metas.isEmpty()) return
        val makeFav = metas.any { !it.favorite }
        metas.forEach { it.favorite = makeFav }
        saveMetas(metas)
    }

    private fun coverSelected() {
        val m = selectedMetas().singleOrNull() ?: return
        AlertDialog.Builder(this)
            .setTitle("Omslag for \"${titleOf(m)}\"")
            .setItems(arrayOf("Første side", "Vælg side…", "Farve…")) { _, which ->
                when (which) {
                    0 -> { m.coverType = 0; saveMetas(listOf(m), rethumb = true) }
                    1 -> {
                        val names = m.pages.indices.map { "Side ${it + 1}" }.toTypedArray()
                        AlertDialog.Builder(this).setTitle("Vælg omslagsside")
                            .setItems(names) { _, i ->
                                m.coverType = 2
                                m.coverPage = m.pages[i].id
                                saveMetas(listOf(m), rethumb = true)
                            }.show()
                    }
                    2 -> pickCoverColor(m)
                }
            }
            .show()
    }

    private fun pickCoverColor(m: NotebookMeta) {
        val colors = intArrayOf(
            0xFF5B7DB1.toInt(), 0xFF3E7C59.toInt(), 0xFFB5523B.toInt(), 0xFFD9A441.toInt(),
            0xFF6D4C8F.toInt(), 0xFF2B2B2B.toInt(), 0xFFE8DCC2.toInt(), 0xFFC97B9E.toInt()
        )
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), dp(16), dp(16), dp(8))
        }
        lateinit var dlg: AlertDialog
        colors.forEach { c ->
            row.addView(View(this).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL; setColor(c); setStroke(dp(1), 0xFF999999.toInt())
                }
                setOnClickListener {
                    m.coverType = 1
                    m.coverColor = c
                    saveMetas(listOf(m), rethumb = true)
                    dlg.dismiss()
                }
            }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(10) })
        }
        dlg = AlertDialog.Builder(this).setTitle("Omslagsfarve").setView(row).setNegativeButton("Annullér", null).create()
        dlg.show()
    }

    private fun pdfSelected() {
        val metas = selectedMetas().map { it.copy() }
        if (metas.isEmpty()) return
        val o = opts()
        val tex = prefs.texture
        val name = if (metas.size == 1) safeName(metas[0]) else "Notesbøger_${fileBase().removePrefix("Tegning_")}"
        createDocument("application/pdf", "$name.pdf") { out ->
            writePdf(out, metas.flatMap { m -> m.pages.map { p -> { store.renderPage(m, p, o, tex) } } })
        }
    }

    private fun shareSelected(mail: Boolean) {
        val metas = selectedMetas().map { it.copy() }
        if (metas.isEmpty()) return
        val o = opts()
        val tex = prefs.texture
        toast("Forbereder PDF…")
        io.execute {
            try {
                val dir = exportDir(true)
                val files = metas.map { m ->
                    File(dir, "${safeName(m)}.pdf").also { f ->
                        f.outputStream().use { out ->
                            writePdf(out, m.pages.map { p -> { store.renderPage(m, p, o, tex) } })
                        }
                    }
                }
                runOnUiThread {
                    if (mail && files.size == 1) mailFile(files[0], "application/pdf")
                    else shareFiles(files, "application/pdf")
                }
            } catch (e: Exception) {
                toast("Noget gik galt: ${e.message}")
            }
        }
    }

    private fun deleteSelected() {
        val ids = selectedMetas().map { it.id }
        if (ids.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle("Slet ${ids.size} notesbog${if (ids.size == 1) "" else "er"}?")
            .setMessage("Alle sider slettes. Det kan ikke fortrydes.")
            .setNegativeButton("Annullér", null)
            .setPositiveButton("Slet") { _, _ ->
                deleted.addAll(ids)
                ids.forEach { thumbs.remove(it)?.recycle() }
                io.execute {
                    ids.forEach { store.delete(it) }
                    runOnUiThread {
                        selected.clear()
                        reload()
                    }
                }
            }
            .show()
    }

    // ---------- Gitter ----------

    private inner class Adapter : BaseAdapter() {
        override fun getCount() = items.size
        override fun getItem(position: Int): Any = items[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val cell = (convertView as? LinearLayout) ?: LinearLayout(this@GalleryActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(8), dp(8), dp(8), dp(8))
                addView(ImageView(context).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setBackgroundColor(Color.WHITE)
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(160)))
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                row.addView(TextView(context).apply {
                    textSize = 15f
                    setTextColor(0xFF111111.toInt())
                    setPadding(0, dp(6), 0, 0)
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(ImageView(context).apply {
                    isFocusable = false
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                }, LinearLayout.LayoutParams(dp(40), dp(40)))
                addView(row)
                addView(TextView(context).apply {
                    textSize = 13f
                    setTextColor(0xFF666666.toInt())
                })
            }
            val m = items[position]
            val img = cell.getChildAt(0) as ImageView
            val row = cell.getChildAt(1) as LinearLayout
            val title = row.getChildAt(0) as TextView
            val star = row.getChildAt(1) as ImageView
            val sub = cell.getChildAt(2) as TextView
            img.setImageBitmap(thumbs[m.id])
            val sel = m.id in selected
            val prefix = if (selecting) (if (sel) "✓  " else "○  ") else ""
            val open = if (m.id == currentId) "  • åben" else ""
            title.text = prefix + titleOf(m) + open
            star.setImageDrawable(Icons.star(m.favorite).apply {
                color = if (m.favorite) 0xFFE0A500.toInt() else 0xFFAAAAAA.toInt()
            })
            star.setOnClickListener {
                m.favorite = !m.favorite
                saveMetas(listOf(m))
            }
            val n = m.pages.size
            val folder = if (m.folder.isNotBlank()) "${m.folder}  ·  " else ""
            sub.text = "$folder$n side${if (n == 1) "" else "r"}  ·  ${dateFmt.format(Date(m.updated))}"
            cell.setBackgroundColor(if (sel) 0xFFBFD9FF.toInt() else 0xFFFFFFFF.toInt())
            return cell
        }
    }
}
