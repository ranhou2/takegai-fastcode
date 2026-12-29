package com.takegai.fastcode.widget;

import com.takegai.fastcode.R;

/** 小组件 2×2：最多四个入口，适合放在桌面角落 */
public class SmallWidgetProvider extends BaseWidgetProvider {

    private static final int[] CELLS = {R.id.c0, R.id.c1, R.id.c2, R.id.c3};
    private static final int[] ICONS = {R.id.w0, R.id.w1, R.id.w2, R.id.w3};
    private static final int[] LABELS = {R.id.w0_label, R.id.w1_label, R.id.w2_label, R.id.w3_label};

    @Override
    int cellCount() {
        return CELLS.length;
    }

    @Override
    int layoutId() {
        return R.layout.widget_small;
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
        return WidgetPrefs.KEY_SMALL;
    }

    @Override
    int cellId(int index) {
        return CELLS[index];
    }
}