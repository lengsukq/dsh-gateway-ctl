package io.github.lengsukq.dshgateway

import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.appcompat.widget.AppCompatButton
import androidx.core.view.ViewCompat

internal data class NotificationPresentation(
    val title: String,
    val explanation: String,
    @param:ColorRes val color: Int,
    val actionLabel: String? = null,
    val action: (() -> Unit)? = null,
)

internal class GatewaySettingsView(context: Context) : FrameLayout(context) {
    var onDownloads: () -> Unit = {}
    var onOpenConnection: () -> Unit = {}
    var onRefreshSession: () -> Unit = {}
    var onDisableNotifications: () -> Unit = {}
    var onSystemNotificationSettings: () -> Unit = {}
    var onBatterySettings: () -> Unit = {}
    var onClearLogin: () -> Unit = {}
    var onScrollChanged: (scrollY: Int, deltaY: Int) -> Unit = { _, _ -> }

    private val page = TidePage(context)
    private val hostView = context.tideText("尚未连接网关", 13f, R.color.text_secondary, 500)
    private val statusDot = View(context)
    private val statusTitle = context.tideText("后台通知", 18f, R.color.text_primary, 600)
    private val statusExplanation = context.tideText("", 14f, R.color.text_secondary, 400, lineSpacing = 1.35f)
    private val nextButton = AppCompatButton(context)
    private val notificationCard = LinearLayout(context)
    private val disableRow = rowItem(R.drawable.ic_stop, "关闭当前设备的通知") { onDisableNotifications() }
    private var pendingAction: (() -> Unit)? = null

    init {
        addView(page, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        page.onScrollChanged = { scrollY, deltaY -> onScrollChanged(scrollY, deltaY) }
        page.attachCollapsedHeader("设置")
        page.column.addView(context.tideDisplay("设置"))
        buildGatewayCard()
        buildNotificationCard()
        buildDataCard()
        buildFooter()
    }

    private fun buildNotificationCard() {
        page.column.addView(sectionLabel("后台通知"), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = tideDp(22) })
        notificationCard.orientation = LinearLayout.VERTICAL
        notificationCard.background = context.tidePanel()
        notificationCard.setPadding(tideDp(20), tideDp(20), tideDp(20), tideDp(12))

        val top = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val dotHolder = FrameLayout(context).apply {
            background = context.tideRounded(R.color.surface_muted, 20)
        }
        statusDot.layoutParams = FrameLayout.LayoutParams(tideDp(10), tideDp(10), Gravity.CENTER)
        dotHolder.addView(statusDot)
        top.addView(dotHolder, LinearLayout.LayoutParams(tideDp(40), tideDp(40)))
        top.addView(statusTitle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = tideDp(12)
        })
        notificationCard.addView(top)
        statusExplanation.setPadding(0, tideDp(8), 0, 0)
        notificationCard.addView(statusExplanation)

