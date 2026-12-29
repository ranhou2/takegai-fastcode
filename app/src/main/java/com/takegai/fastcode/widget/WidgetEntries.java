package com.takegai.fastcode.widget;

import android.content.Context;

import com.takegai.fastcode.JumpManager;
import com.takegai.fastcode.R;
import com.takegai.fastcode.ThemeManager;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * 小组件要显示的入口列表。
 *
 * <p>顺序与显示与否直接复用首页那套偏好（{@link ThemeManager#getOrder} /
 * {@link ThemeManager#getHidden}），所以「+」里怎么排、怎么关，桌面组件就怎么显示——
 * 这就是小组件的 DIY，不需要再做一套独立设置。</p>
 *
 * <p>注意：偏好里存的顺序是「组内第几个」而不是 Entry 的序号。查询组的 0 指的是
 * 「查询组第一个可见项」，不是「Entry 第 0 个」。早先版本直接把组内序号当 Entry 序号用，
 * 于是查询格子里又冒出淘宝身份码、拼多多身份码——小组件出现两个一样的按钮就是这个原因。</p>
 */
final class WidgetEntries {

    private WidgetEntries() {
    }

    /** 单一列表：首页怎么排、怎么关，桌面组件就照着来 */
    static List<JumpManager.Entry> visible(Context context) {
        List<JumpManager.Entry> list = new ArrayList<JumpManager.Entry>();
        Set<Integer> hidden = ThemeManager.getHidden(context);
        JumpManager.Entry[] all = JumpManager.Entry.values();

        // 先把「当前可见」的入口按序号收好，列表下标就是偏好里存的组内序号
        List<JumpManager.Entry> shown = new ArrayList<JumpManager.Entry>();
        for (int i = 0; i < all.length; i++) {
            if (!hidden.contains(Integer.valueOf(i))) {
                shown.add(all[i]);
            }
        }
        if (shown.isEmpty()) {
            return list;
        }

        int[] order = ThemeManager.getOrder(context, ThemeManager.KEY_ORDER_ALL, shown.size());
        boolean[] used = new boolean[shown.size()];
        for (int i = 0; i < order.length; i++) {
            int slot = order[i];
            if (slot >= 0 && slot < shown.size() && !used[slot]) {
                used[slot] = true;
                list.add(shown.get(slot));
            }
        }
        for (int i = 0; i < shown.size(); i++) {
            if (!used[i]) {
                list.add(shown.get(i));
            }
        }
        return list;
    }
    static int iconRes(JumpManager.Entry entry) {
        switch (entry) {
            case CAINIAO_CODE:
                return R.drawable.ic_cainiao;
            case TAOBAO_CODE:
            case TAOBAO_PENDING:
            case TAOBAO_CAINIAO:
                return R.drawable.ic_taobao;
            case PDD_CODE:
            case PDD_PENDING:
            case PDD_PICK:
                return R.drawable.ic_pinduoduo;
            case JD_CODE:
            case JD_PENDING:
                return R.drawable.ic_jd;
            case DOUYIN_PENDING:
            case DOUYIN_LITE_PENDING:
                return R.drawable.ic_douyin;
            case KUAISHOU_PENDING:
                return R.drawable.ic_kuaishou;
            case DEWU_PENDING:
                return R.drawable.ic_dewu;
            case ELEME_PENDING:
                return R.drawable.ic_shangou;
            case MEITUAN_ORDER:
                return R.drawable.ic_meituan;
            default:
                return 0; // 小红书：运行时画，见 UiSkin.xhsBitmap()
        }
    }

    static int labelRes(JumpManager.Entry entry) {
        switch (entry) {
            case CAINIAO_CODE:
                return R.string.entry_cainiao_code;
            case TAOBAO_CODE:
                return R.string.entry_taobao_code;
            case TAOBAO_CAINIAO:
                return R.string.entry_taobao_cainiao;
            case PDD_CODE:
                return R.string.entry_pdd_code;
            case PDD_PICK:
                return R.string.entry_pdd_pick;
            case JD_CODE:
                return R.string.entry_jd_code;
            case TAOBAO_PENDING:
                return R.string.entry_taobao_pending;
            case PDD_PENDING:
                return R.string.entry_pdd_pending;
            case JD_PENDING:
                return R.string.entry_jd_pending;
            case DOUYIN_PENDING:
            case DOUYIN_LITE_PENDING:
                return R.string.entry_douyin_pending;
            case KUAISHOU_PENDING:
                return R.string.entry_kuaishou_pending;
            case DEWU_PENDING:
                return R.string.entry_dewu_pending;
            case ELEME_PENDING:
                return R.string.entry_eleme_pending;
            case MEITUAN_ORDER:
                return R.string.entry_meituan_order;
            default:
                return R.string.entry_xhs_pending;
        }
    }
}
