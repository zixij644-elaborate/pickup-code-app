package com.pickupcode.app.extractor

import com.pickupcode.app.ocr.OCREngine
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

class CodeExtractorTest {

    private fun line(text: String) = OCREngine.TextLine(text = text, boundingBox = null, confidence = null)

    // ── normalizeText：全角→半角 + 符号归一 ──
    @Test
    @DisplayName("全角数字/减号转半角")
    fun normalize_fullwidth() {
        assertEquals("123-1", CodeExtractor.normalizeText("１２３－１"))
        assertEquals("3-7-4162", CodeExtractor.normalizeText("３－７－４１６２"))
    }

    @Test
    @DisplayName("全角括号/逗号归一 + 空白压缩")
    fun normalize_punct() {
        assertEquals("(3-7-4162)", CodeExtractor.normalizeText("（３－７－４１６２）"))
        assertEquals("a b c", CodeExtractor.normalizeText("a\tb\nc"))
    }

    @Test
    @DisplayName("波浪号/长破折号归一为连字符")
    fun normalize_dash() {
        assertEquals("1-2", CodeExtractor.normalizeText("1～2"))
        assertEquals("1-2", CodeExtractor.normalizeText("1—2"))
    }

    // ── 局部行内噪音拦截（已移除整屏 isFinancialNoise 闸门，避免误杀同屏真码） ──
    @Test
    @DisplayName("验证码/交易时间仅拦截当前行候选，不阻断同屏其他真码")
    fun localNoiseGuard_doesNotBlockSiblingCodes() {
        val r1 = CodeExtractor.extract(listOf(line("【工信部反诈中心】验证码：431214")))
        assertTrue(r1.isEmpty(), "验证码数字不应提取: $r1")
        val r2 = CodeExtractor.extract(listOf(
            line("【某银行】储蓄卡消费验证码 618008，柜台业务请咨询"),
            line("【菜鸟驿站】您的取件码 3-7-4162 已到")
        ))
        assertEquals(listOf("3-7-4162"), r2.map { it.code }, "银行验证码同屏不得误杀取件码")
    }

    // ── extract：核心提取 ──
    @Test
    @DisplayName("提取前缀取件码")
    fun extract_parcel() {
        val r = CodeExtractor.extract(listOf(line("【菜鸟驿站】您的取件码 3-7-4162 已到")))
        assertTrue(r.isNotEmpty(), "应提取出取件码")
        assertEquals("3-7-4162", r.first().code)
        assertEquals(CodeExtractor.CodeType.pickup_parcel, r.first().type)
    }

    @Test
    @DisplayName("提取取餐码")
    fun extract_food() {
        val r = CodeExtractor.extract(listOf(line("您的取餐码 A-3-315 请取餐")))
        assertTrue(r.isNotEmpty(), "应提取出取餐码")
        assertEquals("A-3-315", r.first().code)
        assertEquals(CodeExtractor.CodeType.pickup_food, r.first().type)
    }

    @Test
    @DisplayName("强前缀放行 3 位纯数字取餐码（取餐码123）")
    fun extract_prefixedShortPure() {
        val r = CodeExtractor.extract(listOf(line("【蜜雪冰城】取餐码123，请到柜台取餐")))
        assertTrue(r.isNotEmpty(), "应提取出取餐码")
        assertEquals("123", r.first().code)
        assertEquals(CodeExtractor.CodeType.pickup_food, r.first().type)
    }

    @Test
    @DisplayName("无前缀裸 3 位数字仍拒绝（123 不当作码）")
    fun extract_bareShortPureRejected() {
        val r = CodeExtractor.extract(listOf(line("订单金额 123 元")))
        assertTrue(r.isEmpty(), "裸数字 123 不应被提取")
    }

