package io.github.lengsukq.dshgateway

import android.app.Dialog
import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.appcompat.widget.AppCompatButton
import androidx.core.view.ViewCompat
import android.widget.ScrollView

/** One confirmable decision, with a clear cancel and a verb on the confirming button. */
internal class TideConfirmDialog(
    context: Context,
    private val heading: String,
    private val message: String,
    private val confirmLabel: String,
    private val destructive: Boolean = false,
    private val onConfirm: () -> Unit,
) : Dialog(context, R.style.TideDialogTheme) {
    private val card = LinearLayout(context)
    private val scrim = View(context)

    init {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        setCancelable(true)
        setCanceledOnTouchOutside(false)
        val root = FrameLayout(context)
        scrim.setBackgroundColor(context.tideColor(R.color.scrim))
        scrim.setOnClickListener { dismiss() }
        root.addView(scrim, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        ))
        card.orientation = LinearLayout.VERTICAL
        card.background = context.tideSheetSurface()
        card.clipToOutline = true
        card.elevation = context.tideDp(8).toFloat()
        card.setPadding(context.tideDp(22), context.tideDp(22), context.tideDp(22), context.tideDp(18))
        val title = context.tideText(heading, 20f, R.color.text_primary, 700, lineSpacing = 1.16f)
        ViewCompat.setAccessibilityHeading(title, true)
        card.addView(title)
        card.addView(context.tideText(message, 14.5f, R.color.text_secondary, 400, lineSpacing = 1.45f).apply {
            setPadding(0, context.tideDp(10), 0, 0)
        })
        val actions = LinearLayout(context).apply {
            orientation = if (resources.configuration.fontScale > 1.25f) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(0, context.tideDp(22), 0, 0)
        }
        val cancel = context.confirmButton("取消", primary = false, destructive = false).apply {
            setOnClickListener { dismiss() }
        }
        val confirm = context.confirmButton(confirmLabel, primary = true, destructive = destructive).apply {
            setOnClickListener {
                dismiss()
                onConfirm()
            }
        }
        if (actions.orientation == LinearLayout.VERTICAL) {
            actions.addView(confirm, LinearLayout.LayoutParams(-1, -2))
            actions.addView(cancel, LinearLayout.LayoutParams(-1, -2))
        } else {
            actions.addView(cancel, LinearLayout.LayoutParams(0, -2, 1f))
            actions.addView(confirm, LinearLayout.LayoutParams(0, -2, 1.5f))
        }
        card.addView(actions)
        val scroll = ScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            addView(card)
        }
        root.addView(scroll, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER).apply {
            val margin = context.tideDp(22)
            setMargins(margin, margin, margin, margin)
        })
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val width = (root.width - root.paddingLeft - root.paddingRight - context.tideDp(44))
                .coerceIn(0, context.tideDp(440))
            if (scroll.layoutParams.width != width) scroll.layoutParams = scroll.layoutParams.apply { this.width = width }
        }
        setContentView(root)
        window?.tideDialogWindow(root)
        card.alpha = 0f
        card.scaleX = 0.96f
        card.scaleY = 0.96f
    }

    override fun show() {
        super.show()
        scrim.alpha = 0f
        scrim.animate().alpha(1f).setDuration(180).start()
        if (Tide.motionEnabled()) {
            card.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(240)
                .setInterpolator(PathInterpolator(0.2f, 0.8f, 0.2f, 1f))
                .start()
        } else {
            card.alpha = 1f
            card.scaleX = 1f
            card.scaleY = 1f
        }
    }

    private fun Context.confirmButton(label: String, primary: Boolean, destructive: Boolean): AppCompatButton =
        AppCompatButton(this).apply {
            text = label
            textSize = 15f
            isAllCaps = false
            stateListAnimator = null
            includeFontPadding = false
            minHeight = tideDp(48)
            minimumHeight = tideDp(48)
            setPadding(tideDp(10), tideDp(8), tideDp(10), tideDp(8))
            typeface = tideTypeface(600)
            gravity = Gravity.CENTER
            when {
                primary && destructive -> {
                    background = tideRipple(R.color.status_error, 24, ripple = R.color.primary_ripple)
                    setTextColor(tideColor(R.color.on_brand))
                }
                primary -> {
                    background = tideRipple(R.color.brand, 24, ripple = R.color.primary_ripple)
                    setTextColor(tideColor(R.color.on_brand))
                }
                else -> {
                    background = tideRippleOnly(24)
                    setTextColor(tideColor(R.color.text_secondary))
                }
            }
        }
}
