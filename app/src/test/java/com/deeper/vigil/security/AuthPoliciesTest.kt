package com.deeper.vigil.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AuthPoliciesTest {

    // --- Telegram command auth -------------------------------------------------

    @Test fun ownerInPrivateChatIsAllowed() {
        assertEquals(
            TelegramAuthPolicy.Decision.ALLOW,
            TelegramAuthPolicy.decide("12345", "12345", isPrivateChat = true),
        )
    }

    @Test fun nonOwnerIsRejectedEvenInPrivateChat() {
        assertEquals(
            TelegramAuthPolicy.Decision.REJECT_NON_OWNER,
            TelegramAuthPolicy.decide("12345", "99999", isPrivateChat = true),
        )
        assertEquals(
            TelegramAuthPolicy.Decision.REJECT_NON_OWNER,
            TelegramAuthPolicy.decide("12345", "", isPrivateChat = true),
        )
    }

    @Test fun groupChatIsRejectedEvenForOwner() {
        assertEquals(
            TelegramAuthPolicy.Decision.REJECT_GROUP_CHAT,
            TelegramAuthPolicy.decide("12345", "12345", isPrivateChat = false),
        )
    }

    @Test fun blankOwnerRejectsEveryoneNoFirstClaim() {
        assertEquals(
            TelegramAuthPolicy.Decision.REJECT_NO_OWNER,
            TelegramAuthPolicy.decide("", "12345", isPrivateChat = true),
        )
        assertEquals(
            TelegramAuthPolicy.Decision.REJECT_NO_OWNER,
            TelegramAuthPolicy.decide("  ", "12345", isPrivateChat = true),
        )
    }

    @Test fun controllerInPrivateChatIsAllowedStrangerIsNot() {
        val controllers = setOf("77777")
        assertEquals(
            TelegramAuthPolicy.Decision.ALLOW,
            TelegramAuthPolicy.decide("12345", "77777", isPrivateChat = true, controllerIds = controllers),
        )
        assertEquals(
            TelegramAuthPolicy.Decision.REJECT_NON_OWNER,
            TelegramAuthPolicy.decide("12345", "88888", isPrivateChat = true, controllerIds = controllers),
        )
    }

    @Test fun groupVenueStillChecksSender() {
        val controllers = setOf("77777")
        val groups = setOf("-100999")
        // Owner and controller may command inside an added group.
        assertEquals(
            TelegramAuthPolicy.Decision.ALLOW,
            TelegramAuthPolicy.decide(
                "12345", "12345", isPrivateChat = false,
                controllerIds = controllers, chatId = "-100999", trustedGroupIds = groups,
            ),
        )
        assertEquals(
            TelegramAuthPolicy.Decision.ALLOW,
            TelegramAuthPolicy.decide(
                "12345", "77777", isPrivateChat = false,
                controllerIds = controllers, chatId = "-100999", trustedGroupIds = groups,
            ),
        )
        // A random group member gets nothing from the group being added.
        assertEquals(
            TelegramAuthPolicy.Decision.REJECT_NON_OWNER,
            TelegramAuthPolicy.decide(
                "12345", "88888", isPrivateChat = false,
                controllerIds = controllers, chatId = "-100999", trustedGroupIds = groups,
            ),
        )
        // Even the owner is refused in a group that was never added.
        assertEquals(
            TelegramAuthPolicy.Decision.REJECT_GROUP_CHAT,
            TelegramAuthPolicy.decide(
                "12345", "12345", isPrivateChat = false,
                controllerIds = controllers, chatId = "-100111", trustedGroupIds = groups,
            ),
        )
    }

    // --- SMS command auth --------------------------------------------------------

    private fun sms(
        sender: String = "201001234567",
        owner: String = "01001234567",
        ageMs: Long = 60_000L,
        candidate: String = "abcd2345efgh6789",
        stored: String = "abcd2345efgh6789",
        command: String = "lock",
        fingerprint: String = "fp1",
        seen: Set<String> = emptySet(),
        controllers: List<String> = emptyList(),
    ) = SmsCommandPolicy.decide(
        sender, owner, ageMs, candidate, stored, command, fingerprint, seen,
        controllerDigits = controllers,
    )

    @Test fun ownerFreshCorrectSecretIsAllowed() {
        assertEquals(SmsCommandPolicy.Decision.ALLOW, sms())
        // Case-insensitive secret, same last-10-digits number.
        assertEquals(SmsCommandPolicy.Decision.ALLOW, sms(candidate = "ABCD2345EFGH6789"))
    }

    @Test fun wrongSecretIsRejected() {
        assertEquals(SmsCommandPolicy.Decision.REJECT_WRONG_SECRET, sms(candidate = "wrongwrongwrong1"))
        assertEquals(SmsCommandPolicy.Decision.REJECT_WRONG_SECRET, sms(candidate = ""))
        assertEquals(SmsCommandPolicy.Decision.REJECT_WRONG_SECRET, sms(stored = ""))
    }

    @Test fun unknownNumberAndBlankOwnerAreRejected() {
        assertEquals(
            SmsCommandPolicy.Decision.REJECT_UNKNOWN_NUMBER,
            sms(sender = "201009999999"),
        )
        assertEquals(SmsCommandPolicy.Decision.REJECT_UNKNOWN_NUMBER, sms(owner = ""))
        // A 9-digit suffix match is never enough.
        assertEquals(
            SmsCommandPolicy.Decision.REJECT_UNKNOWN_NUMBER,
            sms(sender = "100123456", owner = "0100123456"),
        )
    }

    @Test fun staleAndFutureMessagesAreRejected() {
        assertEquals(
            SmsCommandPolicy.Decision.REJECT_STALE,
            sms(ageMs = SmsCommandPolicy.FRESHNESS_MS + 1),
        )
        assertEquals(SmsCommandPolicy.Decision.REJECT_STALE, sms(ageMs = -1L))
        assertEquals(
            SmsCommandPolicy.Decision.ALLOW,
            sms(ageMs = SmsCommandPolicy.FRESHNESS_MS),
        )
    }

    @Test fun wipeIsRefusedOverSmsAndReplayIsRejected() {
        assertEquals(SmsCommandPolicy.Decision.REJECT_WIPE, sms(command = "wipe"))
        assertEquals(SmsCommandPolicy.Decision.REJECT_WIPE, sms(command = "WIPE"))
        assertEquals(
            SmsCommandPolicy.Decision.REJECT_REPLAY,
            sms(seen = setOf("fp1")),
        )
    }

    @Test fun rejectionOrderNumberBeforeSecretBeforeWipe() {
        // Unknown number wins over everything; wrong secret wins over wipe/replay,
        // so a probe learns nothing about which later checks would have passed.
        assertEquals(
            SmsCommandPolicy.Decision.REJECT_UNKNOWN_NUMBER,
            sms(sender = "201009999999", candidate = "x", command = "wipe"),
        )
        assertEquals(
            SmsCommandPolicy.Decision.REJECT_WRONG_SECRET,
            sms(candidate = "x", command = "wipe", seen = setOf("fp1")),
        )
    }

    @Test fun controllerNumberWithSecretIsAllowedWithoutSecretIsNot() {
        val controllers = listOf("201005555555")
        assertEquals(
            SmsCommandPolicy.Decision.ALLOW,
            sms(sender = "201005555555", controllers = controllers),
        )
        assertEquals(
            SmsCommandPolicy.Decision.REJECT_WRONG_SECRET,
            sms(sender = "201005555555", candidate = "wrongwrongwrong1", controllers = controllers),
        )
        // Wipe stays refused over SMS even for a controller.
        assertEquals(
            SmsCommandPolicy.Decision.REJECT_WIPE,
            sms(sender = "201005555555", command = "wipe", controllers = controllers),
        )
        // A number that was never promoted is still unknown.
        assertEquals(
            SmsCommandPolicy.Decision.REJECT_UNKNOWN_NUMBER,
            sms(sender = "201006666666", controllers = controllers),
        )
    }

    // --- SMS secret rotation -----------------------------------------------------

    @Test fun rotationInvalidatesOldSecret() {
        var seed = 0
        val old = SmsSecretPolicy.generate { bound -> (seed++ * 7 + 3) % bound }
        seed = 100
        val fresh = SmsSecretPolicy.generate { bound -> (seed++ * 11 + 5) % bound }
        assertEquals(SmsSecretPolicy.LENGTH, old.length)
        assertEquals(SmsSecretPolicy.LENGTH, fresh.length)
        assertTrue(old != fresh)
        assertTrue(SmsSecretPolicy.matches(fresh, fresh))
        assertFalse("old secret must stop working after rotation", SmsSecretPolicy.matches(old, fresh))
        assertFalse(SmsSecretPolicy.matches(fresh, old))
    }

    @Test fun secretAlphabetAvoidsAmbiguousCharacters() {
        var seed = 0
        val secret = SmsSecretPolicy.generate { bound -> (seed++ * 13 + 1) % bound }
        assertTrue(secret.none { it in "ilo01" })
        assertTrue(secret.all { it.isLowerCase() || it.isDigit() })
    }

    // --- Wipe lockout --------------------------------------------------------------

    @Test fun wipeLocksAfterThreeWrongCodesForFifteenMinutes() {
        val now = 1_000_000L
        var state = WipeLockoutPolicy.onFailure(0, now)
        assertEquals(1, state.failures)
        assertFalse(WipeLockoutPolicy.isLocked(state.lockedUntil, now))
        state = WipeLockoutPolicy.onFailure(state.failures, now)
        assertEquals(2, state.failures)
        state = WipeLockoutPolicy.onFailure(state.failures, now)
        assertEquals(0, state.failures)
        assertEquals(now + WipeLockoutPolicy.LOCK_MS, state.lockedUntil)
        assertTrue(WipeLockoutPolicy.isLocked(state.lockedUntil, now + WipeLockoutPolicy.LOCK_MS - 1))
        assertFalse(WipeLockoutPolicy.isLocked(state.lockedUntil, now + WipeLockoutPolicy.LOCK_MS))
    }

    // --- Shared lock/dead-mode lockout across screens ------------------------------

    @Test fun alternatingScreensShareOneCounter() {
        // Both screens read/write the same persisted counter + deadline; simulate
        // alternating wrong tries and prove the pause still arrives at try five.
        var attempts = 0
        var lockedUntil = 0L
        val now = 5_000_000L
        repeat(4) { screen ->
            attempts += 1
            lockedUntil = LockoutPolicy.lockoutUntil(attempts, now) ?: 0L
            assertFalse("screen $screen", LockoutPolicy.isLockedOut(lockedUntil, now))
        }
        attempts += 1 // fifth wrong try, on the other screen
        lockedUntil = LockoutPolicy.lockoutUntil(attempts, now) ?: 0L
        assertTrue(LockoutPolicy.isLockedOut(lockedUntil, now))
        assertFalse(LockoutPolicy.isLockedOut(lockedUntil, lockedUntil))
    }
}
