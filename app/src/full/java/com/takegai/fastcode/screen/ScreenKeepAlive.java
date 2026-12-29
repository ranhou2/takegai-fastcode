package com.takegai.fastcode.screen;

import android.accessibilityservice.AccessibilityService;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;

import com.takegai.fastcode.R;

import java.util.Locale;

/**
 * 读屏服务的保活辅助。
 *
 * <p>只做四件事，全部是「系统允许的合规做法」，不碰提权 / 互拉 / 隐藏通知：</p>
 * <ol>
 *   <li>无障碍服务连上时挂一条常驻通知，降低被系统随手回收的概率；</li>
 *   <li>告诉用户电池优化白名单在哪、一键跳过去；</li>
 *   <li>按机型带用户去厂商的自启动管理页；</li>
 *   <li>每 15 分钟查一次授权是否还在，被关了发通知提醒重新开启。</li>
 * </ol>
 *
 * <p>所有方法都把异常吃在内部：保活本身不能反过来让服务崩掉。</p>
 */
public final class ScreenKeepAlive {

    /** 定时自检的广播 action，KeepAliveReceiver 只认这一个 */
    public static final String ACTION_CHECK = "com.takegai.fastcode.SCREEN_CHECK";

    /** 前台常驻通知的渠道：低重要度，不响不震，只占一行 */
    private static final String CHANNEL_ONGOING = "screen_service";
    /** 掉线提醒的渠道：默认重要度，要让用户看见 */
    private static final String CHANNEL_ALERT = "screen_alert";

    /** 通知 id：避开 SmsWatchService 的 1，两个通知互不覆盖 */
    private static final int NOTIF_FG = 0x10;
    private static final int NOTIF_ALERT = 0x11;

    /** 自检间隔：15 分钟。inexact repeating，Doze 下被推迟也没关系 */
    private static final long CHECK_INTERVAL_MS = 15 * 60 * 1000L;

    private static final String TAG = "FastCodeScreen";

    private ScreenKeepAlive() {
        // 工具类，不允许实例化
    }

    // ────────────────────────────── 前台常驻 ──────────────────────────────

    /**
     * 把无障碍服务挂成前台。
     *
     * <p>AccessibilityService 由系统绑定，属于「system-bound service」，
     * 允许在这里调 startForeground。Android 14 起必须声明前台服务类型，
     * 清单里用的是 specialUse；只要任何一步不被系统允许，就安静放弃，
     * 服务本身继续跑，只是没有常驻通知。</p>
     *
     * @return 是否真的挂上了
     */
    public static boolean startForeground(AccessibilityService service) {
        if (service == null) {
            return false;
        }
        try {
            ensureChannel(service, CHANNEL_ONGOING,
                    service.getString(R.string.screen_channel_ongoing),
                    NotificationManager.IMPORTANCE_LOW);
            Notification notification = foregroundNotification(service);
            if (Build.VERSION.SDK_INT >= 34) {
                service.startForeground(NOTIF_FG, notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                service.startForeground(NOTIF_FG, notification);
            }
            return true;
        } catch (Throwable t) {
            android.util.Log.w(TAG, "keep-alive startForeground failed", t);
            return false;
        }
    }

    /** 服务断开 / 销毁时撤掉常驻通知；失败就算了，系统会在服务没了之后自己清 */
    public static void stopForeground(AccessibilityService service) {
        if (service == null) {
            return;
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                service.stopForeground(android.app.Service.STOP_FOREGROUND_REMOVE);
            } else {
                service.stopForeground(true);
            }
        } catch (Throwable t) {
            android.util.Log.w(TAG, "keep-alive stopForeground failed", t);
        }
    }

