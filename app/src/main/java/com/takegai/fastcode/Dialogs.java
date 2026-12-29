package com.takegai.fastcode;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.TextView;

/**
 * 项目里所有系统 AlertDialog 的统一出场方式。
 *
 * <p>以前只有「选择要显示的入口」和免责声明做了玻璃卡 + 宽度收口 + 标题按钮上色，
 * 从它里面再弹的「全部删除」确认框、赞赏码、删除预设地址却是一张裸系统面板——
 * 同一页两层弹窗一个精修一个全裸，视觉断层很明显。这里把那套收成一处：
 * 谁要弹窗就调 {@link #show(Context, AlertDialog)}，皮肤只有一个标准。</p>
 *
 * <p>mochi v0.3.0 的原则：弹窗卡片与按钮不跟手形变（减少多余动作），
 * 用材质、字阶、留白和统一阴影表达层次，所以这里只做上色和材质，不再给按钮挂缩放。</p>
 */
public final class Dialogs {

    private Dialogs() {
    }

    /** 递归刷列表项文字：title 用主墨色、BODY 字阶，保持与其它弹窗同一排版 */
    private static void tintListItems(android.view.ViewGroup group, int ink) {
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child instanceof TextView) {
                TextView text = (TextView) child;
                text.setTextColor(ink);
                text.setTextSize(Tokens.TypeScale.BODY);
                M3.applyLineHeight(text);
            } else if (child instanceof android.view.ViewGroup) {
                tintListItems((android.view.ViewGroup) child, ink);
            }
        }
    }

    /**
     * 自定义内容视图卡片弹窗的统一出场（内容视图已由 DialogSkin / Glass.apply 上过玻璃）。
     *
     * <p>和 {@link #show} 的分工：show 面向系统 AlertDialog（标题/按钮是系统画的，
     * 要上玻璃和上色）；showCard 的内容自己就是一张卡，窗口背景必须透明，
     * 只统一遮罩、宽度和入栈。以前这四个参数在四个调用点手抄，
     * 宽度还各写各的（0.9f），现在只有一处定义。</p>
     *
     * @return false 表示 show 失败（宿主恰好退出），调用方可以静默放弃后续工作
     */
    public static boolean showCard(Context context, Dialog dialog, boolean softInputVisible) {
        if (context == null || dialog == null) {
            return false;
        }
        UiMotion.dialog(dialog);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setDimAmount(ThemeManager.isDark(context) ? 0.45f : 0.28f);
            if (softInputVisible) {
                // 弹键盘时把窗口压到键盘以上：不然内容变高的弹窗（比如带「物品」的
                // 取件码弹窗）底部按钮会被键盘盖住，怎么点都点不到
                w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
                        | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            }
        }
        try {
            dialog.show();
        } catch (Throwable t) {
            // Activity 在这一瞬间退出了，弹不出来也没关系
            return false;
        }
        w = dialog.getWindow();
        if (w == null) {
            return true;
        }
        w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        android.util.DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        w.setLayout(Math.min(Math.round(metrics.widthPixels * 0.88f),
                M3.dpi(context, 400)), WindowManager.LayoutParams.WRAP_CONTENT);
        return true;
    }

    /**
     * 换皮肤并显示弹窗。必须在 {@code show()} 之前调用本方法——
     * 窗口动画和遮罩是窗口属性，显示后再改在部分 ROM 上不生效。
     */
    public static void show(Context context, AlertDialog dialog) {
        if (context == null || dialog == null) {
            return;
        }
        UiMotion.dialog(dialog);
        Window w = dialog.getWindow();
        if (w != null) {
            // 玻璃靠背后内容折射；遮罩太深会把折射层压没了
            w.setDimAmount(ThemeManager.isDark(context) ? 0.45f : 0.28f);
        }
        dialog.show();

        w = dialog.getWindow();
        if (w == null) {
            return;
        }
        android.util.DisplayMetrics metrics = context.getResources().getDisplayMetrics();
        // 宽度收口：屏宽 88% 与 400dp 取小，小屏不顶满、平板不拉成一条
        w.setLayout(Math.min(Math.round(metrics.widthPixels * 0.88f),
                M3.dpi(context, 400)), WindowManager.LayoutParams.WRAP_CONTENT);
        if (!Glass.applyWindow(dialog, context, Tokens.Shape.EXTRA_LARGE)) {
            w.setBackgroundDrawable(M3.floatingCard(context));
            w.setDimAmount(ThemeManager.isDark(context) ? 0.6f : 0.4f);
        }

        int ink = M3.color(context, M3.ON_SURFACE);
        int inkVariant = M3.color(context, M3.ON_SURFACE_VARIANT);
        int accent = M3.color(context, M3.PRIMARY);

        int titleId = context.getResources().getIdentifier("alertTitle", "id", "android");
        TextView title = (TextView) dialog.findViewById(titleId);
        if (title != null) {
            title.setTextColor(ink);
            // iOS navTitle 17/22 Semibold：Android 用 sans-serif-medium 近似
            title.setTextSize(Tokens.TypeScale.TITLE);
            title.setTypeface(android.graphics.Typeface.create(
                    "sans-serif-medium", android.graphics.Typeface.NORMAL));
            // 行高在字体之后算，行盒才等于 ts_line_title
            M3.applyLineHeight(title);
        }
        int messageId = context.getResources().getIdentifier("message", "id", "android");
        TextView message = (TextView) dialog.findViewById(messageId);
        if (message != null) {
            message.setTextColor(inkVariant);
            message.setTextSize(Tokens.TypeScale.BODY);
            M3.applyLineHeight(message);
        }
        // 系统列表弹窗（setItems）：列表项也是系统画的，一并刷成角色色。
        // show() 之后 ListView 可能还没挂载子项，post 到下一帧再刷
        android.widget.ListView list = dialog.findViewById(android.R.id.list);
        if (list != null) {
            final int inkFinal = ink;
            list.post(new Runnable() {
                @Override
                public void run() {
                    tintListItems(list, inkFinal);
                }
            });
        }
        int[] buttons = {AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE,
                AlertDialog.BUTTON_NEUTRAL};
        for (int id : buttons) {
            Button button = dialog.getButton(id);
            if (button != null) {
                // 取消是次要动作，用次级墨色；确认 / 中性用主色
                button.setTextColor(id == AlertDialog.BUTTON_NEGATIVE ? inkVariant : accent);
            }
        }
    }
}
