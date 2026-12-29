package com.takegai.fastcode.screen;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.takegai.fastcode.ThemeManager;
import com.takegai.fastcode.code.CodeExtractor;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;

/**
 * 「回补短信」——点一下，把最近 N 天（设置里选，1~7 天）的取件短信认一遍存下来。
 *
 * <p>原来的版本是每 60 秒轮询短信 + 通知的「自动抓码」，用户嫌它后台常驻、费电。
 * 现在改成一次性动作：不注册服务、不设定时器、不看通知，只在用户点那一下时，借
 * Shizuku / Root 的 shell 身份查一次 {@code content://sms/inbox} 里最近三天的短信，
 * 抽到取件码就入库（CodeStore 按码去重，重复点也不会多记），完事弹一条小提示。</p>
 *
 * <p>为什么窗口固定「最近三天」而不是增量游标：这是「回补」——用户点一次就想把
 * 这三天漏掉的码都捞回来。每次都按 {@code now - 3天} 查，重复扫描由入库去重兜住，
 * 不需要、也不该记「上次扫到哪」。</p>
 *
 * <p>只在本机处理：命令输出写进应用私有外部目录，读完即删，不联网、不上传、
 * 不申请短信权限（读的是 shell 能看到的 Provider，不是 App 自己的 READ_SMS）。</p>
 */
public final class AutoCapture {

    /** 一次最多处理多少条短信，防止三天里攒了几百条时卡太久 */
    private static final int MAX_SMS = 300;
    /** 回补窗口：按设置里的天数算（1~7 天，默认 3 天） */
    private static long windowMs(Context context) {
        return ThemeManager.getSmsDays(context) * 24L * 60 * 60 * 1000;
    }

    private static final File LOCK = new File("autocap");   // 只是当个锁对象用
    private static final String SMS_FILE = "auto_sms.txt";

    /**
     * 短信查询输出：{@code Row: 0 _id=3155, date=..., body=正文}。
     *
     * <p>正文可能跨行（驿站短信常把取件码单独放一行），{@code content query} 会把换行
     * 原样输出，所以按 "Row:" 切块、块内 body= 之后整段都当正文；逐行读只能拿到第一行。</p>
     */
    private static final String ROW_SPLIT = "\nRow: ";

    /** 一次回补的结果：扫了几条短信、认出几个码、其中几个是新存下的 */
    static final class Result {
        int rows;
        int added;
        /** 认出但已经点过「已取」的码：按设计不再重复记，提示里要单独说 */
        int skipped;
        /**
         * 认出来的取件码（去重），包括之前就存过的。
         *
         * <p>以前只数「新存下几个」，遇到「短信里有码、但列表里已经有了」就会显示
         * 「没有新取件码」——用户明明看到屏幕上有码，却以为软件没认出来。
         * 单独记一份「认到的码」，好在提示里把「认到了但已存在」和「根本没认到」分开说。</p>
         */
        final java.util.Set<String> recognized = new java.util.HashSet<String>();
    }

    private AutoCapture() {
    }

    /**
     * 异步跑一次回补，结束弹小提示。Activity 点击、调试广播都能调，
     * 不用 Service、不轮询——进程被冻掉也无所谓，因为根本不常驻。
     */
    public static void runOnceAsync(final Context context) {
        runOnceAsync(context, null);
    }

