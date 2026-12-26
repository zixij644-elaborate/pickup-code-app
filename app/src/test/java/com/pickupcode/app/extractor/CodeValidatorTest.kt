package com.pickupcode.app.extractor

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.DisplayName

class CodeValidatorTest {

    @Test
    @DisplayName("valid three-segment (3-7-4162)")
    fun valid_threeSegment() {
        assertTrue(CodeValidator.isValidPickupCode("3-7-4162"))
        assertTrue(CodeValidator.isValidPickupCode("99-12-123456"))
        assertTrue(CodeValidator.isValidPickupCode("55-5-5004"))
        assertTrue(CodeValidator.isValidManualCode("55-5-5004", "pickup_parcel"))
        assertTrue(CodeValidator.isValidPickupCode("3-7-5555"))
    }

    @Test
    @DisplayName("valid letter-prefix (A-3-315)")
    fun valid_letterTwoSegment() {
        assertTrue(CodeValidator.isValidPickupCode("A-3-315"))
    }

    @Test
    @DisplayName("valid 兔喜式单段码 (7-2914 / 12-3456)")
    fun valid_digitDashSegment() {
        assertTrue(CodeValidator.isValidPickupCode("7-2914"))
        assertTrue(CodeValidator.isValidPickupCode("12-3456"))
        assertTrue(CodeValidator.isValidPickupCode("8-2014"))
    }

    @Test
    @DisplayName("valid long number")
    fun valid_longNumber() {
        assertTrue(CodeValidator.isValidPickupCode("281849"))
    }

    @Test
    @DisplayName("valid food code (A23)")
    fun valid_foodCode() {
        assertTrue(CodeValidator.isValidPickupCode("A23"))
    }

    @Test
    @DisplayName("rejects blank")
    fun invalid_blank() {
        assertFalse(CodeValidator.isValidPickupCode(""))
    }

    @Test
    @DisplayName("rejects too-long number")
    fun invalid_tooLong() {
        assertFalse(CodeValidator.isValidPickupCode("123456789012345"))
    }

    @Test
    @DisplayName("取件和取餐均接受短码、重复数字、连续数字及不同分段")
    fun acceptsPickupCodes() {
        val codes = listOf(
            "12", "123", "000", "0000", "1111", "0-0-0000", "1-1-1111", "0123", "1234", "6789", "1-234",
            "86-15-5004", "8-6-500402", "08-05-4162", "123456789", "12-345-6789", "3-7-42",
            "X12", "XXX12", "AB12C", "3-1-403x"
        )
        for (code in codes) {
            assertTrue(CodeValidator.isValidPickupCode(code), code)
            assertTrue(CodeValidator.isValidManualCode(code, "pickup_parcel"), code)
            assertTrue(CodeValidator.isValidManualCode(code, "pickup_food"), code)
        }
    }

    @Test
    @DisplayName("手动录入统一全角字符和空格，保留前导零")
    fun normalizeManualCode() {
        assertTrue(CodeValidator.isValidManualCode(" ５５ － ５ － ５００４ ", "pickup_parcel"))
        assertEquals("55-5-5004", CodeValidator.normalizeCode(" ５５ － ５ － ５００４ "))
        assertEquals("Ab0012", CodeValidator.normalizeCode("Ａｂ ００１２"))
    }

    @Test
    @DisplayName("手动录入只检查基本字符和长度")
    fun manualInputBounds() {
        assertTrue(CodeValidator.isValidManualCode("123456789012345", "pickup_parcel"))
        for (invalid in listOf("   ", "---", "https://example.com", "2".repeat(65))) {
            assertFalse(CodeValidator.isValidManualCode(invalid, "pickup_parcel"), invalid)
        }
    }

    @Test
    @DisplayName("日期只按完整值过滤")
    fun dateMustMatchWholeCandidate() {
        assertFalse(CodeValidator.isValidPickupCode("08-05"))
        assertTrue(CodeValidator.isValidPickupCode("08-05-4162"))
        assertTrue(CodeValidator.isValidPickupCode("3-08-05"))
    }

    @Test
    @DisplayName("accepts 4-5 digit pure number as food code")
    fun valid_pureNumberFood() {
        assertTrue(CodeValidator.isValidPickupCode("2024"))
        assertTrue(CodeValidator.isValidPickupCode("12345"))
    }

    @Test
    @DisplayName("accepts prefixed alphanumeric code (AB12)")
    fun valid_prefixedAlphanumeric() {
        assertTrue(CodeValidator.isValidPickupCode("AB12"))
        assertTrue(CodeValidator.isValidPickupCode("A1-2-3456"))
    }

    @Test
    @DisplayName("rejects pure-letter string (ABC)")
    fun invalid_pureLetter() {
        assertFalse(CodeValidator.isValidPickupCode("ABC"))
    }

    @Test
    @DisplayName("classifyFormat returns stable IDs")
    fun format_stable() {
        assertEquals("THREE_SEGMENT_PARCEL", CodeValidator.getPatternId("3-7-4162"))
        assertEquals("LONG_NUMBER_PARCEL", CodeValidator.getPatternId("281849"))
        assertEquals("PREFIXED_CODE", CodeValidator.getPatternId("ABC"))
        assertEquals("DIGIT_DASH_PARCEL", CodeValidator.getPatternId("7-2914"))
    }
}
