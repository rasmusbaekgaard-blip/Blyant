package dk.blyant.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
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

/** Et lag på en side. tint 1 = vises blåt (skitselag). */
class LayerMeta(
    val id: Int,
    var name: String,
    var visible: Boolean = true,
    var locked: Boolean = false,
    var opacity: Float = 1f,
    var tint: Int = 0,
    /** Blandingstilstand for gennemsigtige lag: 0 normal, 1 gang, 2 lysere, 3 farve, 4 overlay, 5 skygge. */
    var blend: Int = 0
) {
    fun copy() = LayerMeta(id, name, visible, locked, opacity, tint, blend)
    val isSketch get() = tint == 1
    /** Højlyslag: gennemsigtigt, farver dækker (hvid på farvet papir). */
    val isLight get() = tint == 2

    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("visible", visible)
        .put("locked", locked).put("opacity", opacity.toDouble()).put("tint", tint).put("blend", blend)

    companion object {
        const val SKETCH = 0
        const val INK = 1

        fun defaults() = mutableListOf(
            LayerMeta(SKETCH, "Skitse", true, false, 0.6f, 1),
            LayerMeta(INK, "Streg")
        )

        fun maskName(id: Int) = "mask_$id.bin"

        fun fileName(id: Int) = when (id) {
            SKETCH -> "sketch.png"
            INK -> "ink.png"
            else -> "layer_$id.png"
        }

        fun fromJson(j: JSONObject) = LayerMeta(
            j.getInt("id"), j.optString("name", "Lag"), j.optBoolean("visible", true),
            j.optBoolean("locked", false), j.optDouble("opacity", 1.0).toFloat(), j.optInt("tint"), j.optInt("blend")
        )

        val blendNames = listOf("Normal (dækkende)", "Gang", "Lysere", "Farve", "Overlay", "Skygge")
    }
}

class PageMeta(
    val id: String,
    var paper: Int,
    var hasUnder: Boolean,
    var underAlpha: Float,
    var tone: Int = 0,
    var layers: MutableList<LayerMeta> = LayerMeta.defaults(),
    /** Papirets tand: 0 glat, 1 normal, 2 groft. */
    var grain: Int = 1
) {
    fun copy() = PageMeta(id, paper, hasUnder, underAlpha, tone, layers.map { it.copy() }.toMutableList(), grain)
}

class NotebookMeta(
    val id: String,
    var title: String,
    val width: Int,
    val height: Int,
    var updated: Long,
    val pages: MutableList<PageMeta>,
    var folder: String = "",
    var favorite: Boolean = false,
    /** 0 = første side, 1 = farve, 2 = valgt side. */
    var coverType: Int = 0,
    var coverColor: Int = 0xFF5B7DB1.toInt(),
    var coverPage: String? = null
) {
    fun copy() = NotebookMeta(
        id, title, width, height, updated, pages.map { it.copy() }.toMutableList(),
        folder, favorite, coverType, coverColor, coverPage
    )

    /** Den side, der bruges som omslag (null = farveomslag). */
    fun coverPageMeta(): PageMeta? = when (coverType) {
        1 -> null
        2 -> pages.firstOrNull { it.id == coverPage } ?: pages.firstOrNull()
        else -> pages.firstOrNull()
    }

    fun toJson(): String {
        val arr = JSONArray()
        pages.forEach { p ->
            val la = JSONArray()
            p.layers.forEach { la.put(it.toJson()) }
            arr.put(
                JSONObject().put("id", p.id).put("paper", p.paper)
                    .put("under", p.hasUnder).put("underAlpha", p.underAlpha.toDouble())
                    .put("tone", p.tone).put("layers", la).put("grain", p.grain)
            )
        }
        return JSONObject().put("w", width).put("h", height).put("title", title)
            .put("updated", updated).put("pages", arr)
            .put("folder", folder).put("favorite", favorite)
            .put("coverType", coverType).put("coverColor", coverColor).put("coverPage", coverPage ?: "")
            .toString()
    }

    companion object {
        fun fromJson(id: String, j: JSONObject): NotebookMeta {
            val arr = j.getJSONArray("pages")
            val pages = (0 until arr.length()).map {
                val p = arr.getJSONObject(it)
                val la = p.optJSONArray("layers")
                val layers = if (la == null || la.length() == 0) LayerMeta.defaults()
                else (0 until la.length()).map { k -> LayerMeta.fromJson(la.getJSONObject(k)) }.toMutableList()
                PageMeta(
                    p.getString("id"), p.optInt("paper"), p.optBoolean("under"),
                    p.optDouble("underAlpha", 0.5).toFloat(), p.optInt("tone"), layers, p.optInt("grain", 1)
                )
            }.toMutableList()
            return NotebookMeta(
                id, j.optString("title"), j.getInt("w"), j.getInt("h"), j.optLong("updated"), pages,
                j.optString("folder"), j.optBoolean("favorite"), j.optInt("coverType"),
                j.optInt("coverColor", 0xFF5B7DB1.toInt()), j.optString("coverPage").ifEmpty { null }
            )
        }
    }
}