    /**
     * 同上，但结束后会在主线程多跑一个回调。
     *
     * <p>首页那个「读取短信」按钮要用：回补可能新存了码，得让首页的取件码列表
     * 立刻重画一次，不然点了按钮列表还停在旧数据上，要退出重进才看得到。</p>
     */
    public static void runOnceAsync(final Context context, final Runnable onDone) {
        final Context app = context.getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                Result r;
                try {
                    r = backfill(app, ThemeManager.getScreenMode(app));
                } catch (Throwable t) {
                    android.util.Log.w("FastCodeScreen", "auto: backfill failed", t);
                    r = null;
                }
                final String msg = resultText(app, r);
                android.util.Log.i("FastCodeScreen", "auto: result chars="
                        + (msg == null ? 0 : msg.length()));
                new Handler(Looper.getMainLooper()).post(new Runnable() {
                    @Override
                    public void run() {
                        ScreenToast.show(app, msg);
                        if (onDone != null) {
                            try {
                                onDone.run();
                            } catch (Throwable ignored) {
                                // Activity 可能已经退了，列表刷不了就算了，码已经存下
                            }
                        }
                    }
                });
            }
        }, "fastcode-backfill").start();
    }

    private static String resultText(Context app, Result r) {
        if (r == null) {
            return app.getString(com.takegai.fastcode.R.string.auto_result_fail);
        }
        if (r.added > 0) {
            String base = app.getString(com.takegai.fastcode.R.string.auto_result_new,
                    r.rows, r.added);
            if (r.skipped > 0) {
                base = base + app.getString(
                        com.takegai.fastcode.R.string.auto_result_skip_suffix, r.skipped);
            }
            return base;
        }
        // 认到码了、只是列表里都有：明确说出来，别再让用户以为是「没搜到」
        if (!r.recognized.isEmpty()) {
            if (r.skipped >= r.recognized.size()) {
                return app.getString(com.takegai.fastcode.R.string.auto_result_all_taken,
                        r.recognized.size());
            }
            return app.getString(com.takegai.fastcode.R.string.auto_result_exists,
                    r.recognized.size());
        }
        if (r.rows > 0) {
            return app.getString(com.takegai.fastcode.R.string.auto_result_none, r.rows);
        }
        return app.getString(com.takegai.fastcode.R.string.auto_result_empty);
    }

    /** 同步跑一次回补；调试广播也直接调它拿结果 */
    static Result backfill(Context context, int mode) {
        synchronized (LOCK) {
            return backfillLocked(context, mode);
        }
    }

    private static Result backfillLocked(Context context, int mode) {
        Result r = new Result();
        Context app = context.getApplicationContext();
        CaptureMode.Executor exec = pickExecutor(app, mode);
        if (exec == null) {
            android.util.Log.w("FastCodeScreen", "auto: no shell executor (mode=" + mode + ")");
            return r;
        }
        File dir = CaptureMode.shotDir(app);
        if (dir == null) {
            return r;
        }
        long since = System.currentTimeMillis() - windowMs(app);
        File file = new File(dir, SMS_FILE);
        String path = file.getAbsolutePath();
        // 输出到文件再读回来：exec 只返回退出码，拿不到 stdout（见 ShizukuShell.exec）。
        String cmd = "rm -f " + path
                + "; content query --uri content://sms/inbox --projection _id:date:address:body"
                + " --where 'date>" + since + "' --sort 'date DESC' > " + path
                + " 2>/dev/null; chmod 666 " + path + " 2>/dev/null";
        int code = exec.exec(cmd);
        String text = readAndDelete(file);
        if (code != 0 || text == null || text.length() == 0) {
            android.util.Log.i("FastCodeScreen",
                    "auto: sms query returned nothing (code=" + code + ")");
            return r;
        }
        String[] rows = text.split(ROW_SPLIT);
        for (int i = 0; i < rows.length && r.rows < MAX_SMS; i++) {
            int bi = rows[i].indexOf("body=");
            if (bi < 0) {
                continue;
            }
            String body = rows[i].substring(bi + 5).trim();
            if (body.length() == 0) {
                continue;
            }
            String addr = senderOf(rows[i]);
            if (com.takegai.fastcode.code.CodeExtractor.isCarrierSender(addr)) {
                continue;
            }
            r.rows++;
            ScreenHarvest.Result one = feed(app, body, "sms", addr, false);
            if (one != null) {
                if (one.found != null) {
                    r.recognized.addAll(one.found);
                }
                r.added += one.added == null ? 0 : one.added.size();
                r.skipped += one.skippedTaken;
            }
        }
        android.util.Log.i("FastCodeScreen", "auto: backfill sms rows=" + r.rows
                + ", recognized=" + r.recognized.size()
                + ", newCodes=" + r.added + ", takenSkipped=" + r.skipped
                + ", since=" + since);
        return r;
    }

    /** 选一个能用的 shell 身份：用户选的那条优先，另一条兜底（和 UiTextDump 同一套） */
    private static CaptureMode.Executor pickExecutor(Context context, int mode) {
        int shizuku = ThemeManager.MODE_SHIZUKU;
        int root = ThemeManager.MODE_ROOT;
        int[] order = mode == root
                ? new int[]{root, shizuku}
                : new int[]{shizuku, root};
        for (int i = 0; i < order.length; i++) {
            CaptureMode.Executor e = CaptureMode.executorFor(context, order[i]);
            if (e != null) {
                return e;
            }
        }
        return null;
    }

    /**
     * 一段文本抽码并落库。调试入口 {@code feed()} 和真实短信扫描都走这里，
     * 保证「验证用的链路」和「实际跑的链路」是同一条。
     *
     * <p>返回完整的 {@link ScreenHarvest.Result}（含认到的码 + 新存的码），
     * 调用方既能数「新增几个」，也能数「总共认出几个」。</p>
     */
    public static ScreenHarvest.Result feed(Context app, String text, String tag) {
        return feed(app, text, tag, null, true);
    }

    /**
     * 从 shell 查询行里取发件人：content query 各版本输出 address= / address: 两种都有。
     */
    static String senderOf(String row) {
        int ai = row.indexOf("address=");
        int sep = 8;
        if (ai < 0) {
            ai = row.indexOf("address:");
            sep = 8;
        }
        if (ai < 0) {
            return "";
        }
        int end = row.length();
        int eb = row.indexOf(" body=", ai);
        if (eb < 0) {
            eb = row.indexOf(" body:", ai);
        }
        if (eb > ai) {
            end = eb;
        }
        return row.substring(ai + sep, end).trim();
    }

    /**
     * @param touchExisting 回补历史短信传 false：已经在列表里的码保持原时间和位置，
     *                      不然每点一次「读取短信」，最近几天的老码全被刷成「刚刚」并顶到最前
     */
    public static ScreenHarvest.Result feed(Context app, String text, String tag,
                                            boolean touchExisting) {
        return feed(app, text, tag, null, touchExisting);
    }

    public static ScreenHarvest.Result feed(Context app, String text, String tag, String sender) {
        return feed(app, text, tag, sender, true);
    }

    /** sender 只用于挡运营商官方短信的伪编号；真正的码还是从正文抽。 */
    public static ScreenHarvest.Result feed(Context app, String text, String tag,
                                            String sender, boolean touchExisting) {
        if ("sms".equals(tag)
                && com.takegai.fastcode.code.CodeExtractor.isCarrierSender(sender)) {
            return null;
        }
        java.util.List<String> codes;
        try {
            codes = CodeExtractor.extractAll(text);
        } catch (Throwable t) {
            return null;
        }
        if (codes == null || codes.isEmpty()) {
            return null;
        }
        ScreenHarvest.Result rr = ScreenHarvest.saveCodes(app, codes, text,
                "sms".equals(tag) ? "短信" : "通知", touchExisting);
        int fresh = rr == null || rr.added == null ? 0 : rr.added.size();
        android.util.Log.i("FastCodeScreen", "auto: " + tag + " hit=" + codes.size()
                + " new=" + fresh);
        return rr;
    }

    // ------------------------------------------------------------------ 文件

    /** 把 shell 写出的文件读成字符串，然后立刻删掉，不留痕 */
    private static String readAndDelete(File file) {
        try {
            if (!file.exists() || file.length() == 0 || file.length() > 1024 * 1024) {
                return null;
            }
            return new String(readAll(file), "UTF-8");
        } catch (Throwable t) {
            android.util.Log.w("FastCodeScreen", "auto: read dump failed", t);
            return null;
        } finally {
            try {
                file.delete();
            } catch (Throwable ignored) {
                // 下次开头会 rm -f
            }
        }
    }

    private static byte[] readAll(File f) throws Exception {
        FileInputStream in = new FileInputStream(f);
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            return bos.toByteArray();
        } finally {
            in.close();
        }
    }
}
