package com.deeper.vigil.security

/** Someone failed the code and then got in anyway. */
data class BreakInEvent(
    val failedAttempts: Int,
    val firstFailureAt: Long,
    val unlockedAt: Long,
)

/**
 * Counts failed unlock attempts on Vigil's own lock screen and decides when a correct code
 * after one or more failures is a break-in rather than the owner forgetting the code once.
 *
 * One failure then success is not a break-in: that is the owner mistyping. The caller decides
 * the threshold, so this class reports the count and the caller compares it.
 */
class BreakInDetector(private val clock: () -> Long = { System.currentTimeMillis() }) {

    private var failed = 0
    private var firstFailureAt = 0L

    val failedCount: Int get() = failed

    fun onFailedAttempt(): Int {
        if (failed == 0) firstFailureAt = clock()
        failed += 1
        return failed
    }

    /** Returns the break-in event when a correct code followed at least one failure, then resets. */
    fun onUnlocked(): BreakInEvent? {
        val event = if (failed > 0) {
            BreakInEvent(failedAttempts = failed, firstFailureAt = firstFailureAt, unlockedAt = clock())
        } else {
            null
        }
        failed = 0
        firstFailureAt = 0L
        return event
    }

    fun reset() {
        failed = 0
        firstFailureAt = 0L
    }
}
