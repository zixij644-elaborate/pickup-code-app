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
}
