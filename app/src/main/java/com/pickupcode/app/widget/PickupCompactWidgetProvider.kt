package com.pickupcode.app.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.os.Bundle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 桌面卡片（2×2 紧凑摘要）：展示待取数量与最新 1~2 条码，支持快捷进入身份码与手动录入。
 */
class PickupCompactWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        if (appWidgetIds.isEmpty()) return
        runAsyncUpdate(context) {
            PickupWidgetUpdater.updateCompactIds(context, appWidgetIds)
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        runAsyncUpdate(context) {
            PickupWidgetUpdater.updateCompactIds(context, intArrayOf(appWidgetId))
        }
    }

    private fun runAsyncUpdate(context: Context, block: suspend () -> Unit) {
        val pending = goAsync()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch {
            try {
                withTimeoutOrNull(8000L) { block() }
            } finally {
                pending.finish()
                scope.cancel()
            }
        }
    }
}
