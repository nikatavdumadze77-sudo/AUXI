package com.auxi.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DisplayNameValidatorTest {
    @Test
    fun rejectsEmptyAndWhitespaceOnlyNames() {
        assertFalse(DisplayNameValidator.validate("").isValid)
        assertFalse(DisplayNameValidator.validate("     ").isValid)
        assertFalse(DisplayNameValidator.validate("\t\n\r").isValid)
    }

    @Test
    fun trimsAndCollapsesConsecutiveSpaces() {
        val result = DisplayNameValidator.validate("   Nika    Phone   ")
        assertTrue(result.isValid)
        assertEquals("Nika Phone", result.normalized)
        assertEquals(9, result.nonWhitespaceCount)
    }

    @Test
    fun spacesDoNotCountTowardFifteenCharacterLimit() {
        // 15 non-whitespace chars separated by single spaces = 29 chars total
        val fifteenWithSpaces = "a b c d e f g h i j k l m n o"
        assertEquals(29, fifteenWithSpaces.length)
        val result = DisplayNameValidator.validate(fifteenWithSpaces)
        assertTrue(result.isValid)
        assertEquals(15, result.nonWhitespaceCount)
    }

    @Test
    fun rejectsMoreThanFifteenNonWhitespaceCharacters() {
        val result = DisplayNameValidator.validate("abcdefghijklmnop")
        assertFalse(result.isValid)
        assertEquals(16, result.nonWhitespaceCount)
    }

    @Test
    fun stripsControlCharacters() {
        val result = DisplayNameValidator.validate("Auxi\u0000\u0007Phone")
        assertTrue(result.isValid)
        assertEquals("AuxiPhone", result.normalized)
    }

    @Test
    fun themeModePersistsAndFallsBackToDefault() {
        assertEquals(AuxiThemeMode.DEFAULT, AuxiThemeMode.fromKey("default"))
        assertEquals(AuxiThemeMode.CUSTOM, AuxiThemeMode.fromKey("custom"))
        assertEquals(AuxiThemeMode.DEFAULT, AuxiThemeMode.fromKey("ocean"))
        assertEquals(AuxiThemeMode.DEFAULT, AuxiThemeMode.fromKey("system"))
        assertEquals(AuxiThemeMode.DEFAULT, AuxiThemeMode.fromKey("unknown"))
        assertEquals(AuxiThemeMode.DEFAULT, AuxiThemeMode.fromKey(null))
    }

    @Test
    fun sanitizeForInputEnforcesLimitsLive() {
        val filtered = DisplayNameValidator.sanitizeForInput("  Hello   World1234567890")
        assertEquals("Hello World12345", filtered)
        assertEquals(15, DisplayNameValidator.countNonWhitespaceCodePoints(filtered))
    }
}
