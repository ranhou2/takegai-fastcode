package com.takegai.fastcode.screen;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;
import android.widget.Toast;
import com.takegai.fastcode.ThemeManager;
import com.takegai.fastcode.Tokens;

/**
 * 「小提示」——识别到取件码时在屏幕上方滑出来的一条。
 *
 * <p>为什么不用 {@link Toast}：Android 12 起禁止后台应用弹文字 Toast，
 * 服务进程里调 {@code Toast.show()} 在小米上会被静默丢掉（2.4.6 之前就是这个现象：
 * 码存进去了，提示没出现）。无障碍服务可以合法地加一层
 * {@code TYPE_ACCESSIBILITY_OVERLAY} 窗口，不需要悬浮窗权限，也不抢焦点。</p>
 */
final class ScreenToast {

    private static final long SHOW_MS = 2600L;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static View current;
    private static WindowManager currentWm;
    private static final Runnable HIDE = new Runnable() {
        @Override
        public void run() {
            dismiss();
        }
    };

    private ScreenToast() {
        // 工具类，不允许实例化
    }

    static void show(AccessibilityService service, String text) {
        if (service == null || text == null || text.length() == 0) {
            return;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.LOLLIPOP_MR1) {
            // API 21 没有无障碍悬浮窗，退回普通 Toast（这条路上系统不一定拦）
            Toast.makeText(service, text, Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            showOverlay(service, text, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY);
        } catch (Throwable t) {
            // 拿不到窗口（ROM 限制、服务刚断）就退回 Toast，别让提示整个消失
            try {
                Toast.makeText(service, text, Toast.LENGTH_SHORT).show();
            } catch (Throwable ignored) {
                // 连 Toast 都不让弹就算了，码已经存下了
            }
        }
    }

    /**
     * 没有无障碍服务时的提示（Shizuku / Root 模式走这条）。
     *
     * <p>这两种模式可能压根没开无障碍，拿不到 {@code TYPE_ACCESSIBILITY_OVERLAY}，
     * 只能用 {@code TYPE_APPLICATION_OVERLAY}——那需要「显示在其他应用上层」权限。
     * 没权限时构造函数会抛，这里退回普通 Toast。</p>
     */
    static void show(Context context, String text) {
        show(context, text, SHOW_MS);
    }

    /** 同上，但自己定停留时长：新取件码这类要看清的信息停久一点 */
    static void show(final Context context, final String text, final long showMs) {
        if (context == null || text == null || text.length() == 0) {
            return;
        }
        // 短信轮询是在 worker 线程扫的：WindowManager.addView 必须在主线程做，
        // 否则部分 ROM 抛 CalledFromWrongThreadException 退回 Toast（后台又被系统丢掉），
        // 或 addView 成功但主线程的 removeView 失败，横幅永久留在屏幕上。
        if (Looper.myLooper() != Looper.getMainLooper()) {
            MAIN.post(new Runnable() {
                @Override
                public void run() {
                    show(context, text, showMs);
                }
            });
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                showOverlay(context, text, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, showMs);
                return;
            } catch (Throwable t) {
                android.util.Log.w("FastCodeScreen", "app overlay toast failed", t);
            }
        }
        try {
            Toast.makeText(context, text, Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {
            // 弹不出来也得让码留下
        }
    }

    private static void showOverlay(Context service, String text, int type) {
        showOverlay(service, text, type, SHOW_MS);
    }

    private static void showOverlay(Context service, String text, int type, long showMs) {
        dismiss();
        WindowManager wm = (WindowManager) service.getSystemService(Context.WINDOW_SERVICE);
        if (wm == null) {
            return;
        }
        float density = service.getResources().getDisplayMetrics().density;

        TextView view = new TextView(service);
        view.setText(text);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, Tokens.TypeScale.BODY);
        com.takegai.fastcode.M3.applyLineHeight(view);
        // 跟应用里的浅蓝提示一致：主色容器底 + 深蓝字，浅色下极浅蓝，深色自动变深蓝
        boolean dark = ThemeManager.isDark(service);
        view.setTextColor(com.takegai.fastcode.M3.color(service,
                com.takegai.fastcode.M3.ON_PRIMARY_CONTAINER));
        view.setMaxLines(3);
        view.setGravity(Gravity.CENTER);
        view.setPadding(Math.round(16 * density), Math.round(11 * density),
                Math.round(16 * density), Math.round(11 * density));

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(com.takegai.fastcode.M3.color(service,
                com.takegai.fastcode.M3.PRIMARY_CONTAINER));
        bg.setCornerRadius(Tokens.Shape.CARD * density);
        bg.setStroke(Math.round(density), com.takegai.fastcode.M3.withAlpha(
                com.takegai.fastcode.M3.color(service, com.takegai.fastcode.M3.PRIMARY),
                dark ? 0.45f : 0.22f));
        view.setBackground(bg);
        // 有阴影的 ROM 上再垫一层，浅蓝条压在白卡上不至于糊成一片
        view.setElevation(Math.round(6 * density));

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.y = Math.round(96 * density);

        wm.addView(view, lp);
        current = view;
        currentWm = wm;
        MAIN.removeCallbacks(HIDE);
        MAIN.postDelayed(HIDE, showMs);
    }

    static void dismiss() {
        MAIN.removeCallbacks(HIDE);
        View view = current;
        WindowManager wm = currentWm;
        current = null;
        currentWm = null;
        if (view == null || wm == null) {
            return;
        }
        try {
            wm.removeView(view);
        } catch (Throwable ignored) {
            // 已经不在窗口上了
        }
    }
}
