package dk.blyant.app

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Toast
import androidx.core.content.FileProvider
import androidx.print.PrintHelper
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.min

/** Fælles eksport-hjælpere for tegnevinduet og oversigten. */
open class BaseExportActivity : Activity() {

    companion object {
        const val REQ_CREATE = 4711
        const val REQ_TREE = 4712

        fun writePdf(out: OutputStream, pages: List<() -> Bitmap?>) {
            val doc = PdfDocument()
            try {
                var n = 1
                val paint = Paint(Paint.FILTER_BITMAP_FLAG)
                for (get in pages) {
                    val bmp = get() ?: continue
                    val landscape = bmp.width > bmp.height
                    val pw = if (landscape) 842 else 595 // A4 i punkter
                    val ph = if (landscape) 595 else 842
                    val page = doc.startPage(PdfDocument.PageInfo.Builder(pw, ph, n++).create())
                    val m = 24f
                    val s = min((pw - 2 * m) / bmp.width, (ph - 2 * m) / bmp.height)
                    val c = page.canvas
                    c.save()
                    c.translate((pw - bmp.width * s) / 2f, (ph - bmp.height * s) / 2f)
                    c.scale(s, s)
                    c.drawBitmap(bmp, 0f, 0f, paint)
                    c.restore()
                    doc.finishPage(page)
                    bmp.recycle()
                }
                doc.writeTo(out)
            } finally {
                doc.close()
            }
        }
    }

    protected val io get() = DrawingStore.io
    protected val density by lazy { resources.displayMetrics.density }
    private var pendingWrite: ((OutputStream) -> Unit)? = null

    protected fun dp(v: Int) = (v * density).toInt()

    protected fun toast(msg: String) = runOnUiThread {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    protected fun fileBase(): String =
        "Tegning_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(Date())

    protected fun toolButton(text: String, onClick: () -> Unit): Button =
        Button(this, null, 0, R.style.ToolButton).apply {
            this.text = text
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(44)
            ).apply { marginEnd = dp(2) }
        }

    // ---------- "Gem som…" (Drive, Filer, USB osv. via Androids filvælger) ----------

    protected fun createDocument(mime: String, name: String, writer: (OutputStream) -> Unit) {
        pendingWrite = writer
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mime
            putExtra(Intent.EXTRA_TITLE, name)
        }
        try {
            startActivityForResult(i, REQ_CREATE)
        } catch (e: ActivityNotFoundException) {
            toast("Ingen filvælger fundet")
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == REQ_CREATE) {
            val w = pendingWrite
            pendingWrite = null
            val uri = data?.data
            if (resultCode == RESULT_OK && uri != null && w != null) {
                io.execute {
                    val ok = try {
                        contentResolver.openOutputStream(uri)?.use { w(it) } != null
                    } catch (e: Exception) {
                        false
                    }
                    toast(if (ok) "Gemt" else "Kunne ikke gemme")
                }
            }
            return
        }
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
    }

    // ---------- Billeder/Blyant ----------

    /** Kaldes på baggrundstråd. */
    protected fun saveToGallery(bmp: Bitmap, name: String): Boolean = try {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "$name.png")
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Blyant")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException()
        contentResolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        values.clear()
        values.put(MediaStore.Images.Media.IS_PENDING, 0)
        contentResolver.update(uri, values, null, null)
        true
    } catch (e: Exception) {
        false
    }

    /** Skriv til den valgte auto-eksportmappe. Kaldes på baggrundstråd. */
    protected fun writeToTree(tree: Uri, bmp: Bitmap, name: String): Boolean = try {
        val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val uri = DocumentsContract.createDocument(contentResolver, parent, "image/png", "$name.png")
            ?: throw IllegalStateException()
        contentResolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        true
    } catch (e: Exception) {
        false
    }

    // ---------- Del / mail / print ----------

    protected fun exportDir(clear: Boolean): File {
        val d = File(cacheDir, "exports").apply { mkdirs() }
        if (clear) d.listFiles()?.forEach { it.delete() }
        return d
    }

    protected fun writePng(bmp: Bitmap, file: File): File {
        FileOutputStream(file).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return file
    }

    private fun uriFor(f: File): Uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", f)

    protected fun shareFiles(files: List<File>, mime: String) {
        if (files.isEmpty()) return
        val uris = ArrayList(files.map { uriFor(it) })
        val send = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply { putExtra(Intent.EXTRA_STREAM, uris[0]) }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply { putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris) }
        }
        send.type = mime
        send.clipData = ClipData.newRawUri("", uris[0]).also { cd ->
            uris.drop(1).forEach { cd.addItem(ClipData.Item(it)) }
        }
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(send, "Del tegning"))
    }

    protected fun mailFile(file: File, mime: String) {
        val uri = uriFor(file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Tegning")
            clipData = ClipData.newRawUri("", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val mailOnly = Intent(send).apply { selector = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:")) }
        try {
            startActivity(mailOnly)
        } catch (e: ActivityNotFoundException) {
            startActivity(Intent.createChooser(send, "Send tegning"))
        }
    }

    protected fun printBitmap(bmp: Bitmap, name: String) {
        PrintHelper(this).apply { scaleMode = PrintHelper.SCALE_MODE_FIT }.printBitmap(name, bmp)
    }

    /** Print en PDF-fil (fx hele notesbogen). */
    protected fun printPdf(file: File, name: String) {
        val adapter = object : PrintDocumentAdapter() {
            override fun onLayout(
                oldAttributes: PrintAttributes?, newAttributes: PrintAttributes?,
                cancellationSignal: CancellationSignal?, callback: LayoutResultCallback, extras: Bundle?
            ) {
                if (cancellationSignal?.isCanceled == true) {
                    callback.onLayoutCancelled(); return
                }
                callback.onLayoutFinished(
                    PrintDocumentInfo.Builder(name)
                        .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).build(),
                    true
                )
            }

            override fun onWrite(
                pages: Array<out PageRange>?, destination: ParcelFileDescriptor,
                cancellationSignal: CancellationSignal?, callback: WriteResultCallback
            ) {
                try {
                    FileInputStream(file).use { input ->
                        FileOutputStream(destination.fileDescriptor).use { input.copyTo(it) }
                    }
                    callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                } catch (e: Exception) {
                    callback.onWriteFailed(e.message)
                }
            }
        }
        (getSystemService(PRINT_SERVICE) as PrintManager).print(name, adapter, null)
    }
}
