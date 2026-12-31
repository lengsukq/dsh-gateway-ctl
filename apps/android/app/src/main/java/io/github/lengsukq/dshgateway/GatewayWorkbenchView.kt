package io.github.lengsukq.dshgateway

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.content.ClipData
import android.content.ClipboardManager
import android.widget.EditText
import androidx.core.widget.doAfterTextChanged
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.appcompat.widget.AppCompatButton
import androidx.core.content.edit
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/**
 * The native overview of what needs attention. Conversation, approvals and
 * uploads remain in the DSH WebView; this screen never copies their authoring
 * surface.
 */
internal class GatewayWorkbenchView(context: Context) : FrameLayout(context) {
    var onSwitchDevice: (String) -> Unit = {}
    var onNewSession: () -> Unit = {}
    var onOpenSession: (String) -> Unit = {}
    var onOpenConnection: () -> Unit = {}
    var onUnreadChange: (Int) -> Unit = {}
    var onScrollChanged: (scrollY: Int, deltaY: Int) -> Unit = { _, _ -> }

    private val page = TidePage(context, paddingTopDp = 20)
    private val hero = LinearLayout(context)
    private val heroHeading = context.tideText("", 22f, R.color.hero_text, 700, lineSpacing = 1.14f)
    private val heroDetail = context.tideText("", 13.5f, R.color.hero_text_secondary, 400)
    private val heroFreshness = LinearLayout(context)
    private val heroFreshDot = View(context)
    private val heroFreshText = context.tideText("", 12f, R.color.hero_text_secondary, 500)
    private val heroPrimary = heroButton("去处理", filled = true)
    private val heroNotices = heroButton("通知", filled = false)
    private val heroConnect = context.tideIconButton(R.drawable.ic_tab_connection, "连接详情", R.color.hero_text).apply {
        background = context.tideRipple(R.color.hero_chip, 24, ripple = R.color.primary_ripple)
    }
    private val preferences = context.getSharedPreferences("workbench_layout", Context.MODE_PRIVATE)
    private var compact = preferences.getBoolean("compact", false)
    private var newestFirst = preferences.getBoolean("newest", false)
    private val controlDeck = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = context.tidePanel(Tide.TASK_RADIUS)
        clipToOutline = true
        setPadding(tideDp(8), tideDp(8), tideDp(8), tideDp(4))
    }
    private val tools = LinearLayout(context)
    private val search = EditText(context)
    private val countLabel = context.tideText("", 13f, R.color.text_secondary, 500)
    private val segments = TideSegmentedControl(context)
    private val deviceButton = GatewayDeviceButton(context) { onSwitchDevice(it) }
    private val newSession = context.tidePrimaryButton("新建会话", R.drawable.ic_panel_add)
    private val refreshButton = context.tideIconButton(R.drawable.ic_panel_refresh, "刷新任务")
    private val workHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var deviceId: String? = null
    private var deviceGeneration = 0
    private val contentList = LinearLayout(context)
    private val errorBanner = context.tideText("", 13f, R.color.status_warning, 500, lineSpacing = 1.3f)
    private var skeletonAnimator: ObjectAnimator? = null
    private var openSheet: TideSheet? = null
    private var renderedTaskSignature = ""
    private var animateNextList = false

    private var activeFilter = TaskFilter.ALL
    private var snapshot: ActivitySnapshot? = null
    private var started = false
    private var loading = false
    private var generation = 0
    private var offlineNotice: String? = null
    private var noticeError: String? = null
    private var markingRead = false

    init {
        addView(page, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        page.onScrollChanged = { scrollY, deltaY -> onScrollChanged(scrollY, deltaY) }
        page.attachCollapsedHeader("工作台")
        buildHeader()
        buildHero()
        errorBanner.apply {
            background = context.tideRounded(R.color.warning_soft, 24)
            setPadding(tideDp(14), tideDp(10), tideDp(14), tideDp(10))
            visibility = View.GONE
            isClickable = true
            isFocusable = true
            contentDescription = "刷新状态"
            setOnClickListener { refresh() }
        }
        page.column.addView(errorBanner, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = tideDp(12) })
        buildFilters()
        buildTools()
        page.column.addView(controlDeck, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = tideDp(14) })
        contentList.orientation = LinearLayout.VERTICAL
        page.column.addView(contentList, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = tideDp(12) })
    }

    private fun buildHeader() {
        val stacked = resources.configuration.run { screenWidthDp < 390 || fontScale > 1.15f }
        val heading = LinearLayout(context).apply {
            orientation = if (stacked) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        heading.addView(deviceButton, if (stacked) LinearLayout.LayoutParams(-1, -2) else LinearLayout.LayoutParams(0, -2, 1f))
        val actions = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        refreshButton.setOnClickListener { refresh() }
        newSession.setOnClickListener { onNewSession() }
        actions.addView(refreshButton, LinearLayout.LayoutParams(tideDp(48), tideDp(48)))
        actions.addView(newSession, LinearLayout.LayoutParams(if (stacked) 0 else -2, -2, if (stacked) 1f else 0f))
        heading.addView(actions, LinearLayout.LayoutParams(if (stacked) -1 else -2, -2))
        page.column.addView(heading)
    }

    private fun buildHero() {
        hero.orientation = LinearLayout.VERTICAL
        hero.background = context.tideHeroBackground()
        hero.clipToOutline = true
        hero.setPadding(tideDp(22), tideDp(18), tideDp(20), tideDp(18))
        val largeType = resources.configuration.fontScale > 1.3f
        val top = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        val copy = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        copy.addView(heroHeading)
        heroDetail.setPadding(0, tideDp(6), 0, 0)
        copy.addView(heroDetail)
        heroFreshness.gravity = Gravity.CENTER_VERTICAL
        heroFreshness.setPadding(0, tideDp(10), 0, 0)
        heroFreshness.addView(heroFreshDot, LinearLayout.LayoutParams(tideDp(7), tideDp(7)))
        heroFreshText.setPadding(tideDp(7), 0, 0, 0)
        heroFreshness.addView(heroFreshText)
        copy.addView(heroFreshness)
        top.addView(copy, LinearLayout.LayoutParams(0, -2, 1f))
        val portrait = ImageView(context).apply {
            setImageResource(R.drawable.whale_avatar)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        if (!largeType) {
            top.addView(portrait, LinearLayout.LayoutParams(tideDp(72), tideDp(72)))
        }
        hero.addView(top)
        val actions = LinearLayout(context).apply {
            isBaselineAligned = false
            gravity = Gravity.CENTER_VERTICAL
        }
        heroPrimary.setOnClickListener {
            val data = snapshot ?: return@setOnClickListener
            search.text.clear()
            setFilter(if (data.waitingCount > 0) TaskFilter.WAITING else TaskFilter.RUNNING)
        }
        heroNotices.setOnClickListener { showNotifications() }
        heroConnect.setOnClickListener { onOpenConnection() }
        if (largeType) {
            // Big text needs the full width: one primary action, then a quiet
            // row for notifications and the connection shortcut.
            actions.orientation = LinearLayout.VERTICAL
            actions.addView(heroPrimary, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ))
            val secondary = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            secondary.addView(heroNotices, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            secondary.addView(heroConnect, LinearLayout.LayoutParams(tideDp(48), tideDp(48)).apply {
                marginStart = tideDp(8)
            })
            actions.addView(secondary, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = tideDp(8) })
        } else {
            actions.addView(heroPrimary, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = tideDp(10)
            })
            actions.addView(heroNotices, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            actions.addView(heroConnect, LinearLayout.LayoutParams(tideDp(48), tideDp(48)).apply {
                marginStart = tideDp(8)
            })
        }
        hero.addView(actions, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = tideDp(10) })
        page.column.addView(hero, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = tideDp(14) })
    }

    private fun heroButton(label: String, filled: Boolean): AppCompatButton =
        AppCompatButton(context).apply {
            text = label
            textSize = 14f
            isAllCaps = false
            stateListAnimator = null
            includeFontPadding = false
            gravity = Gravity.CENTER
            typeface = context.tideTypeface(600)
            minimumHeight = tideDp(48)
            minHeight = tideDp(48)
            minWidth = 0
            minimumWidth = 0
            setPadding(tideDp(10), tideDp(8), tideDp(10), tideDp(8))
            if (filled) {
                setTextColor(context.tideColor(R.color.hero_button_text))
                background = context.tideRipple(R.color.hero_button_fill, 24)
            } else {
                setTextColor(context.tideColor(R.color.hero_text))
                background = context.tideRipple(R.color.hero_chip, 24, ripple = R.color.primary_ripple)
            }
            tidePressScale(0.96f)
        }

    private fun buildTools() {
        tools.orientation = LinearLayout.VERTICAL
        val inputRow = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = context.tidePanel(24)
            addView(context.tideIcon(R.drawable.ic_search, 20),
                LinearLayout.LayoutParams(tideDp(20), tideDp(20)).apply { marginStart = tideDp(16) })
        }
        val clear = actionLabel("清空") { search.text.clear() }.apply { visibility = GONE }
        search.apply {
            hint = "搜索任务、工作区或回复"
            textSize = 15f
            setTextColor(context.tideColor(R.color.text_primary))
            setHintTextColor(context.tideColor(R.color.text_secondary))
            setSingleLine()
            background = null
            setPadding(tideDp(10), 0, tideDp(10), 0)
            doAfterTextChanged {
                clear.visibility = if (it.isNullOrEmpty()) GONE else VISIBLE
                snapshot?.let(::renderTaskList)
            }
        }
        inputRow.addView(search, LinearLayout.LayoutParams(0, tideDp(48), 1f))
        inputRow.addView(clear)
        tools.addView(inputRow)
        val options = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(tideDp(6), 0, 0, 0)
        }
        options.addView(countLabel, LinearLayout.LayoutParams(0, -2, 1f))
        fun orderLabel() = if (newestFirst) "最新优先" else "状态优先"
        options.addView(actionLabel(orderLabel()) {
            newestFirst = !newestFirst
            preferences.edit().putBoolean("newest", newestFirst).apply()
            it.text = orderLabel()
            snapshot?.let(::renderTaskList)
        })
        fun densityLabel() = if (compact) "展开" else "紧凑"
        options.addView(actionLabel(densityLabel()) {
            compact = !compact
            preferences.edit().putBoolean("compact", compact).apply()
            it.text = densityLabel()
            snapshot?.let(::renderTaskList)
        })
        tools.addView(options)
        tools.setPadding(tideDp(6), tideDp(4), tideDp(6), 0)
        controlDeck.addView(tools, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = tideDp(2) })
    }

    private fun actionLabel(label: String, action: (android.widget.TextView) -> Unit) =
        context.tideText(label, 13f, R.color.brand, 600).apply {
            gravity = Gravity.CENTER
            minimumHeight = tideDp(48)
            minimumWidth = tideDp(48)
            setPadding(tideDp(8), 0, tideDp(8), 0)
            background = context.tideRippleOnly(20)
            isFocusable = true
            setOnClickListener { action(this) }
        }

    private fun buildFilters() {
        segments.onSelected = { index -> setFilter(TaskFilter.entries[index]) }
        segments.setLabels(listOf("全部 0", "待处理 0", "运行中 0", "已结束 0"))
        controlDeck.addView(segments, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            tideDp(54),
        ))
    }

    fun renderDevices() {
        val active = deviceButton.renderDevices()
        newSession.setTideVisible(active != null)
        refreshButton.setTideVisible(active != null)
        if (deviceId == active?.id) return
        val resume = started
        stop()
        deviceId = active?.id
        openSheet?.dismiss()
        snapshot = null
        search.text.clear()
        val savedFilter = deviceId?.let { preferences.getString("filter:$it", null) }
        activeFilter = TaskFilter.entries.firstOrNull { it.name == savedFilter } ?: TaskFilter.ALL
        offlineNotice = null
        noticeError = null
        renderedTaskSignature = ""
        onUnreadChange(0)
        render()
        if (resume) {
            started = true
            refresh()
        }
    }

    fun start() {
        renderDevices()
        if (started) return
        started = true
        render()
        refresh()
    }

    private fun setFilter(filter: TaskFilter) {
        if (activeFilter == filter) return
        activeFilter = filter
        deviceId?.let { preferences.edit { putString("filter:$it", filter.name) } }
        animateNextList = true
        render()
    }

    fun stop() {
        started = false
        generation += 1
        deviceGeneration += 1
        markingRead = false
        workHandler.removeCallbacksAndMessages(null)
        loading = false
        skeletonAnimator?.cancel()
        skeletonAnimator = null
    }

    private fun refresh() {
        if (!started || loading) return
        val id = deviceId ?: return
        if (id != GatewayPrefs.activeId(context)) return
        val base = GatewayPrefs.serverBaseUrl(context, id)
        val cookie = GatewayPrefs.cookieHeader(context, id)
        if (base.isNullOrBlank() || cookie.isNullOrBlank()) {
            snapshot = null
            onUnreadChange(0)
            offlineNotice = "需要连接网关并登录后才能读取任务。"
            render()
            return
        }
        if (snapshot == null) {
            snapshot = context.cachedSnapshot(id)
            snapshot?.let {
                offlineNotice = "正在刷新最近一次保存的任务。"
                onUnreadChange(it.unreadCount)
            }
        }
        loading = true
        render()
        val requestGeneration = ++generation
        val request = Request.Builder()
            .url("${base.trimEnd('/')}/__gw/notify/snapshot")
            .header("Cookie", cookie)
            .header("Accept", "application/json")
            .get()
            .build()
        workClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                workHandler.post {
                    if (requestGeneration != generation || !started || id != GatewayPrefs.activeId(context)) return@post
                    loading = false
                    offlineNotice = if (snapshot == null) "无法读取任务，请检查连接后重试。"
                        else "无法刷新任务，显示的是上次结果。请检查连接后重试。"
                    render()
                    scheduleRefresh()
                }
            }

            override fun onResponse(call: Call, response: Response) {
                val result = response.use {
                    val body = it.body?.string().orEmpty()
                    if (!it.isSuccessful) {
                        val message = if (it.code == 401 || it.code == 403) "登录已过期，请到连接页重新登录。"
                        else runCatching { JSONObject(body).optString("error") }.getOrNull()
                        Result.failure<ActivitySnapshot>(IOException(message?.ifBlank { "网关返回 HTTP ${it.code}" } ?: "网关返回 HTTP ${it.code}"))
                    } else {
                        runCatching { ActivitySnapshot.fromJson(body) }.fold(
                            onSuccess = { Result.success(it) },
                            onFailure = { Result.failure(IOException("任务数据格式无法识别，请更新电脑端网关插件。", it)) },
                        )
                    }
                }
                workHandler.post {
                    if (requestGeneration != generation || !started || id != GatewayPrefs.activeId(context)) return@post
                    loading = false
                    result.fold(
                        onSuccess = { next ->
                            snapshot = next
                            offlineNotice = null
                            onUnreadChange(next.unreadCount)
                            context.saveSnapshot(id, next)
                        },
                        onFailure = { error ->
                            offlineNotice = error.message ?: "无法刷新任务。"
                        },
                    )
                    render()
                    scheduleRefresh()
                }
            }
        })
    }

    private fun scheduleRefresh() {
        if (!started) return
        workHandler.removeCallbacks(refreshRunnable)
        workHandler.postDelayed(refreshRunnable, 5000)
    }

    private val refreshRunnable = Runnable { refresh() }

    private fun render() {
        val data = snapshot
        renderRefresh()
        tools.visibility = if (data == null) GONE else VISIBLE
        controlDeck.visibility = if (data == null) GONE else VISIBLE
        if (data == null) {
            heroHeading.text = if (loading) "正在同步…" else "还连不上电脑端"
            heroDetail.text = if (loading) "正在读取任务状态" else "请检查网关连接"
            heroFreshness.visibility = GONE
            setHeroDot(R.color.hero_text_secondary)
            heroPrimary.visibility = View.GONE
            heroNotices.visibility = View.GONE
            heroConnect.visibility = if (loading) View.VISIBLE else View.GONE
            segments.visibility = View.GONE
            contentList.visibility = View.VISIBLE
            renderErrorBanner()
            if (loading) showSkeleton() else showIntroState()
            return
        }

        heroHeading.text = when {
            data.waitingCount > 0 -> "${data.waitingCount} 项待处理"
            data.runningCount > 0 -> "${data.runningCount} 项运行中"
            else -> "暂无待办"
        }
        val largeType = resources.configuration.fontScale > 1.3f
        heroDetail.text = when {
            data.waitingCount > 0 -> if (largeType) {
                "${data.runningCount} 个运行中\n${data.endedCount} 个已结束"
            } else {
                "${data.runningCount} 个运行中 · ${data.endedCount} 个已结束"
            }
            data.runningCount > 0 -> "${data.endedCount} 项已结束"
            data.tasks.isNotEmpty() -> "最近已结束 ${data.endedCount} 个任务"
            else -> "开始一个会话后，任务会出现在这里。"
        }
        heroFreshness.visibility = VISIBLE
        heroFreshText.text = when {
            offlineNotice != null && !loading -> "离线 · 显示上次结果"
            data.freshness == SnapshotFreshness.STALE -> "数据已过期 · ${relativeTime(data.observedAt)}"
            data.freshness == SnapshotFreshness.UNAVAILABLE -> "还没收到电脑端状态"
            else -> "上次更新 · ${relativeTime(data.observedAt)}"
        }
        setHeroDot(if (offlineNotice != null || data.freshness != SnapshotFreshness.LIVE) R.color.hero_warn else R.color.hero_ok)
        heroPrimary.visibility = if (data.waitingCount > 0 || data.runningCount > 0) View.VISIBLE else View.GONE
        heroPrimary.text = if (data.waitingCount > 0) "去处理" else "看进度"
        heroNotices.visibility = View.VISIBLE
        heroNotices.text = if (data.unreadCount > 0) "通知 · ${data.unreadCount}" else "通知"
        heroConnect.visibility = View.VISIBLE
        segments.visibility = View.VISIBLE
        segments.setLabels(listOf(
            "全部 ${data.tasks.size}",
            "待处理 ${data.waitingCount}",
            "运行中 ${data.runningCount}",
            "已结束 ${data.endedCount}",
        ))
        segments.setSelectedIndex(activeFilter.ordinal)
        renderTaskList(data)
        renderErrorBanner()
    }

    private fun setHeroDot(@androidx.annotation.ColorRes color: Int) {
        heroFreshDot.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(context.tideColor(color))
        }
    }

    private fun renderErrorBanner() {
        val message = offlineNotice
        if (!loading && message != null) {
            errorBanner.text = message
            errorBanner.contentDescription = "$message，点按重试"
            errorBanner.visibility = View.VISIBLE
        } else {
            errorBanner.visibility = View.GONE
        }
    }

    private fun renderRefresh() {
        refreshButton.isEnabled = !loading
        refreshButton.contentDescription = if (loading) "正在同步任务" else "刷新任务"
        refreshButton.alpha = if (loading) 0.6f else 1f
    }

    private fun renderTaskList(data: ActivitySnapshot) {
        val query = search.text.toString().trim()
        val visible = data.searchTasks(activeFilter, query, newestFirst)
        countLabel.text = if (query.isBlank()) "" else "${visible.size} 项结果"
        val signature = buildString {
            append(activeFilter.name).append(compact).append(query.isNotEmpty())
            visible.forEach { task ->
                append('|').append(task)
            }
        }
        if (signature == renderedTaskSignature) {
            animateNextList = false
            return
        }
        renderedTaskSignature = signature
        stopSkeleton()
        contentList.removeAllViews()
        if (visible.isEmpty()) {
            contentList.addView(emptyCard(if (query.isEmpty()) emptyMessage() else "当前分类没有匹配项，请更换关键词或清空搜索。"), LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ))
            animateNextList = false
            return
        }
        visible.forEachIndexed { index, task ->
            val card = taskCard(task)
            contentList.addView(card, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = tideDp(12) })
            if (animateNextList && index < 5) card.tideEnterFromBelow(delayMs = index * 24L, offsetDp = 12f)
        }
        animateNextList = false
    }

    private fun emptyMessage(): String = when (activeFilter) {
        TaskFilter.WAITING -> "没有等你处理的事项。"
        TaskFilter.RUNNING -> "目前没有任务在运行。"
        TaskFilter.ENDED -> "最近还没有结束的任务。"
        TaskFilter.ALL -> "还没有任务。开始一个会话后，它会出现在这里。"
    }

    private fun emptyCard(message: String): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = context.tidePanel(Tide.TASK_RADIUS)
        setPadding(tideDp(20), tideDp(22), tideDp(20), tideDp(22))
        gravity = Gravity.CENTER_HORIZONTAL
        addView(context.tideIcon(R.drawable.ic_check_circle, 32, R.color.brand), LinearLayout.LayoutParams(tideDp(32), tideDp(32)))
        addView(context.tideHeadline("这里现在很安静").apply {
            setPadding(0, tideDp(12), 0, 0)
        })
        addView(context.tideBody(message).apply {
            gravity = Gravity.CENTER
            setPadding(0, tideDp(6), 0, 0)
        })
    }

    private fun taskCard(task: ActivityTask): View {
        val waiting = task.state == "needs_input"
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = context.tidePanel(Tide.TASK_RADIUS, interactive = true)
            clipToOutline = true
            setPadding(tideDp(18), tideDp(16), tideDp(18), tideDp(if (compact || task.lastReply.isNullOrBlank()) 18 else 6))
            isClickable = true
            isFocusable = true
            contentDescription = "${task.statusLabel()}，${task.title}，${task.progressLabel()}"
            setOnClickListener { onOpenSession(task.sessionId) }
            tidePressScale(0.985f)
        }
        val top = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val badge = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val tint = statusTint(task.state)
        val badgeColor = when (task.state) {
            "needs_input" -> R.color.warning_soft
            "running" -> R.color.accent_soft
            "completed" -> R.color.success_soft
            "failed" -> R.color.danger_soft
            else -> R.color.surface_muted
        }
        badge.background = context.tideRounded(badgeColor, 14)
        badge.setPadding(tideDp(9), tideDp(5), tideDp(10), tideDp(5))
        badge.addView(context.tideIcon(statusIcon(task.state), 17, tint), LinearLayout.LayoutParams(tideDp(17), tideDp(17)))
        badge.addView(context.tideText(task.statusLabel(), 13f, tint, 600).apply {
            setPadding(tideDp(5), 0, 0, 0)
        })
        top.addView(badge)
        top.addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))
        top.addView(context.tideText(relativeTime(task.updatedAt), 12f, R.color.text_secondary, 400).apply {
            fontFeatureSettings = "tnum"
        })
        top.addView(context.tideIcon(R.drawable.ic_chevron_right, 18, R.color.text_secondary), LinearLayout.LayoutParams(
            tideDp(20), tideDp(20),
        ).apply { marginStart = tideDp(3) })
        card.addView(top)
        card.addView(context.tideText(task.title, 17f, R.color.text_primary, 600, maxLines = 2, lineSpacing = 1.22f).apply {
            setPadding(0, tideDp(9), 0, 0)
        })
        if (compact && task.workspace.isNotBlank()) {
            card.addView(context.tideText(task.workspace, 12f, R.color.text_secondary, 400, maxLines = 1).apply {
                setPadding(0, tideDp(4), 0, 0)
                ellipsize = android.text.TextUtils.TruncateAt.START
            })
        }
        if (compact) return card
        val progress = task.progressLabel()
        if (progress.isNotBlank()) {
            card.addView(context.tideText(progress, 12.5f, R.color.text_secondary, 500, maxLines = 2).apply {
                setPadding(0, tideDp(5), 0, 0)
            })
        }
        task.lastReply?.let(::cleanPreview)?.takeIf { it.isNotBlank() }?.let {
            card.addView(context.tideText(it, 14f, R.color.text_secondary, 400, maxLines = 3, lineSpacing = 1.38f).apply {
                setPadding(0, tideDp(8), 0, 0)
            })
        }
        val reply = task.lastReply
        if (!reply.isNullOrBlank()) {
            val actions = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
            actions.addView(actionLabel(if (waiting) "去处理" else "打开会话") {
                onOpenSession(task.sessionId)
            })
            actions.addView(View(context), LinearLayout.LayoutParams(0, 0, 1f))
            actions.addView(actionLabel("复制回复") {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("会话回复", reply))
                if (android.os.Build.VERSION.SDK_INT < 33) {
                    android.widget.Toast.makeText(context, "回复已复制", android.widget.Toast.LENGTH_SHORT).show()
                }
            })
            card.addView(actions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = tideDp(6) })
        }
        return card
    }

    private fun cleanPreview(raw: String): String = raw
        .replace(Regex("```[\\s\\S]*?```"), " ")
        .replace(Regex("!\\[[^\\]]*\\]\\([^)]*\\)"), "")
        .replace(Regex("\\[([^\\]]+)\\]\\([^)]*\\)"), "$1")
        .replace(Regex("(?m)^\\s{0,3}(?:#{1,6}\\s+|[-*+]\\s+|\\d+\\.\\s+)"), "")
        .replace("**", "")
        .replace("__", "")
        .replace("`", "")
        .replace(Regex("\\s+"), " ")
        .trim()

    private fun statusTint(state: String): Int = when (state) {
        "needs_input" -> R.color.status_warning
        "running" -> R.color.brand
        "completed" -> R.color.status_connected
        "failed" -> R.color.status_error
        else -> R.color.text_secondary
    }

    private fun statusIcon(state: String): Int = when (state) {
        "needs_input" -> R.drawable.ic_clock
        "running" -> R.drawable.ic_play_circle
        "completed" -> R.drawable.ic_check_circle
        "failed" -> R.drawable.ic_error
        else -> R.drawable.ic_stop
    }

    private fun showSkeleton() {
        contentList.visibility = View.VISIBLE
        if (contentList.childCount > 0 && skeletonAnimator != null) return
        contentList.removeAllViews()
        renderedTaskSignature = ""
        repeat(2) {
            val skeleton = skeletonCard()
            contentList.addView(skeleton, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = tideDp(12) })
        }
        if (Tide.motionEnabled()) {
            skeletonAnimator = ObjectAnimator.ofFloat(contentList, View.ALPHA, 0.62f, 1f).apply {
                duration = 900
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE
                start()
            }
        }
    }

    private fun skeletonCard(): View = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = context.tidePanel(Tide.TASK_RADIUS)
        setPadding(tideDp(18), tideDp(16), tideDp(18), tideDp(18))
        fun bar(widthDp: Int, heightDp: Int, topDp: Int) {
            addView(View(context).apply { background = context.tideRounded(R.color.surface_muted, 7) },
                LinearLayout.LayoutParams(tideDp(widthDp), tideDp(heightDp)).apply { topMargin = tideDp(topDp) })
        }
        bar(76, 12, 0)
        bar(210, 19, 13)
        bar(140, 12, 10)
        bar(260, 12, 10)
    }

    private fun stopSkeleton() {
        skeletonAnimator?.cancel()
        skeletonAnimator = null
        contentList.alpha = 1f
    }

    private fun showIntroState() {
        stopSkeleton()
        contentList.removeAllViews()
        renderedTaskSignature = ""
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = context.tidePanel(Tide.TASK_RADIUS)
            setPadding(tideDp(20), tideDp(22), tideDp(20), tideDp(20))
        }
        card.addView(context.tideIcon(R.drawable.ic_server, 32, R.color.brand), LinearLayout.LayoutParams(tideDp(32), tideDp(32)))
        card.addView(context.tideHeadline("先连上电脑端的 DSH").apply { setPadding(0, tideDp(12), 0, 0) })
        card.addView(context.tideBody(offlineNotice ?: "连接网关并登录后，这里会显示正在进行的任务和你需要处理的事项。").apply {
            setPadding(0, tideDp(6), 0, 0)
        })
        val open = context.tideSecondaryButton("打开连接", R.drawable.ic_tab_connection).apply {
            setOnClickListener { onOpenConnection() }
        }
        card.addView(open, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            tideDp(48),
        ).apply { topMargin = tideDp(14) })
        contentList.addView(card)
    }

    private fun showNotifications() {
        val existing = openSheet
        if (existing != null && existing.isShowing) {
            populateNoticeSheet(existing)
            return
        }
        val sheet = TideSheet(context, "通知")
        openSheet = sheet
        sheet.setOnDismissListener { if (openSheet === sheet) openSheet = null }
        populateNoticeSheet(sheet)
        sheet.show()
    }

    private fun populateNoticeSheet(sheet: TideSheet) {
        val data = snapshot ?: return
        sheet.titleView.text = if (data.unreadCount > 0) "通知 (${data.unreadCount})" else "通知"
        sheet.headerActions.removeAllViews()
        if (data.unreadCount > 0) {
            val markAll = context.tideText("全部已读", 13f, R.color.brand, 600).apply {
                isClickable = true
                isFocusable = true
                gravity = Gravity.CENTER
                setPadding(tideDp(10), tideDp(8), tideDp(10), tideDp(8))
                minimumHeight = tideDp(48)
                background = context.tideRippleOnly(24)
                setOnClickListener { markRead(null) }
            }
            sheet.headerActions.addView(markAll)
        }
        sheet.content.removeAllViews()
        noticeError?.let { message ->
            sheet.content.addView(context.tideText(message, 13f, R.color.status_error, 500).apply {
                setPadding(tideDp(2), 0, tideDp(2), tideDp(10))
            })
        }
        if (data.events.isEmpty()) {
            sheet.content.addView(context.tideBody("还没有通知。需要审批或会话结束时，会保留在这里。").apply {
                setPadding(tideDp(2), tideDp(16), tideDp(2), tideDp(16))
            })
            return
        }
        data.events.forEach { notice ->
            val unread = notice.eventId !in data.readEventIds
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                background = context.tideRippleOnly(18)
                setPadding(tideDp(14), tideDp(12), tideDp(14), tideDp(13))
                isClickable = true
                isFocusable = true
                contentDescription = "${if (unread) "未读，" else ""}${notice.title}，${notice.summary}"
                setOnClickListener {
                    if (unread) markRead(listOf(notice.eventId))
                    onOpenSession(notice.sessionId)
                    sheet.closeAnimated()
                }
            }
            val top = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            if (unread) {
                val dot = View(context).apply {
                    background = context.tideRounded(R.color.brand, 4)
                }
                top.addView(dot, LinearLayout.LayoutParams(tideDp(7), tideDp(7)).apply { marginEnd = tideDp(8) })
            }
            top.addView(context.tideText(notice.title, 15f, R.color.text_primary, if (unread) 600 else 500, maxLines = 2).apply {
                setPadding(0, 0, 0, 0)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            top.addView(context.tideText(relativeTime(notice.createdAt), 12f, R.color.text_secondary, 400).apply {
                setPadding(tideDp(8), 0, 0, 0)
            })
            row.addView(top)
            if (notice.summary.isNotBlank()) {
                row.addView(context.tideText(notice.summary, 13.5f, R.color.text_secondary, 400, maxLines = 3, lineSpacing = 1.3f).apply {
                    setPadding(0, tideDp(5), 0, 0)
                })
            }
            if (notice.workspace.isNotBlank()) {
                row.addView(context.tideText(notice.workspace, 12f, R.color.text_secondary, 400).apply {
                    setPadding(0, tideDp(4), 0, 0)
                })
            }
            if (unread) {
                row.background = context.tidePanel(Tide.TASK_RADIUS, interactive = true)
            }
            sheet.content.addView(row, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = tideDp(8) })
        }
    }

    private fun markRead(eventIds: List<String>?) {
        val id = deviceId ?: return
        if (markingRead || !started || id != GatewayPrefs.activeId(context)) return
        val requestGeneration = deviceGeneration
        val base = GatewayPrefs.serverBaseUrl(context, id) ?: return
        val cookie = GatewayPrefs.cookieHeader(context, id) ?: return
        markingRead = true
        noticeError = null
        val payload = if (eventIds == null) JSONObject().put("all", true)
        else JSONObject().put("eventIds", org.json.JSONArray(eventIds))
        val request = Request.Builder()
            .url("${base.trimEnd('/')}/__gw/notify/read")
            .header("Cookie", cookie)
            .header("x-gw-request", "1")
            .header("content-type", "application/json")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()
        workClient.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                workHandler.post {
                    if (requestGeneration != deviceGeneration || id != GatewayPrefs.activeId(context)) return@post
                    markingRead = false
                    noticeError = "未能保存通知的已读状态，请检查连接后重试。"
                    render()
                    openSheet?.let { populateNoticeSheet(it) }
                }
            }

            override fun onResponse(call: Call, response: Response) {
                val success = response.use { it.isSuccessful }
                workHandler.post {
                    if (requestGeneration != deviceGeneration || id != GatewayPrefs.activeId(context)) return@post
                    markingRead = false
                    if (!success) {
                        noticeError = "未能保存通知的已读状态，请重试。"
                        render()
                        openSheet?.let { populateNoticeSheet(it) }
                        return@post
                    }
                    val current = snapshot ?: return@post
                    val nextIds = if (eventIds == null) current.events.map { it.eventId }.toSet()
                    else current.readEventIds + eventIds
                    val next = current.copy(readEventIds = nextIds)
                    // A snapshot already in flight may still contain the old unread set.
                    if (loading) {
                        generation++
                        loading = false
                        scheduleRefresh()
                    }
                    snapshot = next
                    context.saveSnapshot(id, next)
                    onUnreadChange(next.unreadCount)
                    render()
                    openSheet?.let { populateNoticeSheet(it) }
                }
            }
        })
    }

    private fun relativeTime(value: String?): String {
        if (value.isNullOrBlank()) return "时间未知"
        return try {
            val instant = Instant.parse(value)
            val elapsed = Duration.between(instant, Instant.now())
            when {
                elapsed.isNegative || elapsed.seconds < 45 -> "刚刚"
                elapsed.toMinutes() < 60 -> "${elapsed.toMinutes()} 分钟前"
                elapsed.toHours() < 24 -> "${elapsed.toHours()} 小时前"
                else -> DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.systemDefault()).format(instant)
            }
        } catch (_: Exception) {
            value.take(16).replace('T', ' ')
        }
    }

    private companion object {
        val workClient: OkHttpClient = OkHttpClient.Builder()
            .callTimeout(8, TimeUnit.SECONDS)
            .build()
    }
}

