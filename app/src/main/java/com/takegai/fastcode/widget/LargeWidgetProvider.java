package com.takegai.fastcode.widget;

import com.takegai.fastcode.R;

/** 大组件 4×2：最多八个入口，躺平桌面一排放得下 */
public class LargeWidgetProvider extends BaseWidgetProvider {

    private static final int[] CELLS = {
            R.id.c0, R.id.c1, R.id.c2, R.id.c3,
            R.id.c4, R.id.c5, R.id.c6, R.id.c7
    };
    private static final int[] ICONS = {
            R.id.w0, R.id.w1, R.id.w2, R.id.w3,
            R.id.w4, R.id.w5, R.id.w6, R.id.w7
    };
    private static final int[] LABELS = {
            R.id.w0_label, R.id.w1_label, R.id.w2_label, R.id.w3_label,
            R.id.w4_label, R.id.w5_label, R.id.w6_label, R.id.w7_label
    };

    @Override
    int cellCount() {
        return CELLS.length;
    }

    @Override
    int layoutId() {
        return R.layout.widget_large;
    }

    @Override
    int iconId(int index) {
        return ICONS[index];
    }

    @Override
    int labelId(int index) {
        return LABELS[index];
    }

    @Override
    int rootId() {
        return R.id.widget_root;
    }

    @Override
    String widgetKey() {
        return WidgetPrefs.KEY_LARGE;
    }

    @Override
    int cellId(int index) {
        return CELLS[index];
    }
}