class PageBitmaps(
    val layers: Map<Int, Bitmap>,
    val under: Bitmap?,
    val bases: Map<Int, Bitmap>? = null,
    val actions: List<Action> = emptyList(),
    val masks: Map<Int, Bitmap> = emptyMap(),
    val maskBases: Map<Int, Bitmap>? = null
) {
    fun recycle() {
        layers.values.forEach { it.recycle() }
        under?.recycle()
        bases?.values?.forEach { it.recycle() }
        masks.values.forEach { it.recycle() }
        maskBases?.values?.forEach { it.recycle() }
    }
}

/** underState: 0 = uændret, 1 = nyt underlag, 2 = underlag fjernet. */
class PageSnapshot(
    val layers: Map<Int, Bitmap>,
    val layerMetas: List<LayerMeta>,
    val under: Bitmap?,
    val underState: Int,
    val bases: Map<Int, Bitmap>?,
    val actions: List<Action>,
    val masks: Map<Int, Bitmap>,
    val maskBases: Map<Int, Bitmap>?
) {
    fun recycle() {
        layers.values.forEach { it.recycle() }
        under?.recycle()
        bases?.values?.forEach { it.recycle() }
        masks.values.forEach { it.recycle() }
        maskBases?.values?.forEach { it.recycle() }
    }
}

/** sketch = medtag skitselag (blå lag) i eksporten. */
class RenderOpts(val paper: Boolean, val under: Boolean, val sketch: Boolean, val crop: Boolean)

/**
 * Notesbøger: drawings/<id>/meta.json + thumb.png + pages/<side>/<lag>.png, under.jpg, history.bin
 */