    @Test
    @DisplayName("提取兔喜式单段码（取件码为7-2914）")
    fun extract_tuxiDigitDash() {
        val r = CodeExtractor.extract(listOf(
            line("【兔喜生活】您有包裹已到达长兴路北段店，取件码为7-2914，地址:长兴路北段老李超市旁边")
        ))
        assertTrue(r.isNotEmpty(), "应提取出取件码")
        assertEquals("7-2914", r.first().code)
        assertEquals(CodeExtractor.CodeType.pickup_parcel, r.first().type)
    }

    @Test
    @DisplayName("跨段重复数字的取件码应完整提取")
    fun extract_repeatedDigitsAcrossSegments() {
        val results = CodeExtractor.extract(listOf(line("取件码 55-5-5004")))
        assertEquals(listOf("55-5-5004"), results.map { it.code })
    }

    @Test
    @DisplayName("独立取餐短码与同屏价格的小数部分分开判断")
    fun extract_shortFoodCodeAndPrice() {
        val lines = listOf(line("取餐码 10"), line("瑞幸咖啡 22.80 元"))
        val results = CodeExtractor.extract(lines)
        assertEquals(listOf("10"), results.map { it.code })
    }

    @Test
    @DisplayName("三段式码的子串不会被兔喜规则误抓（3-7-4162 不应同时产出 7-4162）")
    fun extract_noSubstringDup() {
        val r = CodeExtractor.extract(listOf(line("【菜鸟驿站】您的取件码 3-7-4162 已到")))
        assertEquals(listOf("3-7-4162"), r.map { it.code })
    }

    @Test
    @DisplayName("无码文本返回空列表")
    fun extract_none() {
        assertTrue(CodeExtractor.extract(emptyList()).isEmpty())
        assertTrue(CodeExtractor.extract(listOf(line("这是一段没有码的文字"))).isEmpty())
    }

    // ── 边界回归：Android(ICU) 的 \b 把中文当词字符，码值紧贴中文时 \b 失效漏抓 ──
    // 桌面 JVM 的 \b 是 ASCII 语义，此 bug 在单测环境复现不出（设备必现），
    // 这些用例锁定「码值紧贴中文仍须提取」的行为要求，防止边界写法被改回 \b。
    @Test
    @DisplayName("6位纯数字码紧贴中文（欢猫智柜 306284复制）应被提取")
    fun extract_six_digit_adjacent_chinese() {
        val r = CodeExtractor.extract(listOf(
            line("韵达快递435316307300011 取件码"),
            line("长兴路与长青街西长青社区卫生所对面3号柜欢猫智柜"),
            line("306284复制 您的快件己暂存至新阳市长兴路3号柜")
        ))
        assertTrue(r.any { it.code == "306284" && it.type == CodeExtractor.CodeType.pickup_parcel },
            "应提取出 306284(pickup_parcel)，实际: ${r.map { "${it.code}(${it.type})" }}")
    }

    @Test
    @DisplayName("字母段式码紧贴中文（H-24137取件）应被提取")
    fun extract_letter_dash_adjacent_chinese() {
        val r = CodeExtractor.extract(listOf(line("【菜鸟驿站】您的快件在快递柜，凭H-24137取件")))
        assertTrue(r.any { it.code == "H-24137" }, "应提取出 H-24137，实际: ${r.map { it.code }}")
    }

    @Test
    @DisplayName("三段式码紧贴中文（3-7-4162到）应被提取")
    fun extract_three_seg_adjacent_chinese() {
        val r = CodeExtractor.extract(listOf(line("凭3-7-4162到1号柜取件")))
        assertTrue(r.any { it.code == "3-7-4162" }, "应提取出 3-7-4162，实际: ${r.map { it.code }}")
    }

    @Test
    @DisplayName("长运单号（15位纯数字）不被当作取件码")
    fun extract_rejects_long_tracking_number() {
        val r = CodeExtractor.extract(listOf(line("韵达快递435316307300011 您的快件已到")))
        assertTrue(r.none { it.code == "435316307300011" }, "运单号不应被识别为取件码")
    }

