package com.takegai.fastcode.screen;

import android.accessibilityservice.AccessibilityService;
import android.graphics.Bitmap;
import android.hardware.HardwareBuffer;
import android.os.Build;
import android.view.Display;

/**
 * 无障碍服务截屏（API 30+）。
 *
 * <p>为什么需要它：节点树只能拿到「有文字属性」的控件。WebView、自绘列表、
 * 图片里的码（比如驿站发来的截图、某些小程序的 canvas 页面）在节点树里是空的，
 * 光读文字层永远认不到。截一张图交给本地 OCR，才能做到「只要有就认到」。</p>
 *
 * <p>单独一个类是为了老系统：这些 API 是 30 才有的，放在独立的类里，
 * 21~29 的机器上永远不会去解析它，不会在类校验阶段炸。</p>
 *
 * <p>截屏只在用户点「读这一屏」且文字层没读到码的时候发生，不后台截。</p>
 */
final class ScreenshotShooter {

    /** 回调只会被调用一次；拿不到图时给 null */
    interface Callback {
        void onBitmap(Bitmap bitmap);
    }

    private ScreenshotShooter() {
    }

    static boolean available() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.R;
    }

    /** 黑图重试上限：部分 ROM（MuMu 实测）takeScreenshot 偶发返回整屏黑图 */
    private static final int DARK_RETRY_MAX = 2;

    static void shoot(AccessibilityService service, final Callback callback) {
        shoot(service, callback, 0);
    }

    private static void shoot(final AccessibilityService service, final Callback callback,
                              final int retried) {
        if (!available() || service == null) {
            callback.onBitmap(null);
            return;
        }
        try {
            service.takeScreenshot(Display.DEFAULT_DISPLAY, service.getMainExecutor(),
                    new AccessibilityService.TakeScreenshotCallback() {
                        @Override
                        public void onSuccess(AccessibilityService.ScreenshotResult result) {
                            Bitmap bitmap = toBitmap(result);
                            if (looksBlank(bitmap) && retried < DARK_RETRY_MAX) {
                                android.util.Log.w("FastCodeScreen",
                                        "screenshot looks blank, retry " + (retried + 1));
                                // 黑图是偶发的：隔一帧再拍一次，多半就好了
                                // 立即重拍拿到的还是同一帧坏 buffer：隔 500ms 再拍
                                new android.os.Handler(service.getMainLooper())
                                        .postDelayed(new Runnable() {
                                            @Override
                                            public void run() {
                                                shoot(service, callback, retried + 1);
                                            }
                                        }, 500L);
                                return;
                            }
                            callback.onBitmap(bitmap);
                        }

                        @Override
                        public void onFailure(int errorCode) {
                            android.util.Log.w("FastCodeScreen",
                                    "takeScreenshot failed, errorCode=" + errorCode);
                            callback.onBitmap(null);
                        }
                    });
        } catch (Throwable t) {
            android.util.Log.w("FastCodeScreen", "takeScreenshot threw", t);
            callback.onBitmap(null);
        }
    }

    /**
     * 整屏黑图 / 整屏白图检测：采样 200 个点全部同色才算。
     * OCR 对整屏单色图注定一无所获，不如花这一次采样钱换个重试机会。
     */
    private static boolean looksBlank(Bitmap bitmap) {
        if (bitmap == null || bitmap.getWidth() < 10 || bitmap.getHeight() < 10) {
            return false; // null/异常尺寸交给调用方处理，不重试
        }
        int first = -2;
        for (int i = 0; i < 200; i++) {
            int x = (i * 37 + 13) % bitmap.getWidth();
            int y = (i * 91 + 7) % bitmap.getHeight();
            int c = bitmap.getPixel(x, y);
            if (first == -2) {
                first = c;
            } else if (c != first) {
                return false;
            }
        }
        return true;
    }

    /** HardwareBuffer → 普通的 ARGB_8888 Bitmap（OCR 引擎只吃软件位图） */
    private static Bitmap toBitmap(AccessibilityService.ScreenshotResult result) {
        HardwareBuffer buffer = null;
        try {
            buffer = result.getHardwareBuffer();
            Bitmap wrapped = Bitmap.wrapHardwareBuffer(buffer, result.getColorSpace());
            if (wrapped == null) {
                return null;
            }
            return wrapped.copy(Bitmap.Config.ARGB_8888, false);
        } catch (Throwable t) {
            android.util.Log.w("FastCodeScreen", "screenshot to bitmap failed", t);
            return null;
        } finally {
            if (buffer != null) {
                try {
                    buffer.close();
                } catch (Throwable ignored) {
                    // 关不掉也没别的办法
                }
            }
        }
    }
}
