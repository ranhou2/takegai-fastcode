package com.takegai.fastcode;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Base64;
import android.util.Log;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * 主题与本地配置中心。
 *
 * 所有配置都写在应用私有的 SharedPreferences 里（fastcode_prefs），
 * 不联网、不导出、不参与备份（见 manifest 的 allowBackup=false）。
 */
public final class ThemeManager {

    private static final String PREF_NAME = "fastcode_prefs";
    /** 身份码组的顺序（组内下标） */
    public static final String KEY_ORDER_CODE = "order_code";
    /** 合并成一个网格之后的顺序（1.64 起只有一个列表） */
    public static final String KEY_ORDER_ALL = "order_all";
    /** 旧的两组顺序键，只用于迁移 */
    public static final String KEY_ORDER_QUERY = "order_query";
    private static final String KEY_ICON_STYLE = "icon_style";

    /**
     * 三套桌面图标对应的 activity-alias 完整类名，必须与编译后的 AndroidManifest 一致。
     *
     * <p>坑：applicationId 在精简版/标准版是 com.takegai.fastcode.lite / .standard，
     * 但 namespace（也就是 Manifest 里 alias 类名真正的前缀）始终是 com.takegai.fastcode。
     * 所以这里必须用写死的完整类名，不能用 context.getPackageName() 去拼——
     * 那样在精简版/标准版会得到 com.takegai.fastcode.lite.LauncherBlue 这种不存在的组件，
     * setComponentEnabledSetting 会抛 IllegalArgumentException 直接闪退。</p>
     */
    private static final String[] LAUNCHER_ALIASES = {
            "com.takegai.fastcode.LauncherDefault",
            "com.takegai.fastcode.LauncherBlue",
            "com.takegai.fastcode.LauncherDark"
    };

    private ThemeManager() {
        // 工具类，不允许实例化
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    // ---------------------------------------------------------------- 深浅色

    /** 深浅色三种取法：跟随系统 / 一直浅色 / 一直深色 */
    public static final int DARK_FOLLOW_SYSTEM = 0;
    public static final int DARK_LIGHT = 1;
    public static final int DARK_DARK = 2;

    private static final String KEY_DARK_MODE = "dark_mode_choice";

    /** 用户选的是哪种模式，默认跟随系统 */
    public static int getDarkMode(Context context) {
        int v = prefs(context).getInt(KEY_DARK_MODE, DARK_FOLLOW_SYSTEM);
        return (v < 0 || v > 2) ? DARK_FOLLOW_SYSTEM : v;
    }

    public static void setDarkMode(Context context, int mode) {
        prefs(context).edit().putInt(KEY_DARK_MODE, mode).apply();
    }

    /** 当前是不是深色：跟随系统时读系统配置里的 night 位 */
    public static boolean isDark(Context context) {
        int mode = getDarkMode(context);
        if (mode == DARK_LIGHT) {
            return false;
        }
        if (mode == DARK_DARK) {
            return true;
        }
        int night = context.getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
        return night == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }

    // ---------------------------------------------------------------- UI style
    // 0 = FLAT   "QingJian": white page, mint-tinted flat rows
    // 1 = GLASS  "WuQing": mint gradient + frosted translucent cards
    // 2 = PAPER  "SuBai": #F7F8FA page, pure white cards with soft shadow
    public static final int UI_FLAT = 0;
    public static final int UI_GLASS = 1;
    public static final int UI_PAPER = 2;
    private static final String KEY_UI_STYLE = "ui_style";

    public static int getUiStyle(Context context) {
        int v = prefs(context).getInt(KEY_UI_STYLE, UI_GLASS);
        return (v < 0 || v > 2) ? UI_GLASS : v;
    }

    public static void setUiStyle(Context context, int style) {
        prefs(context).edit().putInt(KEY_UI_STYLE, style).apply();
    }

    // ---------------------------------------------------------------- 壁纸取色

    private static final String KEY_WALLPAPER_TINT = "wallpaper_tint_v1";

    /** 页面背景是否跟随手机壁纸取色，默认关（保持原来的纯 M3 surface） */
    public static boolean isWallpaperTint(Context context) {
        return prefs(context).getBoolean(KEY_WALLPAPER_TINT, false);
    }

    public static void setWallpaperTint(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY_WALLPAPER_TINT, on).apply();
    }

