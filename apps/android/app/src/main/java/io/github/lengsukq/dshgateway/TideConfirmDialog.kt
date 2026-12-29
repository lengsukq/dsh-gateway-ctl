package io.github.lengsukq.dshgateway

import android.app.Dialog
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.appcompat.widget.AppCompatButton
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat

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
    private var confirmed = false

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
        card.background = context.tideRounded(R.color.surface, 28, R.color.glass_stroke)
        card.clipToOutline = true
        card.elevation = context.tideDp(20).toFloat()
        card.setPadding(context.tideDp(22), context.tideDp(22), context.tideDp(22), context.tideDp(18))
        val title = context.tideText(heading, 20f, R.color.text_primary, 700, lineSpacing = 1.16f)
        ViewCompat.setAccessibilityHeading(title, true)
        card.addView(title)
        card.addView(context.tideText(message, 14.5f, R.color.text_secondary, 400, lineSpacing = 1.45f).apply {
            setPadding(0, context.tideDp(10), 0, 0)
        })
        val actions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(0, context.tideDp(22), 0, 0)
        }
        val cancel = context.confirmButton("取消", primary = false, destructive = false).apply {
            setOnClickListener { dismiss() }
        }
        val confirm = context.confirmButton(confirmLabel, primary = true, destructive = destructive).apply {
            setOnClickListener {
                confirmed = true
                dismiss()
                onConfirm()
            }
        }
        actions.addView(cancel)
        actions.addView(confirm, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            context.tideDp(46),
        ).apply { marginStart = context.tideDp(8) })
        card.addView(actions)
        root.addView(card, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER,
        ).apply {
            val margin = context.tideDp(24)
            setMargins(margin, 0, margin, 0)
        })
        setContentView(root)
        val night = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setDimAmount(0f)
            addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            statusBarColor = Color.TRANSPARENT
            navigationBarColor = Color.TRANSPARENT
            if (Build.VERSION.SDK_INT >= 31) {
                setBackgroundBlurRadius(context.tideDp(20))
            }
            WindowCompat.getInsetsController(this, root).apply {
                isAppearanceLightStatusBars = !night
                isAppearanceLightNavigationBars = !night
            }
        }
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
            minHeight = tideDp(46)
            minimumHeight = tideDp(46)
            setPadding(tideDp(16), 0, tideDp(16), 0)
            typeface = tideTypeface(600)
            gravity = Gravity.CENTER
            when {
                primary && destructive -> {
                    background = tideRipple(R.color.status_error, 16, ripple = R.color.primary_ripple)
                    setTextColor(tideColor(R.color.on_brand))
                }
                primary -> {
                    background = tideRipple(R.color.brand, 16, ripple = R.color.primary_ripple)
                    setTextColor(tideColor(R.color.on_brand))
                }
                else -> {
                    background = tideRippleOnly(16)
                    setTextColor(tideColor(R.color.text_secondary))
                }
            }
        }
}