        nextButton.apply {
            tideButtonSurface(primary = true)
            visibility = View.GONE
            setOnClickListener { pendingAction?.invoke() }
        }
        notificationCard.addView(nextButton, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = tideDp(14) })
        notificationCard.addView(rowDivider(), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            tideDp(1),
        ).apply { topMargin = tideDp(10); bottomMargin = tideDp(4) })
        notificationCard.addView(rowItem(R.drawable.ic_bell, "系统通知设置") { onSystemNotificationSettings() }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ))
        notificationCard.addView(rowItem(R.drawable.ic_power, "后台运行设置") { onBatterySettings() }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ))
        notificationCard.addView(disableRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ))
        page.column.addView(notificationCard, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = tideDp(10) })
        page.column.addView(context.tideCaption("重启或后台服务停止后，重新打开应用可恢复通知。").apply {
            setPadding(tideDp(4), tideDp(8), tideDp(4), 0)
        })
    }

    private fun buildGatewayCard() {
        page.column.addView(sectionLabel("连接与文件"), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = tideDp(24) })
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = context.tidePanel()
            setPadding(tideDp(12), tideDp(12), tideDp(12), tideDp(12))
        }
        card.addView(rowItem(R.drawable.ic_download, "下载中心", context.tideCaption("队列、记录与保存目录")) { onDownloads() })
        card.addView(rowDivider(), LinearLayout.LayoutParams(-1, tideDp(1)).apply { marginStart = tideDp(73) })
        card.addView(rowItem(R.drawable.ic_server, "管理连接", hostView) { onOpenConnection() })
        card.addView(rowDivider(), LinearLayout.LayoutParams(-1, tideDp(1)).apply { marginStart = tideDp(73) })
        card.addView(rowItem(R.drawable.ic_panel_refresh, "刷新会话页面") { onRefreshSession() }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ))
        page.column.addView(card, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = tideDp(10) })
    }

    private fun buildDataCard() {
        page.column.addView(sectionLabel("本机数据"), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = tideDp(24) })
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = context.tideRipple(R.color.danger_soft, Tide.CARD_RADIUS, R.color.glass_stroke)
            isClickable = true
            isFocusable = true
            minimumHeight = tideDp(64)
            setPadding(tideDp(16), tideDp(16), tideDp(16), tideDp(16))
            setOnClickListener { onClearLogin() }
            tidePressScale(0.985f)
            contentDescription = "清除本机登录"
        }
        card.addView(context.tideIcon(R.drawable.ic_logout, 22, R.color.status_error))
        val copy = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        copy.addView(context.tideText("清除本机登录", 15f, R.color.status_error, 600).apply {
            setPadding(tideDp(12), 0, 0, 0)
        })
        copy.addView(context.tideCaption("仅退出当前网关并关闭它的通知，不会撤销电脑端设备凭证。").apply {
            setPadding(tideDp(12), tideDp(4), 0, 0)
        })
        card.addView(copy, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        card.addView(context.tideIcon(R.drawable.ic_chevron_right, 18, R.color.text_secondary), LinearLayout.LayoutParams(
            tideDp(20), tideDp(20),
        ).apply { marginStart = tideDp(4) })
        page.column.addView(card, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = tideDp(10) })
    }

    private fun buildFooter() {
        val version = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull().orEmpty()
        val footer = context.tideCaption(if (version.isBlank()) "DSH 远程" else "DSH 远程 · $version").apply {
            gravity = Gravity.CENTER
            setPadding(0, tideDp(28), 0, 0)
        }
        page.column.addView(footer, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ))
    }

    private fun sectionLabel(value: CharSequence): TextView = context.tideText(value, 13.5f, R.color.text_secondary, 600).apply {
        setPadding(tideDp(8), 0, 0, 0)
        ViewCompat.setAccessibilityHeading(this, true)
    }

    private fun rowDivider(): View = View(context).apply {
        background = context.tideRounded(R.color.divider, 1)
    }

    private fun rowItem(
        @DrawableRes icon: Int,
        title: String,
        subtitle: TextView? = null,
        click: () -> Unit,
    ): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = context.tideRippleOnly(22)
        isClickable = true
        isFocusable = true
        minimumHeight = tideDp(68)
        setPadding(tideDp(6), tideDp(6), tideDp(4), tideDp(6))
        setOnClickListener { click() }
        tidePressScale(0.985f)
        val iconHolder = FrameLayout(context).apply {
            background = context.tideRounded(R.color.accent_soft, 22)
        }
        iconHolder.addView(context.tideIcon(icon, 21, R.color.brand), FrameLayout.LayoutParams(tideDp(21), tideDp(21), Gravity.CENTER))
        addView(iconHolder, LinearLayout.LayoutParams(tideDp(44), tideDp(44)))
        val labels = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(tideDp(12), 0, tideDp(6), 0)
            addView(context.tideText(title, 15.5f, R.color.text_primary, 500))
            subtitle?.let {
                it.setPadding(0, tideDp(4), 0, 0)
                addView(it)
            }
        }
        addView(labels, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(context.tideIcon(R.drawable.ic_chevron_right, 18, R.color.text_secondary))
    }

    fun render(host: String, presentation: NotificationPresentation, enabled: Boolean) {
        hostView.text = if (host.isBlank()) "尚未连接网关" else "网关 · $host"
        statusTitle.text = presentation.title
        statusExplanation.text = presentation.explanation
        statusDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(context.tideColor(presentation.color))
        }
        pendingAction = presentation.action
        nextButton.text = presentation.actionLabel.orEmpty()
        nextButton.visibility = if (presentation.action != null) View.VISIBLE else View.GONE
        disableRow.visibility = if (enabled) View.VISIBLE else View.GONE
    }
}
