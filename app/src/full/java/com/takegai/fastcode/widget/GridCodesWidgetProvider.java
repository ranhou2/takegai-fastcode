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

import com.takegai.fastcode.M3;
import com.takegai.fastcode.UiToast;
import com.takegai.fastcode.R;
import com.takegai.fastcode.code.CodeMeta;
import com.takegai.fastcode.code.CodeStore;
import com.takegai.fastcode.code.PickupCode;

import java.util.ArrayList;
import java.util.List;

/**
 * 12 格取件码大组件：两列六行，每格显示「快递两字简称 + 码值」，一眼看全待取的件。
 *
 * <p>和另外三种组件的差别：</p>
 * <ul>
 *   <li>格子上排是快递两字简称（极兔 / 圆通 …），下排是码值；不摆地址和复制按钮，言简意赅。</li>
 *   <li>顺序完全跟随用户在首页长按拖出来的自定义顺序（{@link CodeStore#pendingFirst}），
 *       不做地址分组，拖成什么样这里就什么样。</li>
 *   <li>点任意一格标记已取，这一格消失、后面的码自动补位。</li>
 * </ul>
 *
 * <p>RemoteViews 不能动态增删，布局里预置 12 格（两列各 6），用不到的整格 {@code GONE} 收起。</p>
 */
public class GridCodesWidgetProvider extends AppWidgetProvider {

    private static final int MAX = 12;
    private static final String ACTION_TAKE = "com.takegai.fastcode.widget.COPY";
    private static final String ACTION_REFRESH = "com.takegai.fastcode.widget.REFRESH";
    private static final String EXTRA_CODE = "code";

    @Override
    public void onReceive(Context context, Intent intent) {
        super.onReceive(context, intent);
        String action = intent == null ? null : intent.getAction();
        if (ACTION_TAKE.equals(action)) {
            String code = intent.getStringExtra(EXTRA_CODE);
            if (code != null && code.length() > 0) {
                CodeStore.setTaken(context, code, true);
                UiToast.show(context, context.getString(R.string.widget_codes_taken, code));
            }
        } else if (ACTION_REFRESH.equals(action)) {
            AppWidgetManager mgr = AppWidgetManager.getInstance(context);
            int[] ids = mgr.getAppWidgetIds(new ComponentName(context, GridCodesWidgetProvider.class));
            if (ids != null && ids.length > 0) {
                onUpdate(context, mgr, ids);
            }
        }
    }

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
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_codes_grid);

        // 大圆角背景 + 透明度，和另外三种组件统一
        views.setInt(R.id.widget_grid_root, "setBackgroundResource",
                WidgetPrefs.backgroundResId(context, WidgetPrefs.KEY_CODES_GRID));
        boolean darkBg = WidgetPrefs.isDarkTint(context, WidgetPrefs.KEY_CODES_GRID);
        int primary = M3.color(darkBg, M3.ON_SURFACE);
        int accent = M3.color(darkBg, M3.PRIMARY);

        // 只取未取的码，完全按用户拖出来的保存顺序（pendingFirst 保持相对顺序、已取沉底）
        List<PickupCode> pending = new ArrayList<PickupCode>();
        for (PickupCode item : CodeStore.pendingFirst(context)) {
            if (!item.taken) {
                pending.add(item);
            }
        }
        views.setTextViewText(R.id.widget_grid_count,
                context.getString(R.string.widget_codes_count, pending.size()));
        views.setTextColor(R.id.widget_grid_count, accent);

        // 标题栏点一下也进排序页
        Intent sortHead = new Intent(context, com.takegai.fastcode.SortActivity.class);
        views.setOnClickPendingIntent(R.id.widget_grid_header,
                PendingIntent.getActivity(context, 9001, sortHead, pendingFlags()));

        for (int i = 0; i < MAX; i++) {
            int cell = cellId(context, "widget_grid_cell_" + i);
            if (cell == 0) {
                continue;
            }
            if (i >= pending.size()) {
                views.setViewVisibility(cell, View.GONE);
                continue;
            }
            views.setViewVisibility(cell, View.VISIBLE);
            PickupCode item = pending.get(i);
            // 上排：快递两字简称（极兔 / 圆通 …）；没有快递信息就显示「取件」
            String shortName = CodeMeta.courierShort(item.courier);
            if (shortName.length() == 0) {
                shortName = context.getString(R.string.widget_grid_no_courier);
            }
            views.setTextViewText(cellId(context, "widget_grid_courier_" + i), shortName);
            views.setTextColor(cellId(context, "widget_grid_courier_" + i), accent);
            views.setTextViewText(cellId(context, "widget_grid_code_" + i), item.code);
            views.setTextColor(cellId(context, "widget_grid_code_" + i), primary);
            // 格子底板跟着底色主题切，墨黑底下不能用浅底板（会浅底白字看不清）
            views.setInt(cell, "setBackgroundResource", darkBg
                    ? R.drawable.bg_grid_cell_dark : R.drawable.bg_grid_cell);

            // 左侧码值区：打开排序页（RemoteViews 无法长按拖动，进应用内长按拖）
            Intent sort = new Intent(context, com.takegai.fastcode.SortActivity.class);
            PendingIntent sortPi = PendingIntent.getActivity(context,
                    widgetId * 100 + i, sort, pendingFlags());
            views.setOnClickPendingIntent(cellId(context, "widget_grid_tap_" + i), sortPi);

            // 右侧「已取」按钮：标记已取，这一行消失、后面顶上
            Intent take = new Intent(context, GridCodesWidgetProvider.class);
            take.setAction(ACTION_TAKE);
            // 精确投递给自己：COPY 广播别的取件码组件也注册了，不 setComponent 会到处弹 toast
            take.setComponent(new ComponentName(context, GridCodesWidgetProvider.class));
            take.putExtra(EXTRA_CODE, pending.get(i).code);
            take.setData(android.net.Uri.parse("grid:" + widgetId + ":" + i));
            PendingIntent takePi = PendingIntent.getBroadcast(context,
                    widgetId * 100 + i, take, pendingFlags());
            views.setOnClickPendingIntent(cellId(context, "widget_grid_take_" + i), takePi);
        }
        return views;
    }

    /** 预览专用：和 onUpdate 走同一套 build，只是 widgetId 传 0 */
    RemoteViews buildForPreview(Context context) {
        return build(context, 0);
    }

    private static int cellId(Context c, String name) {
        return c.getResources().getIdentifier(name, "id", c.getPackageName());
    }

    private static int pendingFlags() {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return flags;
    }

    /** 数据变了刷新它（CodeStore.save 会通知，这里给外部一个显式入口） */
    public static void refresh(Context context) {
        if (context == null) {
            return;
        }
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        int[] ids = manager.getAppWidgetIds(new ComponentName(context, GridCodesWidgetProvider.class));
        if (ids == null || ids.length == 0) {
            return;
        }
        Intent intent = new Intent(context, GridCodesWidgetProvider.class);
        intent.setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE);
        intent.putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids);
        context.sendBroadcast(intent);
    }
}
