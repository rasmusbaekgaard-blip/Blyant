package dk.blyant.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.PathParser
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/** Ikon tegnet i et 24×24-koordinatsystem. */
class Icon(private val painter: (Canvas, Paint) -> Unit) : Drawable() {
    var color: Int = 0xFF2B2B2B.toInt()
        set(value) { field = value; invalidateSelf() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun draw(c: Canvas) {
        val b = bounds
        c.save()
        c.translate(b.left.toFloat(), b.top.toFloat())
        c.scale(b.width() / 24f, b.height() / 24f)
        paint.reset()
        paint.isAntiAlias = true
        paint.color = color
        paint.style = Paint.Style.FILL
        painter(c, paint)
        c.restore()
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
    override fun getIntrinsicWidth() = 24
    override fun getIntrinsicHeight() = 24
}

object Icons {
    private fun path(d: String): Icon {
        val p = PathParser.createPathFromPathData(d)
        return Icon { c, paint -> c.drawPath(p, paint) }
    }

    private fun stroke(paint: Paint, w: Float = 1.8f) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = w
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
    }

    fun pencil() = path("M3,17.25V21h3.75L17.81,9.94l-3.75,-3.75L3,17.25zM20.71,7.04c0.39,-0.39 0.39,-1.02 0,-1.41l-2.34,-2.34c-0.39,-0.39 -1.02,-0.39 -1.41,0l-1.83,1.83 3.75,3.75 1.83,-1.83z")
    fun eraser() = path("M16.24,3.56l4.95,4.94c0.78,0.79 0.78,2.05 0,2.84L12,20.53a4,4 0 0,1 -5.66,0L2.81,17c-0.78,-0.79 -0.78,-2.05 0,-2.84l10.6,-10.6c0.79,-0.78 2.05,-0.78 2.83,0zM4.22,15.58l3.54,3.53c0.78,0.79 2.04,0.79 2.83,0l3.53,-3.53 -4.95,-4.95 -4.95,4.95z")
    fun smudge() = path("M9,11.24V7.5C9,6.12 10.12,5 11.5,5S14,6.12 14,7.5v3.74c1.21,-0.81 2,-2.18 2,-3.74C16,5.01 13.99,3 11.5,3S7,5.01 7,7.5c0,1.56 0.79,2.93 2,3.74zm9.84,4.63l-4.54,-2.26c-0.17,-0.07 -0.35,-0.11 -0.54,-0.11H13v-6c0,-0.83 -0.67,-1.5 -1.5,-1.5S10,6.67 10,7.5v10.74l-3.43,-0.72c-0.08,-0.01 -0.15,-0.03 -0.24,-0.03 -0.31,0 -0.59,0.13 -0.79,0.33l-0.79,0.8 4.94,4.94c0.27,0.27 0.65,0.44 1.06,0.44h6.79c0.75,0 1.33,-0.55 1.44,-1.28l0.75,-5.27c0.01,-0.07 0.02,-0.14 0.02,-0.2 0,-0.62 -0.38,-1.16 -0.91,-1.38z")
    fun undo() = path("M12.5,8c-2.65,0 -5.05,0.99 -6.9,2.6L2,7v9h9l-3.62,-3.62c1.39,-1.16 3.16,-1.88 5.12,-1.88 3.54,0 6.55,2.31 7.6,5.5l2.37,-0.78C21.08,11.03 17.15,8 12.5,8z")
    fun redo() = path("M18.4,10.6C16.55,8.99 14.15,8 11.5,8c-4.65,0 -8.58,3.03 -9.96,7.22L3.9,16c1.05,-3.19 4.05,-5.5 7.6,-5.5 1.95,0 3.73,0.72 5.12,1.88L13,16h9V7l-3.6,3.6z")
    fun layers() = path("M11.99,18.54l-7.37,-5.73L3,14.07l9,7 9,-7 -1.63,-1.27 -7.38,5.74zM12,16l7.36,-5.73L21,9l-9,-7 -9,7 1.63,1.27L12,16z")
    fun share() = path("M18,16.08c-0.76,0 -1.44,0.3 -1.96,0.77L8.91,12.7c0.05,-0.23 0.09,-0.46 0.09,-0.7s-0.04,-0.47 -0.09,-0.7l7.05,-4.11c0.54,0.5 1.25,0.81 2.04,0.81 1.66,0 3,-1.34 3,-3s-1.34,-3 -3,-3 -3,1.34 -3,3c0,0.24 0.04,0.47 0.09,0.7L8.04,9.81C7.5,9.31 6.79,9 6,9c-1.66,0 -3,1.34 -3,3s1.34,3 3,3c0.79,0 1.5,-0.31 2.04,-0.81l7.12,4.16c-0.05,0.21 -0.08,0.43 -0.08,0.65 0,1.61 1.31,2.92 2.92,2.92 1.61,0 2.92,-1.31 2.92,-2.92s-1.31,-2.92 -2.92,-2.92z")
    fun save() = path("M17,3H5c-1.11,0 -2,0.9 -2,2v14c0,1.1 0.89,2 2,2h14c1.1,0 2,-0.9 2,-2V7l-4,-4zM12,19c-1.66,0 -3,-1.34 -3,-3s1.34,-3 3,-3 3,1.34 3,3 -1.34,3 -3,3zM15,9H5V5h10v4z")
    fun more() = path("M12,8c1.1,0 2,-0.9 2,-2s-0.9,-2 -2,-2 -2,0.9 -2,2 0.9,2 2,2zM12,10c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2zM12,16c-1.1,0 -2,0.9 -2,2s0.9,2 2,2 2,-0.9 2,-2 -0.9,-2 -2,-2z")
    fun image() = path("M21,19V5c0,-1.1 -0.9,-2 -2,-2H5c-1.1,0 -2,0.9 -2,2v14c0,1.1 0.9,2 2,2h14c1.1,0 2,-0.9 2,-2zM8.5,13.5l2.5,3.01L14.5,12l4.5,6H5l3.5,-4.5z")
    fun book() = path("M18,2H6c-1.1,0 -2,0.9 -2,2v16c0,1.1 0.9,2 2,2h12c1.1,0 2,-0.9 2,-2V4c0,-1.1 -0.9,-2 -2,-2zM6,4h5v8l-2.5,-1.5L6,12V4z")
    fun pages() = path("M4,8h4V4H4v4zm6,12h4v-4h-4v4zm-6,0h4v-4H4v4zm0,-6h4v-4H4v4zm6,0h4v-4h-4v4zm6,-10v4h4V4h-4zm-6,4h4V4h-4v4zm6,6h4v-4h-4v4zm0,6h4v-4h-4v4z")
    fun prev() = path("M15.41,7.41L14,6l-6,6 6,6 1.41,-1.41L10.83,12z")
    fun next() = path("M10,6L8.59,7.41 13.17,12l-4.58,4.59L10,18l6,-6z")
    fun add() = path("M19,13h-6v6h-2v-6H5v-2h6V5h2v6h6v2z")
    fun ruler() = path("M21,6H3c-1.1,0 -2,0.9 -2,2v8c0,1.1 0.9,2 2,2h18c1.1,0 2,-0.9 2,-2V8c0,-1.1 -0.9,-2 -2,-2zm0,10H3V8h2v4h2V8h2v4h2V8h2v4h2V8h2v4h2V8h2v8z")
    fun fullscreen() = path("M7,14H5v5h5v-2H7v-3zm-2,-4h2V7h3V5H5v5zm12,7h-3v2h5v-5h-2v3zM14,5v2h3v3h2V5h-5z")
    fun settings() = path("M19.14,12.94c0.04,-0.3 0.06,-0.61 0.06,-0.94c0,-0.32 -0.02,-0.64 -0.07,-0.94l2.03,-1.58c0.18,-0.14 0.23,-0.41 0.12,-0.61l-1.92,-3.32c-0.12,-0.22 -0.37,-0.29 -0.59,-0.22l-2.39,0.96c-0.5,-0.38 -1.03,-0.7 -1.62,-0.94L14.4,2.81c-0.04,-0.24 -0.24,-0.41 -0.48,-0.41h-3.84c-0.24,0 -0.43,0.17 -0.47,0.41L9.25,5.35C8.66,5.59 8.12,5.92 7.63,6.29L5.24,5.33c-0.22,-0.08 -0.47,0 -0.59,0.22L2.74,8.87C2.62,9.08 2.66,9.34 2.86,9.48l2.03,1.58C4.84,11.36 4.8,11.69 4.8,12s0.02,0.64 0.07,0.94l-2.03,1.58c-0.18,0.14 -0.23,0.41 -0.12,0.61l1.92,3.32c0.12,0.22 0.37,0.29 0.59,0.22l2.39,-0.96c0.5,0.38 1.03,0.7 1.62,0.94l0.36,2.54c0.05,0.24 0.24,0.41 0.48,0.41h3.84c0.24,0 0.44,-0.17 0.47,-0.41l0.36,-2.54c0.59,-0.24 1.13,-0.56 1.62,-0.94l2.39,0.96c0.22,0.08 0.47,0 0.59,-0.22l1.92,-3.32c0.12,-0.22 0.07,-0.47 -0.12,-0.61L19.14,12.94zM12,15.6c-1.98,0 -3.6,-1.62 -3.6,-3.6s1.62,-3.6 3.6,-3.6s3.6,1.62 3.6,3.6S13.98,15.6 12,15.6z")
    fun trash() = path("M6,19c0,1.1 0.9,2 2,2h8c1.1,0 2,-0.9 2,-2V7H6v12zM19,4h-3.5l-1,-1h-5l-1,1H5v2h14V4z")
    fun check() = path("M9,16.17L4.83,12l-1.42,1.41L9,19 21,7l-1.41,-1.41z")
    fun copy() = path("M16,1H4c-1.1,0 -2,0.9 -2,2v14h2V3h12V1zm3,4H8c-1.1,0 -2,0.9 -2,2v14c0,1.1 0.9,2 2,2h11c1.1,0 2,-0.9 2,-2V7c0,-1.1 -0.9,-2 -2,-2zm0,16H8V7h11v14z")
    fun lock() = path("M18,8h-1V6c0,-2.76 -2.24,-5 -5,-5S7,3.24 7,6v2H6c-1.1,0 -2,0.9 -2,2v10c0,1.1 0.9,2 2,2h12c1.1,0 2,-0.9 2,-2V10c0,-1.1 -0.9,-2 -2,-2zM12,17c-1.1,0 -2,-0.9 -2,-2s0.9,-2 2,-2 2,0.9 2,2 -0.9,2 -2,2zM15.1,8H8.9V6c0,-1.71 1.39,-3.1 3.1,-3.1 1.71,0 3.1,1.39 3.1,3.1v2z")
    fun unlock() = path("M12,17c1.1,0 2,-0.9 2,-2s-0.9,-2 -2,-2 -2,0.9 -2,2 0.9,2 2,2zM18,8h-1V6c0,-2.76 -2.24,-5 -5,-5S7,3.24 7,6h1.9c0,-1.71 1.39,-3.1 3.1,-3.1 1.71,0 3.1,1.39 3.1,3.1v2H6c-1.1,0 -2,0.9 -2,2v10c0,1.1 0.9,2 2,2h12c1.1,0 2,-0.9 2,-2V10c0,-1.1 -0.9,-2 -2,-2zM18,20H6V10h12v10z")
    fun fill() = path("M16.56,8.94L7.62,0 6.21,1.41l2.38,2.38 -5.15,5.15c-0.59,0.59 -0.59,1.54 0,2.12l5.5,5.5c0.29,0.29 0.68,0.44 1.06,0.44s0.77,-0.15 1.06,-0.44l5.5,-5.5c0.59,-0.58 0.59,-1.53 0,-2.12zM5.21,10L10,5.21 14.79,10H5.21zM19,11.5s-2,2.17 -2,3.5c0,1.1 0.9,2 2,2s2,-0.9 2,-2c0,-1.33 -2,-3.5 -2,-3.5z")
    fun flip() = path("M15,21h2v-2h-2v2zM19,9h2V7h-2v2zM3,5v14c0,1.1 0.9,2 2,2h4v-2H5V5h4V3H5c-1.1,0 -2,0.9 -2,2zM19,3v2h2c0,-1.1 -0.9,-2 -2,-2zM11,23h2V1h-2v22zM19,17h2v-2h-2v2zM15,5h2V3h-2v2zM19,13h2v-2h-2v2zM19,21c1.1,0 2,-0.9 2,-2h-2v2z")

    fun star(filled: Boolean) = path(
        if (filled) "M12,17.27L18.18,21l-1.64,-7.03L22,9.24l-7.19,-0.61L12,2 9.19,8.63 2,9.24l5.46,4.73L5.82,21z"
        else "M22,9.24l-7.19,-0.62L12,2 9.19,8.63 2,9.24l5.46,4.73L5.82,21 12,17.27 18.18,21l-1.63,-7.03L22,9.24zM12,15.4l-3.76,2.27 1,-4.28 -3.32,-2.88 4.38,-0.38L12,6.1l1.71,4.04 4.38,0.38 -3.32,2.88 1,4.28L12,15.4z"
    )
    fun sort() = path("M3,18h6v-2H3v2zM3,6v2h18V6H3zm0,7h12v-2H3v2z")

    /** Rund farveprik til knapper (0 = grafit). */
    fun colorDot(color: Int) = Icon { c, p ->
        p.color = if (color == 0) 0xFF3A3A3A.toInt() else color
        c.drawCircle(12f, 12f, 9f, p)
        stroke(p, 1.2f)
        p.color = 0x66000000
        c.drawCircle(12f, 12f, 9f, p)
        if (color == 0) {
            p.style = Paint.Style.FILL
            p.color = 0xFF8A8A8A.toInt()
            c.drawCircle(9.5f, 9.5f, 2.2f, p)
        }
    }

    fun grid() = Icon { c, p ->
        stroke(p, 1.5f)
        c.drawRect(3f, 3f, 21f, 21f, p)
        c.drawLine(9f, 3f, 9f, 21f, p); c.drawLine(15f, 3f, 15f, 21f, p)
        c.drawLine(3f, 9f, 21f, 9f, p); c.drawLine(3f, 15f, 21f, 15f, p)
    }

    /** Æltegummi: blød klump. */
    fun knead() = Icon { c, p ->
        val blob = Path().apply {
            moveTo(6f, 9f)
            cubicTo(4f, 4f, 12f, 3f, 14f, 6f)
            cubicTo(19f, 4f, 22f, 10f, 19f, 13f)
            cubicTo(21f, 18f, 14f, 21f, 11f, 18f)
            cubicTo(6f, 21f, 2f, 14f, 6f, 9f)
            close()
        }
        p.color = 0xFF9E9E9E.toInt()
        c.drawPath(blob, p)
        stroke(p, 1.3f)
        p.color = 0xFF2B2B2B.toInt()
        c.drawPath(blob, p)
        c.drawLine(9f, 10f, 12f, 12f, p)
        c.drawLine(13f, 15f, 16f, 13f, p)
    }

    /** Grafitstift: tyk, helt sort stift. */
    fun stick() = Icon { c, p ->
        val rod = Path().apply { moveTo(7f, 2f); lineTo(17f, 2f); lineTo(17f, 17f); lineTo(12f, 22f); lineTo(7f, 17f); close() }
        p.color = 0xFF3A3A3A.toInt()
        c.drawPath(rod, p)
        p.color = 0xFF8A8A8A.toInt()
        c.drawRect(8.5f, 3f, 10f, 16f, p)
    }

    /** Kul: uregelmæssig sort stang. */
    fun charcoal() = Icon { c, p ->
        val rod = Path().apply {
            moveTo(8f, 2.5f); lineTo(16.5f, 3.5f); lineTo(16f, 15f); lineTo(14f, 21.5f)
            lineTo(9.5f, 20f); lineTo(7.5f, 14f); close()
        }
        p.color = 0xFF111111.toInt()
        c.drawPath(rod, p)
        p.color = 0x66111111
        c.drawCircle(18.5f, 19f, 1f, p); c.drawCircle(6f, 21f, 0.8f, p); c.drawCircle(19f, 15.5f, 0.6f, p)
    }

    fun pipette() = path("M20.71,5.63l-2.34,-2.34c-0.39,-0.39 -1.02,-0.39 -1.41,0l-3.12,3.12 -1.93,-1.91 -1.41,1.41 1.42,1.42L3,16.25V21h4.75l8.92,-8.92 1.42,1.42 1.41,-1.41 -1.92,-1.92 3.12,-3.12c0.4,-0.4 0.4,-1.03 0.01,-1.42zM6.92,19L5,17.08l8.06,-8.06 1.92,1.92L6.92,19z")
    fun water() = path("M12,2c-5.33,4.55 -8,8.48 -8,11.8c0,4.98 3.8,8.2 8,8.2s8,-3.22 8,-8.2C20,10.48 17.33,6.55 12,2z")
    fun camera() = path("M12,15.2A3.2,3.2 0 1,0 12,8.8A3.2,3.2 0 1,0 12,15.2zM9,2L7.17,4H4c-1.1,0 -2,0.9 -2,2v12c0,1.1 0.9,2 2,2h16c1.1,0 2,-0.9 2,-2V6c0,-1.1 -0.9,-2 -2,-2h-3.17L15,2H9zM12,17c-2.76,0 -5,-2.24 -5,-5s2.24,-5 5,-5 5,2.24 5,5 -2.24,5 -5,5z")
    fun play() = path("M8,5v14l11,-7z")
    fun swap() = path("M6.99,11L3,15l3.99,4v-3H14v-2H6.99v-3zM21,9l-3.99,-4v3H10v2h7.01v3L21,9z")

    /** Fineliner: tynd pen med metalspids. */
    fun fineliner() = Icon { c, p ->
        val body = Path().apply { moveTo(9f, 2f); lineTo(15f, 2f); lineTo(15f, 15f); lineTo(9f, 15f); close() }
        p.color = 0xFF2B2B2B.toInt()
        c.drawPath(body, p)
        p.color = 0xFF9E9E9E.toInt()
        c.drawRect(10f, 15f, 14f, 18f, p)
        p.color = 0xFF111111.toInt()
        c.drawRect(11.4f, 18f, 12.6f, 22f, p)
    }

    /** Blender: blyant med farveløs spids. */
    fun blender() = Icon { c, p ->
        val wood = Path().apply { moveTo(5f, 3f); lineTo(19f, 3f); lineTo(14.2f, 15.5f); lineTo(9.8f, 15.5f); close() }
        val lead = Path().apply { moveTo(9.8f, 15.5f); lineTo(14.2f, 15.5f); lineTo(12f, 21.5f); close() }
        p.color = 0xFFE7C08A.toInt(); c.drawPath(wood, p)
        p.color = 0xFFF4F1E8.toInt(); c.drawPath(lead, p)
        stroke(p, 1.1f)
        p.color = 0xFF6B5634.toInt(); c.drawPath(wood, p); c.drawPath(lead, p)
        p.color = 0xFF7FB0E0.toInt(); c.drawLine(2f, 20f, 7f, 15f, p); c.drawLine(17f, 15f, 22f, 20f, p)
    }

    fun kaleido() = Icon { c, p ->
        stroke(p, 1.4f)
        for (k in 0 until 6) {
            val a = Math.PI * k / 3
            c.drawLine(12f, 12f, 12f + 10f * Math.cos(a).toFloat(), 12f + 10f * Math.sin(a).toFloat(), p)
        }
        p.style = Paint.Style.FILL
        for (k in 0 until 6) {
            val a = Math.PI * k / 3 + Math.PI / 6
            c.drawCircle(12f + 6f * Math.cos(a).toFloat(), 12f + 6f * Math.sin(a).toFloat(), 1.6f, p)
        }
    }

    fun eye() = path("M12,4.5C7,4.5 2.73,7.61 1,12c1.73,4.39 6,7.5 11,7.5s9.27,-3.11 11,-7.5c-1.73,-4.39 -6,-7.5 -11,-7.5zM12,17c-2.76,0 -5,-2.24 -5,-5s2.24,-5 5,-5 5,2.24 5,5 -2.24,5 -5,5zm0,-8c-1.66,0 -3,1.34 -3,3s1.34,3 3,3 3,-1.34 3,-3 -1.34,-3 -3,-3z")

    fun eyeOff(): Icon {
        val eye = PathParser.createPathFromPathData("M12,4.5C7,4.5 2.73,7.61 1,12c1.73,4.39 6,7.5 11,7.5s9.27,-3.11 11,-7.5c-1.73,-4.39 -6,-7.5 -11,-7.5zM12,17c-2.76,0 -5,-2.24 -5,-5s2.24,-5 5,-5 5,2.24 5,5 -2.24,5 -5,5z")
        return Icon { c, p ->
            p.alpha = 110
            c.drawPath(eye, p)
            p.alpha = 255
            stroke(p, 2.2f)
            c.drawLine(3f, 3f, 21f, 21f, p)
        }
    }

    /** Blyantspids: træ og grafit. graphite = grafittens farve (afspejler hårdheden). */
    fun tip(graphite: Int = 0xFF2B2B2B.toInt()) = Icon { c, p ->
        val wood = Path().apply { moveTo(5f, 3f); lineTo(19f, 3f); lineTo(14.2f, 15.5f); lineTo(9.8f, 15.5f); close() }
        val lead = Path().apply { moveTo(9.8f, 15.5f); lineTo(14.2f, 15.5f); lineTo(12f, 21.5f); close() }
        p.color = 0xFFE7C08A.toInt()
        c.drawPath(wood, p)
        p.color = graphite
        c.drawPath(lead, p)
        stroke(p, 1.1f)
        p.color = 0xFF6B5634.toInt()
        c.drawPath(wood, p)
        c.drawLine(8f, 3f, 11f, 15.5f, p)
        c.drawLine(16f, 3f, 13f, 15.5f, p)
    }

    fun lasso() = Icon { c, p ->
        stroke(p, 1.8f)
        p.pathEffect = DashPathEffect(floatArrayOf(2.6f, 2.2f), 0f)
        c.drawOval(RectF(3f, 3.5f, 21f, 15f), p)
        p.pathEffect = null
        val tail = Path().apply { moveTo(8f, 14f); cubicTo(6f, 18f, 10f, 19f, 9f, 22f) }
        c.drawPath(tail, p)
    }

    fun symmetry() = Icon { c, p ->
        val left = Path().apply { moveTo(10.5f, 5f); cubicTo(3f, 3f, 2f, 12f, 6f, 13f); cubicTo(2f, 16f, 6f, 21f, 10.5f, 17f); close() }
        val right = Path().apply { moveTo(13.5f, 5f); cubicTo(21f, 3f, 22f, 12f, 18f, 13f); cubicTo(22f, 16f, 18f, 21f, 13.5f, 17f); close() }
        c.drawPath(left, p)
        p.alpha = 120
        c.drawPath(right, p)
        p.alpha = 255
        stroke(p, 1.4f)
        p.pathEffect = DashPathEffect(floatArrayOf(2f, 1.6f), 0f)
        c.drawLine(12f, 1.5f, 12f, 22.5f, p)
    }

    fun perspective() = Icon { c, p ->
        stroke(p, 1.5f)
        c.drawLine(1.5f, 10f, 22.5f, 10f, p)
        for (x in listOf(2f, 7f, 17f, 22f)) c.drawLine(12f, 10f, x, 22f, p)
        p.style = Paint.Style.FILL
        c.drawCircle(12f, 10f, 2.2f, p)
    }

    fun helpers() = Icon { c, p ->
        stroke(p, 1.6f)
        // vinkel/trekant-lineal
        val tri = Path().apply { moveTo(3f, 21f); lineTo(3f, 4f); lineTo(20f, 21f); close() }
        c.drawPath(tri, p)
        val inner = Path().apply { moveTo(6.5f, 17.5f); lineTo(6.5f, 12.5f); lineTo(11.5f, 17.5f); close() }
        c.drawPath(inner, p)
        for (k in 0 until 4) c.drawLine(3f, 7f + k * 3.5f, 5f, 7f + k * 3.5f, p)
    }

    fun paper() = Icon { c, p ->
        stroke(p, 1.6f)
        c.drawRoundRect(RectF(4.5f, 2.5f, 19.5f, 21.5f), 1.5f, 1.5f, p)
        p.strokeWidth = 1.1f
        for (k in 0 until 5) c.drawLine(7f, 7f + k * 3f, 17f, 7f + k * 3f, p)
    }

    fun fitView() = Icon { c, p ->
        stroke(p, 1.6f)
        c.drawRect(6f, 7f, 18f, 17f, p)
        c.drawLine(2f, 2f, 6f, 6f, p); c.drawLine(22f, 2f, 18f, 6f, p)
        c.drawLine(2f, 22f, 6f, 18f, p); c.drawLine(22f, 22f, 18f, 18f, p)
    }

    fun import() = Icon { c, p ->
        stroke(p, 1.8f)
        c.drawLine(12f, 3f, 12f, 15f, p)
        c.drawLine(7f, 10f, 12f, 15f, p)
        c.drawLine(17f, 10f, 12f, 15f, p)
        c.drawLine(4f, 16f, 4f, 20.5f, p)
        c.drawLine(4f, 20.5f, 20f, 20.5f, p)
        c.drawLine(20f, 20.5f, 20f, 16f, p)
    }

    fun shapes() = Icon { c, p ->
        stroke(p, 1.6f)
        c.drawCircle(8f, 8f, 5f, p)
        c.drawRect(11f, 11f, 21f, 21f, p)
    }
}

/** Ikonknap med lille tekst under. */
class ToolBtn(context: Context, icon: Drawable, label: String) : LinearLayout(context) {
    private val d = resources.displayMetrics.density
    val iconView = ImageView(context)
    val labelView = TextView(context)

