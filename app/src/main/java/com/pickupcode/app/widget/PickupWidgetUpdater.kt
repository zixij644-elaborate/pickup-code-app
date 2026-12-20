package com.pickupcode.app.widget

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import com.pickupcode.app.App
import com.pickupcode.app.R
import com.pickupcode.app.data.AppDatabase
import com.pickupcode.app.preferences.AppPreferences
import com.pickupcode.app.widget.PickupWidgetFormatter.ThemeOverride
import com.pickupcode.app.widget.PickupWidgetFormatter.WidgetCodeItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 桌面卡片统一刷新与固定管理入口：
 * - 未添加任何桌面卡片时零开销直接返回；
 * - 数据变更/主题切换时做短合并（80ms），避免同屏识别多码时连发多次 IPC；
 * - 统一渲染「待取列表卡（4×2）」与「极简摘要卡（2×2）」。
 */
object PickupWidgetUpdater {

    private const val TAG = "PickupWidgetUpdater"
    private const val COALESCE_DELAY_MS = 80L

    private val lock = Any()
    private var pendingJob: Job? = null

    /** 返回当前已添加到桌面的小组件总数（两类规格合计）。 */
    fun countInstalledWidgets(context: Context): Int = try {
        val manager = AppWidgetManager.getInstance(context)
        val listCount = manager.getAppWidgetIds(
            ComponentName(context, PickupListWidgetProvider::class.java)
        ).size
        val compactCount = manager.getAppWidgetIds(
            ComponentName(context, PickupCompactWidgetProvider::class.java)
        ).size
        listCount + compactCount
    } catch (e: Exception) {
        Log.w(TAG, "查询已添加桌面卡片数量失败", e)
        0
    }

    /** 触发全部桌面卡片异步刷新（数据入库/改码/已取/恢复/删记录/切主题后调用）。 */
    fun requestUpdate(context: Context) {
        val appCtx = context.applicationContext
        if (countInstalledWidgets(appCtx) == 0) return
        synchronized(lock) {
            pendingJob?.cancel()
            pendingJob = App.appScope.launch(Dispatchers.IO) {
                delay(COALESCE_DELAY_MS)
                refreshAllSync(appCtx)
            }
        }
    }

    /** 立即在 IO 线程刷新所有已安装的桌面卡片。 */
    suspend fun refreshAllSync(context: Context) {
        val appCtx = context.applicationContext
        try {
            val manager = AppWidgetManager.getInstance(appCtx)
            val listIds = manager.getAppWidgetIds(
                ComponentName(appCtx, PickupListWidgetProvider::class.java)
            )
            val compactIds = manager.getAppWidgetIds(
                ComponentName(appCtx, PickupCompactWidgetProvider::class.java)
            )
            if (listIds.isEmpty() && compactIds.isEmpty()) return

            val records = AppDatabase.getInstance(appCtx).repository.getActiveSnapshot()
            val items = PickupWidgetFormatter.toWidgetItems(records)
            val theme = PickupWidgetFormatter.resolveThemeOverride(AppPreferences.getDarkMode(appCtx))

            if (listIds.isNotEmpty()) {
                updateListWidgets(appCtx, manager, listIds, items.size, theme, notifyDataChanged = true)
            }
            if (compactIds.isNotEmpty()) {
                updateCompactWidgets(appCtx, manager, compactIds, items, theme)
            }
        } catch (e: Exception) {
            Log.w(TAG, "刷新桌面卡片失败", e)
        }
    }

    suspend fun updateListIds(context: Context, appWidgetIds: IntArray, notifyDataChanged: Boolean = true) {
        if (appWidgetIds.isEmpty()) return
        val appCtx = context.applicationContext
        try {
            val manager = AppWidgetManager.getInstance(appCtx)
            val records = AppDatabase.getInstance(appCtx).repository.getActiveSnapshot()
            val items = PickupWidgetFormatter.toWidgetItems(records)
            val theme = PickupWidgetFormatter.resolveThemeOverride(AppPreferences.getDarkMode(appCtx))
            updateListWidgets(appCtx, manager, appWidgetIds, items.size, theme, notifyDataChanged)
        } catch (e: Exception) {
            Log.w(TAG, "更新待取列表卡片失败", e)
        }
    }

    suspend fun updateCompactIds(context: Context, appWidgetIds: IntArray) {
        if (appWidgetIds.isEmpty()) return
        val appCtx = context.applicationContext
        try {
            val manager = AppWidgetManager.getInstance(appCtx)
            val records = AppDatabase.getInstance(appCtx).repository.getActiveSnapshot()
            val items = PickupWidgetFormatter.toWidgetItems(records)
            val theme = PickupWidgetFormatter.resolveThemeOverride(AppPreferences.getDarkMode(appCtx))
            updateCompactWidgets(appCtx, manager, appWidgetIds, items, theme)
        } catch (e: Exception) {
            Log.w(TAG, "更新极简摘要卡片失败", e)
        }
    }

