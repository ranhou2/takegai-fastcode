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
import com.takegai.fastcode.code.CodeStore;
import com.takegai.fastcode.code.PickupCode;

import java.util.ArrayList;
import java.util.List;

/**
 * 取件码小组件的共用基类：三种尺寸（单行 / 4 行 / 6 行）只差布局和行数，
 * 取数、标记已取、透明度、刷新全部在这里做一遍。
 *
 * <p>2.8.2：按钮从「复制」改成「已取」——桌面上看到码、取完顺手点一下就划掉，
 * 比复制更常用；复制仍可在应用内点卡片。action 字符串沿用 widget.COPY，
 * 省得动 manifest 的 intent-filter，但语义改成标记已取。</p>
 *
 * <p>行控件用 {@code getIdentifier("widget_code_"+i, ...)} 动态定位，
 * 所以每个布局只要按 widget_code_0 / widget_code_1 … 命名，行数由子类给，
 * 不用在代码里写死三套 ID 数组。</p>
 */
abstract class CodesWidgetBase extends AppWidgetProvider {

    static final String ACTION_TAKE = "com.takegai.fastcode.widget.COPY";
    static final String ACTION_REFRESH = "com.takegai.fastcode.widget.REFRESH";
    private static final String EXTRA_CODE = "code";

    /** 布局资源 */
    abstract int layoutId();
    /** 最多几行 */
    abstract int rowCount();
    /** 根容器 id（背景透明度设在这里） */
    abstract int rootId();

    /** 这类组件的存档 key：每个组件一份独立外观配置 */
    abstract String widgetKey();