    var label: String
        get() = labelView.text.toString()
        set(v) { labelView.text = v }

    var icon: Drawable
        get() = iconView.drawable
        set(v) { iconView.setImageDrawable(v) }

    var selectedState = false
        set(v) {
            field = v
            background = if (v) GradientDrawable().apply {
                cornerRadius = 10 * d
                setColor(0xFFD6E4F5.toInt())
            } else null
        }

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        isClickable = true
        isFocusable = true
        minimumWidth = (56 * d).toInt()
        setPadding((6 * d).toInt(), (4 * d).toInt(), (6 * d).toInt(), (2 * d).toInt())
        iconView.setImageDrawable(icon)
        addView(iconView, LayoutParams((26 * d).toInt(), (26 * d).toInt()))
        labelView.text = label
        labelView.textSize = 10.5f
        labelView.setTextColor(0xFF333333.toInt())
        labelView.gravity = Gravity.CENTER
        labelView.maxLines = 1
        addView(labelView, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        alpha = if (enabled) 1f else 0.35f
    }
}

/**
 * Levende forhåndsvisning af en streg med de aktuelle indstillinger
 * (tegnet med den rigtige pensel, fra let til hårdt tryk).
 */
class StrokePreview(context: Context) : View(context) {
    var hardness = 1
        set(v) { field = v; render() }
    var size = 6f
        set(v) { field = v; render() }
    var tiltStrength = 0f
        set(v) { field = v; render() }
    var media = 0
        set(v) { field = v; render() }
    var color = 0
        set(v) { field = v; render() }
    private var bmp: Bitmap? = null
    private val brush = PencilBrush()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        render()
    }

