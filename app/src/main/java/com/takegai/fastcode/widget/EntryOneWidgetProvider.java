package com.takegai.fastcode.widget;

import com.takegai.fastcode.R;

/**
 * 1×1 跳转组件：只放一个入口。
 *
 * <p>没有单独的选择界面——显示哪个就是首页「+」里排在最前面的那个，
 * 想换顺序在首页调，桌面跟着变。</p>
 */
public class EntryOneWidgetProvider extends BaseWidgetProvider {

    private static final int[] CELLS = {R.id.c0};
    private static final int[] ICONS = {R.id.w0};
    private static final int[] LABELS = {R.id.w0_label};

    @Override
    int cellCount() {
        return CELLS.length;
    }

    @Override
    int layoutId() {
        return R.layout.widget_entry_one;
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
        return WidgetPrefs.KEY_ENTRY_ONE;
    }

    @Override
    int cellId(int index) {
        return CELLS[index];
    }
}
