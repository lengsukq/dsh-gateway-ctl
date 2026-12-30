package io.github.lengsukq.dshgateway

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.util.Log
import android.view.View

/** Capture only the strip beneath a floating control, never the whole page. */
internal class TideGlassView(context: Context) : View(context) {
    var source: View? = null
        set(value) {
            if (field === value) return
            field = value
            snapshot = null
            invalidate()
            scheduleRefresh()
        }
    var cornerRadiusDp: Int = 0
    private var sample: Bitmap? = null
    private var snapshot: Bitmap? = null
    private var pixelsA: IntArray? = null
    private var pixelsB: IntArray? = null
    private var pending = false
    private val refresh = Runnable {
        pending = false
        if (isShown) captureBackdrop()
    }
    private val filter = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = resources.displayMetrics.density
        color = context.tideColor(R.color.glass_stroke)
    }
    private val sourcePosition = IntArray(2)
    private val position = IntArray(2)
    private val bounds = RectF()
    private val clipPath = Path()
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val base = context.tideColor(R.color.surface)
    private val tint = context.tideColor(R.color.glass_fill)

    fun scheduleRefresh() {
        if (pending || source == null || !isAttachedToWindow) return
        pending = true
        postOnAnimationDelayed(refresh, 32)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        sample = null
        snapshot = null
        pixelsA = null
        pixelsB = null
        scheduleRefresh()
    }

    private fun captureBackdrop() {
        val page = source ?: return
        if (width == 0 || height == 0 || !page.isShown) return
        getLocationInWindow(position)
        page.getLocationInWindow(sourcePosition)
        val x = position[0] - sourcePosition[0]
        val y = position[1] - sourcePosition[1]
        if (x >= page.width || x + width <= 0 || y >= page.height || y + height <= 0) return
        try {
            // Sample only this visible strip. A small separable blur gives the
            // same softness as a full-resolution pass for a fraction of the cost.
            val step = tideDp(3).coerceAtLeast(1)
            val strip = sample ?: Bitmap.createBitmap((width / step).coerceAtLeast(2),
                (height / step).coerceAtLeast(2), Bitmap.Config.ARGB_8888).also { sample = it }
            strip.eraseColor(base)
            val canvas = Canvas(strip)
            canvas.scale(strip.width.toFloat() / width, strip.height.toFloat() / height)
            canvas.translate(-(x + page.scrollX).toFloat(), -(y + page.scrollY).toFloat())
            page.draw(canvas)
            val blurred = snapshot ?: Bitmap.createBitmap(strip.width, strip.height,
                Bitmap.Config.ARGB_8888).also { snapshot = it }
            blurStrip(strip, blurred)
        } catch (error: RuntimeException) {
            // Some hardware-only drawables can't be rendered on a software canvas.
            Log.w("TideGlass", "Using solid backdrop for this page", error)
            source = null
        }
        invalidate()
    }

    private fun blurStrip(source: Bitmap, target: Bitmap) {
        val width = source.width
        val height = source.height
        val size = width * height
        val a = pixelsA?.takeIf { it.size == size } ?: IntArray(size).also { pixelsA = it }
        val b = pixelsB?.takeIf { it.size == size } ?: IntArray(size).also { pixelsB = it }
        source.getPixels(a, 0, width, 0, 0, width, height)
        val radius = (width / 22).coerceIn(3, 10)
        repeat(2) {
            blurHorizontal(a, b, width, height, radius)
            blurVertical(b, a, width, height, radius)
        }
        target.setPixels(a, 0, width, 0, 0, width, height)
    }

    private fun blurHorizontal(
        source: IntArray,
        target: IntArray,
        width: Int,
        height: Int,
        radius: Int,
    ) {
        val window = radius * 2 + 1
        for (y in 0 until height) {
            val row = y * width
            var red = 0
            var green = 0
            var blue = 0
            for (offset in -radius..radius) {
                val color = source[row + offset.coerceIn(0, width - 1)]
                red += (color shr 16) and 0xFF
                green += (color shr 8) and 0xFF
                blue += color and 0xFF
            }
            for (x in 0 until width) {
                target[row + x] = (0xFF shl 24) or
                    ((red / window) shl 16) or
                    ((green / window) shl 8) or
                    (blue / window)
                val outgoing = source[row + (x - radius).coerceIn(0, width - 1)]
                val incoming = source[row + (x + radius + 1).coerceIn(0, width - 1)]
                red += ((incoming shr 16) and 0xFF) - ((outgoing shr 16) and 0xFF)
                green += ((incoming shr 8) and 0xFF) - ((outgoing shr 8) and 0xFF)
                blue += (incoming and 0xFF) - (outgoing and 0xFF)
            }
        }
    }

    private fun blurVertical(
        source: IntArray,
        target: IntArray,
        width: Int,
        height: Int,
        radius: Int,
    ) {
        val window = radius * 2 + 1
        for (x in 0 until width) {
            var red = 0
            var green = 0
            var blue = 0
            for (offset in -radius..radius) {
                val color = source[offset.coerceIn(0, height - 1) * width + x]
                red += (color shr 16) and 0xFF
                green += (color shr 8) and 0xFF
                blue += color and 0xFF
            }
            for (y in 0 until height) {
                val index = y * width + x
                target[index] = (0xFF shl 24) or
                    ((red / window) shl 16) or
                    ((green / window) shl 8) or
                    (blue / window)
                val outgoing = source[(y - radius).coerceIn(0, height - 1) * width + x]
                val incoming = source[(y + radius + 1).coerceIn(0, height - 1) * width + x]
                red += ((incoming shr 16) and 0xFF) - ((outgoing shr 16) and 0xFF)
                green += ((incoming shr 8) and 0xFF) - ((outgoing shr 8) and 0xFF)
                blue += (incoming and 0xFF) - (outgoing and 0xFF)
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        bounds.set(0f, 0f, width.toFloat(), height.toFloat())
        val radius = tideDp(cornerRadiusDp).toFloat()
        clipPath.reset()
        clipPath.addRoundRect(bounds, radius, radius, Path.Direction.CW)
        val save = canvas.save()
        canvas.clipPath(clipPath)
        val image = snapshot
        if (image == null) {
            fillPaint.color = base
            canvas.drawRect(bounds, fillPaint)
        } else {
            canvas.drawBitmap(image, null, bounds, filter)
        }
        fillPaint.color = tint
        canvas.drawRect(bounds, fillPaint)
        canvas.restoreToCount(save)
        bounds.inset(border.strokeWidth / 2, border.strokeWidth / 2)
        val borderRadius = (radius - border.strokeWidth / 2).coerceAtLeast(0f)
        canvas.drawRoundRect(bounds, borderRadius, borderRadius, border)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(refresh)
        pending = false
        sample = null
        snapshot = null
        pixelsA = null
        pixelsB = null
        super.onDetachedFromWindow()
    }
}

internal fun Context.tideOutlineBackground(radiusDp: Int): GradientDrawable = GradientDrawable().apply {
    setColor(android.graphics.Color.TRANSPARENT)
    cornerRadius = tideDp(radiusDp).toFloat()
}
