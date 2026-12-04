package dk.blyant.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

class DrawingMeta(val id: String, val width: Int, val height: Int, val paper: Int, val updated: Long)

/** Tegninger gemmes i app'ens egen mappe: drawing.png, thumb.png og meta.json pr. tegning. */
class DrawingStore(ctx: Context) {
    companion object {
        /** Én fælles baggrundstråd, så gem/indlæs aldrig overlapper. */
        val io: ExecutorService = Executors.newSingleThreadExecutor()
    }

    private val root = File(ctx.filesDir, "drawings").apply { mkdirs() }

    fun newId(): String = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.ROOT).format(Date())

    private fun dir(id: String) = File(root, id)

    fun exists(id: String) = File(dir(id), "drawing.png").exists()

    fun list(): List<DrawingMeta> =
        (root.listFiles() ?: emptyArray()).mapNotNull { readMeta(it.name) }.sortedByDescending { it.updated }

    fun readMeta(id: String): DrawingMeta? = try {
        val j = JSONObject(File(dir(id), "meta.json").readText())
        DrawingMeta(id, j.getInt("w"), j.getInt("h"), j.optInt("paper"), j.optLong("updated"))
    } catch (e: Exception) {
        null
    }

    private fun writeAtomic(f: File, block: (OutputStream) -> Unit) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        FileOutputStream(tmp).use(block)
        if (!tmp.renameTo(f)) {
            f.delete(); tmp.renameTo(f)
        }
    }

    fun save(id: String, layer: Bitmap, paper: Int) {
        val d = dir(id).apply { mkdirs() }
        writeAtomic(File(d, "drawing.png")) { layer.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val full = Paper.render(layer, paper, true, false)
        val tw = 480
        val th = (layer.height.toLong() * tw / layer.width).toInt().coerceAtLeast(1)
        val thumb = Bitmap.createScaledBitmap(full, tw, th, true)
        full.recycle()
        writeAtomic(File(d, "thumb.png")) { thumb.compress(Bitmap.CompressFormat.PNG, 100, it) }
        thumb.recycle()
        val meta = JSONObject()
            .put("w", layer.width).put("h", layer.height)
            .put("paper", paper).put("updated", System.currentTimeMillis())
        writeAtomic(File(d, "meta.json")) { it.write(meta.toString().toByteArray()) }
    }

    fun load(id: String): Pair<Bitmap, DrawingMeta>? {
        val meta = readMeta(id) ?: return null
        val opts = BitmapFactory.Options().apply {
            inMutable = true
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bmp = BitmapFactory.decodeFile(File(dir(id), "drawing.png").path, opts) ?: return null
        return bmp to meta
    }

    fun loadComposite(id: String, withBackground: Boolean, crop: Boolean): Bitmap? {
        val (bmp, meta) = load(id) ?: return null
        val out = Paper.render(bmp, meta.paper, withBackground, crop)
        bmp.recycle()
        return out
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
    var sideButton by IntPref("sideButton", 0)
    var onlyStylus by BoolPref("onlyStylus", true)
    var debug by BoolPref("debug", false)
    var exportBackground by BoolPref("exportBg", true)
    var exportCrop by BoolPref("exportCrop", false)
    var autoFolder by StringPref("autoFolder")
    var currentId by StringPref("currentId")
    var defaultPaper by IntPref("defaultPaper", Paper.PLAIN)
}
