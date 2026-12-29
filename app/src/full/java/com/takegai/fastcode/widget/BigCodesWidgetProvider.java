package com.takegai.fastcode.widget;

import com.takegai.fastcode.R;

/**
 * 大取件码组件（4×3）：最多摆六条待取的码，适合驿站攒了一堆件、想一次看全的人。
 *
 * <p>绘制逻辑全在 {@link CodesWidgetBase}，只是行数更多。</p>
 */
public class BigCodesWidgetProvider extends CodesWidgetBase {

    @Override
    int layoutId() {
        return R.layout.widget_codes_big;
    }

    @Override
    int rowCount() {
        return 6;
    }

    @Override
    int rootId() {
        return R.id.widget_big_root;
    }

    @Override
    String widgetKey() {
        return WidgetPrefs.KEY_CODES_BIG;
    }

    @Override
    int ordinal() {
        return 2;
    }
}