    private static Notification foregroundNotification(Context context) {
        Intent open = new Intent(context, com.takegai.fastcode.MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(context, NOTIF_FG, open, pendingFlags());
        Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(context, CHANNEL_ONGOING)
                : new Notification.Builder(context);
        return b.setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle(context.getString(R.string.screen_fg_title))
                .setContentText(context.getString(R.string.screen_fg_text))
                .setContentIntent(pi)
                .setOngoing(true)
                .setShowWhen(false)
                .build();
    }

    // ────────────────────────────── 定时自检 ──────────────────────────────

    /** 排上 15 分钟一次的授权自检；重复调用共用同一个 PendingIntent，不会叠加 */
    public static void scheduleCheck(Context context) {
        try {
            AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            if (am == null) {
                return;
            }
            am.setInexactRepeating(AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    SystemClock.elapsedRealtime() + CHECK_INTERVAL_MS,
                    CHECK_INTERVAL_MS, checkIntent(context));
        } catch (Throwable t) {
            android.util.Log.w(TAG, "keep-alive schedule failed", t);
        }
    }

    /** 用户主动关掉读屏开关：停止自检，并把之前的掉线提醒一起清掉 */
    public static void cancelCheck(Context context) {
        try {
            AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            PendingIntent pi = checkIntent(context);
            if (am != null) {
                am.cancel(pi);
            }
            pi.cancel();
        } catch (Throwable t) {
            android.util.Log.w(TAG, "keep-alive cancel failed", t);
        }
        cancelAlert(context);
    }

    /**
     * 自检一次。
     *
     * <p>只在「用户开过读屏」且「系统授权确实没了」时提醒；两个条件缺一不可，
     * 否则没开功能的用户也会收到通知。</p>
     *
     * @param afterRestart 开机 / 覆盖安装后的检查，文案换成「重启后需重新开启」
     */
    public static void runCheck(Context context, boolean afterRestart) {
        try {
            Context app = context.getApplicationContext();
            if (!ScreenHarvest.isOn(app)) {
                cancelAlert(app);
                return;
            }
            if (ScreenHarvest.isServiceOn(app)) {
                cancelAlert(app);
                return;
            }
            notifyNeedReopen(app, afterRestart);
        } catch (Throwable t) {
            android.util.Log.w(TAG, "keep-alive check failed", t);
        }
    }

    private static PendingIntent checkIntent(Context context) {
        Intent intent = new Intent(context, KeepAliveReceiver.class);
        intent.setAction(ACTION_CHECK);
        return PendingIntent.getBroadcast(context, NOTIF_ALERT, intent, pendingFlags());
    }

    // ────────────────────────────── 掉线提醒 ──────────────────────────────

    /** 发「读屏服务已断开」通知，点一下直接进系统无障碍页 */
    public static void notifyNeedReopen(Context context, boolean afterRestart) {
        try {
            NotificationManager nm =
                    (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) {
                return;
            }
            ensureChannel(context, CHANNEL_ALERT,
                    context.getString(R.string.screen_channel_alert),
                    NotificationManager.IMPORTANCE_DEFAULT);

            Intent open = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            PendingIntent pi = PendingIntent.getActivity(context, NOTIF_ALERT, open, pendingFlags());

            Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                    ? new Notification.Builder(context, CHANNEL_ALERT)
                    : new Notification.Builder(context);
            b.setSmallIcon(R.mipmap.ic_launcher)
                    .setContentTitle(context.getString(R.string.screen_lost_title))
                    .setContentText(context.getString(afterRestart
                            ? R.string.screen_lost_text_boot : R.string.screen_lost_text))
                    .setContentIntent(pi)
                    .setAutoCancel(true);
            nm.notify(NOTIF_ALERT, b.build());
        } catch (Throwable t) {
            android.util.Log.w(TAG, "keep-alive notify failed", t);
        }
    }

    private static void cancelAlert(Context context) {
        try {
            NotificationManager nm =
                    (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) {
                nm.cancel(NOTIF_ALERT);
            }
        } catch (Throwable ignored) {
            // 通知服务不可用就算了，不影响服务本身
        }
    }

    // ────────────────────────────── 系统入口 ──────────────────────────────

    /** 是否已在电池优化白名单里；Android 6.0 以下没有这项机制，直接算 true */
    public static boolean isIgnoringBattery(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return true;
        }
        try {
            PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(context.getPackageName());
        } catch (Throwable t) {
            return false;
        }
    }

    /** 拉系统「不优化电池」对话框；机型不认就退到电池优化列表，再退到应用详情 */
    public static void openBatteryWhitelist(Activity activity) {
        if (activity == null) {
            return;
        }
        try {
            Intent intent = new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
            intent.setData(Uri.parse("package:" + activity.getPackageName()));
            activity.startActivity(intent);
            return;
        } catch (Throwable ignored) {
            // 继续走下一个兜底
        }
        try {
            activity.startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            return;
        } catch (Throwable ignored) {
            // 继续走下一个兜底
        }
        openAppDetails(activity);
    }

    /** 跳系统无障碍设置页；系统没有这个页面时退到设置首页 */
    public static void openAccessibilityPage(Context context) {
        try {
            Intent intent = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
        } catch (Throwable t) {
            try {
                Intent fallback = new Intent(Settings.ACTION_SETTINGS);
                fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                context.startActivity(fallback);
            } catch (Throwable ignored) {
                // 两个入口都打不开，只能算了
            }
        }
    }

