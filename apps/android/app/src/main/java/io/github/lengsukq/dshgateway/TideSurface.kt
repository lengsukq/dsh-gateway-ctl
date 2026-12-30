package io.github.lengsukq.dshgateway

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import androidx.annotation.ColorInt

/**
 * Milk glass with a single light source. The fill is deliberately not blurred:
 * it sits behind body copy, so legibility comes first. The glint travels only
 * around the top-left rim, which keeps the edge refined instead of luminous.
 */
internal class TideGlassPanelDrawable(
    private val cornerRadiusPx: Float,
    @ColorInt private val topColor: Int,
    @ColorInt private val bottomColor: Int,
    @ColorInt private val edgeColor: Int,
    @ColorInt private val glintColor: Int,
    private val strokeWidthPx: Float,
) : Drawable() {
    private val bounds = RectF()
    private val rimBounds = RectF()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = strokeWidthPx
    }
    private var drawableAlpha = 255
    private var colorFilter: ColorFilter? = null

    override fun draw(canvas: Canvas) {
        if (bounds.isEmpty) return
        if (fill.shader == null) {
            fill.shader = LinearGradient(
                bounds.left, bounds.top, bounds.right, bounds.bottom,
                topColor, bottomColor, Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRoundRect(bounds, cornerRadiusPx, cornerRadiusPx, fill)
        if (strokeWidthPx <= 0f) return
        rimBounds.set(bounds)
        rimBounds.inset(strokeWidthPx / 2f, strokeWidthPx / 2f)
        rim.shader = LinearGradient(
            bounds.left, bounds.top, bounds.right, bounds.bottom,
            intArrayOf(glintColor, edgeColor, edgeColor),
            floatArrayOf(0f, 0.42f, 1f), Shader.TileMode.CLAMP,
        )
        val radius = (cornerRadiusPx - strokeWidthPx / 2f).coerceAtLeast(0f)
        canvas.drawRoundRect(rimBounds, radius, radius, rim)
    }

    override fun onBoundsChange(bounds: android.graphics.Rect) {
        super.onBoundsChange(bounds)
        this.bounds.set(bounds)
    }

    override fun setAlpha(alpha: Int) {
        drawableAlpha = alpha
        fill.alpha = alpha
        rim.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        this.colorFilter = colorFilter
        fill.colorFilter = colorFilter
        rim.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Drawable")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
