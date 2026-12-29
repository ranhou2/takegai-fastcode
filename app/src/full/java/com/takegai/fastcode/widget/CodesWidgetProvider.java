package com.takegai.fastcode.widget;

import android.content.Context;

import com.takegai.fastcode.R;

/**
 * 标准取件码组件（3×2，最多四行）。三种取件码组件的"主"入口：
 * 复制广播和 REFRESH 都注册在它这里，由基类统一处理。
 *
 * <p>绘制 / 取数 / 复制 / 透明度都在 {@link CodesWidgetBase}，这里只声明尺寸。</p>
 */
public class CodesWidgetProvider extends CodesWidgetBase {

    @Override
    int layoutId() {
        return R.layout.widget_codes;
    }

    @Override
    int rowCount() {
        return 4;
    }

    @Override
    int rootId() {
        return R.id.widget_codes_root;
    }

    @Override
    String widgetKey() {
        return WidgetPrefs.KEY_CODES;
    }

    /** 数据变了就调它：让桌面上四种取件码组件（含 20 格网格）全部立刻重画 */
    public static void refresh(Context context) {
        if (context == null) {
            return;
        }
        refreshAll(context);
        GridCodesWidgetProvider.refresh(context);
    }
}