    // ── 真机日志对照分析修复的回归测试（49 张真实截图发现）──

    @Test
    @DisplayName("电量百分比 529% 不当作取件码，同屏真实码仍提取")
    fun extract_rejects_battery_percent() {
        val r = CodeExtractor.extract(listOf(line("取件码 590297"), line("529%")))
        assertTrue(r.none { it.code == "529" }, "电量 529% 不应被提取，实际: ${r.map { it.code }}")
        assertTrue(r.any { it.code == "590297" }, "真实码 590297 应保留，实际: ${r.map { it.code }}")
    }

    @Test
    @DisplayName("国标号 GB/T19777 不当作取件码（T19777 拒绝）")
    fun extract_rejects_gb_standard_number() {
        val r = CodeExtractor.extract(listOf(line("买醋认准GB/T19777 山西老陈醋")))
        assertTrue(r.none { it.code == "T19777" }, "标准号 T19777 不应被提取，实际: ${r.map { it.code }}")
    }

    @Test
    @DisplayName("座机区号前缀 0394-6728150 不当作取件码")
    fun extract_rejects_area_code_phone() {
        val r = CodeExtractor.extract(listOf(line("揽投部[电话:0394-6728150,投诉电话]")))
        assertTrue(r.none { it.code == "6728150" }, "座机号码 6728150 不应被提取，实际: ${r.map { it.code }}")
    }

    @Test
    @DisplayName("真实中通行（网点电话:0394-6728150）即使同屏有取件码也不混入")
    fun extract_rejects_real_area_code_line() {
        val r = CodeExtractor.extract(listOf(
            line("包裏等间题诗联系快递员.网点电话:0394-6728150,投"),
            line("取件码:3-1-1099 复制")
        ))
        assertTrue(r.none { it.code == "6728150" }, "6728150 不应出现，实际: ${r.map { it.code }}")
        assertTrue(r.any { it.code == "3-1-1099" }, "真实码 3-1-1099 应保留，实际: ${r.map { it.code }}")
    }

    @Test
    @DisplayName("掩码手机号 86-135****2468 不当作取件码")
    fun extract_rejects_masked_phone() {
        val r = CodeExtractor.extract(listOf(line("李明 86-135****2468 号码保护中")))
        assertTrue(r.none { it.code == "86-135" }, "掩码手机号片段 86-135 不应被提取，实际: ${r.map { it.code }}")
    }

    @Test
    @DisplayName("时间 20:15 不当作取件码（跨行前缀路径也不抓）")
    fun extract_rejects_clock_time() {
        val r = CodeExtractor.extract(listOf(line("取件码"), line("20:15")))
        assertTrue(r.none { it.code == "20" }, "时间 20 不应被提取，实际: ${r.map { it.code }}")
    }

    @Test
    @DisplayName("跨行前缀路径不抓订单页 UI 文案（202 查看订单详情）")
    fun extract_nextLine_ui_noise() {
        val r = CodeExtractor.extract(listOf(
            line("取件码3-6-4035"),
            line("202 查看订单详情>")
        ))
        assertTrue(r.none { it.code == "202" }, "UI 文案 202 不应被提取，实际: ${r.map { it.code }}")
        assertTrue(r.any { it.code == "3-6-4035" }, "真实码 3-6-4035 应保留，实际: ${r.map { it.code }}")
    }

    @Test
    @DisplayName("OCR 中文一误读段分隔符：3一1-1099 归一化后提取 3-1-1099")
    fun extract_normalize_chinese_dash() {
        assertEquals("取件码:3-1-1099", CodeExtractor.normalizeText("取件码:3一1-1099"))
        val r = CodeExtractor.extract(listOf(line("取件码:3一1-1099 复制")))
        assertTrue(r.any { it.code == "3-1-1099" }, "应提取 3-1-1099，实际: ${r.map { it.code }}")
        assertTrue(r.none { it.code == "1-1099" }, "残码 1-1099 不应出现，实际: ${r.map { it.code }}")
    }

