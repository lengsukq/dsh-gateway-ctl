package io.github.lengsukq.dshgateway

internal data class SessionAttempt(val generation: Long, val target: String)

internal enum class SessionAttemptResult { ACCEPTED, RETRY, FALLBACK, IGNORED }

/**
 * Tracks one WebView bridge request at a time. A device or route change replaces the
 * generation, so a callback from the previous page can never consume the new request.
 */
internal class SessionNavigation {
    var pending: String? = null
        private set
    var isBusy: Boolean = false
        private set
    private var generation = 0L
    private var attempts = 0

    fun replace(target: String?) {
        generation++
        pending = target
        isBusy = false
        attempts = 0
    }

    fun request(target: String): Boolean {
        if (pending == target) return false
        replace(target)
        return true
    }

    fun next(): SessionAttempt? {
        val target = pending ?: return null
        if (isBusy) return null
        isBusy = true
        attempts++
        return SessionAttempt(generation, target)
    }

    fun isCurrent(attempt: SessionAttempt): Boolean =
        attempt.generation == generation && attempt.target == pending

    fun complete(attempt: SessionAttempt, accepted: Boolean): SessionAttemptResult {
        if (!isCurrent(attempt)) return SessionAttemptResult.IGNORED
        isBusy = false
        if (accepted) {
            clear()
            return SessionAttemptResult.ACCEPTED
        }
        if (attempts < MAX_ATTEMPTS) return SessionAttemptResult.RETRY
        clear()
        return SessionAttemptResult.FALLBACK
    }

    private fun clear() {
        generation++
        pending = null
        isBusy = false
        attempts = 0
    }

    private companion object {
        const val MAX_ATTEMPTS = 6
    }
}
