package io.github.lengsukq.dshgateway

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GatewayUrlTest {
    @Test
    fun normalizesBareHostsAndStripsPaths() {
        assertEquals("https://dsh.example.com", GatewayUrl.normalizeBase("dsh.example.com"))
        assertEquals(
            "http://192.168.31.99:3081",
            GatewayUrl.normalizeBase("http://192.168.31.99:3081/__gw/pair?t=abc"),
        )
        assertEquals("https://dsh.example.com", GatewayUrl.normalizeBase("https://dsh.example.com:443/path"))
        assertEquals("http://[::1]:3081", GatewayUrl.normalizeBase("http://[::1]:3081/"))
    }

    @Test
    fun rejectsNonHttpAndCredentialUrls() {
        assertNull(GatewayUrl.normalizeBase("file:///tmp/x"))
        assertNull(GatewayUrl.normalizeBase("ftp://example.com"))
        assertNull(GatewayUrl.normalizeBase("https://user:pass@example.com"))
        assertNull(GatewayUrl.normalizeBase("   "))
    }

    @Test
    fun publicHttpIsSupportedAndOnlyPublicHttpIsFlagged() {
        assertEquals("http://dsh.example.com", GatewayUrl.normalizeBase("http://dsh.example.com"))
        assertTrue(GatewayUrl.isInsecurePublicHttp("http://dsh.example.com"))
        assertTrue(GatewayUrl.isInsecurePublicHttp("http://8.8.8.8"))
        assertFalse(GatewayUrl.isInsecurePublicHttp("http://127.0.0.1:3081"))
        assertFalse(GatewayUrl.isInsecurePublicHttp("http://192.168.1.5:3081"))
        assertFalse(GatewayUrl.isInsecurePublicHttp("http://10.0.111.2:3081"))
        assertFalse(GatewayUrl.isInsecurePublicHttp("http://localhost:3081"))
        assertFalse(GatewayUrl.isInsecurePublicHttp("https://dsh.example.com"))
    }

    @Test
    fun filtersOnlyTheTwoGatewayCookies() {
        val raw = "theme=dark; gw_session=abc=123; gw_device=device-token; other=x"
        assertEquals(
            "gw_session=abc=123; gw_device=device-token",
            GatewayUrl.filterGatewayCookieHeader(raw),
        )
        assertEquals("", GatewayUrl.filterGatewayCookieHeader("theme=dark; dsh-auth-x=y"))
        assertTrue(GatewayUrl.hasGatewayCredential("gw_device=token"))
        assertFalse(GatewayUrl.hasGatewayCredential("theme=dark"))
    }

    @Test
    fun sessionIdsAreBoundedAndSafeForTheJsBridge() {
        assertTrue(GatewayUrl.isValidSessionId("session-2ffca3f7-5f1b"))
        assertFalse(GatewayUrl.isValidSessionId("bad id"))
        assertFalse(GatewayUrl.isValidSessionId("x".repeat(129)))
        assertFalse(GatewayUrl.isValidSessionId(""))
    }
}
