package io.github.lengsukq.dshgateway

import kotlin.random.Random

class ReconnectPolicy(
    private val initialDelayMs: Long = 1_000L,
    private val maxDelayMs: Long = 30_000L,
    private val random: Random = Random.Default,
) {
    private var attempt = 0

    fun reset() {
        attempt = 0
    }

    fun nextDelayMillis(): Long {
        val exponent = attempt.coerceAtMost(5)
        val base = (initialDelayMs shl exponent).coerceAtMost(maxDelayMs)
        attempt += 1
        val jittered = base * (0.75 + random.nextDouble() * 0.5)
        return jittered.toLong().coerceIn(250L, maxDelayMs)
    }
}
