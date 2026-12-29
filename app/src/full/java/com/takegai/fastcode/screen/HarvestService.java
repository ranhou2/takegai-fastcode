package com.takegai.fastcode.screen;

import android.accessibilityservice.AccessibilityService;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.TextView;

import com.takegai.fastcode.R;
import com.takegai.fastcode.ThemeManager;

import java.util.List;
import com.takegai.fastcode.Tokens;

/**
 * 读屏取码的无障碍服务。
 *
 * <p>和 2.4.0 那版是同一个思路（读无障碍节点文字，不用截图、不用 OCR），
 * 但触发方式完全不同：</p>
 *
 * <ul>
 *   <li>2.4.0：主页点「读屏取码」→ 开 60 秒窗口 → 窗口内自动扫；过了 60 秒失效。</li>
 *   <li>现在：开关开着就一直有效；屏幕上常驻一个小圆按钮，
 *       <b>点一下就只读当前这一屏</b>，点几次读几次，不想读了把开关关掉。</li>
 * </ul>
 *
 * <p>不监听窗口变化，因此也不会被动采集任何东西——只有手指按下那个按钮的瞬间才去要一次节点树。</p>
 */
public class HarvestService extends AccessibilityService {

    /** 一次最多读这么多字符，防止某个超长列表把主线程拖住（整屏全扫，给得宽一点） */
    private static final int MAX_CHARS = 30000;
    /** 节点树最多下钻这么多层（WebView / 长列表的嵌套比原生界面深） */
    private static final int MAX_DEPTH = 60;
    /** 手指移动超过这个距离就算拖动按钮，不触发识别 */
    static final int TOUCH_SLOP_DP = 8;
    /** 诊断广播：adb 里发一下，等同于用户点了「读这一屏」 */
    private static final String DIAG_ACTION = "com.takegai.fastcode.HARVEST_NOW";

    /** 诊断用：把一张图片交给同一套 OCR 走一遍（调试识别规则时用，正式流程不用它） */
    private static final String DIAG_FILE_ACTION = "com.takegai.fastcode.OCR_FILE";

    /** 正在显示的服务实例：首页开关变化时用来同步那个悬浮按钮 */
    private static HarvestService live;

    /**
     * 底栏切到身份码 / 设置页时临时收起悬浮按钮。
     *
     * <p>静态的：服务可能在 MainActivity 之后才连上，onServiceConnected 里
     * 调 syncButton 时也要能看到当前页的状态，不然会先冒出来再消失。</p>
     */
    private static boolean overlaySuppressed;

    /** 诊断广播接收器：持有引用才能在 onDestroy 里反注册，避免持有 Service 泄漏 */
    private android.content.BroadcastReceiver diagReceiver;

    private final Handler handler = new Handler(Looper.getMainLooper());

    private WindowManager windowManager;
    private TextView floatingButton;
    private WindowManager.LayoutParams floatingParams;
    private boolean buttonAdded;

    /**
     * 正在识别中。
     *
     * <p>整屏 OCR 要一两秒，这期间用户很容易连点第二下、第三下。以前没有这个闸门，
     * 后点的那几下会在 {@code screenCodes} 的 synchronized 上排队，等前一次跑完再跑，
     * 最后连着弹好几条提示——明明只读了同一屏。</p>
     */
    private boolean busy;

    private final Runnable harvestTask = new Runnable() {
        @Override
        public void run() {
            harvest();
        }
    };

    /**
     * 服务连上时的初始化。
     *
     * <p>每一步都单独 try/catch：预热 OCR 失败、诊断接收器注册失败、前台通知被
     * 系统拒绝……任何一步都不能把整个服务带下去。保活只是「让服务活得久」，
     * 它自己反倒不能成为崩溃源。</p>
     */
    @Override
    protected void onServiceConnected() {
        try {
            super.onServiceConnected();
        } catch (Throwable t) {
            android.util.Log.w("FastCodeScreen", "super.onServiceConnected failed", t);
        }
        try {
            live = this;
            windowManager = (WindowManager) getSystemService(WINDOW_SERVICE);
            // 连上时把状态打出来：出问题时一眼能看出是「开关关的」还是「按钮被系统拦了」
            android.util.Log.i("FastCodeScreen", "service connected, switchOn="
                    + ScreenHarvest.isOn(this) + ", screenshot=" + ScreenshotShooter.available());
        } catch (Throwable t) {
            android.util.Log.w("FastCodeScreen", "service bookkeeping failed", t);
        }
        try {
            // 记一笔「授权过」：下次这个标记还在、服务却连不上，就说明是装新版本 / 被速冻
            // 把授权弄丢了，而不是用户没配过
            com.takegai.fastcode.ThemeManager.setScreenGranted(this, true);
        } catch (Throwable ignored) {
            // 偏好写失败不影响读屏
        }
        try {
            // 无障碍模式也预热一份引擎：这条路的截图 OCR 同样吃首次 init 的 2 秒
            com.takegai.fastcode.code.TextOcr.warmUp(this);
        } catch (Throwable t) {
            android.util.Log.w("FastCodeScreen", "warmUp failed", t);
        }
        try {
            registerDiagHook();
        } catch (Throwable t) {
            android.util.Log.w("FastCodeScreen", "diag hook failed", t);
        }
        try {
            // 前台常驻：降低被系统随手回收的概率；系统不允许时静默降级
            ScreenKeepAlive.startForeground(this);
        } catch (Throwable t) {
            android.util.Log.w("FastCodeScreen", "startForeground failed", t);
        }
        try {
            // 15 分钟查一次授权还在不在，被关了发通知提醒。
            // 只在用户开着读屏时才排：授权还在但功能开关是关的，
            // 每次服务重连都排一条会白唤醒；顺手把旧闹钟清掉。
            if (ScreenHarvest.isOn(this)) {
                ScreenKeepAlive.scheduleCheck(this);
            } else {
                ScreenKeepAlive.cancelCheck(this);
            }
        } catch (Throwable t) {
            android.util.Log.w("FastCodeScreen", "scheduleCheck failed", t);
        }
        try {
            // 服务重新连上：把之前「已断开」的提醒清掉，别让用户看着旧通知发愣
            ScreenKeepAlive.runCheck(this, false);
        } catch (Throwable t) {
            android.util.Log.w("FastCodeScreen", "runCheck failed", t);
        }
        try {
            syncButton();
        } catch (Throwable t) {
            android.util.Log.w("FastCodeScreen", "syncButton failed", t);
        }
        try {
            if (ScreenHarvest.isOn(this)) {
                ScreenToast.show(this, getString(R.string.screen_ready));
            }
        } catch (Throwable ignored) {
            // 提示弹不出来不影响服务
        }
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        try {
            // 刻意什么都不做：读屏只在用户点「读这一屏」时读一次，不靠事件触发。
            // 短信自动记录已交给 SmsWatchService（Shizuku shell 增量查短信），
            // 不在这里监听通知——那条路依赖无障碍服务被绑上，而 Root 模式下服务通常没开。
        } catch (Throwable t) {
            // 这个回调里抛异常会被系统记成服务异常，直接吃掉
            android.util.Log.w("FastCodeScreen", "onAccessibilityEvent failed", t);
        }
    }

