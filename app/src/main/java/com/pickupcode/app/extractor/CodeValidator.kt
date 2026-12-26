package com.pickupcode.app.extractor

/** 码值校验、自动识别的排除规则与格式分类。 */
object CodeValidator {

    /** 共享解析正则（CodeExtractor 识别用 + 本类的格式分类表用，单一归属）。
     *  边界说明（重要）：不用 \b，改用显式环视 (?<![\dA-Za-z]) / (?![\dA-Za-z])。
     *  桌面 JVM 的 \b 是 ASCII 语义，但 Android libcore 的 java.util.regex 基于 ICU，
     *  \b 把中文视为词字符——码值紧贴中文时（如 OCR 行 "306284复制"）末尾 \b 失效导致漏抓。
     *  （PatternLearner.PURE_CANDIDATE 早已用同样写法规避此坑，见其注释。） */
    internal val THREE_SEGMENT_PARCEL = Regex("(?<![\\dA-Za-z])(\\d{1,3})-(\\d+)-(\\d+)(?![\\dA-Za-z])")
    internal val FOUR_SEGMENT_PARCEL = Regex("(?<![\\dA-Za-z])([A-Za-z]?\\d{1,2})-(\\d{1,2})-(\\d{1,2})-(\\d{2,4})(?![\\dA-Za-z])")
    internal val LETTER_TWO_SEGMENT_PARCEL = Regex("(?<![\\dA-Za-z])([A-Z])-(\\d{1,2})-(\\d{3,4})(?![\\dA-Za-z])", RegexOption.IGNORE_CASE)
    internal val LETTER_DASH_FIVE_PARCEL = Regex("(?<![\\dA-Za-z])([A-Za-z])-?(\\d{5,6})(?![\\dA-Za-z])", RegexOption.IGNORE_CASE)
    internal val LONG_NUMBER_PARCEL = Regex("(?<![\\dA-Za-z])(\\d{6,})(?![\\dA-Za-z])")
    /** 兔喜生活/妈妈驿站式单段码：柜架组号-码（如 7-2914、12-3456）。 */
    internal val DIGIT_DASH_PARCEL = Regex("(?<![\\dA-Za-z])(\\d{1,2})-(\\d{3,5})(?![\\dA-Za-z])")

    private const val PATTERN_PREFIXED = "PREFIXED_CODE"

    private val EXCLUDE_PATTERNS = listOf(
        Regex("\\b1[3-9]\\d{9}\\b"), Regex("\\b0\\d{2,3}-?\\d{7,8}\\b"),
        Regex("\\d{1,2}:\\d{2}"), Regex("[￥¥\$]\\s*\\d+"), Regex("\\d+\\.?\\d*\\s*[元块]"),
        Regex("\\b\\d{4}年\\d{1,2}月\\b"),
        Regex("\\d+\\s*[个份件杯张条]"), Regex("\\d+\\s*[分钟小时]"), Regex("\\d+\\s*[号桌台]"),
        Regex("\\d+\\s*[号楼层室]"), Regex("\\d+\\s*[折]"), Regex("\\d+\\s*[分](?![钟])"),
        Regex("\\d+\\s*[毫厘克千克升毫升]"),
        // 容量/重量/尺寸等规格（英文单位后缀），如 120ml / 500ML / 2kg / 15cm — 不是取件码
        Regex("\\b\\d+(?:\\.\\d+)?\\s*(?:ml|ML|mL|l|L|g|kg|mg|cm|mm|km|GB|MB|KB|TB)\\b"),
        Regex("^\\d{4}-\\d{1,2}(-\\d{1,2})?$"),
        Regex("\\b\\d{6,8}-\\d{5,}\\b"), // full order number
        // --- 参考同类产品干扰排除实现（isInterferenceCode） ---
        // URL 碎片（http/https/ftp 开头的链接残片）
        Regex("https?://\\S*"), Regex("ftp://\\S*"),
        // 域名模式（xxx.com / xxx.cn / xxx.net 等，OCR 常读到的纯数字假域名也在此类）
        Regex("(?:[a-zA-Z0-9-]+\\.)+(?:com|cn|net|org|top|xyz|io|cc|me|tv|edu|gov)(?:/[a-zA-Z0-9-_?=&#.]*)?"),
        // 快递品牌 + 码 + 包裹 干扰（如"中通123456包裹"、"顺丰800123包裹(?!位置)"—SmsParser 防误判）
        Regex("(?:中通|圆通|申通|韵达|顺丰|邮政|EMS|极兔|京东|德邦|百世|菜鸟|丰巢)\\s*[A-Za-z0-9\\-]{3,12}\\s*包裹(?!位置)"),
        // 包裹编号/包裹号/包裹# 干扰（如"包裹编号1234"、"包裹*1234"—SmsParser 防误判）
        Regex("包裹(?:编号|号|[*＊:：#])\\s*[A-Za-z0-9\\-]{2,12}"),
        // 车位/车库/号楼/栋/单元 后缀 —— 数字+地点后缀不是取件码（如"42车位"、"2栋"）
        Regex("\\d+\\s*(?:车位|车库|号楼|栋|单元|层|室|户|号院)"),
        // 尾号/运单号/单号 + 数字 干扰（如"运单尾号 6824"、"单号123456"）
        Regex("(?:尾号|运单号|单号|订单号)\\s*[:：]?\\s*\\d+"),
        // 客服电话/400电话（如 400-xxx-xxxx、95338 等）
        Regex("\\b\\d{3,5}-\\d{3,5}-\\d{4}\\b"),
        // 取件时间段（如"8:00-21:00"、"9-21点"）——不是取件码
        Regex("\\d{1,2}[:：]\\d{2}\\s*[-~～]\\s*\\d{1,2}[:：]\\d{2}"),
        // 纯日期（MM-DD 如 08-05）——不是取件码
        Regex("^(?:0[1-9]|1[0-2])-(?:0[1-9]|[12]\\d|3[01])$")
    )

