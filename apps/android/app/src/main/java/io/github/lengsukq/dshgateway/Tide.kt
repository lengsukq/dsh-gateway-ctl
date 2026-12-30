package io.github.lengsukq.dshgateway

import android.animation.Animator
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.ColorInt
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.appcompat.widget.AppCompatButton
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The shared visual language for the native shell. Screens compose these
 * primitives instead of inventing per-page colours, radii or motion timings.
 */
internal object Tide {
    const val GUTTER = 20
    const val MAX_CONTENT_WIDTH_DP = 720
    const val HERO_RADIUS = 40
    const val CARD_RADIUS = 36
    const val TASK_RADIUS = 30
    const val SHEET_RADIUS = 40
    const val DOCK_HEIGHT = 72
    const val DOCK_GAP = 10
    const val COMPACT_GUTTER = 16
    const val MAX_DOCK_WIDTH_DP = 480
    const val MOTION_QUICK = 140L
    const val MOTION_STANDARD = 220L
    const val MOTION_ENTER = 280L
    const val MOTION_EMPHASIS = 360L

    fun motionEnabled(): Boolean = if (Build.VERSION.SDK_INT >= 26) {
        android.animation.ValueAnimator.areAnimatorsEnabled()
    } else true

    fun accentColor(context: Context, alpha: Int): Int =
        (ContextCompat.getColor(context, R.color.brand) and 0x00FFFFFF) or (alpha shl 24)
}

internal fun Context.tideDp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()
internal fun Context.tideDp(value: Float): Int = (value * resources.displayMetrics.density).roundToInt()
internal fun View.tideDp(value: Int): Int = context.tideDp(value)
internal fun View.tideDp(value: Float): Int = context.tideDp(value)

@ColorInt
internal fun View.tideColor(@ColorRes id: Int): Int = ContextCompat.getColor(context, id)
@ColorInt
internal fun Context.tideColor(@ColorRes id: Int): Int = ContextCompat.getColor(this, id)

internal fun Context.tideTypeface(weight: Int): Typeface = when {
    weight >= 700 -> Typeface.create("sans-serif", Typeface.BOLD)
    weight >= 600 -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
    weight >= 500 -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
    else -> Typeface.create("sans-serif", Typeface.NORMAL)
}

internal fun Context.tideText(
    value: CharSequence = "",
    sizeSp: Float = 15f,
    @ColorRes color: Int = R.color.text_primary,
    weight: Int = 400,
    maxLines: Int = Int.MAX_VALUE,
    lineSpacing: Float = 1.25f,
): TextView = TextView(this).apply {
    text = value
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
    setTextColor(tideColor(color))
    typeface = tideTypeface(weight)
    includeFontPadding = false
    if (maxLines != Int.MAX_VALUE) {
        this.maxLines = maxLines
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    setLineSpacing(0f, lineSpacing)
}

internal fun Context.tideDisplay(value: CharSequence) = tideText(value, 32f, R.color.text_primary, 700, lineSpacing = 1.08f).apply {
    ViewCompat.setAccessibilityHeading(this, true)
}
internal fun Context.tideTitle(value: CharSequence) = tideText(value, 22f, R.color.text_primary, 700, lineSpacing = 1.18f)
internal fun Context.tideHeadline(value: CharSequence) = tideText(value, 17f, R.color.text_primary, 600, lineSpacing = 1.2f)
internal fun Context.tideBody(value: CharSequence) = tideText(value, 15f, R.color.text_secondary, 400, lineSpacing = 1.35f)
internal fun Context.tideMeta(value: CharSequence) = tideText(value, 13f, R.color.text_secondary, 500)
internal fun Context.tideCaption(value: CharSequence) = tideText(value, 13f, R.color.text_secondary, 400)

internal fun Context.tideRounded(
    @ColorRes fill: Int,
    radiusDp: Int,
    @ColorRes stroke: Int? = null,
    strokeDp: Int = 1,
): GradientDrawable = GradientDrawable().apply {
    shape = GradientDrawable.RECTANGLE
    cornerRadius = tideDp(radiusDp).toFloat()
    setColor(tideColor(fill))
    if (stroke != null) setStroke(tideDp(strokeDp).coerceAtLeast(1), tideColor(stroke))
}

internal fun Context.tideRipple(
    @ColorRes fill: Int,
    radiusDp: Int,
    @ColorRes stroke: Int? = null,
    strokeDp: Int = 1,
    @ColorRes ripple: Int = R.color.outline_ripple,
): RippleDrawable {
    val content = tideRounded(fill, radiusDp, stroke, strokeDp)
    val mask = tideRounded(fill, radiusDp, stroke, strokeDp)
    return RippleDrawable(ColorStateList.valueOf(tideColor(ripple)), content, mask)
}

internal fun Context.tidePanel(radius: Int = Tide.CARD_RADIUS, interactive: Boolean = false): Drawable {
    val panel = TideGlassPanelDrawable(
        cornerRadiusPx = tideDp(radius).toFloat(),
        topColor = tideColor(R.color.card_top),
        bottomColor = tideColor(R.color.card_bottom),
        edgeColor = tideColor(R.color.glass_stroke),
        glintColor = tideColor(R.color.glass_highlight),
        strokeWidthPx = tideDp(1).toFloat(),
    )
    if (!interactive) return panel
    return RippleDrawable(ColorStateList.valueOf(tideColor(R.color.outline_ripple)), panel,
        tideRounded(android.R.color.white, radius))
}

internal fun Context.tideHeroBackground(): Drawable {
    val sea = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(
        tideColor(R.color.hero_start), tideColor(R.color.hero_end),
    )).apply {
        cornerRadius = tideDp(Tide.HERO_RADIUS).toFloat()
        setStroke(tideDp(1), 0x29FFFFFF)
    }
    return android.graphics.drawable.LayerDrawable(arrayOf(sea, getDrawable(R.drawable.sea_light)!!))
}

