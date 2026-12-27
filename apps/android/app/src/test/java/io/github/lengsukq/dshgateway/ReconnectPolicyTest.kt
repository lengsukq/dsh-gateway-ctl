package io.github.lengsukq.dshgateway

import kotlin.random.Random
import org.junit.Assert.assertTrue
import org.junit.Test

class ReconnectPolicyTest {
    @Test
    fun backoffGrowsThenStaysBoundedAndCanBeReset() {
        val policy = ReconnectPolicy(initialDelayMs = 1_000L, maxDelayMs = 30_000L, random = Random(42))
        val delays = (0 until 12).map { policy.nextDelayMillis() }
        assertTrue(delays.all { it in 250L..30_000L })
        assertTrue(delays.last() >= 20_000L)
        policy.reset()
        val firstAfterReset = policy.nextDelayMillis()
        assertTrue(firstAfterReset in 750L..1_250L)
    }
}