    /**
     * 一键固定小组件到桌面（Android 8.0+ / minSdk 26）。
     * @return true 表示系统已接管固定流程；false 表示当前桌面不支持，调用方应给出手动添加指引。
     */
    fun requestPinWidget(
        context: Context,
        providerClass: Class<out AppWidgetProvider>
    ): Boolean = try {
        val manager = AppWidgetManager.getInstance(context)
        if (!manager.isRequestPinAppWidgetSupported) {
            false
        } else {
            val provider = ComponentName(context, providerClass)
            manager.requestPinAppWidget(provider, null, null)
        }
    } catch (e: Exception) {
        Log.w(TAG, "请求固定桌面卡片失败", e)
        false
    }

    // minSdk=26 需使用 RemoteViewsService + setRemoteAdapter/notifyAppWidgetViewDataChanged 兼容 Android 8~11
    @Suppress("DEPRECATION")
    private fun updateListWidgets(
        context: Context,
        manager: AppWidgetManager,
        appWidgetIds: IntArray,
        activeCount: Int,
        theme: ThemeOverride,
        notifyDataChanged: Boolean
    ) {
        val palette = PickupWidgetTheme.palette(context, theme)
        val badgeText = PickupWidgetFormatter.formatCountBadge(activeCount)

        for (appWidgetId in appWidgetIds) {
            val views = RemoteViews(context.packageName, R.layout.widget_pickup_list)

            // 数量徽标
            if (badgeText != null) {
                views.setViewVisibility(R.id.widget_count_badge, View.VISIBLE)
                views.setTextViewText(R.id.widget_count_badge, badgeText)
            } else {
                views.setViewVisibility(R.id.widget_count_badge, View.GONE)
            }

            // 根据卡片当前宽度自适应：宽卡展示三家身份码直达，窄卡收拢为单图标
            val minWidthDp = manager.getAppWidgetOptions(appWidgetId)
                ?.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 0) ?: 0
            val wide = PickupWidgetFormatter.useWideIdentityBar(minWidthDp)
            views.setViewVisibility(R.id.widget_identity_group, if (wide) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.widget_btn_identity, if (wide) View.GONE else View.VISIBLE)

            // 绑定顶栏与空态点击事件
            val openHome = PickupWidgetIntents.openHomePendingIntent(context)
            views.setOnClickPendingIntent(R.id.widget_header_open, openHome)
            views.setOnClickPendingIntent(R.id.widget_empty, openHome)
            views.setOnClickPendingIntent(
                R.id.widget_btn_add,
                PickupWidgetIntents.openManualPendingIntent(context)
            )
            views.setOnClickPendingIntent(
                R.id.widget_btn_identity,
                PickupWidgetIntents.openIdentityScreenPendingIntent(context)
            )
            views.setOnClickPendingIntent(
                R.id.widget_btn_taobao,
                PickupWidgetIntents.openIdentityPlatformPendingIntent(context, PickupWidgetIntents.PLATFORM_TAOBAO)
            )
            views.setOnClickPendingIntent(
                R.id.widget_btn_cainiao,
                PickupWidgetIntents.openIdentityPlatformPendingIntent(context, PickupWidgetIntents.PLATFORM_CAINIAO)
            )
            views.setOnClickPendingIntent(
                R.id.widget_btn_pinduoduo,
                PickupWidgetIntents.openIdentityPlatformPendingIntent(context, PickupWidgetIntents.PLATFORM_PINDUODUO)
            )

            // 绑定可滚动列表适配器与空态视图
            val serviceIntent = Intent(context, PickupListWidgetService::class.java).apply {
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId)
                data = Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
            }
            views.setRemoteAdapter(R.id.widget_list, serviceIntent)
            views.setEmptyView(R.id.widget_list, R.id.widget_empty)
            views.setPendingIntentTemplate(
                R.id.widget_list,
                PickupWidgetIntents.listTemplatePendingIntent(context, appWidgetId)
            )

