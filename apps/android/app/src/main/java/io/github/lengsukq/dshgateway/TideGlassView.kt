package io.github.lengsukq.dshgateway

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.View
import kotlin.math.max

/**
 * A small, self-contained frosted backdrop. It draws a down-sampled snapshot
 * of the content behind the functional layer, so scrolling text turns into
 * soft colour instead of colliding with the bar's own label. Snapshots are
 * throttled and only updated while the layer is actually in use.
 */
internal class TideGlassView(context: Context) : View(context) {
    var source: View? = null
    var cornerRadiusDp: Int = 0
        set(value) {
            field = value
            invalidate()
        }
    var showBorder: Boolean = false

    private val handler = Handler(Looper.getMainLooper())
    private val refreshRunnable = Runnable { refreshNow() }
    private var snapshot: Bitmap? = null
    private val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val tintPaint = Paint().apply { color = context.tideColor(R.color.glass_fill) }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = context.tideDp(1).toFloat()
        color = context.tideColor(R.color.glass_stroke)
    }
    private val srcLocation = IntArray(2)
    private val selfLocation = IntArray(2)

    fun scheduleRefresh(delayMs: Long = 56) {
        handler.removeCallbacks(refreshRunnable)
        handler.postDelayed(refreshRunnable, delayMs)
    }

    fun clear() {
        handler.removeCallbacks(refreshRunnable)
        snapshot?.recycle()
        snapshot = null
        invalidate()
    }

    fun refreshNow() {
        val src = source
        if (src == null || src.width <= 0 || src.height <= 0 || width <= 0 || height <= 0) {
            invalidate()
            return
        }
        try {
            val scale = 1f / 12f
            val w = max(1, (src.width * scale).toInt())
            val h = max(1, (src.height * scale).toInt())
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.scale(scale, scale)
            src.draw(canvas)
            snapshot?.recycle()
            snapshot = bitmap
            invalidate()
        } catch (_: Throwable) {
            snapshot?.recycle()
            snapshot = null
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        val bmp = snapshot
        val src = source
        if (bmp != null && src != null) {
            getLocationInWindow(selfLocation)
            src.getLocationInWindow(srcLocation)
            val dx = (selfLocation[0] - srcLocation[0]).toFloat()
            val dy = (selfLocation[1] - srcLocation[1]).toFloat()
            val sx = bmp.width / src.width.toFloat()
            val sy = bmp.height / src.height.toFloat()
            val left = (dx * sx).toInt().coerceIn(0, bmp.width)
            val top = (dy * sy).toInt().coerceIn(0, bmp.height)
            val right = ((dx + width) * sx).toInt().coerceIn(left, bmp.width)
            val bottom = ((dy + height) * sy).toInt().coerceIn(top, bmp.height)
            if (right > left && bottom > top) {
                val srcRect = Rect(left, top, right, bottom)
                canvas.drawBitmap(bmp, srcRect, RectF(0f, 0f, width.toFloat(), height.toFloat()), bitmapPaint)
            }
        }
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), tintPaint)
        if (showBorder) {
            val r = context.tideDp(cornerRadiusDp).toFloat()
            canvas.drawRoundRect(
                RectF(0.5f, 0.5f, width - 0.5f, height - 0.5f),
                r,
                r,
                borderPaint,
            )
        }
    }

    override fun onDetachedFromWindow() {
        clear()
        super.onDetachedFromWindow()
    }
}

internal fun Context.tideOutlineBackground(radiusDp: Int): GradientDrawable = GradientDrawable().apply {
    setColor(android.graphics.Color.TRANSPARENT)
    cornerRadius = tideDp(radiusDp).toFloat()
}
