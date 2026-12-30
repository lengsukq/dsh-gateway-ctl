package io.github.lengsukq.dshgateway

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GatewayAddressesTest {
    @Test fun verifiedAliasPrefersCurrentLoginOverStaleLocalCopy() {
        assertEquals(listOf("fresh", "old"), routeCredentials(true, "a", "a", "fresh", "fresh", "old"))
        assertEquals(listOf("device"), routeCredentials(true, "a", "a", null, "device", null))
    }

    @Test fun unknownOrDifferentGatewayCannotReceiveSharedLogin() {
        assertEquals(emptyList<String>(), routeCredentials(true, null, null, "fresh", "device", null))
        assertEquals(listOf("local"), routeCredentials(true, "a", "b", "fresh", "device", "local"))
        assertEquals(emptyList<String>(), routeCredentials(false, "a", "a", "fresh", "device", null))
    }

    @Test fun normalizesOriginsAndPreservesOrder() {
        val rows = parseAddresses("""{"remotes":[
            {"baseUrl":"https://Home.example:443/","label":" Home "},
            {"baseUrl":"https://user@private.example"},
            {"baseUrl":"http://localhost:3081"}
        ]}""")
        assertEquals(listOf("https://home.example" to "Home", "http://localhost:3081" to "localhost:3081"), rows.toList())
    }

    @Test fun mergesDiscoveredAddressesWithoutDuplicates() {
        val rows = parseAddresses("""{
            "remotes":[{"baseUrl":"https://home.example","label":"自定义域名"}],
            "discovered":[
                {"baseUrl":"http://192.168.1.5:3081","label":"局域网"},
                {"baseUrl":"https://home.example","label":"重复"},
                {"baseUrl":"https://abc.trycloudflare.com","label":"Quick Tunnel"}
            ]
        }""")
        assertEquals(
            listOf(
                "https://home.example" to "自定义域名",
                "http://192.168.1.5:3081" to "局域网",
                "https://abc.trycloudflare.com" to "Quick Tunnel",
            ),
            rows.toList(),
        )
    }

    @Test fun fastestRouteRespectsHysteresisAndUnreachableCurrent() {
        assertNull(fastestRoute("http://192.168.1.5:3081", emptyMap()))
        assertEquals(
            "https://abc.trycloudflare.com",
            fastestRoute("http://192.168.1.5:3081", mapOf("https://abc.trycloudflare.com" to 120L)),
        )
        assertEquals(
            "http://192.168.1.5:3081",
            fastestRoute(
                "https://abc.trycloudflare.com",
                mapOf("https://abc.trycloudflare.com" to 180L, "http://192.168.1.5:3081" to 12L),
            ),
        )
        assertEquals(
            "http://192.168.1.5:3081",
            fastestRoute(
                "http://192.168.1.5:3081",
                mapOf("http://192.168.1.5:3081" to 40L, "http://10.0.0.5:3081" to 25L),
            ),
        )
    }
}