internal fun Context.tideIcon(
    @DrawableRes icon: Int,
    sizeDp: Int = 22,
    @ColorRes tint: Int = R.color.icon_secondary,
): ImageView = ImageView(this).apply {
    setImageResource(icon)
    imageTintList = ColorStateList.valueOf(tideColor(tint))
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    minimumWidth = tideDp(sizeDp)
    minimumHeight = tideDp(sizeDp)
    scaleType = ImageView.ScaleType.FIT_CENTER
}

internal fun Context.tideIconButton(
    @DrawableRes icon: Int,
    description: String,
    @ColorRes tint: Int = R.color.icon_secondary,
    sizeDp: Int = 48,
): ImageButton = ImageButton(this).apply {
    setImageResource(icon)
    imageTintList = ColorStateList.valueOf(tideColor(tint))
    contentDescription = description
    background = tidePanel(sizeDp / 2, interactive = true)
    setPadding(tideDp(12), tideDp(12), tideDp(12), tideDp(12))
    scaleType = ImageView.ScaleType.CENTER_INSIDE
    minimumWidth = tideDp(sizeDp)
    minimumHeight = tideDp(sizeDp)
}

internal fun Context.tideRippleOnly(
    radiusDp: Int,
    @ColorRes ripple: Int = R.color.outline_ripple,
): RippleDrawable {
    return RippleDrawable(ColorStateList.valueOf(tideColor(ripple)), null,
        tideRounded(android.R.color.white, radiusDp))
}

internal fun AppCompatButton.tideButtonSurface(primary: Boolean): AppCompatButton = apply {
    isAllCaps = false
    stateListAnimator = null
    backgroundTintList = null
    gravity = android.view.Gravity.CENTER
    includeFontPadding = false
    minHeight = context.tideDp(52)
    minimumHeight = context.tideDp(52)
    setPadding(context.tideDp(16), context.tideDp(10), context.tideDp(16), context.tideDp(10))
    textSize = 15f
    typeface = context.tideTypeface(600)
    if (primary) {
        setBackgroundResource(R.drawable.bg_button_primary)
        setTextColor(ContextCompat.getColorStateList(context, R.color.primary_button_content))
        compoundDrawableTintList = ContextCompat.getColorStateList(context, R.color.primary_button_content)
    } else {
        setBackgroundResource(R.drawable.bg_button_text)
        setTextColor(ContextCompat.getColorStateList(context, R.color.secondary_button_content))
        compoundDrawableTintList = ContextCompat.getColorStateList(context, R.color.secondary_button_content)
    }
}

internal fun Context.tidePrimaryButton(label: CharSequence, @DrawableRes icon: Int? = null): AppCompatButton =
    AppCompatButton(this).apply {
        text = label
        tideButtonSurface(primary = true)
        if (icon != null) {
            setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0)
            compoundDrawablePadding = tideDp(8)
        }
    }