    private fun render() {
        if (width <= 0 || height <= 0) return
        val b = bmp?.takeIf { it.width == width && it.height == height }
            ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bmp?.recycle(); bmp = it }
        b.eraseColor(Color.WHITE)
        val c = Canvas(b)
        val st = Stroke(ToolId.PENCIL, size, hardness, 0.5f, 42L, tiltStrength, 0.87f, media = media, color = color)
        val n = 80
        val pad = size * 2 + 8
        for (i in 0..n) {
            val f = i / n.toFloat()
            val x = pad + f * (width - 2 * pad)
            val y = height / 2f + sin(f * 2 * PI).toFloat() * (height / 2f - pad).coerceAtLeast(2f) * 0.6f
            // tryk stiger fra let til hårdt; sidste tredjedel tippes for at vise skravering
            val p = (0.1f + f * 0.9f).coerceIn(0f, 1f)
            val tilt = if (f > 0.66f) 1.2f else 0f
            st.add(x, y, p, tilt, 0f)
        }
        StrokePainter(brush, st, b).paintNew(c)
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        bmp?.let { c.drawBitmap(it, 0f, 0f, null) }
    }
}

/** Lille prøve på en papirtype og -farve. */
class PaperSwatch(context: Context, private val type: Int, private val tone: Int) : View(context) {
    var selectedState = false
        set(v) { field = v; invalidate() }
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    override fun onDraw(c: Canvas) {
        val d = resources.displayMetrics.density
        c.save()
        c.clipRect(0, 0, width, height)
        Paper.drawBackground(c, width, height, tone, false)
        if (type != Paper.PLAIN) Paper.draw(c, width, height, type)
        c.restore()
        border.color = if (selectedState) 0xFF2F6FB0.toInt() else 0xFFBDBDBD.toInt()
        border.strokeWidth = (if (selectedState) 3f else 1f) * d
        c.drawRect(border.strokeWidth / 2, border.strokeWidth / 2, width - border.strokeWidth / 2, height - border.strokeWidth / 2, border)
    }
}