    @Test
    @DisplayName("取件码标签后保留完整码值，不因数字重复、分段或末尾字母误删")
    fun extract_completeLabeledCodes() {
        for (code in listOf(
            "86-15-5004", "8-6-500402", "08-05-4162", "1-234", "0000", "1111", "1-1-1111",
            "1234", "6789", "12", "123", "123456789", "12-345-6789", "3-7-42", "XXX12", "AB12C", "3-1-403x"
        )) {
            val results = CodeExtractor.extract(listOf(line("取件码 $code")))
            assertEquals(listOf(code), results.map { it.code }, code)
            assertEquals(CodeExtractor.CodeType.pickup_parcel, results.single().type, code)
        }
        val food = CodeExtractor.extract(listOf(line("取餐码 X12")))
        assertEquals("X12", food.single().code)
        assertEquals(CodeExtractor.CodeType.pickup_food, food.single().type)
    }

    @Test
    @DisplayName("横线两侧的空格和全角符号不会截断码值")
    fun extract_spacedSegments() {
        for (text in listOf("取件码 55 - 5 - 5004", "取件码 ５５－５－５００４", "凭55 - 5 - 5004取件")) {
            assertEquals(listOf("55-5-5004"), CodeExtractor.extract(listOf(line(text))).map { it.code }, text)
        }
    }

    @Test
    @DisplayName("同屏独立出现的长短码分别保留，同一码只返回一次")
    fun extract_independentOverlappingCodes() {
        val lines = listOf(line("取件码 55-5-5004"), line("取件码 5-5004"), line("取件码 5-5004"))
        assertEquals(listOf("55-5-5004", "5-5004"), CodeExtractor.extract(lines).map { it.code })
        val sameLine = listOf(line("取件码3-6-4035，取件码3-6-403"))
        assertEquals(listOf("3-6-4035", "3-6-403"), CodeExtractor.extract(sameLine).map { it.code })
    }

    @Test
    fun explicitOrderNumberIsNotAnIndependentPickupCode() {
        val lines = listOf(line("订单号 12-345-6789，取件码 55-5-5004"))
        assertEquals(listOf("55-5-5004"), CodeExtractor.extract(lines).map { it.code })
        val standalone = listOf(line("快递柜-55-5-5004-已送达"))
        assertEquals(listOf("55-5-5004"), CodeExtractor.extract(standalone).map { it.code })
    }

    @Test
    @DisplayName("超长码值不能截取前缀或某几段作为取件码")
    fun extract_noPartialMatches() {
        val code = "123456789012345-5-5004"
        assertTrue(CodeExtractor.extract(listOf(line("取件码 $code"))).isEmpty())
        assertTrue(CodeExtractor.extract(listOf(line("取件码"), line(code))).isEmpty())
    }

    @Test
    @DisplayName("餐饮取餐截图带支付信息不被误杀（取单码+微信支付）")
    fun dining_order_with_payment_extracted() {
        val r = CodeExtractor.extract(listOf(
            line("取单码 商品明细 LINLEE林里 微信支付 付款方式 实付14.8"),
            line("取餐号 0147")
        ))
        assertTrue(r.any { it.code == "0147" && it.type == CodeExtractor.CodeType.pickup_food })
    }

    @Test
    @DisplayName("券号长数字（OCR 空格分隔）提取为券码，且不残留 parcel 部分码")
    fun extract_coupon_number_spaced() {
        val r = CodeExtractor.extract(listOf(
            line("请在2026.10.04前到店消费 券号1246 1046 4170 008·复制"),
            line("查看订单 购买成功")
        ))
        val coupon = r.filter { it.type == CodeExtractor.CodeType.coupon }
        assertEquals(listOf("124610464170008"), coupon.map { it.code }, "应还原完整券号")
        assertTrue(
            r.none { it.type != CodeExtractor.CodeType.coupon },
            "不应残留其他类型的部分码（如 parcel 1242）: ${r.map { it.code }}"
        )
    }

