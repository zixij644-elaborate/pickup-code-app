package com.pickupcode.app.widget

import com.pickupcode.app.data.CodeHistory

/**
 * 桌面卡片纯展示逻辑（无 Android 依赖，便于 JVM 单测）。
 */
object PickupWidgetFormatter {

    enum class CodeKind { FOOD, PARCEL, COUPON }

    enum class ThemeOverride { SYSTEM, LIGHT, DARK }

    data class WidgetCodeItem(
        val id: Long,
        val code: String,
        val kind: CodeKind,
        val typeLabel: String,
        val subtitle: String
    )

    /** 将活跃记录规范为卡片条目：按最新时间降序，并按 code+type 防御性去重。 */
    fun toWidgetItems(records: List<CodeHistory>): List<WidgetCodeItem> {
        val seen = HashSet<String>(records.size)
        return records
            .asSequence()
            .filter { it.isActive && it.code.isNotBlank() }
            .sortedByDescending { it.timestamp }
            .filter { seen.add("${it.code}\u0000${it.type}") }
            .map { record ->
                val kind = resolveKind(record.type)
                WidgetCodeItem(
                    id = record.id,
                    code = record.code.trim(),
                    kind = kind,
                    typeLabel = typeLabel(kind),
                    subtitle = formatSubtitle(record, kind)
                )
            }
            .toList()
    }

    fun resolveKind(type: String): CodeKind = when (type) {
        "pickup_food" -> CodeKind.FOOD
        "coupon" -> CodeKind.COUPON
        else -> CodeKind.PARCEL
    }

    fun typeLabel(kind: CodeKind): String = when (kind) {
        CodeKind.FOOD -> "取餐"
        CodeKind.COUPON -> "券码"
        CodeKind.PARCEL -> "取件"
    }

    /**
     * 生成紧凑单行副标题：优先展示「来源 · 柜号 · 地址」，避免未知来源占位与重复柜号。
     */
    fun formatSubtitle(record: CodeHistory, kind: CodeKind = resolveKind(record.type)): String {
        val parts = ArrayList<String>(3)
        val cleanSource = record.source.trim().takeUnless {
            it.isBlank() || it.equals("unknown", ignoreCase = true) || it == "未知"
        }
        val cleanAddress = record.pickupAddress.trim().takeIf { it.isNotBlank() }
        val cleanCabinet = record.cabinetNumber.trim().takeIf { cab ->
            cab.isNotBlank() && (cleanAddress == null || !cleanAddress.contains(cab))
        }

        if (cleanSource != null) parts += cleanSource
        if (cleanCabinet != null) parts += cleanCabinet
        if (cleanAddress != null) parts += cleanAddress

        return when {
            parts.size >= 2 -> parts.joinToString(" · ")
            parts.size == 1 && cleanAddress == null -> "${parts[0]} · ${typeLabel(kind)}"
            parts.size == 1 -> parts[0]
            else -> typeLabel(kind)
        }
    }

    /** 顶栏待取数量徽标文案；0 条时返回 null（隐藏徽标）。 */
    fun formatCountBadge(count: Int): String? = when {
        count <= 0 -> null
        count > 99 -> "99+"
        else -> count.toString()
    }

    /** 2×2 摘要卡底部折叠提示文案；全部已展示时返回 null。 */
    fun formatMoreHint(totalCount: Int, shownCount: Int): String? {
        val remain = totalCount - shownCount
        return if (remain > 0) "还有 $remain 条待取 ›" else null
    }

    /**
     * 列表卡片顶栏宽度自适应：宽度足够（≥240dp，或宿主未报告宽度）时展示淘宝/菜鸟/拼多多三家直达；
     * 缩窄至 3 列以下时收拢为单个身份码图标，避免挤压标题。
     */
    fun useWideIdentityBar(minWidthDp: Int): Boolean = minWidthDp <= 0 || minWidthDp >= 240

    fun resolveThemeOverride(darkModeSetting: String): ThemeOverride = when (darkModeSetting) {
        "dark" -> ThemeOverride.DARK
        "light" -> ThemeOverride.LIGHT
        else -> ThemeOverride.SYSTEM
    }
}