class DrawingStore(ctx: Context) {
    companion object {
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

    private fun writePng(f: File, b: Bitmap) = writeAtomic(f) { b.compress(Bitmap.CompressFormat.PNG, 100, it) }

    fun writeMeta(m: NotebookMeta, touch: Boolean = true) {
        if (touch) m.updated = System.currentTimeMillis()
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

    fun loadPage(id: String, w: Int, h: Int, p: PageMeta, withHistory: Boolean = false): PageBitmaps {
        val pd = pageDir(id, p.id)
        val layers = LinkedHashMap<Int, Bitmap>()
        for (l in p.layers) {
            layers[l.id] = decodeMutable(File(pd, LayerMeta.fileName(l.id)))
                ?: if (l.isLight) Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) else blank(w, h)
        }
        val under = if (p.hasUnder) decodeMutable(File(pd, "under.jpg")) else null
        val masks = HashMap<Int, Bitmap>()
        for (l in p.layers) masks[l.id] = readMask(File(pd, LayerMeta.maskName(l.id)), w, h) ?: MaskIO.blank(w, h)
        if (withHistory) {
            val hf = File(pd, "history.bin")
            if (hf.exists()) {
                try {
                    val actions = hf.inputStream().use { History.read(it) }
                    val bases = HashMap<Int, Bitmap>()
                    var ok = actions.isNotEmpty()
                    for (l in p.layers) {
                        val b = BitmapFactory.decodeFile(File(pd, "base_" + LayerMeta.fileName(l.id)).path)
                        if (b == null) { ok = false; break }
                        bases[l.id] = b
                    }
                    if (ok) {
                        val maskBases = HashMap<Int, Bitmap>()
                        for (l in p.layers) {
                            maskBases[l.id] = readMask(File(pd, "base_" + LayerMeta.maskName(l.id)), w, h)
                                ?: MaskIO.blank(w, h)
                        }
                        return PageBitmaps(layers, under, bases, actions, masks, maskBases)
                    }
                    bases.values.forEach { it.recycle() }
                } catch (_: Exception) {
                }
            }
        }
        return PageBitmaps(layers, under, masks = masks)
    }

    private fun readMask(f: File, w: Int, h: Int): Bitmap? =
        if (!f.exists()) null else try { f.inputStream().use { MaskIO.read(it, w, h) } } catch (e: Exception) { null }

    private fun writeMask(f: File, b: Bitmap) = writeAtomic(f) { MaskIO.write(it, b) }

    fun savePage(m: NotebookMeta, index: Int, snap: PageSnapshot) {
        val p = m.pages.getOrNull(index) ?: return
        val pd = pageDir(m.id, p.id)
        for ((id, b) in snap.layers) writePng(File(pd, LayerMeta.fileName(id)), b)
        for ((id, b) in snap.masks) writeMask(File(pd, LayerMeta.maskName(id)), b)
        // Fjern filer for slettede lag
        val keep = snap.layerMetas.flatMap { listOf(LayerMeta.fileName(it.id), LayerMeta.maskName(it.id)) }.toSet()
        pd.listFiles()?.forEach { f ->
            val n = f.name.removePrefix("base_")
            if ((n.startsWith("layer_") || n.startsWith("mask_") || n == "sketch.png" || n == "ink.png") && n !in keep) f.delete()
        }
        when (snap.underState) {
            1 -> snap.under?.let { u ->
                writeAtomic(File(pd, "under.jpg")) { u.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            }
            2 -> File(pd, "under.jpg").delete()
        }
        if (snap.actions.isEmpty()) {
            File(pd, "history.bin").delete()
            pd.listFiles()?.filter { it.name.startsWith("base_") }?.forEach { it.delete() }
        } else {
            snap.bases?.forEach { (id, b) -> writePng(File(pd, "base_" + LayerMeta.fileName(id)), b) }
            snap.maskBases?.forEach { (id, b) -> writeMask(File(pd, "base_" + LayerMeta.maskName(id)), b) }
            writeAtomic(File(pd, "history.bin")) { History.write(it, snap.actions) }
        }
        writeMeta(m)
        // Miniaturer laves direkte fra billederne i hukommelsen (ingen genindlæsning fra disken)
        try {
            val under = snap.under ?: if (p.hasUnder) decodeMutable(File(pd, "under.jpg")) else null
            val list = snap.layerMetas.mapNotNull { l -> snap.layers[l.id]?.let { l to it } }
            val full = Paper.renderPage(m.width, m.height, list, under, p.underAlpha, p.paper, p.tone, false,
                RenderOpts(true, true, true, false))
            if (under !== snap.under) under?.recycle()
            val pt = scaled(full, 320)
            writePng(File(pd, "thumb.png"), pt)
            pt.recycle()
            if (m.coverPageMeta()?.id == p.id) {
                val ct = scaled(full, 480)
                writePng(File(dir(m.id), "thumb.png"), ct)
                ct.recycle()
            }
            full.recycle()
        } catch (e: Throwable) {
            writePageThumb(m, p)
            if (m.coverPageMeta()?.id == p.id) writeThumb(m)
        }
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
        val pb = loadPage(m.id, m.width, m.height, p)
        val list = p.layers.mapNotNull { l -> pb.layers[l.id]?.let { l to it } }
        val out = Paper.renderPage(m.width, m.height, list, pb.under, p.underAlpha, p.paper, p.tone, texture, opts)
        pb.recycle()
        return out
    }

    // ---------- Miniaturer ----------

    private fun scaled(full: Bitmap, tw: Int): Bitmap {
        val th = (full.height.toLong() * tw / full.width).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(full, tw, th, true)
    }

    private fun writePageThumb(m: NotebookMeta, p: PageMeta): Bitmap {
        val full = renderPage(m, p, RenderOpts(true, true, true, false), false)
        val t = scaled(full, 320)
        full.recycle()
        writePng(File(pageDir(m.id, p.id), "thumb.png"), t)
        return t
    }

    fun pageThumb(m: NotebookMeta, p: PageMeta): Bitmap? = try {
        BitmapFactory.decodeFile(File(pageDir(m.id, p.id), "thumb.png").path) ?: writePageThumb(m, p)
    } catch (e: Exception) {
        null
    }

    fun writeThumb(m: NotebookMeta) {
        val cp = m.coverPageMeta()
        val t: Bitmap = if (cp == null) {
            val tw = 480
            val th = (m.height.toLong() * tw / m.width).toInt().coerceAtLeast(1)
            Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888).also { b ->
                val c = Canvas(b)
                c.drawColor(m.coverColor)
                val lum = (Color.red(m.coverColor) * 3 + Color.green(m.coverColor) * 6 + Color.blue(m.coverColor)) / 10
                val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = if (lum > 150) 0xFF222222.toInt() else Color.WHITE
                    textSize = 34f
                    textAlign = Paint.Align.CENTER
                }
                c.drawText(m.title.ifBlank { "Notesbog" }.take(26), tw / 2f, th / 2f, paint)
            }
        } else {
            val full = renderPage(m, cp, RenderOpts(true, true, true, false), false)
            scaled(full, 480).also { full.recycle() }
        }
        writePng(File(dir(m.id), "thumb.png"), t)
        t.recycle()
    }

