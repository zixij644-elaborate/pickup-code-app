package com.pickupcode.app.share

import com.pickupcode.app.extractor.CodeExtractor
import com.pickupcode.app.service.RecognitionPipeline
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

class ShareStatusTest {

    @Test
    @DisplayName("未识别到码时给出具体原因（类型开关关闭 / 置信度不足 / 正则与 AI 状态）")
    fun noResultFeedbackExplainsExactCause() {
        val (typeReason, typeDetail) = ShareReceiver.buildNoResultFeedback(
            ocrLineCount = 12,
            filteredByTypeCount = 1,
            filteredByConfCount = 0,
            aiEnabled = false,
            aiNote = ""
        )
        assertTrue(typeReason.contains("类型开关"))
        assertTrue(typeDetail.contains("设置"))

        val (confReason, confDetail) = ShareReceiver.buildNoResultFeedback(
            ocrLineCount = 8,
            filteredByTypeCount = 0,
            filteredByConfCount = 1,
            aiEnabled = true,
            aiNote = "AI 未参与：AI服务超时"
        )
        assertTrue(confReason.contains("置信度"))
        assertTrue(confDetail.contains("AI服务超时"))

        val (missReason, missDetail) = ShareReceiver.buildNoResultFeedback(
            ocrLineCount = 10,
            filteredByTypeCount = 0,
            filteredByConfCount = 0,
            aiEnabled = false,
            aiNote = ""
        )
        assertEquals("未识别到取件码/取餐码", missReason)
        assertTrue(missDetail.contains("10 行文字"))
        assertTrue(missDetail.contains("AI 未开启"))
    }

    @Test
    @DisplayName("识别成功时返回码值、品牌、地址及重复/AI 降级说明")
    fun successFeedbackSummarizesSavedCodes() {
        val singleNew = listOf(
            RecognitionPipeline.SavedCode(
                code = "81-3-1029",
                type = CodeExtractor.CodeType.pickup_parcel,
                source = "极兔",
                id = 1L,
                existed = false,
                address = "科技学院洗浴中心楼后背靠背"
            )
        )
        val (s1, d1) = ShareReceiver.buildSuccessFeedback(singleNew)
        assertEquals("已识别：81-3-1029", s1)
        assertEquals("极兔 · 科技学院洗浴中心楼后背靠背", d1)

        val singleDup = listOf(singleNew.first().copy(existed = true))
        val (s2, d2) = ShareReceiver.buildSuccessFeedback(singleDup, aiWarning = "AI 未参与：AI服务超时")
        assertEquals("已存在相同记录：81-3-1029", s2)
        assertTrue(d2.contains("已更新原记录"))
        assertTrue(d2.contains("AI服务超时"))
    }
}
