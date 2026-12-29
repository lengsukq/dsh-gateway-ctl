package io.github.lengsukq.dshgateway

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat

internal interface GatewayAddressPanel {
    fun showAddresses(rows: List<Triple<String, String, String>>, current: String)
    fun showMessage(message: String)
}

/**
 * The connection destination. It replaces the old modal sheet: changing the
 * route is a deliberate page, not a form floating over another page.
 */
internal class GatewayConnectionView(context: Context) : FrameLayout(context), GatewayAddressPanel {
    var onRefreshAddresses: () -> Unit = {}
    var onPickAddress: (String) -> Unit = {}
    var onAutoChanged: (Boolean) -> Unit = {}
    var onManual: () -> Unit = {}
    var onScan: () -> Unit = {}
    var onLogin: () -> Unit = {}
    var onScrollChanged: (scrollY: Int, deltaY: Int) -> Unit = { _, _ -> }

    private val page = TidePage(context)
    private val autoChip = context.tideText("自动择优", 12f, R.color.brand, 600).apply {
        background = context.tideRounded(R.color.accent_soft, 14)
        setPadding(tideDp(9), tideDp(4), tideDp(9), tideDp(4))
        visibility = View.GONE
    }
    private val autoListener = android.widget.CompoundButton.OnCheckedChangeListener { _, checked ->
        autoChip.visibility = if (checked) View.VISIBLE else View.GONE
        onAutoChanged(checked)
    }
    private val autoSwitch = SwitchCompat(context).apply {
        contentDescription = "自动选址"
        minimumWidth = tideDp(48)
        minimumHeight = tideDp(48)
        thumbTintList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(context.tideColor(R.color.brand), context.tideColor(R.color.surface)),
        )
        trackTintList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(context.tideColor(R.color.accent_soft), context.tideColor(R.color.border)),
        )
        setOnCheckedChangeListener(autoListener)
    }

    fun setAutoEnabled(enabled: Boolean) {
        autoSwitch.setOnCheckedChangeListener(null)
        autoSwitch.isChecked = enabled
        autoChip.visibility = if (enabled) View.VISIBLE else View.GONE
        autoSwitch.setOnCheckedChangeListener(autoListener)
    }

    private val activeName = context.tideText("尚未选择地址", 21f, R.color.text_primary, 700)
    private val activeUrl = context.tideText("", 12.5f, R.color.text_secondary, 400).apply {
        typeface = Typeface.MONOSPACE
        maxLines = 2
        ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
    }
    private val activeLatency = context.tideText("", 12f, R.color.text_secondary, 600).apply {
        fontFeatureSettings = "tnum"
    }
    private val messageView = context.tideText("", 13f, R.color.text_secondary, 500, lineSpacing = 1.3f)
    private val addressList = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val addressesHeading = context.tideText("连接地址", 14f, R.color.text_secondary, 600)
    private var rows: List<Triple<String, String, String>> = emptyList()
    private var currentBase: String = ""

    init {
        background = context.resources.getDrawable(R.drawable.bg_page, context.theme)
        addView(page, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        page.onScrollChanged = { scrollY, deltaY -> onScrollChanged(scrollY, deltaY) }
        page.attachCollapsedHeader("连接")
        buildHeader()
        buildCurrentCard()
        messageView.apply {
            background = context.tideRounded(R.color.surface_muted, 16)
            setPadding(tideDp(14), tideDp(10), tideDp(14), tideDp(10))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            visibility = View.GONE
        }
        page.column.addView(messageView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = tideDp(12) })
        page.column.addView(addressesHeading, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = tideDp(22) })
        page.column.addView(addressList, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = tideDp(10) })
        buildActions()
    }

    private fun buildHeader() {
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
        }
        val copy = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        copy.addView(context.tideDisplay("连接"))
        copy.addView(context.tideBody("自动同步局域网与外网路线，并可优先择快。").apply {
            setPadding(0, tideDp(7), 0, 0)
        })
        header.addView(copy, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val refresh = context.tideIconButton(R.drawable.ic_panel_refresh, "刷新地址并测速")
        refresh.setOnClickListener {
            if (Tide.motionEnabled()) {
                refresh.animate().rotationBy(360f).setDuration(Tide.MOTION_EMPHASIS).start()
            }
            onRefreshAddresses()
        }
        header.addView(refresh, LinearLayout.LayoutParams(tideDp(44), tideDp(44)).apply {
            topMargin = tideDp(4)
        })
        page.column.addView(header)
    }

    private fun buildCurrentCard() {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = context.tideRounded(R.color.surface, Tide.HERO_RADIUS, R.color.border)
            setPadding(tideDp(20), tideDp(20), tideDp(20), tideDp(16))
        }
        val top = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val badge = FrameLayout(context).apply {
            background = context.tideRounded(R.color.accent_soft, 18)
        }
        val icon = context.tideIcon(R.drawable.ic_tab_connection, 24, R.color.brand)
        badge.addView(icon, FrameLayout.LayoutParams(tideDp(24), tideDp(24), Gravity.CENTER))
        top.addView(badge, LinearLayout.LayoutParams(tideDp(48), tideDp(48)))
        val names = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        names.addView(activeName, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ))
        activeUrl.setPadding(0, tideDp(4), 0, 0)
        names.addView(activeUrl)
        top.addView(names, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = tideDp(14)
        })
        card.addView(top)
        val footer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, tideDp(14), 0, 0)
        }
        val state = context.tideText("当前使用", 12f, R.color.brand, 600).apply {
            background = context.tideRounded(R.color.accent_soft, 14)
            setPadding(tideDp(9), tideDp(4), tideDp(9), tideDp(4))
        }
        footer.addView(state)
        footer.addView(autoChip, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { marginStart = tideDp(6) })
        footer.addView(activeLatency, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { marginStart = tideDp(10) })
        card.addView(footer)
        card.addView(View(context).apply {
            setBackgroundColor(context.tideColor(R.color.divider))
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, tideDp(1)).apply {
            topMargin = tideDp(16)
        })
        val autoRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, tideDp(12), 0, tideDp(2))
            isClickable = true
            isFocusable = true
            setOnClickListener { autoSwitch.performClick() }
        }
        val autoCopy = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        autoCopy.addView(context.tideText("自动选择延迟最低地址", 15.5f, R.color.text_primary, 600))
        autoCopy.addView(context.tideCaption("在已验证的地址间自动择快；手选地址后会切回手动。").apply {
            setPadding(0, tideDp(3), 0, 0)
        })
        autoRow.addView(autoCopy, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = tideDp(12)
        })
        autoRow.addView(autoSwitch, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ))
        card.addView(autoRow)
        page.column.addView(card, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = tideDp(20) })
    }

    private fun buildActions() {
        val buttons = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, tideDp(20), 0, 0)
        }
        val scan = context.tidePrimaryButton("扫码配对", R.drawable.ic_qr_scan).apply {
            setOnClickListener { onScan() }
        }
        val manual = context.tideSecondaryButton("手动输入", R.drawable.ic_panel_add).apply {
            setOnClickListener { onManual() }
            background = context.tideRipple(R.color.surface, 16, R.color.border)
        }
        buttons.isBaselineAligned = false
        scan.minimumHeight = tideDp(52)
        manual.minimumHeight = tideDp(52)
        buttons.addView(scan, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        buttons.addView(manual, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = tideDp(10)
        })
        page.column.addView(buttons)
        val login = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = context.tideRipple(R.color.surface, 20, R.color.border)
            isClickable = true
            isFocusable = true
            minimumHeight = tideDp(58)
            setPadding(tideDp(16), tideDp(8), tideDp(12), tideDp(8))
            setOnClickListener { onLogin() }
        }
        login.addView(context.tideIcon(R.drawable.ic_globe, 20, R.color.brand))
        login.addView(context.tideText("打开网关登录页", 15f, R.color.text_primary, 500).apply {
            setPadding(tideDp(10), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        login.addView(context.tideIcon(R.drawable.ic_chevron_right, 18, R.color.text_secondary))
        page.column.addView(login, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = tideDp(14) })
    }

    override fun showAddresses(rows: List<Triple<String, String, String>>, current: String) {
        this.rows = rows
        currentBase = current
        val active = rows.firstOrNull { it.first == current }
        activeName.text = active?.second?.ifBlank { current.substringAfter("://") } ?: "尚未选择地址"
        activeUrl.text = current
        activeLatency.text = active?.third ?: ""
        activeLatency.setTextColor(context.tideColor(when {
            active?.third?.contains("ms") == true -> R.color.status_connected
            active?.third?.contains("检测") == true || active?.third.isNullOrBlank() -> R.color.text_secondary
            else -> R.color.status_warning
        }))
        addressesHeading.text = if (rows.size > 1) "连接地址 · ${rows.size}" else "连接地址"
        addressList.removeAllViews()
        if (rows.isEmpty()) {
            addressList.addView(context.tideBody("还没有可用地址。可以手动输入网关地址，或让电脑端发起配对。").apply {
                setPadding(tideDp(2), tideDp(8), tideDp(2), tideDp(8))
            })
            return
        }
        rows.forEach { (url, label, latency) ->
            addressList.addView(addressCard(url, label, latency, url == current), LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = tideDp(10) })
        }
    }

    private fun addressCard(url: String, label: String, latency: String, selected: Boolean): View {
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = context.tideRipple(
                if (selected) R.color.accent_soft else R.color.surface,
                20,
                if (selected) R.color.brand else R.color.border,
            )
            isClickable = true
            isFocusable = true
            isSelected = selected
            minimumHeight = tideDp(68)
            setPadding(tideDp(14), tideDp(12), tideDp(14), tideDp(12))
            contentDescription = "$label，$url，$latency${if (selected) "，当前使用" else ""}"
            setOnClickListener {
                if (autoSwitch.isChecked) {
                    setAutoEnabled(false)
                    onAutoChanged(false)
                }
                if (!selected) onPickAddress(url)
            }
            tidePressScale(0.985f)
        }
        if (selected) {
            card.addView(context.tideIcon(R.drawable.ic_panel_check, 18, R.color.brand))
        } else {
            val empty = View(context)
            card.addView(empty, LinearLayout.LayoutParams(tideDp(18), tideDp(18)))
        }
        val copy = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        copy.addView(context.tideText(label.ifBlank { url }, 15.5f, R.color.text_primary, if (selected) 600 else 500, maxLines = 1))
        copy.addView(context.tideText(url, 12f, R.color.text_secondary, 400, maxLines = 1).apply {
            typeface = Typeface.MONOSPACE
            setPadding(0, tideDp(4), 0, 0)
        })
        card.addView(copy, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = tideDp(10)
        })
        val (latencyColor, latencyBg) = when {
            latency.contains("ms") -> R.color.status_connected to R.color.success_soft
            latency.contains("检测") || latency.isBlank() -> R.color.text_secondary to R.color.surface_muted
            else -> R.color.status_warning to R.color.warning_soft
        }
        card.addView(context.tideText(latency, 11.5f, latencyColor, 600).apply {
            fontFeatureSettings = "tnum"
            background = context.tideRounded(latencyBg, 12)
            setPadding(tideDp(8), tideDp(4), tideDp(8), tideDp(4))
            visibility = if (latency.isBlank()) View.GONE else View.VISIBLE
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { marginStart = tideDp(8) })
        return card
    }

    override fun showMessage(message: String) {
        messageView.text = message
        messageView.visibility = if (message.isBlank()) View.GONE else View.VISIBLE
    }
}
