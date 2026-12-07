package dev.cardsigner

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PinRulesTest {
    @Test fun easyPins() {
        listOf("000000", "111111", "123456", "987654", "23456789").forEach { assertTrue(it, PinRules.tooEasy(it.toCharArray())) }
    }

    @Test fun otherPins() {
        listOf("135790", "112233", "123457", "907856", "246813").forEach { assertFalse(it, PinRules.tooEasy(it.toCharArray())) }
    }
}
