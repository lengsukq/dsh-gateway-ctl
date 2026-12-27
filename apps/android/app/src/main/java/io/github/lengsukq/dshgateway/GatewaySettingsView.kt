package io.github.lengsukq.dshgateway

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ImageButton
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.ColorRes
import androidx.appcompat.widget.AppCompatButton
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import kotlin.math.roundToInt

internal data class NotificationPresentation(
    val title: String,
    val explanation: String,
    @param:ColorRes val color: Int,
    val actionLabel: String? = null,
    val action: (() -> Unit)? = null,
)

internal class GatewaySettingsView(context: Context) : FrameLayout(context) {
    var onPick: (String) -> Unit = {}
    var onMeasureAgain: () -> Unit = {}
    private val addresses = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val messageView = label(14, R.color.text_secondary).apply {
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        visibility = GONE
    }
    private val popup = ScrollView(context)
    private val more = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        visibility = GONE
    }
    private val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val gateway = label(16, R.color.text_primary)
    private val status = label(18, R.color.text_primary, bold = true)
    private val explanation = label(16, R.color.text_secondary)
    private val next = button("", primary = true)
    private val closeButton = iconButton(R.drawable.ic_panel_close, "返回")
    private val home = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val activeName = label(18, R.color.text_primary, true).apply {
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    private val refreshButton = button("刷新会话页面")
    private val editButton = button("手动输入")
    private val scanButton = button("扫码配对")
    private val loginButton = button("打开网关登录页")
    private val disableButton = button("关闭后台通知")
    private val systemButton = button("系统通知设置")
    private val batteryButton = button("查看后台运行设置")
    private val clearButton = button("清除本机登录")

    init {
        setBackgroundColor(color(R.color.page_background))
        popup.apply {
            isClickable = true
            background = GradientDrawable().apply {
                setColor(color(R.color.surface))
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), color(R.color.divider))
            }
            isVerticalScrollBarEnabled = false
            clipToOutline = true
            elevation = 0f
            addView(column, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        addView(popup, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            setMargins(dp(12), dp(12), dp(12), dp(12))
        })
        column.setPadding(dp(20), dp(20), dp(20), dp(16))
        column.addLine(home)
        column.addLine(more)
        home.addLine(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addWeighted(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addLine(label(26, R.color.text_primary, true).apply { text = "连接" })
                addLine(activeName, 3)
            })
            addView(closeButton, dp(48), dp(48))
        })
        home.addLine(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addWeighted(section("连接地址").apply { setPadding(dp(8), 0, 0, 0) })
            addView(iconButton(R.drawable.ic_panel_refresh, "同步地址并测速").apply {
                setOnClickListener { onMeasureAgain() }
            }, dp(48), dp(48))
        }, 8)
        home.addLine(messageView)
        home.addLine(addresses)
        home.addLine(LinearLayout(context).apply {
            addWeighted(shortcut(editButton, R.drawable.ic_panel_add))
            addView(View(context), dp(10), 1)
            addWeighted(shortcut(scanButton, R.drawable.ic_qr_scan))
        }, 14)
        home.addLine(loginButton, 2)
        setupMore()
    }

    private fun showMore(open: Boolean) {
        home.visibility = if (open) GONE else VISIBLE
        more.visibility = if (open) VISIBLE else GONE
        popup.scrollTo(0, 0)
    }

    fun showSection(settings: Boolean) {
        showMore(settings)
    }

    fun goBack(): Boolean {
        if (more.visibility != VISIBLE) return false
        showMore(false)
        return true
    }

    private fun pill(fill: Int) = RippleDrawable(ColorStateList.valueOf(color(R.color.outline_ripple)),
        GradientDrawable().apply { cornerRadius = dp(18).toFloat(); setColor(fill) }, null)

    private fun iconButton(icon: Int, description: String) = ImageButton(context).apply {
        setImageResource(icon)
        setColorFilter(color(R.color.text_secondary))
        contentDescription = description
        setBackgroundResource(R.drawable.bg_button_text)
    }

    private fun shortcut(button: AppCompatButton, icon: Int) = button.apply {
        gravity = Gravity.CENTER
        textSize = 14f
        background = pill(color(R.color.relay_surface))
        val glyph = ContextCompat.getDrawable(context, icon)?.mutate()
        glyph?.setTint(color(R.color.brand))
        setCompoundDrawablesRelativeWithIntrinsicBounds(glyph, null, null, null)
        compoundDrawablePadding = dp(6)
        setPadding(dp(14), dp(8), dp(12), dp(8))
    }

    private fun setupMore() {
        more.addLine(label(26, R.color.text_primary, true).apply { text = "设置" })
        more.addLine(gateway, 8)
        more.addLine(section("后台通知"), 24)
        val notice = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_card)
            setPadding(dp(16), dp(16), dp(16), dp(12))
            addLine(status)
            addLine(explanation, 6)
            addLine(next, 12)
        }
        more.addLine(notice, 8)
        more.addLine(disableButton, 8)
        more.addLine(systemButton)
        more.addLine(batteryButton)
        more.addLine(label(14, R.color.text_secondary).apply {
            text = "手机重启或系统停止后台服务后，重新打开 App 即可尝试恢复通知。"
        }, 6)
        more.addLine(section("网关连接"), 24)
        more.addLine(refreshButton, 8)
        more.addLine(section("本机数据"), 24)
        clearButton.setTextColor(color(R.color.status_error))
        more.addLine(clearButton, 8)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        popup.layoutParams.width = (MeasureSpec.getSize(widthMeasureSpec) - dp(24)).coerceAtMost(dp(720))
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (changedView === this && visibility != VISIBLE) setBackgroundColor(color(R.color.page_background))
    }

    fun showAddresses(rows: List<Triple<String, String, String>>, current: String) {
        addresses.removeAllViews()
        rows.forEach { (baseUrl, name, latency) ->
            val active = current == baseUrl
            val title = name.ifBlank { baseUrl }
            if (active) activeName.text = title
            addresses.addLine(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(56)
                setPadding(dp(14), dp(8), dp(14), dp(8))
                background = pill(if (active) color(R.color.brand) else Color.TRANSPARENT)
                isSelected = active
                isFocusable = true
                contentDescription = "$title，$baseUrl，$latency"
                val ink = if (active) R.color.on_brand else R.color.text_primary
                addWeighted(label(15, ink, active).apply { text = title })
                addView(label(13, if (active) ink else R.color.text_secondary).apply {
                    setPadding(dp(8), 0, 0, 0)
                    fontFeatureSettings = "tnum"
                    text = latency
                })
                if (active) addView(ImageView(context).apply {
                    setImageResource(R.drawable.ic_panel_check)
                    setColorFilter(color(ink))
                    setPadding(dp(8), 0, 0, 0)
                }, dp(28), dp(20))
                setOnClickListener { onPick(baseUrl) }
            })
        }
    }

    fun showMessage(message: String) {
        messageView.text = message
        messageView.visibility = if (message.isBlank()) GONE else VISIBLE
    }

    private fun LinearLayout.addWeighted(view: View) {
        addView(view, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
    }

    fun bindActions(close: () -> Unit, refresh: () -> Unit, edit: () -> Unit, scan: () -> Unit, login: () -> Unit,
                    disable: () -> Unit, system: () -> Unit, battery: () -> Unit, clearLogin: () -> Unit) {
        setOnClickListener { close() }
        contentDescription = "连接与设备设置"
        closeButton.setOnClickListener { close() }
        refreshButton.setOnClickListener { refresh() }
        editButton.setOnClickListener { edit() }
        scanButton.setOnClickListener { scan() }
        loginButton.setOnClickListener { login() }
        disableButton.setOnClickListener { disable() }
        systemButton.setOnClickListener { system() }
        batteryButton.setOnClickListener { battery() }
        clearButton.setOnClickListener { clearLogin() }
    }

    fun render(host: String, presentation: NotificationPresentation, enabled: Boolean) {
        gateway.text = host
        if (activeName.text.isNullOrBlank()) activeName.text = host
        status.text = presentation.title
        status.setTextColor(color(presentation.color))
        explanation.text = presentation.explanation
        next.text = presentation.actionLabel.orEmpty()
        next.visibility = if (presentation.action != null) View.VISIBLE else View.GONE
        next.setOnClickListener { presentation.action?.invoke() }
        disableButton.visibility = if (enabled) View.VISIBLE else View.GONE
    }

    private fun section(title: String) = label(14, R.color.text_secondary, bold = true).apply {
        text = title
        ViewCompat.setAccessibilityHeading(this, true)
    }

    private fun label(size: Int, @ColorRes foreground: Int, bold: Boolean = false) = TextView(context).apply {
        textSize = size.toFloat()
        setTextColor(color(foreground))
        if (bold) setTypeface(Typeface.DEFAULT, Typeface.BOLD)
    }

    private fun button(title: String, primary: Boolean = false) = AppCompatButton(context).apply {
        text = title
        textSize = 16f
        isAllCaps = false
        minHeight = dp(48)
        minimumHeight = dp(48)
        backgroundTintList = null
        setBackgroundResource(if (primary) R.drawable.bg_button_primary else R.drawable.bg_button_text)
        setTextColor(color(if (primary) R.color.on_brand else R.color.brand))
        gravity = (if (primary) Gravity.CENTER_HORIZONTAL else Gravity.START) or Gravity.CENTER_VERTICAL
        setPadding(dp(if (primary) 12 else 8), dp(8), dp(12), dp(8))
    }

    private fun LinearLayout.addLine(view: View, margin: Int = 0) {
        addView(view, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(margin)
        })
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()
    private fun color(@ColorRes resource: Int) = ContextCompat.getColor(context, resource)
}
