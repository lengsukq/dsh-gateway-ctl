package io.github.lengsukq.dshgateway

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.view.animation.AccelerateInterpolator
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentDialog
import androidx.activity.OnBackPressedCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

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
    private val panel = LinearLayout(context)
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
        panel.background = sheetBackground(context)
        panel.elevation = context.tideDp(18).toFloat()
        root.addView(panel, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM,
        ))

        val handle = View(context).apply {
            background = context.tideRounded(R.color.border, 2)
        }
        panel.addView(handle, LinearLayout.LayoutParams(context.tideDp(36), context.tideDp(4)).apply {
            topMargin = context.tideDp(12)
            gravity = Gravity.CENTER_HORIZONTAL
        })

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.tideDp(20), context.tideDp(12), context.tideDp(10), context.tideDp(10))
        }
        ViewCompat.setAccessibilityHeading(titleView, true)
        header.addView(titleView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(headerActions, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val closeButton = context.tideIconButton(R.drawable.ic_panel_close, "关闭")
        closeButton.setOnClickListener { closeAnimated() }
        header.addView(closeButton, LinearLayout.LayoutParams(context.tideDp(44), context.tideDp(44)).apply {
            marginStart = context.tideDp(4)
        })
        panel.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val scroll = ScrollView(context).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false
        }
        val contentPadding = context.tideDp(20)
        content.setPadding(0, context.tideDp(4), 0, context.tideDp(24))
        scroll.addView(content, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        panel.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply {
            marginStart = context.tideDp(0)
            marginEnd = context.tideDp(0)
        })
        panel.setPadding(0, 0, 0, context.tideDp(8))
        setContentView(root)
        window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setDimAmount(0f)
            addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            statusBarColor = Color.TRANSPARENT
            navigationBarColor = Color.TRANSPARENT
            if (Build.VERSION.SDK_INT >= 31) {
                setBackgroundBlurRadius(context.tideDp(18))
            }
        }
        WindowCompat.setDecorFitsSystemWindows(window!!, false)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        setOnDismissListener {
            // Nothing is held by this dialog beyond its view tree.
        }
    }

    private fun sheetBackground(context: Context): GradientDrawable =
        GradientDrawable().apply {
            setColor(context.tideColor(R.color.surface))
            cornerRadii = floatArrayOf(
                context.tideDp(Tide.SHEET_RADIUS).toFloat(), context.tideDp(Tide.SHEET_RADIUS).toFloat(),
                context.tideDp(Tide.SHEET_RADIUS).toFloat(), context.tideDp(Tide.SHEET_RADIUS).toFloat(),
                0f, 0f, 0f, 0f,
            )
            setStroke(context.tideDp(1), context.tideColor(R.color.glass_stroke))
        }

    override fun show() {
        super.show()
        closing = false
        root.post {
            if (!isShowing || closing) return@post
            val targetHeight = (root.height * heightFraction).toInt().coerceAtLeast(context.tideDp(320))
            val params = panel.layoutParams
            params.height = targetHeight
            panel.layoutParams = params
            if (Tide.motionEnabled()) {
                panel.translationY = targetHeight.toFloat()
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
