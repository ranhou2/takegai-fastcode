package com.takegai.fastcode.screen;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * 精简版的调试入口。
 *
 * <p>功能版（{@code src/full}）的那个探针要报读屏三条路的状态、喂短信、跑 OCR、
 * 打印取件码库，那些在这里一件都没有——精简版没有取件码，也就没有可调试的东西。
 * 这里只留「界面怎么走」这一小撮：真机触摸注入被 ROM 拦着的时候，
 * 靠它们打开设置页、按返回、收掉首启卡片、把入口换位，才能截图核对。</p>
 *
 * <pre>
 * adb shell am broadcast -a com.takegai.fastcode.PROBE -p com.takegai.fastcode.lite \
 *     -n com.takegai.fastcode.lite/com.takegai.fastcode.screen.ProbeReceiver \
 *     --ey splash_off true
 * </pre>
 *
 * <p>和功能版一样挂着 {@code android.permission.DUMP}，只有 shell / root 能发。</p>
 */
public class ProbeReceiver extends BroadcastReceiver {

    public static final String ACTION = "com.takegai.fastcode.PROBE";
    private static final String TAG = "FastCodeScreen";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null || intent == null) {
            return;
        }
        final com.takegai.fastcode.MainActivity home = com.takegai.fastcode.MainActivity.alive;
        // 精简版主界面现在是 Compose 的 LiteActivity：调试命令改走它
        final com.takegai.fastcode.LiteActivity lite = com.takegai.fastcode.LiteActivity.alive;

        // 调度方式 / 界面风格：改完让首页重建皮肤
        if (intent.hasExtra("dark_mode")) {
            com.takegai.fastcode.ThemeManager.setDarkMode(context,
                    intent.getIntExtra("dark_mode", 0));
            reapply(home, lite);
            android.util.Log.i(TAG, "probe: dark_mode=" + intent.getIntExtra("dark_mode", 0));
        }
        if (intent.hasExtra("ui_style")) {
            com.takegai.fastcode.ThemeManager.setUiStyle(context,
                    intent.getIntExtra("ui_style", 1));
            reapply(home, lite);
            android.util.Log.i(TAG, "probe: ui_style=" + intent.getIntExtra("ui_style", 1));
        }
        // 切换桌面图标（0 默认 / 1 蓝 / 2 深），回归 alias 组件名拼接是否闪退。
        if (intent.hasExtra("set_icon_style")) {
            int iconStyle = intent.getIntExtra("set_icon_style", 0);
            com.takegai.fastcode.ThemeManager.setIconStyle(context, iconStyle);
            reapply(home, lite);
            android.util.Log.i(TAG, "probe: icon_style=" + iconStyle);
        }

        // 收掉首启说明层：截图核对前先发这一条
        if (intent.getBooleanExtra("splash_off", false)) {
            if (home != null) {
                home.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        home.dismissSplashForProbe();
                    }
                });
            } else if (lite != null) {
                lite.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        lite.dismissSplashForProbe();
                    }
                });
            }
        }

        // 打开设置页；带 addr_dialog 时直接摊开地址弹窗（精简版没有地址簿，参数会被忽略）
        if (intent.hasExtra("page")) {
            final int target = intent.getIntExtra("page", 0);
            if (home != null) {
                home.showSettings(target, false);
                android.util.Log.i(TAG, "probe: settings page opened, page=" + target);
            } else if (lite != null) {
                lite.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        lite.showPageForProbe(target);
                    }
                });
                android.util.Log.i(TAG, "probe: lite page opened, page=" + target);
            }
        }

        // 把设置层滚到底
        if (intent.getBooleanExtra("settings_bottom", false) && home != null) {
            home.runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    home.scrollSettingsBottom();
                }
            });
        }

        // 模拟一次入口拖动落点：--ez drag_entry true --ei from 0 --ei to 2
        if (intent.getBooleanExtra("drag_entry", false) && home != null) {
            final int from = intent.getIntExtra("from", 0);
            final int to = intent.getIntExtra("to", 1);
            home.runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    android.view.View v = home.findViewById(
                            com.takegai.fastcode.R.id.row_all);
                    if (v instanceof com.takegai.fastcode.widget.IconRowLayout) {
                        ((com.takegai.fastcode.widget.IconRowLayout) v).moveItem(from, to);
                        android.util.Log.i(TAG, "probe: drag_entry " + from + "->" + to);
                    }
                }
            });
        }

        // 把「我的入口」顺序整体翻转，验证首页 / 快捷方式 / 桌面组件是否跟着换
        if (intent.getBooleanExtra("reverse_order", false)) {
            if (home != null) {
                home.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        home.reverseEntryOrderForProbe();
                        android.util.Log.i(TAG, "probe: entry order reversed");
                    }
                });
            } else if (lite != null) {
                lite.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        lite.reverseEntriesForProbe();
                        android.util.Log.i(TAG, "probe: entry order reversed");
                    }
                });
            }
        }

        // 直接触发一次入口跳转：--ei jump_entry 2（2 = TAOBAO_CAINIAO，按 Entry.ordinal）
        if (intent.hasExtra("jump_entry")) {
            int ord = intent.getIntExtra("jump_entry", -1);
            com.takegai.fastcode.JumpManager.Entry[] all = com.takegai.fastcode.JumpManager.Entry.values();
            if (ord >= 0 && ord < all.length) {
                com.takegai.fastcode.JumpManager.jump(context, all[ord]);
                android.util.Log.i(TAG, "probe: jump_entry " + all[ord]);
            }
        }

        // 远程按一次返回键（input keyevent 被 ROM 拦了时用这条）
        if (intent.getBooleanExtra("back", false)) {
            if (home != null) {
                home.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        home.onBackPressed();
                    }
                });
            } else if (lite != null) {
                lite.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        lite.backForProbe();
                    }
                });
            }
        }
    }

    private void reapply(final com.takegai.fastcode.MainActivity home,
                         final com.takegai.fastcode.LiteActivity lite) {
        if (home != null) {
            home.runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    home.reapplySkin();
                }
            });
        } else if (lite != null) {
            lite.runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    lite.reloadThemeForProbe();
                }
            });
        }
    }
}