/**
 * Klassisk farvehjul: farvetone rundt om, mætning ud fra midten,
 * lysstyrke i bjælken nedenunder.
 */
class ColorWheelView(context: Context, initial: Int, private val onChange: (Int) -> Unit) : View(context) {
    private val hsv = FloatArray(3)
    private val d = resources.displayMetrics.density
    private val barH get() = 30 * d
    private val gap get() = 14 * d
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3 * d }
    private var dragBar = false

    val color get() = Color.HSVToColor(hsv)

    init {
        Color.colorToHSV(if (initial == 0) 0xFF2F6CC0.toInt() else initial, hsv)
    }

    fun setColor(c: Int) {
        Color.colorToHSV(c, hsv)
        invalidate()
    }

    private val wheelR get() = minOf(width.toFloat(), height - barH - gap) / 2f
    private val cx get() = width / 2f
    private val cy get() = wheelR

    override fun onDraw(c: Canvas) {
        val r = wheelR
        val hues = IntArray(7) { Color.HSVToColor(floatArrayOf((it * 60f) % 360f, 1f, 1f)) }
        val sweep = android.graphics.SweepGradient(cx, cy, hues, null)
        val radial = android.graphics.RadialGradient(cx, cy, r, Color.WHITE, 0x00FFFFFF, android.graphics.Shader.TileMode.CLAMP)
        paint.shader = android.graphics.ComposeShader(sweep, radial, android.graphics.PorterDuff.Mode.SRC_OVER)
        c.drawCircle(cx, cy, r, paint)
        paint.shader = null
        // mørkere ved lav lysstyrke
        paint.color = Color.BLACK
        paint.alpha = ((1f - hsv[2]) * 255).toInt()
        c.drawCircle(cx, cy, r, paint)
        paint.alpha = 255
        // lysstyrkebjælke
        val top = cy + r + gap
        val full = Color.HSVToColor(floatArrayOf(hsv[0], hsv[1], 1f))
        paint.shader = android.graphics.LinearGradient(0f, 0f, width.toFloat(), 0f, Color.BLACK, full, android.graphics.Shader.TileMode.CLAMP)
        c.drawRoundRect(RectF(0f, top, width.toFloat(), top + barH), 8 * d, 8 * d, paint)
        paint.shader = null
        // markører
        val a = Math.toRadians(hsv[0].toDouble())
        val mx = cx + (hsv[1] * r * Math.cos(a)).toFloat()
        val my = cy + (hsv[1] * r * Math.sin(a)).toFloat()
        ring.color = if (hsv[2] > 0.5f) Color.BLACK else Color.WHITE
        c.drawCircle(mx, my, 10 * d, ring)
        val bx = hsv[2] * width
        ring.color = Color.WHITE
        c.drawRect(bx - 4 * d, top - 2 * d, bx + 4 * d, top + barH + 2 * d, ring)
    }

    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
            dragBar = e.y > cy + wheelR + gap / 2
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        if (dragBar) {
            hsv[2] = (e.x / width).coerceIn(0f, 1f)
        } else {
            val dx = e.x - cx
            val dy = e.y - cy
            var ang = Math.toDegrees(Math.atan2(dy.toDouble(), dx.toDouble())).toFloat()
            if (ang < 0) ang += 360f
            hsv[0] = ang
            hsv[1] = (kotlin.math.hypot(dx, dy) / wheelR).coerceIn(0f, 1f)
            if (hsv[2] < 0.05f) hsv[2] = 1f
        }
        invalidate()
        onChange(color)
        return true
    }
}

