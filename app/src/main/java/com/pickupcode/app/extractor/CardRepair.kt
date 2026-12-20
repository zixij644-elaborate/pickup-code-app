package com.pickupcode.app.extractor

import com.pickupcode.app.ocr.OCREngine.TextLine
import kotlin.math.abs

/**
 * 单卡取件码后处理：
 * 1. [isVerification]：按上下文与行距过滤验证码/动态口令（兼容分栏短信）；
 * 2. [repair]：仅在单码单卡场景下恢复「已放至/已存至…」句式、竖线分隔站点与左对齐续行。
 */
object CardRepair {
    private val otp = Regex("验证码|动态口令|校验码")
    private val pickup = Regex("取件码|提货码|取货码|凭.{0,10}取件")
    private val boundary = Regex("收货|收件|订单|电话|寄件|取件码|复制|物流|客服|商品|[0-9]{7,}")
    private val detail = Regex("对面|交叉口|超市旁|旁边|号柜|快递|速递|门口|楼东|米路|路口")
    private val place = Regex("路|街|巷|校区|社区|医院|学校|小区|[0-9]+号柜")
    private val cabinet = Regex("[0-9]+号柜")
    private val placed = Regex("(?:已放至|已存至|已放入|已暂存至)([^，,。；;…]{4,35})")
    private val divider = Regex("[|｜丨]")
    private val spaces = Regex("\\s+")
    private val suffixStart = Regex("^(街|路|巷|道|弄|段|号楼)")
    private val actionCut = Regex("复制|打电话|分享取件")
    private val stationCue = Regex("站|柜|代收|快递|速递|超市")

    private fun adjacent(a: TextLine, b: TextLine): Boolean {
        val x = a.boundingBox ?: return false
        val y = b.boundingBox ?: return false
        val h = maxOf(x.height(), y.height())
        return h > 0 &&
            minOf(x.height(), y.height()) >= 0.6 * h &&
            y.top - x.bottom in -h / 3..h &&
            abs(x.left - y.left) <= 2 * h
    }

    /**
     * 判断候选 [code] 是否属于验证码/动态口令语境。
     * 所有出现处均落入验证码语境且不含取件提示时返回 true；
     * 分栏短信中窗口带验证码标签且全屏无取件提示时同样过滤。
     */
    fun isVerification(lines: List<TextLine>, code: String, window: String = ""): Boolean {
        val texts = lines.map { it.text.replace(spaces, "") }
        if (otp.containsMatchIn(window) && texts.none { pickup.containsMatchIn(it) }) return true
        val positions = texts.indices.filter { texts[it].contains(code, ignoreCase = true) }
        return positions.isNotEmpty() && positions.all { i ->
            val before = texts.getOrNull(i - 1).orEmpty()
            val text = texts[i]
            !pickup.containsMatchIn(text) && (
                otp.containsMatchIn(text) ||
                    (before.trimEnd(':', '：').matches(otp) && adjacent(lines[i - 1], lines[i]))
                )
        }
    }

    /**
     * 单卡地址续行恢复：仅存在唯一合理补全候选且不与已知柜号冲突时替换，否则保留 [current]。
     */
    fun repair(lines: List<TextLine>, current: String, window: String = ""): String {
        val values = lines.map { it.text.replace(spaces, "") }
        val oldLocker = cabinet.find(current)?.value
        val fragment = current.substringAfterLast("取件地址").trimStart(':', '：', '【')
        val candidates = mutableSetOf<String>()

        fun consider(s: String) {
            if (s.length !in 5..52 || boundary.containsMatchIn(s) || !place.containsMatchIn(s)) return
            if (oldLocker != null && cabinet.find(s)?.value != oldLocker) return
            val extendsText = current.length >= 2 && s.contains(current) && s.length > current.length
            val extendsLabel = fragment.length >= 6 && fragment != current &&
                s.contains(fragment) && s.length > fragment.length
            if (current.isBlank() || extendsText || extendsLabel) candidates.add(s)
        }

        // 窗口停在路名中间且评分结果仅为道路后缀时，拼回窗口前缀
        if (divider.containsMatchIn(window) &&
            !boundary.containsMatchIn(window) &&
            cabinet.find(window) == null &&
            suffixStart.containsMatchIn(current)
        ) {
            val head = window.split(divider).last()
            if (head.length >= 3 &&
                place.containsMatchIn(head) &&
                !head.endsWith(current.take(1)) &&
                detail.containsMatchIn(current)
            ) {
                consider(window + current)
            }
        }

        for ((i, text) in values.withIndex()) {
            placed.find(text)?.let { consider(it.groupValues[1]) }
            if (boundary.containsMatchIn(text)) continue
            val next = values.getOrNull(i + 1)?.split(actionCut)?.first()
            val continuation = if (next != null &&
                !boundary.containsMatchIn(next) &&
                adjacent(lines[i], lines[i + 1]) &&
                (detail.containsMatchIn(next) || next.endsWith("旁")) &&
                !divider.containsMatchIn(next) &&
                !cabinet.containsMatchIn(text)
            ) {
                next
            } else {
                ""
            }
            if (fragment != current && text.endsWith("店") && text.contains(fragment)) {
                consider(text)
            }
            if (divider.containsMatchIn(text) && stationCue.containsMatchIn(text)) {
                val span = text + continuation
                if (detail.containsMatchIn(span.substringAfterLast('|')) &&
                    (continuation.isNotEmpty() || current.isBlank() || fragment != current)
                ) {
                    consider(span)
                }
            }
        }

        return candidates.singleOrNull()?.replace("极免速递", "极兔速递") ?: current
    }
}