    // ---------------------------------------------------------------- 自定义壁纸

    /**
     * 自定义壁纸的版本号：0 = 未设置，非 0 = 已设置。
     *
     * <p>与「壁纸取色」完全独立：那个是从系统壁纸取种子色改角色色，这里是用户
     * 选的一张本地图片直接铺页面。每次设置 / 清除都自增，首页换肤的 skinKey
     * 和位图缓存都靠它判脏，换同一张图也能立刻生效。</p>
     */
    private static final String KEY_CUSTOM_WALLPAPER = "custom_wallpaper_v1";

    public static int getCustomWallpaperToken(Context context) {
        return prefs(context).getInt(KEY_CUSTOM_WALLPAPER, 0);
    }

    public static boolean hasCustomWallpaper(Context context) {
        return getCustomWallpaperToken(context) != 0;
    }

    public static void setCustomWallpaper(Context context, boolean on) {
        int token = prefs(context).getInt(KEY_CUSTOM_WALLPAPER, 0);
        int next = 0;
        if (on) {
            // 自增，跳过 0；回绕到负数也没关系，skinKey 用 long 接得住
            next = token == Integer.MAX_VALUE ? 1 : token + 1;
        }
        prefs(context).edit().putInt(KEY_CUSTOM_WALLPAPER, next).apply();
    }

    /**
     * 壁纸透明度（0~100，默认 72）。
     *
     * <p>数值越大壁纸越淡、页面底色越透出来；100 时完全透明，等同没设置。
     * 与「壁纸取色」无关，只影响自定义壁纸的绘制透明度。</p>
     */
    private static final String KEY_WALLPAPER_TRANSPARENCY = "custom_wallpaper_transparency_v1";

    public static final int WALLPAPER_TRANSPARENCY_DEFAULT = 72;

    public static int getWallpaperTransparency(Context context) {
        int value = prefs(context).getInt(KEY_WALLPAPER_TRANSPARENCY,
                WALLPAPER_TRANSPARENCY_DEFAULT);
        return (value < 0 || value > 100) ? WALLPAPER_TRANSPARENCY_DEFAULT : value;
    }

    public static void setWallpaperTransparency(Context context, int value) {
        prefs(context).edit().putInt(KEY_WALLPAPER_TRANSPARENCY,
                Math.max(0, Math.min(100, value))).apply();
    }

    // ---------------------------------------------------------------- 入口液态玻璃

    /**
     * 「我的入口」的跳转格子是否用液态玻璃，默认开。
     *
     * <p>开：薄纱底 + 倒角高光 + 贴边色散（{@code M3.liquidCard}）；
     * 关：回到磨砂白卡，只在长按拿起来时短暂变液态。</p>
     */
    private static final String KEY_ENTRY_LIQUID = "entry_liquid_v1";

    public static boolean isEntryLiquid(Context context) {
        return prefs(context).getBoolean(KEY_ENTRY_LIQUID, true);
    }

