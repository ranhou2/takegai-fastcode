package com.takegai.fastcode.screen;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;

import com.takegai.fastcode.R;
import com.takegai.fastcode.ThemeManager;

import java.util.List;
import com.takegai.fastcode.Tokens;

/**
 * Shizuku / Root 模式下的「读这一屏」小按钮。
 *
 * <p>为什么不能用 {@link HarvestService} 那个：那个是 AccessibilityService，
 * 没有无障碍授权它压根不会被系统绑上——而这三种模式存在的意义之一，
 * 恰恰是「不想开无障碍」。所以这条路要自己撑起一个窗口。</p>
 *
 * <p>窗口用 {@code TYPE_APPLICATION_OVERLAY}，它要求「显示在其他应用上层」。
 * 这个开关不是普通运行时权限，是用 appop 记的，用户在设置里点一下才行；
 * 但既然用户已经给了 Shizuku / root，我们就有 shell 身份，
 * 直接 {@code appops set <包名> SYSTEM_ALERT_WINDOW allow} 打开它——
 * 这是用户明确授权过的能力，不是绕过。</p>
 *
 * <p>只有选中 Shizuku 或 Root 模式时才会被启动；切回无障碍就停掉。</p>
 */
public final class ScreenHost extends Service {

    private static final String ACTION_START = "com.takegai.fastcode.screen.HOST_START";
    private static final String ACTION_STOP = "com.takegai.fastcode.screen.HOST_STOP";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private WindowManager windowManager;
    private TextView floatingButton;
    private WindowManager.LayoutParams floatingParams;
    private boolean busy;
    private int dp;

    /** 活着的实例。Shizuku / Root 模式下没有无障碍服务可借，自检和调试只能走这里 */
    private static ScreenHost live;

    /** 底栏切到身份码 / 设置页时临时收起「读这一屏」，回到取件码页再放出 */
    private static boolean overlaySuppressed;

    /**
     * 让当前正在跑的这个实例立刻读一屏。
     *
     * <p>无障碍模式下由 {@code HarvestService} 负责，这里只管 Shizuku / Root 两种模式。
     * 没有实例（服务没起来、或者用户在无障碍模式）时返回 false，由调用方决定怎么提示。</p>
     */
    public static boolean harvestNow() {
        ScreenHost host = live;
        if (host == null) {
            return false;
        }
        host.handler.post(new Runnable() {
            @Override
            public void run() {
                ScreenHost current = live;
                if (current != null) {
                    current.startHarvest();
                }
            }
        });
        return true;
    }

    public static void start(Context context) {
        Intent intent = new Intent(context, ScreenHost.class).setAction(ACTION_START);
        try {
            context.startService(intent);
        } catch (Throwable t) {
            android.util.Log.w("FastCodeScreen", "start ScreenHost failed", t);
        }
    }

