package com.pickupcode.app.extractor

import com.pickupcode.app.ocr.OCREngine.TextLine
import kotlin.math.abs

/**
 * 快递单卡地址候选评分与相邻行拼接器。
 * 仅在单张卡片行内打分（不跨卡兜底），过滤收货/寄件/商品/订单/验证码等干扰，
 * 低证据候选返回空串，避免乱填无关文本。
 */
object AddressRanker {
    private val negative = Regex(
        "收货地址|收件地址|收货人|寄件地址|发货地址|送至|^收[ ：]|商品|待付款|派送中|订单号|快递员|投诉|营业时间|已取走|物流服务|取件码|取餐码|验证码|[0-9]{8,}"
    )
    private val locker = Regex("[0-9]+号(副)?柜")
    private val place = Regex(
        "路|街|巷|村|广场|社区|小区|学校|学院|校区|宿舍|医院|诊所|卫生所|中心|超市|大厦|商场|餐厅|公寓|大门|门口|店|驿站|快递柜"
    )
    private val detail = Regex(
        "对面|旁边|交叉口|路口|门口|[东南西北]侧|[东南西北]段|[0-9]+米|[一二三四五六七八九0-9]+楼|楼后"
    )
    private val station = Regex("快递超市|驿站|快递店|代收点|菜鸟|快递柜|自提点|智能柜|速递|快递$")
    private val label = Regex("取件地址|取件地点|取货地址|暂存至|已存放至")
    private val space = Regex("\\s+")

    private fun joinable(a: TextLine, b: TextLine): Boolean {
        val x = a.boundingBox ?: return false
        val y = b.boundingBox ?: return false
        val h = maxOf(x.height(), y.height())
        return h > 0 &&
            minOf(x.height(), y.height()) >= h * 0.65 &&
            abs(x.left - y.left) <= h * 2 &&
            y.top - x.bottom in -h / 3..h &&
            !locker.containsMatchIn(a.text) &&
            !label.containsMatchIn(b.text) &&
            !negative.containsMatchIn(a.text) &&
            !negative.containsMatchIn(b.text) &&
            place.containsMatchIn(a.text) &&
            (detail.containsMatchIn(b.text) || locker.containsMatchIn(b.text))
    }

    /**
     * 在单卡 [card] 行与既有提取结果 [old] 中选择最高置信的取件地址。
     * 若所有候选均缺乏站点/地标/柜号证据，返回空串。
     */
    fun choose(card: List<TextLine>, code: String, old: String): String {
        val anchor = card.indexOfFirst { it.text.contains(code, ignoreCase = true) }
        var best = ""
        var high = 0

        fun offer(raw: String, bonus: Int) {
            if (negative.containsMatchIn(raw) || raw.contains(code, ignoreCase = true)) return
            val s = raw.replace(space, "").trim('|', '｜', ':', '：')
            if (s.length !in 4..65) return
            val landmarks = place.findAll(s).map { it.value }.distinct().count()
            val features = detail.findAll(s).count()
            val cabinet = locker.containsMatchIn(s)
            if (landmarks == 0 && !cabinet && features == 0) return
            if (landmarks <= 1 && !cabinet && features == 0 &&
                !station.containsMatchIn(s) && !label.containsMatchIn(s) && !s.endsWith("店")
            ) return
            val score = bonus +
                minOf(landmarks, 4) * 3 +
                minOf(features, 3) * 6 +
                (if (cabinet) 15 else 0) +
                (if (label.containsMatchIn(s)) 12 else 0) +
                (if (station.containsMatchIn(s)) 5 else 0) -
                (if ('…' in s) 8 else 0)
            if (score > high) {
                high = score
                best = s.removePrefix("取件地址").trimStart(':', '：')
            }
        }

        offer(old, 4)
        card.forEachIndexed { i, line ->
            val bonus = if (anchor < 0) 0 else maxOf(0, 5 - abs(i - anchor))
            offer(line.text, bonus)
            val next = card.getOrNull(i + 1)
            if (next != null && joinable(line, next)) {
                offer(line.text + next.text, bonus + 1)
            }
        }
        return best
    }
}