            PickupWidgetTheme.applyListRoot(views, palette)
            manager.updateAppWidget(appWidgetId, views)
        }

        if (notifyDataChanged) {
            manager.notifyAppWidgetViewDataChanged(appWidgetIds, R.id.widget_list)
        }
    }

    private fun updateCompactWidgets(
        context: Context,
        manager: AppWidgetManager,
        appWidgetIds: IntArray,
        items: List<WidgetCodeItem>,
        theme: ThemeOverride
    ) {
        val palette = PickupWidgetTheme.palette(context, theme)
        val badgeText = PickupWidgetFormatter.formatCountBadge(items.size)

        for (appWidgetId in appWidgetIds) {
            val views = RemoteViews(context.packageName, R.layout.widget_pickup_compact)

            // 顶栏
            views.setTextViewText(R.id.widget_compact_title, if (items.isEmpty()) "码上闪记" else "待取")
            if (badgeText != null) {
                views.setViewVisibility(R.id.widget_compact_count, View.VISIBLE)
                views.setTextViewText(R.id.widget_compact_count, badgeText)
            } else {
                views.setViewVisibility(R.id.widget_compact_count, View.GONE)
            }

            val openHome = PickupWidgetIntents.openHomePendingIntent(context)
            views.setOnClickPendingIntent(R.id.widget_compact_header, openHome)
            views.setOnClickPendingIntent(
                R.id.widget_compact_identity,
                PickupWidgetIntents.openIdentityScreenPendingIntent(context)
            )
            views.setOnClickPendingIntent(
                R.id.widget_compact_add,
                PickupWidgetIntents.openManualPendingIntent(context)
            )

            // 内容区三态：空态 / 单条焦点 / 多条紧凑（最新 2 条 + 剩余数量）
            when (items.size) {
                0 -> {
                    views.setViewVisibility(R.id.widget_compact_empty, View.VISIBLE)
                    views.setViewVisibility(R.id.widget_compact_single, View.GONE)
                    views.setViewVisibility(R.id.widget_compact_multi, View.GONE)
                    views.setOnClickPendingIntent(R.id.widget_compact_empty, openHome)
                }

                1 -> {
                    val only = items[0]
                    views.setViewVisibility(R.id.widget_compact_empty, View.GONE)
                    views.setViewVisibility(R.id.widget_compact_single, View.VISIBLE)
                    views.setViewVisibility(R.id.widget_compact_multi, View.GONE)

                    views.setImageViewResource(
                        R.id.widget_compact_single_bar,
                        PickupWidgetTheme.typeBarDrawable(only.kind)
                    )
                    views.setTextViewText(R.id.widget_compact_single_code, only.code)
                    views.setTextViewText(R.id.widget_compact_single_sub, only.subtitle)
                    views.setOnClickPendingIntent(
                        R.id.widget_compact_single,
                        PickupWidgetIntents.openDetailPendingIntent(context, only.id)
                    )
                    views.setOnClickPendingIntent(
                        R.id.widget_compact_single_done,
                        PickupWidgetIntents.markDonePendingIntent(context, only.id)
                    )
                }

                else -> {
                    val first = items[0]
                    val second = items[1]
                    views.setViewVisibility(R.id.widget_compact_empty, View.GONE)
                    views.setViewVisibility(R.id.widget_compact_single, View.GONE)
                    views.setViewVisibility(R.id.widget_compact_multi, View.VISIBLE)

                    views.setImageViewResource(
                        R.id.widget_compact_row1_bar,
                        PickupWidgetTheme.typeBarDrawable(first.kind)
                    )
                    views.setTextViewText(R.id.widget_compact_row1_code, first.code)
                    views.setTextViewText(R.id.widget_compact_row1_sub, first.subtitle)
                    views.setOnClickPendingIntent(
                        R.id.widget_compact_row1,
                        PickupWidgetIntents.openDetailPendingIntent(context, first.id)
                    )

                    views.setImageViewResource(
                        R.id.widget_compact_row2_bar,
                        PickupWidgetTheme.typeBarDrawable(second.kind)
                    )
                    views.setTextViewText(R.id.widget_compact_row2_code, second.code)
                    views.setTextViewText(R.id.widget_compact_row2_sub, second.subtitle)
                    views.setOnClickPendingIntent(
                        R.id.widget_compact_row2,
                        PickupWidgetIntents.openDetailPendingIntent(context, second.id)
                    )

                    val moreHint = PickupWidgetFormatter.formatMoreHint(items.size, shownCount = 2)
                    if (moreHint != null) {
                        views.setViewVisibility(R.id.widget_compact_more, View.VISIBLE)
                        views.setTextViewText(R.id.widget_compact_more, moreHint)
                        views.setOnClickPendingIntent(R.id.widget_compact_more, openHome)
                    } else {
                        views.setViewVisibility(R.id.widget_compact_more, View.GONE)
                    }
                }
            }

            PickupWidgetTheme.applyCompactRoot(views, palette)
            manager.updateAppWidget(appWidgetId, views)
        }
    }
}
