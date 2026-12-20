package com.pickupcode.app.widget

import com.pickupcode.app.data.CodeHistory
import com.pickupcode.app.widget.PickupWidgetFormatter.CodeKind
import com.pickupcode.app.widget.PickupWidgetFormatter.ThemeOverride
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test

class PickupWidgetFormatterTest {

    private fun record(
        id: Long = 1L,
        code: String = "12-3-4567",
        type: String = "pickup_parcel",
        source: String = "菜鸟驿站",
        address: String = "",
        cabinet: String = "",
        timestamp: Long = 1000L,
        isActive: Boolean = true
    ) = CodeHistory(
        id = id,
        code = code,
        type = type,
        source = source,
        rawTextSnippet = "",
        pickupAddress = address,
        cabinetNumber = cabinet,
        timestamp = timestamp,
        isActive = isActive
    )

    @Test
    @DisplayName("列表条目按最新时间降序，过滤已归档/空码并按 code+type 去重")
    fun to_widget_items_sorts_filters_and_dedups() {
        val items = PickupWidgetFormatter.toWidgetItems(
            listOf(
                record(id = 1, code = "1-2-3456", timestamp = 100),
                record(id = 2, code = "A12", type = "pickup_food", source = "瑞幸", timestamp = 300),
                record(id = 3, code = "1-2-3456", timestamp = 200), // 同码更新
                record(id = 4, code = "999999", timestamp = 400, isActive = false), // 已归档
                record(id = 5, code = "   ", timestamp = 500) // 空码
            )
        )

        assertEquals(listOf(2L, 3L), items.map { it.id })
        assertEquals(CodeKind.FOOD, items[0].kind)
        assertEquals("取餐", items[0].typeLabel)
        assertEquals(CodeKind.PARCEL, items[1].kind)
        assertEquals("取件", items[1].typeLabel)
    }

    @Test
    @DisplayName("副标题拼接来源、柜号与地址，并避免柜号与地址重复")
    fun format_subtitle_combines_and_dedups_fields() {
        assertEquals(
            "丰巢 · 2号柜 · 阳光花园北门",
            PickupWidgetFormatter.formatSubtitle(
                record(source = "丰巢", cabinet = "2号柜", address = "阳光花园北门")
            )
        )
        assertEquals(
            "丰巢 · 阳光花园2号柜",
            PickupWidgetFormatter.formatSubtitle(
                record(source = "丰巢", cabinet = "2号柜", address = "阳光花园2号柜")
            )
        )
        assertEquals(
            "瑞幸咖啡 · 取餐",
            PickupWidgetFormatter.formatSubtitle(
                record(type = "pickup_food", source = "瑞幸咖啡", address = "")
            )
        )
        assertEquals(
            "阳光花园东门",
            PickupWidgetFormatter.formatSubtitle(
                record(source = "unknown", address = "阳光花园东门")
            )
        )
        assertEquals(
            "券码",
            PickupWidgetFormatter.formatSubtitle(
                record(type = "coupon", source = "未知", address = "")
            )
        )
    }

    @Test
    @DisplayName("数量徽标与 2×2 剩余提示格式化")
    fun count_badge_and_more_hint() {
        assertNull(PickupWidgetFormatter.formatCountBadge(0))
        assertNull(PickupWidgetFormatter.formatCountBadge(-1))
        assertEquals("7", PickupWidgetFormatter.formatCountBadge(7))
        assertEquals("99", PickupWidgetFormatter.formatCountBadge(99))
        assertEquals("99+", PickupWidgetFormatter.formatCountBadge(100))

        assertNull(PickupWidgetFormatter.formatMoreHint(totalCount = 2, shownCount = 2))
        assertEquals("还有 3 条待取 ›", PickupWidgetFormatter.formatMoreHint(totalCount = 5, shownCount = 2))
    }

    @Test
    @DisplayName("宽窄卡片自适应与主题模式解析")
    fun width_adaptation_and_theme_override() {
        assertTrue(PickupWidgetFormatter.useWideIdentityBar(0))
        assertTrue(PickupWidgetFormatter.useWideIdentityBar(240))
        assertTrue(PickupWidgetFormatter.useWideIdentityBar(320))
        assertFalse(PickupWidgetFormatter.useWideIdentityBar(239))
        assertFalse(PickupWidgetFormatter.useWideIdentityBar(180))

        assertEquals(ThemeOverride.SYSTEM, PickupWidgetFormatter.resolveThemeOverride("system"))
        assertEquals(ThemeOverride.LIGHT, PickupWidgetFormatter.resolveThemeOverride("light"))
        assertEquals(ThemeOverride.DARK, PickupWidgetFormatter.resolveThemeOverride("dark"))
        assertEquals(ThemeOverride.SYSTEM, PickupWidgetFormatter.resolveThemeOverride(""))
    }
}