internal fun Context.tideSecondaryButton(label: CharSequence, @DrawableRes icon: Int? = null): AppCompatButton =
    AppCompatButton(this).apply {
        text = label
        tideButtonSurface(primary = false)
        if (icon != null) {
            setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0)
            compoundDrawablePadding = tideDp(8)
        }
    }

/** A tiny press scale that never blocks scrolling and respects the system animation setting. */
internal fun View.tidePressScale(scale: Float = 0.97f): View = apply {
    if (!Tide.motionEnabled()) return@apply
    setOnTouchListener { view, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                view.animate().cancel()
                view.animate()
                    .scaleX(scale)
                    .scaleY(scale)
                    .setDuration(90)
                    .setInterpolator(DecelerateInterpolator())
                    .start()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                view.animate().scaleX(1f).scaleY(1f).setDuration(160).start()
            }
        }
        false
    }
}

internal fun View.tideEnterFromBelow(delayMs: Long = 0, offsetDp: Float = 10f): View = apply {
    if (!Tide.motionEnabled()) return@apply
    alpha = 0f
    translationY = tideDp(offsetDp).toFloat()
    animate()
        .alpha(1f)
        .translationY(0f)
        .setStartDelay(delayMs)
        .setDuration(Tide.MOTION_STANDARD)
        .setInterpolator(PathInterpolator(0.2f, 0f, 0f, 1f))
        .start()
}

internal fun View.tideFadeIn(delayMs: Long = 0): View = apply {
    if (!Tide.motionEnabled()) return@apply
    alpha = 0f
    animate().alpha(1f).setStartDelay(delayMs).setDuration(Tide.MOTION_QUICK).start()
}

internal fun View.tideFadeVisibility(show: Boolean) {
    if (show) {
        visibility = View.VISIBLE
        tideFadeIn()
    } else {
        animate().alpha(0f).setDuration(Tide.MOTION_QUICK).withEndAction { visibility = View.GONE }.start()
        if (!Tide.motionEnabled()) visibility = View.GONE
    }
}

internal fun View.tideMargins(top: Int = 0, bottom: Int = 0, start: Int = 0, end: Int = 0): View {
    val params = layoutParams
    if (params is ViewGroup.MarginLayoutParams) {
        params.topMargin = context.tideDp(top)
        params.bottomMargin = context.tideDp(bottom)
        params.marginStart = context.tideDp(start)
        params.marginEnd = context.tideDp(end)
        layoutParams = params
    }
    return this
}

internal fun View.tideWidth(widthDp: Int? = null, heightDp: Int? = null, weight: Float = 0f): View {
    val params = layoutParams ?: LinearLayout.LayoutParams(
        if (widthDp == null) ViewGroup.LayoutParams.MATCH_PARENT else context.tideDp(widthDp),
        if (heightDp == null) ViewGroup.LayoutParams.WRAP_CONTENT else context.tideDp(heightDp),
    )
    if (params is LinearLayout.LayoutParams) {
        params.width = if (widthDp == null) ViewGroup.LayoutParams.MATCH_PARENT else context.tideDp(widthDp)
        params.height = if (heightDp == null) ViewGroup.LayoutParams.WRAP_CONTENT else context.tideDp(heightDp)
        params.weight = weight
        layoutParams = params
    }
    return this
}

internal fun LinearLayout.tideAdd(
    view: View,
    top: Int = 0,
    bottom: Int = 0,
    start: Int = 0,
    end: Int = 0,
    weight: Float = 0f,
    widthDp: Int? = null,
    heightDp: Int? = null,
): View {
    val params = LinearLayout.LayoutParams(
        if (widthDp == null) ViewGroup.LayoutParams.MATCH_PARENT else context.tideDp(widthDp),
        if (heightDp == null) ViewGroup.LayoutParams.WRAP_CONTENT else context.tideDp(heightDp),
        weight,
    ).apply {
        topMargin = context.tideDp(top)
        bottomMargin = context.tideDp(bottom)
        marginStart = context.tideDp(start)
        marginEnd = context.tideDp(end)
    }
    addView(view, params)
    return view
}

/**
 * Caps a content column at the desktop-ish reading width. On a phone the column
 * gets the full width; on a tablet it stays centred instead of stretching.
 */