    @Test
    @DisplayName("短券号（券号 123456 到店使用）提取为券码")
    fun extract_coupon_number_short() {
        val r = CodeExtractor.extract(listOf(line("券号 123456 到店使用")))
        assertEquals(listOf("123456"), r.filter { it.type == CodeExtractor.CodeType.coupon }.map { it.code })
    }

    @Test
    @DisplayName("带标签的全零券号也完整提取")
    fun extract_coupon_number_zeros() {
        val r = CodeExtractor.extract(listOf(line("券号 000000 到店使用")))
        assertEquals("000000", r.single().code)
        assertEquals(CodeExtractor.CodeType.coupon, r.single().type)
    }

    @Test
    @DisplayName("带空格的券号仅在其对应位置屏蔽分段匹配")
    fun extract_couponAndIndependentCode() {
        val r = CodeExtractor.extract(listOf(line("券号 123456 789012"), line("取件码 123456")))
        assertEquals(setOf("123456789012", "123456"), r.map { it.code }.toSet())
    }

    // ── 局部验证码/快递混合文案校验 ──

    @Test
    @DisplayName("银行验证码短信里的「柜台」与验证码 618008 不得提取为取件码")
    fun finance_bankCounterNotExtracted() {
        val sms = "【某银行】储蓄卡消费验证码 618008，请勿告知他人，柜台业务请咨询"
        assertTrue(CodeExtractor.extract(listOf(line(sms))).isEmpty())
    }

    @Test
    @DisplayName("带快递信号的银行/支付混合文案仍正常提取")
    fun finance_withRealExpressSignalPasses() {
        val r = CodeExtractor.extract(listOf(line("【菜鸟驿站】您的取件码 3-7-4162，微信支付已扣款")))
        assertEquals(listOf("3-7-4162"), r.map { it.code })
    }

    // ── 阈值基准：不能拿"最长候选"的分数当 top ──

    @Test
    @DisplayName("同屏有低分长数字时，不得因此放行更弱的噪声（top 必须取最高分）")
    fun threshold_usesMaxScoreNotLongest() {
        // 场景：一张取餐码截图里混进两个无关数字。
        // 修复前 keptCands 按码长排序，top 取到"最长候选(87654321)"的分数 → 阈值被拉低 → 三个全放行；
        // 修复后 top 取最高分 → 最弱的 8 位长数字被 top×0.75 淘汰。
        val r = CodeExtractor.extract(listOf(
            line("取餐码 12345"),
            line("618008"),
            line("87654321")
        ))
        val codes = r.map { it.code }
        assertTrue(codes.contains("12345"), "高分取餐码必须保留: $codes")
        assertTrue(
            codes.none { it == "87654321" },
            "最弱的 8 位长数字应被阈值淘汰，而不是因为'最长'把阈值拉低后放行: $codes"
        )
    }

    // ── 2026-09-16 真实语料回归（58 张真机相册截图）暴露的三个问题 ──

    private fun boxed(text: String, left: Int, top: Int, w: Int, h: Int) =
        OCREngine.TextLine(text, OCREngine.LineBox(left, top, left + w, top + h), 0.7f)

