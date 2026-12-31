package io.github.lengsukq.dshgateway

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GatewayRegistryTest {
    private val first = "https://example.org:3081"
    private val second = "https://example.org:3082"
    private val initial = GatewayRegistry().begin(first).finish()

    @Test fun pendingIsIsolatedAndDiscardableAfterRestart() {
        val pending = initial.begin(second)
        assertEquals(initial.devices, pending.devices)
        assertEquals(second, pending.active?.base)
        assertEquals(first, pending.lookup(initial.selected)?.base)
        val restored = GatewayRegistry.decode(pending.encode())
        assertEquals(pending, restored)
        assertEquals(initial, restored.remove(checkNotNull(restored.active).id))
        assertEquals(initial, restored.copy(pending = null))
    }

    @Test fun sameHostDifferentPortsAreIndependent() {
        val both = initial.begin(second).finish()
        assertEquals(2, both.devices.size)
        assertNotEquals(initial.selected, both.selected)
        val secondId = checkNotNull(both.selected)
        val switched = checkNotNull(both.select(checkNotNull(initial.selected)))
        assertEquals(first, switched.active?.base)
        assertEquals(second, switched.lookup(secondId)?.base)
        assertEquals(switched, GatewayRegistry.decode(switched.encode()))
        assertEquals(initial, both.remove(secondId))
        assertNull(initial.lookup(secondId))
        assertNull(initial.select(secondId))
    }

    @Test fun pairingSameAddressPreservesIdentityOnlyAfterSuccess() {
        val named = initial.replace(checkNotNull(initial.active).copy(name = "办公室"))
        val retry = named.begin(first)
        assertNotEquals(named.selected, retry.active?.id)
        assertEquals(named, retry.finish())
        assertEquals(named, retry.select(checkNotNull(named.selected)))
    }

    @Test fun changingRoutesDoesNotChangeDeviceIdentity() {
        val changed = initial.replace(checkNotNull(initial.active).copy(base = second))
        assertEquals(initial.selected, changed.selected)
        assertEquals(second, changed.active?.base)
        val empty = changed.remove(checkNotNull(initial.selected))
        assertNull(empty.active)
        assertTrue(empty.devices.isEmpty())
        assertEquals(empty, GatewayRegistry.decode(empty.encode()))
    }

    @Test fun migrationOnlyIncludesKnownSameGatewayAliases() {
        val alias = "https://alias.example.org"
        val ids = mapOf(first to "a", second to "b", alias to "a")
        assertEquals(setOf(first, alias), legacyBases(first, ids))
        assertEquals(setOf(first), legacyBases(first, emptyMap()))
        assertEquals(setOf(first), legacyBases(first, mapOf(first to "", second to "")))
    }
}
