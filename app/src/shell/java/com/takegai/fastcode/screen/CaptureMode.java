package com.takegai.fastcode.screen;

import android.content.Context;

import com.takegai.fastcode.ThemeManager;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;

/**
 * 三种取屏方式：无障碍、Shizuku、Root。
 *
 * <p>三条路拍的是同一块屏幕，区别只在「谁有权限」：</p>
 * <ul>
 *   <li><b>无障碍</b>：不用额外授权，但依赖系统把服务绑上，服务一掉线就没了，
 *       而且只能读节点树 / 用无障碍截屏；</li>
 *   <li><b>Shizuku</b>：用户装了 Shizuku 并给了授权，就有 shell 身份，
 *       截屏走 {@code screencap}，服务被冻结也不影响；</li>
 *   <li><b>Root</b>：有 su 就直接用，最省事，但只有刷过机的用户才有。</li>
 * </ul>
 *
 * <p>三条路都保留：用户想用哪个在设置里切，切的是「优先用哪条」，
 * 不是「只能用哪条」——选中的那条不可用时，会自动回落到无障碍，
 * 免得用户以为功能坏了。</p>
 */
public final class CaptureMode {

    /** 执行一条 shell 命令并返回退出码 */
    public interface Executor {
        int exec(String command);
    }

    /** 开关结果：已经按用户的意思开 / 关掉了 */
    public static final int RESULT_ON = 0;
    public static final int RESULT_OFF = 1;
    /**
     * 无障碍那条路还差系统授权，界面上要负责把用户送到无障碍页。
     *
     * <p>只有这一种结果才允许跳无障碍——选了 Shizuku / Root 却没成功时，
     * 把人送去无障碍页等于告诉他「你刚才那条路不存在」，是错的。</p>
     */
    public static final int RESULT_NEED_ACCESSIBILITY = 2;
    /** 选中的 shell 路（Shizuku / Root）现在不可用，调用方按模式给提示 */
    public static final int RESULT_NEED_SHELL = 3;

    /**
     * 自动改道时愿意等 su 多久。
     *
     * <p>只在这台机器还没探过 root（缓存为空）时才会走到这里：第一次 fork su
     * 要几十毫秒，但 Magisk 的授权框可能已经挂着了。等 400ms 是「够快」和
     * 「别在主线程上卡住一次点击」的折中——超时就当没探到，按无障碍处理，
     * 后台那次探测完成后缓存会自己纠正。</p>
     */
    private static final long AUTO_PROBE_MS = 400L;

    private CaptureMode() {
    }

