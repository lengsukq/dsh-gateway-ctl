package io.github.lengsukq.dshgateway

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.EditText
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
    var onSwitchDevice: (String) -> Unit = {}
    var onRemoveDevice: (String) -> Unit = {}
    var onRenameDevice: (String, String) -> Unit = { _, _ -> }
    var onRefreshAddresses: () -> Unit = {}
    var onPickAddress: (String) -> Unit = {}
    var onAutoChanged: (Boolean) -> Unit = {}
    var onManual: () -> Unit = {}
    var onScan: () -> Unit = {}
    var onLogin: () -> Unit = {}
    var onScrollChanged: (scrollY: Int, deltaY: Int) -> Unit = { _, _ -> }

    private val page = TidePage(context)
    private val deviceButton = GatewayDeviceButton(context) { onSwitchDevice(it) }
    private val management = LinearLayout(context)
    private val currentCard = LinearLayout(context)
    private val refresh = context.tideIconButton(R.drawable.ic_panel_refresh, "刷新地址并测速")
    private var activeDevice: GatewayDevice? = null
    private val autoListener = android.widget.CompoundButton.OnCheckedChangeListener { _, checked ->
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
        autoSwitch.setOnCheckedChangeListener(autoListener)
    }

    private val activeName = context.tideText("尚未选择地址", 20f, R.color.hero_text, 700, maxLines = 2)
    private val activeUrl = context.tideText("", 12.5f, R.color.hero_text_secondary, 400).apply {
        typeface = Typeface.MONOSPACE
        maxLines = 3
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    private val activeLatency = context.tideText("", 12.5f, R.color.hero_text_secondary, 600).apply {
        fontFeatureSettings = "tnum"
    }
    private val messageView = context.tideText("", 13f, R.color.text_secondary, 500, lineSpacing = 1.3f)
    private val addressList = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val addressesHeading = context.tideText("连接地址", 14f, R.color.text_secondary, 600)

    init {
        addView(page, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        page.onScrollChanged = { scrollY, deltaY -> onScrollChanged(scrollY, deltaY) }
        page.attachCollapsedHeader("连接")
        buildHeader()
        buildDeviceControls()
        buildCurrentCard()
        messageView.apply {
            background = context.tidePanel(28)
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
        renderDevices()
    }

    private fun buildHeader() {
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.TOP
        }
        header.gravity = Gravity.CENTER_VERTICAL
        header.addView(context.tideDisplay("连接"), LinearLayout.LayoutParams(0, -2, 1f))
        refresh.setOnClickListener {
            if (Tide.motionEnabled()) {
                refresh.animate().rotationBy(360f).setDuration(Tide.MOTION_EMPHASIS).start()
            }
            onRefreshAddresses()
        }
        header.addView(refresh, LinearLayout.LayoutParams(tideDp(48), tideDp(48)))
        page.column.addView(header)
    }

    private fun buildDeviceControls() {
        val stacked = resources.configuration.run { screenWidthDp < 390 || fontScale > 1.15f }
        val controls = LinearLayout(context).apply {
            orientation = if (stacked) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        controls.addView(deviceButton, if (stacked) LinearLayout.LayoutParams(-1, -2) else LinearLayout.LayoutParams(0, -2, 1f))
        management.addView(context.tideSecondaryButton("改名").apply {
            setOnClickListener { activeDevice?.let(::renameDevice) }
        })
        management.addView(context.tideSecondaryButton("移除").apply {
            setTextColor(context.tideColor(R.color.status_error))
            setOnClickListener { activeDevice?.let(::confirmRemoval) }
        })
        controls.addView(management, LinearLayout.LayoutParams(-2, -2))
        page.column.addView(controls, LinearLayout.LayoutParams(-1, -2).apply { topMargin = tideDp(12) })
    }

    fun renderDevices() {
        val active = deviceButton.renderDevices()
        val switched = activeDevice?.id != active?.id
        activeDevice = active
        management.setTideVisible(active != null)
        currentCard.setTideVisible(active != null)
        refresh.setTideVisible(active != null)
        if (switched || active == null) {
            showMessage("")
            addressList.removeAllViews()
            addressesHeading.setTideVisible(false)
            activeName.text = "当前地址"
            activeUrl.text = active?.base.orEmpty()
            activeLatency.text = ""
        }
    }

    private fun renameDevice(device: GatewayDevice) {
        val sheet = TideSheet(context, "修改设备名称")
        val input = EditText(context).apply {
            hint = "设备名称"
            setSingleLine()
            setText(device.name)
            selectAll()
            minimumHeight = tideDp(48)
        }
        sheet.content.addView(input)
        sheet.content.addView(context.tidePrimaryButton("保存").apply {
            setOnClickListener {
                val name = input.text.toString().trim()
                if (name.isEmpty() || name.length > 40) {
                    input.error = "请输入 1 至 40 个字符"
                    return@setOnClickListener
                }
                sheet.dismiss()
                if (name != device.name) onRenameDevice(device.id, name)
            }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = tideDp(16) })
        sheet.show()
    }

    private fun confirmRemoval(device: GatewayDevice) {
        TideConfirmDialog(context, "移除「${device.name}」？",
            "将从本机删除此设备的登录信息和任务缓存，不影响电脑端会话。重新连接需再次登录或配对。",
            "移除", destructive = true) { onRemoveDevice(device.id) }.show()
    }

    private fun buildCurrentCard() {
        val card = currentCard.apply {
            orientation = LinearLayout.VERTICAL
            background = context.tideHeroBackground()
            clipToOutline = true
            setPadding(tideDp(20), tideDp(20), tideDp(20), tideDp(16))
        }
        val top = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val badge = FrameLayout(context).apply {
            background = context.tideRounded(R.color.hero_chip, 18)
        }
        val icon = context.tideIcon(R.drawable.ic_tab_connection, 24, R.color.hero_text)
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
        val state = context.tideText("当前使用", 12f, R.color.hero_button_text, 600).apply {
            background = context.tideRounded(R.color.hero_button_fill, 14)
            setPadding(tideDp(9), tideDp(4), tideDp(9), tideDp(4))
        }
        footer.addView(state)
        footer.addView(activeLatency, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { marginStart = tideDp(10) })
        card.addView(footer)
        card.addView(View(context).apply {
            setBackgroundColor(context.tideColor(R.color.hero_chip))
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
        autoCopy.addView(context.tideText("优先使用低延迟地址", 15.5f, R.color.hero_text, 600))
        autoCopy.addView(context.tideText("手动选择地址后会关闭此选项。", 13f, R.color.hero_text_secondary, 400).apply {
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
        page.column.addView(context.tideText("添加设备", 14f, R.color.text_secondary, 600).apply {
            setPadding(0, tideDp(20), 0, 0)
        })
        val buttons = LinearLayout(context).apply {
            orientation = if (resources.configuration.fontScale > 1.25f || resources.configuration.screenWidthDp < 360) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            setPadding(0, tideDp(10), 0, 0)
        }
        val scan = context.tidePrimaryButton("扫码配对", R.drawable.ic_qr_scan).apply {
            setOnClickListener { onScan() }
        }
        val manual = context.tideSecondaryButton("手动输入", R.drawable.ic_panel_add).apply {
            setOnClickListener { onManual() }
            background = context.tidePanel(Tide.TASK_RADIUS, interactive = true)
        }
        buttons.isBaselineAligned = false
        if (buttons.orientation == LinearLayout.VERTICAL) {
            buttons.addView(scan, LinearLayout.LayoutParams(-1, -2))
            buttons.addView(manual, LinearLayout.LayoutParams(-1, -2).apply { topMargin = tideDp(10) })
        } else {
            buttons.addView(scan, LinearLayout.LayoutParams(0, -2, 1f))
            buttons.addView(manual, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = tideDp(10) })
        }
        page.column.addView(buttons)
        val login = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = context.tidePanel(Tide.TASK_RADIUS, interactive = true)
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
        renderDevices()
        val active = rows.firstOrNull { it.first == current }
        activeName.text = active?.second?.ifBlank { current.substringAfter("://") } ?: "尚未选择地址"
        activeUrl.text = current
        activeLatency.text = active?.third ?: ""
        activeLatency.setTextColor(context.tideColor(when {
            active?.third?.contains("ms") == true -> R.color.hero_ok
            active?.third?.contains("检测") == true || active?.third.isNullOrBlank() -> R.color.hero_text_secondary
            else -> R.color.hero_warn
        }))
        val onlyCurrent = rows.size == 1 && active != null
        addressesHeading.setTideVisible(true)
        addressList.setTideVisible(true)
        addressesHeading.text = if (rows.size > 1) "连接地址 · ${rows.size}" else "备用地址"
        addressList.removeAllViews()
        if (rows.isEmpty() || onlyCurrent) {
            val title = if (rows.isEmpty()) "还没有可用地址" else "还没有备用地址"
            val copy = if (rows.isEmpty()) {
                "可以先手动输入网关地址，或让电脑端生成配对二维码。"
            } else {
                "在电脑端 DSH 远程面板添加外网地址后，这里会出现可一键切换的连接。"
            }
            addressList.addView(emptyAddressCard(title, copy))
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
            background = if (selected) context.tideRipple(R.color.accent_soft, Tide.TASK_RADIUS, R.color.brand)
                else context.tidePanel(Tide.TASK_RADIUS, interactive = true)
            isClickable = true
            isFocusable = true
            isSelected = selected
            minimumHeight = tideDp(72)
            setPadding(tideDp(16), tideDp(14), tideDp(16), tideDp(14))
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
        copy.addView(context.tideText(label.ifBlank { url }, 16f, R.color.text_primary, if (selected) 600 else 500, maxLines = 1))
        copy.addView(context.tideText(url, 12.5f, R.color.text_secondary, 400, maxLines = 1).apply {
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
        card.addView(context.tideText(latency, 12f, latencyColor, 600).apply {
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

    private fun emptyAddressCard(title: String, message: String): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = context.tidePanel(Tide.TASK_RADIUS)
        setPadding(tideDp(18), tideDp(18), tideDp(18), tideDp(18))
        addView(context.tideIcon(R.drawable.ic_globe, 26, R.color.brand), LinearLayout.LayoutParams(
            tideDp(26), tideDp(26),
        ))
        val copy = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        copy.addView(context.tideText(title, 16f, R.color.text_primary, 600))
        copy.addView(context.tideText(message, 13f, R.color.text_secondary, 400, lineSpacing = 1.32f).apply {
            setPadding(0, tideDp(4), 0, 0)
        })
        addView(copy, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = tideDp(14)
        })
    }

    override fun showMessage(message: String) {
        messageView.text = message
        messageView.visibility = if (message.isBlank()) View.GONE else View.VISIBLE
    }
}
