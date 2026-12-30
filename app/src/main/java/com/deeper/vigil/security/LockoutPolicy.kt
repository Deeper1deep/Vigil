package com.deeper.vigil.security

/**
 * How wrong lock-code tries turn into a wait. Pure logic, shared by every screen that checks
 * the lock code (the lock screen and dead mode) so alternating screens cannot buy extra tries:
 * both read and write the same persisted attempt counter and lockout deadline.
 *
 * The wait doubles with each wrong try past the threshold and is capped, so the owner is
 * delayed, never permanently locked out: after the deadline the correct code works again.
 */
object LockoutPolicy {

    /** Wrong tries allowed before code entry starts pausing. */
    const val MAX_ATTEMPTS = 5

    /** Longest single pause, however many wrong tries came before it. */
    const val MAX_WAIT_MINUTES = 60L

    /**
     * Minutes code entry pauses after [attempts] wrong tries in a row, or null while the
     * tries are still under the threshold. Each round past the threshold waits longer:
     * 1, 2, 4, 8, 16, 32 minutes, then the [MAX_WAIT_MINUTES] cap.
     */
    fun waitMinutesAfterFailure(attempts: Int): Long? {
        if (attempts < MAX_ATTEMPTS) return null
        return minOf(MAX_WAIT_MINUTES, 1L shl (attempts - MAX_ATTEMPTS).coerceIn(0, 6))
    }

    /** Epoch millis until which entry is paused after [attempts] wrong tries, or null. */
    fun lockoutUntil(attempts: Int, now: Long): Long? =
        waitMinutesAfterFailure(attempts)?.let { now + it * 60_000L }

    fun isLockedOut(lockoutUntil: Long, now: Long): Boolean = now < lockoutUntil
}