    public static void setEntryLiquid(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY_ENTRY_LIQUID, on).apply();
    }

    // ---------------------------------------------------------------- 底栏样式

    /** 底栏样式：0 = 实心胶囊（默认），1 = 玻璃胶囊，2 = 液态玻璃（带折射镜片） */
    public static final int BAR_SOLID = 0;
    public static final int BAR_GLASS = 1;
    public static final int BAR_LIQUID = 2;
    private static final String KEY_BAR_STYLE = "tab_bar_style_v1";

    public static int getBarStyle(Context context) {
        int v = prefs(context).getInt(KEY_BAR_STYLE, BAR_SOLID);
        return (v < 0 || v > 2) ? BAR_SOLID : v;
    }

    public static void setBarStyle(Context context, int style) {
        prefs(context).edit().putInt(KEY_BAR_STYLE, style).apply();
    }

    // ---------------------------------------------------------------- 卡片样式

    /** 卡片样式：0 = 玻璃（默认），1 = 纯黑（仅深色模式生效） */
    public static final int CARD_GLASS = 0;
    public static final int CARD_BLACK = 1;
    private static final String KEY_CARD_STYLE = "card_style_v1";

    public static int getCardStyle(Context context) {
        int v = prefs(context).getInt(KEY_CARD_STYLE, CARD_GLASS);
        return (v < 0 || v > 1) ? CARD_GLASS : v;
    }

    public static void setCardStyle(Context context, int style) {
        prefs(context).edit().putInt(KEY_CARD_STYLE, style).apply();
    }

    /**
     * 在 super.onCreate() 之前调用，保证 Activity 一创建就是正确的配色，
     * 不会出现"先白后黑"的闪屏。
     *
     * <p>设置页不是 Activity 了（{@link SettingsPanel}），这里只剩首页、取件码页
     * 和纯转交用的壳。</p>
     */
    public static void applyTheme(Activity activity) {
        activity.setTheme(isDark(activity) ? R.style.AppTheme_Dark : R.style.AppTheme_Light);
    }

    // ---------------------------------------------------------------- 图标顺序

    /**
     * 读取某一组（身份码 / 查询快递）的入口顺序，返回值是组内下标 0..count-1。
     * 数据损坏、或旧版本遗留的顺序，一律回退到默认顺序，绝不崩溃。
     */
    public static int[] getOrder(Context context, String key, int count) {
        int[] fallback = new int[count];
        for (int i = 0; i < count; i++) {
            fallback[i] = i;
        }
        String raw = prefs(context).getString(key, null);
        if (raw == null) {
            return fallback;
        }
        String[] parts = raw.split(",");
        if (parts.length != count) {
            return fallback;
        }
        int[] result = new int[count];
        boolean[] seen = new boolean[count];
        try {
            for (int i = 0; i < count; i++) {
                int value = Integer.parseInt(parts[i].trim());
                if (value < 0 || value >= count || seen[value]) {
                    return fallback;
                }
                seen[value] = true;
                result[i] = value;
            }
        } catch (NumberFormatException e) {
            return fallback;
        }
        return result;
    }

    public static void saveOrder(Context context, String key, int[] order) {
        if (order == null) {
            return;
        }
        final int count = order.length;
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < count; i++) {
            if (i > 0) {
                builder.append(',');
            }
            builder.append(order[i]);
        }
        prefs(context).edit().putString(key, builder.toString()).apply();
    }

    // ---------------------------------------------------------------- 每行个数

    /** 首页网格每行放几个：1 / 2 / 3 */
    private static final String KEY_COLUMNS = "grid_columns";

    public static int getColumns(Context context) {
        int v = prefs(context).getInt(KEY_COLUMNS, 1);
        return (v < 1 || v > 3) ? 1 : v;
    }

    public static void setColumns(Context context, int columns) {
        int v = Math.max(1, Math.min(3, columns));
        prefs(context).edit().putInt(KEY_COLUMNS, v).apply();
    }

    /** 首页「取件码」区块是否收起（只留标题行，列表和按钮都藏起来） */
    private static final String KEY_CODES_COLLAPSED = "codes_collapsed";

    public static boolean isCodesCollapsed(Context context) {
        return prefs(context).getBoolean(KEY_CODES_COLLAPSED, false);
    }

    public static void setCodesCollapsed(Context context, boolean collapsed) {
        prefs(context).edit().putBoolean(KEY_CODES_COLLAPSED, collapsed).apply();
    }
    /**
     * 读屏取码开关的键。
     *
     * <p>带 _v3：v2 那版首页按钮在「服务已授权」时点一下就把开关关掉，
     * 而用户点它的本意几乎总是「我想用」，于是好多人被自己关在了外面
     * （服务连着、按钮却不出现，看起来像坏了）。换键名把那次误关清掉一次，
     * 之后用户的开关照常记住。</p>
     */
    private static final String KEY_SCREEN_ON = "screen_on_v3";

    /**
     * 读屏取码开关。
     *
     * <p>默认开：用户既然到系统「无障碍」里把服务打开了，就是想让读屏能用，
     * 这时候再要求他回首页点一次开关纯属多一道。真正的开关是系统那个授权——
     * 没授权时服务连不上，开关开着也不会出现悬浮按钮，首页按钮也照旧显示「读屏取码」，
     * 所以默认开不会骗人。用户主动关掉会记住。</p>
     */
    public static boolean isScreenOn(Context context) {
        return prefs(context).getBoolean(KEY_SCREEN_ON, true);
    }

    public static void setScreenOn(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY_SCREEN_ON, on).apply();
        refreshScanTile(context);
    }

    /**
     * 上一次确认过「读屏真的在跑」。
     *
     * <p>用来分辨两种长得一样的情况：用户从来没授权过（不该打扰他），
     * 和授权本来好好的、装了一次新版本就没了（必须主动说一声）。
     * 只有后者会有这个标记。</p>
     */
    private static final String KEY_SCREEN_EVER_GRANTED = "screen_ever_granted";

    public static boolean wasScreenGranted(Context context) {
        return prefs(context).getBoolean(KEY_SCREEN_EVER_GRANTED, false);
    }

    public static void setScreenGranted(Context context, boolean granted) {
        prefs(context).edit().putBoolean(KEY_SCREEN_EVER_GRANTED, granted).apply();
    }

    /**
     * 读屏取码的方式：无障碍 / Shizuku / Root。
     *
     * <p>为什么要有三个：无障碍是这个应用最省事的一条路（不用额外授权、不耗电），
     * 但它在国产系统上最不稳——装一次新版本、MIUI 速冻一次、用户清一次后台，
     * 授权就没了，还得跑一趟系统设置。Shizuku 和 Root 走的是 shell 截屏，
     * 只要那两条授权在，就不会被系统随便撤掉。</p>
     *
     * <p>值是下标，不是字符串：界面上的顺序（无障碍 → Shizuku → 根）就是这里的顺序，
     * 存下标以后加一种方式只要往后排，老用户的选择不会错位。</p>
     */
    private static final String KEY_SCREEN_MODE = "screen_mode_v1";

    /** 无障碍：节点树 + 无障碍截屏，什么都不用额外装 */
    public static final int MODE_ACCESSIBILITY = 0;
    /** Shizuku：借 shell 权限截屏 */
    public static final int MODE_SHIZUKU = 1;
    /** Root：直接 su 截屏 */
    public static final int MODE_ROOT = 2;

    public static int getScreenMode(Context context) {
        int mode = prefs(context).getInt(KEY_SCREEN_MODE, MODE_ACCESSIBILITY);
        // 存坏了（改过包、清过数据）或还留着已下线的共享屏幕（3）就退回无障碍
        if (mode < MODE_ACCESSIBILITY || mode > MODE_ROOT) {
            mode = MODE_ACCESSIBILITY;
        }
        return mode;
    }

    public static void setScreenMode(Context context, int mode) {
        prefs(context).edit().putInt(KEY_SCREEN_MODE, mode).apply();
        refreshScanTile(context);
    }

    // ---------------------------------------------------------------- 启动页

    /** 打开应用默认落到哪一页：取件码 / 身份码 / 设置 */
    public static final int START_CODES = 0;
    public static final int START_IDENTITY = 1;
    public static final int START_SETTINGS = 2;

    private static final String KEY_START_PAGE = "start_page";

    public static int getStartPage(Context context) {
        int page = prefs(context).getInt(KEY_START_PAGE, START_CODES);
        // 存坏了或旧版本留下的值，一律退回取件码
        if (page < START_CODES || page > START_SETTINGS) {
            page = START_CODES;
        }
        return page;
    }

    public static void setStartPage(Context context, int page) {
        if (page < START_CODES || page > START_SETTINGS) {
            page = START_CODES;
        }
        prefs(context).edit().putInt(KEY_START_PAGE, page).apply();
    }

    /**
     * 让下拉快捷开关里的「取件码」磁贴重新读一遍状态，副标题在
     * 「点一下读屏 / 先授权」之间及时切换。
     *
     * <p>磁贴只有标准版才有：精简版 / 专业版没有这个组件，这里直接跳过，
     * 免得每次改配置都去问系统一次。</p>
     */
    public static void refreshScanTile(Context context) {
        if (context == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.N) {
            return;
        }
        if (!com.takegai.fastcode.FlavorConfig.hasScreenCapture()
                || com.takegai.fastcode.FlavorConfig.hasShellModes()) {
            return;
        }
        try {
            android.service.quicksettings.TileService.requestListeningState(context,
                    new ComponentName(context.getPackageName(),
                            "com.takegai.fastcode.screen.ScanTileService"));
        } catch (Throwable ignored) {
            // 系统没装磁贴、或 ROM 拦了这次调用：下次下拉时磁贴自己会刷新
        }
    }

    // ---------------------------------------------------------------- OCR 引擎

    /** 本地识别：Tesseract 找行 + PP-OCRv4 读码，全程不联网 */
    public static final int OCR_OFFLINE = 0;
    /** AI 识别：把截图发到用户自己填的 OpenAI 兼容视觉接口 */
    public static final int OCR_AI = 1;

    private static final String KEY_OCR_ENGINE = "ocr_engine_v1";

    public static int getOcrEngine(Context context) {
        int v = prefs(context).getInt(KEY_OCR_ENGINE, OCR_OFFLINE);
        return v == OCR_AI ? OCR_AI : OCR_OFFLINE;
    }

    public static void setOcrEngine(Context context, int engine) {
        prefs(context).edit().putInt(KEY_OCR_ENGINE,
                engine == OCR_AI ? OCR_AI : OCR_OFFLINE).apply();
    }

    /** AI 接口地址（OpenAI 兼容，可带 /v1，也可直接填到 /chat/completions） */
    private static final String KEY_AI_BASE = "ai_base";

    public static String getAiBase(Context context) {
        String v = prefs(context).getString(KEY_AI_BASE, "");
        return v == null ? "" : v.trim();
    }

    public static void setAiBase(Context context, String base) {
        prefs(context).edit().putString(KEY_AI_BASE, base == null ? "" : base.trim()).apply();
    }

    private static final String KEY_AI_KEY = "ai_key";
    private static final String KEY_AI_KEY_ENC = "ai_key_enc";
    /** 加密串前缀；没有这个前缀的是老版本明文，读出来会迁移 */
    private static final String AI_KEY_ENC_PREFIX = "v1:";

    /**
     * AI Key 不明文落盘。
     *
     * <p>Android 6.0+ 用 Android Keystore 里的 AES/GCM 密钥加密，IV 随机、跟密文一起存；
     * 6.0 以下没有 Keystore 的对称密钥接口，退回明文（这类设备本身也很少了）。
     * 加密失败也不阻塞保存，最差退回明文，读的时候按前缀判断。</p>
     */
    public static String getAiKey(Context context) {
        String enc = prefs(context).getString(KEY_AI_KEY_ENC, "");
        if (enc != null && enc.length() > 0) {
            if (!enc.startsWith(AI_KEY_ENC_PREFIX)) {
                return enc;
            }
            if (Build.VERSION.SDK_INT < 23) {
                return "";
            }
            try {
                return AiKeyCrypt.decrypt(enc.substring(AI_KEY_ENC_PREFIX.length()));
            } catch (Throwable t) {
                Log.w("FastCodePrefs", "ai key decrypt failed", t);
                return "";
            }
        }
        // 老版本明文：读一次就升级成密文
        String legacy = prefs(context).getString(KEY_AI_KEY, "");
        if (legacy != null && legacy.trim().length() > 0) {
            setAiKey(context, legacy);
            return legacy.trim();
        }
        return "";
    }

    public static void setAiKey(Context context, String key) {
        String v = key == null ? "" : key.trim();
        SharedPreferences.Editor edit = prefs(context).edit();
        if (v.length() == 0) {
            edit.remove(KEY_AI_KEY).remove(KEY_AI_KEY_ENC).apply();
            return;
        }
        String stored = v;
        if (Build.VERSION.SDK_INT >= 23) {
            try {
                stored = AI_KEY_ENC_PREFIX + AiKeyCrypt.encrypt(v);
            } catch (Throwable t) {
                // Keystore 偶发不可用时退回明文，至少功能别坏
                Log.w("FastCodePrefs", "ai key encrypt failed, store plain", t);
            }
        }
        edit.putString(KEY_AI_KEY_ENC, stored);
        edit.remove(KEY_AI_KEY);
        edit.apply();
    }

    private static final String KEY_AI_MODEL = "ai_model";

    public static String getAiModel(Context context) {
        String v = prefs(context).getString(KEY_AI_MODEL, "");
        return v == null ? "" : v.trim();
    }

    public static void setAiModel(Context context, String model) {
        prefs(context).edit().putString(KEY_AI_MODEL, model == null ? "" : model.trim()).apply();
    }

    // ---------------------------------------------------------------- 自动抓码

    // ---------------------------------------------------------------- 短信取码
    /**
     * 手动回补的窗口天数（1~7，默认 3）。
     *
     * <p>用户可在设置页里改；AutoCapture 每次按「now - N 天」查，重复扫到的码
     * 由 CodeStore 按码去重兜住，不需要记游标。</p>
     */
    private static final String KEY_SMS_DAYS = "sms_days";

    public static int getSmsDays(Context context) {
        int days = prefs(context).getInt(KEY_SMS_DAYS, 3);
        return (days < 1 || days > 7) ? 3 : days;
    }

    public static void setSmsDays(Context context, int days) {
        int v = Math.max(1, Math.min(7, days));
        prefs(context).edit().putInt(KEY_SMS_DAYS, v).apply();
    }

    /**
     * 自动记录：开一个前台服务，按固定间隔以 shell 身份增量查短信，认到码就入库。
     *
     * <p>默认开。它不申请短信权限、不读通知——只查 {@code content://sms/inbox} 里
     * 比上次游标更新的短信，间隔在设置里可选（见 {@link #getSmsIntervalSec}）。</p>
     */
    private static final String KEY_SMS_AUTO = "sms_auto";

    public static boolean isSmsAuto(Context context) {
        return prefs(context).getBoolean(KEY_SMS_AUTO, true);
    }

    public static void setSmsAuto(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY_SMS_AUTO, on).apply();
    }

    /**
     * 自动监听的检测间隔（秒）。
     *
     * <p>默认 30 秒。间隔越短越及时，但每次都要 fork 一个 shell 查 Provider，
     * 太密纯属白耗电——取件短信不赶那几十秒。可选 10 / 30 / 60 / 120 / 300。</p>
     */
    private static final String KEY_SMS_INTERVAL = "sms_interval_sec";

    private static final int[] SMS_INTERVALS = {10, 30, 60, 120, 300};

    public static int getSmsIntervalSec(Context context) {
        int sec = prefs(context).getInt(KEY_SMS_INTERVAL, 30);
        for (int allowed : SMS_INTERVALS) {
            if (allowed == sec) {
                return sec;
            }
        }
        return 30;
    }

    public static void setSmsIntervalSec(Context context, int seconds) {
        int v = 30;
        for (int allowed : SMS_INTERVALS) {
            if (allowed == seconds) {
                v = seconds;
                break;
            }
        }
        prefs(context).edit().putInt(KEY_SMS_INTERVAL, v).apply();
    }

    /** 间隔选项，设置页按这个顺序铺卡片 */
    public static int[] smsIntervals() {
        return SMS_INTERVALS.clone();
    }

    /**
     * 实时接收：短信到达时由系统广播直接送到 App，不再定时去查收件箱。
     *
     * <p>默认开。这条路要 RECEIVE_SMS 权限，有 root / Shizuku 时由 App 自己
     * {@code pm grant} 打开，不弹系统授权框；拿不到权限就自动退回定时轮询，
     * 不会出现「开关开着却什么都不抓」的空窗。</p>
     *
     * <p>它的好处是延迟接近 0、完全不轮询，前台服务连同常驻通知都可以撤掉。</p>
     */
    private static final String KEY_SMS_REALTIME = "sms_realtime";

    public static boolean isSmsRealtime(Context context) {
        return prefs(context).getBoolean(KEY_SMS_REALTIME, true);
    }

    public static void setSmsRealtime(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY_SMS_REALTIME, on).apply();
    }

    /**
     * 定时轮询处理到的最新短信 _id。
     *
     * <p>必须落盘：以前只存在内存里，进程被杀 / 开关关过一次 / 手机重启之后，
     * 服务会重新取「当前最新 _id」当基线，停机期间来的取件短信就被当成历史，
     * 永远不会自动入库。落盘之后重启接着上次的游标补，一条都不丢。</p>
     */
    private static final String KEY_SMS_LAST_ID = "sms_last_id";

    public static long getSmsLastId(Context context) {
        return prefs(context).getLong(KEY_SMS_LAST_ID, 0L);
    }

    public static void setSmsLastId(Context context, long id) {
        if (id <= 0) {
            return;
        }
        prefs(context).edit().putLong(KEY_SMS_LAST_ID, id).apply();
    }

    /** 间隔的中文说法：60 说「1 分钟」，120 说「2 分钟」，其余按秒 */
    public static String intervalLabel(Context context, int seconds) {
        if (seconds >= 60 && seconds % 60 == 0) {
            return context.getString(com.takegai.fastcode.R.string.sms_interval_minutes,
                    seconds / 60);
        }
        return context.getString(com.takegai.fastcode.R.string.sms_interval_seconds, seconds);
    }


    // ---------------------------------------------------------------- 隐藏的入口

    /** 用户手动隐藏掉的入口（存 JumpManager.Entry 的序号，逗号分隔） */
    private static final String KEY_HIDDEN = "hidden_entries";
    /**
     * 偏好结构版本。1.50 在身份码组中间插入了「驿收发身份码」，
     * 0..9 的下标整体后移，旧版本存的顺序/隐藏下标会指向错的入口，
     * 所以升到 2 时把这两项清空（用户最多重排一次，不会出错乱）。
     */
    private static final String KEY_SCHEMA = "prefs_schema";
    private static final int SCHEMA = 6;
    /** 强制阅读页是否已经看过：只在第一次安装后弹一次，之后永不弹 */
    private static final String KEY_SPLASH_DONE = "splash_done";

    public static boolean isSplashDone(Context context) {
        return prefs(context).getBoolean(KEY_SPLASH_DONE, false);
    }

    public static void setSplashDone(Context context) {
        prefs(context).edit().putBoolean(KEY_SPLASH_DONE, true).apply();
    }

    /** 入口下标变了就丢掉旧的排序与隐藏记录（只在版本升级后第一次启动时执行一次） */
    public static void ensureSchema(Context context) {
        if (prefs(context).getInt(KEY_SCHEMA, 1) >= SCHEMA) {
            return;
        }
        prefs(context).edit()
                .remove(KEY_ORDER_CODE)
                .remove(KEY_ORDER_QUERY)
                .remove(KEY_ORDER_ALL)
                .remove(KEY_HIDDEN)
                .putInt(KEY_SCHEMA, SCHEMA)
                .apply();
    }

    public static java.util.Set<Integer> getHidden(Context context) {
        java.util.Set<Integer> result = new java.util.HashSet<Integer>();
        String raw = prefs(context).getString(KEY_HIDDEN, null);
        if (raw == null || raw.length() == 0) {
            return result;
        }
        String[] parts = raw.split(",");
        for (int i = 0; i < parts.length; i++) {
            try {
                int v = Integer.parseInt(parts[i].trim());
                if (v >= 0 && v < JumpManager.entryCount()) {
                    result.add(v);
                }
            } catch (NumberFormatException ignored) {
                // 数据坏了就当作没隐藏，绝不让首页变成空的
            }
        }
        return result;
    }

    public static void setHidden(Context context, java.util.Set<Integer> hidden) {
        StringBuilder builder = new StringBuilder();
        if (hidden != null) {
            boolean first = true;
            for (Integer value : hidden) {
                if (value == null) {
                    continue;
                }
                if (!first) {
                    builder.append(',');
                }
                builder.append(value.intValue());
                first = false;
            }
        }
        prefs(context).edit().putString(KEY_HIDDEN, builder.toString()).apply();
    }

    // ---------------------------------------------------------------- 桌面图标
    public static int getIconStyle(Context context) {
        int style = prefs(context).getInt(KEY_ICON_STYLE, 0);
        return (style < 0 || style >= LAUNCHER_ALIASES.length) ? 0 : style;
    }

    /**
     * 通过启用/禁用 activity-alias 切换桌面图标。
     *
     * 注意顺序：先启用新的，再禁用旧的，避免出现"桌面上一个图标都没有"的空窗。
     * 使用 DONT_KILL_APP，切换图标不会杀掉当前进程。
     */
    public static void setIconStyle(Context context, int style) {
        if (style < 0 || style >= LAUNCHER_ALIASES.length) {
            return;
        }
        PackageManager pm = context.getPackageManager();
        String pkg = context.getPackageName();
        int enabled = PackageManager.COMPONENT_ENABLED_STATE_ENABLED;
        int disabled = PackageManager.COMPONENT_ENABLED_STATE_DISABLED;
        int flags = PackageManager.DONT_KILL_APP;

        // 某些国产 ROM / 用户手动禁用过组件时会抛 SecurityException / IllegalArgumentException。
        // 每一步都要包起来：以前没保护，点一下图标就闪退，或者新的没启用、旧的已禁用
        // 导致桌面图标整个消失。任何一步失败就整体回滚到当前样式。
        int rollback = getIconStyle(context);
        boolean ok = true;
        try {
            // ComponentName 的 package 用 applicationId，class 用写死的完整类名（见常量注释）。
            // 两个参数分开传，避免把 applicationId 当类名前缀拼错。
            pm.setComponentEnabledSetting(new ComponentName(pkg, LAUNCHER_ALIASES[style]), enabled, flags);
            for (int i = 0; i < LAUNCHER_ALIASES.length; i++) {
                if (i == style) {
                    continue;
                }
                pm.setComponentEnabledSetting(new ComponentName(pkg, LAUNCHER_ALIASES[i]), disabled, flags);
            }
        } catch (Throwable t) {
            ok = false;
        }
        if (!ok) {
            try {
                for (int i = 0; i < LAUNCHER_ALIASES.length; i++) {
                    pm.setComponentEnabledSetting(new ComponentName(pkg, LAUNCHER_ALIASES[i]),
                            i == rollback ? enabled : disabled, flags);
                }
            } catch (Throwable ignored) {
                // 回滚也失败就只能交给系统默认，至少不崩
            }
            return;
        }
        prefs(context).edit().putInt(KEY_ICON_STYLE, style).apply();
        // 快捷方式挂在「当前启用的那个图标」上，换图标后要重新下发一遍
        com.takegai.fastcode.widget.ShortcutSync.syncAsync(context);
    }

    /**
     * 用 PackageManager 里 alias 的真实启用状态校准 prefs。
     *
     * <p>prefs 记的样式和 PM 里的实际状态是两份真相。升级、恢复、某些 ROM 重置组件后
     * 可能不一致：prefs 说「蓝图标」、PM 里却是默认图标，此时用户在设置页点蓝图标
     * 会被 getIconStyle()==style 的短路挡掉，永远修不回来。启动时以 PM 为准回写。</p>
     */
    public static void reconcileIconStyle(Context context) {
        try {
            PackageManager pm = context.getPackageManager();
            String pkg = context.getPackageName();
            int live = -1;
            for (int i = 0; i < LAUNCHER_ALIASES.length; i++) {
                int state = pm.getComponentEnabledSetting(
                        new ComponentName(pkg, LAUNCHER_ALIASES[i]));
                if (state == PackageManager.COMPONENT_ENABLED_STATE_ENABLED) {
                    live = i;
                    break;
                }
            }
            if (live >= 0 && live != getIconStyle(context)) {
                prefs(context).edit().putInt(KEY_ICON_STYLE, live).apply();
            }
        } catch (Throwable ignored) {
            // 读不到就维持 prefs 原值，不影响启动
        }
    }

    /**
     * Android 6.0+ 的 AI Key 加密器。
     *
     * <p>单独放一个嵌套类，保证 API 21/22 设备上不会去加载 KeyGenParameterSpec
     * 这些 23 才有的类；外面只在 SDK_INT >= 23 时调用。</p>
     */
    @android.annotation.TargetApi(23)
    private static final class AiKeyCrypt {
        private static final String ALIAS = "fastcode_ai_key";

        private static SecretKey key() throws Exception {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            if (ks.containsAlias(ALIAS)) {
                return (SecretKey) ks.getKey(ALIAS, null);
            }
            KeyGenerator kg = KeyGenerator.getInstance(
                    android.security.keystore.KeyProperties.KEY_ALGORITHM_AES,
                    "AndroidKeyStore");
            kg.init(new android.security.keystore.KeyGenParameterSpec.Builder(ALIAS,
                    android.security.keystore.KeyProperties.PURPOSE_ENCRYPT
                            | android.security.keystore.KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(
                            android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(
                            android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setRandomizedEncryptionRequired(true)
                    .build());
            kg.generateKey();
            return (SecretKey) ks.getKey(ALIAS, null);
        }

        static String encrypt(String plain) throws Exception {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key());
            byte[] iv = cipher.getIV();
            byte[] body = cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8));
            ByteBuffer out = ByteBuffer.allocate(1 + iv.length + body.length);
            out.put((byte) iv.length);
            out.put(iv);
            out.put(body);
            return Base64.encodeToString(out.array(), Base64.NO_WRAP);
        }

        static String decrypt(String encoded) throws Exception {
            byte[] all = Base64.decode(encoded, Base64.NO_WRAP);
            int ivLen = all[0] & 0xff;
            byte[] iv = Arrays.copyOfRange(all, 1, 1 + ivLen);
            byte[] body = Arrays.copyOfRange(all, 1 + ivLen, all.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, iv));
            return new String(cipher.doFinal(body), StandardCharsets.UTF_8);
        }
    }
}
