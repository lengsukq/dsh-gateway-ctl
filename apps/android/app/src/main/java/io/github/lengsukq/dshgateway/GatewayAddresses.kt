package io.github.lengsukq.dshgateway

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.CookieManager
import androidx.core.content.edit
import okhttp3.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit

internal fun parseAddresses(json: String): Map<String, String> {
    val root = JSONObject(json)
    val rows = root.getJSONArray("remotes")
    val merged = JSONArray()
    for (i in 0 until rows.length()) merged.put(rows.optJSONObject(i))
    root.optJSONArray("discovered")?.let { extra ->
        for (i in 0 until extra.length()) merged.put(extra.optJSONObject(i))
    }
    return buildMap {
        for (i in 0 until merged.length()) {
            val row = merged.optJSONObject(i) ?: continue
            val base = GatewayUrl.normalizeBase(row.optString("baseUrl")) ?: continue
            if (size >= 32) break
            if (base !in this) put(base, row.optString("label").trim().ifBlank { base.substringAfter("://") })
        }
    }
}

internal fun fastestRoute(current: String, times: Map<String, Long>): String? {
    val best = times.minByOrNull { it.value } ?: return null
    val active = times[current] ?: return best.key
    if (best.key == current) return current
    // Switch only on a meaningful improvement to avoid reloading WebView over minor jitter.
    return if (active - best.value >= 30 && best.value * 1.25 <= active) best.key else current
}

internal fun routeCredentials(
    trusted: Boolean, activeId: String?, targetId: String?,
    active: String?, shared: String?, direct: String?,
): List<String> {
    if (!trusted || activeId.isNullOrBlank() || activeId != targetId) return listOfNotNull(direct)
    return listOfNotNull(active, shared, direct).filter { it.isNotBlank() }.distinct()
}

internal class GatewayAddresses(private val context: Context, private val panel: GatewayAddressPanel) {
    var onBestRoute: (String) -> Unit = {}
    var automatic: Boolean
        get() = cache.getBoolean(KEY_AUTOMATIC, false)
        set(value) { cache.edit().putBoolean(KEY_AUTOMATIC, value).apply() }

