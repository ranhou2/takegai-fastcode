package com.takegai.fastcode.widget;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.drawable.Icon;
import android.os.Build;

import com.takegai.fastcode.JumpManager;
import com.takegai.fastcode.QuickJumpActivity;
import com.takegai.fastcode.R;
import com.takegai.fastcode.UiSkin;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 长按桌面图标弹出的快捷方式（App Shortcuts）。
 *
 * <p>2.8.9 之前这五项固定在 {@code res/xml/shortcuts.xml} 里，顺序是写死的，改不了；
 * 而且新加的淘宝闪购、美团永远进不去。现在改成运行时用 {@link ShortcutManager}
 * 动态下发：<b>列表和顺序都直接取首页当前显示项</b>
 * （与 1×1 / 1×2 组件同一份 {@link WidgetEntries#visible(Context)}），
 * 数量取桌面支持的上限（常见是 5 个）。在首页「+」里点数字换了顺序、关掉某项，
 * 长按菜单立刻跟着变。</p>
 *
 * <p>所以清单里那四处 {@code android.app.shortcuts} 元数据和 shortcuts.xml 都删掉了：
 * 静态项既不能改顺序，也不能和动态项共用 id（会抛「Manifest shortcut ID may not be
 * manipulated via APIs」），留着只会两套并存。</p>
 */
public final class ShortcutSync {

    /** 取不到桌面上限时的兜底个数，和各家的默认值一致 */
    private static final int FALLBACK_MAX = 5;

    private ShortcutSync() {
    }

    /**
     * 后台重算一遍。首页启动、改顺序、改勾选、换图标都会调它。
     *
     * <p>丢到线程里做是因为 ShortcutManager 是 binder 调用，首页 onCreate
     * 里不该为这个入口多等几毫秒；失败也一律吞掉——快捷方式只是顺手入口。</p>
     */
    public static void syncAsync(Context context) {
        if (context == null) {
            return;
        }
        final Context app = context.getApplicationContext() != null
                ? context.getApplicationContext() : context;
        new Thread(new Runnable() {
            @Override
            public void run() {
                sync(app);
            }
        }, "fastcode-shortcuts").start();
    }

    /** 同步下发。外部一般用 {@link #syncAsync(Context)}，这里留同步版给调试广播用。 */
    public static void sync(Context context) {
        if (context == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1) {
            return;
        }
        try {
            ShortcutManager sm = (ShortcutManager) context.getSystemService(Context.SHORTCUT_SERVICE);
            if (sm == null) {
                return;
            }
            List<JumpManager.Entry> ordered = WidgetEntries.visible(context);
            int max = maxCount(sm);
            ComponentName launcher = launcherActivity(context);

            List<ShortcutInfo> shortcuts = new ArrayList<ShortcutInfo>();
            for (int i = 0; i < ordered.size() && shortcuts.size() < max; i++) {
                JumpManager.Entry entry = ordered.get(i);
                String key = JumpManager.keyOf(entry);
                if (key.length() == 0) {
                    continue;
                }
                Intent intent = new Intent(context, QuickJumpActivity.class)
                        .setAction(QuickJumpActivity.ACTION_JUMP)
                        .putExtra(QuickJumpActivity.EXTRA_ENTRY, key);
                ShortcutInfo.Builder builder = new ShortcutInfo.Builder(context, "entry_" + key)
                        .setShortLabel(context.getString(shortLabelRes(entry)))
                        .setLongLabel(context.getString(JumpManager.titleRes(entry)))
                        .setIcon(iconOf(context, entry))
                        // rank 从 0 递增：桌面按它排，正好等于首页从上到下的顺序
                        .setRank(shortcuts.size())
                        .setIntent(intent);
                if (launcher != null) {
                    builder.setActivity(launcher);
                }
                shortcuts.add(builder.build());
            }

            if (shortcuts.isEmpty()) {
                sm.removeAllDynamicShortcuts();
            } else {
                sm.setDynamicShortcuts(shortcuts);
            }
        } catch (Throwable ignored) {
            // 个别 ROM 的 ShortcutManager 会抛 RuntimeException，不能影响首页
        }
    }

    /**
     * 调试用：按 rank 从 0 到 N 列出当前动态快捷方式，PROBE 广播打这一行。
     * 顺序对不对看这里就行，不用真去长按桌面。
     */
    public static String describe(Context context) {
        if (context == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1) {
            return "shortcuts: unsupported";
        }
        try {
            ShortcutManager sm = (ShortcutManager) context.getSystemService(Context.SHORTCUT_SERVICE);
            if (sm == null) {
                return "shortcuts: no service";
            }
            List<ShortcutInfo> list = new ArrayList<ShortcutInfo>(sm.getDynamicShortcuts());
            Collections.sort(list, new Comparator<ShortcutInfo>() {
                @Override
                public int compare(ShortcutInfo a, ShortcutInfo b) {
                    return a.getRank() - b.getRank();
                }
            });
            StringBuilder sb = new StringBuilder("shortcuts(").append(list.size()).append("):");
            for (ShortcutInfo info : list) {
                sb.append(' ').append(info.getRank()).append('=').append(info.getId());
            }
            return sb.toString();
        } catch (Throwable t) {
            return "shortcuts: error " + t;
        }
    }

    private static int maxCount(ShortcutManager sm) {
        try {
            int max = sm.getMaxShortcutCountPerActivity();
            return max > 0 ? max : FALLBACK_MAX;
        } catch (Throwable t) {
            return FALLBACK_MAX;
        }
    }

    /**
     * 动态快捷方式要挂在实际显示的那个图标上。三套图标是 activity-alias，
     * 只有一个是 enabled，{@code getLaunchIntentForPackage} 拿到的正是它。
     */
    private static ComponentName launcherActivity(Context context) {
        try {
            Intent launch = context.getPackageManager()
                    .getLaunchIntentForPackage(context.getPackageName());
            return launch == null ? null : launch.getComponent();
        } catch (Throwable t) {
            return null;
        }
    }

    private static Icon iconOf(Context context, JumpManager.Entry entry) {
        int res = WidgetEntries.iconRes(entry);
        if (res != 0) {
            return Icon.createWithResource(context, res);
        }
        // 小红书没有 PNG，沿用代码画的那张「书」字方标
        return Icon.createWithBitmap(UiSkin.xhsBitmap(context));
    }

    /** 长按菜单里显示的是 shortLabel：能短就短，一行放得下 */
    private static int shortLabelRes(JumpManager.Entry entry) {
        switch (entry) {
            case CAINIAO_CODE:
                return R.string.short_cainiao;
            case TAOBAO_CODE:
                return R.string.short_taobao;
            case TAOBAO_CAINIAO:
                return R.string.short_taobao_cainiao;
            case PDD_CODE:
                return R.string.short_pdd;
            case PDD_PICK:
                return R.string.short_pdd_pick;
            case JD_CODE:
                return R.string.short_jd;
            case TAOBAO_PENDING:
                return R.string.short_taobao_pending;
            case PDD_PENDING:
                return R.string.short_pdd_pending;
            case JD_PENDING:
                return R.string.short_jd_pending;
            case DOUYIN_PENDING:
                return R.string.short_douyin_pending;
            case DOUYIN_LITE_PENDING:
                return R.string.short_douyin_lite_pending;
            case KUAISHOU_PENDING:
                return R.string.short_kuaishou_pending;
            case DEWU_PENDING:
                return R.string.short_dewu_pending;
            case XHS_PENDING:
                return R.string.short_xhs_pending;
            case ELEME_PENDING:
                return R.string.short_eleme_pending;
            case MEITUAN_ORDER:
                return R.string.short_meituan_order;
            default:
                return R.string.app_name;
        }
    }
}
