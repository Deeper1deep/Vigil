package com.deeper.vigil.security

import java.security.MessageDigest

/**
 * Pure command-authentication decisions, extracted from the Telegram/SMS receivers so the
 * rejection rules are unit-testable. Callers keep logging/replying; these only decide.
 * Order matters and mirrors the receivers: channel shape first, identity, freshness, secret.
 */
object TelegramAuthPolicy {

    enum class Decision { ALLOW, REJECT_GROUP_CHAT, REJECT_NO_OWNER, REJECT_NON_OWNER }

    /**
     * [controllerIds] are people the owner promoted by owner; they may command like
     * the owner except for owner-only commands (sensitive paths), which the handler gates.
     * A group chat is only a venue: it must be an added group ([trustedGroupIds]) AND
     * the sender must still be the owner or a controller — group membership alone
     * grants nothing.
     */
    fun decide(
        ownerTelegramId: String,
        senderId: String,
        isPrivateChat: Boolean,
        controllerIds: Set<String> = emptySet(),
        chatId: String = "",
        trustedGroupIds: Set<String> = emptySet(),
    ): Decision {
        if (ownerTelegramId.isBlank()) return Decision.REJECT_NO_OWNER
        if (!isPrivateChat && chatId.trim() !in trustedGroupIds) {
            return Decision.REJECT_GROUP_CHAT
        }
        val clean = senderId.trim().removePrefix("@")
        val allowed = clean.isNotEmpty() &&
            (clean == ownerTelegramId.trim().removePrefix("@") || clean in controllerIds)
        return if (allowed) Decision.ALLOW else Decision.REJECT_NON_OWNER
    }
}

object SmsCommandPolicy {

    const val FRESHNESS_MS = 10 * 60 * 1000L

    enum class Decision {
        ALLOW, REJECT_UNKNOWN_NUMBER, REJECT_STALE, REJECT_WRONG_SECRET, REJECT_WIPE, REJECT_REPLAY,
    }

    fun decide(
        senderDigits: String,
        ownerDigits: String,
        ageMs: Long,
        candidateSecret: String,
        storedSecret: String,
        command: String,
        fingerprint: String,
        seenFingerprints: Set<String>,
        controllerDigits: List<String> = emptyList(),
    ): Decision = when {
        // Owner's number, or a phone the owner promoted by the owner. The secret below
        // is still required from everyone; a known number alone is not authentication.
        !sameNumber(senderDigits, ownerDigits) &&
            controllerDigits.none { sameNumber(senderDigits, it) } ->
            Decision.REJECT_UNKNOWN_NUMBER
        ageMs < 0L || ageMs > FRESHNESS_MS -> Decision.REJECT_STALE
        !SmsSecretPolicy.matches(candidateSecret, storedSecret) -> Decision.REJECT_WRONG_SECRET
        command.equals("wipe", ignoreCase = true) -> Decision.REJECT_WIPE
        fingerprint in seenFingerprints -> Decision.REJECT_REPLAY
        else -> Decision.ALLOW
    }

    /** Equal numbers, or the same last ten digits when both are full numbers. Never a 9-digit suffix. */
    fun sameNumber(incoming: String, owner: String): Boolean {
        if (incoming.isEmpty() || owner.isEmpty()) return false
        if (incoming == owner) return true
        val shorter = minOf(incoming.length, owner.length)
        return shorter >= 10 && incoming.takeLast(10) == owner.takeLast(10)
    }
}

/** SMS command secret generation/comparison. The secret itself lives in encrypted storage. */
object SmsSecretPolicy {

    const val LENGTH = 16
    private const val ALPHABET = "abcdefghjkmnpqrstuvwxyz23456789"

    /** [nextInt] is injected so tests are deterministic; production passes SecureRandom. */
    fun generate(nextInt: (Int) -> Int): String = buildString {
        repeat(LENGTH) { append(ALPHABET[nextInt(ALPHABET.length)]) }
    }

    /** Case-insensitive constant-time comparison; blank stored secret never matches. */
    fun matches(candidate: String, stored: String): Boolean {
        if (stored.isBlank() || candidate.isBlank()) return false
        return MessageDigest.isEqual(
            candidate.lowercase().toByteArray(Charsets.UTF_8),
            stored.lowercase().toByteArray(Charsets.UTF_8),
        )
    }
}

/** Remote-wipe code lockout: 3 wrong codes pause wipe for 15 minutes, counter resets. */
object WipeLockoutPolicy {

    const val MAX_FAILURES = 3
    const val LOCK_MS = 15 * 60 * 1000L

    data class State(val failures: Int, val lockedUntil: Long)

    fun isLocked(lockedUntil: Long, now: Long): Boolean = lockedUntil > now

    /** State after one more wrong wipe code at [now]. */
    fun onFailure(failures: Int, now: Long): State {
        val next = failures + 1
        return if (next >= MAX_FAILURES) State(failures = 0, lockedUntil = now + LOCK_MS)
        else State(failures = next, lockedUntil = 0L)
    }
}
