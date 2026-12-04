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
    private val onMoved: (x: Int, y: Int, w: Int, h: Int) -> Unit
) : LinearLayout(context) {

    private val d = resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    val image = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        setBackgroundColor(Color.WHITE)
    }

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

        val body = FrameLayout(context)
        body.addView(image, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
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
        image.setImageBitmap(b)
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
