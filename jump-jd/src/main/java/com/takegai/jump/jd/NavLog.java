package com.takegai.jump.jd;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 一次运行的过程日志，只存在内存里（最多 60 条），用来在应用内回看
 * "服务到底看到了什么、点了没有"。不上传、不落盘。
 */
public final class NavLog {

    private static final int MAX = 60;
    private static final List<String> LINES = new ArrayList<String>();
    private static final SimpleDateFormat FMT = new SimpleDateFormat("HH:mm:ss", Locale.US);

    private NavLog() {
    }

    public static void clear() {
        synchronized (LINES) {
            LINES.clear();
        }
    }

    public static void add(String message) {
        synchronized (LINES) {
            if (LINES.size() >= MAX) {
                LINES.remove(0);
            }
            LINES.add(FMT.format(new Date()) + "  " + message);
        }
    }

    public static String dump() {
        synchronized (LINES) {
            if (LINES.isEmpty()) {
                return "（还没有运行记录）";
            }
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < LINES.size(); i++) {
                if (i > 0) {
                    sb.append('\n');
                }
                sb.append(LINES.get(i));
            }
            return sb.toString();
        }
    }
}