/** Retain every field the workbench needs when a fresh response is temporarily unavailable. */
internal fun ActivitySnapshot.toCacheJson(): String {
    fun ActivityTask.json() = JSONObject()
        .put("sessionId", sessionId).put("title", title).put("workspace", workspace)
        .put("state", state).put("pendingKinds", org.json.JSONArray(pendingKinds))
        .put("turn", turn ?: JSONObject.NULL).put("step", step ?: JSONObject.NULL)
        .put("tool", tool ?: JSONObject.NULL).put("updatedAt", updatedAt ?: JSONObject.NULL)
        .put("lastReply", lastReply ?: JSONObject.NULL)
    fun ActivityNotice.json() = JSONObject()
        .put("seq", seq).put("eventId", eventId).put("kind", kind).put("sessionId", sessionId)
        .put("sessionTitle", title).put("workspace", workspace).put("summary", summary)
        .put("createdAt", createdAt ?: JSONObject.NULL)
    return JSONObject()
        .put("tasks", org.json.JSONArray(tasks.map { it.json() }))
        .put("events", org.json.JSONArray(events.map { it.json() }))
        .put("readEventIds", org.json.JSONArray(readEventIds.toList()))
        .put("latestSeq", latestSeq)
        .put("freshness", JSONObject().put("state", freshness.name.lowercase()).put("observedAt", observedAt ?: JSONObject.NULL))
        .toString()
}
