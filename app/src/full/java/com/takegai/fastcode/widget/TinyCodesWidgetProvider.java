package com.takegai.fastcode.widget;

import com.takegai.fastcode.R;

/**
 * 单行取件码组件（2×1）：桌面上只摆最近一条待取的码，字大、一眼看清、点一下复制。
 *
 * <p>适合空间紧张、只关心"下一个要取的码"的人。绘制逻辑全在 {@link CodesWidgetBase}。</p>
 */
public class TinyCodesWidgetProvider extends CodesWidgetBase {

    @Override
    int layoutId() {
        return R.layout.widget_codes_tiny;
    }

    @Override
    int rowCount() {
        return 1;
    }

    @Override
    int rootId() {
        return R.id.widget_tiny_root;
    }

    @Override
    String widgetKey() {
        return WidgetPrefs.KEY_CODES_TINY;
    }

    @Override
    int ordinal() {
        return 1;
    }
}
