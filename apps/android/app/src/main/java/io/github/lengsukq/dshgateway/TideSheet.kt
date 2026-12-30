package io.github.lengsukq.dshgateway

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.animation.AccelerateInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentDialog
import androidx.activity.OnBackPressedCallback
import androidx.core.view.ViewCompat
import androidx.core.view.doOnPreDraw

/**
 * A bottom sheet with a frosted functional surface and a firm, simple way out.
 * On Android 12+ the window itself contributes a backdrop blur; older devices
 * fall back to the translucent fill and hairline instead of faking legibility.
 */
internal class TideSheet(
    context: Context,
    title: CharSequence,
    private val heightFraction: Float = 0.86f,
) : ComponentDialog(context, R.style.TideDialogTheme) {
    val content: LinearLayout = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    val headerActions: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val titleView: TextView = context.tideText(title, 21f, R.color.text_primary, 700, lineSpacing = 1.15f)

    private val root = FrameLayout(context)
    private val scrim = View(context)
    private val panel = object : LinearLayout(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = minOf(MeasureSpec.getSize(widthMeasureSpec), context.tideDp(580))
            val available = MeasureSpec.getSize(heightMeasureSpec)
            val limit = maxOf(context.tideDp(360), (available * heightFraction).toInt())
            super.onMeasure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(minOf(available, limit), MeasureSpec.AT_MOST))
        }
    }
    private var closing = false

    init {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        setCanceledOnTouchOutside(true)
        setCancelable(true)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (!closing) closeAnimated()
            }
        })
        root.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        scrim.setBackgroundColor(context.tideColor(R.color.scrim))
        scrim.isClickable = true
        scrim.contentDescription = "关闭面板"
        scrim.setOnClickListener { closeAnimated() }
        root.addView(scrim, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        panel.orientation = LinearLayout.VERTICAL
        panel.clipToOutline = true
        panel.background = context.tideSheetSurface()
        panel.elevation = context.tideDp(8).toFloat()
        root.addView(panel, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
        ).apply {
            val gap = context.tideDp(10)
            setMargins(gap, gap, gap, gap)
        })

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.tideDp(22), context.tideDp(14), context.tideDp(14), context.tideDp(8))
        }
        ViewCompat.setAccessibilityHeading(titleView, true)
        header.addView(titleView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val largeText = context.resources.configuration.fontScale > 1.3f
        if (!largeText) header.addView(headerActions)
        val closeButton = context.tideIconButton(R.drawable.ic_panel_close, "关闭", sizeDp = 48).apply {
            background = context.tideRipple(R.color.surface_muted, 24, R.color.glass_stroke)
            setPadding(context.tideDp(10), context.tideDp(10), context.tideDp(10), context.tideDp(10))
        }
        closeButton.setOnClickListener { closeAnimated() }
        header.addView(closeButton, LinearLayout.LayoutParams(context.tideDp(48), context.tideDp(48)).apply {
            marginStart = context.tideDp(8)
        })
        panel.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        if (largeText) panel.addView(headerActions, LinearLayout.LayoutParams(-2, -2).apply {
            marginStart = context.tideDp(16)
        })
        val scroll = ScrollView(context).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false
            clipChildren = false
        }
        val contentPadding = context.tideDp(14)
        content.clipToPadding = false
        content.clipChildren = false
        content.setPadding(contentPadding, context.tideDp(4), contentPadding, context.tideDp(14))
        scroll.addView(content, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        panel.addView(scroll, LinearLayout.LayoutParams(-1, -2))
        panel.setPadding(0, 0, 0, context.tideDp(4))
        setContentView(root)
        window?.tideDialogWindow(root)
    }

    override fun show() {
        super.show()
        closing = false
        root.doOnPreDraw {
            if (!isShowing || closing) return@doOnPreDraw
            if (Tide.motionEnabled()) {
                panel.translationY = panel.height.toFloat()
                scrim.alpha = 0f
                panel.animate()
                    .translationY(0f)
                    .setDuration(300)
                    .setInterpolator(PathInterpolator(0.2f, 0.8f, 0.2f, 1f))
                    .start()
                scrim.animate().alpha(1f).setDuration(200).start()
            }
        }
    }

    fun closeAnimated() {
        if (closing) return
        closing = true
        if (!Tide.motionEnabled() || panel.height == 0) {
            dismiss()
            return
        }
        panel.animate()
            .translationY(panel.height.toFloat())
            .setDuration(200)
            .setInterpolator(AccelerateInterpolator())
            .withEndAction { if (isShowing) dismiss() }
            .start()
        scrim.animate().alpha(0f).setDuration(160).start()
    }
}
