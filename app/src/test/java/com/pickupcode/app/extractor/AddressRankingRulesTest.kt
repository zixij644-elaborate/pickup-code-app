package com.pickupcode.app.extractor

import com.pickupcode.app.ocr.OCREngine.LineBox
import com.pickupcode.app.ocr.OCREngine.TextLine
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * 移植自 experiment/address-ranking-ocr 的 33 项地址评分、词级规范化、历史纠错、
 * 高清复扫融合及验证码过滤 / 单卡续行恢复单测，外加持久化候选恢复测试。
 */
class AddressRankingRulesTest {

    private fun line(t: String, y: Int = 0) = TextLine(t, LineBox(10, y, 400, y + 24), 1f)

    private fun pick(vararg lines: TextLine, old: String = "") =
        AddressRanker.choose(lines.toList(), "123456", old)

    @Test fun rejectRecipient() = assertEquals("", pick(line("收货地址东路32号某某小区")))
    @Test fun ignoreMap() = assertEquals("", pick(line("阳光小区"), old = "阳光小区"))
    @Test fun join() = assertTrue(
        pick(line("取件地址东路西街", 0), line("卫生所对面2号柜", 28)).contains("东路西街卫生所对面2号柜")
    )
    @Test fun gap() = assertFalse(
        pick(line("取件地址东路西街"), line("卫生所对面2号柜", 260)).contains("街卫生")
    )
    @Test fun avoidWrongCabinet() = assertFalse(
        pick(line("东路1号柜"), line("东路2号柜", 28)).contains("柜东路")
    )
    @Test fun replaceJunk() = assertTrue(
        pick(line("阳光路北段店"), old = "代收点存放").contains("北段店")
    )
    @Test fun noEvidence() = assertEquals("", pick(line("待收货"), old = "待收货"))
    @Test fun separatedCode() = assertFalse(
        pick(line("东路西街"), line("取件码123456", 28)).contains("123456")
    )

    private fun history(vararg names: String) = StationEvidence().apply {
        repeat(2) { observeFrame(names.toList()) }
    }

    @Test fun blockMerchant() = assertEquals("", StationEvidence().normalize("百货专卖店"))
    @Test fun vocabulary() = assertEquals("宿舍楼", StationEvidence().normalize("宿含楼"))
    @Test fun oneObservationDoesNotCountTwice() {
        val cache = StationEvidence()
        cache.observeFrame(listOf("阳光路卫生所对面", "阳光路卫生所对面"))
        assertEquals("阳光路卫牛所对面", cache.restore("阳光路卫牛所对面"))
    }
    @Test fun singleEdit() = assertEquals(
        "阳光路卫生所对面",
        history("阳光路卫生所对面").restore("阳光路卫牛所对面")
    )
    @Test fun singleEditFromPersistedCandidates() = assertEquals(
        "阳光路卫生所对面",
        StationEvidence().restore("阳光路卫牛所对面", extraCandidates = listOf("阳光路卫生所对面"))
    )
    @Test fun conflictingCabinets() = assertEquals(
        "阳光路东门口2号柜",
        history("阳光路东门口1号柜").restore("阳光路东门口2号柜")
    )
    @Test fun conflictingDirection() = assertEquals(
        "阳光路西门口2号柜",
        history("阳光路东门口2号柜").restore("阳光路西门口2号柜")
    )
    @Test fun ambiguous() = assertEquals(
        "阳光路卫牛所对面",
        history("阳光路卫生所对面", "阳光路卫星所对面").restore("阳光路卫牛所对面")
    )

    @Test fun noWholeGroupReplacement() = assertFalse(
        StationEvidence().allowExtras(setOf("a"), setOf("b", "c"), 2)
    )
    @Test fun missingCode() = assertTrue(
        StationEvidence().allowExtras(setOf("a"), setOf("a", "b"), 2)
    )
    @Test fun excessCodes() = assertFalse(
        StationEvidence().allowExtras(setOf("a"), setOf("a", "b"), 1)
    )
    @Test fun preserveFirstPass() = assertEquals(
        "原地址",
        StationEvidence().fill("原地址", "阳光路卫生所对面")
    )
    @Test fun fillBlank() = assertEquals(
        "阳光路卫生所对面",
        StationEvidence().fill("", "阳光路卫生所对面")
    )
    @Test fun skipComplete() = assertFalse(StationEvidence().shouldRetry(2, 2, false))

    @Test fun rejectOtp() = assertTrue(
        CardRepair.isVerification(listOf(line("验证码 123456")), "123456")
    )
    @Test fun mixedMessages() = assertFalse(
        CardRepair.isVerification(listOf(line("验证码 222222"), line("取件码123456", 80)), "123456")
    )
    @Test fun preserveOtherCodes() = assertFalse(
        CardRepair.isVerification(listOf(line("验证码 222222"), line("123456", 160)), "123456")
    )
    @Test fun restorePipe() = assertEquals(
        "快递超市|东路十字街卫生所对面",
        CardRepair.repair(listOf(line("快递超市|东路十字"), line("街卫生所对面", 28)), "街卫生所对面")
    )
    @Test fun rejectDelivery() = assertEquals(
        "东路",
        CardRepair.repair(listOf(line("快递超市|东路"), line("收货地址西路10号柜", 28)), "东路")
    )
    @Test fun extractPlaced() = assertEquals(
        "公园东路2号柜",
        CardRepair.repair(listOf(line("取件码123456，已放至公园东路2号柜")), "")
    )
    @Test fun separateCards() = assertEquals(
        "东路",
        CardRepair.repair(listOf(line("快递超市|东路"), line("卫生所对面", 260)), "东路")
    )
    @Test fun preserveLocker() = assertEquals(
        "东街1号柜",
        CardRepair.repair(listOf(line("快递超市|东街2号柜")), "东街1号柜")
    )

    @Test fun otpColumns() = assertTrue(
        CardRepair.isVerification(listOf(line("验证码"), line("123456")), "123456", "验证码:")
    )
    @Test fun mixedColumns() = assertFalse(
        CardRepair.isVerification(listOf(line("验证码"), line("取件码123456")), "123456", "验证码:")
    )
    @Test fun joinWindow() = assertEquals(
        "快递超市|公园路与阳光街交叉口卫生所对面",
        CardRepair.repair(emptyList(), "街交叉口卫生所对面", "快递超市|公园路与阳光")
    )
    @Test fun noReceiverJoin() = assertEquals(
        "街交叉口卫生所对面",
        CardRepair.repair(emptyList(), "街交叉口卫生所对面", "收货地址|公园路与阳光")
    )
}
