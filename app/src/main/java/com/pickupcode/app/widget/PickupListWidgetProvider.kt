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
 * 桌面卡片（4×2 可缩放）：滚动展示全部待取码，支持直接标记已取、点击直达详情、顶栏快捷身份码与手动录入。
 */
class PickupListWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        if (appWidgetIds.isEmpty()) return
        runAsyncUpdate(context) {
            PickupWidgetUpdater.updateListIds(context, appWidgetIds, notifyDataChanged = true)
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        runAsyncUpdate(context) {
            PickupWidgetUpdater.updateListIds(context, intArrayOf(appWidgetId), notifyDataChanged = false)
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