internal class TideColumn(context: Context) : LinearLayout(context) {
    init {
        orientation = VERTICAL
        clipToPadding = false
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val mode = MeasureSpec.getMode(widthMeasureSpec)
        val size = MeasureSpec.getSize(widthMeasureSpec)
        val max = tideDp(Tide.MAX_CONTENT_WIDTH_DP)
        val measured = if (mode == MeasureSpec.UNSPECIFIED) max else min(size, max)
        val spec = MeasureSpec.makeMeasureSpec(measured, if (mode == MeasureSpec.UNSPECIFIED) MeasureSpec.UNSPECIFIED else MeasureSpec.EXACTLY)
        super.onMeasure(spec, heightMeasureSpec)
    }
}

/** A standard full-height scroll surface with page gutters and a centred content column. */
internal class TidePage(context: Context, private val paddingTopDp: Int = 20) : FrameLayout(context) {
    var onScrollChanged: (scrollY: Int, deltaY: Int) -> Unit = { _, _ -> }
    val scroll: android.widget.ScrollView = android.widget.ScrollView(context).apply {
        isFillViewport = true
        isVerticalScrollBarEnabled = false
        clipToPadding = false
        overScrollMode = View.OVER_SCROLL_NEVER
    }
    val column: TideColumn = TideColumn(context).apply {
        val gutter = if (resources.configuration.screenWidthDp <= 320) Tide.COMPACT_GUTTER else Tide.GUTTER
        setPadding(tideDp(gutter), tideDp(paddingTopDp), tideDp(gutter), tideDp(104))
    }
    private val scroller: FrameLayout = FrameLayout(context).apply {
        addView(column, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            android.view.Gravity.CENTER_HORIZONTAL,
        ))
    }
    private var collapsedHeader: FrameLayout? = null
    private var headerGlass: TideGlassView? = null
    private var headerShown = false

    init {
        addView(scroll, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        scroll.addView(scroller, android.widget.FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ))
        clipChildren = false
        scroll.setOnScrollChangeListener { _, _, scrollY, _, oldScrollY ->
            onScrollChanged(scrollY, scrollY - oldScrollY)
            val show = scrollY > tideDp(96)
            if (show != headerShown) {
                headerShown = show
                collapsedHeader?.let { bar ->
                    bar.visibility = View.VISIBLE
                    if (Tide.motionEnabled()) {
                        bar.animate().cancel()
                        bar.animate()
                            .alpha(if (show) 1f else 0f)
                            .translationY(if (show) 0f else -tideDp(10).toFloat())
                            .setDuration(Tide.MOTION_QUICK)
                            .withEndAction { if (!headerShown) bar.visibility = View.INVISIBLE }
                            .start()
                    } else {
                        bar.alpha = if (show) 1f else 0f
                        bar.translationY = if (show) 0f else -tideDp(10).toFloat()
                        bar.visibility = if (show) View.VISIBLE else View.INVISIBLE
                    }
                }
            }
            if (headerShown) headerGlass?.scheduleRefresh()
        }
    }

    /** Reveals a compact title bar once the large page title has scrolled out of view. */
    fun attachCollapsedHeader(title: String) {
        if (collapsedHeader != null) return
        val bar = FrameLayout(context).apply {
            clipToOutline = true
            background = context.tideRounded(R.color.surface, Tide.TASK_RADIUS)
            isClickable = true
            contentDescription = "$title，返回顶部"
            setOnClickListener {
                if (Tide.motionEnabled()) scroll.smoothScrollTo(0, 0) else scroll.scrollTo(0, 0)
            }
            elevation = tideDp(3).toFloat()
            alpha = 0f
            visibility = View.INVISIBLE
            translationY = -tideDp(10).toFloat()
        }
        val glass = TideGlassView(context).apply {
            source = scroll
            cornerRadiusDp = Tide.TASK_RADIUS
        }
        bar.addView(glass, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        bar.addView(context.tideText(title, 16f, R.color.text_primary, 600).apply {
            setPadding(tideDp(32), 0, tideDp(32), 0)
        }, LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            android.view.Gravity.CENTER,
        ))
        addView(bar, LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            tideDp(52),
            android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL,
        ).apply { setMargins(tideDp(18), tideDp(6), tideDp(18), 0) })
        collapsedHeader = bar
        headerGlass = glass
    }
}

internal fun ViewGroup.removeAllTideViews() {
    removeAllViews()
}

internal fun View.setTideVisible(visible: Boolean) {
    if (visible) {
        visibility = View.VISIBLE
    } else {
        visibility = View.GONE
    }
}