    /**
     * 按当前机型打开厂商的自启动 / 后台管理页。
     *
     * <p>候选组件先 resolveActivity 再跳，装没装、改没改名都不会抛；
     * 全部失败时退到本应用详情页，至少让用户从「应用信息」继续找。</p>
     *
     * @return false 表示连应用详情页都打不开
     */
    public static boolean openAutoStart(Activity activity) {
        if (activity == null) {
            return false;
        }
        String brand = brandKey();
        String[][] candidates = autoStartCandidates(brand);
        for (int i = 0; i < candidates.length; i++) {
            try {
                Intent intent = new Intent();
                intent.setComponent(new ComponentName(candidates[i][0], candidates[i][1]));
                if (activity.getPackageManager().resolveActivity(intent, 0) != null) {
                    activity.startActivity(intent);
                    return true;
                }
            } catch (Throwable ignored) {
                // 这个机型没有这个组件，继续试下一个
            }
        }
        return openAppDetails(activity);
    }

    private static boolean openAppDetails(Context context) {
        try {
            Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + context.getPackageName()));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 机型短名，写进「在小米的『自启动』里…」这类文案 */
    public static String oemName() {
        String brand = brandKey();
        if (brand.contains("xiaomi") || brand.contains("redmi") || brand.contains("poco")) {
            return "小米";
        }
        if (brand.contains("honor") || brand.contains("hihonor")) {
            return "荣耀";
        }
        if (brand.contains("huawei")) {
            return "华为";
        }
        if (brand.contains("oppo") || brand.contains("oneplus") || brand.contains("realme")) {
            return "OPPO";
        }
        if (brand.contains("vivo") || brand.contains("iqoo")) {
            return "vivo";
        }
        String name = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.trim();
        return name.length() == 0 ? "手机" : name;
    }

    private static String brandKey() {
        return ((Build.MANUFACTURER == null ? "" : Build.MANUFACTURER) + " "
                + (Build.BRAND == null ? "" : Build.BRAND)).toLowerCase(Locale.ROOT);
    }

    /**
     * 各家的自启动管理组件。
     *
     * <p>这些 Activity 不是公开 API，版本之间会改名，所以一家给多个候选，
     * 顺序从最常见到旧版本；都不在就退回应用详情页。</p>
     */
    private static String[][] autoStartCandidates(String brand) {
        if (brand.contains("xiaomi") || brand.contains("redmi") || brand.contains("poco")) {
            return new String[][]{
                    {"com.miui.securitycenter",
                            "com.miui.permcenter.autostart.AutoStartManagementActivity"},
            };
        }
        if (brand.contains("huawei") || brand.contains("honor") || brand.contains("hihonor")) {
            return new String[][]{
                    {"com.hihonor.systemmanager",
                            "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"},
                    {"com.huawei.systemmanager",
                            "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"},
                    {"com.huawei.systemmanager",
                            "com.huawei.systemmanager.optimize.process.ProtectActivity"},
            };
        }
        if (brand.contains("oppo") || brand.contains("oneplus") || brand.contains("realme")) {
            return new String[][]{
                    {"com.coloros.safecenter",
                            "com.coloros.safecenter.permission.startup.StartupAppListActivity"},
                    {"com.oppo.safe",
                            "com.oppo.safe.permission.startup.StartupAppListActivity"},
                    {"com.coloros.safecenter",
                            "com.coloros.safecenter.startupapp.StartupAppListActivity"},
            };
        }
        if (brand.contains("vivo") || brand.contains("iqoo")) {
            return new String[][]{
                    {"com.vivo.permissionmanager",
                            "com.vivo.permissionmanager.activity.PurviewTabActivity"},
                    {"com.iqoo.secure",
                            "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"},
                    {"com.iqoo.secure",
                            "com.iqoo.secure.safeguard.PurviewTabActivity"},
            };
        }
        return new String[0][];
    }

    // ────────────────────────────── 公共小件 ──────────────────────────────

    private static void ensureChannel(Context context, String id, String name, int importance) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return;
        }
        try {
            NotificationManager nm =
                    (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) {
                return;
            }
            NotificationChannel channel = new NotificationChannel(id, name, importance);
            if (NotificationManager.IMPORTANCE_LOW == importance) {
                channel.setShowBadge(false);
            }
            nm.createNotificationChannel(channel);
        } catch (Throwable t) {
            android.util.Log.w(TAG, "keep-alive channel failed", t);
        }
    }

    private static int pendingFlags() {
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        return flags;
    }
}