    /**
     * 点「读屏取码」时唯一的开关入口（首页按钮、设置页开关、二级页开关共用）。
     *
     * <p>以前三处各写一遍，设置页那两处漏了「当前是什么模式」这一层判断：
     * 只要无障碍服务没连上就跳系统无障碍页，明明选了 Root、su 也通，
     * 点一下还是被送去开无障碍。这个函数把判断收成一处：</p>
     *
     * <ol>
     *   <li>选的是 Shizuku / Root：只看那条路通不通，永远不碰无障碍设置；</li>
     *   <li>选的是无障碍、但系统里还没授权：先看这台机器能不能借 shell
     *       （用户既然有 root，就该直接用，而不是被要求去开无障碍），
     *       能就自动改成那条路并直接开启；</li>
     *   <li>实在没有别的路，才返回 {@link #RESULT_NEED_ACCESSIBILITY} 让界面跳转。</li>
     * </ol>
     *
     * @param wantOn 无障碍已授权时想要的目标状态；其余情况一律当作「想用」
     * @return {@link #RESULT_ON} / {@link #RESULT_OFF} / {@link #RESULT_NEED_ACCESSIBILITY}
     *         / {@link #RESULT_NEED_SHELL}
     */
    public static int toggle(Context context, boolean wantOn) {
        if (context == null) {
            return RESULT_NEED_ACCESSIBILITY;
        }
        int mode = current(context);
        // 开关的初始值是「开」（偏好默认 true），但服务没授权时它其实一直没在跑。
        // 这时用户点一下，本意是「开」，不能因为 checked 从 true 翻成 false 就真去关它。
        boolean wasRunning = ScreenHarvest.isOn(context) && usable(context, mode);
        if (!wantOn && !wasRunning) {
            wantOn = true;
        }
        if (mode == ThemeManager.MODE_ACCESSIBILITY && !ScreenHarvest.isServiceOn(context)) {
            // 无障碍没授权，但这台机器可能有 root / Shizuku：有就自动改道，
            // 不能让「明明有 root」的用户在点读屏时被弹去无障碍设置页。
            int picked = autoPick(context);
            if (picked != -1) {
                ThemeManager.setScreenMode(context, picked);
                mode = picked;
            }
        }
        if (mode != ThemeManager.MODE_ACCESSIBILITY) {
            if (!usable(context, mode)) {
                // 开关照样置开：用户点它就是为了用，等他把 su 授权完回来就生效
                ScreenHarvest.setOn(context, true);
                HarvestService.refresh(context);
                return RESULT_NEED_SHELL;
            }
            ScreenHarvest.setOn(context, wantOn);
            HarvestService.refresh(context);
            return wantOn ? RESULT_ON : RESULT_OFF;
        }
        if (!ScreenHarvest.isServiceOn(context)) {
            ScreenHarvest.setOn(context, true);
            return RESULT_NEED_ACCESSIBILITY;
        }
        ScreenHarvest.setOn(context, wantOn);
        HarvestService.refresh(context);
        return wantOn ? RESULT_ON : RESULT_OFF;
    }

    /**
     * 这台机器上有没有「不用开无障碍」的现成路。
     *
     * <p>先试 Root 再试 Shizuku：root 设备通常两边都满足，而 root 不需要多装一个 App。
     * 探测只在缓存为空时等一小会儿，探到就记住，后面点击不再有延迟。</p>
     *
     * @return 可用的模式，都没有则 -1
     */
    private static int autoPick(Context context) {
        try {
            Boolean known = RootShell.peek();
            boolean root = known != null ? known.booleanValue()
                    : RootShell.available(AUTO_PROBE_MS);
            if (root) {
                return ThemeManager.MODE_ROOT;
            }
        } catch (Throwable ignored) {
            // 没 root 是常态
        }
        try {
            if (ShizukuShell.available() && ShizukuShell.permitted()) {
                return ThemeManager.MODE_SHIZUKU;
            }
        } catch (Throwable ignored) {
            // 没装 Shizuku 也是常态
        }
        return -1;
    }