    @Override
    public void onReceive(Context context, Intent intent) {
        super.onReceive(context, intent);
        String action = intent == null ? null : intent.getAction();
        if (ACTION_TAKE.equals(action)) {
            String code = intent.getStringExtra(EXTRA_CODE);
            if (code != null && code.length() > 0) {
                // 标记已取：CodeStore.save() 内部会刷新桌面所有取件码组件，
                // 这一条立刻消失，后面没取的自动顶上来
                CodeStore.setTaken(context, code, true);
                UiToast.show(context, context.getString(R.string.widget_codes_taken, code));
            }
        } else if (ACTION_REFRESH.equals(action)) {
            refreshAll(context);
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
        RemoteViews views = new RemoteViews(context.getPackageName(), layoutId());

        // 背景：按「底色 × 透明度」选一张大圆角 drawable。
        // 不能用 setBackgroundColor——它会把圆角 shape 覆盖成方角（2.8.1 修）。
        views.setInt(rootId(), "setBackgroundResource", WidgetPrefs.backgroundResId(context, widgetKey()));

        // 墨黑底色要用浅字，浅底色用深字；否则调成深色背景后原本文字会糊成一片
        boolean darkBg = WidgetPrefs.isDarkTint(context, widgetKey());
        int primary = M3.color(darkBg, M3.ON_SURFACE);
        int secondary = M3.color(darkBg, M3.ON_SURFACE_VARIANT);
        int accent = M3.color(darkBg, M3.PRIMARY);
        setTextColorIfPresent(views, context, "widget_codes_title", primary);
        setTextColorIfPresent(views, context, "widget_codes_count", accent);
        setTextColorIfPresent(views, context, "widget_codes_empty", secondary);

        // 只有待取的码；已取的不摆到桌面上
        // 按地址分组：同一个驿站的码排在一起，没取的在前、已取的沉底
        List<PickupCode> pending = new ArrayList<PickupCode>();
        for (PickupCode item : CodeStore.pendingGroupedByAddress(context)) {
            if (!item.taken) {
                pending.add(item);
            }
        }
        views.setTextViewText(id(context, "widget_codes_count"),
                context.getString(R.string.widget_codes_count, pending.size()));

        // 标题栏点一下打开应用
        Intent open = new Intent(context, com.takegai.fastcode.MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        views.setOnClickPendingIntent(id(context, "widget_codes_header"),
                PendingIntent.getActivity(context, 1, open, pendingFlags()));

        int count = rowCount();
        for (int i = 0; i < count; i++) {
            int row = id(context, "widget_row_" + i);
            if (row == 0) {
                continue;
            }
            if (i >= pending.size()) {
                views.setViewVisibility(row, View.GONE);
                continue;
            }
            views.setViewVisibility(row, View.VISIBLE);
            PickupCode item = pending.get(i);
            views.setTextViewText(id(context, "widget_code_" + i), item.code);
            setTextColorIfPresent(views, context, "widget_code_" + i, primary);
            setTextColorIfPresent(views, context, "widget_take_" + i, accent);

            String meta = metaOf(item);
            int metaId = id(context, "widget_meta_" + i);
            if (meta.length() > 0 && metaId != 0) {
                views.setViewVisibility(metaId, View.VISIBLE);
                views.setTextViewText(metaId, meta);
                views.setTextColor(metaId, secondary);
            } else if (metaId != 0) {
                views.setViewVisibility(metaId, View.GONE);
            }

            // 已取：requestCode 按组件+行号区分，否则多行会被当成同一个覆盖。
            // 点整行或「已取」按钮都标记已取，这一条随即从桌面消失
            Intent take = new Intent(context, CodesWidgetProvider.class);
            take.setAction(ACTION_TAKE);
            // 精确投递：20 格组件也收这条 action，不指定组件会两边各弹一次 toast
            take.setComponent(new ComponentName(context, CodesWidgetProvider.class));
            take.putExtra(EXTRA_CODE, item.code);
            take.setData(android.net.Uri.parse("code:" + widgetId + ":" + i));
            PendingIntent pi = PendingIntent.getBroadcast(context,
                    widgetId * 100 + ordinal() * 10 + i, take, pendingFlags());
            int codeId = id(context, "widget_code_" + i);
            int takeId = id(context, "widget_take_" + i);
            if (codeId != 0) {
                views.setOnClickPendingIntent(codeId, pi);
            }
            if (takeId != 0) {
                views.setOnClickPendingIntent(takeId, pi);
            }
        }

        int emptyId = id(context, "widget_codes_empty");
        if (emptyId != 0) {
            views.setViewVisibility(emptyId, pending.isEmpty() ? View.VISIBLE : View.GONE);
        }
        return views;
    }

    /** 子类的固定序号，用来给 PendingIntent 的 requestCode 错开 */
    int ordinal() {
        return 0;
    }

    private static int id(Context c, String name) {
        return c.getResources().getIdentifier(name, "id", c.getPackageName());
    }

    /** 控件存在才设字色：tiny 布局没有某些 id，避免 RemoteViews 抛异常 */
    private static void setTextColorIfPresent(RemoteViews views, Context c, String name, int color) {
        int viewId = id(c, name);
        if (viewId != 0) {
            views.setTextColor(viewId, color);
        }
    }

    /** 副标题：快递公司 · 取件点 · 地址，哪个有写哪个。地址放最后，方便跑驿站时认地方 */
    private static String metaOf(PickupCode item) {
        StringBuilder sb = new StringBuilder();
        if (item.courier != null && item.courier.length() > 0) {
            sb.append(item.courier);
        }
        if (item.place != null && item.place.length() > 0) {
            if (sb.length() > 0) {
                sb.append(" · ");
            }
            sb.append(item.place);
        }
        String addr = !android.text.TextUtils.isEmpty(item.addrLabel)
                ? item.addrLabel : item.address;
        if (!android.text.TextUtils.isEmpty(addr)) {
            if (sb.length() > 0) {
                sb.append(" · ");
            }
            sb.append(addr);
        }
        return sb.toString();
    }

    private static int pendingFlags() {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return flags;
    }

    /** 各种尺寸一起刷新 */
    static void refreshAll(Context context) {
        refresh(context, CodesWidgetProvider.class);
        refresh(context, TinyCodesWidgetProvider.class);
        refresh(context, BigCodesWidgetProvider.class);
        refresh(context, MidCodesWidgetProvider.class);
    }

    private static void refresh(Context context, Class<? extends AppWidgetProvider> provider) {
        AppWidgetManager manager = AppWidgetManager.getInstance(context);
        int[] ids = manager.getAppWidgetIds(new ComponentName(context, provider));
        if (ids == null || ids.length == 0) {
            return;
        }
        Intent intent = new Intent(context, provider);
        intent.setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE);
        intent.putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids);
        context.sendBroadcast(intent);
    }
}
