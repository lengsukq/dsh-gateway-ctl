package io.github.lengsukq.dshgateway

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat

internal enum class GatewayTab(val label: String, val icon: Int) {
    WORKBENCH("工作台", R.drawable.ic_tab_workbench),
    SESSION("会话", R.drawable.ic_tab_session),
    SETTINGS("设置", R.drawable.ic_tab_settings),
}

internal class GatewayBottomBar(context: Context) : FrameLayout(context) {
    var onSelect: (GatewayTab) -> Unit = {}

    private val dock = FrameLayout(context)
    private val glass = TideGlassView(context)
    private val indicator = View(context)
    private val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
    }
    private val items = mutableMapOf<GatewayTab, LinearLayout>()
    private val iconViews = mutableMapOf<GatewayTab, ImageView>()
    private val labelViews = mutableMapOf<GatewayTab, TextView>()
    private val badges = mutableMapOf<GatewayTab, TextView>()
    private var selected = GatewayTab.WORKBENCH
    private var unread = 0
    private var indicatorPlaced = false
    fun setVertical(vertical: Boolean) {
        // The bottom dock fills its parent, which cuts off the shadow at the corners.
        dock.elevation = if (vertical) tideDp(6).toFloat() else 0f
        row.orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        items.values.forEach { item ->
            item.layoutParams = if (vertical) LinearLayout.LayoutParams(-1, 0, 1f)
                else LinearLayout.LayoutParams(0, -1, 1f)
        }
        indicatorPlaced = false
        updateDockBackground(if (vertical) 32 else Tide.DOCK_HEIGHT / 2)
    }

    init {
        setWillNotDraw(true)
        clipChildren = false
        clipToPadding = false
        dock.clipChildren = true
        dock.clipToOutline = true
        dock.clipToPadding = false
        addView(dock, LayoutParams(-1, -1))
        dock.addView(glass, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        ))
        indicator.background = context.tideRounded(R.color.accent_soft, 999, R.color.glass_stroke)
        indicator.alpha = 0.86f
        dock.addView(indicator, FrameLayout.LayoutParams(0, 0))
        row.setPadding(tideDp(5), tideDp(5), tideDp(5), tideDp(5))
        dock.addView(row, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        ))
        GatewayTab.entries.forEach { tab ->
            val item = buildItem(tab)
            items[tab] = item
            row.addView(item, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        }
        updateDockBackground(radiusDp = Tide.DOCK_HEIGHT / 2)
        updateColors()
        row.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> placeIndicator(false) }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        if (row.orientation == LinearLayout.HORIZONTAL) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            return
        }
        // Keep the rail inside the space left by the soft keyboard.
        val preferredHeight = tideDp(66) * items.size + row.paddingTop + row.paddingBottom
        val height = View.resolveSize(preferredHeight, heightMeasureSpec)
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
    }

    private fun buildItem(tab: GatewayTab): LinearLayout {
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            minimumHeight = tideDp(48)
            contentDescription = tab.label
            background = context.tideRippleOnly(24)
            setOnClickListener {
                onSelect(tab)
            }
        }
        val iconHolder = FrameLayout(context).apply {
            clipChildren = false
        }
        val icon = ImageView(context).apply {
            setImageResource(tab.icon)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        iconHolder.addView(icon, FrameLayout.LayoutParams(tideDp(22), tideDp(22), Gravity.CENTER))
        val badge = TextView(context).apply {
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 11f)
            setAutoSizeTextTypeUniformWithConfiguration(9, 11, 1, android.util.TypedValue.COMPLEX_UNIT_DIP)
            setTextColor(context.tideColor(R.color.on_brand))
            gravity = Gravity.CENTER
            includeFontPadding = false
            minWidth = tideDp(17)
            minimumWidth = tideDp(17)
            setPadding(tideDp(4), 0, tideDp(4), tideDp(1))
            background = context.tideRounded(R.color.brand, 9)
            maxLines = 1
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            visibility = View.GONE
        }
        iconHolder.addView(badge, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            tideDp(17),
            Gravity.TOP or Gravity.START,
        ).apply {
            topMargin = tideDp(1)
            marginStart = tideDp(49)
        })
        column.addView(iconHolder, LinearLayout.LayoutParams(tideDp(78), tideDp(26)))
        val label = TextView(context).apply {
            text = tab.label
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 12f)
            includeFontPadding = false
            gravity = Gravity.CENTER
            maxLines = 1
        }
        column.addView(label, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = tideDp(1) })
        iconViews[tab] = icon
        labelViews[tab] = label
        badges[tab] = badge
        return column
    }

    fun select(tab: GatewayTab) {
        if (selected == tab) {
            return
        }
        selected = tab
        updateColors()
        placeIndicator(animate = true)
    }

    fun setUnread(count: Int) {
        unread = count.coerceAtLeast(0)
        val badge = badges.getValue(GatewayTab.WORKBENCH)
        badge.visibility = if (unread > 0) View.VISIBLE else View.GONE
        badge.text = if (unread > 99) "99+" else unread.toString()
        items.getValue(GatewayTab.WORKBENCH).contentDescription =
            if (unread > 0) "工作台，$unread 条未读" else "工作台"
    }

    private fun updateDockBackground(radiusDp: Int) {
        dock.background = context.tideRounded(R.color.surface, radiusDp)
        glass.cornerRadiusDp = radiusDp
        glass.scheduleRefresh()
    }

    fun setBackdropSource(view: View?) {
        glass.source = view
        glass.scheduleRefresh()
    }

    fun requestBackdropRefresh() {
        if (glass.source != null) glass.scheduleRefresh()
    }

    private fun updateColors() {
        GatewayTab.entries.forEach { tab ->
            val active = tab == selected
            val color = context.tideColor(if (active) R.color.brand else R.color.text_secondary)
            iconViews.getValue(tab).imageTintList = ColorStateList.valueOf(color)
            labelViews.getValue(tab).apply {
                setTextColor(color)
                typeface = context.tideTypeface(if (active) 600 else 400)
            }
            items.getValue(tab).isSelected = active
            ViewCompat.setStateDescription(items.getValue(tab), if (active) "当前页面" else null)
        }
    }

    private fun placeIndicator(animate: Boolean) {
        if (indicator.visibility != View.VISIBLE) return
        val item = items.getValue(selected)
        if (item.width == 0 || item.height == 0) return
        val insetX = tideDp(12)
        val insetY = tideDp(7)
        val targetWidth = (item.width - insetX * 2).coerceAtLeast(tideDp(24))
        val targetHeight = (item.height - insetY * 2).coerceAtLeast(tideDp(24))
        val targetX = row.left + item.left + (item.width - targetWidth) / 2f
        val targetY = row.top + item.top + (item.height - targetHeight) / 2f
        val params = indicator.layoutParams as FrameLayout.LayoutParams
        if (params.width != targetWidth || params.height != targetHeight) {
            params.width = targetWidth
            params.height = targetHeight
            params.gravity = Gravity.TOP or Gravity.LEFT
            indicator.layoutParams = params
        }
        if (indicatorPlaced && animate && Tide.motionEnabled()) {
            indicator.animate()
                .translationX(targetX)
                .translationY(targetY)
                .setDuration(Tide.MOTION_EMPHASIS)
                .setInterpolator(PathInterpolator(0.2f, 0.7f, 0.2f, 1f))
                .start()
        } else {
            indicator.animate().cancel()
            indicator.translationX = targetX
            indicator.translationY = targetY
        }
        indicatorPlaced = true
    }

}