    @Override
    public void onInterrupt() {
        try {
            hideButton();
        } catch (Throwable t) {
            android.util.Log.w("FastCodeScreen", "onInterrupt failed", t);
        }
    }

    @Override
    public boolean onUnbind(android.content.Intent intent) {
        try {
            live = null;
            hideButton();
            ScreenToast.dismiss();
        } catch (Throwable t) {
            android.util.Log.w("FastCodeScreen", "onUnbind cleanup failed", t);
        }
        try {
            // 服务都没了，常驻通知也不能留着；定时自检故意不取消——
            // 用户是从系统设置把它关掉时，后面还要靠自检提醒他重新开
            ScreenKeepAlive.stopForeground(this);
        } catch (Throwable ignored) {
            // 已经不在前台，撤不掉也没关系
        }
        try {
            return super.onUnbind(intent);
        } catch (Throwable t) {
            android.util.Log.w("FastCodeScreen", "super.onUnbind failed", t);
            return false;
        }
    }

    @Override
    public void onDestroy() {
        try {
            live = null;
            handler.removeCallbacks(harvestTask);
        } catch (Throwable ignored) {
            // 清理失败不影响进程退出
        }
        // 动态注册的接收器必须反注册，否则它一直持有 Service 引用直到进程死亡
        if (diagReceiver != null) {
            try {
                unregisterReceiver(diagReceiver);
            } catch (Throwable ignored) {
                // 系统已经解绑 / 没注册成功，当作已清理
            }
            diagReceiver = null;
        }
        try {
            hideButton();
            ScreenToast.dismiss();
        } catch (Throwable t) {
            android.util.Log.w("FastCodeScreen", "onDestroy cleanup failed", t);
        }
        try {
            ScreenKeepAlive.stopForeground(this);
        } catch (Throwable ignored) {
            // 已经不在前台，撤不掉也没关系
        }
        try {
            super.onDestroy();
        } catch (Throwable t) {
            android.util.Log.w("FastCodeScreen", "super.onDestroy failed", t);
        }
    }

