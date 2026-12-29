package com.takegai.fastcode.widget;

import android.content.Context;

/** 首页改了顺序/显示之后，让桌面上的两个组件立刻重画一次 */
public final class WidgetRefresh {

    private WidgetRefresh() {
    }

    public static void update(Context context) {
        BaseWidgetProvider.refreshAll(context);
    }
}