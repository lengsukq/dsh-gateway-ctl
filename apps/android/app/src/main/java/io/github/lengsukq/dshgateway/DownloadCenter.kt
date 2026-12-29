package io.github.lengsukq.dshgateway

import android.content.*
import android.net.Uri
import android.provider.DocumentsContract as Docs
import android.webkit.URLUtil
import android.widget.*
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

private object Transfers {
    val queue = Executors.newSingleThreadExecutor()
    val client = OkHttpClient.Builder().followSslRedirects(false).addNetworkInterceptor { chain ->
        val origin = chain.call().request().url
        val url = chain.request().url
        if (origin.host != url.host || origin.port != url.port || origin.scheme != url.scheme) {
            throw java.io.IOException("Cross-origin redirect")
        }
        chain.proceed(chain.request())
    }.build()
    val active = java.util.concurrent.ConcurrentHashMap<String, Call>()

}

internal class DownloadCenter(private val host: MainActivity, private val pick: () -> Unit) {
    private val app = host.applicationContext
    private val prefs = app.getSharedPreferences("downloads", Context.MODE_PRIVATE)
    private val resolver = app.contentResolver
    private var sheet: TideSheet? = null
    private fun toast(text: String) = Toast.makeText(host,text,Toast.LENGTH_LONG).show()

    fun directory(uri: Uri?) {
        try {
            if (uri != null) resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            prefs.edit().putString("tree",uri?.toString()).apply()
            render()
        } catch (_: SecurityException) { toast("目录不可写，请重新选择") }
    }

    fun offer(raw: String, disposition: String?, mime: String?, base: String?) {
        val url = raw.toHttpUrlOrNull()
        val origin = base?.toHttpUrlOrNull()
        if (url == null || origin == null || url.scheme != origin.scheme || url.host != origin.host || url.port != origin.port || url.username.isNotEmpty() || url.password.isNotEmpty()) {
            toast("仅支持当前网关的 HTTP(S) 文件直链")
            return
        }
        val path = if (url.encodedPath == "/api/file") url.queryParameter("path") else null
        val name = (path?.substringAfterLast('\\') ?: URLUtil.guessFileName(raw,disposition,mime)).substringAfterLast('/').replace(Regex("[\\p{C}\\\\:*?\"<>|]"),"_").takeLast(72).trim('.',' ').ifBlank { "download" }
        AlertDialog.Builder(host).setTitle(name).setMessage("保存到：${folder()}")
            .setPositiveButton("下载并打开") { _,_ -> enqueue(url,name,true) }
            .setNeutralButton("仅下载") { _,_ -> enqueue(url,name,false) }
            .setNegativeButton("取消",null).show()
    }

    private fun folder() = prefs.getString("tree",null)?.let { Docs.getTreeDocumentId(Uri.parse(it)) } ?: "应用内部 / downloads（卸载时删除）"

    private fun enqueue(url: HttpUrl, name: String, auto: Boolean) {
        val request = Request.Builder().url(url)
        android.webkit.CookieManager.getInstance().getCookie(url.toString())?.let { request.header("Cookie",it) }
        val call = Transfers.client.newCall(request.build())
        val key = "file-${UUID.randomUUID()}"
        val tree = prefs.getString("tree",null)?.let(Uri::parse)
        val record = JSONObject().put("name",name).put("time",System.currentTimeMillis()).put("folder",folder())
        fun save(state: String) {
            prefs.edit().putString(key,record.put("state",state).toString()).apply()
        }
        Transfers.active[key] = call
        save("排队中")
        sheet?.dismiss()
        sheet = null
        show()
        Transfers.queue.execute {
            var target: Uri? = null
            var local: File? = null
            try {
                check(!call.isCanceled())
                save("下载中")
                call.execute().use { response ->
                    check(response.isSuccessful) { "HTTP ${response.code}" }
                    val body = requireNotNull(response.body)
                    val type = response.header("Content-Type")?.substringBefore(';') ?: "application/octet-stream"
                    check(type != "text/html" || name.endsWith(".html",true)) { "请检查登录状态" }
                    val uri = if (tree == null) {
                        val dir = File(app.filesDir,"downloads/$key")
                        check(dir.mkdirs())
                        val file = File(dir,name)
                        local = file
                        FileProvider.getUriForFile(app,"${app.packageName}.uploads",file)
                    } else {
                        val parent = Docs.buildDocumentUriUsingTree(tree,Docs.getTreeDocumentId(tree))
                        requireNotNull(Docs.createDocument(resolver,parent,type,name))
                    }
                    target = uri
                    record.put("uri",uri.toString()).put("type",type).put("local",tree == null)
                    save("下载中")
                    val total = body.contentLength()
                    var bytes = 0L
                    var last = 0L
                    requireNotNull(resolver.openOutputStream(uri)).use { output ->
                        val input = body.byteStream()
                        val buffer = ByteArray(65536)
                        while (true) {
                            check(!call.isCanceled())
                            val size = input.read(buffer)
                            if (size < 0) break
                            output.write(buffer,0,size)
                            bytes += size
                            val now = android.os.SystemClock.elapsedRealtime()
                            if (now-last > 600) {
                                save(if (total > 0) "下载中 · ${bytes*100/total}%" else "下载中 · ${bytes/1024} KB")
                                last = now
                            }
                        }
                    }
                    check(total < 0 || bytes == total)
                    save("已完成 · ${android.text.format.Formatter.formatFileSize(app,bytes)}")
                }
                if (auto) host.runOnUiThread {
                    if (host.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                        runCatching { open(record) }.onFailure { toast("文件已保存，没有可用的打开方式") }
                    }
                }
            } catch (e: Exception) {
                val cleaned = runCatching { local?.delete() ?: target?.let { Docs.deleteDocument(resolver,it) } ?: true }.getOrDefault(false)
                if (cleaned) record.remove("uri")
                save(if (call.isCanceled()) "已取消" else "下载失败 · ${e.message?.takeIf { it.startsWith("HTTP ") } ?: "请检查连接、登录和目录权限"}")
            } finally { Transfers.active.remove(key) }
        }
    }

