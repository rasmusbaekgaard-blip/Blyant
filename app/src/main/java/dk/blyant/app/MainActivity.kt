package dk.blyant.app

import android.app.Activity
import android.content.ClipData
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.Button
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var drawing: DrawingView
    private lateinit var btnPencil: Button
    private lateinit var btnEraser: Button
    private lateinit var btnSize: Button
    private lateinit var btnUndo: Button
    private lateinit var btnRedo: Button
    private lateinit var btnPenOnly: Button

    private val density by lazy { resources.displayMetrics.density }

    private val pencilSizes = listOf("Fin" to 1.6f, "Mellem" to 3f, "Tyk" to 5.5f)
    private val eraserSizes = listOf("Lille" to 8f, "Mellem" to 16f, "Stor" to 32f)
    private var pencilIdx = 1
    private var eraserIdx = 1

    private val autosaveFile by lazy { File(filesDir, "autosave.png") }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        hideStatusBar()

        drawing = findViewById(R.id.drawing)
        btnPencil = findViewById(R.id.btnPencil)
        btnEraser = findViewById(R.id.btnEraser)
        btnSize = findViewById(R.id.btnSize)
        btnUndo = findViewById(R.id.btnUndo)
        btnRedo = findViewById(R.id.btnRedo)
        btnPenOnly = findViewById(R.id.btnPenOnly)

        btnPencil.setOnClickListener { selectTool(DrawingView.Tool.PENCIL) }
        btnEraser.setOnClickListener { selectTool(DrawingView.Tool.ERASER) }
        btnSize.setOnClickListener { cycleSize() }
        btnUndo.setOnClickListener { drawing.undo() }
        btnRedo.setOnClickListener { drawing.redo() }
        findViewById<Button>(R.id.btnClear).setOnClickListener { drawing.clear() }
        findViewById<Button>(R.id.btnSave).setOnClickListener { saveToGallery() }
        findViewById<Button>(R.id.btnShare).setOnClickListener { share() }
        btnPenOnly.setOnClickListener {
            drawing.onlyStylus = !drawing.onlyStylus
            updateButtons()
        }

        drawing.onHistoryChanged = { updateButtons() }
        applySizes()
        selectTool(DrawingView.Tool.PENCIL)
        restoreAutosave()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideStatusBar()
    }

    override fun onStop() {
        super.onStop()
        autosave()
    }

    // ---------- Værktøjer ----------

    private fun selectTool(t: DrawingView.Tool) {
        drawing.tool = t
        updateButtons()
    }

    private fun cycleSize() {
        if (drawing.tool == DrawingView.Tool.PENCIL) {
            pencilIdx = (pencilIdx + 1) % pencilSizes.size
        } else {
            eraserIdx = (eraserIdx + 1) % eraserSizes.size
        }
        applySizes()
        updateButtons()
    }

    private fun applySizes() {
        drawing.pencilSize = pencilSizes[pencilIdx].second * density
        drawing.eraserSize = eraserSizes[eraserIdx].second * density
    }

    private fun updateButtons() {
        val sel = Color.rgb(212, 212, 212)
        btnPencil.setBackgroundColor(if (drawing.tool == DrawingView.Tool.PENCIL) sel else Color.TRANSPARENT)
        btnEraser.setBackgroundColor(if (drawing.tool == DrawingView.Tool.ERASER) sel else Color.TRANSPARENT)
        btnSize.text = if (drawing.tool == DrawingView.Tool.PENCIL)
            "Spids: ${pencilSizes[pencilIdx].first}" else "Størrelse: ${eraserSizes[eraserIdx].first}"
        btnUndo.isEnabled = drawing.canUndo
        btnUndo.alpha = if (drawing.canUndo) 1f else 0.35f
        btnRedo.isEnabled = drawing.canRedo
        btnRedo.alpha = if (drawing.canRedo) 1f else 0.35f
        btnPenOnly.text = if (drawing.onlyStylus) "Kun pen: til" else "Kun pen: fra"
    }

    // ---------- Eksport ----------

    private fun fileName() =
        "Tegning_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date()) + ".png"

    /** Gemmer som PNG i Billeder/Blyant (vises i Galleri/Google Fotos). */
    private fun saveToGallery() {
        val bmp = drawing.exportBitmap()
        val name = fileName()
        Thread {
            val ok = try {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Blyant")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("Ingen URI")
                contentResolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                contentResolver.update(uri, values, null, null)
                true
            } catch (e: Exception) {
                false
            } finally {
                bmp.recycle()
            }
            runOnUiThread {
                Toast.makeText(
                    this,
                    if (ok) "Gemt i Billeder/Blyant" else "Kunne ikke gemme",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }.start()
    }

    /** Åbner Androids del-menu (mail, Drive, AirDrop-alternativer osv.). */
    private fun share() {
        val bmp = drawing.exportBitmap()
        try {
            val dir = File(cacheDir, "exports").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val file = File(dir, fileName())
            FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri("", uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(send, "Del tegning"))
        } catch (e: Exception) {
            Toast.makeText(this, "Kunne ikke dele", Toast.LENGTH_SHORT).show()
        } finally {
            bmp.recycle()
        }
    }

    // ---------- Autogem (så tegningen overlever at app'en lukkes) ----------

    private fun autosave() {
        if (drawing.isEmpty) {
            autosaveFile.delete()
            return
        }
        val snap = drawing.snapshotLayer() ?: return
        Thread {
            try {
                val tmp = File(filesDir, "autosave.tmp")
                FileOutputStream(tmp).use { snap.compress(Bitmap.CompressFormat.PNG, 100, it) }
                tmp.renameTo(autosaveFile)
            } catch (_: Exception) {
            } finally {
                snap.recycle()
            }
        }.start()
    }

    private fun restoreAutosave() {
        if (!autosaveFile.exists()) return
        val opts = BitmapFactory.Options().apply { inMutable = false }
        BitmapFactory.decodeFile(autosaveFile.path, opts)?.let { drawing.restoreBase(it) }
    }

    private fun hideStatusBar() {
        window.insetsController?.let {
            it.hide(WindowInsets.Type.statusBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
    }
}
