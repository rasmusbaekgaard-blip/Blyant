package dk.blyant.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

class PageMeta(
    val id: String,
    var paper: Int,
    var hasUnder: Boolean,
    var underAlpha: Float,
    var tone: Int = 0
)

class NotebookMeta(
    val id: String,
    var title: String,
    val width: Int,
    val height: Int,
    var updated: Long,
    val pages: MutableList<PageMeta>
) {
    fun copy() = NotebookMeta(
        id, title, width, height, updated,
        pages.map { PageMeta(it.id, it.paper, it.hasUnder, it.underAlpha, it.tone) }.toMutableList()
    )

    fun toJson(): String {
        val arr = JSONArray()
        pages.forEach {
            arr.put(
                JSONObject().put("id", it.id).put("paper", it.paper)
                    .put("under", it.hasUnder).put("underAlpha", it.underAlpha.toDouble())
                    .put("tone", it.tone)
            )
        }
        return JSONObject().put("w", width).put("h", height).put("title", title)
            .put("updated", updated).put("pages", arr).toString()
    }

    companion object {
        fun fromJson(id: String, j: JSONObject): NotebookMeta {
            val arr = j.getJSONArray("pages")
            val pages = (0 until arr.length()).map {
                val p = arr.getJSONObject(it)
                PageMeta(
                    p.getString("id"), p.optInt("paper"), p.optBoolean("under"),
                    p.optDouble("underAlpha", 0.5).toFloat(), p.optInt("tone")
                )
            }.toMutableList()
            return NotebookMeta(id, j.optString("title"), j.getInt("w"), j.getInt("h"), j.optLong("updated"), pages)
        }
    }
}

class PageBitmaps(
    val ink: Bitmap,
    val sketch: Bitmap,
    val under: Bitmap?,
    val baseInk: Bitmap? = null,
    val baseSketch: Bitmap? = null,
    val actions: List<Action> = emptyList()
) {
    fun recycle() {
        ink.recycle(); sketch.recycle(); under?.recycle(); baseInk?.recycle(); baseSketch?.recycle()
    }
}

/** underState: 0 = uændret, 1 = nyt underlag, 2 = underlag fjernet. */
class PageSnapshot(
    val ink: Bitmap,
    val sketch: Bitmap,
    val under: Bitmap?,
    val underState: Int,
    val baseInk: Bitmap?,
    val baseSketch: Bitmap?,
    val actions: List<Action>
) {
    fun recycle() {
        ink.recycle(); sketch.recycle(); under?.recycle(); baseInk?.recycle(); baseSketch?.recycle()
    }
}

class RenderOpts(
    val paper: Boolean,
    val under: Boolean,
    val sketch: Boolean,
    val crop: Boolean,
    val sketchOpacity: Float,
    val sketchBlue: Boolean
)

/**
 * Notesbøger: drawings/<id>/meta.json + thumb.png + pages/<side>/ink.png, sketch.png, under.jpg
 * Ældre enkelt-tegninger (drawing.png) flyttes automatisk ind som side 1.
 */
class DrawingStore(ctx: Context) {
    companion object {
        /** Én fælles baggrundstråd, så gem/indlæs aldrig overlapper. */
        val io: ExecutorService = Executors.newSingleThreadExecutor()
    }

    private val root = File(ctx.filesDir, "drawings").apply { mkdirs() }