    fun thumb(id: String): Bitmap? = BitmapFactory.decodeFile(File(dir(id), "thumb.png").path)

    /** Kopierer siden ind lige efter sig selv (uden fortrydhistorik). */
    fun duplicatePage(m: NotebookMeta, index: Int): PageMeta? {
        val p = m.pages.getOrNull(index) ?: return null
        val np = p.copy().let { PageMeta(newPageId(), it.paper, it.hasUnder, it.underAlpha, it.tone, it.layers, it.grain) }
        val src = pageDir(m.id, p.id)
        val dst = pageDir(m.id, np.id).apply { mkdirs() }
        src.listFiles()?.forEach { f ->
            if (!f.name.startsWith("base_") && f.name != "history.bin" && !f.name.endsWith(".tmp")) {
                f.copyTo(File(dst, f.name), overwrite = true)
            }
        }
        m.pages.add(index + 1, np)
        writeMeta(m)
        return np
    }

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
    var color by IntPref("color", 0)
    var hardCharcoal by IntPref("hardCharcoal", 2)
    var hardColor by IntPref("hardColor", 1)
    var lastCustom by IntPref("lastCustom", 0xFF2F6CC0.toInt())
    var customColors: List<Int>
        get() = (sp.getString("customColors", "") ?: "").split(",").mapNotNull { it.toIntOrNull() }
        set(v) = sp.edit().putString("customColors", v.joinToString(",")).apply()
    var media by IntPref("media", 0)
    var pencilSize by FloatPref("pencilSize", 6f)
    var eraserSize by FloatPref("eraserSize", 36f)
    var eraserPressure by BoolPref("eraserPressure", false)
    var kneadSize by FloatPref("kneadSize", 40f)
    var kneadStrength by FloatPref("kneadStrength", 0.5f)
    var smudgeSize by FloatPref("smudgeSize", 40f)
    var smudgeStrength by FloatPref("smudgeStrength", 0.6f)
    var smudgeMedia by IntPref("smudgeMedia", -1)
    var fillTone by FloatPref("fillTone", 0.4f)
    var fillGap by IntPref("fillGap", 8)
    var blendSize by FloatPref("blendSize", 30f)
    var blendStrength by FloatPref("blendStrength", 0.6f)
    var waterSize by FloatPref("waterSize", 40f)
    var waterStrength by FloatPref("waterStrength", 0.6f)
    var burnish by BoolPref("burnish", true)
    var pipetteHold by BoolPref("pipetteHold", true)
    var onion by BoolPref("onion", false)
    var fps by IntPref("fps", 8)
    var gamma by FloatPref("gamma", 1f)
    var minPressure by FloatPref("minPressure", 0f)
    var smoothing by FloatPref("smoothing", 0.3f)
    var tiltStrength by FloatPref("tiltStrength", 0.5f)
    var tiltStartDeg by FloatPref("tiltStartDeg", 50f)
    var sideButton by IntPref("sideButton", 3)
    var onlyStylus by BoolPref("onlyStylus", true)
    var debug by BoolPref("debug", false)
    var shapes by BoolPref("shapes", true)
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
    var gallerySort by IntPref("gallerySort", 0)

    var folders: Set<String>
        get() = sp.getStringSet("folders", emptySet()) ?: emptySet()
        set(v) = sp.edit().putStringSet("folders", v).apply()

    fun getFav(i: Int): String? = sp.getString("fav$i", null)
    fun setFav(i: Int, v: String?) = sp.edit().putString("fav$i", v).apply()
}
