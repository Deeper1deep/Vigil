package com.deeper.vigil.security

/**
 * Tracks Android lock-screen failures separately from attempts on Vigil's own lock screen.
 *
 * The state is supplied by the caller so it can survive process death while the decision
 * logic remains deterministic and unit-testable.
 */
data class IntruderAttemptState(
    val failedAttempts: Int = 0,
    val firstFailureAt: Long = 0L,
)

class IntruderAttemptTracker(
    private val loadState: () -> IntruderAttemptState,
    private val saveState: (IntruderAttemptState) -> Unit,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val threshold: Int = DEFAULT_THRESHOLD,
    private val windowMs: Long = DEFAULT_WINDOW_MS,
) {
    init {
        require(threshold >= 1) { "threshold must be at least 1" }
        require(windowMs > 0) { "windowMs must be positive" }
    }

    fun recordFailure(): Int = synchronized(LOCK) {
        val now = clock()
        val previous = loadState()
        val isExpired = previous.failedAttempts == 0 ||
            previous.firstFailureAt <= 0L ||
            now < previous.firstFailureAt ||
            now - previous.firstFailureAt > windowMs

        val next = if (isExpired) {
            IntruderAttemptState(failedAttempts = 1, firstFailureAt = now)
        } else {
            previous.copy(failedAttempts = previous.failedAttempts + 1)
        }
        saveState(next)
        next.failedAttempts
    }

    /**
     * Returns an event only when the owner successfully unlocks after reaching the threshold
     * inside the configured window. State is always reset after a successful unlock.
     */
    fun recordSuccessfulUnlock(): BreakInEvent? = synchronized(LOCK) {
        val now = clock()
        val previous = loadState()
        val validWindow = previous.firstFailureAt > 0L &&
            now >= previous.firstFailureAt &&
            now - previous.firstFailureAt <= windowMs
        val event = if (validWindow && previous.failedAttempts >= threshold) {
            BreakInEvent(
                failedAttempts = previous.failedAttempts,
                firstFailureAt = previous.firstFailureAt,
                unlockedAt = now,
            )
        } else {
            null
        }
        saveState(IntruderAttemptState())
        event
    }

    companion object {
        private val LOCK = Any()
        const val DEFAULT_THRESHOLD = 2
        const val DEFAULT_WINDOW_MS = 10 * 60 * 1000L
    }
}
