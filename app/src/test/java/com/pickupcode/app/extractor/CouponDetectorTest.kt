package com.pickupcode.app.extractor

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CouponDetectorTest {

    private fun renderQr(content: String, size: Int = 240, inverted: Boolean = false): IntArray {
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size)
        val fg = if (inverted) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
        val bg = if (inverted) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        val pixels = IntArray(size * size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                pixels[y * size + x] = if (matrix[x, y]) fg else bg
            }
        }
        return pixels
    }

    @Test
    fun `detects standard QR code`() {
        val pixels = renderQr("COUPON-2026-ABCD")
        val results = CouponDetector.detectPixels(240, 240, pixels)
        assertEquals(listOf("COUPON-2026-ABCD"), results.map { it.rawValue })
    }

    @Test
    fun `detects inverted dark-mode QR code`() {
        val pixels = renderQr("DARK-MODE-9988", inverted = true)
        val results = CouponDetector.detectPixels(240, 240, pixels)
        assertEquals(listOf("DARK-MODE-9988"), results.map { it.rawValue })
    }

    @Test
    fun `detects multiple QR codes in one screenshot`() {
        val qrSize = 200
        val qr1 = renderQr("COUPON-ONE", qrSize)
        val qr2 = renderQr("COUPON-TWO", qrSize)
        val w = 520
        val h = 280
        val canvas = IntArray(w * h) { 0xFFFFFFFF.toInt() }
        for (y in 0 until qrSize) {
            for (x in 0 until qrSize) {
                canvas[(y + 40) * w + (x + 30)] = qr1[y * qrSize + x]
                canvas[(y + 40) * w + (x + 290)] = qr2[y * qrSize + x]
            }
        }
        val values = CouponDetector.detectPixels(w, h, canvas).mapNotNull { it.rawValue }.toSet()
        assertEquals(setOf("COUPON-ONE", "COUPON-TWO"), values)
    }

    @Test
    fun `returns empty for blank image`() {
        val blank = IntArray(200 * 200) { 0xFFFFFFFF.toInt() }
        assertTrue(CouponDetector.detectPixels(200, 200, blank).isEmpty())
    }
}
