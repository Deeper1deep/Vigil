package com.deeper.vigil.security

/**
 * Which codes may be *set* as the lock code or the wipe code. Pure logic; length limits stay
 * with the screens, and codes set before this policy existed keep working — it is only checked
 * when a code is chosen or changed, never when one is entered.
 */
object CodePolicy {

    enum class Rejection { TRIVIAL, SAME_AS_OTHER_CODE }

    /**
     * Why [newCode] may not be set, or null when it may. [otherCode] is the other code in
     * plain text when both are being set at once; when only one is changing, the caller
     * compares against the stored hash of the other instead.
     */
    fun rejection(newCode: String, otherCode: String? = null): Rejection? = when {
        otherCode != null && newCode == otherCode -> Rejection.SAME_AS_OTHER_CODE
        isTrivial(newCode) -> Rejection.TRIVIAL
        else -> null
    }

    /**
     * Codes a stranger tries first: straight runs up or down (1234, 4321, 123456, 654321,
     * including wrap-around runs like 7890), one digit repeated (0000, 1111), a short pattern
     * repeated (1212, 123123), and the keypad column 2580.
     */
    fun isTrivial(code: String): Boolean {
        if (code.length < 2 || !code.all { it.isDigit() }) return false
        if (code in KEYPAD_COLUMNS) return true
        val digits = code.map { it - '0' }
        val steps = digits.zipWithNext { a, b -> (b - a + 10) % 10 }
        if (steps.all { it == 1 } || steps.all { it == 9 }) return true
        // A pattern of half the length or less, repeated to fill the code: 1212, 123123, 1111.
        for (period in 1..code.length / 2) {
            if (code.length % period == 0 && code.indices.all { code[it] == code[it % period] }) {
                return true
            }
        }
        return false
    }

    private val KEYPAD_COLUMNS = setOf("2580", "0852")
}
