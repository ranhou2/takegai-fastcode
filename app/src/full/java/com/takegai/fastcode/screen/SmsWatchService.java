package com.takegai.fastcode.screen;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;

import com.takegai.fastcode.R;
import com.takegai.fastcode.ThemeManager;

import java.io.File;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 短信自动监听：参照 LSPosed 模块「hook 短信入库点」的思路，
 * 没有 LSPosed 时用 Root / Shizuku 的 shell 身份做增量监听。
 *
 * <p>原理：每隔一段时间以 shell 身份查一次 {@code content://sms/inbox} 的最新 _id，
 * 只处理比上次记下的 _id 更大的短信（增量游标），抽到取件码就走同一条
 * {@link AutoCapture#feed(Context, String, String)} 入库链路。重复扫到的码由 CodeStore 去重。</p>
 *
 * <p>三条硬约束（都踩过坑，别再改回去）：</p>
 * <ol>
 *   <li>{@code startForegroundService()} 之后必须在 5 秒内 {@code startForeground()}，
 *       否则系统直接抛 {@code ForegroundServiceDidNotStartInTimeException} 把进程杀掉。
 *       所以 onStartCommand 第一件事就是 startForeground，前面不跑任何 shell。</li>
 *   <li>「停止」绝不能走 {@code startForegroundService()}：那样服务只 stopSelf 不 startForeground，
 *       同样算超时。停就老老实实 {@link Context#stopService(Intent)}。</li>
 *   <li>查询短信是 fork su / Shizuku 的阻塞操作，一律放后台线程，
 *       主线程只负责排期，否则 5 秒窗口和 ANR 一起找上门。</li>
 * </ol>
 *
 * <p>不申请短信权限、不联网；所有处理都在本机、用完即删临时文件。</p>
 */
public final class SmsWatchService extends Service {

    public static final String ACTION_START = "com.takegai.fastcode.SMS_WATCH_START";
    public static final String ACTION_STOP = "com.takegai.fastcode.SMS_WATCH_STOP";

    private static final String TAG = "FastCodeScreen";
    private static final String CHANNEL = "sms_watch";
    private static final int NOTIFICATION_ID = 1;

    /**
     * 正文里的换行会被 {@code content query} 原样带出来：一条多行短信在多行输出里
     * 长得像好几条记录。所以不能按行解析，要按 "Row:" 切块，块内 body= 后面整段都算正文，
     * 否则第一行之后的内容（经常正好是取件码那一行）会被丢掉。
     */
    private static final String ROW_SPLIT = "\nRow: ";
    private static final Pattern FIRST_ID = Pattern.compile("_id=(\\d+)");

    /** 主线程：只负责按设置里的间隔排期，不做任何 IO */
    private Handler handler;
    /** 后台线程：shell 查询、解析、入库全在这里 */
    private Handler worker;
    private HandlerThread workerThread;
    private Runnable task;

    /** 进程内是否已有一个跑着的实例：避免每次 onResume 都重发 startForegroundService */
    private static volatile boolean alive;
    /** 设置页改完间隔要立刻重排，拿当前实例用 */
    private static volatile SmsWatchService current;

    private volatile long lastId = -1;
    private volatile boolean baselineReady;
    private volatile boolean running;
    private boolean foregroundStarted;
    private boolean queryWarned;
    /** 扫过多少次：调试广播用它核对「检测间隔」到底生没生效 */
    private static volatile int ticks;

    public static int tickCount() {
        return ticks;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        current = this;
        handler = new Handler(Looper.getMainLooper());
        workerThread = new HandlerThread("sms-watch");
        workerThread.start();
        worker = new Handler(workerThread.getLooper());
        task = new Runnable() {
            @Override
            public void run() {
                if (!running) {
                    return;
                }
                // 查询丢给后台，主线程立刻回来继续排期
                worker.post(scanTask);
                // 间隔每次现读：设置里改成 10 秒 / 5 分钟，下一轮就按新值走
                handler.postDelayed(this, ThemeManager.getSmsIntervalSec(SmsWatchService.this) * 1000L);
            }
        };
    }

    /** 设置页改了检测间隔：停掉旧的排期，立刻按新间隔重新开始 */
    public static void onIntervalChanged(Context context) {
        SmsWatchService s = current;
        if (s == null || s.handler == null || s.task == null) {
            return;
        }
        s.handler.removeCallbacks(s.task);
        if (s.running) {
            s.handler.post(s.task);
        }
    }

    private final Runnable scanTask = new Runnable() {
        @Override
        public void run() {
            if (!running) {
                return;
            }
            ticks++;
            try {
                // 第一次先定基线：优先接上次落盘的游标，停机期间来的短信这一轮就补上；
                // 真没有游标（首次安装 / 清过数据）才取「当前最新 _id」，历史交给手动回补
                if (!baselineReady) {
                    long saved = ThemeManager.getSmsLastId(SmsWatchService.this);
                    if (saved > 0) {
                        lastId = saved;
                        baselineReady = true;
                        android.util.Log.i(TAG, "sms watch resume at " + saved);
                    } else {
                        long id = readLatestId();
                        if (id > 0) {
                            lastId = id;
                            baselineReady = true;
                            ThemeManager.setSmsLastId(SmsWatchService.this, id);
                            // 只打一次：baseline<=0 说明 su / Shizuku 那条路没通，日志里一眼能看出来
                            android.util.Log.i(TAG, "sms watch baseline=" + id);
                        }
                        return;
                    }
                }
                scanNew();
            } catch (Throwable t) {
                android.util.Log.w(TAG, "sms watch scan failed", t);
            }
        }
    };

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            // 走的是 stopService，本来就没有前台要求，直接退
            running = false;
            stopSelf();
            return START_NOT_STICKY;
        }
        if (ThemeManager.isSmsRealtime(this) && SmsReceiver.hasPermission(this)) {
            // 实时通道已经接管：这次可能是 startForegroundService 进来的，
            // 先把前台补上再退，否则系统按「没在 5 秒内 startForeground」崩进程
            startForegroundSafely();
            running = false;
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!ThemeManager.isSmsAuto(this)) {
            // 开关恰好在这一瞬间被关掉：这次仍可能是 startForegroundService 进来的，
            // 先把前台补上再退，否则系统依旧按「没在 5 秒内 startForeground」崩进程
            startForegroundSafely();
            running = false;
            stopSelf();
            return START_NOT_STICKY;
        }
        // 必须在 5 秒内完成，且必须排在一切耗时操作之前
        if (!startForegroundSafely()) {
            running = false;
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!running) {
            running = true;
            handler.post(task);
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        alive = false;
        if (current == this) {
            current = null;
        }
        if (handler != null && task != null) {
            handler.removeCallbacks(task);
        }
        if (worker != null) {
            worker.removeCallbacksAndMessages(null);
        }
        if (workerThread != null) {
            workerThread.quitSafely();
            workerThread = null;
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    /** 前台化；失败（少权限 / 类型不允许）就返回 false，让服务安静退出而不是崩 */
    private boolean startForegroundSafely() {
        if (foregroundStarted) {
            return true;
        }
        try {
            Notification n = notification(false);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, n,
                        android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
            } else {
                startForeground(NOTIFICATION_ID, n);
            }
            foregroundStarted = true;
            alive = true;
            return true;
        } catch (Throwable t) {
            android.util.Log.w(TAG, "startForeground failed", t);
            return false;
        }
    }

    /** 按取屏方式选 shell 身份：Root 优先，否则 Shizuku；不碰无障碍 */
    private String shellQuery(String cmd, java.io.File file) {
        int mode = ThemeManager.getScreenMode(this);
        if (mode == ThemeManager.MODE_ROOT) {
            String out = CaptureMode.RootShell.execForOutput(cmd, file);
            if (out != null) {
                return out;
            }
        }
        return ShizukuShell.execForOutput(cmd, file);
    }

    /** 增量扫一次：只取 _id 大于 lastId 的短信 */
    private void scanNew() {
        if (lastId <= 0) {
            // 基线没拿到就别扫，否则 "1=1" 会把整个收件箱翻一遍
            return;
        }
        java.util.List<String> bodies = new java.util.ArrayList<String>();
        File dir = CaptureMode.shotDir(this);
        if (dir == null) {
            return;
        }
        File file = new File(dir, "sms_watch.txt");
        String path = file.getAbsolutePath();
        // 不再 rm：`>` 本来就会截断，多一条命令只是多一次 fork。
        // 排序用 _id 而不是 date：游标就是 _id，两者同源才不会漏（date 可能被系统修正）。
        // 停机很久后收件箱可能积压几千条，单次查询文本超过 1MB 会被 execForOutput
        // 判为失败返回 null，lastId 永不推进——之后每轮都重复失败，短信记录永久停摆。
        // content query 的 --limit 是 API 28 才有的参数，老设备拼了会让整条查询失败，
        // 所以只在支持时限制每批 200 条；老设备维持原样，靠 _id 游标逐轮推进。
        String limit = android.os.Build.VERSION.SDK_INT >= 28 ? " --limit 200" : "";
        String cmd = "content query --uri content://sms/inbox --projection _id:date:address:body"
                + " --where '_id>" + lastId + "' --sort '_id DESC'" + limit + " > " + path
                + " 2>/dev/null; c=$?; chmod 666 " + path + " 2>/dev/null; exit $c";
        String text = shellQuery(cmd, file);
        if (text == null) {
            // 只在第一次失败时提醒：没 root / 没 Shizuku 时每 30 秒刷一条日志没意义
            if (!queryWarned) {
                queryWarned = true;
                android.util.Log.w(TAG, "sms watch: query failed (no root / no shizuku?)");
            }
            return;
        }
        if (text.length() == 0) {
            return;
        }
        // 按 "Row:" 切块而不是按行：正文里的换行会把一条短信拆成多行，
        // 逐行匹配只能拿到第一行，码在后面就漏了（驿站短信经常把码单独放一行）
        String[] rows = text.split(ROW_SPLIT);
        long maxId = lastId;
        java.util.List<String> fresh = new java.util.ArrayList<String>();
        for (String row : rows) {
            Matcher m = FIRST_ID.matcher(row);
            if (!m.find()) {
                continue;
            }
            try {
                long id = Long.parseLong(m.group(1));
                if (id > maxId) {
                    maxId = id;
                }
                if (id <= lastId) {
                    continue;
                }
                // body= 之后整块都算正文，内部的换行保留给抽码逻辑当上下文
                int bi = row.indexOf("body=");
                String body = bi < 0 ? "" : row.substring(bi + 5).trim();
                String addr = AutoCapture.senderOf(row);
                if (body.length() == 0
                        || com.takegai.fastcode.code.CodeExtractor.isCarrierSender(addr)) {
                    continue;
                }
                if (body.length() > 0) {
                    ScreenHarvest.Result rr = AutoCapture.feed(getApplicationContext(), body, "sms", addr);
                    if (rr != null && rr.added != null) {
                        for (String code : rr.added) {
                            if (!fresh.contains(code)) {
                                fresh.add(code);
                            }
                        }
                    }
                }
            } catch (NumberFormatException ignored) {
            }
        }
        lastId = maxId;
        // 游标落盘：下次进程重建 / 重启手机接着这里往后扫，不把停机期间的短信当历史丢掉
        ThemeManager.setSmsLastId(this, maxId);
        // 自动认到新码就弹出来：应用在前台弹卡片，在后台就浮一条横幅
        if (!fresh.isEmpty()) {
            NewCodeAlert.show(this, fresh);
            refreshNotification();
            // 首页正开着的话，列表也要立刻多出这一条，不能等用户切后台再回来
            final com.takegai.fastcode.MainActivity home = com.takegai.fastcode.MainActivity.alive;
            if (home != null) {
                home.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        home.refreshCodesNow();
                    }
                });
            }
        }
    }

    /** 当前最新的短信 _id，作为启动基线 */
    private long readLatestId() {
        File dir = CaptureMode.shotDir(this);
        if (dir == null) {
            return -1;
        }
        File file = new File(dir, "sms_latest.txt");
        String cmd = "rm -f " + file.getAbsolutePath()
                + "; content query --uri content://sms/inbox --projection _id"
                + " --sort 'date DESC' > " + file.getAbsolutePath()
                + " 2>/dev/null; c=$?; chmod 666 " + file.getAbsolutePath()
                + " 2>/dev/null; exit $c";
        String text = shellQuery(cmd, file);
        if (text == null || text.length() == 0) {
            return -1;
        }
        Matcher m = FIRST_ID.matcher(text);
        if (!m.find()) {
            return -1;
        }
        try {
            return Long.parseLong(m.group(1));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** 短信通道由谁驱动：0 实时接管 / 1 轮询兜底 / 2 未开启 */
    public static int driveState(Context context) {
        if (!com.takegai.fastcode.FlavorConfig.hasSms()) {
            return 2;
        }
        if (ThemeManager.isSmsRealtime(context)
                && SmsReceiver.hasPermission(context)) {
            return 0;
        }
        return ThemeManager.isSmsAuto(context) ? 1 : 2;
    }

    /** 一句话状态：入口行的值、首页右上角的徽标共用同一来源，不会各说各话 */
    public static String driveLabel(Context context) {
        switch (driveState(context)) {
            case 0:
                return context.getString(com.takegai.fastcode.R.string.sms_state_realtime);
            case 1:
                return context.getString(com.takegai.fastcode.R.string.sms_state_poll,
                        ThemeManager.intervalLabel(context,
                                ThemeManager.getSmsIntervalSec(context)));
            default:
                return context.getString(com.takegai.fastcode.R.string.sms_state_off);
        }
    }

    /**
     * 启动 / 停止服务，供设置页和宿主调用。
     *
     * <p>开就走 startForegroundService（服务会立刻 startForeground），
     * 关就直接 stopService —— 绝不能拿 startForegroundService 去发「停止」指令。</p>
     */
    public static void sync(Context context) {
        try {
            // 精简版 / 标准版没有短信功能：万一从旧版数据里带着开关过来，也要把服务停掉
            if (!com.takegai.fastcode.FlavorConfig.hasSms()) {
                context.stopService(new Intent(context, SmsWatchService.class));
                return;
            }
            // 实时通道已经通了：轮询连服务都不用起，常驻通知也一起消失
            boolean realtime = ThemeManager.isSmsRealtime(context) && SmsReceiver.hasPermission(context);
            if (realtime || !ThemeManager.isSmsAuto(context)) {
                context.stopService(new Intent(context, SmsWatchService.class));
                return;
            }
            if (alive) {
                // 已经在跑了：别再发一次 startForegroundService，纯属给系统送把柄
                return;
            }
            Intent intent = new Intent(context, SmsWatchService.class);
            intent.setAction(ACTION_START);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent);
            } else {
                context.startService(intent);
            }
        } catch (Throwable t) {
            android.util.Log.w(TAG, "sms watch sync failed", t);
        }
    }

    private Notification notification(boolean withCount) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel ch = new NotificationChannel(CHANNEL, "短信自动记录",
                    NotificationManager.IMPORTANCE_LOW);
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.createNotificationChannel(ch);
            }
        }
        // 点通知直接进 App：只留一个入口，不用再去桌面找图标
        Intent open = new Intent(this, com.takegai.fastcode.MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, flags);

        // 只有从后台线程刷新时才数待取条数：前台化那 5 秒窗口里不能读库
        int pending = withCount ? pendingCount() : 0;
        String text = pending > 0
                ? pending + " 个待取 · 新短信自动存入"
                : "新取件短信会自动存入本机";
        Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL)
                : new Notification.Builder(this);
        return b.setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("取件快码 · 短信自动记录中")
                .setContentText(text)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }

    /** 扫到新码后把待取条数刷到通知上；没前台化就不折腾 */
    private void refreshNotification() {
        try {
            if (!foregroundStarted) {
                return;
            }
            NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.notify(NOTIFICATION_ID, notification(true));
            }
        } catch (Throwable t) {
            android.util.Log.w(TAG, "refresh notification failed", t);
        }
    }

    /** 通知栏里显示「N 个待取」：只数没取的，取过的沉底不算 */
    private int pendingCount() {
        try {
            java.util.List<com.takegai.fastcode.code.PickupCode> list =
                    com.takegai.fastcode.code.CodeStore.all(this);
            int n = 0;
            for (int i = 0; i < list.size(); i++) {
                if (!list.get(i).taken) {
                    n++;
                }
            }
            return n;
        } catch (Throwable t) {
            return 0;
        }
    }
}
