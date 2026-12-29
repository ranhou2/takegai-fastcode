package com.takegai.fastcode.screen;

import android.content.Context;
import android.content.Intent;
import android.provider.Settings;

import com.takegai.fastcode.ThemeManager;

import java.io.File;

/**
 * 标准版取屏方式：只有无障碍一条路。
 *
 * <p>共享屏幕（MediaProjection）已下线：授权链路长、系统弹窗多，实际用起来
 * 不如直接开无障碍稳定。标准版现在和精简版一样只走无障碍；快捷磁贴也走这条路。</p>
 *
 * <p>Shizuku / Root 仍然只有专业版有；这里保留同签名实现，让 full 源集里的
 * 共用代码照常编译，但恒为不可用。</p>
 */
public final class CaptureMode {

    /** 保留接口只是为了共用代码能编译 */
    public interface Executor {
        int exec(String command);
    }

    public static final int RESULT_ON = 0;
    public static final int RESULT_OFF = 1;
    /** 无障碍还差系统授权 */
    public static final int RESULT_NEED_ACCESSIBILITY = 2;
    /** 标准版不会返回这个结果，常量留着给共用代码里的分支编译 */
    public static final int RESULT_NEED_SHELL = 3;

    private CaptureMode() {
    }

    /**
     * 点「读屏取码」的唯一开关入口。
     *
     * <p>无障碍没授权时先开开关并返回 {@link #RESULT_NEED_ACCESSIBILITY}，
     * 调用方负责把用户送到系统授权页。</p>
     */
    public static int toggle(Context context, boolean wantOn) {
        if (context == null) {
            return RESULT_NEED_ACCESSIBILITY;
        }
        // 开关已经是「开」但服务还没跑起来（刚装完包授权掉了）时，
        // 用户再点一下本意是「重试」，不能当成「关掉」。
        boolean wasRunning = ScreenHarvest.isOn(context) && usable(context, MODE);
        if (!wantOn && !wasRunning) {
            wantOn = true;
        }
        if (!ScreenHarvest.isServiceOn(context)) {
            ScreenHarvest.setOn(context, true);
            return RESULT_NEED_ACCESSIBILITY;
        }
        ScreenHarvest.setOn(context, wantOn);
        HarvestService.refresh(context);
        return wantOn ? RESULT_ON : RESULT_OFF;
    }

    /** 标准版只有无障碍 */
    private static final int MODE = ThemeManager.MODE_ACCESSIBILITY;

    /** 当前选中的模式：标准版恒为无障碍 */
    public static int current(Context context) {
        return MODE;
    }

    public static String label(Context context, int mode) {
        return context.getString(com.takegai.fastcode.R.string.mode_accessibility);
    }

    /** 无障碍服务连上了才算真的能用 */
    public static boolean usable(Context context, int mode) {
        return mode == MODE && ScreenHarvest.isServiceOn(context);
    }

    /** 直达小米 / 红米的「已下载的应用」无障碍页，其他 ROM 退回系统设置 */
    public static void openAccessibilityPage(Context context) {
        if (context == null) {
            return;
        }
        String[][] candidates = {
                {"com.miui.securitycenter",
                        "com.miui.permcenter.accessibilitymanage.AccessibilityDownloadActivity"},
                {"com.miui.securitycenter",
                        "com.miui.permcenter.accessibilitymanage.AccessibilityServiceActivity"},
        };
        for (int i = 0; i < candidates.length; i++) {
            try {
                Intent intent = new Intent();
                intent.setComponent(new android.content.ComponentName(candidates[i][0],
                        candidates[i][1]));
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                if (context.getPackageManager().resolveActivity(intent, 0) != null) {
                    context.startActivity(intent);
                    return;
                }
            } catch (Throwable ignored) {
                // 这台 ROM 没有这个页面，试下一个
            }
        }
        try {
            context.startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception ignored) {
            // 连入口页都没有：调用方的 Toast 已经说明该做什么
        }
    }

    public static void warmUp(Context context) {
        // 标准版没有 su / Shizuku 要探，空实现
    }

    public static Executor executorFor(Context context, int mode) {
        return null;
    }

    public static File shotDir(Context context) {
        return null;
    }

    public static android.graphics.Bitmap shootWithShell(Context context, int mode) {
        return null;
    }

    /**
     * 让短信回补那段共用代码能编译：标准版没有短信功能，这些永远失败 / 返回空。
     */
    public static final class RootShell {
        static Boolean peek() {
            return Boolean.FALSE;
        }

        static boolean available() {
            return false;
        }

        static boolean available(long timeoutMs) {
            return false;
        }

        public static int exec(String command) {
            return -1;
        }

        public static String execForOutput(String command, File outFile) {
            return null;
        }
    }
}
