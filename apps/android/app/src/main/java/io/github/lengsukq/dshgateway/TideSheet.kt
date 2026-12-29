package io.github.lengsukq.dshgateway

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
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
            background = context.tideRounded(R.color.divider, 2)
        }
        panel.addView(handle, LinearLayout.LayoutParams(context.tideDp(36), context.tideDp(4)).apply {
            topMargin = context.tideDp(10)
            gravity = Gravity.CENTER_HORIZONTAL
        })

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.tideDp(20), context.tideDp(10), context.tideDp(14), context.tideDp(10))
        }
        ViewCompat.setAccessibilityHeading(titleView, true)
        header.addView(titleView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(headerActions, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        val closeButton = context.tideIconButton(R.drawable.ic_panel_close, "关闭", sizeDp = 40).apply {
            background = context.tideRipple(R.color.surface_muted, 20, R.color.glass_stroke)
            setPadding(context.tideDp(10), context.tideDp(10), context.tideDp(10), context.tideDp(10))
        }
        closeButton.setOnClickListener { closeAnimated() }
        header.addView(closeButton, LinearLayout.LayoutParams(context.tideDp(40), context.tideDp(40)).apply {
            marginStart = context.tideDp(8)
        })
        panel.addView(header, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        val scroll = ScrollView(context).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false
            clipChildren = false
        }
        val contentPadding = context.tideDp(20)
        content.clipToPadding = false
        content.clipChildren = false
        content.setPadding(contentPadding, context.tideDp(4), contentPadding, context.tideDp(28))
        scroll.addView(content, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        panel.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        panel.setPadding(0, 0, 0, context.tideDp(4))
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
                setBackgroundBlurRadius(context.tideDp(24))
            }
            WindowCompat.getInsetsController(this, root).apply {
                isAppearanceLightStatusBars = !night
                isAppearanceLightNavigationBars = !night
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

    private fun sheetBackground(context: Context): Drawable {
        val radius = context.tideDp(Tide.SHEET_RADIUS).toFloat()
        val radii = floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f)
        val night = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        val baseColor = if (night) {
            if (Build.VERSION.SDK_INT >= 31) Color.argb(232, 11, 22, 30) else context.tideColor(R.color.page_background)
        } else {
            if (Build.VERSION.SDK_INT >= 31) Color.argb(240, 241, 246, 249) else context.tideColor(R.color.page_background)
        }
        val base = GradientDrawable().apply {
            setColor(baseColor)
            cornerRadii = radii
            setStroke(context.tideDp(1), context.tideColor(R.color.glass_stroke))
        }
        val sheen = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(
                if (night) Color.argb(30, 255, 255, 255) else Color.argb(135, 255, 255, 255),
                Color.TRANSPARENT,
            ),
        ).apply {
            cornerRadii = radii
        }
        return LayerDrawable(arrayOf(base, sheen)).apply {
            setLayerInset(1, 0, 0, 0, context.tideDp(120))
        }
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
