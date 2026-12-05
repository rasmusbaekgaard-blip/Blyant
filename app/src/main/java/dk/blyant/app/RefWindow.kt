package dk.blyant.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.view.Gravity
import android.view.MotionEvent
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Flydende referencebillede: træk i topbjælken for at flytte,
 * i hjørnet nederst til højre for at ændre størrelse.
 */
class RefWindow(
    context: Context,
    private val onPick: () -> Unit,
    private val onClose: () -> Unit,
    private val onCamera: () -> Unit,
    private val onMoved: (x: Int, y: Int, w: Int, h: Int) -> Unit,
    private val onCopySketch: (Bitmap) -> Unit,
    private val onUseAsUnderlay: (Bitmap) -> Unit
) : LinearLayout(context) {

    private val d = resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    val image = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        setBackgroundColor(Color.WHITE)
    }

    val sketch = RefSketchView(context, image)
    private var current: Bitmap? = null
    private lateinit var btnSketch: Button
    private lateinit var btnErase: Button

    private var downRawX = 0f
    private var downRawY = 0f
    private var startX = 0
    private var startY = 0
    private var startW = 0
    private var startH = 0

    init {
        orientation = VERTICAL
        setBackgroundColor(0xFF9E9E9E.toInt())
        setPadding(dp(2), 0, dp(2), dp(2))
        elevation = 8 * d

        val bar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFFE6E6E6.toInt())
        }
        val title = TextView(context).apply {
            text = "  Reference (træk her)"
            textSize = 13f
            setTextColor(0xFF333333.toInt())
        }
        bar.addView(title, LayoutParams(0, dp(36), 1f).apply { gravity = Gravity.CENTER_VERTICAL })
        bar.addView(smallButton("Billede…") { onPick() })
        bar.addView(smallButton("Kamera") { onCamera() })
        bar.addView(smallButton("×") { onClose() })
        title.gravity = Gravity.CENTER_VERTICAL
        title.setOnTouchListener { _, e -> drag(e, resize = false); true }
        addView(bar, LayoutParams(LayoutParams.MATCH_PARENT, dp(36)))

        // Værktøjslinje til skitse oven på referencen
        val tools = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFFF2F2F2.toInt())
        }
        btnSketch = smallButton("✎ Skitsér") { setMode(sketchOn = !sketch.sketching, erase = false) }
        btnErase = smallButton("Visk") { setMode(sketchOn = true, erase = !sketch.erasing) }
        tools.addView(btnSketch)
        tools.addView(btnErase)
        tools.addView(smallButton("Ryd") { sketch.clear() })
        tools.addView(smallButton("→ Tegning") {
            val b = sketch.export()
            if (b == null) android.widget.Toast.makeText(context, "Skitsér først oven på billedet", android.widget.Toast.LENGTH_SHORT).show()
            else onCopySketch(b)
        })
        tools.addView(smallButton("Som underlag") { current?.let { onUseAsUnderlay(it) } })
        addView(android.widget.HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(tools)
        }, LayoutParams(LayoutParams.MATCH_PARENT, dp(36)))

        val body = FrameLayout(context)
        body.addView(image, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        body.addView(sketch, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        val handle = TextView(context).apply {
            text = "⇲"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(0xFF555555.toInt())
            setBackgroundColor(0xCCE6E6E6.toInt())
            setOnTouchListener { _, e -> drag(e, resize = true); true }
        }
        body.addView(handle, FrameLayout.LayoutParams(dp(36), dp(36), Gravity.BOTTOM or Gravity.END))
        addView(body, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
    }

    private fun smallButton(label: String, onClick: () -> Unit) =
        Button(context, null, 0, R.style.ToolButton).apply {
            text = label
            textSize = 13f
            minWidth = dp(40)
            minimumWidth = dp(40)
            setOnClickListener { onClick() }
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, dp(36))
        }

    fun setBitmap(b: Bitmap?) {
        current = b
        image.setImageBitmap(b)
        sketch.reset(b)
    }

    private fun setMode(sketchOn: Boolean, erase: Boolean) {
        sketch.sketching = sketchOn
        sketch.erasing = erase && sketchOn
        btnSketch.setBackgroundColor(if (sketch.sketching && !sketch.erasing) 0xFFD6E4F5.toInt() else Color.TRANSPARENT)
        btnErase.setBackgroundColor(if (sketch.erasing) 0xFFD6E4F5.toInt() else Color.TRANSPARENT)
    }

    private fun drag(e: MotionEvent, resize: Boolean) {
        val lp = layoutParams as FrameLayout.LayoutParams
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = e.rawX; downRawY = e.rawY
                startX = lp.leftMargin; startY = lp.topMargin
                startW = width; startH = height
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = (e.rawX - downRawX).toInt()
                val dy = (e.rawY - downRawY).toInt()
                val pw = (parent as? FrameLayout)?.width ?: 2000
                val ph = (parent as? FrameLayout)?.height ?: 2000
                if (resize) {
                    lp.width = (startW + dx).coerceIn(dp(180), pw)
                    lp.height = (startH + dy).coerceIn(dp(140), ph)
                } else {
                    lp.leftMargin = (startX + dx).coerceIn(-width / 2, pw - dp(60))
                    lp.topMargin = (startY + dy).coerceIn(0, ph - dp(40))
                }
                layoutParams = lp
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                onMoved(lp.leftMargin, lp.topMargin, lp.width, lp.height)
            }
        }
    }
}


