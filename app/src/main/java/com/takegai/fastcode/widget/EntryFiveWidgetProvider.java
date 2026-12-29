package com.takegai.fastcode.widget;

import com.takegai.fastcode.R;

/**
 * 5×1 跳转组件：五个入口一排，适合 5 列桌面。
 *
 * <p>取首页顺序里的前五个；入口不足五个时多余的格子 GONE，不会留下空框。
 * 顺序与显示与否仍由首页「+」决定，见 {@link WidgetEntries}。</p>
 */
public class EntryFiveWidgetProvider extends BaseWidgetProvider {

    private static final int[] CELLS = {R.id.c0, R.id.c1, R.id.c2, R.id.c3, R.id.c4};
    private static final int[] ICONS = {R.id.w0, R.id.w1, R.id.w2, R.id.w3, R.id.w4};
    private static final int[] LABELS = {
            R.id.w0_label, R.id.w1_label, R.id.w2_label, R.id.w3_label, R.id.w4_label
    };

    @Override
    int cellCount() {
        return CELLS.length;
    }

    @Override
    int layoutId() {
        return R.layout.widget_entry_five;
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
        return WidgetPrefs.KEY_ENTRY_FIVE;
    }

    @Override
    int cellId(int index) {
        return CELLS[index];
    }
}
