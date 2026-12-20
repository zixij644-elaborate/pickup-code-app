package com.pickupcode.app.widget

import android.content.Context
import android.widget.RemoteViews
import androidx.annotation.ColorInt
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import com.pickupcode.app.R
import com.pickupcode.app.widget.PickupWidgetFormatter.CodeKind
import com.pickupcode.app.widget.PickupWidgetFormatter.ThemeOverride

/**
 * 桌面卡片主题适配：
 * - [ThemeOverride.SYSTEM]：保持 XML 默认的 day/night 资源，随系统深浅色即时切换（无需唤醒进程）。
 * - [ThemeOverride.LIGHT] / [ThemeOverride.DARK]：显式覆盖背景与文字/图标色，与 App 内手动主题保持一致。
 */
internal object PickupWidgetTheme {

    data class Palette(
        @DrawableRes val rootBg: Int,
        @DrawableRes val itemBg: Int,
        @DrawableRes val badgeBg: Int,
        @DrawableRes val iconBtnBg: Int,
        @DrawableRes val actionBg: Int,
        @ColorInt val textPrimary: Int,
        @ColorInt val textSecondary: Int,
        @ColorInt val accent: Int,
        @ColorInt val onAccentContainer: Int,
        @ColorInt val iconTint: Int,
        @ColorInt val typeFood: Int,
        @ColorInt val typeParcel: Int,
        @ColorInt val typeCoupon: Int
    )

    fun palette(context: Context, override: ThemeOverride): Palette? = when (override) {
        ThemeOverride.SYSTEM -> null
        ThemeOverride.LIGHT -> Palette(
            rootBg = R.drawable.widget_bg_light,
            itemBg = R.drawable.widget_item_bg_light,
            badgeBg = R.drawable.widget_badge_bg_light,
            iconBtnBg = R.drawable.widget_icon_btn_bg_light,
            actionBg = R.drawable.widget_action_btn_bg_light,
            textPrimary = ContextCompat.getColor(context, R.color.widget_text_primary_light),
            textSecondary = ContextCompat.getColor(context, R.color.widget_text_secondary_light),
            accent = ContextCompat.getColor(context, R.color.widget_accent_light),
            onAccentContainer = ContextCompat.getColor(context, R.color.widget_on_accent_container_light),
            iconTint = ContextCompat.getColor(context, R.color.widget_icon_tint_light),
            typeFood = ContextCompat.getColor(context, R.color.widget_type_food_light),
            typeParcel = ContextCompat.getColor(context, R.color.widget_type_parcel_light),
            typeCoupon = ContextCompat.getColor(context, R.color.widget_type_coupon_light)
        )
        ThemeOverride.DARK -> Palette(
            rootBg = R.drawable.widget_bg_dark,
            itemBg = R.drawable.widget_item_bg_dark,
            badgeBg = R.drawable.widget_badge_bg_dark,
            iconBtnBg = R.drawable.widget_icon_btn_bg_dark,
            actionBg = R.drawable.widget_action_btn_bg_dark,
            textPrimary = ContextCompat.getColor(context, R.color.widget_text_primary_dark),
            textSecondary = ContextCompat.getColor(context, R.color.widget_text_secondary_dark),
            accent = ContextCompat.getColor(context, R.color.widget_accent_dark),
            onAccentContainer = ContextCompat.getColor(context, R.color.widget_on_accent_container_dark),
            iconTint = ContextCompat.getColor(context, R.color.widget_icon_tint_dark),
            typeFood = ContextCompat.getColor(context, R.color.widget_type_food_dark),
            typeParcel = ContextCompat.getColor(context, R.color.widget_type_parcel_dark),
            typeCoupon = ContextCompat.getColor(context, R.color.widget_type_coupon_dark)
        )
    }

    @DrawableRes
    fun typeBarDrawable(kind: CodeKind): Int = when (kind) {
        CodeKind.FOOD -> R.drawable.widget_bar_food
        CodeKind.COUPON -> R.drawable.widget_bar_coupon
        CodeKind.PARCEL -> R.drawable.widget_bar_parcel
    }

    @ColorInt
    fun typeTextColor(context: Context, kind: CodeKind, palette: Palette?): Int {
        if (palette != null) {
            return when (kind) {
                CodeKind.FOOD -> palette.typeFood
                CodeKind.COUPON -> palette.typeCoupon
                CodeKind.PARCEL -> palette.typeParcel
            }
        }
        val resId = when (kind) {
            CodeKind.FOOD -> R.color.widget_type_food
            CodeKind.COUPON -> R.color.widget_type_coupon
            CodeKind.PARCEL -> R.color.widget_type_parcel
        }
        return ContextCompat.getColor(context, resId)
    }

