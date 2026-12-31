package io.github.lengsukq.dshgateway

import android.annotation.SuppressLint
import android.content.Context
import android.view.Gravity
import android.widget.LinearLayout
import androidx.core.content.edit

@SuppressLint("ViewConstructor")
internal class GatewayDeviceButton(context: Context, private val onSwitch: (String) -> Unit) : LinearLayout(context) {
    private val name = context.tideText("", 24f, R.color.text_primary, 700, maxLines = 1).apply {
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    private val arrow = context.tideIcon(R.drawable.ic_chevron_right, 20, R.color.brand).apply { rotation = 90f }
    private var picker: TideSheet? = null

    init {
        minimumHeight = tideDp(48)
        gravity = Gravity.CENTER_VERTICAL
        background = context.tideRippleOnly(18)
        isFocusable = true
        addView(name, LayoutParams(0, -2, 1f))
        addView(arrow, LayoutParams(tideDp(20), tideDp(20)))
        setOnClickListener { showPicker() }
    }

    fun renderDevices(): GatewayDevice? {
        val current = GatewayPrefs.activeId(context)
        val active = GatewayPrefs.devices(context).firstOrNull { it.id == current }
        name.text = active?.name ?: "尚未添加设备"
        contentDescription = if (active == null) name.text else "当前设备 ${active.name}，切换设备"
        isEnabled = active != null
        arrow.setTideVisible(isEnabled)
        return active
    }

    private fun showPicker() {
        val sheet = TideSheet(context, "切换设备")
        picker = sheet
        sheet.setOnDismissListener { if (picker === sheet) picker = null }
        val current = GatewayPrefs.activeId(context)
        for (device in GatewayPrefs.devices(context)) {
            val row = deviceRow(device, device.id == current)
            row.setOnClickListener {
                sheet.dismiss()
                if (device.id != current) onSwitch(device.id)
            }
            sheet.content.addView(row, LayoutParams(-1, -2).apply { bottomMargin = tideDp(8) })
        }
        sheet.show()
    }

    private fun deviceRow(device: GatewayDevice, selected: Boolean) = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        isSelected = selected
        isFocusable = true
        background = if (selected) context.tideRipple(R.color.accent_soft, Tide.TASK_RADIUS, R.color.brand)
            else context.tidePanel(Tide.TASK_RADIUS, interactive = true)
        setPadding(tideDp(16), tideDp(14), tideDp(16), tideDp(14))
        val status = when (GatewayPrefs.notificationStatus(context, device.id)) {
            NotificationService.STATUS_CONNECTED -> "已连接"
            NotificationService.STATUS_CONNECTING -> "连接中"
            NotificationService.STATUS_RECONNECTING -> "正在重连"
            NotificationService.STATUS_AUTH_REQUIRED -> "需登录"
            NotificationService.STATUS_UNSUPPORTED -> "不支持通知"
            else -> "通知连接未开启"
        }
        val unread = context.cachedSnapshot(device.id)?.let { "上次同步 ${it.unreadCount} 条未读" } ?: "未读数待同步"
        val copy = LinearLayout(context).apply {
            orientation = VERTICAL
            addView(context.tideHeadline(device.name))
            addView(context.tideCaption(device.base))
            addView(context.tideMeta("$status · $unread").apply { setPadding(0, tideDp(4), 0, 0) })
        }
        addView(copy, LayoutParams(0, -2, 1f))
        if (selected) addView(context.tideIcon(R.drawable.ic_panel_check, 20, R.color.brand))
        contentDescription = "${if (selected) "当前设备，" else ""}${device.name}，${device.base}，$status，$unread"
    }

    override fun onDetachedFromWindow() {
        picker?.dismiss()
        super.onDetachedFromWindow()
    }
}

internal fun Context.cachedSnapshot(id: String): ActivitySnapshot? {
    val cache = getSharedPreferences(GatewayPrefs.WORKBENCH_CACHE, Context.MODE_PRIVATE)
    val key = GatewayPrefs.workbenchCacheKey(id)
    val raw = cache.getString(key, null) ?: return null
    return try {
        ActivitySnapshot.fromJson(raw)
    } catch (error: org.json.JSONException) {
        android.util.Log.w("GatewayWorkbench", "Discarding malformed task cache", error)
        cache.edit { remove(key) }
        null
    }
}

internal fun Context.saveSnapshot(id: String, snapshot: ActivitySnapshot) {
    getSharedPreferences(GatewayPrefs.WORKBENCH_CACHE, Context.MODE_PRIVATE)
        .edit { putString(GatewayPrefs.workbenchCacheKey(id), snapshot.toCacheJson()) }
}