/** Farvevælger: mætning/lysstyrke i feltet, farvetone i bjælken nederst. */
class ColorPickerView(context: Context, initial: Int, private val onChange: (Int) -> Unit) : View(context) {
    private val hsv = FloatArray(3)
    private val d = resources.displayMetrics.density
    private val hueH get() = 34 * d
    private val gap get() = 12 * d
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 3 * d }
    private var dragHue = false

    val color get() = Color.HSVToColor(hsv)

    init {
        Color.colorToHSV(if (initial == 0) 0xFF2F6CC0.toInt() else initial, hsv)
    }

    private val squareBottom get() = height - hueH - gap

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val sb = squareBottom
        val hueColor = Color.HSVToColor(floatArrayOf(hsv[0], 1f, 1f))
        val sat = android.graphics.LinearGradient(0f, 0f, w, 0f, Color.WHITE, hueColor, android.graphics.Shader.TileMode.CLAMP)
        val value = android.graphics.LinearGradient(0f, 0f, 0f, sb, Color.WHITE, Color.BLACK, android.graphics.Shader.TileMode.CLAMP)
        paint.shader = android.graphics.ComposeShader(value, sat, android.graphics.PorterDuff.Mode.MULTIPLY)
        c.drawRoundRect(RectF(0f, 0f, w, sb), 8 * d, 8 * d, paint)
        val hues = IntArray(7) { Color.HSVToColor(floatArrayOf(it * 60f, 1f, 1f)) }
        paint.shader = android.graphics.LinearGradient(0f, 0f, w, 0f, hues, null, android.graphics.Shader.TileMode.CLAMP)
        c.drawRoundRect(RectF(0f, sb + gap, w, height.toFloat()), 8 * d, 8 * d, paint)
        paint.shader = null
        // Markører
        val mx = hsv[1] * w
        val my = (1 - hsv[2]) * sb
        ring.color = if (hsv[2] > 0.5f) Color.BLACK else Color.WHITE
        c.drawCircle(mx, my, 10 * d, ring)
        val hx = hsv[0] / 360f * w
        ring.color = Color.WHITE
        c.drawRect(hx - 4 * d, sb + gap - 2 * d, hx + 4 * d, height.toFloat() + 2 * d, ring)
    }

    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        val w = width.toFloat()
        if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
            dragHue = e.y > squareBottom
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        if (dragHue) {
            hsv[0] = (e.x / w * 360f).coerceIn(0f, 359.9f)
        } else {
            hsv[1] = (e.x / w).coerceIn(0f, 1f)
            hsv[2] = (1 - e.y / squareBottom).coerceIn(0f, 1f)
        }
        invalidate()
        onChange(color)
        return true
    }
}

