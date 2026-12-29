package com.takegai.fastcode.screen;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.File;

/**
 * 用 shell 身份截屏——Shizuku 和 Root 两条路共用。
 *
 * <p>无障碍截屏（{@link ScreenshotShooter}）只能拍到自己有权限的那一层，
 * 而且服务一掉线就没了；shell 的 {@code screencap} 拍的是真正的屏幕，
 * 只要有 shell 身份就一直有效。</p>
 *
 * <p>做法：让 shell 把 PNG 写进应用自己的外部私有目录
 * （{@code /sdcard/Android/data/<包名>/files/}，shell 有权限写，本应用有权限读），
 * 读成 Bitmap 之后立刻删掉，不留痕。</p>
 */
final class ShellShot {

    /** 写临时图的文件名；固定一个就够，用完即删 */
    private static final String TEMP_NAME = "shot_tmp.png";

    private ShellShot() {
    }

    /**
     * 截一张当前屏幕。
     *
     * @param executor 命令执行器（Shizuku 或 Root，见 {@link CaptureMode}）
     * @param dir      要写进哪个目录（应用自己的外部私有目录）
     * @return 截到的位图；失败返回 null
     */
    static Bitmap capture(CaptureMode.Executor executor, File dir) {
        if (executor == null || dir == null) {
            return null;
        }
        if (!dir.exists() && !dir.mkdirs()) {
            return null;
        }
        File target = new File(dir, TEMP_NAME);
        // 上一次残留的旧图会让「文件存在」这个判据失真
        if (target.exists() && !target.delete()) {
            return null;
        }
        try {
            // -p 是 PNG；写进私有外部目录，本应用能直接读，不留到相册。
            // 后面那句 chmod 不是多余：root 身份跑 screencap 时，文件属主是 root、
            // 权限 600，本应用连读都读不到（能 stat 到长度，decodeFile 却是 null）。
            // 改成 644 才读得出来。
            int code = executor.exec("screencap -p " + target.getAbsolutePath()
                    + " && chmod 644 " + target.getAbsolutePath());
            if (code != 0 || !target.exists() || target.length() == 0) {
                android.util.Log.w("FastCodeScreen", "screencap failed, exit=" + code);
                return null;
            }
            Bitmap bitmap = BitmapFactory.decodeFile(target.getAbsolutePath());
            if (bitmap == null) {
                android.util.Log.w("FastCodeScreen", "screencap decode failed, bytes="
                        + target.length() + ", readable=" + target.canRead());
            }
            return bitmap;
        } catch (Throwable t) {
            android.util.Log.w("FastCodeScreen", "screencap threw", t);
            return null;
        } finally {
            // 不管读成没读成，临时图都不留
            if (target.exists()) {
                //noinspection ResultOfMethodCallIgnored
                target.delete();
            }
        }
    }
}
