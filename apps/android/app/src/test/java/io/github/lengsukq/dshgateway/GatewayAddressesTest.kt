package io.github.lengsukq.dshgateway

import org.junit.Assert.assertEquals
import org.junit.Test

class GatewayAddressesTest {
    @Test fun normalizesOriginsAndPreservesOrder() {
        val rows = parseAddresses("""{"remotes":[
            {"baseUrl":"https://Home.example:443/","label":" Home "},
            {"baseUrl":"https://user@private.example"},
            {"baseUrl":"http://localhost:3081"}
        ]}""")
        assertEquals(listOf("https://home.example" to "Home", "http://localhost:3081" to "localhost:3081"), rows.toList())
    }
}
