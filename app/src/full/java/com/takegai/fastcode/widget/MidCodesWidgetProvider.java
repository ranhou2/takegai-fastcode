package com.takegai.fastcode.widget;

import com.takegai.fastcode.R;

/**
 * 横版取件码组件（4×2）：四条待取码一行一条，码值、驿站/地址、「已取」按钮排在同一行。
 *
 * <p>比标准组件（3×2）更矮更宽：高度只够四条，宽度让地址能完整铺开，
 * 适合把组件横在桌面中段、跑驿站时一眼认出是哪个点。</p>
 */
public class MidCodesWidgetProvider extends CodesWidgetBase {

    @Override
    int layoutId() {
        return R.layout.widget_codes_mid;
    }

    @Override
    int rowCount() {
        return 4;
    }

    @Override
    int rootId() {
        return R.id.widget_mid_root;
    }

    @Override
    String widgetKey() {
        return WidgetPrefs.KEY_CODES_MID;
    }

    @Override
    int ordinal() {
        return 3;
    }
}