    private val CODE_CHARS = Regex("[A-Za-z0-9]+(?:-[A-Za-z0-9]+)*")

    /** 只对独立码值去掉内部空格，整行 OCR 仍保留相邻文字的边界。 */
    fun normalizeCode(raw: String): String =
        CodeExtractor.normalizeText(raw).filterNot { it.isWhitespace() }

    /** 用户明确输入的取件码和取餐码共用基本字符检查。 */
    fun isValidManualCode(code: String, type: String): Boolean {
        if (type == CodeExtractor.CodeType.coupon.name) return isValidCouponPayload(code)
        val value = normalizeCode(code)
        return value.length in 1..64 && CODE_CHARS.matches(value)
    }

    /** 前缀识别与 AI 解析均校验完整码值，不按数字排列或各段位数猜测有效性。 */
    fun isValidPickupCode(code: String): Boolean = !isExcluded(code.trim())

    internal fun isExcluded(code: String, allowCustomFormat: Boolean = false): Boolean {
        if (allowCustomFormat) {
            if (code.length !in 2..20) return true
        } else {
            if (code.length !in 2..14 || code.none { it.isDigit() } || !CODE_CHARS.matches(code)) return true
        }
        return EXCLUDE_PATTERNS.any { it.containsMatchIn(code) }
    }

    /** 扫码载荷仍需排除网页、结构化数据和控制字符。 */
    fun isValidCouponPayload(raw: String?): Boolean {
        val v = raw?.trim().orEmpty()
        if (v.length !in 2..64) return false
        if (v.any { it.isWhitespace() || it.isISOControl() }) return false
        if (v.startsWith("{") || v.startsWith("[") || v.startsWith("<")) return false
        return !v.contains("://")
    }

    private val formatPatterns = linkedMapOf(
        "FOUR_SEGMENT_PARCEL" to FOUR_SEGMENT_PARCEL,
        "THREE_SEGMENT_PARCEL" to THREE_SEGMENT_PARCEL,
        "LETTER_TWO_SEGMENT_PARCEL" to LETTER_TWO_SEGMENT_PARCEL,
        "LETTER_DASH_FIVE_PARCEL" to LETTER_DASH_FIVE_PARCEL,
        "LONG_NUMBER_PARCEL" to LONG_NUMBER_PARCEL,
        "DIGIT_DASH_PARCEL" to DIGIT_DASH_PARCEL,
    )

    internal fun classifyFormat(code: String): String {
        for ((id, regex) in formatPatterns) {
            if (regex.matches(code)) return id
        }
        return PATTERN_PREFIXED
    }

    fun getPatternId(code: String): String = classifyFormat(code)
}
