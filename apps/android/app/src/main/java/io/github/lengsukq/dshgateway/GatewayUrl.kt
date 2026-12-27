package io.github.lengsukq.dshgateway

import java.net.URI

/**
 * Pure URL/cookie helpers shared by the Activity, the notification service and
 * their JVM tests. No Android framework types are used here.
 */
object GatewayUrl {
    private val hasScheme = Regex("^[A-Za-z][A-Za-z0-9+.-]*://")
    private val sessionIdPattern = Regex("^[A-Za-z0-9_-]{1,128}$")

    fun normalizeBase(raw: String): String? {
        var text = raw.trim()
        if (text.isEmpty()) return null
        if (!hasScheme.containsMatchIn(text)) text = "https://$text"
        val uri = try { URI(text) } catch (_: Exception) { return null }
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        if (uri.userInfo != null) return null
        val host = uri.host?.lowercase()?.trimEnd('.') ?: return null
        if (host.isEmpty()) return null
        val port = uri.port
        if (port != -1 && port !in 1..65535) return null
        val cleanHost = host.removePrefix("[").removeSuffix("]")
        val hostForUrl = if (cleanHost.contains(':')) "[$cleanHost]" else cleanHost
        val defaultPort = (scheme == "http" && port == 80) || (scheme == "https" && port == 443)
        return buildString {
            append(scheme).append("://").append(hostForUrl)
            if (port != -1 && !defaultPort) append(':').append(port)
        }
    }

    fun hostOf(baseUrl: String): String? = try {
        URI(baseUrl).host?.lowercase()?.removePrefix("[")?.removeSuffix("]")
    } catch (_: Exception) {
        null
    }

    fun isPrivateHost(host: String): Boolean {
        val value = host.lowercase().trimEnd('.').removePrefix("[").removeSuffix("]")
        if (value == "localhost" || value == "::1" || value.endsWith(".local")) return true
        if (value.startsWith("fc") || value.startsWith("fd") || value.startsWith("fe80")) return true
        val parts = value.split('.')
        if (parts.size != 4) return false
        val octets = parts.map { it.toIntOrNull()?.takeIf { number -> number in 0..255 } ?: return false }
        return when {
            octets[0] == 127 -> true
            octets[0] == 10 -> true
            octets[0] == 192 && octets[1] == 168 -> true
            octets[0] == 172 && octets[1] in 16..31 -> true
            octets[0] == 169 && octets[1] == 254 -> true
            octets[0] == 100 && octets[1] in 64..127 -> true
            else -> false
        }
    }

    /**
     * Public plain-HTTP gateways are supported. The setup screen uses this only
     * to show a non-blocking warning because the gateway cookie crosses the
     * network unencrypted.
     */
    fun isInsecurePublicHttp(raw: String): Boolean {
        val base = normalizeBase(raw) ?: return false
        if (!base.startsWith("http://")) return false
        return !isPrivateHost(hostOf(base) ?: return true)
    }

    /**
     * CookieManager returns every cookie for the gateway origin. The background
     * service only needs the two gateway credentials, not the co-signed DSH
     * browser cookie.
     */
    fun filterGatewayCookieHeader(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val byName = linkedMapOf<String, String>()
        for (part in raw.split(';')) {
            val item = part.trim()
            if (!item.startsWith("gw_session=") && !item.startsWith("gw_device=")) continue
            val name = item.substringBefore('=')
            if (!byName.containsKey(name)) byName[name] = item
        }
        return byName.values.joinToString("; ")
    }

    fun hasGatewayCredential(cookieHeader: String): Boolean =
        cookieHeader.contains("gw_session=") || cookieHeader.contains("gw_device=")

    fun isValidSessionId(value: String): Boolean = sessionIdPattern.matches(value)
}
