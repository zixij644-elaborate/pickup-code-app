package com.pickupcode.app.extractor

import kotlin.math.abs

/**
 * 驿站地址规范化、历史单字纠错与选择性高清复扫判定器：
 * - [normalize]：屏蔽电商店名并修正高频 OCR 错字；
 * - [observeFrame] / [restore]：对跨帧出现 ≥2 次（或来自持久化常用取件点）的可靠地点，
 *   做严格的一次编辑近似纠错（数字/字母/方位/楼柜号必须完全一致）；
 * - [shouldRetry] / [allowExtras] / [fill]：控制选择性高清二次 OCR 触发条件与保守融合。
 */
class StationEvidence {
    private val counts = mutableMapOf<String, Int>()

    /** 过滤电商店名与常见 OCR 词级错字。 */
    fun normalize(value: String): String = Companion.normalize(value)

    @Synchronized
    fun observeFrame(values: List<String>) {
        values.distinct().filter(::isReliable).forEach { s ->
            counts[s] = (counts[s] ?: 0) + 1
        }
    }

    /**
     * 对 [value] 做单字编辑距离近似还原：
     * 合并进程内跨帧出现 ≥2 次的候选与外部持久化 [extraCandidates]（如常用取件点），
     * 仅存在唯一匹配且关键数字/方位/柜号一致时才替换。
     */
    @Synchronized
    fun restore(value: String, extraCandidates: Iterable<String> = emptyList()): String {
        if (value.length !in 7..40 || noise.containsMatchIn(value)) return value
        val pool = LinkedHashSet<String>()
        for ((s, n) in counts) {
            if (n >= 2) pool.add(s)
        }
        for (raw in extraCandidates) {
            val clean = normalize(raw.trim())
            if (isReliable(clean)) pool.add(clean)
        }
        if (value in pool) return value
        return pool.filter { close(it, value) }.singleOrNull() ?: value
    }

    fun shouldRetry(markers: Int, parcels: Int, missing: Boolean): Boolean =
        markers > parcels || (parcels > 0 && missing)

    fun allowExtras(low: Set<String>, hd: Set<String>, markers: Int): Boolean =
        hd.containsAll(low) && hd.size in (low.size + 1)..markers

    fun fill(current: String, alternative: String): String =
        if (current.isBlank() && isReliable(alternative)) alternative else current

    companion object {
        /** 进程级共享证据池：跨截图/无障碍帧累计可靠取件点。 */
        val shared = StationEvidence()

        private val shop = Regex("专卖店|旗舰店|专营店|商品详情")
        private val landmark = Regex("路|街|卫生所|诊所|医院|宿舍|中心|校区|巷|小区|广场|公寓")
        private val precision = Regex("对面|旁边|路口|门口|楼后|[0-9]+号柜|[东南西北]段店")
        private val critical = Regex("[A-Za-z0-9]+|[东南西北左右前后一二三四五六七八九十]|号柜|楼|栋")
        private val noise = Regex("电话|联系|投诉|收货|收件|待取|取件|订单|展开|[0-9]{6,}")
        private val fixes = mapOf(
            "交又口" to "交叉口",
            "宿含楼" to "宿舍楼",
            "洗洛中心" to "洗浴中心",
            "选浴中心" to "洗浴中心",
            "杜区卫生所" to "社区卫生所",
            "菜乌驿站" to "菜鸟驿站",
            "免喜生活" to "兔喜生活",
            "申逼快递" to "申通快递"
        )

        fun normalize(value: String): String {
            if (shop.containsMatchIn(value)) return ""
            return fixes.entries.fold(value) { text, (bad, good) -> text.replace(bad, good) }
        }

        fun isReliable(s: String): Boolean = s.length in 7..40 &&
            landmark.containsMatchIn(s) &&
            precision.containsMatchIn(s) &&
            !noise.containsMatchIn(s) &&
            !shop.containsMatchIn(s)

        /** 受限编辑距离：最多 1 次插入/删除/替换，且所有数字、字母、方位、楼柜标记完全一致。 */
        private fun close(a: String, b: String): Boolean {
            if (abs(a.length - b.length) > 1) return false
            if (critical.findAll(a).map { it.value }.toList() !=
                critical.findAll(b).map { it.value }.toList()
            ) return false
            val i = a.commonPrefixWith(b).length
            if (i == minOf(a.length, b.length)) return true
            return a.drop(i + if (a.length >= b.length) 1 else 0) ==
                b.drop(i + if (b.length >= a.length) 1 else 0)
        }
    }
}