    /**
     * 把用户送到最接近「打开我们的无障碍服务」的那一页。
     *
     * <p>首页、设置页原来各自实现了一份，设置页那份只跳入口页，用户还得再点
     * 「已下载的应用」翻两层。统一放在这里，两边都走小米那个直达页。</p>
     */
    public static void openAccessibilityPage(Context context) {
        if (context == null) {
            return;
        }
        String[][] candidates = {
                // 小米 / 红米：无障碍的「已下载的应用」列表
                {"com.miui.securitycenter",
                        "com.miui.permcenter.accessibilitymanage.AccessibilityDownloadActivity"},
                // 小米音量键快捷方式那页（部分 HyperOS 版本只有这个）
                {"com.miui.securitycenter",
                        "com.miui.permcenter.accessibilitymanage.AccessibilityServiceActivity"},
        };
        for (int i = 0; i < candidates.length; i++) {
            try {
                android.content.Intent intent = new android.content.Intent();
                intent.setComponent(new android.content.ComponentName(candidates[i][0],
                        candidates[i][1]));
                intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                if (context.getPackageManager().resolveActivity(intent, 0) != null) {
                    context.startActivity(intent);
                    return;
                }
            } catch (Throwable ignored) {
                // 这个 ROM 上没有这个页面，试下一个
            }
        }
        try {
            context.startActivity(new android.content.Intent(
                    android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception ignored) {
            // 连入口页都没有就没办法了，调用方的 Toast 已经说清楚要做什么
        }
    }

    private static volatile boolean warmed;

    /**
     * 后台把三条路的可用性先探一遍。
     *
     * <p>最贵的是 Root 那条：{@link RootShell#available()} 第一次要 fork 一个
     * {@code su -c id} 进程，几十到几百毫秒。以前这个开销是「第一次画设置页」时
     * 在主线程付的——进设置页的转场动画正好卡在这一下上。首页起来后先在后台探一次，
     * 等用户真的点进设置，结果已经在缓存里了。</p>
     *
     * <p>只在首页调用，重复调用没有额外开销。</p>
     */
    public static void warmUp(android.content.Context context) {
        if (warmed) {
            return;
        }
        // 只有在用 Root / Shizuku 档位时才值得探：su 会弹系统的超级用户授权框，
        // 用户明明选了无障碍，开机却跳出「请求 root 权限」，第一反应是这软件有问题。
        final int mode = context == null
                ? ThemeManager.MODE_ACCESSIBILITY : current(context);
        if (mode != ThemeManager.MODE_ROOT && mode != ThemeManager.MODE_SHIZUKU) {
            return;
        }
        warmed = true;
        Thread t = new Thread(new Runnable() {
            @Override
            public void run() {
                if (mode == ThemeManager.MODE_ROOT) {
                    try {
                        RootShell.available();
                    } catch (Throwable ignored) {
                        // 没 root 是常态
                    }
                }
                try {
                    ShizukuShell.available();
                    ShizukuShell.permitted();
                } catch (Throwable ignored) {
                    // 没装 Shizuku 也是常态
                }
            }
        }, "capture-warmup");
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    /** 当前选中的模式 */
    public static int current(Context context) {
        return ThemeManager.getScreenMode(context);
    }

    /** 用户给这个模式起的名字，用于提示文案 */
    public static String label(Context context, int mode) {
        switch (mode) {
            case ThemeManager.MODE_SHIZUKU:
                return context.getString(com.takegai.fastcode.R.string.mode_shizuku);
            case ThemeManager.MODE_ROOT:
                return context.getString(com.takegai.fastcode.R.string.mode_root);
            default:
                return context.getString(com.takegai.fastcode.R.string.mode_accessibility);
        }
    }

    /**
     * 这个模式现在能不能真用。
     *
     * <p>「能用」不只是「能拿到执行器」：Shizuku 还得有授权，
     * Root 还得真能 su 出来。判断错一步，界面上会显示成能用、点了却没反应。</p>
     */
    public static boolean usable(Context context, int mode) {
        switch (mode) {
            case ThemeManager.MODE_SHIZUKU:
                return ShizukuShell.available() && ShizukuShell.permitted();
            case ThemeManager.MODE_ROOT:
                return RootShell.available();
            default:
                return ScreenHarvest.isServiceOn(context);
        }
    }

    /**
     * 给这个模式配一个执行器；不可用时返回 null。
     *
     * <p>返回 null 的调用方要负责回落——别在这里偷偷换成无障碍，
     * 那样用户看到的现象和选中的模式对不上，排查时会绕远路。</p>
     */
    public static Executor executorFor(final Context context, int mode) {
        if (!usable(context, mode)) {
            return null;
        }
        if (mode == ThemeManager.MODE_SHIZUKU) {
            return new Executor() {
                @Override
                public int exec(String command) {
                    return ShizukuShell.exec(command);
                }
            };
        }
        if (mode == ThemeManager.MODE_ROOT) {
            return new Executor() {
                @Override
                public int exec(String command) {
                    return RootShell.exec(command);
                }
            };
        }
        return null;
    }

    /** 截屏用的临时目录：应用自己的外部私有目录，shell 能写、本应用能读 */
    public static File shotDir(Context context) {
        File dir = context.getExternalFilesDir(null);
        if (dir == null) {
            dir = context.getCacheDir();
        }
        return dir;
    }

    /**
     * 有 shell 身份时走 shell 截屏。
     *
     * @return 截图；这个模式不可用时返回 null（调用方自己决定要不要回落）
     */
    public static android.graphics.Bitmap shootWithShell(Context context, int mode) {
        Executor executor = executorFor(context, mode);
        if (executor == null) {
            return null;
        }
        return ShellShot.capture(executor, shotDir(context));
    }

    /**
     * Root 这一层的 shell：{@code su -c "..."}。
     *
     * <p>单列一个内部类是因为它只服务 root 模式，和 Shizuku 的
     * binder 调用没有半点关系——混在一起以后谁都看不懂。</p>
     */
    public static final class RootShell {

        /**
         * 探测结果缓存。
         *
         * <p><b>false 不能永久缓存</b>：用户可能装着 root，只是第一次探测撞上
         * 「授权框还没点 / su 启动慢」，那一次会得到 false。永久记住这个 false，
         * 这台机器在本次进程里就永远被当成「没 root」——用户明明给了权限，
         * 点读屏还是被送去无障碍，正是这个 bug 的一半。现在 false 只保留
         * {@link #FAIL_TTL_MS}，过期后重新问一次。</p>
         */
        private static volatile Boolean cached;
        private static volatile long cachedAt;

        /** false 的有效期：够短到能自愈，够长到不会每次点击都 fork 一个 su */
        private static final long FAIL_TTL_MS = 3000L;

        private static final String[] SU_CANDIDATES = {
                "su", "/system/bin/su", "/system/xbin/su", "/sbin/su",
                "/debug_ramdisk/su", "/su/bin/su",
        };

        private RootShell() {
        }

        /** 只看已有结论，不触发探测（主线程用：有值就立刻走，没值再决定要不要等） */
        static Boolean peek() {
            Boolean value = cached;
            if (value == null) {
                return null;
            }
            if (!value.booleanValue()
                    && android.os.SystemClock.uptimeMillis() - cachedAt > FAIL_TTL_MS) {
                return null;
            }
            return value;
        }

        /** 有没有 su；结果缓存，避免每次都 fork 一个进程 */
        static boolean available() {
            return available(800);
        }

        /**
         * 带超时上限的探测：在另一个线程里跑 {@code su -c id}，最多等 {@code timeoutMs}。
         *
         * <p>为什么要超时：root 设备上第一次 su 会弹授权框，{@code waitFor} 会一直挂到
         * 用户点「允许 / 拒绝」。以前这个挂起发生在主线程（设置页刷新模式状态、
         * 调试 probe），弹窗在屏上停 5 秒应用就 ANR 5 秒。现在主线程最多等
         * 800ms，等不到就先按「暂不可用」渲染。</p>
         *
         * <p><b>超时不写缓存</b>：用户可能正停在授权框上，点了「允许」之后就该是
         * true——缓存一个超时的 false 会把 root 设备错标成没 root，直到重启才翻案。</p>
         */
        static boolean available(final long timeoutMs) {
            Boolean snapshot = peek();
            if (snapshot != null) {
                return snapshot.booleanValue();
            }
            final boolean[] ok = {false};
            final boolean[] done = {false};
            Thread probe = new Thread(new Runnable() {
                @Override
                public void run() {
                    ok[0] = probe();
                    done[0] = true;
                }
            }, "root-probe");
            probe.start();
            try {
                probe.join(timeoutMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
            if (!done[0]) {
                // 还挂在授权框上：不做结论，也不缓存
                return false;
            }
            if (ok[0]) {
                cached = Boolean.TRUE;
            } else {
                cached = Boolean.FALSE;
                cachedAt = android.os.SystemClock.uptimeMillis();
            }
            return ok[0];
        }

        /** 真正的探测：跑 su -c id，返回是否拿到 uid=0。阻塞无上限，只给 probe 线程调 */
        private static boolean probe() {
            boolean ok = false;
            Process process = null;
            try {
                process = open("id");
                if (process == null) {
                    return false;
                }
                BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()));
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    sb.append(line);
                }
                reader.close();
                int code = process.waitFor();
                ok = code == 0 && sb.indexOf("uid=0") >= 0;
            } catch (Throwable t) {
                ok = false;
            } finally {
                if (process != null) {
                    try {
                        process.destroy();
                    } catch (Throwable ignored) {
                        // 已经退了
                    }
                }
            }
            return ok;
        }

        /**
         * 开一个 su 进程，挨个试常见路径。
         *
         * <p>有些 ROM 的 PATH 里没有 su（只在 {@code /system/xbin} 或
         * {@code /debug_ramdisk} 下），只写 {@code "su"} 会直接 IOException，
         * 于是「有 root 却探测不到」。挨个试一遍最稳，第一个能起来的就用它。</p>
         */
        private static Process open(String command) {
            for (int i = 0; i < SU_CANDIDATES.length; i++) {
                try {
                    return Runtime.getRuntime().exec(
                            new String[]{SU_CANDIDATES[i], "-c", command});
                } catch (Throwable ignored) {
                    // 这个路径没有 su，试下一个
                }
            }
            return null;
        }

        /**
         * 跑一条 root 命令并把 stdout 读回来（查询类命令用）。
         *
         * <p><b>命令必须自己把输出重定向到 {@code outFile}</b>——这里绝不能再拼一次
         * {@code " > " + outFile}：调用方的脚本末尾通常是 {@code chmod 666 outFile}，
         * 再拼一个重定向会落到 chmod 身上，shell 解析时先把文件截成 0 字节，
         * 查询结果永远是空（这个坑踩过一次，别再改回来）。</p>
         *
         * <p>约定：最后用 {@code exit $?} 把真正那条命令的退出码带出来，
         * 这样查询失败能返回 null，而不是伪装成「没有新短信」。</p>
         */
        public static String execForOutput(String command, java.io.File outFile) {
            // 删除放最外层 finally：失败/超大提前返回时以前走不到内层 finally，
            // 临时文件堆积在私有目录。
            try {
                int code = exec(command);
                if (code != 0 || !outFile.exists() || outFile.length() > 1024 * 1024) {
                    return null;
                }
                java.io.FileInputStream in = null;
                try {
                    in = new java.io.FileInputStream(outFile);
                    java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                    byte[] buf = new byte[4096];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        bos.write(buf, 0, n);
                    }
                    return bos.toString("UTF-8");
                } catch (Throwable t) {
                    return null;
                } finally {
                    try { if (in != null) in.close(); } catch (Throwable ignored) {}
                }
            } finally {
                if (outFile.exists()) {
                    outFile.delete();
                }
            }
        }

        /** 跑一条 root 命令；没 su 时直接失败，不要让调用方等 */
        static int exec(String command) {
            if (!available()) {
                return -1;
            }
            Process process = null;
            try {
                process = open(command);
                if (process == null) {
                    return -1;
                }
                // 读掉 su 的输出，否则管道满了会卡住 waitFor
                BufferedReader out = new BufferedReader(new InputStreamReader(process.getInputStream()));
                BufferedReader err = new BufferedReader(new InputStreamReader(process.getErrorStream()));
                String line;
                int guard = 0;
                while (guard++ < 64 && (line = out.readLine()) != null) {
                    // 内容不需要
                }
                guard = 0;
                while (guard++ < 64 && (line = err.readLine()) != null) {
                    // 同上
                }
                out.close();
                err.close();
                // 看门狗：root 授权框被 ROM 静默吞掉时 waitFor 永远不返回，
                // 8 秒后强杀进程让 waitFor 退出。正常截屏远不到 8 秒。
                final Process stuck = process;
                Thread watchdog = new Thread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            Thread.sleep(8000L);
                        } catch (InterruptedException e) {
                            return;
                        }
                        try {
                            stuck.destroy();
                        } catch (Throwable ignored) {
                        }
                    }
                }, "root-exec-watchdog");
                watchdog.start();
                try {
                    return process.waitFor();
                } finally {
                    watchdog.interrupt();
                }
            } catch (Throwable t) {
                android.util.Log.w("FastCodeScreen", "root exec failed: " + command, t);
                return -1;
            } finally {
                if (process != null) {
                    try {
                        process.destroy();
                    } catch (Throwable ignored) {
                        // 已经退了
                    }
                }
            }
        }
    }
}
