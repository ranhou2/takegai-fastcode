package com.takegai.fastcode.screen;

import com.takegai.fastcode.code.OcrFlow;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import java.util.ArrayList;
import java.util.List;

import com.takegai.fastcode.ThemeManager;

/**
 * 自检 + 调试入口。
 *
 * <p>读屏有三条路（无障碍 / Shizuku / Root），出问题时的第一反应永远是「到底是哪一环没通」：
 * 开关没开？无障碍授权被系统收了？Shizuku 没在跑？给了权限但没点同意？su 不在？</p>
 *
 * <pre>
 * adb shell am broadcast -a com.takegai.fastcode.PROBE -p com.takegai.fastcode
 * adb logcat -d -s FastCodeScreen:*
 * </pre>
 *
 * <p>除了报状态，还能远程切换取屏方式（{@code --ei mode 1}）、立刻读一屏
 * （{@code --ez harvest true}）、造一条预设取件点（{@code --es preset "家|XX小区北门菜鸟驿站"}，
 * {@code --ez presets_clear true} 清空）和喂一段短信原文
 * （{@code --es feed "…取件码 8-3-2013…"}）。</p>
 *
 * <p><b>谁能发这个广播</b>：清单里给这个 receiver 挂了
 * {@code android:permission="android.permission.DUMP"}，这权限只有 shell、root
 * 和系统进程拿得到，普通应用发过来会被系统直接拦掉。所以「改取屏方式」「触发整屏 OCR」
 * 这两件事只有调试者能做——用系统自带的权限检查，比自己判 uid 可靠：
 * 广播在 onReceive 里根本拿不到发送方的 uid（{@code Binder.getCallingUid()}
 * 返回的是本应用自己），只能靠声明式权限来挡。</p>
 */
public class ProbeReceiver extends BroadcastReceiver {

    public static final String ACTION = "com.takegai.fastcode.PROBE";
    /** 拿一张图跑一遍识别规则（结果只打日志，不入库），用来量速度和验准确率 */
    public static final String ACTION_OCR_FILE = "com.takegai.fastcode.OCR_FILE";
    private static final String TAG = "FastCodeScreen";

