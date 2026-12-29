package com.takegai.fastcode.widget;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.view.View;
import android.widget.RemoteViews;

import com.takegai.fastcode.JumpManager;
import com.takegai.fastcode.M3;
import com.takegai.fastcode.QuickJumpActivity;

import java.util.List;

/**
 * 各尺寸入口组件共用的一套绘制逻辑。
 *
 * <p>约束：</p>
 * <ul>
 *   <li>updatePeriodMillis = 0（见 res/xml/widget_info_*.xml），系统只在添加 / 尺寸变化 /
 *       我们主动刷新时调用，零定时唤醒。</li>
 *   <li>点击走 PendingIntent.getActivity → {@link QuickJumpActivity}（透明跳板）→ 目标 App，
 *       不会打开「取件快码」自己的界面。</li>
 *   <li>格子数固定（RemoteViews 不能动态增删），用不到的格子 {@code View.GONE} 收起来，
 *       所以入口少于格子数时是"少几个格子"，不会留空框。</li>
 * </ul>
 */
abstract class BaseWidgetProvider extends AppWidgetProvider {

    /** 布局里预置了几个格子 */
    abstract int cellCount();

    abstract int layoutId();

    /** 第 i 个格子的图标 / 文字 / 容器 */
    abstract int iconId(int index);

    abstract int labelId(int index);

    abstract int cellId(int index);

    /** 根布局 id：接 WidgetPrefs 的「底色 × 透明度」，与取件码小组件同一套外观 */
    abstract int rootId();

    /** 这类组件的存档 key：每个组件一份独立外观配置 */
    abstract String widgetKey();

    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] widgetIds) {
        if (widgetIds == null) {
            return;
        }
        for (int widgetId : widgetIds) {
            manager.updateAppWidget(widgetId, build(context, widgetId));
        }
    }

    RemoteViews build(Context context, int widgetId) {
        RemoteViews views = new RemoteViews(context.getPackageName(), layoutId());
        // 背景与文字颜色跟取件码小组件同一套：底色 × 透明度可选，深底自动换浅字。
        // 以前入口类是 XML 静态白卡——用户在码组件上调好的外观，到入口组件上全丢
        views.setInt(rootId(), "setBackgroundResource", WidgetPrefs.backgroundResId(context, widgetKey()));
        boolean darkBg = WidgetPrefs.isDarkTint(context, widgetKey());
        int labelColor = M3.color(darkBg, M3.ON_SURFACE);
        List<JumpManager.Entry> entries = WidgetEntries.visible(context);

        for (int i = 0; i < cellCount(); i++) {
            if (i >= entries.size()) {
                views.setViewVisibility(cellId(i), View.GONE);
                continue;
            }
            views.setViewVisibility(cellId(i), View.VISIBLE);

            JumpManager.Entry entry = entries.get(i);
            // 圆角方块图标，全部现画（见 WidgetIcon），不再引用圆形 PNG
            views.setImageViewBitmap(iconId(i), WidgetIcon.of(context, entry));
            views.setTextViewText(labelId(i), context.getString(WidgetEntries.labelRes(entry)));
            views.setTextColor(labelId(i), labelColor);

            PendingIntent pending = click(context, widgetId * 10 + i, JumpManager.keyOf(entry));
            views.setOnClickPendingIntent(iconId(i), pending);
            views.setOnClickPendingIntent(labelId(i), pending);
            // 整格也能点：1×1 里只有 30dp 的图标可点的话，指尖落在旁边空白就没反应
            views.setOnClickPendingIntent(cellId(i), pending);
        }
        return views;
    }

    private static PendingIntent click(Context context, int requestCode, String entryKey) {
        Intent intent = new Intent(context, QuickJumpActivity.class);
        intent.setAction(QuickJumpActivity.ACTION_JUMP);
        intent.putExtra(QuickJumpActivity.EXTRA_ENTRY, entryKey);

        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            // 内容固定，声明不可变（Android 12+ 强制要求）
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return PendingIntent.getActivity(context, requestCode, intent, flags);
    }

    /** 首页「+」改完顺序/显示后，让桌面上的组件立刻重画 */
    static void refresh(Context context, Class<? extends AppWidgetProvider> provider) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        ComponentName name = new ComponentName(context, provider);
        int[] ids = manager.getAppWidgetIds(name);
        if (ids == null || ids.length == 0) {
            return;
        }
        Intent intent = new Intent(context, provider);
        intent.setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE);
        intent.putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids);
        context.sendBroadcast(intent);
    }

    /** 五种尺寸一起刷新 */
    static void refreshAll(Context context) {
        refresh(context, SmallWidgetProvider.class);
        refresh(context, LargeWidgetProvider.class);
        refresh(context, EntryOneWidgetProvider.class);
        refresh(context, EntryTwoWidgetProvider.class);
        refresh(context, EntryFiveWidgetProvider.class);
    }
}
