package com.takegai.fastcode.widget;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * 桌面小组件的外观配置：背景透明度 + 背景色，按小组件独立存档。
 *
 * <p>单独放一个类而不是塞进 ThemeManager：小组件运行在桌面进程里，只依赖
 * SharedPreferences 这一份数据，不碰主题/图标别名那些需要 Activity 的东西。
 * 存的是 0~100 的整数，读出来换算成 ARGB，交给 RemoteViews 背景 drawable。</p>
 *
 * <p>每个小组件一份配置（key 见各 Provider 的 {@code widgetKey()}）。
 * 没有单独调过的组件回落到全局默认（老版本的 key），升级不丢外观。</p>
 */
public final class WidgetPrefs {

    private static final String PREF = "fastcode_widget_prefs";
    private static final String KEY_ALPHA = "bg_alpha";
    private static final String KEY_TINT = "bg_tint"; // 0 白 / 1 墨青 / 2 深色
    /** 单组件配置的 key 前缀：bg_alpha_<key> / bg_tint_<key> */
    private static final String KEY_ALPHA_PER = "bg_alpha_";
    private static final String KEY_TINT_PER = "bg_tint_";

    /** 默认不透明度：够实、字清楚，桌面壁纸还能隐约透出来 */
    private static final int DEFAULT_ALPHA = 90;

    public static final int TINT_WHITE = 0;
    public static final int TINT_TEAL = 1;
    public static final int TINT_DARK = 2;

    /** 十个小组件的存档 key（与各 Provider.widgetKey() 一一对应） */
    public static final String KEY_SMALL = "small";
    public static final String KEY_LARGE = "large";
    public static final String KEY_ENTRY_ONE = "entry_one";
    public static final String KEY_ENTRY_TWO = "entry_two";
    public static final String KEY_ENTRY_FIVE = "entry_five";
    public static final String KEY_CODES = "codes";
    public static final String KEY_CODES_BIG = "codes_big";
    public static final String KEY_CODES_MID = "codes_mid";
    public static final String KEY_CODES_GRID = "codes_grid";
    public static final String KEY_CODES_TINY = "codes_tiny";

    private WidgetPrefs() {
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    // ===== 全局默认（也是老版本数据的落点）=====

    /** 背景不透明度 0~100，越大越不透明 */
    public static int alpha(Context c) {
        int v = prefs(c).getInt(KEY_ALPHA, DEFAULT_ALPHA);
        return v < 0 ? 0 : (v > 100 ? 100 : v);
    }

    public static void setAlpha(Context c, int value) {
        int v = value < 0 ? 0 : (value > 100 ? 100 : value);
        prefs(c).edit().putInt(KEY_ALPHA, v).apply();
    }

    /** 背景色系 */
    public static int tint(Context c) {
        int v = prefs(c).getInt(KEY_TINT, TINT_WHITE);
        return (v < 0 || v > 2) ? TINT_WHITE : v;
    }

    public static void setTint(Context c, int tint) {
        prefs(c).edit().putInt(KEY_TINT, tint).apply();
    }

    // ===== 单组件配置（没调过的回落全局）=====

    /** 单组件不透明度：没单独存过就回落全局值 */
    public static int alpha(Context c, String key) {
        SharedPreferences p = prefs(c);
        if (!p.contains(KEY_ALPHA_PER + key)) {
            return alpha(c);
        }
        int v = p.getInt(KEY_ALPHA_PER + key, DEFAULT_ALPHA);
        return v < 0 ? 0 : (v > 100 ? 100 : v);
    }

    public static void setAlpha(Context c, String key, int value) {
        int v = value < 0 ? 0 : (value > 100 ? 100 : value);
        prefs(c).edit().putInt(KEY_ALPHA_PER + key, v).apply();
    }

    /** 单组件底色：没单独存过就回落全局值 */
    public static int tint(Context c, String key) {
        SharedPreferences p = prefs(c);
        if (!p.contains(KEY_TINT_PER + key)) {
            return tint(c);
        }
        int v = p.getInt(KEY_TINT_PER + key, TINT_WHITE);
        return (v < 0 || v > 2) ? TINT_WHITE : v;
    }

    public static void setTint(Context c, String key, int tint) {
        prefs(c).edit().putInt(KEY_TINT_PER + key, tint).apply();
    }

    /** 把当前单组件的外观同步到全局默认与全部十个组件（「应用到全部」用） */
    public static void applyToAll(Context c, String key) {
        int a = alpha(c, key);
        int t = tint(c, key);
        SharedPreferences.Editor e = prefs(c).edit();
        e.putInt(KEY_ALPHA, a).putInt(KEY_TINT, t);
        String[] keys = {KEY_SMALL, KEY_LARGE, KEY_ENTRY_ONE, KEY_ENTRY_TWO, KEY_ENTRY_FIVE,
                KEY_CODES, KEY_CODES_BIG, KEY_CODES_MID, KEY_CODES_GRID, KEY_CODES_TINY};
        for (String k : keys) {
            e.putInt(KEY_ALPHA_PER + k, a).putInt(KEY_TINT_PER + k, t);
        }
        e.apply();
    }

    /**
     * 当前背景对应的圆角 drawable 资源。
     *
     * <p>为什么不是 setBackgroundColor：RemoteViews 的 setBackgroundColor 会把 View 的背景
     * 整个换成纯色 ColorDrawable，圆角 shape 被覆盖掉，组件就变成硬邦邦的方角。
     * 所以预置「底色 × 透明度」的 33 张圆角 shape（见 widget_bg_*_*.xml），
     * 这里按当前档位选一张，交给 setBackgroundResource —— 透明度和大 R 角就都保住了。
     * 滑块 0~100 量化到 10% 一档（共 11 档），肉眼几乎看不出跳变。</p>
     */
    public static int backgroundResId(Context c, String key) {
        return resIdFor(c, tint(c, key), alpha(c, key));
    }

    public static int backgroundResId(Context c) {
        return resIdFor(c, tint(c), alpha(c));
    }

    private static int resIdFor(Context c, int tint, int alpha) {
        char tone;
        switch (tint) {
            case TINT_TEAL:
                tone = 't';
                break;
            case TINT_DARK:
                tone = 'd';
                break;
            case TINT_WHITE:
            default:
                tone = 'w';
                break;
        }
        int pct = Math.round(alpha / 10f) * 10;
        if (pct < 0) {
            pct = 0;
        } else if (pct > 100) {
            pct = 100;
        }
        String name = "widget_bg_" + tone + "_" + String.format("%03d", pct);
        int id = c.getResources().getIdentifier(name, "drawable", c.getPackageName());
        // 找不到就退回纯白不透明那张，绝不返回 0（setBackgroundResource(0) 会清掉背景）
        return id != 0 ? id : c.getResources().getIdentifier(
                "widget_bg_w_100", "drawable", c.getPackageName());
    }

    /** 深色底要用浅字，浅色底用深字 */
    public static boolean isDarkTint(Context c) {
        return tint(c) == TINT_DARK;
    }

    public static boolean isDarkTint(Context c, String key) {
        return tint(c, key) == TINT_DARK;
    }
}
