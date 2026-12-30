package com.deeper.vigil.security

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CodePolicyTest {

    @Test
    fun straightRunsAreTrivial() {
        for (code in listOf("1234", "4321", "0123", "9876", "123456", "654321", "12345678", "87654321")) {
            assertTrue(code, CodePolicy.isTrivial(code))
        }
    }

    @Test
    fun wrapAroundRunsAreTrivial() {
        for (code in listOf("7890", "9012", "0987", "2109")) {
            assertTrue(code, CodePolicy.isTrivial(code))
        }
    }

    @Test
    fun repeatedDigitsAndPatternsAreTrivial() {
        for (code in listOf("0000", "1111", "777777", "1212", "1010", "121212", "123123", "12341234")) {
            assertTrue(code, CodePolicy.isTrivial(code))
        }
    }

    @Test
    fun keypadColumnIsTrivial() {
        assertTrue(CodePolicy.isTrivial("2580"))
        assertTrue(CodePolicy.isTrivial("0852"))
    }

    @Test
    fun ordinaryCodesAreNotTrivial() {
        for (code in listOf("4829", "7391", "2024", "1123", "1213", "482916", "73915482")) {
            assertFalse(code, CodePolicy.isTrivial(code))
        }
    }

    @Test
    fun wipeCodeEqualToLockCodeIsRejected() {
        assertEquals(
            CodePolicy.Rejection.SAME_AS_OTHER_CODE,
            CodePolicy.rejection("4829", otherCode = "4829"),
        )
    }

    @Test
    fun trivialCodeIsRejectedEvenWithADifferentOtherCode() {
        assertEquals(
            CodePolicy.Rejection.TRIVIAL,
            CodePolicy.rejection("1234", otherCode = "4829"),
        )
        assertEquals(CodePolicy.Rejection.TRIVIAL, CodePolicy.rejection("1111"))
    }

    @Test
    fun differentOrdinaryCodesAreAccepted() {
        assertNull(CodePolicy.rejection("4829", otherCode = "7391"))
        assertNull(CodePolicy.rejection("4829"))
    }
}