    private fun open(record: JSONObject) {
        val uri = Uri.parse(record.getString("uri"))
        val type = resolver.getType(uri)?.takeUnless { it == "application/octet-stream" } ?: record.getString("type")
        host.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    private fun button(label: String, action: () -> Unit) = host.tideText(label,14f,R.color.brand,600).apply {
        gravity = android.view.Gravity.CENTER
        minimumHeight = tideDp(48)
        setPadding(tideDp(10),0,tideDp(10),0)
        background = host.tideRippleOnly(18)
        isFocusable = true
        setOnClickListener { runCatching(action).onFailure { toast("操作失败，请检查文件、打开方式或目录权限") } }
    }

    fun show() {
        if (sheet != null) { render(); return }
        val panel = TideSheet(host,"下载中心")
        sheet = panel
        panel.setOnDismissListener { if (sheet === panel) sheet = null }
        panel.show()
        fun tick() {
            if (sheet !== panel) return
            render()
            if (Transfers.active.isNotEmpty()) panel.content.postDelayed({ tick() },800)
        }
        tick()
    }

    private fun render() {
        val content = sheet?.content ?: return
        content.removeAllViews()
        fun card(): LinearLayout = LinearLayout(host).apply {
            orientation = LinearLayout.VERTICAL
            background = host.tideRounded(R.color.surface,24,R.color.border)
            setPadding(tideDp(16),tideDp(14),tideDp(16),tideDp(6))
            content.addView(this,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin = host.tideDp(12) })
        }
        val entries = prefs.all.filterKeys { it.startsWith("file-") }.mapValues { JSONObject(it.value as String) }.entries.sortedByDescending { it.value.getLong("time") }
        val (active,history) = entries.partition { Transfers.active.containsKey(it.key) }
        card().apply {
            addView(host.tideHeadline("保存目录"))
            addView(host.tideBody(folder()))
            addView(LinearLayout(host).apply {
                addView(button("选择目录",pick))
                if (prefs.contains("tree")) addView(button("恢复默认") { directory(null) })
            })
        }
        for ((title,rows) in listOf("下载队列" to active,"历史记录" to history)) {
            content.addView(host.tideHeadline("$title · ${rows.size}").apply { setPadding(0,0,0,tideDp(10)) })
            for ((key,record) in rows) {
                val running = title == "下载队列"
                val state = record.getString("state")
                val name = record.getString("name")
                card().apply {
                    addView(host.tideHeadline(name))
                    addView(host.tideMeta(if (!running && (state.startsWith("下载中") || state == "排队中")) "下载中断" else state))
                    addView(host.tideCaption(record.getString("folder")))
                    addView(LinearLayout(host).apply {
                        if (running) addView(button("取消下载") { Transfers.active[key]?.cancel() })
                        else {
                            if (state.startsWith("已完成")) addView(button("打开") { open(record) })
                            if (record.has("uri")) addView(button("删除文件") {
                                confirm("删除 $name？此操作无法撤销。") {
                                    val uri = Uri.parse(record.getString("uri"))
                                    val deleted = if (record.getBoolean("local")) resolver.delete(uri,null,null)>0 else Docs.deleteDocument(resolver,uri)
                                    check(deleted)
                                    prefs.edit().remove(key).apply()
                                }
                            })
                            addView(button("移除记录") { confirm("仅移除记录，文件将保留。应用内部文件将无法从此处再次访问。") { prefs.edit().remove(key).apply() } })
                        }
                    })
                }
            }
        }
        if (entries.isEmpty()) content.addView(host.tideBody("在会话中点击下载链接，文件会显示在这里。"))
        if (history.isNotEmpty()) content.addView(button("清空历史记录") {
            confirm("仅清空历史，保留文件和队列。应用内部文件将无法从此处再次访问。") {
                val edit = prefs.edit()
                history.forEach { edit.remove(it.key) }
                edit.apply()
            }
        })
    }

    private fun confirm(message: String, action: () -> Unit) {
        AlertDialog.Builder(host).setMessage(message).setNegativeButton("取消",null).setPositiveButton("确认") { _,_ ->
            runCatching(action).onFailure { toast("操作失败，请检查文件和目录权限") }
            render()
        }.show()
    }
}