    public static void stop(Context context) {
        Intent intent = new Intent(context, ScreenHost.class).setAction(ACTION_STOP);
        try {
            context.startService(intent);
        } catch (Throwable t) {
            android.util.Log.w("FastCodeScreen", "stop ScreenHost failed", t);
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        live = this;
        windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
        dp = Math.round(getResources().getDisplayMetrics().density);
        // 服务一起来就预热 OCR 引擎：别让用户点的那一下承担引擎初始化的两三秒
        com.takegai.fastcode.code.TextOcr.warmUp(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            removeButton();
            stopSelf();
            return START_NOT_STICKY;
        }
        // 模式切回无障碍了：这个窗口就不该存在，免得两个按钮叠在一起
        if (ThemeManager.getScreenMode(this) == ThemeManager.MODE_ACCESSIBILITY) {
            removeButton();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!ensureOverlayAllowed()) {
            ScreenToast.show(this, getString(R.string.screen_float_failed));
            stopSelf();
            return START_NOT_STICKY;
        }
        showButton();
        return START_STICKY;
    }

    /**
     * 用 shell 身份把 SYSTEM_ALERT_WINDOW 这个 appop 打开。
     *
     * <p>已经有权限就直接返回 true。没有就去要——要不到（Shizuku 掉了、
     * root 没了）就返回 false，由调用方提示用户，绝不假装成功。</p>
     */
    private boolean ensureOverlayAllowed() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return true;
        }
        if (Settings.canDrawOverlays(this)) {
            return true;
        }
        int mode = ThemeManager.getScreenMode(this);
        CaptureMode.Executor executor = CaptureMode.executorFor(this, mode);
        if (executor == null) {
            return false;
        }
        int code = executor.exec("appops set " + getPackageName() + " SYSTEM_ALERT_WINDOW allow");
        android.util.Log.i("FastCodeScreen", "appops grant exit=" + code
                + ", canDraw=" + Settings.canDrawOverlays(this));
        return Settings.canDrawOverlays(this);
    }

    private void showButton() {
        if (overlaySuppressed) {
            return;
        }
        if (floatingButton != null) {
            return;
        }
        if (windowManager == null) {
            return;
        }
        TextView view = new TextView(this);
        view.setText(R.string.screen_floating);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, Tokens.TypeScale.CAPTION);
        com.takegai.fastcode.M3.applyLineHeight(view);
        view.setTextColor(0xFFFFFFFF);
        view.setSingleLine(true);
        view.setGravity(Gravity.CENTER);
        view.setPadding(Math.round(14 * dp), Math.round(9 * dp),
                Math.round(14 * dp), Math.round(9 * dp));

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF02B4A43);
        bg.setCornerRadius(Tokens.Shape.PILL * dp);
        bg.setStroke(dp, 0x40FFFFFF);
        view.setBackground(bg);
        view.setAlpha(0.94f);

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                        ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
                        : WindowManager.LayoutParams.TYPE_PHONE,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.BOTTOM | Gravity.END;
        lp.x = 12 * dp;
        lp.y = 72 * dp;
        int[] saved = HarvestService.buttonPosition(this);
        if (saved != null) {
            lp.x = saved[0];
            lp.y = saved[1];
        }

        view.setOnTouchListener(new DragTouch(lp, view));
        try {
            windowManager.addView(view, lp);
        } catch (Throwable t) {
            android.util.Log.w("FastCodeScreen", "host button add failed", t);
            ScreenToast.show(this, getString(R.string.screen_float_failed));
            return;
        }
        floatingButton = view;
        floatingParams = lp;
        android.util.Log.i("FastCodeScreen", "host button added");
    }

    private void removeButton() {
        if (floatingButton != null && windowManager != null) {
            try {
                windowManager.removeView(floatingButton);
            } catch (Throwable ignored) {
                // 已经不在窗口上了
            }
        }
        floatingButton = null;
        floatingParams = null;
    }

    /** 首页底栏换页时调用：收起 / 放出「读这一屏」悬浮按钮 */
    public static void setOverlaySuppressed(boolean suppressed) {
        overlaySuppressed = suppressed;
        final ScreenHost host = live;
        if (host == null) {
            return;
        }
        host.handler.post(new Runnable() {
            @Override
            public void run() {
                if (overlaySuppressed) {
                    host.removeButton();
                } else if (ThemeManager.getScreenMode(host) != ThemeManager.MODE_ACCESSIBILITY) {
                    host.showButton();
                }
            }
        });
    }

    @Override
    public void onDestroy() {
        if (live == this) {
            live = null;
        }
        removeButton();
        handler.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    /* ------------------------------------------------------------------ 识别 */

    private void startHarvest() {
        if (busy) {
            return;
        }
        busy = true;
        setBusy(true);
        handler.post(new Runnable() {
            @Override
            public void run() {
                harvest();
            }
        });
    }

    private void finishHarvest() {
        busy = false;
        setBusy(false);
    }

    /**
     * 认不出码时把这一屏存下来，方便 adb pull 出来对比。
     *
     * <p>存的是 OCR 真正吃到的那张图，不是重新截的——重新截可能已经不是同一屏了，
     * 对比就失去意义。路径在应用自己的外部私有目录里，不进相册。</p>
     */
    private static void dumpShot(Context context, Bitmap shot) {
        java.io.FileOutputStream out = null;
        try {
            java.io.File dir = CaptureMode.shotDir(context);
            java.io.File file = new java.io.File(dir, "last_host_shot.png");
            out = new java.io.FileOutputStream(file);
            shot.compress(Bitmap.CompressFormat.PNG, 100, out);
            out.flush();
            android.util.Log.w("FastCodeScreen", "host shot dumped: " + file.getAbsolutePath());
        } catch (Throwable t) {
            android.util.Log.w("FastCodeScreen", "dump host shot failed", t);
        } finally {
            if (out != null) {
                try {
                    out.close();
                } catch (Throwable ignored) {
                    // 关不掉就算了
                }
            }
        }
    }

    private void setBusy(boolean on) {
        if (floatingButton == null) {
            return;
        }
        floatingButton.setText(on ? R.string.screen_floating_busy : R.string.screen_floating);
        floatingButton.setAlpha(on ? 0.6f : 0.94f);
    }

    private void harvest() {
        final int mode = ThemeManager.getScreenMode(this);
        // 这里不先弹「正在截屏识别」：那是一条带淡入淡出动画的悬浮 Toast，
        // uiautomator dump 要等所有 window 稳定才肯抓节点，动画会让它反复重试、
        // 甚至一直卡住。文字层命中根本不需要这条提示，只有确定要回落 OCR 时才弹。
        final Context app = getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                // 在取件快码自己的列表上按「读这一屏」没有意义：OCR 会把列表里的码
                // 再读一遍，还会把状态栏的 14:00 读成 1400，把行尾的「已取」粘到码后面。
                // 先看一眼最上面的是不是自己，是就直接提示，不截屏也不入库。
                if (isOwnForeground(app, mode)) {
                    android.util.Log.i("FastCodeScreen", "skip harvest: own app is foreground");
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            ScreenToast.show(ScreenHost.this, getString(R.string.screen_own_app));
                            finishHarvest();
                        }
                    });
                    return;
                }
                Bitmap shot = null;
                List<String> codes = null;
                StringBuilder transcript = new StringBuilder();
                // 文字层命中时先拍一张：若这条码缺驿站/地址，用这张图补信息
                final Bitmap[] metaShot = new Bitmap[1];
                // 出第一个码立刻存 + 弹提示，不等到整屏扫完。
                // 用户点一下要的是「有没有码」，不是「等三秒再告诉我有没有码」。
                final boolean[] reported = new boolean[1];
                com.takegai.fastcode.code.TextOcr.CodeSink sink =
                        new com.takegai.fastcode.code.TextOcr.CodeSink() {
                            @Override
                            public void onCode(final String code) {
                                handler.post(new Runnable() {
                                    @Override
                                    public void run() {
                                        if (reported[0]) {
                                            // 已经有提示挂在屏幕上了，后面的码跟着入库就行，
                                            // 再弹一条只会互相盖掉
                                            ScreenHarvest.saveCode(ScreenHost.this, code, null);
                                            return;
                                        }
                                        reported[0] = true;
                                        ScreenHarvest.Result r =
                                                ScreenHarvest.saveCode(ScreenHost.this, code, null);
                                        ScreenToast.show(ScreenHost.this,
                                                messageFor(r, java.util.Collections
                                                        .singletonList(code)));
                                    }
                                });
                            }
                        };
                try {
                    // ① 先读文字层。Shizuku / Root 本来就有 shell 身份，跑一次
                    // uiautomator dump 就能拿到节点文字——短信、聊天这类原生界面
                    // 的文字是 100% 准确的，比 OCR 在小字号下猜字形（23→25、
                    // 34→54、「请凭」→「请任」）靠谱得多，还快得多。
                    String uiText = null;
                    try {
                        uiText = UiTextDump.read(app, mode);
                    } catch (Throwable t) {
                        android.util.Log.w("FastCodeScreen", "ui text read threw", t);
                    }
                    if (uiText != null && uiText.length() > 0) {
                        java.util.List<String> uiCodes =
                                com.takegai.fastcode.code.CodeExtractor.extractScreenAll(uiText);
                        if (!uiCodes.isEmpty()) {
                            codes = uiCodes;
                            transcript.setLength(0);
                            transcript.append(uiText);
                            android.util.Log.i("FastCodeScreen", "ui text hit=" + codes.size()
                                    + " (" + uiText.length() + " chars), skip OCR");
                            // 文字层通常只有码，短信卡片里的地址在图上；先留一张给补信息
                            metaShot[0] = CaptureMode.shootWithShell(app, mode);
                        } else {
                            android.util.Log.i("FastCodeScreen", "ui text no code ("
                                    + uiText.length() + " chars), fallback OCR");
                        }
                    }
                    // ② 文字层没读到码（WebView、自绘列表、图片里的码）才截屏 OCR。
                    // 短信从这里直接命中，根本走不到下面这段耗时的活。
                    if (codes == null) {
                        shot = CaptureMode.shootWithShell(app, mode);
                        if (shot != null) {
                            // 图已经拿到手：从这一刻起切到别的应用也不会影响识别结果。
                            // 立刻告诉用户可以切了；按钮上本来就有「识别中…」，
                            // 所以截屏前不再单弹一条「正在识别」。
                            handler.post(new Runnable() {
                                @Override
                                public void run() {
                                    ScreenToast.show(ScreenHost.this,
                                            getString(R.string.screen_shot_frozen));
                                }
                            });
                            android.util.Log.i("FastCodeScreen", "host shot via "
                                    + CaptureMode.label(app, mode) + ": "
                                    + shot.getWidth() + "x" + shot.getHeight());
                            // 用户选了 AI 且配置齐全：整屏交给云端视觉模型，失败再走本地。
                            if (com.takegai.fastcode.code.AiOcr.isReady(app)) {
                                try {
                                    com.takegai.fastcode.code.AiOcr.Result ai =
                                            com.takegai.fastcode.code.AiOcr.recognize(app, shot);
                                    if (ai != null && !ai.codes.isEmpty()) {
                                        codes = ai.codes;
                                        transcript.setLength(0);
                                        for (int i = 0; i < ai.codes.size(); i++) {
                                            String code = ai.codes.get(i);
                                            String hint = ai.hints == null
                                                    ? null : ai.hints.get(code);
                                            transcript.append(hint == null ? code : hint)
                                                    .append("\n\n");
                                        }
                                        android.util.Log.i("FastCodeScreen",
                                                "host ai codes: " + codes);
                                    } else {
                                        android.util.Log.i("FastCodeScreen",
                                                "host ai found no code, fallback local");
                                    }
                                } catch (Throwable t) {
                                    android.util.Log.w("FastCodeScreen",
                                            "host ai failed, fallback local", t);
                                }
                            }
                            if (codes == null) {
                                codes = com.takegai.fastcode.code.TextOcr.screenCodes(app, shot, transcript, sink);
                            }
                            android.util.Log.i("FastCodeScreen", "host codes="
                                    + (codes == null ? 0 : codes.size())
                                    + " (transcript " + transcript.length() + " chars)");
                            if (codes == null || codes.isEmpty()) {
                                // 认不出来时把这一屏留一张，adb pull 出来就能看清
                                // 到底是「截到的图不对」还是「图对了但规则没命中」
                                dumpShot(app, shot);
                                android.util.Log.w("FastCodeScreen", "host transcript: "
                                        + transcript.toString().replace('\n', '|'));
                            }
                        } else {
                            android.util.Log.w("FastCodeScreen", "host shot failed, mode="
                                    + CaptureMode.label(app, mode));
                        }
                    }
                } catch (Throwable t) {
                    android.util.Log.w("FastCodeScreen", "host ocr failed", t);
                } finally {
                    if (shot != null && !shot.isRecycled()) {
                        shot.recycle();
                    }
                }
                final List<String> found = codes;
                final String text = transcript.toString();
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        // 在 UI 线程里读 reported：那些「出码就报」的 Runnable 也是
                        // post 到同一个 handler 的，队列先进先出，等轮到这段时它们
                        // 一定都执行完了。若在识别线程里提前取值，可能主线程还没来得及
                        // 把 reported 置 true，就会多弹一条重复的提示。
                        if (reported[0]) {
                            // 提示已经给过了（而且是那句准的「已存 xx」），别再拿
                            // 「这一屏没看到取件码」盖掉刚才的提示。
                            //
                            // 但还得做一件事：边扫边报那条路是「见到一个码立刻存」，
                            // 那会儿整屏还没扫完，transcript 是空的，所以存下来的记录
                            // 只有一串数字，快递公司/驿站/地址/单号全空。现在整屏文字
                            // 已经齐了，用 saveCode 再存一遍——CodeStore.add 遇到已有的码
                            // 只补空字段，不会重复记一条。
                            if (found != null) {
                                android.util.Log.i("FastCodeScreen",
                                        "backfill meta for " + found);
                                for (int i = 0; i < found.size(); i++) {
                                    ScreenHarvest.fillMeta(ScreenHost.this, found.get(i), text);
                                }
                            }
                            finishHarvest();
                            return;
                        }
                        onCodes(found, text, metaShot[0]);
                    }
                });
            }
        }, "fastcode-host-ocr").start();
    }

    private void onCodes(List<String> codes, String transcript, Bitmap metaShot) {
        if (codes == null || codes.isEmpty()) {
            ScreenToast.show(this, getString(R.string.screen_none));
            finishHarvest();
            if (metaShot != null && !metaShot.isRecycled()) {
                metaShot.recycle();
            }
            return;
        }
        android.util.Log.i("FastCodeScreen", "host codes=" + codes.size());
        ScreenHarvest.Result result = ScreenHarvest.saveCodes(
                this, codes, transcript, ScreenHarvest.SOURCE);
        ScreenToast.show(this, messageFor(result, codes));
        finishHarvest();
        if (result.missingMeta && metaShot != null) {
            fillMetaFromShot(metaShot, codes);
        } else if (metaShot != null && !metaShot.isRecycled()) {
            metaShot.recycle();
        }
    }

    /** 文字层只有码、缺驿站/地址：拿刚才那张图再跑一次 OCR，只补字段，不再提示 */
    private void fillMetaFromShot(final Bitmap shot, final List<String> codes) {
        final Context app = getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                StringBuilder transcript = new StringBuilder();
                try {
                    com.takegai.fastcode.code.TextOcr.screenCodes(app, shot, transcript);
                } catch (Throwable t) {
                    android.util.Log.w("FastCodeScreen", "meta ocr failed", t);
                }
                for (int i = 0; i < codes.size(); i++) {
                    try {
                        ScreenHarvest.fillMeta(app, codes.get(i), transcript.toString());
                    } catch (Throwable t) {
                        android.util.Log.w("FastCodeScreen", "fill meta failed", t);
                    }
                }
                if (!shot.isRecycled()) {
                    shot.recycle();
                }
            }
        }, "fastcode-host-meta").start();
    }

    private String messageFor(ScreenHarvest.Result result, List<String> codes) {
        if (result != null && result.added != null && !result.added.isEmpty()) {
            if (result.added.size() == 1) {
                return getString(R.string.screen_saved, result.added.get(0));
            }
            return getString(R.string.screen_saved_multi, result.added.size(), result.added.get(0));
        }
        // 全都存过了：别报「没看到」，那是在撒谎
        if (result != null && codes != null && !codes.isEmpty()
                && result.skippedTaken >= codes.size()) {
            return getString(R.string.screen_taken_skip, codes.get(0));
        }
        return getString(R.string.screen_dup, codes.get(0));
    }

    /* -------------------------------------------------------------- 拖动/点击 */

    private final class DragTouch implements View.OnTouchListener {

        private final WindowManager.LayoutParams params;
        private final View view;
        // 锚点在构造里算：字段初始化时 params 还没赋值，写成字段初始化会编译不过
        private final boolean bottomAnchored;
        private final boolean endAnchored;
        private final int slop;

        private int downX;
        private int downY;
        private int startX;
        private int startY;
        private boolean moved;

        DragTouch(WindowManager.LayoutParams params, View view) {
            this.params = params;
            this.view = view;
            this.bottomAnchored = (params.gravity & Gravity.BOTTOM) == Gravity.BOTTOM;
            this.endAnchored = (params.gravity & Gravity.END) == Gravity.END;
            this.slop = Math.round(HarvestService.TOUCH_SLOP_DP * dp);
        }

        @Override
        public boolean onTouch(View v, MotionEvent event) {
            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    downX = (int) event.getRawX();
                    downY = (int) event.getRawY();
                    startX = params.x;
                    startY = params.y;
                    moved = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    int dx = (int) event.getRawX() - downX;
                    int dy = (int) event.getRawY() - downY;
                    if (Math.abs(dx) > slop || Math.abs(dy) > slop) {
                        moved = true;
                    }
                    if (moved) {
                        params.x = startX + (endAnchored ? -dx : dx);
                        params.y = startY + (bottomAnchored ? -dy : dy);
                        try {
                            windowManager.updateViewLayout(view, params);
                        } catch (Throwable ignored) {
                            // 窗口没了就算了
                        }
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    finishHarvest();
                    return true;
                case MotionEvent.ACTION_UP:
                    if (!moved) {
                        view.setAlpha(0.6f);
                        handler.postDelayed(new Runnable() {
                            @Override
                            public void run() {
                                if (floatingButton != null) {
                                    floatingButton.setAlpha(0.94f);
                                }
                            }
                        }, 120);
                        startHarvest();
                    } else {
                        HarvestService.rememberButtonPosition(ScreenHost.this, params.x, params.y);
                    }
                    return true;
                default:
                    return false;
            }
        }
    }

    /**
     * 现在最上面的应用是不是取件快码自己。
     *
     * <p>用 shell 身份跑一次 dumpsys 拿 topResumedActivity。输出写到应用自己的
     * 外部目录再由本进程读回来——Executor 只回退出码，拿不到 stdout。
     * 查询失败一律当「不是自己」，宁可多扫一次也不要误伤正常读屏。</p>
     */
    private static boolean isOwnForeground(Context app, int mode) {
        CaptureMode.Executor executor = CaptureMode.executorFor(app, mode);
        if (executor == null) {
            return false;
        }
        java.io.File dir = CaptureMode.shotDir(app);
        if (dir == null) {
            return false;
        }
        java.io.File f = new java.io.File(dir, "fg_tmp.txt");
        if (f.exists() && !f.delete()) {
            return false;
        }
        try {
            executor.exec("dumpsys activity activities | grep -m1 topResumedActivity > "
                    + f.getAbsolutePath() + "; chmod 644 " + f.getAbsolutePath());
        } catch (Throwable t) {
            return false;
        }
        String line = readSmall(f);
        if (f.exists()) {
            f.delete();
        }
        return line != null && line.contains(app.getPackageName());
    }

    private static String readSmall(java.io.File f) {
        if (f == null || !f.exists()) {
            return null;
        }
        try (java.io.BufferedReader reader = new java.io.BufferedReader(
                new java.io.InputStreamReader(new java.io.FileInputStream(f), "UTF-8"))) {
            StringBuilder sb = new StringBuilder();
            String s;
            while ((s = reader.readLine()) != null) {
                sb.append(s).append('\n');
            }
            return sb.toString();
        } catch (Throwable t) {
            return null;
        }
    }
}
