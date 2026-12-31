package io.github.lengsukq.dshgateway

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationConnectionsTest {
    private val connections = NotificationConnections()
    private val devices = mapOf("a" to "https://a", "b" to "https://b")

    @Test
    fun identicalSessionAndSequenceHaveDistinctNotificationsAndIntents() {
        // Even Java String hash collisions must not merge two PendingIntents.
        assertNotEquals(notificationKey("Aa", "same", 42), notificationKey("BB", "same", 42))
        assertNotEquals(notificationKey("a", "same", 42), notificationKey("a", "same", 42 + (1L shl 32)))
        assertNotEquals(notificationKey("a", "same", 42), notificationKey("a", "other", 42))
    }

    @Test
    fun retryPreservesOnlyTheAffectedBackoffAndRejectsStaleCallbacks() {
        val (a, b) = connections.reconcile(devices)
        b.connected = true
        assertTrue(connections.reconcile(devices).isEmpty())
        val retry = requireNotNull(connections.retry(a))
        assertSame(a.backoff, retry.backoff)
        assertNotSame(b.backoff, retry.backoff)
        assertNull(connections.retry(a))
        connections.remove(a)
        assertTrue(connections.isCurrent(retry))
        assertTrue(connections.isCurrent(b))
        assertEquals(1, connections.connectedCount)
        val restarted = connections.reconcile(devices, restartId = "a").single()
        assertNotSame(retry.backoff, restarted.backoff)
        assertTrue(connections.isCurrent(b))
    }

    @Test
    fun deletingDeviceCancelsPendingRetryAndCannotReviveItAfterReadding() {
        val (a, b) = connections.reconcile(devices)
        val waiting = requireNotNull(connections.retry(a))
        var cancelled = 0
        waiting.cancel = { cancelled++ }
        assertTrue(connections.reconcile(devices - "a").isEmpty())
        assertEquals(1, cancelled)
        assertTrue(connections.isCurrent(b))
        val added = connections.reconcile(devices).single()
        assertNull(connections.retry(waiting))
        assertTrue(connections.isCurrent(added))
    }

    @Test
    fun endpointChangeAndTerminalFailureDoNotDisconnectOtherDevices() {
        val (a, b) = connections.reconcile(devices)
        val replacement = connections.reconcile(devices + ("a" to "https://new")).single()
        assertFalse(connections.isCurrent(a))
        assertEquals("https://new", replacement.base)
        connections.remove(replacement)
        assertEquals(1, connections.size)
        assertTrue(connections.isCurrent(b))
        connections.reconcile(emptyMap())
        assertEquals(0, connections.size)
        assertFalse(connections.isCurrent(b))
    }
}
