package io.github.lengsukq.dshgateway

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.appcompat.widget.AppCompatButton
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
import kotlin.math.roundToInt

/**
 * Native overview of what needs attention. Conversation, approvals and uploads
 * remain in the DSH WebView; this screen never copies their authoring surface.
 */
internal class GatewayWorkbenchView(context: Context) : FrameLayout(context) {
    var onOpenSession: (String) -> Unit = {}
    var onOpenConnection: () -> Unit = {}

    private val handler = Handler(Looper.getMainLooper())
    private val client = OkHttpClient.Builder().callTimeout(8, TimeUnit.SECONDS).build()
    private val summaryTitle = text(22, R.color.text_primary, true)
    private val summaryDetail = text(14, R.color.text_secondary)
    private val noticesButton = smallButton("通知")
    private lateinit var scrollView: ScrollView
    private val summaryCard = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(16), dp(18), dp(12))
        setBackgroundResource(R.drawable.bg_card)
    }
    private val filterRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    private val contentList = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val noticeList = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val noticeSection = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
    }
    private val noticeCount = text(22, R.color.text_primary, true)
    private val noticeReadAll = smallButton("全部已读")
    private val refreshButton = smallButton("刷新")
    private val connectionButton = smallButton("连接详情")
    private val filterButtons = mutableMapOf<TaskFilter, AppCompatButton>()
    private var activeFilter = TaskFilter.ALL
    private var snapshot: ActivitySnapshot? = null
    private var started = false
    private var loading = false
    private var generation = 0
    private var offlineNotice: String? = null
    private var noticeError: String? = null
    private var markingRead = false

    init {
        setBackgroundColor(color(R.color.page_background))
        scrollView = ScrollView(context).apply { isFillViewport = true; isVerticalScrollBarEnabled = false }
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(22), dp(20), dp(24))
        }
        scrollView.addView(column, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(scrollView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        val header = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.TOP }
        val heading = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        heading.addView(text(28, R.color.text_primary, true).apply { text = "工作台" })
        heading.addView(text(14, R.color.text_secondary).apply {
            text = "先处理需要你的事项，再接续原来的会话。"
            setPadding(0, dp(5), 0, 0)
        })
        header.addView(heading, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        refreshButton.setOnClickListener { refresh() }
        header.addView(refreshButton)
        column.addView(header)

        summaryCard.addView(summaryTitle)
        summaryCard.addView(summaryDetail, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(5)
        })
        val summaryActions = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        connectionButton.setOnClickListener { onOpenConnection() }
        noticesButton.setOnClickListener {
            scrollView.post { scrollView.smoothScrollTo(0, noticeSection.top) }
        }
        summaryActions.addView(noticesButton)
        summaryActions.addView(connectionButton)
        summaryCard.addView(summaryActions)
        column.addView(summaryCard, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(20)
        })

        val filterScroll = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(filterRow)
        }
        column.addView(filterScroll, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(12)
        })
        TaskFilter.entries.forEach { filter ->
            val chip = AppCompatButton(context).apply {
                isAllCaps = false
                textSize = 14f
                minimumHeight = dp(44)
                minHeight = dp(44)
                minimumWidth = 0
                minWidth = 0
                setPadding(dp(14), dp(4), dp(14), dp(4))
                stateListAnimator = null
                setOnClickListener {
                    activeFilter = filter
                    render()
                }
            }
            filterButtons[filter] = chip
            filterRow.addView(chip, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, dp(44)).apply {
                marginEnd = dp(6)
            })
        }
        column.addView(contentList, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        })

        val noticeHead = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        noticeHead.addView(noticeCount, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        noticeReadAll.setOnClickListener { markRead(null) }
        noticeHead.addView(noticeReadAll)
        noticeSection.addView(noticeHead)
        noticeSection.addView(noticeList, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(4)
        })
        column.addView(noticeSection, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(26)
        })

    }

    fun start() {
        if (started) return
        started = true
        render()
        refresh()
    }

    fun stop() {
        started = false
        generation += 1
        handler.removeCallbacksAndMessages(null)
        loading = false
    }

    private fun refresh() {
        if (!started || loading) return
        val base = GatewayPrefs.serverBaseUrl(context)
        val cookie = GatewayPrefs.cookieHeader(context)
        if (base.isNullOrBlank() || cookie.isNullOrBlank()) {
            offlineNotice = "需要连接网关并登录后才能读取任务。"
            render()
            return
        }
        if (snapshot == null) {
            val cached = context.getSharedPreferences(CACHE_NAME, Context.MODE_PRIVATE).getString(base, null)
            if (cached != null) snapshot = runCatching { ActivitySnapshot.fromJson(cached) }.getOrNull()
            if (snapshot != null) offlineNotice = "正在刷新最近一次保存的任务。"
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
        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                handler.post {
                    if (requestGeneration != generation || !started) return@post
                    loading = false
                    offlineNotice = "无法刷新任务，显示的是上次结果。请检查连接后重试。"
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
                handler.post {
                    if (requestGeneration != generation || !started) return@post
                    loading = false
                    result.fold(
                        onSuccess = { next ->
                            snapshot = next
                            offlineNotice = null
                            context.getSharedPreferences(CACHE_NAME, Context.MODE_PRIVATE).edit()
                                .putString(base, next.toCacheJson()).apply()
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
        handler.removeCallbacks(refreshRunnable)
        handler.postDelayed(refreshRunnable, 5000)
    }

    private val refreshRunnable = Runnable { refresh() }

    private fun render() {
        val data = snapshot
        if (data == null) {
            summaryTitle.text = if (loading) "正在读取任务…" else "还没有任务状态"
            summaryDetail.text = offlineNotice ?: "登录并连接电脑端的 DSH 网关后，这里会显示需要你处理的事项。"
            noticesButton.visibility = View.GONE
            filterRow.visibility = View.GONE
            noticeSection.visibility = View.GONE
            contentList.removeAllViews()
            if (!loading) {
                contentList.addView(actionRow("打开连接") { onOpenConnection() })
            }
            renderRefresh()
            return
        }
        summaryTitle.text = when {
            data.waitingCount > 0 -> "${data.waitingCount} 项需要你处理"
            data.runningCount > 0 -> "${data.runningCount} 个任务正在运行"
            else -> "现在没有待处理任务"
        }
        noticesButton.visibility = View.VISIBLE
        noticesButton.text = if (data.unreadCount > 0) "通知 · ${data.unreadCount} 未读" else "通知"
        val observed = relativeTime(data.observedAt)
        summaryDetail.text = when {
            offlineNotice != null -> offlineNotice
            data.freshness == SnapshotFreshness.STALE -> "状态已过期 · 上次更新于 $observed。请检查电脑端是否仍在运行。"
            data.freshness == SnapshotFreshness.UNAVAILABLE -> "还没有收到电脑端的任务状态。电脑端升级后会自动出现。"
            else -> "更新于 $observed"
        }
        summaryDetail.setTextColor(color(if (data.freshness == SnapshotFreshness.STALE && offlineNotice == null) R.color.status_warning else R.color.text_secondary))
        filterRow.visibility = View.VISIBLE
        TaskFilter.entries.forEach { filter ->
            filterButtons.getValue(filter).apply {
                text = when (filter) {
                    TaskFilter.ALL -> "全部 ${data.tasks.size}"
                    TaskFilter.WAITING -> "待处理 ${data.waitingCount}"
                    TaskFilter.RUNNING -> "运行中 ${data.runningCount}"
                    TaskFilter.ENDED -> "已结束 ${data.endedCount}"
                }
                isSelected = filter == activeFilter
                setTextColor(color(if (filter == activeFilter) R.color.on_brand else R.color.text_secondary))
                background = chipBackground(filter == activeFilter)
            }
        }
        contentList.removeAllViews()
        val visible = data.tasksFor(activeFilter)
        if (visible.isEmpty()) {
            contentList.addView(text(15, R.color.text_secondary).apply {
                text = when (activeFilter) {
                    TaskFilter.WAITING -> "没有等待你处理的事项。"
                    TaskFilter.RUNNING -> "目前没有任务在运行。"
                    TaskFilter.ENDED -> "最近还没有结束的任务。"
                    TaskFilter.ALL -> "还没有任务。开始一个会话后，它会出现在这里。"
                }
                setPadding(dp(4), dp(20), dp(4), dp(20))
            })
        } else {
            visible.forEach {
                contentList.addView(taskRow(it), LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                contentList.addView(divider())
            }
        }
        noticeSection.visibility = View.VISIBLE
        noticeCount.text = if (data.unreadCount > 0) "未读通知 ${data.unreadCount}" else "最近通知"
        noticeReadAll.visibility = if (data.unreadCount > 0) View.VISIBLE else View.GONE
        noticeReadAll.isEnabled = !markingRead
        noticeReadAll.text = if (markingRead) "保存中…" else "全部已读"
        noticeList.removeAllViews()
        noticeError?.let { message ->
            noticeList.addView(text(14, R.color.status_error).apply {
                text = message
                setPadding(dp(4), dp(4), dp(4), dp(10))
            })
        }
        if (data.events.isEmpty()) {
            noticeList.addView(text(15, R.color.text_secondary).apply {
                text = "还没有通知。需要审批或会话结束时，会保留在这里。"
                setPadding(dp(4), dp(12), dp(4), dp(4))
            })
        } else {
            data.events.take(8).forEach {
                noticeList.addView(noticeRow(it, it.eventId in data.readEventIds), LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                noticeList.addView(divider())
            }
        }
        renderRefresh()
    }

    private fun renderRefresh() {
        refreshButton.isEnabled = !loading
        refreshButton.text = if (loading) "刷新中…" else "刷新"
        refreshButton.alpha = if (loading) 0.6f else 1f
    }

    private fun taskRow(task: ActivityTask): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            minimumHeight = dp(72)
            setPadding(dp(4), dp(14), dp(4), dp(14))
            background = rowRipple()
            contentDescription = "${task.statusLabel()}，${task.title}，${task.progressLabel()}"
            setOnClickListener { onOpenSession(task.sessionId) }
        }
        val top = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val label = text(13, statusColor(task.state), true).apply { text = task.statusLabel() }
        top.addView(label, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        top.addView(text(12, R.color.text_secondary).apply {
            text = relativeTime(task.updatedAt)
            fontFeatureSettings = "tnum"
        })
        row.addView(top)
        row.addView(text(18, R.color.text_primary, true).apply {
            text = task.title
            setPadding(0, dp(3), 0, 0)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        task.progressLabel().takeIf { it.isNotBlank() }?.let {
            row.addView(text(14, R.color.text_secondary).apply {
                text = it
                setPadding(0, dp(4), 0, 0)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            })
        }
        task.lastReply?.takeIf { it.isNotBlank() }?.let {
            row.addView(text(15, R.color.text_primary).apply {
                text = it
                setPadding(0, dp(7), 0, 0)
                maxLines = 3
                ellipsize = TextUtils.TruncateAt.END
            })
        }
        return row
    }

    private fun noticeRow(notice: ActivityNotice, read: Boolean): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            minimumHeight = dp(64)
            setPadding(dp(4), dp(12), dp(4), dp(12))
            background = rowRipple()
            contentDescription = "${if (read) "已读" else "未读"}，${notice.title}，${notice.summary}"
            setOnClickListener {
                markRead(listOf(notice.eventId))
                onOpenSession(notice.sessionId)
            }
        }
        val top = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(text(15, R.color.text_primary, !read).apply {
            text = if (read) notice.title else "● ${notice.title}"
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        top.addView(text(12, R.color.text_secondary).apply { text = relativeTime(notice.createdAt) })
        row.addView(top)
        row.addView(text(14, R.color.text_secondary).apply {
            text = notice.summary
            setPadding(0, dp(3), 0, 0)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        return row
    }

    private fun markRead(eventIds: List<String>?) {
        if (markingRead) return
        val base = GatewayPrefs.serverBaseUrl(context) ?: return
        val cookie = GatewayPrefs.cookieHeader(context) ?: return
        markingRead = true
        noticeError = null
        render()
        val payload = if (eventIds == null) JSONObject().put("all", true)
        else JSONObject().put("eventIds", org.json.JSONArray(eventIds))
        val request = Request.Builder()
            .url("${base.trimEnd('/')}/__gw/notify/read")
            .header("Cookie", cookie)
            .header("x-gw-request", "1")
            .header("content-type", "application/json")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()
        client.newCall(request).enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                handler.post {
                    markingRead = false
                    noticeError = "未能保存通知的已读状态，请检查连接后重试。"
                    render()
                }
            }
            override fun onResponse(call: Call, response: Response) {
                val success = response.use { it.isSuccessful }
                handler.post {
                    markingRead = false
                    if (!success) {
                        noticeError = "未能保存通知的已读状态，请重试。"
                        render()
                        return@post
                    }
                    val current = snapshot ?: return@post
                    val nextIds = if (eventIds == null) current.events.map { it.eventId }.toSet()
                    else current.readEventIds + eventIds
                    snapshot = current.copy(readEventIds = nextIds)
                    render()
                }
            }
        })
    }

    private fun actionRow(label: String, action: () -> Unit): View =
        smallButton(label).apply {
            setOnClickListener { action() }
            layoutParams = LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
        }

    private fun divider() = View(context).apply {
        setBackgroundColor(color(R.color.divider))
        layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(1))
    }

    private fun statusColor(state: String): Int = when (state) {
        "needs_input" -> R.color.status_warning
        "running" -> R.color.brand
        "completed" -> R.color.status_connected
        "failed" -> R.color.status_error
        else -> R.color.text_secondary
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

    private fun text(size: Int, @androidx.annotation.ColorRes tint: Int, bold: Boolean = false) =
        TextView(context).apply {
            textSize = size.toFloat()
            setTextColor(color(tint))
            if (bold) typeface = Typeface.create("sans-serif", Typeface.BOLD)
            else typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        }

    private fun smallButton(label: String) = AppCompatButton(context).apply {
        text = label
        textSize = 14f
        isAllCaps = false
        minimumHeight = dp(44)
        minHeight = dp(44)
        minimumWidth = dp(44)
        setPadding(dp(10), dp(4), dp(10), dp(4))
        stateListAnimator = null
        backgroundTintList = null
        setBackgroundResource(R.drawable.bg_button_text)
        setTextColor(color(R.color.brand))
    }

    private fun chipBackground(active: Boolean) = RippleDrawable(
        ColorStateList.valueOf(color(R.color.outline_ripple)),
        GradientDrawable().apply {
            cornerRadius = dp(22).toFloat()
            setColor(color(if (active) R.color.brand else R.color.surface))
            if (!active) setStroke(dp(1), color(R.color.border))
        },
        null,
    )

    private fun rowRipple() = RippleDrawable(ColorStateList.valueOf(color(R.color.outline_ripple)), null, null)

    private fun color(id: Int) = ContextCompat.getColor(context, id)
    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    private companion object {
        const val CACHE_NAME = "gateway_workbench_cache"
    }
}

/** Retain every field the workbench needs when a fresh response is temporarily unavailable. */
private fun ActivitySnapshot.toCacheJson(): String {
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