    private val cache = context.getSharedPreferences("gateway_addresses", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private val http = OkHttpClient.Builder().followRedirects(false).callTimeout(5, TimeUnit.SECONDS)
        .dispatcher(Dispatcher().apply { maxRequests = 6 }).build()
    private val probeHttp = http.newBuilder().callTimeout(2500, TimeUnit.MILLISECONDS).build()
    private var generation = 0
    private var selection = 0
    private var addresses = emptyMap<String, String>()
    private val latency = mutableMapOf<String, String>()
    private var current = ""

    fun stop() {
        generation++
        http.dispatcher.cancelAll()
        probeHttp.dispatcher.cancelAll()
    }

    fun clear() {
        stop()
        cache.edit().clear().apply()
    }

    private fun request(
        client: OkHttpClient,
        request: Request,
        result: (Int, String, Long) -> Unit,
    ) {
        val token = generation
        val start = SystemClock.elapsedRealtime()
        client.newCall(request).enqueue(object : Callback {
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

    private fun credentialFor(base: String): String {
        val fromWeb = GatewayUrl.filterGatewayCookieHeader(CookieManager.getInstance().getCookie("$base/"))
        if (fromWeb.isNotBlank()) return fromWeb
        return GatewayPrefs.savedLogin(context, base).orEmpty()
    }

    fun refresh(base: String, silent: Boolean = false) {
        stop()
        current = base
        latency.clear()
        if (!silent) panel.showMessage("")
        val saved = cache.getString("verified:$base", null) ?: cache.getString(base, null)
            ?: cache.getString(KEY_LATEST_ROUTES, null)
        display(saved?.let { runCatching { parseAddresses(it) }.getOrNull() }.orEmpty())
        val cookie = credentialFor(base)
        if (cookie.isBlank()) {
            if (!silent) panel.showMessage("登录后可同步电脑端的备用地址")
            chooseRoute(silent)
            return
        }
        val initialSelection = selection
        if (GatewayPrefs.gatewayId(context, base) == null) {
            fetchGatewayId(base) { gwId ->
                if (!gwId.isNullOrBlank()) {
                    GatewayPrefs.setGatewayId(context, base, gwId)
                }
            }
        }
        request(http, Request.Builder().url("$base/__gw/remotes").header("Cookie", cookie).build()) { code, body, _ ->
            val list = if (code == 200) runCatching { parseAddresses(body) }.getOrNull() else null
            if (list == null) {
                if (selection != initialSelection) return@request
                if (!silent) {
                    panel.showMessage(when {
                        code == 401 || code == 403 -> "登录已过期，请重新登录后刷新地址"
                        code == 404 || code == 200 -> "电脑端网关版本较旧，更新网关后可同步备用地址"
                        else -> "地址未同步，请检查网络后重试"
                    })
                }
            } else {
                saveRoutesFor(base, body)
                display(list)
            }
            if (selection == initialSelection) chooseRoute(silent)
        }
    }

    private fun saveRoutesFor(base: String, rawJson: String) {
        cache.edit {
            putString("verified:$base", rawJson)
            putString(KEY_LATEST_ROUTES, rawJson)
        }
    }

    private fun fetchGatewayId(base: String, done: (String?) -> Unit) {
        request(probeHttp, Request.Builder().url("$base/__gw/status").build()) { code, body, _ ->
            val id = if (code == 200) runCatching { JSONObject(body).optString("gatewayId") }.getOrNull() else null
            done(id?.takeIf { it.matches(Regex("[0-9a-f]{32}")) })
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
        request(probeHttp, Request.Builder().url("$base/__gw/ping").head().build()) { code, _, ms ->
            done(code == 204, when (code) {
                204 -> "$ms ms"
                -1 -> "超时"
                else -> "不可达"
            })
        }
    }

    // Only a list returned to this authenticated origin can authorize sharing.
    fun knownRoute(origin: String, base: String): Boolean {
        val raw = cache.getString("verified:$origin", null) ?: return false
        return runCatching { base in parseAddresses(raw) }.getOrDefault(false)
    }

    private fun verifyRoute(url: String, attempt: Int, done: (Long?, Boolean) -> Unit) {
        val activeId = GatewayPrefs.gatewayId(context, current)
        val direct = GatewayPrefs.savedLogin(context, url)
        val trusted = url != current && knownRoute(current, url) && !GatewayUrl.isInsecurePublicHttp(url)
        fun check(credentials: List<String>, targetId: String?) {
            val credential = credentials.firstOrNull() ?: return done(null, true)
            val validation = Request.Builder().url("$url/__gw/remotes").header("Cookie", credential).build()
            request(probeHttp, validation) { code, body, ms ->
                if (selection != attempt) return@request
                when {
                    code == 401 || code == 403 -> check(credentials.drop(1), targetId)
                    code != 200 || runCatching { parseAddresses(body) }.isFailure -> done(null, false)
                    else -> {
                        saveRoutesFor(url, body)
                        if (targetId != null) GatewayPrefs.setGatewayId(context, url, targetId)
                        if (credential != direct && !GatewayPrefs.promoteLogin(context, url, credential)) {
                            done(null, false)
                        } else done(ms, false)
                    }
                }
            }
        }
        if (!trusted) return check(listOfNotNull(direct), null)
        if (activeId == null) {
            fetchGatewayId(current) { id ->
                if (attempt != selection) return@fetchGatewayId
                if (id == null) {
                    if (direct != null) check(listOf(direct), null) else done(null, false)
                    return@fetchGatewayId
                }
                GatewayPrefs.setGatewayId(context, current, id)
                verifyRoute(url, attempt, done)
            }
            return
        }
        fetchGatewayId(url) { id ->
            if (selection != attempt) return@fetchGatewayId
            if (id == null || id != activeId) return@fetchGatewayId done(null, false)
            check(routeCredentials(trusted, activeId, id, GatewayPrefs.cookieHeader(context),
                GatewayPrefs.credentialForGateway(context, activeId), direct), id)
        }
    }

    private fun chooseRoute(silent: Boolean) {
        if (!automatic) return
        val canShare = GatewayPrefs.gatewayId(context, current) != null
        val candidates = addresses.keys.filterNot { GatewayUrl.isInsecurePublicHttp(it) }
            .filter { canShare || GatewayPrefs.savedLogin(context, it) != null }
        if (candidates.isEmpty()) {
            if (!silent) panel.showMessage("请先登录可用地址，再自动选址")
            return
        }
        val attempt = selection
        val times = mutableMapOf<String, Long>()
        var pending = candidates.size

        fun finishOne() {
            if (--pending != 0) return
            val best = fastestRoute(current, times)
            if (best == null) {
                if (!silent) panel.showMessage("没有可用的已登录地址，已保留当前连接")
            } else if (best != current) {
                onBestRoute(best)
            }
        }

        candidates.forEach { url ->
            verifyRoute(url, attempt) { ms, _ ->
                if (!automatic) return@verifyRoute
                if (ms != null) {
                    times[url] = ms
                    latency[url] = "$ms ms"
                }
                finishOne()
            }
        }
    }

    fun pick(base: String, onError: (String) -> Unit = panel::showMessage, connect: () -> Unit) {
        current = GatewayPrefs.serverBaseUrl(context) ?: return
        if (base == current) return
        val attempt = ++selection
        panel.showMessage("正在连接 ${addresses[base] ?: base}…")
        probe(base) { ok, text ->
            if (attempt != selection) return@probe
            if (!ok) return@probe onError("连接$text，已保留原地址，请刷新重试")
            verifyRoute(base, attempt) { ms, needsLogin ->
                if (ms == null && !needsLogin) {
                    onError("无法确认备用地址的网关身份或登录状态，已保留原地址，请刷新重试")
                } else {
                    panel.showMessage("")
                    connect()
                }
            }
        }
    }

    private companion object {
        const val KEY_AUTOMATIC = "automatic"
        const val KEY_LATEST_ROUTES = "__latest_routes__"
    }
}