/**
 * Gennemsigtigt skitselag oven på referencebilledet. Skitsen gemmes i billedets
 * egne koordinater, så den følger med, når vinduet ændrer størrelse.
 */
class RefSketchView(context: Context, private val image: ImageView) : android.view.View(context) {
    var sketching = false
    var erasing = false
    private var overlay: Bitmap? = null
    private var overlayCanvas: android.graphics.Canvas? = null
    private val brush = PencilBrush()
    private var stroke: Stroke? = null
    private var painter: StrokePainter? = null
    private val pt = FloatArray(2)
    private val paint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG)

    fun reset(src: Bitmap?) {
        overlay?.recycle()
        overlay = src?.let { Bitmap.createBitmap(it.width, it.height, Bitmap.Config.ARGB_8888) }
        overlayCanvas = overlay?.let { android.graphics.Canvas(it) }
        invalidate()
    }

    fun clear() {
        overlay?.eraseColor(Color.TRANSPARENT)
        invalidate()
    }

    /** Skitsen beskåret til det tegnede område (null hvis tom). */
    fun export(): Bitmap? {
        val o = overlay ?: return null
        val w = o.width
        val h = o.height
        val row = IntArray(w)
        var minX = w; var minY = h; var maxX = -1; var maxY = -1
        for (y in 0 until h) {
            o.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) if ((row[x] ushr 24) > 10) {
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                maxY = y
            }
        }
        if (maxX < 0) return null
        val pad = 4
        val l = (minX - pad).coerceAtLeast(0)
        val t = (minY - pad).coerceAtLeast(0)
        val r = (maxX + pad + 1).coerceAtMost(w)
        val b = (maxY + pad + 1).coerceAtMost(h)
        return Bitmap.createBitmap(o, l, t, r - l, b - t).copy(Bitmap.Config.ARGB_8888, false)
    }

    private fun matrix(): android.graphics.Matrix =
        android.graphics.Matrix(image.imageMatrix).apply { postTranslate(image.paddingLeft.toFloat(), image.paddingTop.toFloat()) }

    private fun scale(): Float {
        val v = FloatArray(9)
        matrix().getValues(v)
        return kotlin.math.hypot(v[android.graphics.Matrix.MSCALE_X], v[android.graphics.Matrix.MSKEW_Y]).coerceAtLeast(0.01f)
    }

    override fun onDraw(c: android.graphics.Canvas) {
        overlay?.let { c.drawBitmap(it, matrix(), paint) }
    }

    private fun toImage(x: Float, y: Float): FloatArray {
        val inv = android.graphics.Matrix()
        matrix().invert(inv)
        pt[0] = x; pt[1] = y
        inv.mapPoints(pt)
        return pt
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!sketching) return false
        val o = overlay ?: return false
        val c = overlayCanvas ?: return false
        val pen = e.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS || e.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER
        fun pressure(h: Int) = if (!pen) 0.55f else (if (h >= 0) e.getHistoricalPressure(0, h) else e.getPressure(0)).coerceIn(0.05f, 1f)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val d = resources.displayMetrics.density
                val size = (if (erasing) 10f else 1.4f) * d / scale()
                val st = Stroke(if (erasing) ToolId.ERASER else ToolId.PENCIL, size, 2, 0f, System.nanoTime())
                stroke = st
                painter = StrokePainter(brush, st, o, null, light = true)
                val p = toImage(e.x, e.y)
                st.add(p[0], p[1], pressure(-1), 0f, 0f)
                painter?.paintNew(c)
            }
            MotionEvent.ACTION_MOVE -> {
                val st = stroke ?: return true
                for (h in 0 until e.historySize) {
                    val p = toImage(e.getHistoricalX(0, h), e.getHistoricalY(0, h))
                    st.add(p[0], p[1], pressure(h), 0f, 0f)
                }
                val p = toImage(e.x, e.y)
                st.add(p[0], p[1], pressure(-1), 0f, 0f)
                painter?.paintNew(c)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                stroke = null
                painter = null
            }
        }
        invalidate()
        return true
    }
}
