package io.github.lengsukq.dshgateway

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import kotlin.math.roundToInt

internal enum class GatewayTab(val label: String, val icon: Int) {
    WORKBENCH("工作台", R.drawable.ic_tab_workbench),
    SESSION("会话", R.drawable.ic_tab_session),
    CONNECTION("连接", R.drawable.ic_tab_connection),
    SETTINGS("设置", R.drawable.ic_tab_settings),
}

/** Four persistent destinations; this is navigation, not a toolbar of commands. */
internal class GatewayBottomBar(context: Context) : LinearLayout(context) {
    var onSelect: (GatewayTab) -> Unit = {}
    private val items = mutableMapOf<GatewayTab, LinearLayout>()
    private var selected = GatewayTab.WORKBENCH

    init {
        orientation = HORIZONTAL
        minimumHeight = dp(64)
        gravity = Gravity.CENTER
        setBackgroundColor(color(R.color.surface))
        elevation = dp(8).toFloat()
        GatewayTab.entries.forEach { tab ->
            val item = LinearLayout(context).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                minimumHeight = dp(56)
                contentDescription = tab.label
                setBackgroundResource(R.drawable.bg_button_text)
                addView(ImageView(context).apply {
                    setImageResource(tab.icon)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    layoutParams = LayoutParams(dp(24), dp(24))
                })
                addView(TextView(context).apply {
                    text = tab.label
                    textSize = 12f
                    gravity = Gravity.CENTER
                    setPadding(0, dp(3), 0, 0)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                })
                setOnClickListener {
                    select(tab)
                    onSelect(tab)
                }
            }
            items[tab] = item
            addView(item, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        }
        paint()
    }

    fun select(tab: GatewayTab) {
        if (selected == tab) return
        selected = tab
        paint()
    }

    private fun paint() {
        items.forEach { (tab, item) ->
            val active = tab == selected
            val ink = color(if (active) R.color.brand else R.color.text_secondary)
            item.isSelected = active
            (item.getChildAt(0) as ImageView).imageTintList = ColorStateList.valueOf(ink)
            (item.getChildAt(1) as TextView).apply {
                setTextColor(ink)
                typeface = Typeface.create("sans-serif", if (active) Typeface.BOLD else Typeface.NORMAL)
            }
            ViewCompat.setStateDescription(item, if (active) "当前页面" else null)
        }
    }

    private fun color(id: Int) = ContextCompat.getColor(context, id)
    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
}
