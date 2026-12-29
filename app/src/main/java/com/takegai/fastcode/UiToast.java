package com.takegai.fastcode;

import android.content.Context;
import android.view.Gravity;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 应用内的轻提示：统一「极浅蓝卡 + 深蓝字」，底部居中。
 *
 * <p>系统的 Toast 样式跟系统主题走——浅色主题下是白底黑字小条，
 * 和应用的玻璃卡语言对不上，深浅切换时观感还会割裂。这里自己画一张
 * 淡蓝色胶囊，和设置页的主色系一致，深浅模式都从 M3 取色。</p>
 */
public final class UiToast {

    private UiToast() {
    }

    public static void show(Context context, int res) {
        show(context, context.getString(res));
    }

    public static void show(Context context, String text) {
        show(context, text, false);
    }

    public static void showLong(Context context, int res) {
        showLong(context, context.getString(res));
    }

    public static void showLong(Context context, String text) {
        show(context, text, true);
    }

    private static void show(Context context, String text, boolean longDuration) {
        if (context == null || text == null || text.length() == 0) {
            return;
        }
        try {
            Toast toast = new Toast(context);
            TextView card = new TextView(context);
            card.setText(text);
            card.setTextSize(Tokens.TypeScale.BODY);
            M3.applyLineHeight(card);
            card.setTextColor(M3.color(context, M3.ON_PRIMARY_CONTAINER));
            card.setGravity(Gravity.CENTER);
            float density = context.getResources().getDisplayMetrics().density;
            int padH = Math.round(22 * density);
            int padV = Math.round(13 * density);
            card.setPadding(padH, padV, padH, padV);
            // 极浅蓝底：用 M3 主色容器「色号」，不是把色值传进去
            card.setBackground(M3.round(context, M3.PRIMARY_CONTAINER,
                    Tokens.Shape.PILL_LARGE));
            toast.setView(card);
            toast.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL,
                    0, Math.round(56 * density));
            toast.setDuration(longDuration ? Toast.LENGTH_LONG : Toast.LENGTH_SHORT);
            toast.show();
        } catch (Throwable fallback) {
            try {
                Toast.makeText(context, text,
                        longDuration ? Toast.LENGTH_LONG : Toast.LENGTH_SHORT).show();
            } catch (Throwable ignored) {
                // 连系统 Toast 都不行就算了，别再抛
            }
        }
    }
}
