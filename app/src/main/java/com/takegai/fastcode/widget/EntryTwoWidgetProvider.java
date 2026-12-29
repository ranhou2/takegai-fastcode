package com.takegai.fastcode.widget;

import com.takegai.fastcode.R;

/**
 * 1×2 跳转组件：两个入口并排。
 *
 * <p>取首页顺序里的前两个；只显示一个时第二个格子 GONE，不留下空框。</p>
 */
public class EntryTwoWidgetProvider extends BaseWidgetProvider {

    private static final int[] CELLS = {R.id.c0, R.id.c1};
    private static final int[] ICONS = {R.id.w0, R.id.w1};
    private static final int[] LABELS = {R.id.w0_label, R.id.w1_label};

    @Override
    int cellCount() {
        return CELLS.length;
    }

    @Override
    int layoutId() {
        return R.layout.widget_entry_two;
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
        return WidgetPrefs.KEY_ENTRY_TWO;
    }

    @Override
    int cellId(int index) {
        return CELLS[index];
    }
}
