package io.github.lengsukq.dshgateway

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.CookieManager
import okhttp3.*
import org.json.JSONObject
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit

internal fun parseAddresses(json: String): Map<String, String> {
    val rows = JSONObject(json).getJSONArray("remotes")
    return buildMap {
        for (i in 0 until rows.length()) {
            val row = rows.optJSONObject(i) ?: continue
            val base = GatewayUrl.normalizeBase(row.optString("baseUrl")) ?: continue
            put(base, row.optString("label").trim().ifBlank { base.substringAfter("://") })
        }
    }
}

internal class GatewayAddresses(context: Context, private val panel: GatewaySettingsView) {
    private val cache = context.getSharedPreferences("gateway_addresses", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val http = OkHttpClient.Builder().followRedirects(false).callTimeout(5, TimeUnit.SECONDS)
        .dispatcher(Dispatcher().apply { maxRequests = 6 }).build()
    private var generation = 0
    private var selection = 0
    private var addresses = emptyMap<String, String>()
    private val latency = mutableMapOf<String, String>()
    private var current = ""

    fun stop() {
        generation++
        http.dispatcher.cancelAll()
    }

    fun clear() {
        stop()
        cache.edit().clear().apply()
    }

    private fun request(request: Request, result: (Int, String, Long) -> Unit) {
        val token = generation
        val start = SystemClock.elapsedRealtime()
        http.newCall(request).enqueue(object : Callback {
            private fun deliver(code: Int, body: String = "") {
                val elapsed = SystemClock.elapsedRealtime() - start
                main.post { if (token == generation) result(code, body, elapsed) }
            }
            override fun onFailure(call: Call, e: IOException) = deliver(if (e is InterruptedIOException) -1 else 0)
            override fun onResponse(call: Call, response: Response) {
                try {
                    response.use { deliver(it.code, if (it.code == 200) it.peekBody(262144).string() else "") }
                } catch (e: IOException) { onFailure(call, e) }
            }
        })
    }

    fun refresh(base: String) {
        stop()
        current = base
        latency.clear()
        panel.showMessage("")
        val saved = cache.getString(base, null)
        display(saved?.let { parseAddresses(it) }.orEmpty())
        val cookie = GatewayUrl.filterGatewayCookieHeader(CookieManager.getInstance().getCookie("$base/"))
        if (cookie.isBlank()) {
            panel.showMessage("登录后可同步电脑端地址")
            return
        }
        val initialSelection = selection
        request(Request.Builder().url("$base/__gw/remotes").header("Cookie", cookie).build()) { code, body, _ ->
            val list = if (code == 200) runCatching { parseAddresses(body) }.getOrNull() else null
            if (list == null) {
                if (selection != initialSelection) return@request
                panel.showMessage(when {
                    code == 401 || code == 403 -> "请重新登录以同步地址"
                    code == 404 || code == 200 -> "请更新电脑端网关以同步地址"
                    else -> "地址未同步，请检查连接后刷新"
                })
            } else {
                cache.edit().putString(base, body).apply()
                display(list)
            }
        }
    }

    private fun display(list: Map<String, String>) {
        addresses = if (current in list) list else mapOf(current to current.substringAfter("://")) + list
        render()
        addresses.keys.filterNot { it in latency }.forEach { base ->
            latency[base] = "检测中"
            probe(base) { _, text ->
                latency[base] = text
                render()
            }
        }
    }

    private fun render() = panel.showAddresses(addresses.map { (url, label) ->
        Triple(url, label, latency[url] ?: "检测中")
    }, current)

    private fun probe(base: String, done: (Boolean, String) -> Unit) {
        request(Request.Builder().url("$base/__gw/ping").head().build()) { code, _, ms ->
            done(code == 204, when (code) {
                204 -> "$ms ms"
                -1 -> "超时"
                else -> "不可达"
            })
        }
    }

    fun pick(base: String, connect: () -> Unit) {
        if (base !in addresses || base == current) return
        val attempt = ++selection
        panel.showMessage("正在连接 ${addresses[base]}…")
        probe(base) { ok, text ->
            if (attempt != selection) return@probe
            if (!ok) {
                panel.showMessage("连接$text，已保留原地址，请刷新重试")
                return@probe
            }
            val fallback = JSONObject().put("remotes", org.json.JSONArray(addresses.map { (url, label) ->
                JSONObject().put("baseUrl", url).put("label", label)
            }))
            cache.edit().putString(base, fallback.toString()).apply()
            panel.showMessage("")
            connect()
        }
    }
}
