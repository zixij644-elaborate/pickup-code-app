package com.pickupcode.app.widget

import android.content.Context
import android.content.Intent
import android.os.Binder
import android.util.Log
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import com.pickupcode.app.R
import com.pickupcode.app.data.AppDatabase
import com.pickupcode.app.preferences.AppPreferences
import com.pickupcode.app.widget.PickupWidgetFormatter.ThemeOverride
import com.pickupcode.app.widget.PickupWidgetFormatter.WidgetCodeItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

/**
 * 待取列表桌面卡片的 RemoteViewsService：为 ListView 提供可滚动的待取码卡片条目。
 */
class PickupListWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory =
        PickupListViewsFactory(applicationContext)
}

private class PickupListViewsFactory(
    private val context: Context
) : RemoteViewsService.RemoteViewsFactory {

    @Volatile
    private var items: List<WidgetCodeItem> = emptyList()

    @Volatile
    private var themeOverride: ThemeOverride = ThemeOverride.SYSTEM

    override fun onCreate() = Unit

    override fun onDataSetChanged() {
        val identity = Binder.clearCallingIdentity()
        try {
            val (loaded, mode) = runBlocking(Dispatchers.IO) {
                val repo = AppDatabase.getInstance(context).repository
                val records = repo.getActiveSnapshot()
                val darkMode = AppPreferences.getDarkMode(context)
                PickupWidgetFormatter.toWidgetItems(records) to
                    PickupWidgetFormatter.resolveThemeOverride(darkMode)
            }
            items = loaded
            themeOverride = mode
        } catch (e: Exception) {
            Log.w(TAG, "加载桌面卡片列表失败", e)
        } finally {
            Binder.restoreCallingIdentity(identity)
        }
    }

    override fun onDestroy() {
        items = emptyList()
    }

    override fun getCount(): Int = items.size

    override fun getViewAt(position: Int): RemoteViews {
        val current = items.getOrNull(position)
            ?: return RemoteViews(context.packageName, R.layout.widget_pickup_list_item)
        val views = RemoteViews(context.packageName, R.layout.widget_pickup_list_item)
        val palette = PickupWidgetTheme.palette(context, themeOverride)

        views.setImageViewResource(R.id.widget_item_bar, PickupWidgetTheme.typeBarDrawable(current.kind))
        views.setTextViewText(R.id.widget_item_code, current.code)
        views.setTextViewText(R.id.widget_item_type, current.typeLabel)
        views.setTextColor(
            R.id.widget_item_type,
            PickupWidgetTheme.typeTextColor(context, current.kind, palette)
        )
        views.setTextViewText(R.id.widget_item_subtitle, current.subtitle)

        PickupWidgetTheme.applyListItem(views, palette)

        // 中间内容区点击 → 直达该码详情页；右侧 ✓ 点击 → 静默标记已取
        views.setOnClickFillInIntent(R.id.widget_item_content, PickupWidgetIntents.fillInOpenDetail(current.id))
        views.setOnClickFillInIntent(R.id.widget_item_done, PickupWidgetIntents.fillInMarkDone(current.id))
        return views
    }

    override fun getLoadingView(): RemoteViews? = null

    override fun getViewTypeCount(): Int = 1

    override fun getItemId(position: Int): Long = items.getOrNull(position)?.id ?: position.toLong()

    override fun hasStableIds(): Boolean = true

    companion object {
        private const val TAG = "PickupListViewsFactory"
    }
}
