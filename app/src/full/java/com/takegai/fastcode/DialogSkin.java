package com.takegai.fastcode;

import android.app.Activity;
import android.app.AlertDialog;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

/**
 * 弹窗皮肤。
 *
 * <p>AlertDialog 是系统窗口，不经过 Activity 的 applySkin：布局里写死的浅色令牌
 * 在深色模式下会变成一张刺眼的白纸。这里按当前明暗把标题、说明、输入框、按钮
 * 重新刷一遍，并用令牌重画 28dp 圆角底。</p>
 *
 * <p>只有三个弹窗（手动添加码 / 地址簿 / 新码提醒），控件 id 集中在下面一处判断里，
 * 新增弹窗时在这里补一个 id 即可，不要在布局里再写死颜色。</p>
 */
public final class DialogSkin {

    private DialogSkin() {
    }


    public static void apply(Activity activity, View root) {
        if (activity == null || root == null) {
            return;
        }
        boolean dark = ThemeManager.isDark(activity);
        // 液态玻璃：弹窗是真正的浮层，背后有内容可折，玻璃才看得出层次。
        // 录不到背景（无窗口 / 内存不足）时退回原来的不透明浮层卡。
        if (!Glass.apply(root, activity, Tokens.Shape.EXTRA_LARGE)) {
            root.setBackground(M3.round(activity, M3.SURFACE_LOW, Tokens.Shape.EXTRA_LARGE));
        }
        int ink = M3.color(dark, M3.ON_SURFACE);
        int inkVariant = M3.color(dark, M3.ON_SURFACE_VARIANT);
        int primary = M3.color(dark, M3.PRIMARY);
        int onTonal = M3.color(dark, M3.ON_SECONDARY_CONTAINER);
        walk(activity, root, ink, inkVariant, primary, onTonal);
        // 弹窗按钮同样吃按压反馈；弹窗每次都是新建的视图树， install 幂等不会重复挂
        MochiPress.install(root);
    }

    private static void walk(Activity a, View v, int ink, int inkVariant, int primary, int onTonal) {
        int id = v.getId();
        if (v instanceof EditText) {
            EditText e = (EditText) v;
            e.setTextColor(ink);
            e.setHintTextColor(inkVariant);
            e.setBackground(M3.input(a));
        } else if (v instanceof TextView) {
            TextView t = (TextView) v;
            if (id == R.id.dlg_title || id == R.id.addr_title) {
                t.setTextColor(ink);
            } else if (id == R.id.dlg_sub || id == R.id.addr_sub || id == R.id.dlg_new_detail
                    || id == R.id.dlg_goods_tip) {
                t.setTextColor(inkVariant);
            } else if (id == R.id.dlg_preview || id == R.id.dlg_new_code) {
                t.setTextColor(primary);
            } else if (id == R.id.dlg_point) {
                // 「改取件码」里的预设取件点行：布局写死了浅色令牌的文字 / 背景，
                // 深色弹窗里不改就会变成深字深底，整行看不见
                t.setTextColor(ink);
                t.setBackground(M3.input(a));
            } else if (id == R.id.dlg_cancel || id == R.id.addr_cancel || id == R.id.dlg_new_copy) {
                t.setTextColor(inkVariant);
                t.setBackground(M3.chip(a, false));
            } else if (id == R.id.dlg_save || id == R.id.addr_save || id == R.id.dlg_new_ok) {
                t.setTextColor(onTonal);
                t.setBackground(M3.tonalButton(a));
            }
        }
        if (v instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) v;
            for (int i = 0; i < group.getChildCount(); i++) {
                walk(a, group.getChildAt(i), ink, inkVariant, primary, onTonal);
            }
        }
    }
}
