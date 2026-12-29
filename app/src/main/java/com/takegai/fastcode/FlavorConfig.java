package com.takegai.fastcode;

import android.content.Context;

/**
 * 三个功能档位的统一开关与名称。
 *
 * <p>档位由 Gradle 的 productFlavor 决定，代码里<b>只认这一个入口</b>：
 * 界面上要判断「这个功能归不归当前版本」，一律问这里，不要在别处写
 * {@code "lite".equals(...)} 或者硬编码「专业版」「完整版」这种文案。
 * 名称本身来自 {@code src/<档位>/res/values/flavor.xml} 里的 app_name / flavor_tier。</p>
 *
 * <p>三档边界：</p>
 * <ul>
 *   <li>精简版 lite：只有「我的入口」快捷跳转</li>
 *   <li>标准版 standard：精简版 + 取件码 + 识别屏幕 + 预设取件点</li>
 *   <li>专业版 pro：全部功能（短信回补/监听、桌面小组件、后台保活）</li>
 * </ul>
 */
public final class FlavorConfig {

    public static final String LITE = "lite";
    public static final String STANDARD = "standard";
    public static final String PRO = "pro";

    private FlavorConfig() {
    }

    /** 当前构建档位：lite / standard / pro */
    public static String tier() {
        return BuildConfig.FLAVOR;
    }

    public static boolean isLite() {
        return LITE.equals(BuildConfig.FLAVOR);
    }

    public static boolean isPro() {
        return PRO.equals(BuildConfig.FLAVOR);
    }

    /** 取件码：列表、手动添加、粘贴识别、已取/撤销 */
    public static boolean hasCodes() {
        return !isLite();
    }

    /** 识别屏幕：读屏取码、截图识别、悬浮按钮 */
    public static boolean hasScreenCapture() {
        return !isLite();
    }

    /** Shizuku / Root 两条 shell 取屏路：只有专业版提供 */
    public static boolean hasShellModes() {
        return isPro();
    }

    /** 短信相关：手动回补、回补范围、自动记录、实时接收、检测间隔 */
    public static boolean hasSms() {
        return isPro();
    }

    /** 桌面小组件（显示取件码的那几个） */
    public static boolean hasWidget() {
        return isPro();
    }

    /** 预设取件点（地址簿）：标准版 / 专业版都有 */
    public static boolean hasAddressBook() {
        return !isLite();
    }

    /** 本地数据备份 / 恢复：有取件码数据的档位才有（标准版 / 专业版） */
    public static boolean hasBackup() {
        return !isLite();
    }

    /**
     * AI 智能助手：<b>仅专业版</b>。
     *
     * <p>实现代码放在 {@code src/pro}，标准版 / 精简版的编译单元里没有这个类，
     * 入口行也在 {@code SettingsFeature.applyTier()} 里按本开关收起——
     * 不是运行时藏一个能点的按钮。默认只跑本地规则，只有用户主动开启后才调外部模型。</p>
     */
    public static boolean hasAiAssistant() {
        return isPro();
    }


    /** 当前档位的应用显示名，如「取件快码-标准版」；来自 flavor 资源，不写死 */
    public static String displayName(Context context) {
        return context.getString(R.string.app_name);
    }

    /** 档位短名，如「标准版」 */
    public static String tierName(Context context) {
        String s = context.getString(R.string.flavor_tier);
        return s == null ? "" : s;
    }

    /**
     * 关于卡片第二行：只给版本号「v3.4.1」。
     *
     * <p>原来这里拼的是「软件名 + 版本」，而上面那行标题本来就是 app_name
     * （「取件快码-专业版」），两行连起来读是同一句话重复一遍。档位信息在标题里
     * 已经带了，这一行只留版本号；入口页页脚另有「专业版 v3.2.2」的短档位写法。</p>
     */
    public static String versionLine(Context context) {
        String version = versionName(context);
        return version.length() == 0 ? displayName(context) : "v" + version;
    }

    /** 版本名从 PackageManager 读，和构建脚本里的 versionName 只有一个来源 */
    public static String versionName(Context context) {
        try {
            String name = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0).versionName;
            return name == null ? "" : name;
        } catch (Throwable t) {
            return "";
        }
    }
}
