package io.github.lengsukq.dshgateway

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat

/**
 * A compact, scrollable segmented filter. Selection is carried by a shared
 * sliding indicator, so the filter row reads as one control instead of four
 * unrelated buttons.
 */
internal class TideSegmentedControl(context: Context) : HorizontalScrollView(context) {
    var onSelected: (Int) -> Unit = {}
    private val frame = FrameLayout(context)
    private val row = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(tideDp(3), tideDp(3), tideDp(3), tideDp(3))
    }
    private val indicator = View(context)
    private val items = mutableListOf<TextView>()
    private var selected = -1
    private var indicatorPlaced = false

    init {
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        isFillViewport = true
        clipToOutline = true
        background = context.tidePanel(Tide.TASK_RADIUS - 8)
        frame.layoutParams = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT)
        indicator.background = context.tideRounded(R.color.brand, Tide.TASK_RADIUS - 12)
        frame.addView(indicator, FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT))
        frame.addView(row, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
            Gravity.CENTER_HORIZONTAL,
        ))
        addView(frame, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
        row.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> placeIndicator(false) }
    }

    fun setLabels(labels: List<String>) {
        if (items.isEmpty()) {
            labels.indices.forEach { index ->
                val item = context.tideText("", 13f, R.color.text_secondary, 500).apply {
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    isClickable = true
                    isFocusable = true
                    minHeight = tideDp(48)
                    setPadding(tideDp(9), 0, tideDp(9), 0)
                    background = context.tideRippleOnly(Tide.TASK_RADIUS - 12)
                    setOnClickListener {
                        setSelectedIndex(index, notify = true)
                    }
                }
                items += item
                row.addView(item, LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ))
            }
        }
        labels.forEachIndexed { index, label ->
            val item = items[index]
            if (item.text != label) item.text = label
        }
        if (selected < 0 && items.isNotEmpty()) setSelectedIndex(0)
    }

    fun setSelectedIndex(index: Int, notify: Boolean = false) {
        val clamped = index.coerceIn(0, (items.size - 1).coerceAtLeast(0))
        if (selected == clamped && !notify) return
        selected = clamped
        items.forEachIndexed { i, item ->
            val active = i == clamped
            item.setTextColor(context.tideColor(if (active) R.color.on_brand else R.color.text_secondary))
            item.typeface = context.tideTypeface(if (active) 600 else 500)
            item.isSelected = active
            ViewCompat.setStateDescription(item, if (active) "已选择" else null)
        }
        placeIndicator(true)
        if (notify) onSelected(clamped)
    }

    private fun placeIndicator(animate: Boolean) {
        val item = items.getOrNull(selected) ?: return
        if (item.width == 0 || frame.height == 0) {
            return
        }
        val targetX = row.left + item.left.toFloat()
        val targetWidth = item.width
        val params = indicator.layoutParams as FrameLayout.LayoutParams
        params.width = targetWidth
        params.height = (frame.height - tideDp(6)).coerceAtLeast(1)
        params.topMargin = tideDp(3)
        params.gravity = Gravity.TOP or Gravity.START
        indicator.layoutParams = params
        if (animate) {
            val left = targetX.toInt()
            val offset = left + targetWidth / 2 - width / 2
            if (Tide.motionEnabled()) smoothScrollTo(offset, 0) else scrollTo(offset, 0)
        }
        if (!indicatorPlaced) {
            indicatorPlaced = true
            indicator.translationX = targetX
            return
        }
        if (animate && Tide.motionEnabled()) {
            indicator.animate()
                .translationX(targetX)
                .setDuration(Tide.MOTION_EMPHASIS)
                .setInterpolator(android.view.animation.PathInterpolator(0.2f, 0.7f, 0.2f, 1f))
                .start()
        } else {
            indicator.animate().cancel()
            indicator.translationX = targetX
        }
    }
}
