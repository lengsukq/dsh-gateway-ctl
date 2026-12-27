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
    CONNECTION("连接", R.drawable.ic_tab_connection),
    SETTINGS("设置", R.drawable.ic_tab_settings),
}

/**
 * A compact, floating, frosted dock. It is a navigation layer, not a toolbar:
 * it never carries actions, and it can fold down to the current destination
 * while content is being scrolled.
 */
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
    private var minimized = false
    private var unread = 0
    private var indicatorPlaced = false
    private var indicatorX = 0f
    private var indicatorWidth = 0

    init {
        setWillNotDraw(true)
        clipChildren = false
        clipToPadding = false
        dock.layoutParams = LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            tideDp(Tide.DOCK_HEIGHT),
            Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM,
        ).apply {
            marginStart = tideDp(16)
            marginEnd = tideDp(16)
            bottomMargin = tideDp(10)
        }
        dock.clipChildren = true
        dock.clipToOutline = true
        dock.clipToPadding = false
        dock.elevation = tideDp(10).toFloat()
        addView(dock, LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM,
        ))
        dock.addView(glass, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        ))
        indicator.background = context.tideRounded(R.color.accent_soft, 23)
        indicator.alpha = 0.92f
        dock.addView(indicator, FrameLayout.LayoutParams(0, 46))
        row.setPadding(tideDp(3), tideDp(3), tideDp(3), tideDp(3))
        dock.addView(row, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        ))
        GatewayTab.entries.forEach { tab ->
            val item = buildItem(tab)
            items[tab] = item
            row.addView(item, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        }
        updateDockBackground(radiusDp = 27)
        updateColors(animate = false)
        addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> placeIndicator(false) }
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
                if (minimized) {
                    setMinimized(false)
                } else {
                    select(tab)
                    onSelect(tab)
                }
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
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 9.5f)
            setTextColor(context.tideColor(R.color.on_brand))
            gravity = Gravity.CENTER
            includeFontPadding = false
            minWidth = tideDp(15)
            minimumWidth = tideDp(15)
            setPadding(tideDp(4), 0, tideDp(4), tideDp(1))
            background = context.tideRounded(R.color.brand, 9)
            visibility = View.GONE
        }
        iconHolder.addView(badge, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            tideDp(15),
            Gravity.TOP or Gravity.END,
        ).apply {
            topMargin = tideDp(-1)
            marginEnd = tideDp(-5)
        })
        column.addView(iconHolder, LinearLayout.LayoutParams(tideDp(34), tideDp(26)))
        val label = TextView(context).apply {
            text = tab.label
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 11f)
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
        updateColors(animate = true)
        placeIndicator(animate = true)
    }

    fun setMinimized(value: Boolean) {
        if (minimized == value) return
        minimized = value
        GatewayTab.entries.forEach { tab ->
            items.getValue(tab).visibility = if (!minimized || tab == selected) View.VISIBLE else View.GONE
            if (!minimized) {
                (items.getValue(tab).layoutParams as LinearLayout.LayoutParams).apply {
                    width = 0
                    weight = 1f
                }
            }
        }
        if (minimized) {
            val item = items.getValue(selected)
            (item.layoutParams as LinearLayout.LayoutParams).apply {
                width = ViewGroup.LayoutParams.WRAP_CONTENT
                weight = 0f
            }
            item.setPadding(tideDp(16), 0, tideDp(16), 0)
        } else {
            GatewayTab.entries.forEach { tab ->
                items.getValue(tab).setPadding(0, 0, 0, 0)
            }
        }
        val params = dock.layoutParams as LayoutParams
        params.width = if (minimized) tideDp(132) else ViewGroup.LayoutParams.MATCH_PARENT
        params.height = tideDp(if (minimized) 42 else Tide.DOCK_HEIGHT)
        params.gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
        params.marginStart = tideDp(if (minimized) 0 else 16)
        params.marginEnd = tideDp(if (minimized) 0 else 16)
        dock.layoutParams = params
        if (minimized) {
            indicator.visibility = View.GONE
            row.setPadding(0, 0, 0, 0)
        } else {
            indicator.visibility = View.VISIBLE
            row.setPadding(tideDp(3), tideDp(3), tideDp(3), tideDp(3))
        }
        updateDockBackground(radiusDp = if (minimized) 21 else 27)
        updateColors(animate = false)
        if (minimized && !Tide.motionEnabled()) {
            invalidate()
        } else if (Tide.motionEnabled()) {
            dock.alpha = 0.86f
            dock.animate().alpha(1f).setDuration(Tide.MOTION_QUICK).start()
        }
        if (!minimized) {
            dock.post { placeIndicator(false) }
        }
        dock.post { glass.scheduleRefresh(24) }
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
        dock.background = context.tideOutlineBackground(radiusDp)
        glass.cornerRadiusDp = radiusDp
        glass.showBorder = true
        glass.scheduleRefresh(24)
    }

    fun setBackdropSource(view: View?) {
        glass.source = view
        glass.scheduleRefresh(24)
    }

    fun requestBackdropRefresh() {
        if (glass.source != null) glass.scheduleRefresh(56)
    }

    private fun updateColors(animate: Boolean) {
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
        if (item.width == 0 || row.width == 0) {
            dock.post { placeIndicator(false) }
            return
        }
        val targetWidth = (item.width - tideDp(6)).coerceAtLeast(tideDp(24))
        val targetX = row.left + item.left + (item.width - targetWidth) / 2f
        val params = indicator.layoutParams as FrameLayout.LayoutParams
        params.height = row.height - row.paddingTop - row.paddingBottom
        params.topMargin = row.top + row.paddingTop
        params.gravity = Gravity.TOP or Gravity.START
        if (params.width != targetWidth) {
            params.width = targetWidth
        }
        indicator.layoutParams = params
        if (!indicatorPlaced) {
            indicatorPlaced = true
            indicatorWidth = targetWidth
            indicatorX = targetX
            indicator.translationX = targetX
            return
        }
        if (animate && Tide.motionEnabled()) {
            indicator.animate()
                .translationX(targetX)
                .setDuration(Tide.MOTION_EMPHASIS)
                .setInterpolator(PathInterpolator(0.2f, 0.7f, 0.2f, 1f))
                .start()
        } else {
            indicator.animate().cancel()
            indicator.translationX = targetX
        }
        indicatorX = targetX
        indicatorWidth = targetWidth
    }

}
