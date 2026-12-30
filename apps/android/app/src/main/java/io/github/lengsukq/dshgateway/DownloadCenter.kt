package io.github.lengsukq.dshgateway

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.DocumentsContract as Docs
import android.text.TextUtils
import android.text.format.Formatter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

private object Transfers {
    val queue = Executors.newSingleThreadExecutor()
    val client = OkHttpClient.Builder().followSslRedirects(false).addNetworkInterceptor { chain ->
        val origin = chain.call().request().url
        val url = chain.request().url
        if (origin.host != url.host || origin.port != url.port || origin.scheme != url.scheme) {
            throw IOException("Cross-origin redirect")
        }
        chain.proceed(chain.request())
    }.build()
    val active = ConcurrentHashMap<String, Call>()
}

internal class DownloadCenter(private val host: MainActivity, private val pick: () -> Unit) {
    private val app = host.applicationContext
    private val prefs = app.getSharedPreferences("downloads", Context.MODE_PRIVATE)
    private val resolver = app.contentResolver
    private var sheet: TideSheet? = null
    private var offerSheet: TideSheet? = null
    private var lastSignature = ""

    private fun toast(text: String) = Toast.makeText(host, text, Toast.LENGTH_LONG).show()

    fun directory(uri: Uri?) {
        try {
            if (uri != null) {
                resolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
                )
            }
            prefs.edit().putString("tree", uri?.toString()).apply()
            lastSignature = ""
            render()
        } catch (_: SecurityException) {
            toast("目录不可写，请重新选择")
        }
    }

    fun offer(raw: String, disposition: String?, mime: String?, base: String?) {
        val url = raw.toHttpUrlOrNull()
        val origin = base?.toHttpUrlOrNull()
        if (url == null || origin == null ||
            url.scheme != origin.scheme || url.host != origin.host || url.port != origin.port ||
            url.username.isNotEmpty() || url.password.isNotEmpty()
        ) {
            toast("仅支持当前网关的 HTTP(S) 文件直链")
            return
        }
        val path = if (url.encodedPath == "/api/file") url.queryParameter("path") else null
        val name = (path?.substringAfterLast('\\') ?: URLUtil.guessFileName(raw, disposition, mime))
            .substringAfterLast('/')
            .replace(Regex("[\\p{C}\\\\:*?\"<>|]"), "_")
            .takeLast(72)
            .trim('.', ' ')
            .ifBlank { "download" }

        offerSheet?.dismiss()
        val dialog = TideSheet(host, "确认下载", heightFraction = 0.46f)
        offerSheet = dialog
        dialog.setOnDismissListener { if (offerSheet === dialog) offerSheet = null }

        val card = glassCard().apply {
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        val fileRow = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fileRow.addView(fileBadge(name, 48))
        val meta = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
        }
        meta.addView(host.tideText(name, 16f, R.color.text_primary, 600, maxLines = 2, lineSpacing = 1.24f).apply {
            ellipsize = TextUtils.TruncateAt.MIDDLE
        })
        val folderText = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        folderText.addView(host.tideIcon(R.drawable.ic_folder, 13, R.color.text_hint), LinearLayout.LayoutParams(dp(14), dp(14)))
        folderText.addView(host.tideText(formatFolder(folder()), 12.5f, R.color.text_secondary, 400, maxLines = 1).apply {
            ellipsize = TextUtils.TruncateAt.MIDDLE
            setPadding(dp(5), 0, 0, 0)
        })
        meta.addView(folderText)
        fileRow.addView(meta, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(13) })
        card.addView(fileRow)
        dialog.content.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(16) })

        val primary = pillButton(
            label = "下载并打开",
            fill = R.color.brand,
            textColor = R.color.on_brand,
            icon = R.drawable.ic_download,
            ripple = R.color.primary_ripple,
        ) {
            dialog.closeAnimated()
            enqueue(url, name, true)
        }
        val secondary = pillButton(
            label = "仅下载保存",
            fill = R.color.surface,
            textColor = R.color.text_primary,
            stroke = R.color.border,
        ) {
            dialog.closeAnimated()
            enqueue(url, name, false)
        }
        dialog.content.addView(primary, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        dialog.content.addView(secondary, LinearLayout.LayoutParams(-1, -2))
        dialog.show()
    }

    private fun folder(): String =
        prefs.getString("tree", null)?.let { Docs.getTreeDocumentId(Uri.parse(it)) } ?: DEFAULT_FOLDER_LABEL

    private fun formatFolder(raw: String): String {
        val value = raw.trim()
        return when {
            value == DEFAULT_FOLDER_LABEL || value.startsWith("应用内部") -> "应用内部目录（卸载时清除）"
            value == "primary:" || value == "primary" -> "内部存储"
            value.startsWith("primary:") -> "内部存储 / " + value.removePrefix("primary:").replace("/", " / ")
            value.startsWith("home:") -> "用户目录 / " + value.removePrefix("home:").replace("/", " / ")
            value.matches(Regex("^[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}:.*")) ->
                "SD 卡 / " + value.substringAfter(':').replace("/", " / ")
            else -> value.replace("/", " / ")
        }
    }

    private fun enqueue(url: HttpUrl, name: String, auto: Boolean) {
        val request = Request.Builder().url(url)
        CookieManager.getInstance().getCookie(url.toString())?.let { request.header("Cookie", it) }
        val call = Transfers.client.newCall(request.build())
        val key = "file-${UUID.randomUUID()}"
        val tree = prefs.getString("tree", null)?.let(Uri::parse)
        val record = JSONObject()
            .put("name", name)
            .put("time", System.currentTimeMillis())
            .put("folder", folder())
            .put("status", "queued")
            .put("bytes", 0L)
            .put("totalBytes", -1L)

        fun save(state: String, status: String? = null, bytes: Long? = null, total: Long? = null) {
            record.put("state", state)
            if (status != null) record.put("status", status)
            if (bytes != null) record.put("bytes", bytes)
            if (total != null) record.put("totalBytes", total)
            prefs.edit().putString(key, record.toString()).apply()
        }

        Transfers.active[key] = call
        save("排队中", status = "queued")
        lastSignature = ""
        sheet?.dismiss()
        sheet = null
        show()

        Transfers.queue.execute {
            var target: Uri? = null
            var local: File? = null
            try {
                check(!call.isCanceled())
                save("下载中", status = "running")
                call.execute().use { response ->
                    check(response.isSuccessful) { "HTTP ${response.code}" }
                    val body = requireNotNull(response.body)
                    val type = response.header("Content-Type")?.substringBefore(';') ?: "application/octet-stream"
                    check(type != "text/html" || name.endsWith(".html", true)) { "请检查登录状态" }
                    val uri = if (tree == null) {
                        val dir = File(app.filesDir, "downloads/$key")
                        check(dir.mkdirs())
                        val file = File(dir, name)
                        local = file
                        FileProvider.getUriForFile(app, "${app.packageName}.uploads", file)
                    } else {
                        val parent = Docs.buildDocumentUriUsingTree(tree, Docs.getTreeDocumentId(tree))
                        requireNotNull(Docs.createDocument(resolver, parent, type, name))
                    }
                    target = uri
                    record.put("uri", uri.toString()).put("type", type).put("local", tree == null)
                    val total = body.contentLength()
                    save("下载中", status = "running", bytes = 0L, total = total)
                    var bytes = 0L
                    var last = 0L
                    requireNotNull(resolver.openOutputStream(uri)).use { output ->
                        val input = body.byteStream()
                        val buffer = ByteArray(65536)
                        while (true) {
                            check(!call.isCanceled())
                            val size = input.read(buffer)
                            if (size < 0) break
                            output.write(buffer, 0, size)
                            bytes += size
                            val now = SystemClock.elapsedRealtime()
                            if (now - last > 300) {
                                val text = if (total > 0) {
                                    "下载中 · ${bytes * 100 / total}%"
                                } else {
                                    "下载中 · ${Formatter.formatFileSize(app, bytes)}"
                                }
                                save(text, status = "running", bytes = bytes, total = total)
                                last = now
                            }
                        }
                    }
                    check(total < 0 || bytes == total)
                    save("已完成 · ${Formatter.formatFileSize(app, bytes)}", status = "done", bytes = bytes, total = bytes)
                }
                if (auto) {
                    host.runOnUiThread {
                        if (host.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                            runCatching { open(record) }.onFailure { toast("文件已保存，没有可用的打开方式") }
                        }
                    }
                }
            } catch (e: Exception) {
                val cleaned = runCatching {
                    local?.delete() ?: target?.let { Docs.deleteDocument(resolver, it) } ?: true
                }.getOrDefault(false)
                if (cleaned) record.remove("uri")
                val stateText = if (call.isCanceled()) {
                    "已取消"
                } else {
                    "下载失败 · ${e.message?.takeIf { it.startsWith("HTTP ") } ?: "请检查连接、登录和目录权限"}"
                }
                save(stateText, status = if (call.isCanceled()) "canceled" else "failed")
            } finally {
                Transfers.active.remove(key)
            }
        }
    }

    private fun open(record: JSONObject) {
        val uri = Uri.parse(record.getString("uri"))
        val type = resolver.getType(uri)?.takeUnless { it == "application/octet-stream" } ?: record.getString("type")
        host.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    fun show() {
        if (sheet != null && sheet?.isShowing == true) {
            render()
            return
        }
        lastSignature = ""
        val panel = TideSheet(host, "下载中心", heightFraction = 0.84f)
        sheet = panel
        panel.setOnDismissListener { if (sheet === panel) sheet = null }
        panel.show()
        fun tick() {
            if (sheet !== panel) return
            render()
            if (Transfers.active.isNotEmpty()) {
                panel.content.postDelayed({ tick() }, 350)
            }
        }
        tick()
    }

    private fun render() {
        val panel = sheet ?: return
        val content = panel.content
        val currentFolder = folder()
        val entries = prefs.all.filterKeys { it.startsWith("file-") }
            .mapNotNull { (k, v) -> runCatching { k to JSONObject(v as String) }.getOrNull() }
            .sortedByDescending { it.second.optLong("time", 0L) }
        val (active, history) = entries.partition { Transfers.active.containsKey(it.first) }

        val signature = buildString {
            append(currentFolder)
            append('|').append(active.size).append('|').append(history.size)
            entries.forEach { (k, v) ->
                append('|').append(k).append(':').append(v.optString("state"))
                    .append(':').append(v.optLong("bytes", -1L))
                    .append(':').append(v.has("uri"))
            }
        }
        if (signature == lastSignature) return
        lastSignature = signature

        // Header action: compact clear pill when history exists.
        panel.headerActions.removeAllViews()
        if (history.isNotEmpty()) {
            val clearBtn = host.tideText("清空记录", 12.5f, R.color.status_error, 600).apply {
                gravity = Gravity.CENTER
                background = host.tideRipple(R.color.danger_soft, 999, ripple = R.color.outline_ripple)
                minimumHeight = dp(48)
                setPadding(dp(12), dp(7), dp(12), dp(7))
                isClickable = true
                isFocusable = true
                tidePressScale(0.95f)
                setOnClickListener {
                    confirm(
                        title = "清空历史记录",
                        message = "仅移除 ${history.size} 条历史记录，已下载文件和进行中的队列会保留。应用内部目录的文件移除记录后将无法在此处打开。",
                        confirmLabel = "清空记录",
                        destructive = true,
                    ) {
                        val edit = prefs.edit()
                        history.forEach { edit.remove(it.first) }
                        edit.apply()
                    }
                }
            }
            panel.headerActions.addView(clearBtn)
        }

        content.removeAllViews()

        // 1. Save Directory card
        content.addView(directoryCard(currentFolder), LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(4)
            bottomMargin = dp(18)
        })

        // 2. Active Queue section (only shown when non-empty)
        if (active.isNotEmpty()) {
            content.addView(sectionHeader("下载队列", active.size, highlight = true), LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(10)
            })
            active.forEach { (key, record) ->
                content.addView(queueCard(key, record), LinearLayout.LayoutParams(-1, -2).apply {
                    bottomMargin = dp(10)
                })
            }
            content.addView(View(host), LinearLayout.LayoutParams(0, dp(10)))
        }

        // 3. History section
        content.addView(sectionHeader("历史记录", history.size, highlight = false), LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(10)
        })
        if (history.isEmpty()) {
            content.addView(emptyCard(), LinearLayout.LayoutParams(-1, -2))
        } else {
            history.forEach { (key, record) ->
                content.addView(historyCard(key, record), LinearLayout.LayoutParams(-1, -2).apply {
                    bottomMargin = dp(12)
                })
            }
        }
    }

    private fun directoryCard(currentFolder: String): View {
        val hasCustom = prefs.contains("tree")
        val card = glassCard().apply {
            setPadding(dp(18), dp(18), dp(18), dp(16))
        }
        val top = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val iconTile = FrameLayout(host).apply {
            background = host.tideRounded(R.color.accent_soft, 20)
            addView(host.tideIcon(R.drawable.ic_folder, 21, R.color.brand), FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
        }
        top.addView(iconTile, LinearLayout.LayoutParams(dp(44), dp(44)))

        val info = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
        info.addView(host.tideText("保存目录", 15f, R.color.text_primary, 600))
        info.addView(host.tideText(formatFolder(currentFolder), 13f, R.color.text_secondary, 400, maxLines = 2, lineSpacing = 1.25f).apply {
            ellipsize = TextUtils.TruncateAt.MIDDLE
            setPadding(0, dp(3), 0, 0)
        })
        top.addView(info, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
        card.addView(top)

        val actions = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        actions.addView(
            pillButton(
                label = if (hasCustom) "更换目录" else "选择保存目录",
                fill = R.color.accent_soft,
                textColor = R.color.brand,
                icon = R.drawable.ic_folder,
                action = pick,
            ),
            LinearLayout.LayoutParams(0, -2, 1f),
        )
        if (hasCustom) {
            actions.addView(
                pillButton(
                    label = "恢复默认",
                    fill = R.color.surface_muted,
                    textColor = R.color.text_secondary,
                ) { directory(null) },
                LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) },
            )
        }
        arrangeActions(actions)
        card.addView(actions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        return card
    }

    private fun sectionHeader(title: String, count: Int, highlight: Boolean): View =
        LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), 0)
            addView(host.tideText(title, 13.5f, R.color.text_secondary, 600))
            val badge = host.tideText(
                count.toString(),
                11.5f,
                if (highlight) R.color.brand else R.color.text_secondary,
                600,
            ).apply {
                fontFeatureSettings = "tnum"
                background = host.tideRounded(if (highlight) R.color.accent_soft else R.color.surface_muted, 999)
                setPadding(dp(8), dp(2), dp(8), dp(2))
            }
            addView(badge, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        }

    private fun queueCard(key: String, record: JSONObject): View {
        val name = record.optString("name", "未命名文件")
        val state = record.optString("state", "排队中")
        val bytes = record.optLong("bytes", 0L)
        val total = record.optLong("totalBytes", -1L)
        val percent = if (total > 0L) ((bytes * 100L) / total).toInt().coerceIn(0, 100) else -1

        val card = glassCard().apply {
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        val row = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        row.addView(fileBadge(name, 42))
        val info = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
        info.addView(host.tideText(name, 14.5f, R.color.text_primary, 600, maxLines = 1).apply {
            ellipsize = TextUtils.TruncateAt.MIDDLE
        })
        info.addView(host.tideText(state, 12f, R.color.brand, 500, maxLines = 1).apply {
            fontFeatureSettings = "tnum"
            setPadding(0, dp(3), 0, 0)
        })
        row.addView(info, LinearLayout.LayoutParams(0, -2, 1f).apply {
            marginStart = dp(12)
            marginEnd = dp(10)
        })
        row.addView(
            pillButton(
                label = "取消",
                fill = R.color.surface_muted,
                textColor = R.color.text_secondary,
                horizontalPadDp = 12,
                textSizeSp = 12.5f,
            ) { Transfers.active[key]?.cancel() },
        )
        card.addView(row)

        val progress = ProgressBar(host, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            isIndeterminate = percent < 0
            if (percent >= 0) this.progress = percent
            progressTintList = ColorStateList.valueOf(host.tideColor(R.color.brand))
            progressBackgroundTintList = ColorStateList.valueOf(host.tideColor(R.color.surface_muted))
            indeterminateTintList = ColorStateList.valueOf(host.tideColor(R.color.brand))
            val track = GradientDrawable().apply {
                setColor(host.tideColor(R.color.surface_muted))
                cornerRadius = dp(4).toFloat()
            }
            val fill = android.graphics.drawable.ClipDrawable(
                GradientDrawable().apply {
                    setColor(host.tideColor(R.color.brand))
                    cornerRadius = dp(4).toFloat()
                },
                Gravity.START,
                android.graphics.drawable.ClipDrawable.HORIZONTAL,
            )
            if (percent >= 0) {
                progressDrawable = LayerDrawable(arrayOf(track, fill)).apply {
                    setId(0, android.R.id.background)
                    setId(1, android.R.id.progress)
                }
            }
        }
        card.addView(progress, LinearLayout.LayoutParams(-1, dp(5)).apply { topMargin = dp(12) })
        return card
    }

    private fun historyCard(key: String, record: JSONObject): View {
        val name = record.optString("name", "未命名文件")
        val rawState = record.optString("state", "")
        val rawFolder = record.optString("folder", DEFAULT_FOLDER_LABEL)
        val timeMs = record.optLong("time", 0L)
        val hasUri = record.has("uri")
        val status = resolveStatus(record, rawState)
        val sizeText = resolveSizeText(record, rawState)
        val timeText = formatRelativeTime(timeMs)

        val card = glassCard().apply {
            setPadding(dp(16), dp(15), dp(16), dp(13))
        }

        // Top row: extension badge + filename & meta chips
        val top = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(fileBadge(name, 44))
        val info = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
        info.addView(host.tideText(name, 15f, R.color.text_primary, 600, maxLines = 2, lineSpacing = 1.2f).apply {
            ellipsize = TextUtils.TruncateAt.MIDDLE
        })
        val metaRow = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, 0)
        }
        metaRow.addView(statusPill(status.label, status.bg, status.fg))
        val extra = listOfNotNull(sizeText.takeIf { it.isNotBlank() }, timeText.takeIf { it.isNotBlank() }).joinToString(" · ")
        if (extra.isNotBlank()) {
            metaRow.addView(host.tideText(extra, 12f, R.color.text_secondary, 400, maxLines = 1).apply {
                fontFeatureSettings = "tnum"
                setPadding(dp(8), 0, 0, 0)
            })
        }
        info.addView(metaRow)
        top.addView(info, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12) })
        card.addView(top)

        // Detail failure reason if any
        if (status.detail != null) {
            card.addView(host.tideText(status.detail, 12f, R.color.status_error, 400, maxLines = 2).apply {
                setPadding(0, dp(8), 0, 0)
            })
        }

        // Folder line
        val folderRow = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        folderRow.addView(host.tideIcon(R.drawable.ic_folder, 13, R.color.text_hint), LinearLayout.LayoutParams(dp(14), dp(14)))
        folderRow.addView(host.tideText(formatFolder(rawFolder), 12f, R.color.text_hint, 400, maxLines = 1).apply {
            ellipsize = TextUtils.TruncateAt.MIDDLE
            setPadding(dp(5), 0, 0, 0)
        })
        card.addView(folderRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        // Subtle hairline divider
        card.addView(View(host).apply {
            setBackgroundColor(host.tideColor(R.color.divider))
        }, LinearLayout.LayoutParams(-1, dp(1).coerceAtLeast(1)).apply {
            topMargin = dp(12)
            bottomMargin = dp(10)
        })

        // Action pills row
        val actions = LinearLayout(host).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        if (status.done && hasUri) {
            actions.addView(
                pillButton(
                    label = "打开",
                    fill = R.color.brand,
                    textColor = R.color.on_brand,
                    icon = R.drawable.ic_open_external,
                    ripple = R.color.primary_ripple,
                    horizontalPadDp = 14,
                ) { open(record) },
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) },
            )
        }
        actions.addView(
            pillButton(
                label = "移除记录",
                fill = R.color.surface_muted,
                textColor = R.color.text_secondary,
                horizontalPadDp = 12,
                textSizeSp = 12.5f,
            ) {
                confirm(
                    title = "移除记录",
                    message = "仅移除这条记录，已下载文件会保留。应用内部目录的文件移除记录后将无法在此处打开。",
                    confirmLabel = "移除",
                    destructive = false,
                ) { prefs.edit().remove(key).apply() }
            },
            if (status.done && hasUri) {
                LinearLayout.LayoutParams(-2, -2).apply { if (hasUri) marginEnd = dp(8) }
            } else {
                LinearLayout.LayoutParams(0, -2, 1f).apply { if (hasUri) marginEnd = dp(8) }
            },
        )
        if (hasUri) {
            actions.addView(
                pillButton(
                    label = "删除",
                    fill = R.color.danger_soft,
                    textColor = R.color.status_error,
                    icon = R.drawable.ic_trash,
                    horizontalPadDp = 12,
                    textSizeSp = 12.5f,
                ) {
                    confirm(
                        title = "删除文件",
                        message = "将永久删除「$name」及其记录，此操作无法撤销。",
                        confirmLabel = "删除文件",
                        destructive = true,
                    ) {
                        val uri = Uri.parse(record.getString("uri"))
                        val deleted = if (record.optBoolean("local", false)) {
                            resolver.delete(uri, null, null) > 0
                        } else {
                            Docs.deleteDocument(resolver, uri)
                        }
                        check(deleted)
                        prefs.edit().remove(key).apply()
                    }
                },
            )
        }
        arrangeActions(actions)
        card.addView(actions)
        return card
    }

    private fun arrangeActions(actions: LinearLayout) {
        val config = host.resources.configuration
        if (config.fontScale <= 1.15f && config.screenWidthDp >= 360) return
        actions.orientation = LinearLayout.VERTICAL
        repeat(actions.childCount) { index ->
            actions.getChildAt(index).layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                if (index > 0) topMargin = dp(8)
            }
        }
    }

    private fun emptyCard(): View = glassCard().apply {
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(24), dp(28), dp(24), dp(28))
        val badge = FrameLayout(host).apply {
            background = host.tideRounded(R.color.accent_soft, 999)
            addView(host.tideIcon(R.drawable.ic_download, 24, R.color.brand), FrameLayout.LayoutParams(dp(26), dp(26), Gravity.CENTER))
        }
        addView(badge, LinearLayout.LayoutParams(dp(52), dp(52)))
        addView(host.tideText("还没有下载记录", 15.5f, R.color.text_primary, 600).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, 0)
        })
        addView(host.tideText("从会话、预览页或文件树下载的文件会显示在这里。", 13f, R.color.text_secondary, 400, lineSpacing = 1.4f).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, 0)
        })
    }

    private fun glassCard(): LinearLayout = LinearLayout(host).apply {
        orientation = LinearLayout.VERTICAL
        background = host.tidePanel(Tide.TASK_RADIUS)
        clipToOutline = true
    }

    private fun fileBadge(name: String, sizeDp: Int): View {
        val ext = name.substringAfterLast('.', "").lowercase()
        val (label, bg, fg) = when (ext) {
            "apk" -> Triple("APK", R.color.success_soft, R.color.status_connected)
            "pdf" -> Triple("PDF", R.color.danger_soft, R.color.status_error)
            "zip", "rar", "7z", "tar", "gz", "tgz" -> Triple(ext.uppercase().take(4), R.color.warning_soft, R.color.status_warning)
            "png", "jpg", "jpeg", "webp", "gif", "svg", "heic" -> Triple("IMG", R.color.accent_soft, R.color.brand)
            "mp4", "mov", "webm", "mkv" -> Triple("VID", R.color.accent_soft, R.color.brand)
            "mp3", "wav", "m4a", "flac", "ogg" -> Triple("AUD", R.color.accent_soft, R.color.brand)
            "doc", "docx", "pages" -> Triple("DOC", R.color.accent_soft, R.color.brand)
            "xls", "xlsx", "csv" -> Triple("XLS", R.color.success_soft, R.color.status_connected)
            "ppt", "pptx", "key" -> Triple("PPT", R.color.warning_soft, R.color.status_warning)
            "md", "txt", "json", "kt", "js", "ts", "py", "xml", "yml", "yaml" ->
                Triple(ext.uppercase().take(4), R.color.surface_muted, R.color.text_secondary)
            else -> Triple("FILE", R.color.surface_muted, R.color.text_secondary)
        }
        return FrameLayout(host).apply {
            layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
            background = host.tideRounded(bg, (sizeDp * 0.32f).toInt().coerceAtLeast(12))
            if (label == "FILE") {
                addView(host.tideIcon(R.drawable.ic_download, sizeDp / 2, fg), FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
            } else {
                addView(host.tideText(label, 12f, fg, 700).apply {
                    letterSpacing = 0.03f
                    gravity = Gravity.CENTER
                }, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            }
        }
    }

    private fun statusPill(label: String, @ColorRes bg: Int, @ColorRes fg: Int): View =
        host.tideText(label, 12f, fg, 600).apply {
            background = host.tideRounded(bg, 999)
            setPadding(dp(8), dp(2), dp(8), dp(2))
        }

    private fun pillButton(
        label: String,
        @ColorRes fill: Int,
        @ColorRes textColor: Int,
        @DrawableRes icon: Int? = null,
        @ColorRes stroke: Int? = null,
        @ColorRes ripple: Int = R.color.outline_ripple,
        horizontalPadDp: Int = 14,
        textSizeSp: Float = 13f,
        action: () -> Unit,
    ): View = LinearLayout(host).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        minimumHeight = dp(48)
        setPadding(dp(horizontalPadDp), 0, dp(horizontalPadDp), 0)
        background = host.tideRipple(fill, 999, stroke = stroke, ripple = ripple)
        isClickable = true
        isFocusable = true
        tidePressScale(0.96f)
        if (icon != null) {
            val iconSize = (textSizeSp + 2f).toInt()
            addView(host.tideIcon(icon, iconSize, textColor), LinearLayout.LayoutParams(dp(iconSize + 2), dp(iconSize + 2)).apply {
                marginEnd = dp(5)
            })
        }
        addView(host.tideText(label, textSizeSp, textColor, 600, maxLines = 1))
        setOnClickListener {
            runCatching(action).onFailure { toast("操作失败，请检查文件、打开方式或目录权限") }
        }
    }

    private data class StatusMeta(
        val label: String,
        @param:ColorRes val bg: Int,
        @param:ColorRes val fg: Int,
        val done: Boolean,
        val detail: String? = null,
    )

    private fun resolveStatus(record: JSONObject, rawState: String): StatusMeta {
        val status = record.optString("status", "")
        return when {
            status == "done" || rawState.startsWith("已完成") ->
                StatusMeta("已完成", R.color.success_soft, R.color.status_connected, done = true)
            status == "canceled" || rawState == "已取消" ->
                StatusMeta("已取消", R.color.surface_muted, R.color.text_secondary, done = false)
            status == "failed" || rawState.startsWith("下载失败") -> {
                val detail = rawState.substringAfter(" · ", "").takeIf { it.isNotBlank() }
                StatusMeta("失败", R.color.danger_soft, R.color.status_error, done = false, detail = detail)
            }
            status == "queued" || status == "running" || rawState.startsWith("下载中") || rawState == "排队中" ->
                StatusMeta("已中断", R.color.warning_soft, R.color.status_warning, done = false)
            else ->
                StatusMeta(rawState.ifBlank { "未知" }, R.color.surface_muted, R.color.text_secondary, done = false)
        }
    }

    private fun resolveSizeText(record: JSONObject, rawState: String): String {
        val bytes = record.optLong("bytes", -1L)
        if (bytes > 0L) return Formatter.formatFileSize(app, bytes)
        return rawState.substringAfter(" · ", "").takeIf { rawState.startsWith("已完成") && it.isNotBlank() }.orEmpty()
    }

    private fun formatRelativeTime(timeMs: Long): String {
        if (timeMs <= 0L) return ""
        val now = Instant.now()
        val then = Instant.ofEpochMilli(timeMs)
        val elapsed = Duration.between(then, now).coerceAtLeast(Duration.ZERO)
        return when {
            elapsed.seconds < 60 -> "刚刚"
            elapsed.toMinutes() < 60 -> "${elapsed.toMinutes()} 分钟前"
            elapsed.toHours() < 24 -> "${elapsed.toHours()} 小时前"
            else -> TIME_FORMAT.format(then.atZone(ZoneId.systemDefault()))
        }
    }

    private fun confirm(
        title: String,
        message: String,
        confirmLabel: String,
        destructive: Boolean,
        action: () -> Unit,
    ) {
        TideConfirmDialog(host, title, message, confirmLabel, destructive = destructive) {
            runCatching(action).onFailure { toast("操作失败，请检查文件和目录权限") }
            lastSignature = ""
            render()
        }.show()
    }

    private fun dp(value: Int): Int = host.tideDp(value)

    companion object {
        private const val DEFAULT_FOLDER_LABEL = "应用内部 / downloads（卸载时删除）"
        private val TIME_FORMAT = DateTimeFormatter.ofPattern("MM-dd HH:mm")
    }
}