    /**
     * 诊断用的小开关：让 adb 能替用户点一下「读这一屏」。
     *
     * <pre>adb shell am broadcast -a com.takegai.fastcode.HARVEST_NOW</pre>
     *
     * <p>手机上没法用 adb 模拟点击（要 INJECT_EVENTS），可「点一下能不能认出来」
     * 恰恰是最需要现场验证的事，所以留这个入口。只读一次屏，不改任何设置；
     * 开关关着时照样不读。</p>
     */
    private void registerDiagHook() {
        try {
            android.content.IntentFilter filter = new android.content.IntentFilter();
            filter.addAction(DIAG_ACTION);
            filter.addAction(DIAG_FILE_ACTION);
            diagReceiver = new android.content.BroadcastReceiver() {
                @Override
                public void onReceive(android.content.Context context, android.content.Intent intent) {
                    String action = intent == null ? null : intent.getAction();
                    if (DIAG_FILE_ACTION.equals(action)) {
                        // 拿一张已有图片走同一套 OCR：用来对着一张真实截图
                        // 反复调规则，不用每次都在手机上重现那个界面。
                        //
                        // 只认本应用私有目录里的文件：这个广播是导出的（不导出 adb 就发不进来），
                        // 不设白名单的话任何第三方应用都能让它去解码 /sdcard 上任意一张图，
                        // 白送一个读文件的入口和一个跑几十秒 OCR 的耗电入口。
                        String path = intent.getStringExtra("path");
                        android.util.Log.i("FastCodeScreen", "diag ocr file: " + path);
                        if (insidePrivateDir(HarvestService.this, path)) {
                            ocrFileForDiagnosis(path);
                        } else {
                            android.util.Log.w("FastCodeScreen",
                                    "diag: refuse path outside private dir: " + path);
                        }
                        return;
                    }
                    android.util.Log.i("FastCodeScreen", "diag broadcast -> harvest");
                    handler.removeCallbacks(harvestTask);
                    handler.post(harvestTask);
                }
            };
            // 关键：导出但必须加 DUMP 权限。不加的话任何第三方 App 都能发这两个
            // action，反复触发整屏 OCR（耗电/卡顿），还能诱导把屏幕上的码入库。
            // DUMP 只有 shell/root/系统有——adb 调试照常可用，普通 App 发不进来
            // （和 manifest 里 ProbeReceiver 的保护级别一致）。
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                registerReceiver(diagReceiver, filter, "android.permission.DUMP", null,
                        0x2 /* Context.RECEIVER_EXPORTED */);
            } else {
                registerReceiver(diagReceiver, filter, "android.permission.DUMP", null);
            }
        } catch (Throwable t) {
            android.util.Log.w("FastCodeScreen", "diag hook failed", t);
        }
    }

    /**
     * 这个路径是不是落在本应用的私有目录里。
     *
     * <p>用规范化后的绝对路径比前缀，而不是 {@code startsWith(base)}：后者能被
     * {@code /sdcard/Android/data/com.takegai.fastcode/files/../../Pictures/x.jpg}
     * 这种带 .. 的写法绕过。</p>
     */
    static boolean insidePrivateDir(Context context, String path) {
        if (context == null || path == null || path.length() == 0) {
            return false;
        }
        try {
            java.io.File target = new java.io.File(path).getCanonicalFile();
            String[] bases = new String[2];
            java.io.File ext = context.getExternalFilesDir(null);
            bases[0] = ext == null ? null : ext.getCanonicalPath();
            bases[1] = context.getCacheDir().getCanonicalPath();
            String abs = target.getAbsolutePath();
            for (int i = 0; i < bases.length; i++) {
                if (bases[i] == null) {
                    continue;
                }
                if (abs.equals(bases[i]) || abs.startsWith(bases[i] + java.io.File.separator)) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
            // 解析不了就当不合法
        }
        return false;
    }

    /** 诊断用：把指定路径的图片当「刚截的屏」送进 OCR，只打日志不落库 */
    private void ocrFileForDiagnosis(final String path) {
        if (path == null || path.length() == 0) {
            return;
        }
        final android.content.Context app = getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                Bitmap bitmap = null;
                StringBuilder transcript = new StringBuilder();
                try {
                    bitmap = android.graphics.BitmapFactory.decodeFile(path);
                    if (bitmap == null) {
                        android.util.Log.w("FastCodeScreen", "diag: cannot decode " + path);
                        return;
                    }
                    android.util.Log.i("FastCodeScreen", "diag: decoded "
                            + bitmap.getWidth() + "x" + bitmap.getHeight());
                    java.util.List<String> codes =
                            com.takegai.fastcode.code.TextOcr.screenCodes(app, bitmap, transcript);
                    // 日志只留条数 / 长度：屏幕文字里可能同时有取件码和私人信息，
                    // 不再原样打进 logcat。
                    android.util.Log.i("FastCodeScreen", "diag codes=" + codes.size());
                    String text = transcript.toString();
                    android.util.Log.i("FastCodeScreen", "diag transcript chars=" + text.length());
                    String raw = com.takegai.fastcode.code.TextOcr.recognize(
                            app, bitmap, 0, false, 7 /* PSM_SINGLE_LINE */);
                    android.util.Log.i("FastCodeScreen", "diag raw chars=" + raw.length());
                } catch (Throwable t) {
                    android.util.Log.w("FastCodeScreen", "diag ocr file failed", t);
                } finally {
                    if (bitmap != null) {
                        try {
                            bitmap.recycle();
                        } catch (Throwable ignored) {
                            // 回收失败无所谓
                        }
                    }
                }
            }
        }, "fastcode-diag").start();
    }

    // ---------------------------------------------------------------- 悬浮按钮
    /**
     * 首页 / 设置里的开关变了以后调一下，让悬浮按钮跟着出现或消失。
     *
     * <p>服务没在跑（系统里没授权）时这里是空操作，下次连上会自动补上。</p>
     */
    public static void refresh(android.content.Context context) {
        HarvestService service = live;
        if (service != null) {
            service.syncButton();
        }
        // 切到 Shizuku / Root 时，按钮由 ScreenHost 那个普通 Service 撑着；
        // 切回无障碍就把它停掉，免得两个按钮同时在。
        // 这里必须用传进来的 context：Shizuku 模式下无障碍服务可能压根没连上，
        // live 是 null，光看 live 会以为「没事可做」，于是按钮永远不出现。
        syncHost(context);
    }

    /**
     * 按当前模式决定 ScreenHost 该起来还是该停。
     *
     * <p>{@code context} 为 null 时说明无障碍服务还没连上，
     * 这时也照样按模式判断——Shizuku 模式本来就不需要无障碍在线。</p>
     */
    public static void syncHost(android.content.Context context) {
        if (context == null) {
            return;
        }
        // 只有 Shizuku / Root 需要 ScreenHost 那个普通 Service 撑按钮；
        // 无障碍由本服务自己挂悬浮窗。
        int mode = ThemeManager.getScreenMode(context);
        boolean wantHost = ScreenHarvest.isOn(context)
                && (mode == ThemeManager.MODE_SHIZUKU || mode == ThemeManager.MODE_ROOT);
        if (wantHost) {
            ScreenHost.start(context);
        } else {
            ScreenHost.stop(context);
        }
    }

    /**
     * 不看按钮、直接读一屏（自检和调试用）。
     *
     * <p>按钮点不了的时候（手机上没手、adb 又发不了触摸事件）总得有个入口能验证
     * 「识别这条链到底通不通」。这里按当前模式把人分给对的那一边：无障碍模式交给
     * 无障碍服务，Shizuku / Root 交给 {@link ScreenHost}。</p>
     *
     * @return 是否已经有人接手；false 表示当前模式下没有任何活着的执行者
     */
    public static boolean harvestNow(android.content.Context context) {
        if (context == null) {
            return false;
        }
        int mode = ThemeManager.getScreenMode(context);
        if (mode == ThemeManager.MODE_ACCESSIBILITY) {
            HarvestService service = live;
            if (service == null) {
                return false;
            }
            service.handler.removeCallbacks(service.harvestTask);
            service.handler.post(service.harvestTask);
            return true;
        }
        // Shizuku / Root：host 可能还没起来（刚切模式），先拉起来再读。
        // 起来需要一点时间，所以延后一拍再让它读，否则那一下会扑空。
        ScreenHost.start(context);
        if (ScreenHost.harvestNow()) {
            return true;
        }
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override
            public void run() {
                ScreenHost.harvestNow();
            }
        }, 600L);
        return true;
    }

    /** 开关开着才显示按钮；关掉就把它从窗口上撤下来 */
    private void syncButton() {
        if (overlaySuppressed) {
            hideButton();
            return;
        }
        // 用 Shizuku / Root 时按钮归 ScreenHost 管：无障碍这边再挂一个，
        // 屏幕上就会出现两个「读这一屏」，点哪个都只认一半
        if (ScreenHarvest.isOn(this)
                && ThemeManager.getScreenMode(this) == ThemeManager.MODE_ACCESSIBILITY) {
            showButton();
        } else {
            hideButton();
        }
    }

    /** 首页底栏换页时调用：收起 / 放出「读这一屏」悬浮按钮 */
    public static void setOverlaySuppressed(boolean suppressed) {
        overlaySuppressed = suppressed;
        final HarvestService service = live;
        if (service == null) {
            return;
        }
        service.handler.post(new Runnable() {
            @Override
            public void run() {
                service.syncButton();
            }
        });
    }

    private void showButton() {
        if (buttonAdded || windowManager == null) {
            return;
        }
        float density = getResources().getDisplayMetrics().density;

        TextView view = new TextView(this);
        view.setText(R.string.screen_floating);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, Tokens.TypeScale.CAPTION);
        com.takegai.fastcode.M3.applyLineHeight(view);
        view.setTextColor(0xFFFFFFFF);
        view.setGravity(Gravity.CENTER);
        view.setSingleLine(true);
        view.setPadding(Math.round(14 * density), Math.round(9 * density),
                Math.round(14 * density), Math.round(9 * density));

        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xF02B4A43);
        bg.setCornerRadius(Tokens.Shape.PILL * density);
        bg.setStroke(Math.round(density), 0x40FFFFFF);
        view.setBackground(bg);
        view.setAlpha(0.94f);

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                // 可点但不可聚焦：不会把当前应用顶掉，getRootInActiveWindow 拿到的仍是你正在看的那个界面
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        // 位置：默认右下角贴底（内容区一般空着，不容易压到「复制 / 取件」这类按钮），
        // 用户拖过之后记住他拖到哪儿。MIUI 速冻会把进程干掉、回来时服务重新绑定，
        // 不记位置的话按钮每次都跳回右下角，等于每次都得重拖一遍。
        lp.gravity = Gravity.BOTTOM | Gravity.END;
        lp.x = Math.round(12 * density);
        lp.y = Math.round(72 * density);
        int[] saved = buttonPosition(this);
        if (saved != null) {
            lp.x = saved[0];
            lp.y = saved[1];
        }

        view.setOnTouchListener(new DragTouch(lp, density));
        try {
            windowManager.addView(view, lp);
            floatingButton = view;
            floatingParams = lp;
            buttonAdded = true;
            android.util.Log.i("FastCodeScreen", "floating button added");
        } catch (Throwable t) {
            // 加不上就退回系统 Toast：至少让用户知道开关是通的，只是悬浮层被拒了
            android.util.Log.w("FastCodeScreen", "floating button failed", t);
            android.widget.Toast.makeText(this, R.string.screen_float_failed,
                    android.widget.Toast.LENGTH_LONG).show();
        }
    }

    /**
     * 悬浮按钮上次被拖到的位置。
     *
     * @return {x, y}（跟 WindowManager.LayoutParams 里那对一样，是相对贴边重力的偏移量）；
     *         没存过就是 null，用默认位置
     */
    static int[] buttonPosition(android.content.Context context) {
        android.content.SharedPreferences p = context.getSharedPreferences(
                "fastcode_screen_btn", android.content.Context.MODE_PRIVATE);
        if (!p.contains("x") || !p.contains("y")) {
            return null;
        }
        return new int[]{p.getInt("x", 0), p.getInt("y", 0)};
    }

    /** 记住拖到哪儿了，下次服务重连时按这个位置摆回去 */
    static void rememberButtonPosition(android.content.Context context, int x, int y) {
        context.getSharedPreferences("fastcode_screen_btn", android.content.Context.MODE_PRIVATE)
                .edit().putInt("x", x).putInt("y", y).apply();
    }

    private void hideButton() {
        if (!buttonAdded) {
            return;
        }
        buttonAdded = false;
        View view = floatingButton;
        floatingButton = null;
        floatingParams = null;
        if (view == null || windowManager == null) {
            return;
        }
        try {
            windowManager.removeView(view);
        } catch (Throwable ignored) {
            // 已经不在窗口上了
        }
    }

    /** 拖动挪位置；手指没怎么动就当作「点了一下」，读当前这一屏 */
    private final class DragTouch implements View.OnTouchListener {
        private final WindowManager.LayoutParams params;
        /** 贴右边摆放时，x 是从右边缘往左量；类似地 y 贴底时从下边缘往上量，拖动要反号 */
        private final boolean endAnchored;
        private final boolean bottomAnchored;
        private final int slop;
        private int downX;
        private int downY;
        private int startX;
        private int startY;
        private boolean moved;

        DragTouch(WindowManager.LayoutParams params, float density) {
            this.params = params;
            this.endAnchored = (params.gravity & Gravity.END) == Gravity.END;
            this.bottomAnchored = (params.gravity & Gravity.BOTTOM) == Gravity.BOTTOM;
            this.slop = Math.round(TOUCH_SLOP_DP * density);
        }

        @Override
        public boolean onTouch(View view, MotionEvent event) {
            switch (event.getActionMasked()) {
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
                    // 手势被系统打断（下拉通知、来电…）：既不算点击也不算拖动，
                    // 但要保证闸门和按钮文字不会卡住
                    finishHarvest();
                    return true;
                case MotionEvent.ACTION_UP:
                    if (!moved) {
                        // 轻微按下反馈，让用户知道点到了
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
                        // 拖完了记住位置，下次服务重连还摆在这儿
                        rememberButtonPosition(HarvestService.this, params.x, params.y);
                    }
                    return true;
                default:
                    return false;
            }
        }
    }

    // ---------------------------------------------------------------- 读屏

    /**
     * 点一下就进来：挡住连点，顺便让按钮显示「识别中」。
     *
     * <p>以前点下去只有 120ms 的透明度闪烁，然后就是一两秒的安静——整屏 OCR
     * 实测 1.5–2.5 秒，这段时间里用户完全不知道点没点上，于是再点一下，
     * 两次识别排队跑，最后连弹两条提示。这里用一个 busy 闸门同时解决两件事：
     * 重复的点击直接丢掉，按钮文字变一下告诉人「在认了」。</p>
     */
    private void startHarvest() {
        if (busy) {
            return;
        }
        busy = true;
        // 闸门自愈：takeScreenshot 在部分 ROM 上偶发黑图，重试的回调也可能不再来，
        // busy 就永远放不开了——用户点一次读屏之后按钮永远停在「识别中」。
        // 30 秒远大于正常「截屏 + 整屏 OCR」的耗时，到点强制收尾。
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (busy) {
                    android.util.Log.w("FastCodeScreen", "harvest stuck, force finish");
                    finishHarvest();
                }
            }
        }, 30000L);
        setButtonBusy(true);
        handler.removeCallbacks(harvestTask);
        handler.post(harvestTask);
    }

    /** 识别结束（无论有没有结果）都要把闸门放开、按钮文字复原 */
    private void finishHarvest() {
        busy = false;
        setButtonBusy(false);
    }

    private void setButtonBusy(boolean on) {
        if (floatingButton == null) {
            return;
        }
        floatingButton.setText(on ? R.string.screen_floating_busy : R.string.screen_floating);
        floatingButton.setAlpha(on ? 0.6f : 0.94f);
    }

    /**
     * 读当前这一屏，抽码存下，弹一条小提示。
     *
     * <p>两条路，先易后难：</p>
     * <ol>
     *   <li><b>文字层</b>：无障碍节点树里有字就直接抽。原生界面、短信、聊天列表走这条，
     *       几毫秒出结果，最准。</li>
     *   <li><b>截屏 OCR</b>：文字层里一个码都没有（WebView、自绘列表、图片里的码、
     *       小程序的 canvas 页面，节点树基本是空的），就截一张当前屏幕交给本地
     *       Tesseract 认。这条路慢（一两秒），所以只在第一条路没结果时才走。</li>
     * </ol>
     *
     * <p>两条路都不联网、不上传；截的图用完就丢，不落盘、不进相册。</p>
     */
    private void harvest() {
        try {
            harvestOnce();
        } catch (Throwable t) {
            // 读屏半路抛异常也必须把闸门放开，否则 busy 永远是 true，
            // 那个按钮点一次就彻底没反应了（用户只会觉得「又坏了」）
            android.util.Log.w("FastCodeScreen", "harvest failed", t);
            ScreenToast.show(this, getString(R.string.screen_none));
            finishHarvest();
        }
    }

    private void harvestOnce() {
        if (!ScreenHarvest.isOn(this)) {
            hideButton();
            finishHarvest();
            return;
        }
        String text = readScreen();
        // 打日志：认不出来时用 adb logcat 就能看到这一屏到底有哪些字，
        // 不用猜是排版问题还是规则问题。只在点按钮时打，不刷屏。
        android.util.Log.i("FastCodeScreen", "screen text chars=" + text.length());

        ScreenHarvest.Result result = ScreenHarvest.save(this, text);
        // 和上面的 screen text 配对：只打条数，绝不把码打到 logcat
        android.util.Log.i("FastCodeScreen",
                "harvest found=" + (result == null || result.found == null ? 0 : result.found.size())
                        + " added=" + (result == null || result.added == null ? 0 : result.added.size()));
        if (result != null && result.found != null && !result.found.isEmpty()) {
            // 文字层只有码、地址在短信卡片/图片里时，再截一张图补驿站和地址
            if (result.missingMeta) {
                fillMetaFromAccessibility(result.found);
            }
            ScreenToast.show(this, messageFor(result));
            finishHarvest();
            return;
        }

        // 文字层没读到码，就该截图交给 OCR 了。三种模式下「谁能截屏」不一样：
        // Shizuku / Root 有 shell 身份，截屏随时能拍、不依赖无障碍服务的存活；
        // 无障碍模式只能靠 AccessibilityService.takeScreenshot（30+ 才有）。
        int mode = CaptureMode.current(this);
        if (mode == ThemeManager.MODE_SHIZUKU || mode == ThemeManager.MODE_ROOT) {
            ScreenToast.show(this, getString(R.string.screen_reading));
            final int shellMode = mode;
            // su / Shizuku 可能挂起（root 授权框被 ROM 静默吞掉时 waitFor 永远不返回）。
            // 这里绝不能在主线程等：harvestTask 本来就跑在主线程上，挂一次 busy 闸门
            // 就永远放不开了，用户点一次读屏之后整个功能哑掉。截屏整段放后台，
            // 成不成回主线程再走无障碍兜底。
            new Thread(new Runnable() {
                @Override
                public void run() {
                    Bitmap shot = CaptureMode.shootWithShell(HarvestService.this, shellMode);
                    if (shot != null) {
                        // 图已到手，后续识别在后台跑，切应用不会影响结果
                        ScreenToast.show(HarvestService.this,
                                getString(R.string.screen_shot_frozen));
                        android.util.Log.i("FastCodeScreen", "shell shot via "
                                + CaptureMode.label(HarvestService.this, shellMode) + ": "
                                + shot.getWidth() + "x" + shot.getHeight());
                        ocrInBackground(shot);
                        return;
                    }
                    android.util.Log.w("FastCodeScreen",
                            "shell shot unavailable, fallback to accessibility");
                    handler.post(new Runnable() {
                        @Override
                        public void run() {
                            // 选中的这条路不通（Shizuku 服务没了、root 掉了）：说清楚，
                            // 再回落到无障碍——用户选的模式只是「优先」，不是「唯一」
                            ScreenToast.show(HarvestService.this, getString(
                                    R.string.screen_mode_fallback,
                                    CaptureMode.label(HarvestService.this, shellMode)));
                            accessibilityShot(result);
                        }
                    });
                }
            }, "fastcode-shell-shot").start();
            return;
        }

        accessibilityShot(result);
    }

    /**
     * 无障碍截屏 + 兜底提示。shell 模式失败回落到这里时也走这一条：
     * result 是文字层那次 save 的结果（通常 found 为空），兜底提示要用。
     */
    private void accessibilityShot(ScreenHarvest.Result result) {
        int mode = CaptureMode.current(this);

        // 无障碍截屏。版本判断写在这里而不是 ScreenshotShooter.available()：老系统上连类都不加载，
        // 免得它引用的 HardwareBuffer（26+）在类校验阶段就炸。（shell 失败回落也走这里。）
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R
                && ScreenshotShooter.available()) {
            ScreenToast.show(this, getString(R.string.screen_reading));
            ScreenshotShooter.shoot(this, new ScreenshotShooter.Callback() {
                @Override
                public void onBitmap(Bitmap bitmap) {
                    if (bitmap == null) {
                        ScreenToast.show(HarvestService.this, getString(R.string.screen_none));
                        finishHarvest();
                        return;
                    }
                    // 图已到手，识别在后台跑，切应用不会影响结果
                    ScreenToast.show(HarvestService.this,
                            getString(R.string.screen_shot_frozen));
                    // busy 保持到 onOcrDone 才放开：截屏 + 整屏 OCR 是同一件事
                    ocrInBackground(bitmap);
                }
            });
            return;
        }

        ScreenToast.show(this, messageFor(result));
        finishHarvest();
    }

    /** 文字层命中但缺驿站/地址：截一张图交给 OCR，只补字段，不再弹提示 */
    private void fillMetaFromAccessibility(final List<String> codes) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R
                || !ScreenshotShooter.available()) {
            return;
        }
        ScreenshotShooter.shoot(this, new ScreenshotShooter.Callback() {
            @Override
            public void onBitmap(Bitmap bitmap) {
                if (bitmap == null) {
                    return;
                }
                final Bitmap shot = bitmap;
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        StringBuilder transcript = new StringBuilder();
                        try {
                            com.takegai.fastcode.code.TextOcr.screenCodes(
                                    getApplicationContext(), shot, transcript);
                        } catch (Throwable t) {
                            android.util.Log.w("FastCodeScreen", "meta ocr failed", t);
                        }
                        for (int i = 0; i < codes.size(); i++) {
                            try {
                                ScreenHarvest.fillMeta(getApplicationContext(),
                                        codes.get(i), transcript.toString());
                            } catch (Throwable t) {
                                android.util.Log.w("FastCodeScreen", "fill meta failed", t);
                            }
                        }
                        if (!shot.isRecycled()) {
                            shot.recycle();
                        }
                    }
                }, "fastcode-meta-ocr").start();
            }
        });
    }

    /**
     * OCR 很吃 CPU（整屏一两秒），扔到后台线程，认完回主线程弹提示。
     *
     * <p>关键改动：<b>不再把整屏缩到 1600 再识别</b>。缩完取件码那行只剩十几像素高，
     * Tesseract 认 3/5/8/6 全靠猜——这就是「截图识别不准」。现在按原始分辨率
     * 分条带读（{@link com.takegai.fastcode.code.TextOcr#screenCodes}），
     * 找到像码的行再单独裁出来放大三路表决。</p>
     */
    private void ocrInBackground(final Bitmap shot) {
        final android.content.Context app = getApplicationContext();
        // 出第一个码就立刻存 + 提示，别让用户盯着「识别中…」等整屏扫完。
        // 后面的码继续扫，扫到了静默入库（已经有提示挂在屏幕上，再弹只会互相盖掉）。
        final boolean[] reported = new boolean[1];
        // 每个码单独精读出来的「码上下几行」，用来认快递公司；整屏粗扫经常漏掉小字公司名
        final java.util.Map<String, String> contexts =
                new java.util.HashMap<String, String>();
        final com.takegai.fastcode.code.TextOcr.CodeSink sink =
                new com.takegai.fastcode.code.TextOcr.CodeSink() {
                    @Override
                    public void onCode(final String code) {
                        handler.post(new Runnable() {
                            @Override
                            public void run() {
                                if (reported[0]) {
                                    ScreenHarvest.saveCode(HarvestService.this, code, null);
                                    return;
                                }
                                reported[0] = true;
                                ScreenHarvest.Result r =
                                        ScreenHarvest.saveCode(HarvestService.this, code, null);
                                ScreenToast.show(HarvestService.this,
                                        messageFor(r));
                            }
                        });
                    }
                };
        new Thread(new Runnable() {
            @Override
            public void run() {
                dumpForDiagnosis(shot);
                // 用户选了 AI 且配置齐全：先让云端读整屏。失败 / 没读出码就回退本地，
                // 不让网络问题把「读这一屏」变成不可用。
                if (com.takegai.fastcode.code.AiOcr.isReady(app)) {
                    try {
                        final com.takegai.fastcode.code.AiOcr.Result ai =
                                com.takegai.fastcode.code.AiOcr.recognize(app, shot);
                        if (ai != null && !ai.codes.isEmpty()) {
                            handler.post(new Runnable() {
                                @Override
                                public void run() {
                                    onAiDone(ai);
                                }
                            });
                            return;
                        }
                        android.util.Log.i("FastCodeScreen",
                                "ai found no code, fallback offline");
                        handler.post(new Runnable() {
                            @Override
                            public void run() {
                                ScreenToast.show(HarvestService.this,
                                        getString(R.string.ai_fallback_offline));
                            }
                        });
                    } catch (Throwable t) {
                        android.util.Log.w("FastCodeScreen",
                                "ai ocr failed, fallback offline", t);
                        final String why = com.takegai.fastcode.code.AiOcr.describe(t);
                        handler.post(new Runnable() {
                            @Override
                            public void run() {
                                ScreenToast.show(HarvestService.this,
                                        getString(R.string.ai_fallback_reason, why));
                            }
                        });
                    }
                }
                java.util.List<String> codes = null;
                final StringBuilder transcript = new StringBuilder();
                try {
                    codes = com.takegai.fastcode.code.TextOcr
                            .screenCodes(app, shot, transcript, sink, contexts);
                } catch (Throwable t) {
                    android.util.Log.w("FastCodeScreen", "ocr failed", t);
                }
                final java.util.List<String> codeList = codes;
                final String text = transcript.toString();
                handler.post(new Runnable() {
                    @Override
                    public void run() {
                        // 到 UI 线程里再读 reported：出码上报的 Runnable 排在同一个
                        // handler 上、且先于这段入队，等轮到这里时它们必定已经跑完。
                        onOcrDone(codeList, text, reported[0], contexts);
                    }
                });
            }
        }, "fastcode-ocr").start();
    }

    /**
     * AI 识别结果入库：每条码带自己的公司 / 驿站上下文，避免一屏多件时串名。
     */
    private void onAiDone(com.takegai.fastcode.code.AiOcr.Result ai) {
        android.util.Log.i("FastCodeScreen", "ai codes=" + ai.codes.size());
        ScreenHarvest.Result last = null;
        for (int i = 0; i < ai.codes.size(); i++) {
            String code = ai.codes.get(i);
            String hint = ai.hints == null ? null : ai.hints.get(code);
            if (hint == null || hint.length() == 0) {
                hint = ai.text;
            }
            ScreenHarvest.Result result = ScreenHarvest.saveCode(this, code, hint);
            if (last == null
                    || (result != null && result.added != null && !result.added.isEmpty())) {
                last = result;
            }
        }
        ScreenToast.show(this, messageFor(last));
        finishHarvest();
    }

    /**
     * 把这次截的图留在应用私有缓存里（每次覆盖，只留一张）。
     *
     * <p>认不准的时候光看日志没用——得看到那张图本身才知道是排版问题、压缩问题
     * 还是规则问题。放在 cacheDir 里，不进相册、不联网，系统空间紧张时会被清掉，
     * 也不会出现在任何「最近照片」里。</p>
     */
    private void dumpForDiagnosis(Bitmap shot) {
        java.io.FileOutputStream out = null;
        try {
            // 放外部私有目录（/sdcard/Android/data/<包名>/files）：不进相册、不联网，
            // 但 adb 或文件管理器能翻到，认错码时可以把原图拉出来核对
            java.io.File dir = getExternalFilesDir(null);
            if (dir == null) {
                dir = getCacheDir();
            }
            java.io.File file = new java.io.File(dir, "last_shot.png");
            out = new java.io.FileOutputStream(file);
            shot.compress(Bitmap.CompressFormat.PNG, 100, out);
            android.util.Log.i("FastCodeScreen", "shot dumped: " + file.getAbsolutePath()
                    + " (" + shot.getWidth() + "x" + shot.getHeight() + ")");
        } catch (Throwable t) {
            android.util.Log.w("FastCodeScreen", "dump shot failed", t);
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

    /**
     * OCR 认完了：把码存下，并把整屏文字当上下文一起交给 CodeMeta。
     *
     * <p>以前这里传的 hint 是 null，于是 OCR 这条路存下来的码只有一串数字——
     * 快递公司、驿站、地址、运单号全是空的，跟读屏那条路存出来的记录差一截。
     * 其实同一屏的字 OCR 都已经认出来了（「申通快递 773451683352848」
     * 「福建理工大学南校区菜鸟驿站」「学园路3号」），顺手传进去就能补齐。</p>
     */
    private void onOcrDone(List<String> ocrCodes, String transcript, boolean alreadyReported,
                           java.util.Map<String, String> contexts) {
        if (alreadyReported) {
            // 边扫边报的那条路已经把码存下并弹过提示了，不能再弹一条
            // 「这一屏没看到取件码」把刚才那句准的盖掉。
            //
            // 但提示是「见到第一个码立刻弹」的，那会儿整屏文字还没扫完，
            // 存下来的记录只有一串数字。现在 transcript 齐了，再存一遍补
            // 快递公司/驿站/地址/单号——CodeStore.add 只填空字段，不重复记。
            android.util.Log.i("FastCodeScreen", "ocr codes already reported=" + ocrCodes.size());
            if (ocrCodes != null) {
                for (int i = 0; i < ocrCodes.size(); i++) {
                    ScreenHarvest.saveCode(this, ocrCodes.get(i),
                            hintFor(ocrCodes.get(i), transcript, contexts));
                }
            }
            finishHarvest();
            return;
        }
        if (ocrCodes == null || ocrCodes.isEmpty()) {
            android.util.Log.i("FastCodeScreen", "ocr found no code");
            ScreenToast.show(this, getString(R.string.screen_none));
            finishHarvest();
            return;
        }
        android.util.Log.i("FastCodeScreen", "ocr codes=" + ocrCodes.size());
        ScreenHarvest.Result result = null;
        for (int i = 0; i < ocrCodes.size(); i++) {
            ScreenHarvest.Result extra = ScreenHarvest.saveCode(this, ocrCodes.get(i),
                    hintFor(ocrCodes.get(i), transcript, contexts));
            if (extra != null && extra.added != null && !extra.added.isEmpty()) {
                result = extra;
            } else if (result == null) {
                result = extra;
            }
        }
        ScreenToast.show(this, messageFor(result));
        finishHarvest();
    }

    /**
     * 拼给 {@link ScreenHarvest#saveCode} 的上下文：码本身放第一行，后面接这块
     * 近距离精读出来的字（里面有本卡片的快递公司），最后才是整屏文字兜底。
     * 这样「就近认公司」定位到的就是这张卡，不会串到隔壁。
     */
    private String hintFor(String code, String transcript,
                           java.util.Map<String, String> contexts) {
        String ctx = contexts == null ? null : contexts.get(code);
        if (ctx == null || ctx.trim().length() == 0) {
            return transcript;
        }
        // 有本卡片的精读结果就只用它，不再把整屏文字接在后面。
        // 整屏文字里别家公司的名字会被 scopeOf 的 2 行窗口捞到，
        // 之前 12-4-6011 的申通被贴成中通就是这么来的。
        return code + "\n" + ctx;
    }

    /**
     * 把当前屏幕上所有能读到的文字拼起来。
     *
     * <p>只读「活动窗口」在淘宝 / 拼多多上会漏码：这两家的码卡片常常在自己的
     * 窗口层级里（WebView、弹层、底部抽屉），而活动窗口是外面那层。
     * 所以先读活动窗口，再把它之外的窗口也扫一遍，谁先读到算谁的。</p>
     */
    private String readScreen() {
        StringBuilder sb = new StringBuilder();

        AccessibilityNodeInfo active = null;
        try {
            active = getRootInActiveWindow();
            // 自己的 App 不读：首页列表、设置页里残留的码都不算「这一屏」，
            // 之前会把当前页看不到的码也读出来，用户看到的就是识别错。
            if (active != null && !isOwnPackage(active.getPackageName())) {
                collect(active, sb, 0);
            }
        } catch (Throwable ignored) {
            // 窗口在读取过程中消失就当下面的窗口还有机会
        } finally {
            recycle(active);
        }

        // 活动窗口没读出码时，把其余窗口也翻一遍（淘宝/拼多多的码卡片常在外面）
        if (sb.indexOf("-") < 0 || sb.length() < 40) {
            List<AccessibilityWindowInfo> windows = null;
            try {
                windows = getWindows();
            } catch (Throwable ignored) {
                windows = null;
            }
            if (windows != null) {
                for (int i = 0; i < windows.size(); i++) {
                    AccessibilityWindowInfo window = windows.get(i);
                    if (window == null) {
                        continue;
                    }
                    // 只翻应用窗口：状态栏、导航栏、输入法、我们自己的悬浮层
                    // 里的时间和数字都不是取件码，读进来只会把结果带偏。
                    try {
                        if (window.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) {
                            continue;
                        }
                    } catch (Throwable ignored) {
                        continue;
                    }
                    AccessibilityNodeInfo root = null;
                    try {
                        root = window.getRoot();
                        if (root != null && !isOwnPackage(root.getPackageName())) {
                            sb.append('\n');
                            collect(root, sb, 0);
                        }
                    } catch (Throwable ignored) {
                        // 单个窗口读不了就跳过
                    } finally {
                        recycle(root);
                        try {
                            window.recycle();
                        } catch (Throwable ignored) {
                            // 同上
                        }
                    }
                }
            }
        }
        return sb.toString();
    }

    private boolean isOwnPackage(CharSequence packageName) {
        return packageName != null && getPackageName().contentEquals(packageName);
    }

    private static void recycle(AccessibilityNodeInfo node) {
        if (node == null) {
            return;
        }
        try {
            node.recycle();
        } catch (Throwable ignored) {
            // 部分 ROM 上回收会抛，忽略
        }
    }

    private void collect(AccessibilityNodeInfo node, StringBuilder sb, int depth) {
        if (node == null || depth > MAX_DEPTH || sb.length() > MAX_CHARS) {
            return;
        }
        // 只收用户眼前看得见的文字。列表里滑出屏幕的卡片、被别的页盖住的
        // 内容、预加载的下一屏都还挂在节点树上，读进来会冒出一堆「假取件码」。
        boolean visible;
        try {
            visible = node.isVisibleToUser();
        } catch (Throwable t) {
            visible = true;
        }
        if (visible) {
            CharSequence text = node.getText();
            if (text != null && text.length() > 0) {
                sb.append(text).append('\n');
            }
            CharSequence desc = node.getContentDescription();
            if (desc != null && desc.length() > 0) {
                sb.append(desc).append('\n');
            }
        }
        int count = node.getChildCount();
        for (int i = 0; i < count; i++) {
            if (sb.length() > MAX_CHARS) {
                return;
            }
            AccessibilityNodeInfo child = null;
            try {
                child = node.getChild(i);
                if (child != null) {
                    collect(child, sb, depth + 1);
                }
            } catch (Throwable ignored) {
                // 单个子节点拿不到就跳过，别让整屏都读不出来
            } finally {
                if (child != null) {
                    try {
                        child.recycle();
                    } catch (Throwable ignored) {
                        // 同上
                    }
                }
            }
        }
    }

    private String messageFor(ScreenHarvest.Result result) {
        if (result == null) {
            return getString(R.string.screen_none);
        }
        List<String> added = result.added;
        if (added != null && !added.isEmpty()) {
            if (added.size() == 1) {
                return getString(R.string.screen_saved, added.get(0));
            }
            return getString(R.string.screen_saved_multi, added.size(), added.get(0));
        }
        List<String> found = result.found;
        if (found != null && !found.isEmpty()) {
            // 认出来了，但已经点过「已取」：说清楚是故意不记，别让用户以为没认到
            if (result.skippedTaken >= found.size()) {
                return getString(R.string.screen_taken_skip, found.get(0));
            }
            // 之前就存过了：告诉用户认出来了，只是没重复记
            return getString(R.string.screen_dup, found.get(0));
        }
        return getString(R.string.screen_none);
    }

}
