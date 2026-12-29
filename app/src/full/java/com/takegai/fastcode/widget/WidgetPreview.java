package com.takegai.fastcode.widget;

import android.content.Context;
import android.view.View;
import android.widget.RemoteViews;

/**
 * 开发期自测：把小组件的 RemoteViews 直接在应用里 inflate 成真实 View，
 * 这样不用把组件摆到桌面也能截图核对排版 / 数据 / 透明度。
 * 只经 PROBE 广播调用，正式界面不会走到这里。
 */
public final class WidgetPreview {

    public static final int STANDARD = 0;
    public static final int TINY = 1;
    public static final int BIG = 2;
    public static final int GRID = 3;
    public static final int ENTRY_ONE = 4;
    public static final int ENTRY_TWO = 5;
    public static final int MID = 6;
    public static final int ENTRY_FIVE = 7;

    private WidgetPreview() {
    }

    /** kind: 0 标准 / 1 单行 / 2 大面板 / 3 二十格 / 4 一个入口 / 5 两个入口 / 6 4×2 横板 / 7 五个入口。返回可以直接 addView 的真实视图 */
    public static View build(Context context, int kind) {
        RemoteViews remote;
        int sizeDp;
        // 入口组件要按真实的格子宽度预览，拉满屏宽会看不出 1×1 挤不挤
        int widthDp = 0;
        if (kind == GRID) {
            // 20 格组件有独立 provider，不走 CodesWidgetBase
            GridCodesWidgetProvider provider = new GridCodesWidgetProvider();
            remote = provider.buildForPreview(context);
            sizeDp = 660;
        } else if (kind == ENTRY_ONE) {
            remote = new EntryOneWidgetProvider().build(context, 0);
            sizeDp = 76;
            widthDp = 76;
        } else if (kind == ENTRY_TWO) {
            remote = new EntryTwoWidgetProvider().build(context, 0);
            sizeDp = 76;
            widthDp = 168;
        } else if (kind == ENTRY_FIVE) {
            // 5×1 拉满预览宽度，五个格子按真实比例均分
            remote = new EntryFiveWidgetProvider().build(context, 0);
            sizeDp = 76;
        } else {
            CodesWidgetBase provider;
            switch (kind) {
                case TINY:
                    provider = new TinyCodesWidgetProvider();
                    sizeDp = 96;
                    break;
                case BIG:
                    provider = new BigCodesWidgetProvider();
                    sizeDp = 340;
                    break;
                case MID:
                    provider = new MidCodesWidgetProvider();
                    sizeDp = 190;
                    break;
                case STANDARD:
                default:
                    provider = new CodesWidgetProvider();
                    sizeDp = 250;
                    break;
            }
            remote = provider.build(context, 0);
        }
        View view = remote.apply(context, null);
        // 宽度取屏宽减去预览盒的左右 padding(各 16dp)，避免右侧按钮被裁到屏幕外
        int screenW = context.getResources().getDisplayMetrics().widthPixels;
        float density = context.getResources().getDisplayMetrics().density;
        int w = widthDp > 0
                ? Math.round(widthDp * density)
                : screenW - Math.round(32 * density);
        int h = Math.round(sizeDp * density);
        view.setLayoutParams(new android.view.ViewGroup.LayoutParams(w, h));
        return view;
    }
}
