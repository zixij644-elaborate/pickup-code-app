package com.pickupcode.app

import com.pickupcode.app.ocr.OCREngine.TextLine
import com.pickupcode.app.ocr.OCREngine.LineBox
import org.junit.Test
import org.junit.Assert.*

class RankTest {
    private fun line(t:String, y:Int=0) = TextLine(t, LineBox(10,y,400,y+24),1f)
    private fun pick(vararg lines:TextLine, old:String="") =
        AddressRanker.choose(lines.toList(), "123456",old)
    @Test fun rejectRecipient() = assertEquals("",pick(line("收货地址东路32号某某小区")))
    @Test fun ignoreMap() = assertEquals("",pick(line("阳光小区"),old="阳光小区"))
    @Test fun join() = assertTrue(pick(line("取件地址东路西街",0),line("卫生所对面2号柜",28)).contains("东路西街卫生所对面2号柜"))
    @Test fun gap() = assertFalse(pick(line("取件地址东路西街"),line("卫生所对面2号柜",260)).contains("街卫生"))
    @Test fun avoidWrongCabinet() = assertFalse(pick(line("东路1号柜"),line("东路2号柜",28)).contains("柜东路"))
    @Test fun replaceJunk() = assertTrue(pick(line("阳光路北段店"),old="代收点存放").contains("北段店"))
    @Test fun noEvidence() = assertEquals("",pick(line("待收货"),old="待收货"))
    @Test fun separatedCode() = assertFalse(pick(line("东路西街"),line("取件码123456",28)).contains("123456"))

    private fun history(vararg names:String) = StationEvidence().apply {
        repeat(2) { observeFrame(names.toList()) }
    }
    @Test fun blockMerchant() = assertEquals("", StationEvidence().normalize("百货专卖店"))
    @Test fun vocabulary() = assertEquals("宿舍楼", StationEvidence().normalize("宿含楼"))
    @Test fun oneObservationDoesNotCountTwice() {
        val cache=StationEvidence()
        cache.observeFrame(listOf("阳光路卫生所对面","阳光路卫生所对面"))
        assertEquals("阳光路卫牛所对面",cache.restore("阳光路卫牛所对面"))
    }
    @Test fun singleEdit() = assertEquals("阳光路卫生所对面",history("阳光路卫生所对面").restore("阳光路卫牛所对面"))
    @Test fun conflictingCabinets() = assertEquals("阳光路东门口2号柜",history("阳光路东门口1号柜").restore("阳光路东门口2号柜"))
    @Test fun conflictingDirection() = assertEquals("阳光路西门口2号柜",history("阳光路东门口2号柜").restore("阳光路西门口2号柜"))
    @Test fun ambiguous() = assertEquals("阳光路卫牛所对面",history("阳光路卫生所对面","阳光路卫星所对面").restore("阳光路卫牛所对面"))

    @Test fun noWholeGroupReplacement() = assertFalse(StationEvidence().allowExtras(setOf("a"),setOf("b","c"),2))
    @Test fun missingCode() = assertTrue(StationEvidence().allowExtras(setOf("a"),setOf("a","b"),2))
    @Test fun excessCodes() = assertFalse(StationEvidence().allowExtras(setOf("a"),setOf("a","b"),1))
    @Test fun preserveFirstPass() = assertEquals("原地址", StationEvidence().fill("原地址","阳光路卫生所对面"))
    @Test fun fillBlank() = assertEquals("阳光路卫生所对面", StationEvidence().fill("","阳光路卫生所对面"))
    @Test fun skipComplete() = assertFalse(StationEvidence().shouldRetry(2,2,false))
}
