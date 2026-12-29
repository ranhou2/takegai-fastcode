package com.takegai.fastcode.screen;

import android.content.Context;

/**
 * 标准版空壳：Shell 截图用的悬浮按钮宿主不存在，按钮由无障碍服务的
 * TYPE_ACCESSIBILITY_OVERLAY 承载。
 */
public final class ScreenHost {
    private ScreenHost() {
    }

    public static boolean harvestNow() {
        return false;
    }

    public static void start(Context context) {
    }

    public static void stop(Context context) {
    }
}
