package com.pickupcode.app.extractor

import com.pickupcode.app.learner.SavedAddressStore
import com.pickupcode.app.ocr.OCREngine
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.time.LocalDate
import java.time.ZoneId

/**
 * 2026-11-29 识别管线全量审计回归测试：锁定 P0/P1 修复不回退。
 */
class PipelineAuditRegressionTest {

    @Test
    fun `AIExtractor keeps 2-3 digit food pickup codes and handles JSON null safely`() {
        val raw = """
            [
              {"code":"229","type":"pickup_food","source":"瑞幸咖啡","address":null,"station":null,"cabinet":null},
              {"code":"1-2-3456","type":"pickup_parcel","source":null,"address":"南门菜鸟驿站","station":null,"cabinet":null}
            ]
        """.trimIndent()
        val parsed = AIExtractor.parseResults(raw)
        assertEquals(2, parsed.size)

        val food = parsed[0]
        assertEquals("229", food.code)
        assertEquals(CodeExtractor.CodeType.pickup_food, food.type)
        assertEquals("瑞幸咖啡", food.source)
        assertEquals("", food.address)
        assertEquals("", food.station)
        assertEquals("", food.cabinet)

        val parcel = parsed[1]
        assertEquals("1-2-3456", parcel.code)
        assertEquals("unknown", parcel.source)
        assertEquals("南门菜鸟驿站", parcel.address)
    }

    @Test
    fun `CodeExtractor NEXT_LINE_CODE ignores next line when same line already has code and keeps parcel type`() {
        val lines = listOf(
            OCREngine.TextLine("取件码: 3-1-4035，运单号YT1234567890123", null, 1f),
            OCREngine.TextLine("2026年08月15日", null, 1f)
        )
        val res = CodeExtractor.extract(lines)
        assertEquals(listOf("3-1-4035"), res.map { it.code })
        assertEquals(CodeExtractor.CodeType.pickup_parcel, res.first().type)
    }

    @Test
    fun `CodeExtractor does not let low-score noise eliminate strong short food code`() {
        val lines = listOf(
            OCREngine.TextLine("瑞幸咖啡 取餐码: 235", null, 1f),
            OCREngine.TextLine("订单尾号 923518", null, 1f)
        )
        val res = CodeExtractor.extract(lines)
        assertTrue(res.any { it.code == "235" && it.type == CodeExtractor.CodeType.pickup_food })
    }

    @Test
    fun `ExpiryExtractor does not misparse time range or 3-segment code as month-day`() {
        val zone = ZoneId.of("Asia/Shanghai")
        val now = LocalDate.of(2026, 8, 10).atStartOfDay(zone).toInstant().toEpochMilli()
        assertNull(ExpiryExtractor.parseDeadline("9-18点到驿站取件", now, zone))
        assertNull(ExpiryExtractor.parseDeadline("24小时内凭3-7-4162取件", now, zone))
    }

    @Test
    fun `SavedAddressMatcher prefers longest keyword across all lines`() {
        val lines = listOf(
            OCREngine.TextLine("【丰巢】您的快递已到柜", null, 1f),
            OCREngine.TextLine("取件码 123456", null, 1f),
            OCREngine.TextLine("地址：丰巢快递柜(长兴路店)", null, 1f)
        )
        val saved = listOf(
            SavedAddressStore.MatcherView("通用丰巢柜", listOf("丰巢")),
            SavedAddressStore.MatcherView("长兴路丰巢旗舰柜", listOf("丰巢快递柜(长兴路店)"))
        )
        val hit = SavedAddressMatcher.match(lines, saved)
        assertEquals("长兴路丰巢旗舰柜", hit?.fullName)
    }
}
