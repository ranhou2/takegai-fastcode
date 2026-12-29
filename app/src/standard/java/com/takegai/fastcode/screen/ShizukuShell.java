package com.takegai.fastcode.screen;

import java.io.File;

/**
 * 标准版空壳：没有 Shizuku 依赖、没有 AIDL、没有 binder。
 * 共用代码问「能不能用」一律答不能，避免把功能藏起来却还能悄悄调起来。
 */
public final class ShizukuShell {
    private ShizukuShell() {
    }

    public static boolean available() {
        return false;
    }

    public static boolean permitted() {
        return false;
    }

    public static void request() {
    }

    public static int exec(String command) {
        return -1;
    }

    public static String execForOutput(String command, File outFile) {
        return null;
    }
}
