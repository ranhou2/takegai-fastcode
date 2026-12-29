package com.takegai.fastcode.screen;

import android.graphics.Bitmap;

import java.io.File;

/** 标准版空壳：不执行 screencap，截屏走无障碍的 takeScreenshot。 */
final class ShellShot {
    private ShellShot() {
    }

    static Bitmap capture(CaptureMode.Executor executor, File dir) {
        return null;
    }
}
