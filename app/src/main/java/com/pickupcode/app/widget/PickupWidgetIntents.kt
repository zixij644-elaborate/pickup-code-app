package com.pickupcode.app.widget

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.pickupcode.app.MainActivity

/**
 * 桌面卡片与主应用 / 中转页的 Intent 协议与 PendingIntent 工厂。
 *
 * 所有界面跳转均使用 [PendingIntent.getActivity]（显式组件），避免 Android 14+ 后台启动拦截（BAL）。
 */
object PickupWidgetIntents {

    // MainActivity 导航 extra
    const val EXTRA_OPEN_HOME = "widget_open_home"
    const val EXTRA_OPEN_CODE_ID = "widget_open_code_id"
    const val EXTRA_OPEN_MANUAL = "widget_open_manual"
    const val EXTRA_OPEN_IDENTITY = "widget_open_identity"

    // WidgetTrampolineActivity 分发协议
    const val EXTRA_TRAMPOLINE_ACTION = "widget_trampoline_action"
    const val ACTION_OPEN_DETAIL = "open_detail"
    const val ACTION_MARK_DONE = "mark_done"
    const val ACTION_OPEN_IDENTITY_PLATFORM = "open_identity_platform"

    const val EXTRA_CODE_ID = "widget_code_id"
    const val EXTRA_IDENTITY_PLATFORM = "widget_identity_platform"

    const val PLATFORM_TAOBAO = "taobao"
    const val PLATFORM_CAINIAO = "cainiao"
    const val PLATFORM_PINDUODUO = "pinduoduo"

    private const val RC_OPEN_HOME = 41001
    private const val RC_OPEN_MANUAL = 41002
    private const val RC_OPEN_IDENTITY_SCREEN = 41003
    private const val RC_PLATFORM_TAOBAO = 41011
    private const val RC_PLATFORM_CAINIAO = 41012
    private const val RC_PLATFORM_PINDUODUO = 41013
    private const val RC_LIST_TEMPLATE_BASE = 42000
    private const val RC_DETAIL_BASE = 43000
    private const val RC_DONE_BASE = 44000

    fun openHomePendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_HOME, true)
        }
        return PendingIntent.getActivity(
            context,
            RC_OPEN_HOME,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun openManualPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_MANUAL, true)
        }
        return PendingIntent.getActivity(
            context,
            RC_OPEN_MANUAL,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun openIdentityScreenPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_IDENTITY, true)
        }
        return PendingIntent.getActivity(
            context,
            RC_OPEN_IDENTITY_SCREEN,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun openDetailPendingIntent(context: Context, codeId: Long): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_CODE_ID, codeId)
        }
        val rc = RC_DETAIL_BASE + ((codeId and 0x7FFF).toInt())
        return PendingIntent.getActivity(
            context,
            rc,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun openIdentityPlatformPendingIntent(context: Context, platform: String): PendingIntent {
        val intent = Intent(context, WidgetTrampolineActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION
            putExtra(EXTRA_TRAMPOLINE_ACTION, ACTION_OPEN_IDENTITY_PLATFORM)
            putExtra(EXTRA_IDENTITY_PLATFORM, platform)
        }
        val rc = when (platform) {
            PLATFORM_TAOBAO -> RC_PLATFORM_TAOBAO
            PLATFORM_CAINIAO -> RC_PLATFORM_CAINIAO
            else -> RC_PLATFORM_PINDUODUO
        }
        return PendingIntent.getActivity(
            context,
            rc,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    fun markDonePendingIntent(context: Context, codeId: Long): PendingIntent {
        val intent = Intent(context, WidgetTrampolineActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION
            putExtra(EXTRA_TRAMPOLINE_ACTION, ACTION_MARK_DONE)
            putExtra(EXTRA_CODE_ID, codeId)
        }
        val rc = RC_DONE_BASE + ((codeId and 0x7FFF).toInt())
        return PendingIntent.getActivity(
            context,
            rc,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /**
     * ListView 模板 PendingIntent：显式组件 + FLAG_MUTABLE（允许 fillInIntent 注入子项动作与 codeId，
     * 同时满足 Android 14+ 对可变 PendingIntent 必须显式指定组件的安全约束）。
     */
    fun listTemplatePendingIntent(context: Context, appWidgetId: Int): PendingIntent {
        val intent = Intent(context, WidgetTrampolineActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION
        }
        return PendingIntent.getActivity(
            context,
            RC_LIST_TEMPLATE_BASE + appWidgetId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
    }

    fun fillInOpenDetail(codeId: Long): Intent = Intent().apply {
        putExtra(EXTRA_TRAMPOLINE_ACTION, ACTION_OPEN_DETAIL)
        putExtra(EXTRA_CODE_ID, codeId)
    }

    fun fillInMarkDone(codeId: Long): Intent = Intent().apply {
        putExtra(EXTRA_TRAMPOLINE_ACTION, ACTION_MARK_DONE)
        putExtra(EXTRA_CODE_ID, codeId)
    }
}