    fun newId(): String = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.ROOT).format(Date())
    fun newPageId(): String = "p" + UUID.randomUUID().toString().take(8)

    private fun dir(id: String) = File(root, id)
    private fun pageDir(id: String, pid: String) = File(dir(id), "pages/$pid")

    fun create(w: Int, h: Int, paper: Int) = NotebookMeta(
        newId(), "", w, h, System.currentTimeMillis(),
        mutableListOf(PageMeta(newPageId(), paper, false, 0.5f))
    )

    fun list(): List<NotebookMeta> =
        (root.listFiles() ?: emptyArray()).mapNotNull { read(it.name) }.sortedByDescending { it.updated }

    fun read(id: String): NotebookMeta? = try {
        val j = JSONObject(File(dir(id), "meta.json").readText())
        if (!j.has("pages")) migrate(id, j) else NotebookMeta.fromJson(id, j)
    } catch (e: Exception) {
        null
    }

    private fun migrate(id: String, j: JSONObject): NotebookMeta? {
        val old = File(dir(id), "drawing.png")
        if (!old.exists()) return null
        val pid = "p1"
        val pd = pageDir(id, pid).apply { mkdirs() }
        if (!old.renameTo(File(pd, "ink.png"))) return null
        val m = NotebookMeta(
            id, "", j.getInt("w"), j.getInt("h"), j.optLong("updated"),
            mutableListOf(PageMeta(pid, j.optInt("paper"), false, 0.5f))
        )
        writeText(File(dir(id), "meta.json"), m.toJson())
        return m
    }

    private fun writeAtomic(f: File, block: (OutputStream) -> Unit) {
        f.parentFile?.mkdirs()
        val tmp = File(f.parentFile, f.name + ".tmp")
        FileOutputStream(tmp).use(block)
        if (!tmp.renameTo(f)) {
            f.delete(); tmp.renameTo(f)
        }
    }

    private fun writeText(f: File, s: String) = writeAtomic(f) { it.write(s.toByteArray()) }

    fun writeMeta(m: NotebookMeta) {
        m.updated = System.currentTimeMillis()
        writeText(File(dir(m.id), "meta.json"), m.toJson())
        if (!File(dir(m.id), "thumb.png").exists()) writeThumb(m)
    }

    private fun blank(w: Int, h: Int) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).apply {
        eraseColor(Color.WHITE)
    }

    private fun decodeMutable(f: File): Bitmap? {
        if (!f.exists()) return null
        val opts = BitmapFactory.Options().apply {
            inMutable = true
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return BitmapFactory.decodeFile(f.path, opts)
    }

    fun loadPage(id: String, w: Int, h: Int, pid: String, hasUnder: Boolean, withHistory: Boolean = false): PageBitmaps {
        val pd = pageDir(id, pid)
        val ink = decodeMutable(File(pd, "ink.png")) ?: blank(w, h)
        val sketch = decodeMutable(File(pd, "sketch.png")) ?: blank(w, h)
        val under = if (hasUnder) decodeMutable(File(pd, "under.jpg")) else null
        if (withHistory) {
            val hf = File(pd, "history.bin")
            val bi = File(pd, "base_ink.png")
            val bs = File(pd, "base_sketch.png")
            if (hf.exists() && bi.exists() && bs.exists()) {
                try {
                    val actions = hf.inputStream().use { History.read(it) }
                    val baseInk = BitmapFactory.decodeFile(bi.path)
                    val baseSketch = BitmapFactory.decodeFile(bs.path)
                    if (actions.isNotEmpty() && baseInk != null && baseSketch != null) {
                        return PageBitmaps(ink, sketch, under, baseInk, baseSketch, actions)
                    }
                    baseInk?.recycle(); baseSketch?.recycle()
                } catch (_: Exception) {
                }
            }
        }
        return PageBitmaps(ink, sketch, under)
    }

    fun savePage(m: NotebookMeta, index: Int, snap: PageSnapshot) {
        val p = m.pages.getOrNull(index) ?: return
        val pd = pageDir(m.id, p.id)
        writeAtomic(File(pd, "ink.png")) { snap.ink.compress(Bitmap.CompressFormat.PNG, 100, it) }
        writeAtomic(File(pd, "sketch.png")) { snap.sketch.compress(Bitmap.CompressFormat.PNG, 100, it) }
        when (snap.underState) {
            1 -> snap.under?.let { u ->
                writeAtomic(File(pd, "under.jpg")) { u.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            }
            2 -> File(pd, "under.jpg").delete()
        }
        // Fortrydhistorik
        if (snap.actions.isEmpty()) {
            File(pd, "history.bin").delete()
            File(pd, "base_ink.png").delete()
            File(pd, "base_sketch.png").delete()
        } else {
            snap.baseInk?.let { b -> writeAtomic(File(pd, "base_ink.png")) { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
            snap.baseSketch?.let { b -> writeAtomic(File(pd, "base_sketch.png")) { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
            writeAtomic(File(pd, "history.bin")) { History.write(it, snap.actions) }
        }
        writeMeta(m)
        writePageThumb(m, p)
        if (index == 0) writeThumb(m)
    }

    // ---------- Sideminiaturer og sideoperationer ----------

    private fun writePageThumb(m: NotebookMeta, p: PageMeta): Bitmap {
        val full = renderPage(m, p, RenderOpts(true, true, true, false, 0.6f, true), false)
        val tw = 320
        val th = (full.height.toLong() * tw / full.width).toInt().coerceAtLeast(1)
        val t = Bitmap.createScaledBitmap(full, tw, th, true)
        full.recycle()
        writeAtomic(File(pageDir(m.id, p.id), "thumb.png")) { t.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return t
    }

    fun pageThumb(m: NotebookMeta, p: PageMeta): Bitmap? = try {
        BitmapFactory.decodeFile(File(pageDir(m.id, p.id), "thumb.png").path) ?: writePageThumb(m, p)
    } catch (e: Exception) {
        null
    }

    /** Kopierer siden ind lige efter sig selv (uden fortrydhistorik). Returnerer den nye side. */
    fun duplicatePage(m: NotebookMeta, index: Int): PageMeta? {
        val p = m.pages.getOrNull(index) ?: return null
        val np = PageMeta(newPageId(), p.paper, p.hasUnder, p.underAlpha, p.tone)
        val src = pageDir(m.id, p.id)
        val dst = pageDir(m.id, np.id).apply { mkdirs() }
        listOf("ink.png", "sketch.png", "under.jpg", "thumb.png").forEach { n ->
            val f = File(src, n)
            if (f.exists()) f.copyTo(File(dst, n), overwrite = true)
        }
        m.pages.add(index + 1, np)
        writeMeta(m)
        return np
    }

    fun saveUnder(id: String, pid: String, bmp: Bitmap) {
        writeAtomic(File(pageDir(id, pid), "under.jpg")) { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
    }

    fun deletePage(m: NotebookMeta, pid: String) {
        pageDir(m.id, pid).deleteRecursively()
        writeMeta(m)
        writeThumb(m)
    }

    fun renderPage(m: NotebookMeta, p: PageMeta, opts: RenderOpts, texture: Boolean): Bitmap {
        val pb = loadPage(m.id, m.width, m.height, p.id, p.hasUnder)
        val out = Paper.renderPage(pb.ink, pb.sketch, pb.under, p.underAlpha, p.paper, p.tone, texture, opts)
        pb.recycle()
        return out
    }

    fun writeThumb(m: NotebookMeta) {
        val p = m.pages.firstOrNull() ?: return
        val full = renderPage(m, p, RenderOpts(true, true, true, false, 0.6f, true), false)
        val tw = 480
        val th = (full.height.toLong() * tw / full.width).toInt().coerceAtLeast(1)
        val t = Bitmap.createScaledBitmap(full, tw, th, true)
        full.recycle()
        writeAtomic(File(dir(m.id), "thumb.png")) { t.compress(Bitmap.CompressFormat.PNG, 100, it) }
        t.recycle()
    }

    fun thumb(id: String): Bitmap? = BitmapFactory.decodeFile(File(dir(id), "thumb.png").path)

    fun delete(id: String) {
        dir(id).deleteRecursively()
    }
}

/** Indstillinger. */
class Prefs(ctx: Context) {
    private val sp = ctx.getSharedPreferences("blyant", Context.MODE_PRIVATE)

    private inner class IntPref(val key: String, val def: Int) : ReadWriteProperty<Any?, Int> {
        override fun getValue(thisRef: Any?, property: KProperty<*>) = sp.getInt(key, def)
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Int) {
            sp.edit().putInt(key, value).apply()
        }
    }

    private inner class FloatPref(val key: String, val def: Float) : ReadWriteProperty<Any?, Float> {
        override fun getValue(thisRef: Any?, property: KProperty<*>) = sp.getFloat(key, def)
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Float) {
            sp.edit().putFloat(key, value).apply()
        }
    }

    private inner class BoolPref(val key: String, val def: Boolean) : ReadWriteProperty<Any?, Boolean> {
        override fun getValue(thisRef: Any?, property: KProperty<*>) = sp.getBoolean(key, def)
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Boolean) {
            sp.edit().putBoolean(key, value).apply()
        }
    }

    private inner class StringPref(val key: String) : ReadWriteProperty<Any?, String?> {
        override fun getValue(thisRef: Any?, property: KProperty<*>): String? = sp.getString(key, null)
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: String?) {
            sp.edit().putString(key, value).apply()
        }
    }

    var hardness by IntPref("hardness", 1)
    var pencilSize by FloatPref("pencilSize", 6f)
    var eraserSize by FloatPref("eraserSize", 36f)
    var smudgeSize by FloatPref("smudgeSize", 40f)
    var smudgeStrength by FloatPref("smudgeStrength", 0.6f)
    var gamma by FloatPref("gamma", 1f)
    var minPressure by FloatPref("minPressure", 0f)
    var smoothing by FloatPref("smoothing", 0.3f)
    var tiltStrength by FloatPref("tiltStrength", 0.5f)
    var tiltStartDeg by FloatPref("tiltStartDeg", 50f)
    var sideButton by IntPref("sideButton", 3)
    var onlyStylus by BoolPref("onlyStylus", true)
    var debug by BoolPref("debug", false)
    var shapes by BoolPref("shapes", true)
    var sketchVisible by BoolPref("sketchVisible", true)
    var sketchOpacity by FloatPref("sketchOpacity", 0.6f)
    var sketchBlue by BoolPref("sketchBlue", true)
    var exportBackground by BoolPref("exportBg", true)
    var exportUnder by BoolPref("exportUnder", true)
    var exportSketch by BoolPref("exportSketch", false)
    var exportCrop by BoolPref("exportCrop", false)
    var autoFolder by StringPref("autoFolder")
    var currentId by StringPref("currentId")
    var defaultPaper by IntPref("defaultPaper", Paper.PLAIN)
    var defaultTone by IntPref("defaultTone", 0)
    var texture by BoolPref("texture", false)
    var hoverMenu by BoolPref("hoverMenu", false)
    var refUri by StringPref("refUri")
    var refVisible by BoolPref("refVisible", false)
    var refX by IntPref("refX", -1)
    var refY by IntPref("refY", -1)
    var refW by IntPref("refW", -1)
    var refH by IntPref("refH", -1)

    fun getFav(i: Int): String? = sp.getString("fav$i", null)
    fun setFav(i: Int, v: String?) = sp.edit().putString("fav$i", v).apply()
}
