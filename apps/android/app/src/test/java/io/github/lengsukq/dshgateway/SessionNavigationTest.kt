package io.github.lengsukq.dshgateway

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionNavigationTest {
    @Test
    fun duplicateTapIsBlockedWhileTheSameRequestIsPending() {
        val nav = SessionNavigation()
        assertTrue(nav.request("@new"))
        assertFalse(nav.request("@new"))
        val first = requireNotNull(nav.next())
        assertNull(nav.next())
        assertEquals(SessionAttemptResult.ACCEPTED, nav.complete(first, true))
        assertNull(nav.pending)
        assertTrue(nav.request("@new"))
    }

    @Test
    fun switchingInvalidatesTheOldPagesCallback() {
        val nav = SessionNavigation()
        nav.request("@new")
        val old = requireNotNull(nav.next())
        nav.replace("session-on-macbook")
        val fresh = requireNotNull(nav.next())
        assertEquals(SessionAttemptResult.IGNORED, nav.complete(old, true))
        assertEquals("session-on-macbook", nav.pending)
        assertTrue(nav.isCurrent(fresh))
        assertEquals(SessionAttemptResult.ACCEPTED, nav.complete(fresh, true))
        assertNull(nav.pending)
    }

    @Test
    fun anOldRetryCannotConsumeItsReplacement() {
        val nav = SessionNavigation()
        nav.request("old")
        val old = requireNotNull(nav.next())
        assertEquals(SessionAttemptResult.RETRY, nav.complete(old, false))
        nav.replace("new")
        val fresh = requireNotNull(nav.next())
        assertEquals(SessionAttemptResult.IGNORED, nav.complete(old, true))
        assertEquals("new", nav.pending)
        assertTrue(nav.isBusy)
        assertNull(nav.next())
        assertEquals(SessionAttemptResult.ACCEPTED, nav.complete(fresh, true))
    }

    @Test
    fun missingBridgeRetriesBoundedTimesThenFallsBackAndAcceptsANewTap() {
        val nav = SessionNavigation()
        nav.request("@new")
        repeat(5) {
            val attempt = requireNotNull(nav.next())
            assertEquals(SessionAttemptResult.RETRY, nav.complete(attempt, false))
            assertFalse(nav.isBusy)
        }
        val last = requireNotNull(nav.next())
        assertEquals(SessionAttemptResult.FALLBACK, nav.complete(last, false))
        assertNull(nav.pending)
        assertNull(nav.next())
        assertEquals(SessionAttemptResult.IGNORED, nav.complete(last, true))
        assertTrue(nav.request("@new"))
    }
}
