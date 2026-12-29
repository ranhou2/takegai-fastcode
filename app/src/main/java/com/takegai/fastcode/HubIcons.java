package com.takegai.fastcode;

import android.content.Context;
import android.graphics.drawable.Drawable;

/**
 * 设置页图标：直接用麻薯（ui.feice.mochi.demo）随包的 Ionicons 8.1.0 字形，
 * 编译期已转成 {@code res/drawable/ic_hub_*.xml} 矢量图，运行期不再自己画路径。
 *
 * <p>设置页一律用「无底色线条图标」：不再铺彩色渐变方块，图标直接落在白卡上，
 * 由调用方用 {@code setColorFilter} 染成当前皮肤的主文字色，深浅色共用一套资源。</p>
 */
public final class HubIcons {

    public static final int APPEARANCE = 0;
    public static final int SCREEN = 1;
    public static final int ADDRESS = 2;
    public static final int ABOUT = 3;
    public static final int SUPPORT = 4;
    public static final int WIDGET = 5;
    /** 取屏方式：滑块组，与「读屏取码」的扫描框区分语义 */
    public static final int TUNE = 6;
    /** 深色模式：月亮 */
    public static final int DARK = 7;
    /** 定时记录短信：对话气泡 */
    public static final int SMS = 8;
    /** 回补范围：日历 */
    public static final int DAYS = 9;
    /** 本机：手机轮廓 */
    public static final int DEVICE = 10;
    /** 外观/配色：调色板 */
    public static final int PALETTE = 11;
    /** 数据与备份：向下箭头落进托盘 */
    public static final int BACKUP = 12;

    private static final int[] RES = {
            R.drawable.ic_hub_look,       // APPEARANCE（页面标题旁的调色板）
            R.drawable.ic_hub_scan,       // SCREEN
            R.drawable.ic_hub_location,   // ADDRESS
            R.drawable.ic_hub_info,       // ABOUT
            R.drawable.ic_hub_help,       // SUPPORT
            R.drawable.ic_hub_widget,     // WIDGET
            R.drawable.ic_hub_options,    // TUNE
            R.drawable.ic_hub_dark,       // DARK
            R.drawable.ic_hub_chat,       // SMS
            R.drawable.ic_hub_calendar,   // DAYS
            R.drawable.ic_hub_device,     // DEVICE
            R.drawable.ic_hub_look,       // PALETTE（同 APPEARANCE）
            R.drawable.ic_hub_backup,     // BACKUP
    };

    private HubIcons() {
    }

    /** 取图标；字形为纯白，调用方负责 setColorFilter 上色 */
    public static Drawable get(Context context, int kind) {
        if (kind < 0 || kind >= RES.length) {
            kind = APPEARANCE;
        }
        return context.getResources().getDrawable(RES[kind], context.getTheme());
    }
}
