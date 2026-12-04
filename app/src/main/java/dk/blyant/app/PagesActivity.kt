package dk.blyant.app

import android.app.AlertDialog
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.view.DragEvent
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView

/**
 * Sideoversigt for én notesbog. Tryk = gå til side. Hold og træk = flyt side.
 * "⋯" på hver side: duplikér, ny side efter, flyt forrest/bagerst, slet.
 */
class PagesActivity : BaseExportActivity() {

    private lateinit var store: DrawingStore
    private var meta: NotebookMeta? = null
    private var currentPageId: String? = null
    private val thumbs = HashMap<String, Bitmap>()
    private lateinit var adapter: Adapter
    private lateinit var titleTv: TextView
    private var changed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = DrawingStore(this)
        val id = intent.getStringExtra("notebook") ?: run { finish(); return }
        currentPageId = intent.getStringExtra("page")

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
        bar.addView(toolButton("← Tilbage") { finish() })
        bar.addView(toolButton("+ Side til sidst") { addPage(meta?.pages?.size ?: 0) })
        bar.addView(titleTv)
        bar.addView(TextView(this).apply {
            text = "Hold og træk en side for at flytte den"
            textSize = 13f
            setTextColor(0xFF777777.toInt())
        })
        root.addView(HorizontalScrollView(this).apply {
            setBackgroundColor(0xFFF0F0F0.toInt())
            addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(56)))
        })

        adapter = Adapter()
        val grid = GridView(this).apply {
            numColumns = GridView.AUTO_FIT
            columnWidth = dp(200)
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            horizontalSpacing = dp(12)
            verticalSpacing = dp(12)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            clipToPadding = false
            this.adapter = this@PagesActivity.adapter
            setOnItemClickListener { _, _, pos, _ ->
                val p = meta?.pages?.getOrNull(pos) ?: return@setOnItemClickListener
                finishWith(p.id)
            }
            setOnItemLongClickListener { _, view, pos, _ ->
                view.startDragAndDrop(ClipData.newPlainText("side", pos.toString()), View.DragShadowBuilder(view), pos, 0)
                true
            }
        }
        root.addView(grid, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)

        io.execute {
            val m = store.read(id)
            runOnUiThread {
                if (m == null) finish() else {
                    meta = m
                    refresh()
                }
            }
        }
    }

    private fun refresh() {
        val m = meta ?: return
        titleTv.text = "${m.title.ifBlank { "Notesbog" }} · ${m.pages.size} sider"
        adapter.notifyDataSetChanged()
        val copy = m.copy()
        val missing = copy.pages.filter { !thumbs.containsKey(it.id) }
        io.execute {
            for (p in missing) {
                val t = store.pageThumb(copy, p) ?: continue
                runOnUiThread {
                    thumbs[p.id] = t
                    adapter.notifyDataSetChanged()
                }
            }
        }
    }

    private fun save() {
        val m = meta ?: return
        changed = true
        val copy = m.copy()
        io.execute {
            store.writeMeta(copy)
            store.writeThumb(copy)
        }
        refresh()
    }

    private fun finishWith(pageId: String?) {
        setResult(RESULT_OK, Intent().putExtra("page", pageId).putExtra("changed", changed))
        super.finish()
    }

    override fun finish() {
        setResult(RESULT_OK, Intent().putExtra("page", currentPageId).putExtra("changed", changed))
        super.finish()
    }

    private fun move(from: Int, to: Int) {
        val m = meta ?: return
        if (from == to || from !in m.pages.indices) return
        val p = m.pages.removeAt(from)
        m.pages.add(to.coerceIn(0, m.pages.size), p)
        save()
    }

    private fun addPage(at: Int) {
        val m = meta ?: return
        val ref = m.pages.getOrNull((at - 1).coerceAtLeast(0))
        m.pages.add(at.coerceIn(0, m.pages.size), PageMeta(store.newPageId(), ref?.paper ?: 0, false, 0.5f, ref?.tone ?: 0))
        save()
    }

    private fun duplicate(index: Int) {
        val m = meta ?: return
        changed = true
        val copy = m.copy()
        io.execute {
            val np = store.duplicatePage(copy, index)
            runOnUiThread {
                if (np != null) {
                    m.pages.add(index + 1, np)
                    refresh()
                }
            }
        }
    }

    private fun delete(index: Int) {
        val m = meta ?: return
        if (m.pages.size <= 1) {
            toast("En notesbog skal have mindst én side")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Slet side ${index + 1}?")
            .setMessage("Det kan ikke fortrydes.")
            .setNegativeButton("Annullér", null)
            .setPositiveButton("Slet") { _, _ ->
                val removed = m.pages.removeAt(index)
                changed = true
                thumbs.remove(removed.id)?.recycle()
                val copy = m.copy()
                io.execute { store.deletePage(copy, removed.id) }
                refresh()
            }
            .show()
    }

    private fun showMenu(anchor: View, index: Int) {
        val m = meta ?: return
        val menu = PopupMenu(this, anchor)
        menu.menu.add(0, 0, 0, "Duplikér")
        menu.menu.add(0, 1, 1, "Ny side efter")
        menu.menu.add(0, 2, 2, "Flyt forrest")
        menu.menu.add(0, 3, 3, "Flyt bagerst")
        menu.menu.add(0, 4, 4, "Slet")
        menu.setOnMenuItemClickListener {
            when (it.itemId) {
                0 -> duplicate(index)
                1 -> addPage(index + 1)
                2 -> move(index, 0)
                3 -> move(index, m.pages.size - 1)
                4 -> delete(index)
            }
            true
        }
        menu.show()
    }

    private inner class Adapter : BaseAdapter() {
        override fun getCount() = meta?.pages?.size ?: 0
        override fun getItem(position: Int): Any = meta!!.pages[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val cell = (convertView as? LinearLayout) ?: LinearLayout(this@PagesActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(8), dp(8), dp(8), dp(8))
                addView(ImageView(context).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setBackgroundColor(Color.WHITE)
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(140)))
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                row.addView(TextView(context).apply {
                    textSize = 15f
                    setTextColor(0xFF111111.toInt())
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(TextView(context).apply {
                    text = "⋯"
                    textSize = 22f
                    gravity = Gravity.CENTER
                    setTextColor(0xFF333333.toInt())
                    isClickable = true
                }, LinearLayout.LayoutParams(dp(44), dp(36)))
                addView(row)
            }
            val p = meta!!.pages[position]
            val img = cell.getChildAt(0) as ImageView
            val row = cell.getChildAt(1) as LinearLayout
            val label = row.getChildAt(0) as TextView
            val more = row.getChildAt(1) as TextView
            img.setImageBitmap(thumbs[p.id])
            label.text = "Side ${position + 1}" + if (p.id == currentPageId) "  • her" else ""
            more.setOnClickListener { showMenu(it, position) }
            val normal = if (p.id == currentPageId) 0xFFDDEBFF.toInt() else Color.WHITE
            cell.setBackgroundColor(normal)
            cell.tag = position
            cell.setOnDragListener { v, ev ->
                when (ev.action) {
                    DragEvent.ACTION_DRAG_STARTED -> true
                    DragEvent.ACTION_DRAG_ENTERED -> { v.setBackgroundColor(0xFFFFE2B8.toInt()); true }
                    DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> { v.setBackgroundColor(normal); true }
                    DragEvent.ACTION_DROP -> {
                        val from = ev.localState as? Int ?: return@setOnDragListener false
                        move(from, v.tag as Int)
                        true
                    }
                    else -> true
                }
            }
            return cell
        }
    }
}
