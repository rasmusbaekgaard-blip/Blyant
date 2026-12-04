package dk.blyant.app

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Oversigt over notesbøger. Tryk = åbn. Langt tryk = vælg flere. */
class GalleryActivity : BaseExportActivity() {

    private lateinit var store: DrawingStore
    private lateinit var prefs: Prefs
    private val items = ArrayList<NotebookMeta>()
    private val selected = LinkedHashSet<String>()
    private val thumbs = HashMap<String, Bitmap>()
    private val deleted = ArrayList<String>()
    private var selecting = false
    private var currentId: String? = null

    private lateinit var adapter: Adapter
    private lateinit var titleTv: TextView
    private lateinit var btnSelect: Button
    private lateinit var btnRename: Button
    private lateinit var selectionButtons: List<Button>

    private val dateFmt = SimpleDateFormat("d. MMM yyyy  HH:mm", Locale("da", "DK"))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = DrawingStore(this)
        prefs = Prefs(this)
        currentId = intent.getStringExtra("current")

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFEDEDED.toInt())
        }
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6), 0, dp(6), 0)
        }
        titleTv = TextView(this).apply {
            textSize = 18f
            setTextColor(0xFF111111.toInt())
            setPadding(dp(12), 0, dp(16), 0)
        }
        btnSelect = toolButton("Vælg") { setSelecting(!selecting) }
        btnRename = toolButton("Omdøb") { renameSelected() }
        selectionButtons = listOf(
            btnRename,
            toolButton("PDF af valgte") { pdfSelected() },
            toolButton("Del som PDF") { shareSelected(false) },
            toolButton("Mail som PDF") { shareSelected(true) },
            toolButton("Slet valgte") { deleteSelected() }
        )

        bar.addView(toolButton("← Tilbage") { finish() })
        bar.addView(toolButton("+ Ny notesbog") { finishWith(Intent().putExtra("new", true)) })
        bar.addView(titleTv)
        bar.addView(btnSelect)
        selectionButtons.forEach { bar.addView(it) }

        root.addView(HorizontalScrollView(this).apply {
            setBackgroundColor(0xFFF0F0F0.toInt())
            addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(56)))
        })

        adapter = Adapter()
        val grid = GridView(this).apply {
            numColumns = GridView.AUTO_FIT
            columnWidth = dp(250)
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            horizontalSpacing = dp(12)
            verticalSpacing = dp(12)
            setPadding(dp(12), dp(12), dp(12), dp(12))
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
        root.addView(grid, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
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

    private fun reload() {
        io.execute {
            val list = store.list()
            runOnUiThread {
                items.clear()
                items.addAll(list)
                selected.retainAll(list.map { it.id }.toSet())
                adapter.notifyDataSetChanged()
                updateBar()
                loadThumbs()
            }
        }
    }

    private fun loadThumbs() {
        val missing = items.map { it.id }.filter { !thumbs.containsKey(it) }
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
        titleTv.text = if (selecting) "${selected.size} valgt" else "Notesbøger (${items.size})"
        btnSelect.text = if (selecting) "Færdig" else "Vælg"
        selectionButtons.forEach {
            val enabled = if (it === btnRename) selected.size == 1 else selected.isNotEmpty()
            it.visibility = if (selecting) View.VISIBLE else View.GONE
            it.isEnabled = enabled
            it.alpha = if (enabled) 1f else 0.35f
        }
    }

    private fun titleOf(m: NotebookMeta) = m.title.ifBlank { "Notesbog" }

    private fun safeName(m: NotebookMeta) =
        titleOf(m).replace(Regex("[^\\p{L}\\p{N} ._-]"), "") + "_" + m.id.take(15)

    // ---------- Handlinger på valgte ----------

    private fun selectedMetas() = items.filter { it.id in selected }

    private fun opts() = RenderOpts(
        prefs.exportBackground, prefs.exportUnder, prefs.exportSketch, prefs.exportCrop,
        prefs.sketchOpacity, prefs.sketchBlue
    )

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

    private fun renameSelected() {
        val m = selectedMetas().singleOrNull() ?: return
        val input = EditText(this).apply {
            setText(m.title)
            hint = "Fx Skitser december"
            setSingleLine()
        }
        AlertDialog.Builder(this)
            .setTitle("Omdøb notesbog")
            .setView(LinearLayout(this).apply {
                setPadding(dp(24), dp(8), dp(24), 0)
                addView(input, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            })
            .setNegativeButton("Annullér", null)
            .setPositiveButton("Gem") { _, _ ->
                m.title = input.text.toString().trim()
                val copy = m.copy()
                io.execute {
                    store.writeMeta(copy)
                    runOnUiThread { reload() }
                }
            }
            .show()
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
                addView(TextView(context).apply {
                    textSize = 15f
                    setTextColor(0xFF111111.toInt())
                    setPadding(0, dp(6), 0, 0)
                })
                addView(TextView(context).apply {
                    textSize = 13f
                    setTextColor(0xFF666666.toInt())
                })
            }
            val m = items[position]
            val img = cell.getChildAt(0) as ImageView
            val title = cell.getChildAt(1) as TextView
            val sub = cell.getChildAt(2) as TextView
            img.setImageBitmap(thumbs[m.id])
            val sel = m.id in selected
            val prefix = if (selecting) (if (sel) "✓  " else "○  ") else ""
            val open = if (m.id == currentId) "  • åben nu" else ""
            title.text = prefix + titleOf(m) + open
            val n = m.pages.size
            sub.text = "$n side${if (n == 1) "" else "r"}  ·  ${dateFmt.format(Date(m.updated))}"
            cell.setBackgroundColor(if (sel) 0xFFBFD9FF.toInt() else 0xFFFFFFFF.toInt())
            return cell
        }
    }
}