    @Test
    @DisplayName("真实语料·美团外卖地图页：不许把高速编号 S26 当取餐码，要认出标签正下方的 QTP07")
    fun real_meituanMap_codeBelowLabel() {
        // 坐标为真机 OCR 原值（1260×2800）。「取餐号」在 y=803，真实码 QTP07 在 y=843（大字号 44px），
        // 而地图元素 s26（长兴高速）在 y=406 —— 旧实现因"全屏出现取餐"就把 s26 当取餐码。
        val r = CodeExtractor.extract(
            listOf(
                boxed("s26", 37, 406, 39, 22),
                boxed("新阳古镇", 100, 602, 88, 22),
                boxed("餐厅己接单", 319, 261, 117, 22),
                boxed("新阳智谷园", 100, 720, 100, 22),
                boxed("区总部大楼」", 100, 740, 112, 26),
                boxed("取餐号", 282, 803, 63, 21),
                boxed("QTP07", 221, 843, 184, 44),
                boxed("餐厅己接单,预计 18:33 送达", 132, 926, 358, 28)
            ),
            screenHeight = 2800
        )
        val codes = r.map { it.code }
        assertTrue(codes.none { it.equals("s26", ignoreCase = true) }, "高速编号 s26 不是取餐码: $codes")
        assertTrue(codes.contains("QTP07"), "标签正下方的真实取餐号必须识别出来: $codes")
        assertEquals(CodeExtractor.CodeType.pickup_food, r.first { it.code == "QTP07" }.type)
    }

    @Test
    @DisplayName("真实语料·美团券页：价格行「H 10.8 *6」不得被当成取餐码")
    fun real_couponPriceLine_notFoodCode() {
        val r = CodeExtractor.extract(listOf(
            line("券号1246 1046 4170 008·复制"),
            line("取餐号"),
            line("H 10.8 *6")
        ))
        val codes = r.map { it.code }
        assertTrue(codes.none { it.contains(" ") }, "码值不得含空格（旧实现捕出过 \"H 10\"）: $codes")
        assertTrue(codes.none { it.equals("H10", ignoreCase = true) }, "价格行不是取餐码: $codes")
        assertTrue(codes.contains("124610464170008"), "同屏的团购券号仍应识别: $codes")
    }

    @Test
    @DisplayName("运单尾号即唯一凭证：取件请出示运单号后五位 80747 → 80747 入库")
    fun trackingSuffix_onlyCredential() {
        // 真实截图 Screenshot_20260908_141443：通知里没有任何常规取件码，
        // 80747 正是 14 位运单号 76975390580747 的后五位。
        val r = CodeExtractor.extract(listOf(
            line("中通快递 76975390580747"),
            line("待取件"),
            line("科院悠学里三楼取一楼寄中通快递"),
            line("取件请出示运单号后五位： 80747"),
            line("快件已送达【菜鸟-科院悠学里三楼取一楼寄中通快递")
        ))
        val codes = r.map { it.code }
        assertTrue(codes.contains("80747"), "运单尾号唯一凭证应入库: $codes")
        assertTrue(codes.none { it == "76975390580747" }, "完整运单号不是取件码: $codes")
        assertEquals(CodeExtractor.CodeType.pickup_parcel, r.first { it.code == "80747" }.type)
    }

    @Test
    @DisplayName("已有常规取件码时，核对用的运单尾号不重复提取")
    fun trackingSuffix_notExtractedWhenCodeExists() {
        // 真实截图 mmexport1785505903538：「凭1-6-5020到…取运单尾号9077包裹」——
        // 9077 是核对信息，不是第二个码。
        val r = CodeExtractor.extract(listOf(
            line("【圆通快递】凭1-6-5020到韩梅诊所对面菜鸟取运单尾号9077包裹")
        ))
        val codes = r.map { it.code }
        assertTrue(codes.contains("1-6-5020"), "常规取件码应识别: $codes")
        assertTrue(codes.none { it == "9077" }, "核对用尾号不应被当成取件码: $codes")
    }

    @Test
    @DisplayName("字母+数字取餐码不允许内部空格（A 12 不再被当成 A 12 入码）")
    fun foodLetterNum_noInnerSpace() {
        val r = CodeExtractor.extract(listOf(line("瑞幸咖啡"), line("取餐码 A 12")))
        assertTrue(r.none { it.code.any { c -> c == ' ' } }, "码值不得含空格: ${r.map { it.code }}")
    }
}