/** Rund farveknap i paletten (0 = grafit). */
class ColorDot(context: Context, val color: Int) : View(context) {
    var selectedState = false
        set(v) { field = v; invalidate() }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    init {
        isClickable = true
    }

    override fun onDraw(c: Canvas) {
        val d = resources.displayMetrics.density
        val r = width.coerceAtMost(height) / 2f - 4 * d
        val cx = width / 2f
        val cy = height / 2f
        fill.color = if (color == 0) 0xFF3A3A3A.toInt() else color
        c.drawCircle(cx, cy, r, fill)
        if (color == 0) {
            fill.color = 0xFF8A8A8A.toInt()
            c.drawCircle(cx - r * 0.3f, cy - r * 0.3f, r * 0.25f, fill)
        }
        ring.color = if (selectedState) 0xFF2F6FB0.toInt() else 0x55000000
        ring.strokeWidth = (if (selectedState) 3f else 1f) * d
        c.drawCircle(cx, cy, if (selectedState) r + 2 * d else r, ring)
    }
}

/** Regnbueprik: åbner farvehjulet. */
class RainbowDot(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0x55000000 }

    init {
        isClickable = true
        contentDescription = "Farvehjul"
    }

    override fun onDraw(c: Canvas) {
        val d = resources.displayMetrics.density
        val r = width.coerceAtMost(height) / 2f - 4 * d
        val cx = width / 2f
        val cy = height / 2f
        val hues = IntArray(7) { Color.HSVToColor(floatArrayOf((it * 60f) % 360f, 1f, 1f)) }
        val sweep = android.graphics.SweepGradient(cx, cy, hues, null)
        val white = android.graphics.RadialGradient(cx, cy, r, 0xCCFFFFFF.toInt(), 0x00FFFFFF, android.graphics.Shader.TileMode.CLAMP)
        paint.shader = android.graphics.ComposeShader(sweep, white, android.graphics.PorterDuff.Mode.SRC_OVER)
        c.drawCircle(cx, cy, r, paint)
        ring.strokeWidth = 1f * d
        c.drawCircle(cx, cy, r, ring)
    }
}

/** Rund farveprøve. */
class ToneSwatch(context: Context, private val tone: Int) : View(context) {
    var selectedState = false
        set(v) { field = v; invalidate() }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    override fun onDraw(c: Canvas) {
        val d = resources.displayMetrics.density
        val r = width.coerceAtMost(height) / 2f - 3 * d
        fill.color = Paper.toneColor(tone)
        c.drawCircle(width / 2f, height / 2f, r, fill)
        border.color = if (selectedState) 0xFF2F6FB0.toInt() else 0xFFAAAAAA.toInt()
        border.strokeWidth = (if (selectedState) 3f else 1f) * d
        c.drawCircle(width / 2f, height / 2f, r, border)
    }
}

@Suppress("unused")
private val unusedRandom = Random(0)