    /**
     * 调试语料里的字面 {@code \n} 还原成换行。
     *
     * <p>adb shell 在 Windows 上会把参数里的换行折成空格，读屏回归没法直接喂
     * 多行文本；约定用两个字面字符 {@code \n} 代替。只作用于 PROBE 调试入口，
     * 真实短信 / 读屏拿到的文本不经过这里。</p>
     */
    private static String unescapeNewlines(String s) {
        if (s == null || s.indexOf("\\n") < 0) {
            return s;
        }
        return s.replace("\\n", "\n");
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (context == null) {
            return;
        }
        Context app = context.getApplicationContext();
        if (intent != null && ACTION_OCR_FILE.equals(intent.getAction())) {
            ocrFile(app, intent);
            return;
        }
        int mode = ThemeManager.getScreenMode(app);
        // 逐个模式问一遍「现在能不能用」，和设置页那三行显示的是同一套判断
        boolean a11y = CaptureMode.usable(app, ThemeManager.MODE_ACCESSIBILITY);
        boolean shizuku = CaptureMode.usable(app, ThemeManager.MODE_SHIZUKU);
        boolean root = CaptureMode.usable(app, ThemeManager.MODE_ROOT);
        StringBuilder sb = new StringBuilder();
        sb.append("probe: switchOn=").append(ScreenHarvest.isOn(app));
        sb.append(", mode=").append(mode).append('(').append(CaptureMode.label(app, mode)).append(')');
        sb.append(", usable[a11y=").append(a11y)
                .append(", shizuku=").append(shizuku)
                .append(", root=").append(root).append(']');
        sb.append(", a11yServiceOn=").append(ScreenHarvest.isServiceOn(app));
        sb.append(", everGranted=").append(ThemeManager.wasScreenGranted(app));
        sb.append(", shizuku[binder=").append(ShizukuShell.available())
                .append(", permitted=").append(ShizukuShell.permitted()).append(']');
        android.util.Log.i(TAG, sb.toString());

        if (intent == null) {
            return;
        }

        if (intent.hasExtra("mode")) {
            int want = intent.getIntExtra("mode", mode);
            ThemeManager.setScreenMode(app, want);
            // 切模式顺手把开关打开，否则切完还是没有小按钮
            ScreenHarvest.setOn(app, true);
            HarvestService.refresh(app);
            android.util.Log.i(TAG, "probe: mode set to " + ThemeManager.getScreenMode(app));
            // 切到 Shizuku 而还没同意时，顺手把 Shizuku 的授权框叫出来。
            // 这一步只能由用户点「允许」，代码没法代劳——Shizuku 的设计就是这样。
            if (want == ThemeManager.MODE_SHIZUKU
                    && ShizukuShell.available() && !ShizukuShell.permitted()) {
                ShizukuShell.request();
                android.util.Log.i(TAG, "probe: shizuku permission requested");
            }
        }
        if (intent.getBooleanExtra("harvest", false)) {
            ScreenHarvest.setOn(app, true);
            HarvestService.refresh(app);
            boolean accepted = HarvestService.harvestNow(app);
            android.util.Log.i(TAG, "probe: harvest requested, accepted=" + accepted);
        }
        // 立刻跑一次「回补三天短信」，验证解析 → 入库链路（不常驻、不轮询）。
        if (intent.getBooleanExtra("auto", false)) {
            final Context a = app;
            new Thread(new Runnable() {
                @Override
                public void run() {
                    AutoCapture.Result r = AutoCapture.backfill(a, ThemeManager.getScreenMode(a));
                    android.util.Log.i(TAG, "probe: backfill done, rows=" + r.rows
                            + ", recognized=" + r.recognized.size() + ", newCodes=" + r.added
                            + ", takenSkipped=" + r.skipped);
                }
            }, "fastcode-auto-probe").start();
        }
        // 与设置页点击走完全相同的路径（含弹小提示），用来核对用户真正看到的那句话
        if (intent.getBooleanExtra("autotoast", false)) {
            AutoCapture.runOnceAsync(app);
            android.util.Log.i(TAG, "probe: autotoast requested");
        }
        // 造一条带完整地址信息的码：验证小组件 / 列表的地址显示与「同地址聚一起」排序。
        // --es add_code 8-3-2013 --es place 菜鸟驿站 --es address 幸福小区3栋 --es courier 韵达
        if (intent.hasExtra("add_code")) {
            String code = intent.getStringExtra("add_code");
            String place = intent.getStringExtra("place");
            String address = intent.getStringExtra("address");
            String courier = intent.getStringExtra("courier");
            int r = com.takegai.fastcode.code.CodeStore.addEx(app, code, "probe", courier,
                    place, null, address, null, true);
            android.util.Log.i(TAG, "probe: add_code len=" + code.length() + " place=" + place
                    + " address=" + address + " result=" + r);
        }
        // 走「手动添加」那条入库路径（没有地址、来源写「手动」），验证首页会不会把它顶到最前
        // --es manual_code 8-1-2345
        if (intent.hasExtra("manual_code")) {
            String code = intent.getStringExtra("manual_code");
            com.takegai.fastcode.code.CodeSaver.Saved saved =
                    com.takegai.fastcode.code.CodeSaver.save(app, code, code, code, "手动", true);
            android.util.Log.i(TAG, "probe: manual_code len=" + code.length() + " new=" + saved.isNew()
                    + " addr=[" + saved.address + "]");
            com.takegai.fastcode.MainActivity home = com.takegai.fastcode.MainActivity.alive;
            if (home != null) {
                home.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        home.refreshCodesNow();
                    }
                });
            }
        }
        // 弹一次「识别到取件码」卡片，验排版和按钮，不用真等短信
        // --es new_code 8-1-2345
        if (intent.hasExtra("new_code")) {
            java.util.List<String> one = new java.util.ArrayList<String>();
            one.add(intent.getStringExtra("new_code"));
            NewCodeAlert.show(app, one);
            android.util.Log.i(TAG, "probe: new_code alert shown");
        }
        // 调试：收掉首启说明层。真机上触摸注入被 ROM 拦着，验证其它页面时
        // 这层会一直盖在首页上，截图核对前先发这一条：
        // adb shell am broadcast -a com.takegai.fastcode.PROBE --ez splash_off true
        if (intent.getBooleanExtra("splash_off", false)) {
            final com.takegai.fastcode.MainActivity home =
                    com.takegai.fastcode.MainActivity.alive;
            if (home != null) {
                home.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        home.dismissSplashForProbe();
                    }
                });
            }
        }
        // 调试：直接设置「入口液态玻璃」偏好并重刷皮肤（真机点不了开关时验证材质用）：
        // adb shell am broadcast -n com.takegai.fastcode/.screen.ProbeReceiver \
        //     -a com.takegai.fastcode.PROBE --ez entry_liquid true
        if (intent.hasExtra("entry_liquid")) {
            com.takegai.fastcode.ThemeManager.setEntryLiquid(app,
                    intent.getBooleanExtra("entry_liquid", true));
            final com.takegai.fastcode.MainActivity homeLiquid =
                    com.takegai.fastcode.MainActivity.alive;
            if (homeLiquid != null) {
                homeLiquid.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        homeLiquid.reapplySkin();
                    }
                });
            }
            android.util.Log.i(TAG, "probe: entry_liquid="
                    + com.takegai.fastcode.ThemeManager.isEntryLiquid(app));
        }
        // 调试：切到指定页（0 取件码 / 1 身份码 / 2 设置）。真机触控注入被 ROM 拦，
        // 验证非首屏时用它：
        // adb shell am broadcast -a com.takegai.fastcode.PROBE --ez tab true --ei index 1
        if (intent.getBooleanExtra("tab", false)) {
            final com.takegai.fastcode.MainActivity homeTab =
                    com.takegai.fastcode.MainActivity.alive;
            final int tabIndex = intent.getIntExtra("index", 1);
            if (homeTab != null) {
                homeTab.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        homeTab.showTabForProbe(tabIndex);
                    }
                });
                android.util.Log.i(TAG, "probe: tab " + tabIndex);
            }
        }
        // 调试：把设置层滚到底（检测间隔那一行在页面最下面，不滚截不到）
        // 入口换位自检（模拟一次拖动落点）：--ez drag_entry true --ei from 0 --ei to 2
        // 真机触控注入被 ROM 拦了，用它验证「换位 + 落盘 + 重启保留」这条链路
        if (intent.getBooleanExtra("drag_entry", false)) {
            final com.takegai.fastcode.MainActivity home =
                    com.takegai.fastcode.MainActivity.alive;
            final int from = intent.getIntExtra("from", 0);
            final int to = intent.getIntExtra("to", 1);
            if (home != null) {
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
        }
        // 调试：给「深色模式」分段控件打一串合成触摸事件
        //   --ez seg_drag true --ei from 0 --ei to 2
        // 真机上 shell 的 input 注入被 ROM 拒（INJECT_EVENTS），合成事件走
        // View.dispatchTouchEvent，经过的拦截、拖拽、吸附、回调和手指是同一条链路。
        if (intent.getBooleanExtra("seg_drag", false)) {
            final com.takegai.fastcode.MainActivity home =
                    com.takegai.fastcode.MainActivity.alive;
            final int from = intent.getIntExtra("from", 0);
            final int to = intent.getIntExtra("to", 2);
            if (home != null) {
                home.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        android.view.ViewGroup seg = home.findViewById(com.takegai.fastcode.R.id.seg_dark);
                        if (seg == null || seg.getChildCount() < 2) {
                            android.util.Log.w(TAG, "probe: seg_drag no view");
                            return;
                        }
                        final int n = seg.getChildCount();
                        final int a = Math.max(0, Math.min(n - 1, from));
                        final int b = Math.max(0, Math.min(n - 1, to));
                        final float y = seg.getHeight() / 2f;
                        final float x0 = seg.getChildAt(a).getX()
                                + seg.getChildAt(a).getWidth() / 2f;
                        final float x1 = seg.getChildAt(b).getX()
                                + seg.getChildAt(b).getWidth() / 2f;
                        final long down = android.os.SystemClock.uptimeMillis();
                        final int steps = 18;
                        final long stepMs = 16L;
                        final android.view.ViewGroup target = seg;
                        target.postDelayed(new Runnable() {
                            int i = -1;

                            @Override
                            public void run() {
                                long now = android.os.SystemClock.uptimeMillis();
                                if (i < 0) {
                                    sendTouch(target, android.view.MotionEvent.ACTION_DOWN,
                                            x0, y, down, now);
                                    i = 0;
                                    target.postDelayed(this, stepMs);
                                } else if (i <= steps) {
                                    float t = i / (float) steps;
                                    float x = x0 + (x1 - x0) * t;
                                    sendTouch(target, android.view.MotionEvent.ACTION_MOVE,
                                            x, y, down, now);
                                    i++;
                                    target.postDelayed(this, stepMs);
                                } else {
                                    sendTouch(target, android.view.MotionEvent.ACTION_UP,
                                            x1, y, down, now);
                                    android.util.Log.i(TAG, "probe: seg_drag " + a + "->" + b);
                                }
                            }
                        }, 400L);
                    }
                });
            }
        }
        // 调试：给底栏发合成触摸（真机 shell 注入被拦，走 dispatchTouchEvent 同一条链路）
        // --ez gear_press true --ez longdrag true：DOWN → 700ms 悬停 → 拖动 12 步 → UP → 1.2s 后单击
        if (intent.getBooleanExtra("gear_press", false)) {
            final com.takegai.fastcode.MainActivity home =
                    com.takegai.fastcode.MainActivity.alive;
            final boolean longdrag = intent.getBooleanExtra("longdrag", false);
            if (home != null) {
                home.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        final android.view.View gear =
                                home.findViewById(com.takegai.fastcode.R.id.tab_bar);
                        if (gear == null) {
                            android.util.Log.w(TAG, "probe: gear_press no view");
                            return;
                        }
                        final float x = gear.getWidth() / 2f;
                        final float y = gear.getHeight() / 2f;
                        final long down = android.os.SystemClock.uptimeMillis();
                        final int steps = 12;
                        final long stepMs = 16L;
                        final android.view.View target = gear;
                        target.postDelayed(new Runnable() {
                            int i = -1;
                            boolean clicked = false;

                            @Override
                            public void run() {
                                long now = android.os.SystemClock.uptimeMillis();
                                if (i < 0) {
                                    android.util.Log.i(TAG, "probe: gear DOWN");
                                    sendTouch(target, android.view.MotionEvent.ACTION_DOWN,
                                            x, y, down, now);
                                    i = 0;
                                    target.postDelayed(this, longdrag ? 120L : 16L);
                                } else if (longdrag && i == 0) {
                                    // 悬停 700ms：什么都不发，模拟长按
                                    android.util.Log.i(TAG, "probe: gear hold...");
                                    i = 1;
                                    target.postDelayed(this, 700L);
                                } else if (longdrag && i <= steps) {
                                    float t = i / (float) steps;
                                    float mx = x + (x - gear.getWidth() * 1.6f) * t;
                                    float my = y + (gear.getHeight() * 2.5f - y) * t;
                                    sendTouch(target, android.view.MotionEvent.ACTION_MOVE,
                                            mx, my, down, now);
                                    i++;
                                    target.postDelayed(this, stepMs);
                                } else if (!(longdrag && i < 999)) {
                                    if (!clicked) {
                                        android.util.Log.i(TAG, "probe: gear UP");
                                        sendTouch(target, android.view.MotionEvent.ACTION_UP,
                                                x, y, down, now);
                                        clicked = true;
                                        target.postDelayed(this, 1200L);
                                    } else {
                                        android.util.Log.i(TAG, "probe: gear click DOWN+UP");
                                        long d2 = android.os.SystemClock.uptimeMillis();
                                        sendTouch(target, android.view.MotionEvent.ACTION_DOWN,
                                                x, y, d2, d2);
                                        sendTouch(target, android.view.MotionEvent.ACTION_UP,
                                                x, y, d2, d2 + 60);
                                        i = 999;
                                    }
                                } else {
                                    i++;
                                    target.postDelayed(this, stepMs);
                                }
                            }
                        }, 200L);
                    }
                });
            }
        }
        // 调试：点一下滑动高亮的第 i 项（真机 shell 注入被拦，用合成事件走同一条链路）
        if (intent.getBooleanExtra("bar_tap", false)) {
            final com.takegai.fastcode.MainActivity home =
                    com.takegai.fastcode.MainActivity.alive;
            final int index = intent.getIntExtra("index", 1);
            if (home != null) {
                home.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        boolean col = "col".equals(intent.getStringExtra("bar"));
                        android.view.ViewGroup bar = home.findViewById(col
                                ? com.takegai.fastcode.R.id.seg_columns
                                : com.takegai.fastcode.R.id.action_bar);
                        if (bar == null || bar.getChildCount() <= index) {
                            android.util.Log.w(TAG, "probe: bar_tap no view");
                            return;
                        }
                        android.view.View item = bar.getChildAt(index);
                        float x = item.getX() + item.getWidth() / 2f;
                        float y = item.getY() + item.getHeight() / 2f;
                        long now = android.os.SystemClock.uptimeMillis();
                        sendTouch(bar, android.view.MotionEvent.ACTION_DOWN, x, y, now, now);
                        sendTouch(bar, android.view.MotionEvent.ACTION_UP, x, y, now, now + 60);
                        android.util.Log.i(TAG, "probe: bar_tap " + index);
                    }
                });
            }
        }
        // 调试：按住主按钮一段时长再松开（测按压手感：放大、跟手偏移、松手回弹）
        if (intent.getBooleanExtra("btn_press", false)) {
            final com.takegai.fastcode.MainActivity homeBp =
                    com.takegai.fastcode.MainActivity.alive;
            final long holdMs = intent.getIntExtra("hold", 700);
            final int dx = intent.getIntExtra("dx", 0);
            final int dy = intent.getIntExtra("dy", 0);
            if (homeBp != null) {
                homeBp.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        final android.view.View btn =
                                homeBp.findViewById(com.takegai.fastcode.R.id.btn_read_sms);
                        if (btn == null || btn.getWidth() == 0) {
                            android.util.Log.w(TAG, "probe: btn_press no view");
                            return;
                        }
                        final float x = btn.getWidth() / 2f + dx * btn.getResources()
                                .getDisplayMetrics().density;
                        final float y = btn.getHeight() / 2f + dy * btn.getResources()
                                .getDisplayMetrics().density;
                        final long now = android.os.SystemClock.uptimeMillis();
                        sendTouch(btn, android.view.MotionEvent.ACTION_DOWN, x, y, now, now);
                        android.util.Log.i(TAG, "probe: btn_press down hold=" + holdMs);
                        btn.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                sendTouch(btn, android.view.MotionEvent.ACTION_UP, x, y,
                                        now, android.os.SystemClock.uptimeMillis());
                                android.util.Log.i(TAG, "probe: btn_press up");
                            }
                        }, holdMs);
                    }
                });
            }
        }
        // 调试：直接设每行个数（合成点击在某些布局下会点偏，测试时用它还原）
        if (intent.hasExtra("columns")) {
            final com.takegai.fastcode.MainActivity home =
                    com.takegai.fastcode.MainActivity.alive;
            final int columns = intent.getIntExtra("columns", 3);
            if (home != null) {
                home.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        com.takegai.fastcode.ThemeManager.setColumns(app, columns);
                        home.reapplySkin();
                        android.util.Log.i(TAG, "probe: columns=" + columns);
                    }
                });
            }
        }
        // 调试：在「我的入口」上合成一次长按 + 拖动（真机 shell 注入被拦时的替代通路）
        if (intent.getBooleanExtra("entry_drag", false)) {
            final com.takegai.fastcode.MainActivity home =
                    com.takegai.fastcode.MainActivity.alive;
            final int to = intent.getIntExtra("to", 2);
            final int startIdx = intent.getIntExtra("from", 0);
            if (home != null) {
                home.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        android.view.View row = home.findViewById(
                                com.takegai.fastcode.R.id.row_all);
                        if (!(row instanceof android.view.ViewGroup)) {
                            android.util.Log.w(TAG, "probe: entry_drag no row");
                            return;
                        }
                        final android.view.ViewGroup group = (android.view.ViewGroup) row;
                        final int count = group.getChildCount();
                        if (count < 2) {
                            android.util.Log.w(TAG, "probe: entry_drag no tiles");
                            return;
                        }
                        final android.view.View first =
                                group.getChildAt(Math.min(count - 1, Math.max(0, startIdx)));
                        final android.view.View target =
                                group.getChildAt(Math.min(count - 1, to));
                        final int[] a = new int[2];
                        final int[] b = new int[2];
                        first.getLocationOnScreen(a);
                        target.getLocationOnScreen(b);
                        final float x0 = a[0] + first.getWidth() / 2f;
                        final float y0 = a[1] + first.getHeight() / 2f;
                        final float x1 = b[0] + target.getWidth() / 2f;
                        final float y1 = b[1] + target.getHeight() / 2f;
                        final android.view.View decor = home.getWindow().getDecorView();
                        final long down = android.os.SystemClock.uptimeMillis();
                        sendTouch(decor, android.view.MotionEvent.ACTION_DOWN, x0, y0, down, down);
                        // 等长按超时（500ms）过去，再开始移动
                        decor.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                final int steps = 10;
                                for (int i = 1; i <= steps; i++) {
                                    final float t = i / (float) steps;
                                    decor.postDelayed(new Runnable() {
                                        @Override
                                        public void run() {
                                            sendTouch(decor, android.view.MotionEvent.ACTION_MOVE,
                                                    x0 + (x1 - x0) * t, y0 + (y1 - y0) * t,
                                                    down, android.os.SystemClock.uptimeMillis());
                                        }
                                    }, (long) i * 40L);
                                }
                                decor.postDelayed(new Runnable() {
                                    @Override
                                    public void run() {
                                        sendTouch(decor, android.view.MotionEvent.ACTION_UP, x1, y1,
                                                down, android.os.SystemClock.uptimeMillis());
                                        android.util.Log.i(TAG, "probe: entry_drag done "
                                                + x0 + "," + y0 + " -> " + x1 + "," + y1);
                                    }
                                }, (steps + 2) * 40L);
                            }
                        }, 900L);
                    }
                });
            }
        }
        // 调试：在选项行上合成一次「按下 → 一路拖 → 抬起」，验药丸跟手与惯性飞行
        if (intent.getBooleanExtra("bar_drag", false)) {
            final com.takegai.fastcode.MainActivity home =
                    com.takegai.fastcode.MainActivity.alive;
            final int from = intent.getIntExtra("from", 0);
            final int to = intent.getIntExtra("to", 2);
            final int steps = Math.max(2, intent.getIntExtra("steps", 12));
            final int stepMs = Math.max(4, intent.getIntExtra("step_ms", 16));
            if (home != null) {
                home.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        boolean col = "col".equals(intent.getStringExtra("bar"));
                        final android.view.ViewGroup bar = home.findViewById(col
                                ? com.takegai.fastcode.R.id.seg_columns
                                : com.takegai.fastcode.R.id.action_bar);
                        if (bar == null || bar.getChildCount() <= Math.max(from, to)) {
                            android.util.Log.w(TAG, "probe: bar_drag no view");
                            return;
                        }
                        final float y = bar.getChildAt(0).getY()
                                + bar.getChildAt(0).getHeight() / 2f;
                        final float x0 = bar.getChildAt(from).getX()
                                + bar.getChildAt(from).getWidth() / 2f;
                        final float x1 = bar.getChildAt(to).getX()
                                + bar.getChildAt(to).getWidth() / 2f;
                        // 合成事件的 downTime 必须一致，VelocityTracker 才算得出速度
                        final long down = android.os.SystemClock.uptimeMillis();
                        sendTouch(bar, android.view.MotionEvent.ACTION_DOWN, x0, y, down, down);
                        for (int i = 1; i <= steps; i++) {
                            final int k = i;
                            bar.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    float t = k / (float) steps;
                                    float x = x0 + (x1 - x0) * t;
                                    sendTouch(bar, android.view.MotionEvent.ACTION_MOVE, x, y,
                                            down, down + (long) k * stepMs);
                                }
                            }, (long) k * stepMs);
                        }
                        bar.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                sendTouch(bar, android.view.MotionEvent.ACTION_UP, x1, y,
                                        down, down + (long) (steps + 1) * stepMs);
                                android.util.Log.i(TAG, "probe: bar_drag " + from + "->" + to);
                            }
                        }, (long) (steps + 1) * stepMs);
                    }
                });
            }
        }
        if (intent.getBooleanExtra("settings_bottom", false)) {
            final com.takegai.fastcode.MainActivity home = com.takegai.fastcode.MainActivity.alive;
            if (home != null) {
                home.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        home.scrollSettingsBottom();
                    }
                });
            }
        }
        // 调试：把库里所有记录按顺序打出来：核对「首页该显示哪些、有没有被挤掉」
        if (intent.getBooleanExtra("dump_codes", false)) {
            java.util.List<com.takegai.fastcode.code.PickupCode> all =
                    com.takegai.fastcode.code.CodeStore.all(app);
            android.util.Log.i(TAG, "probe: codes total=" + all.size());
            for (com.takegai.fastcode.code.PickupCode c : all) {
                android.util.Log.i(TAG, "probe code: " + c.code + " taken=" + c.taken
                        + " src=" + c.source + " t=" + c.time + " courier=[" + c.courier
                        + "] place=[" + c.place + "]");
            }
        }
        // 调试时误存的码，给一条命令删掉（同样只在 DUMP 权限下可用）
        if (intent.hasExtra("drop")) {
            String code = intent.getStringExtra("drop");
            com.takegai.fastcode.code.CodeStore.remove(app, code);
            android.util.Log.i(TAG, "probe: dropped code len=" + code.length());
        }
        // 视觉回归：把待取码顺序整个反转，验证 20 格组件跟随用户自定义排序
        if (intent.getBooleanExtra("reorder_reverse", false)) {
            List<com.takegai.fastcode.code.PickupCode> cur =
                    com.takegai.fastcode.code.CodeStore.pendingFirst(app);
            List<String> codes = new ArrayList<String>();
            for (com.takegai.fastcode.code.PickupCode item : cur) {
                if (!item.taken) {
                    codes.add(item.code);
                }
            }
            java.util.Collections.reverse(codes);
            com.takegai.fastcode.code.CodeStore.reorder(app, codes);
            android.util.Log.i(TAG, "probe: reorder reversed, n=" + codes.size());
        }
        // 代替手指点「已取」：验证「取过之后扫描不再重复识别」，同样只在 DUMP 权限下可用
        if (intent.hasExtra("take")) {
            String code = intent.getStringExtra("take");
            boolean taken = intent.getBooleanExtra("taken", true);
            com.takegai.fastcode.code.CodeStore.setTaken(app, code, taken);
            android.util.Log.i(TAG, "probe: code len=" + code.length() + " taken=" + taken);
        }
        // 调试：删掉指定码（逗号分隔），清掉回归测试灌进来的数据
        if (intent.hasExtra("remove_codes")) {
            String raw = intent.getStringExtra("remove_codes");
            String[] parts = raw == null ? new String[0] : raw.split(",");
            int removed = 0;
            for (int i = 0; i < parts.length; i++) {
                String code = parts[i].trim();
                if (code.length() == 0) {
                    continue;
                }
                com.takegai.fastcode.code.CodeStore.remove(app, code);
                removed++;
            }
            android.util.Log.i(TAG, "probe: remove_codes n=" + removed);
        }
        // 调试：把当前记录逐条打进日志，核对库里到底剩了什么
        if (intent.getBooleanExtra("list", false)) {
            java.util.List<com.takegai.fastcode.code.PickupCode> all =
                    com.takegai.fastcode.code.CodeStore.all(app);
            StringBuilder line = new StringBuilder();
            for (int i = 0; i < all.size(); i++) {
                com.takegai.fastcode.code.PickupCode c = all.get(i);
                if (line.length() > 0) {
                    line.append(" | ");
                }
                line.append(c.code).append('[').append(c.source)
                        .append(',').append(c.courier).append(',').append(c.place).append(']');
            }
            android.util.Log.i(TAG, "probe: list n=" + all.size() + " " + line);
        }
        // 把短信增量游标归零，让下一轮重扫最近短信（验证规则改动对真实短信的效果）
        if (intent.getBooleanExtra("resetsms", false)) {
            android.util.Log.i(TAG, "probe: sms cursor reset (no-op, backfill always scans 3 days)");
        }
        // 喂一段文本走「解析 → 入库」全链路：设备上默认短信应用会拦 content insert，
        // 没法造真短信，用这个入口验证真码确实会被自动抓码存下。
        if (intent.hasExtra("feed")) {
            final Context a = app;
            final String body = unescapeNewlines(intent.getStringExtra("feed"));
            // sender 可选：用来验证运营商短号（10086 等）被正确挡掉
            final String sender = intent.getStringExtra("sender");
            new Thread(new Runnable() {
                @Override
                public void run() {
                    com.takegai.fastcode.screen.ScreenHarvest.Result rr =
                            AutoCapture.feed(a, body, "sms", sender);
                    if (rr == null) {
                        android.util.Log.i(TAG, "probe: feed done rr=null");
                        return;
                    }
                    // 准确率回归：打印认出来的全部码（不只新增），对比期望值
                    android.util.Log.i(TAG, "probe: feed found=" + rr.found
                            + " added=" + rr.added);
                }
            }, "fastcode-auto-feed").start();
        }
        // 读屏识别回归：走 ScreenHarvest.save（extractScreenAll + 就近认公司），
        // 和短信那条 AutoCapture.feed 不是同一套规则，单独留一个入口
        if (intent.hasExtra("screen_feed")) {
            final String screenText = unescapeNewlines(intent.getStringExtra("screen_feed"));
            new Thread(new Runnable() {
                @Override
                public void run() {
                    com.takegai.fastcode.screen.ScreenHarvest.Result rr =
                            com.takegai.fastcode.screen.ScreenHarvest.save(app, screenText);
                    // 准确率回归：打印认出来的全部码（不只新增），对比期望值
                    android.util.Log.i(TAG, "probe: screen_feed found=" + rr.found
                            + " added=" + rr.added);
                }
            }, "fastcode-screen-feed").start();
        }
        // 视觉回归用：切深色模式（0 跟随 / 1 浅 / 2 深）和界面风格（0 青简 / 1 雾青 / 2 素白）。
        // 改完让首页重建，不必去设置页一层层点。只在 DUMP 权限下可用。
        if (intent.hasExtra("dark_mode")) {
            com.takegai.fastcode.ThemeManager.setDarkMode(app,
                    intent.getIntExtra("dark_mode", 0));
            com.takegai.fastcode.MainActivity home = com.takegai.fastcode.MainActivity.alive;
            if (home != null) {
                home.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        // 必须 recreate 而不是 reapplySkin：列表行、胶囊图标这些是
                        // 构建时按当时的颜色染好的，reapplySkin 只换背景不重建它们，
                        // 截出来的图会是「半深半浅」的旧帧——和用户真在设置里切完不一样。
                        home.recreate();
                    }
                });
            }
            android.util.Log.i(TAG, "probe: dark_mode=" + intent.getIntExtra("dark_mode", 0));
        }
        // 切换桌面图标（0 默认 / 1 蓝 / 2 深），用来回归 standard/lite 上
        // alias 组件名拼接是否正确——之前用 getPackageName() 拼会闪退。
        if (intent.hasExtra("set_icon_style")) {
            int iconStyle = intent.getIntExtra("set_icon_style", 0);
            com.takegai.fastcode.ThemeManager.setIconStyle(app, iconStyle);
            android.util.Log.i(TAG, "probe: icon_style=" + iconStyle);
        }
        if (intent.hasExtra("ui_style")) {
            com.takegai.fastcode.ThemeManager.setUiStyle(app,
                    intent.getIntExtra("ui_style", 1));
            com.takegai.fastcode.MainActivity home = com.takegai.fastcode.MainActivity.alive;
            if (home != null) {
                home.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        home.reapplySkin();
                    }
                });
            }
            android.util.Log.i(TAG, "probe: ui_style=" + intent.getIntExtra("ui_style", 1));
        }

        // 造一条预设取件点（格式「标签|完整位置」）：验证「扫描后自动贴标签」用。
        // 和 drop / feed 一样只在 DUMP 权限下可用，普通应用发不进来。
        if (intent.hasExtra("preset")) {
            String rawPreset = intent.getStringExtra("preset");
            int bar = rawPreset == null ? -1 : rawPreset.indexOf('|');
            if (bar <= 0 || bar >= rawPreset.length() - 1) {
                android.util.Log.w(TAG, "probe: preset wants label|address, got=" + rawPreset);
            } else {
                String label = rawPreset.substring(0, bar).trim();
                String address = rawPreset.substring(bar + 1).trim();
                com.takegai.fastcode.code.AddressBook.add(app, label, address);
                android.util.Log.i(TAG, "probe: preset added, count="
                        + com.takegai.fastcode.code.AddressBook.count(app)
                        + ", label=" + label + ", address=" + address);
            }
        }
        if (intent.getBooleanExtra("presets", false)) {
            java.util.List<com.takegai.fastcode.code.AddressBook.Preset> presets =
                    com.takegai.fastcode.code.AddressBook.all(app);
            StringBuilder dump = new StringBuilder("probe: presets=" + presets.size());
            for (int i = 0; i < presets.size(); i++) {
                dump.append(" [").append(presets.get(i).label).append('=')
                        .append(presets.get(i).address).append(']');
            }
            android.util.Log.i(TAG, dump.toString());
        }
        // 删掉指定的一条预设（按地址精确匹配）：造完测试数据只清自己加的那条，
        // 别动用户自己存的。和 presets_clear 一样只在 DUMP 权限下可用。
        if (intent.hasExtra("preset_drop")) {
            String target = intent.getStringExtra("preset_drop");
            java.util.List<com.takegai.fastcode.code.AddressBook.Preset> presets =
                    com.takegai.fastcode.code.AddressBook.all(app);
            int removed = 0;
            for (int i = 0; i < presets.size(); i++) {
                if (presets.get(i).address.equals(target)) {
                    com.takegai.fastcode.code.AddressBook.remove(app, presets.get(i).id);
                    removed++;
                }
            }
            android.util.Log.i(TAG, "probe: preset dropped=" + target + ", removed=" + removed);
        }
        // 清空预设地址：造完测试数据不用回界面一条条点删除
        if (intent.getBooleanExtra("presets_clear", false)) {
            java.util.List<com.takegai.fastcode.code.AddressBook.Preset> presets =
                    com.takegai.fastcode.code.AddressBook.all(app);
            for (int i = 0; i < presets.size(); i++) {
                com.takegai.fastcode.code.AddressBook.remove(app, presets.get(i).id);
            }
            android.util.Log.i(TAG, "probe: presets cleared, removed=" + presets.size());
        }
        // 直接打开设置页的第 N 页（0 入口 / 1 外观 / 2 读屏 / 3 支持 / 4 关于 / 5 预设取件点）。
        // 加 --ez addr_dialog true 会顺带弹出「添加取件点」对话框，用来截图核对排版。
        // 设置页本身不对外暴露，只有 shell/root 能经这里进去。
        if (intent.hasExtra("set_sms_days")) {
            int d = intent.getIntExtra("set_sms_days", 3);
            com.takegai.fastcode.ThemeManager.setSmsDays(app, d);
            com.takegai.fastcode.MainActivity home = com.takegai.fastcode.MainActivity.alive;
            if (home != null) {
                home.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        home.refreshFeatureButtons();
                    }
                });
            }
            android.util.Log.i(TAG, "probe: sms_days=" + d);
        }
        // 开关短信自动记录 + 立刻起停服务：--ez sms_auto true / false
        // 用来验证「前台服务有没有在 5 秒内 startForeground」，界面点不到这一层
        // 短信自动记录自检：--ez sms_probe true
        // 直接跑一遍服务和手动回补共用的那条 root/shizuku 查询，把条数和前两行打出来
        if (intent.getBooleanExtra("sms_probe", false)) {
            final Context ctx = app;
            new Thread(new Runnable() {
                @Override
                public void run() {
                    java.io.File dir = CaptureMode.shotDir(ctx);
                    java.io.File f = new java.io.File(dir, "sms_probe.txt");
                    String cmd = "rm -f " + f.getAbsolutePath()
                            + "; content query --uri content://sms/inbox --projection _id:date:body"
                            + " --sort 'date DESC' > " + f.getAbsolutePath()
                            + " 2>> " + f.getAbsolutePath()
                            + "; c=$?; chmod 666 " + f.getAbsolutePath()
                            + " 2>/dev/null; exit $c";
                    String out = null;
                    int mode = ThemeManager.getScreenMode(ctx);
                    if (mode == ThemeManager.MODE_ROOT) {
                        out = CaptureMode.RootShell.execForOutput(cmd, f);
                    }
                    if (out == null) {
                        out = ShizukuShell.execForOutput(cmd, f);
                    }
                    if (out == null) {
                        android.util.Log.w(TAG, "probe sms: query returned null");
                        return;
                    }
                    String[] lines = out.split("\n");
                    android.util.Log.i(TAG, "probe sms: chars=" + out.length() + " lines=" + lines.length);
                    for (int i = 0; i < lines.length && i < 2; i++) {
                        android.util.Log.i(TAG, "probe sms row: " + lines[i]);
                    }
                }
            }, "sms-probe").start();
        }
        // 检测间隔：--ei sms_interval 10；顺带把已经扫过的次数打出来（--ez sms_ticks true）
        if (intent.hasExtra("sms_interval")) {
            int sec = intent.getIntExtra("sms_interval", 30);
            ThemeManager.setSmsIntervalSec(app, sec);
            SmsWatchService.onIntervalChanged(app);
            android.util.Log.i(TAG, "probe: sms_interval=" + ThemeManager.getSmsIntervalSec(app)
                    + " ticks=" + SmsWatchService.tickCount());
        }
        if (intent.getBooleanExtra("sms_ticks", false)) {
            android.util.Log.i(TAG, "probe: ticks=" + SmsWatchService.tickCount()
                    + " interval=" + ThemeManager.getSmsIntervalSec(app));
        }
        if (intent.hasExtra("sms_auto")) {
            boolean on = intent.getBooleanExtra("sms_auto", false);
            ThemeManager.setSmsAuto(app, on);
            SmsWatchService.sync(app);
            android.util.Log.i(TAG, "probe: sms_auto=" + on);
        }
        // 实时接收自检：--ez sms_realtime true/false 切换；--ez sms_state true 打印当前状态
        if (intent.hasExtra("sms_realtime")) {
            boolean on = intent.getBooleanExtra("sms_realtime", false);
            ThemeManager.setSmsRealtime(app, on);
            if (on) {
                SmsReceiver.ensurePermissionAsync(app, null);
            } else {
                SmsWatchService.sync(app);
            }
            android.util.Log.i(TAG, "probe: sms_realtime=" + on);
        }
        if (intent.getBooleanExtra("sms_state", false)) {
            android.util.Log.i(TAG, "probe: realtime=" + ThemeManager.isSmsRealtime(app)
                    + " perm=" + SmsReceiver.hasPermission(app)
                    + " auto=" + ThemeManager.isSmsAuto(app)
                    + " lastId=" + ThemeManager.getSmsLastId(app)
                    + " ticks=" + SmsWatchService.tickCount()
                    + " interval=" + ThemeManager.getSmsIntervalSec(app));
        }
        // 造真短信的三条路在这台镜像上都走不通：modem 没开 console（adb emu 拒连）、
        // content insert 被默认短信应用拦、root 也不放行。从探针里直接构造一条
        // SMS-DELIVER PDU 喂给实时接收器——绕过的只有 telephony 栈，
        // PDU 解析 / 正文提取 / 去重 / 入库走的都是和系统广播同一条链。
        // 用 tools/acc_test.py 同款 PDU 生成（见 make_sms_pdu 函数）。
        if (intent.hasExtra("sms_pdu")) {
            String hex = intent.getStringExtra("sms_pdu");
            try {
                byte[] pdu = new byte[hex.length() / 2];
                for (int i = 0; i < pdu.length; i++) {
                    pdu[i] = (byte) Integer.parseInt(hex.substring(i * 2, i * 2 + 2), 16);
                }
                android.content.Intent sms = new android.content.Intent(
                        android.provider.Telephony.Sms.Intents.SMS_RECEIVED_ACTION);
                sms.putExtra("pdus", new byte[][]{pdu});
                sms.putExtra("format", "3gpp");
                new SmsReceiver().onReceive(app, sms);
                android.util.Log.i(TAG, "probe: sms_pdu delivered len=" + pdu.length);
            } catch (Throwable t2) {
                android.util.Log.w(TAG, "probe: sms_pdu failed", t2);
            }
        }

        if (intent.getBooleanExtra("sms_days_page", false)) {
            com.takegai.fastcode.MainActivity home = com.takegai.fastcode.MainActivity.alive;
            if (home != null) {
                home.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        home.showSettings(7, false);
                    }
                });
            }
        }
        if (intent.hasExtra("page")) {
            int target = intent.getIntExtra("page", 0);
            try {
                com.takegai.fastcode.MainActivity home = com.takegai.fastcode.MainActivity.alive;
                if (home != null) {
                    // 和首页点「设置」走同一条路（同一层 View，同一套进退场）
                    home.showSettings(target, intent.getBooleanExtra("addr_dialog", false));
                    android.util.Log.i(TAG, "probe: settings page opened, page=" + target);
                } else {
                    // 首页还没起来：先把首页叫起来，设置层下次再开
                    Intent open = new Intent(app, com.takegai.fastcode.MainActivity.class);
                    open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    app.startActivity(open);
                    android.util.Log.w(TAG, "probe: home not alive, started it");
                }
            } catch (Throwable t) {
                android.util.Log.w(TAG, "probe: open settings failed", t);
            }
        }

        // 搜索调试：adb input text 只支持 ASCII，中文查询词灌不进去。先开设置
        // 入口页（配合 --ei page 0），等滑入完成再直接过滤。
        if (intent.hasExtra("search")) {
            final String query = intent.getStringExtra("search");
            final com.takegai.fastcode.MainActivity home = com.takegai.fastcode.MainActivity.alive;
            if (home != null) {
                home.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        home.getWindow().getDecorView().postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                home.probeSearch(query);
                                android.util.Log.i(TAG, "probe: search q=" + query);
                            }
                        }, 900);
                    }
                });
            }
        }

        // 免责声明弹窗：真机 shell 的 input 注入常被系统安全策略拒绝（INJECT_EVENTS），
        // 这里直接从应用上下文弹出，用来核对真机上的长文本渲染与深浅色。
        if (intent.getBooleanExtra("show_disclaimer", false)) {
            try {
                // 必须用前台 Activity 作 context：application context 弹窗会抛 BadTokenException
                android.app.Activity activity = com.takegai.fastcode.MainActivity.alive;
                android.content.Context ctx = activity != null ? activity : app;
                com.takegai.fastcode.SettingsPanel.showDisclaimerDialog(ctx);
                android.util.Log.i(TAG, "probe: disclaimer dialog shown");
            } catch (Throwable t) {
                android.util.Log.w(TAG, "probe: show disclaimer failed", t);
            }
        }

        // 小组件外观调试：直接设透明度 / 底色，省得在设置页拖滑块（input 注入被拒）
        if (intent.hasExtra("widget_alpha")) {
            com.takegai.fastcode.widget.WidgetPrefs.setAlpha(app,
                    intent.getIntExtra("widget_alpha", 90));
            com.takegai.fastcode.widget.CodesWidgetProvider.refresh(app);
            android.util.Log.i(TAG, "probe: widget_alpha="
                    + intent.getIntExtra("widget_alpha", 90));
        }
        if (intent.hasExtra("widget_tint")) {
            com.takegai.fastcode.widget.WidgetPrefs.setTint(app,
                    intent.getIntExtra("widget_tint", 0));
            com.takegai.fastcode.widget.CodesWidgetProvider.refresh(app);
            android.util.Log.i(TAG, "probe: widget_tint="
                    + intent.getIntExtra("widget_tint", 0));
        }

        // 视觉回归：直接摊开「选择要显示的入口」对话框，核对深浅色下入口名称是否看得清
        if (intent.getBooleanExtra("add_dialog", false)) {
            final com.takegai.fastcode.MainActivity home = com.takegai.fastcode.MainActivity.alive;
            if (home != null) {
                home.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        home.openAddDialogForProbe();
                    }
                });
            }
        }

        // 识别方式与 AI 接口调试：省得在设置页一层层点，只写偏好，下一次识别生效。
        //   --ei ocr_engine 1 / 0；--es ai_base ... --es ai_key ... --es ai_model ...
        if (intent.hasExtra("ocr_engine")) {
            int engine = intent.getIntExtra("ocr_engine", 0);
            com.takegai.fastcode.ThemeManager.setOcrEngine(app, engine);
            android.util.Log.i(TAG, "probe: ocr_engine="
                    + com.takegai.fastcode.ThemeManager.getOcrEngine(app));
        }
        if (intent.hasExtra("ai_base")) {
            com.takegai.fastcode.ThemeManager.setAiBase(app,
                    intent.getStringExtra("ai_base"));
            android.util.Log.i(TAG, "probe: ai_base="
                    + com.takegai.fastcode.ThemeManager.getAiBase(app));
        }
        if (intent.hasExtra("ai_key")) {
            com.takegai.fastcode.ThemeManager.setAiKey(app,
                    intent.getStringExtra("ai_key"));
            android.util.Log.i(TAG, "probe: ai_key set, len="
                    + com.takegai.fastcode.ThemeManager.getAiKey(app).length());
        }
        if (intent.hasExtra("ai_model")) {
            com.takegai.fastcode.ThemeManager.setAiModel(app,
                    intent.getStringExtra("ai_model"));
            android.util.Log.i(TAG, "probe: ai_model="
                    + com.takegai.fastcode.ThemeManager.getAiModel(app));
        }
        if (intent.getBooleanExtra("ai_state", false)) {
            android.util.Log.i(TAG, "probe: ai engine="
                    + com.takegai.fastcode.ThemeManager.getOcrEngine(app)
                    + " configured=" + com.takegai.fastcode.code.AiOcr.configured(app)
                    + " ready=" + com.takegai.fastcode.code.AiOcr.isReady(app)
                    + " base=" + com.takegai.fastcode.ThemeManager.getAiBase(app)
                    + " model=" + com.takegai.fastcode.ThemeManager.getAiModel(app)
                    + " keyLen=" + com.takegai.fastcode.ThemeManager.getAiKey(app).length());
        }
        // 视觉回归：把首页滚到底。新增入口都排在最后，不滚下去截不到它。
        if (intent.getBooleanExtra("scroll_bottom", false)) {
            final com.takegai.fastcode.MainActivity home = com.takegai.fastcode.MainActivity.alive;
            if (home != null) {
                home.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        home.scrollEntriesToBottom();
                    }
                });
            }
        }

        // 长按菜单：重算一遍动态快捷方式再按 rank 打出来，核对顺序是否等于首页顺序
        if (intent.getBooleanExtra("shortcuts", false)) {
            com.takegai.fastcode.widget.ShortcutSync.sync(app);
            android.util.Log.i(TAG, "probe: " + com.takegai.fastcode.widget.ShortcutSync.describe(app));
        }

        // 把首页入口顺序整体翻转（再发一次翻回去），验证长按菜单/组件是否跟着换
        if (intent.getBooleanExtra("entries_reverse", false)) {
            final com.takegai.fastcode.MainActivity home = com.takegai.fastcode.MainActivity.alive;
            if (home != null) {
                home.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        home.reverseEntryOrderForProbe();
                    }
                });
                android.util.Log.i(TAG, "probe: entries_reverse requested");
            }
        }

        // 直接打开取件码排序页，核对长按拖动界面
        if (intent.getBooleanExtra("sort_activity", false)) {
            Intent sort = new Intent(app, com.takegai.fastcode.SortActivity.class);
            sort.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            app.startActivity(sort);
        }

        // 单独摊开 20 格组件：它太高，和另外三种一起放会超出屏幕
        if (intent.getBooleanExtra("grid_only", false)) {
            final com.takegai.fastcode.MainActivity home = com.takegai.fastcode.MainActivity.alive;
            if (home != null) {
                home.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        home.showWidgetPreview(true);
                    }
                });
            }
        }

        // 开发期自测：把三种取件码小组件渲染出来盖在首页上，截图核对用
        if (intent.getBooleanExtra("widget_preview", false)) {
            final com.takegai.fastcode.MainActivity home = com.takegai.fastcode.MainActivity.alive;
            if (home != null) {
                home.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        home.showWidgetPreview();
                    }
                });
            }
        }

        // 只摊开 1×1 / 1×2 两个跳转组件
        if (intent.getBooleanExtra("entry_only", false)) {
            final com.takegai.fastcode.MainActivity home = com.takegai.fastcode.MainActivity.alive;
            if (home != null) {
                home.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        home.showEntryWidgetPreview();
                    }
                });
            }
        }

        // 模拟点「清空已取」：取件码层开着的时候才有效
        if (intent.getBooleanExtra("clear_taken", false)) {
            final com.takegai.fastcode.MainActivity home = com.takegai.fastcode.MainActivity.alive;
            if (home != null) {
                home.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        home.clearTakenForProbe();
                    }
                });
            } else {
                android.util.Log.w(TAG, "probe: clear_taken ignored, no home activity");
            }
        }

        // 直接推上取件码层（省得从首页按钮走点击）。和页面按钮走同一个 showCodes。
        if (intent.getBooleanExtra("codes", false)) {
            final com.takegai.fastcode.MainActivity home = com.takegai.fastcode.MainActivity.alive;
            if (home != null) {
                home.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        home.showCodes(intent.getStringExtra("shared_text"));
                    }
                });
            } else {
                android.util.Log.w(TAG, "probe: codes ignored, no home activity");
            }
        }

        // 远程按一次返回键。这台机器上 `adb shell input keyevent` 会被 INJECT_EVENTS 拦掉，
        // 而「返回」这条路（二级页回入口页 / 设置层滑出）恰恰是最需要验证的一段，
        // 所以留了这个入口：它走的就是用户按返回键时同一条 onBackPressed。
        // OCR 视觉回归：全屏显示指定 PNG，再配 --ez harvest true 走「文字层认不出 →
        // root 截屏 → tesseract」整条图像链路。测完发 --ez back true 收掉。
        if (intent.hasExtra("show_image")) {
            final String path = intent.getStringExtra("show_image");
            com.takegai.fastcode.MainActivity home = com.takegai.fastcode.MainActivity.alive;
            if (home != null) {
                home.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            android.view.ViewGroup decor =
                                    (android.view.ViewGroup) home.getWindow().getDecorView();
                            for (int i = decor.getChildCount() - 1; i >= 0; i--) {
                                android.view.View c = decor.getChildAt(i);
                                if ("probe_overlay".equals(c.getTag())) {
                                    decor.removeView(c);
                                }
                            }
                            android.widget.ImageView iv = new android.widget.ImageView(home);
                            iv.setTag("probe_overlay");
                            iv.setImageBitmap(android.graphics.BitmapFactory.decodeFile(path));
                            iv.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
                            iv.setBackgroundColor(android.graphics.Color.WHITE);
                            // MuMu 实测：decor 上挂一张 hardware 渲染的 ImageView，
                            // takeScreenshot 拿到的 HardwareBuffer 整屏全黑。
                            // 强制走软件层合成，截图就有内容了。
                            iv.setLayerType(android.view.View.LAYER_TYPE_SOFTWARE, null);
                            decor.addView(iv, new android.view.ViewGroup.LayoutParams(
                                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                                    android.view.ViewGroup.LayoutParams.MATCH_PARENT));
                            android.util.Log.i(TAG, "probe: show_image " + path);
                        } catch (Throwable t2) {
                            android.util.Log.w(TAG, "probe: show_image failed", t2);
                        }
                    }
                });
            }
        }

        // OCR 引擎回归：直接把指定 PNG 喂给 TextOcr.screenCodes（截屏之外的全部真实
        // 链路：粗扫找行 → 裁条精读 → 三路表决 → codeFromBand）。MuMu 的
        // takeScreenshot 对有位图的 Surface 会返回黑图（镜像 bug），用这个入口
        // 才能把「识别准确率」从「截图兼容性」里剥出来单独测。
        if (intent.hasExtra("ocr_file")) {
            final String path = intent.getStringExtra("ocr_file");
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        android.graphics.Bitmap bm =
                                android.graphics.BitmapFactory.decodeFile(path);
                        if (bm == null) {
                            android.util.Log.i(TAG, "probe: ocr_file decode failed " + path);
                            return;
                        }
                        final StringBuilder transcript = new StringBuilder();
                        java.util.List<String> codes =
                                com.takegai.fastcode.code.TextOcr.screenCodes(
                                        app, bm, transcript, null);
                        android.util.Log.i(TAG, "probe: ocr_file codes=" + codes.size()
                                + " list=" + codes
                                + " transcript chars=" + transcript.length());
                    } catch (Throwable t2) {
                        android.util.Log.w(TAG, "probe: ocr_file failed", t2);
                    }
                }
            }, "fastcode-ocr-file").start();
        }

        if (intent.getBooleanExtra("back", false)) {
            final com.takegai.fastcode.MainActivity home = com.takegai.fastcode.MainActivity.alive;
            if (home != null) {
                home.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        home.onBackPressed();
                    }
                });
            } else {
                android.util.Log.w(TAG, "probe: back ignored, no home activity");
            }
        }
    }

    /**
     * 拿一张已有的截图跑一遍完整识别，只打日志、不入库。
     *
     * <p>为什么放在这里而不是 HarvestService 里：那条路只有在无障碍服务绑定时才存在，
     * 而 Shizuku / Root 模式下服务永远不会绑。想量「这次改完到底快了多少、认对没有」
     * 就得有个不依赖服务状态的入口。</p>
     *
     * <pre>
     * adb shell am broadcast -a com.takegai.fastcode.OCR_FILE -p com.takegai.fastcode \
     *     --es path /sdcard/Android/data/com.takegai.fastcode/files/pdd_test.jpg
     * </pre>
     */
    private void ocrFile(Context app, Intent intent) {
        final String path = intent.getStringExtra("path");
        if (path == null || path.length() == 0) {
            android.util.Log.w(TAG, "diag: no path given");
            return;
        }
        // 只允许读应用自己的目录：这个 receiver 挂着 DUMP 权限，能发的人已经很少了，
        // 但路径还是不该由外部随便指——少一个能被当成读文件接口的窟窿。
        if (!HarvestService.insidePrivateDir(app, path)) {
            android.util.Log.w(TAG, "diag: refuse path outside private dir: " + path);
            return;
        }
        android.util.Log.i(TAG, "diag ocr file: " + path);
        new Thread(new Runnable() {
            @Override
            public void run() {
                android.graphics.Bitmap bitmap = null;
                try {
                    long t0 = android.os.SystemClock.uptimeMillis();
                    bitmap = android.graphics.BitmapFactory.decodeFile(path);
                    if (bitmap == null) {
                        android.util.Log.w(TAG, "diag: cannot decode " + path);
                        return;
                    }
                    android.util.Log.i(TAG, "diag: decoded " + bitmap.getWidth() + "x"
                            + bitmap.getHeight() + " in "
                            + (android.os.SystemClock.uptimeMillis() - t0) + "ms");
                    // 选了 AI 时先记一条 AI 结果，再照常跑本地，方便同一张图对比
                    if (com.takegai.fastcode.code.AiOcr.isReady(app)) {
                        long a0 = android.os.SystemClock.uptimeMillis();
                        try {
                            com.takegai.fastcode.code.AiOcr.Result ar =
                                    com.takegai.fastcode.code.AiOcr.recognize(app, bitmap);
                            android.util.Log.i(TAG, "diag ai codes=" + ar.codes.size() + " in "
                                    + (android.os.SystemClock.uptimeMillis() - a0) + "ms"
                                    + " text chars=" + ar.text.length());
                        } catch (Throwable t) {
                            android.util.Log.w(TAG, "diag ai failed in "
                                    + (android.os.SystemClock.uptimeMillis() - a0) + "ms", t);
                        }
                    }
                    StringBuilder transcript = new StringBuilder();
                    long t1 = android.os.SystemClock.uptimeMillis();
                    java.util.List<String> codes =
                            com.takegai.fastcode.code.TextOcr.screenCodes(app, bitmap, transcript);
                    long cost = android.os.SystemClock.uptimeMillis() - t1;
                    android.util.Log.i(TAG, "diag codes=" + codes.size() + " list=" + codes
                            + " in " + cost + "ms");
                    // 同图再跑一遍「识别截图」那条完整管线（多路 + 加权合并），量化对比用
                    long p1 = android.os.SystemClock.uptimeMillis();
                    com.takegai.fastcode.code.OcrFlow.Result pr =
                            com.takegai.fastcode.code.OcrFlow.runPipeline(app, bitmap);
                    android.util.Log.i(TAG, "diag pipeline codes=" + pr.codes.size() + " list=" + pr.codes
                            + " in " + (android.os.SystemClock.uptimeMillis() - p1) + "ms");
                    if (transcript.length() > 0) {
                        android.util.Log.i(TAG, "diag transcript chars=" + transcript.length());
                    }
                } catch (Throwable t) {
                    android.util.Log.w(TAG, "diag ocr failed", t);
                } finally {
                    if (bitmap != null) {
                        bitmap.recycle();
                    }
                }
            }
        }, "fastcode-diag").start();
    }

    /** 合成一次触摸事件并直接交给目标 View（真机 shell 注入被拦时的替代通路） */
    private static void sendTouch(android.view.View v, int action, float x, float y,
                                  long down, long when) {
        android.view.MotionEvent e =
                android.view.MotionEvent.obtain(down, when, action, x, y, 0);
        v.dispatchTouchEvent(e);
        e.recycle();
    }
}