    fun applyListRoot(views: RemoteViews, palette: Palette?) {
        val p = palette ?: return
        views.setInt(R.id.widget_root, "setBackgroundResource", p.rootBg)
        views.setTextColor(R.id.widget_title, p.textPrimary)
        views.setInt(R.id.widget_count_badge, "setBackgroundResource", p.badgeBg)
        views.setTextColor(R.id.widget_count_badge, p.onAccentContainer)
        views.setInt(R.id.widget_btn_taobao, "setBackgroundResource", p.iconBtnBg)
        views.setInt(R.id.widget_btn_taobao, "setColorFilter", p.iconTint)
        views.setInt(R.id.widget_btn_cainiao, "setBackgroundResource", p.iconBtnBg)
        views.setInt(R.id.widget_btn_cainiao, "setColorFilter", p.iconTint)
        views.setInt(R.id.widget_btn_pinduoduo, "setBackgroundResource", p.iconBtnBg)
        views.setInt(R.id.widget_btn_pinduoduo, "setColorFilter", p.iconTint)
        views.setInt(R.id.widget_btn_identity, "setBackgroundResource", p.iconBtnBg)
        views.setInt(R.id.widget_btn_identity, "setColorFilter", p.iconTint)
        views.setInt(R.id.widget_btn_add, "setBackgroundResource", p.actionBg)
        views.setInt(R.id.widget_btn_add, "setColorFilter", p.accent)
        views.setInt(R.id.widget_empty_icon, "setColorFilter", p.textSecondary)
        views.setTextColor(R.id.widget_empty_title, p.textPrimary)
        views.setTextColor(R.id.widget_empty_hint, p.textSecondary)
    }

    fun applyListItem(views: RemoteViews, palette: Palette?) {
        val p = palette ?: return
        views.setInt(R.id.widget_item_root, "setBackgroundResource", p.itemBg)
        views.setTextColor(R.id.widget_item_code, p.textPrimary)
        views.setTextColor(R.id.widget_item_subtitle, p.textSecondary)
        views.setInt(R.id.widget_item_done, "setBackgroundResource", p.actionBg)
        views.setInt(R.id.widget_item_done, "setColorFilter", p.accent)
    }

    fun applyCompactRoot(views: RemoteViews, palette: Palette?) {
        val p = palette ?: return
        views.setInt(R.id.widget_compact_root, "setBackgroundResource", p.rootBg)
        views.setTextColor(R.id.widget_compact_title, p.textPrimary)
        views.setInt(R.id.widget_compact_count, "setBackgroundResource", p.badgeBg)
        views.setTextColor(R.id.widget_compact_count, p.onAccentContainer)
        views.setInt(R.id.widget_compact_identity, "setBackgroundResource", p.iconBtnBg)
        views.setInt(R.id.widget_compact_identity, "setColorFilter", p.iconTint)
        views.setInt(R.id.widget_compact_add, "setBackgroundResource", p.actionBg)
        views.setInt(R.id.widget_compact_add, "setColorFilter", p.accent)

        views.setInt(R.id.widget_compact_empty_icon, "setColorFilter", p.textSecondary)
        views.setTextColor(R.id.widget_compact_empty_title, p.textPrimary)
        views.setTextColor(R.id.widget_compact_empty_hint, p.textSecondary)

        views.setInt(R.id.widget_compact_single, "setBackgroundResource", p.itemBg)
        views.setTextColor(R.id.widget_compact_single_code, p.textPrimary)
        views.setTextColor(R.id.widget_compact_single_sub, p.textSecondary)
        views.setInt(R.id.widget_compact_single_done, "setBackgroundResource", p.actionBg)
        views.setInt(R.id.widget_compact_single_done, "setColorFilter", p.accent)

        views.setInt(R.id.widget_compact_row1, "setBackgroundResource", p.itemBg)
        views.setTextColor(R.id.widget_compact_row1_code, p.textPrimary)
        views.setTextColor(R.id.widget_compact_row1_sub, p.textSecondary)

        views.setInt(R.id.widget_compact_row2, "setBackgroundResource", p.itemBg)
        views.setTextColor(R.id.widget_compact_row2_code, p.textPrimary)
        views.setTextColor(R.id.widget_compact_row2_sub, p.textSecondary)

        views.setTextColor(R.id.widget_compact_more, p.accent)
    }
}
