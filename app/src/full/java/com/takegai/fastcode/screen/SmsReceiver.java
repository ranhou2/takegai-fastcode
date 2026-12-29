package com.takegai.fastcode.screen;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.provider.Telephony;
import android.telephony.SmsMessage;

import com.takegai.fastcode.MainActivity;
import com.takegai.fastcode.ThemeManager;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;

/**
 * 短信实时接收：系统把 {@code SMS_RECEIVED} 直接送到这里，来一条处理一条。
 *
 * <p>和 {@link SmsWatchService} 的关系：这是首选通道，轮询是兜底。短信权限拿得到就走这条，
 * 拿不到就退回定时查收件箱。两条路都汇到 {@link AutoCapture#feed(Context, String, String)}，
 * 所以即使同时活着也只会入库一次（{@code CodeStore} 按码去重），顶多第二次的 added 是空的、
 * 不会再弹一遍提示。</p>
 *
 * <p>权限怎么来：先看系统给没给；没给就借 root / Shizuku 跑一次
 * {@code pm grant ... RECEIVE_SMS}，不弹系统授权框。两条 shell 都借不到时保持关闭状态，
 * 由调用方回落到轮询，不会出现「开关开着却什么都不抓」。</p>
 */
public final class SmsReceiver extends BroadcastReceiver {

    private static final String PERM = "android.permission.RECEIVE_SMS";

    /** 一次进程只尝试授权一次：失败也不反复 fork su */
    private static volatile boolean grantTried;
    private static volatile boolean granting;

    /** 有没有短信权限（用 PackageManager 查，API 21 也能用） */
    public static boolean hasPermission(Context context) {
        try {
            return context.getPackageManager().checkPermission(PERM, context.getPackageName())
                    == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * 借 shell 身份把短信权限开出来，成功后顺手把定时轮询停掉。
     *
     * <p>失败不重试：{@code grantTried} 挡住后续调用，避免每次 onResume 都 fork 一次 su。</p>
     */
    /** 用户在设置里主动开启时调用：允许再试一次授权（冷启动那次失败不该锁死整个进程） */
    public static void resetGrantTried() {
        grantTried = false;
    }

    public static void ensurePermissionAsync(final Context context) {
        ensurePermissionAsync(context, null);
    }

    public static void ensurePermissionAsync(final Context context, final Runnable onDone) {
        // 只有专业版有短信功能：别的档位连 RECEIVE_SMS 都不该去要
        if (!com.takegai.fastcode.FlavorConfig.hasSms()) {
            if (onDone != null) {
                onDone.run();
            }
            return;
        }
        final Context app = context.getApplicationContext();
        if (!ThemeManager.isSmsRealtime(app) || hasPermission(app)) {
            if (hasPermission(app)) {
                // 权限本来就通：顺手把可能还在跑的轮询停掉，别让两条路同时活着
                SmsWatchService.sync(app);
            }
            if (onDone != null) {
                onDone.run();
            }
            return;
        }
        if (grantTried || granting) {
            if (onDone != null) {
                onDone.run();
            }
            return;
        }
        granting = true;
        final String cmd = "pm grant " + app.getPackageName() + " " + PERM;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    int code = CaptureMode.RootShell.exec(cmd);
                    if (code != 0 || !hasPermission(app)) {
                        // root 不可用时再借 Shizuku；两条都不行就安静放弃
                        ShizukuShell.exec(cmd);
                    }
                } catch (Throwable t) {
                    android.util.Log.w("FastCodeScreen", "sms grant failed", t);
                } finally {
                    granting = false;
                    grantTried = true;
                }
                boolean ok = hasPermission(app);
                android.util.Log.i("FastCodeScreen", "sms realtime grant=" + ok);
                if (ok) {
                    // 实时通道通了：前台服务连同常驻通知一起撤掉
                    SmsWatchService.sync(app);
                }
                if (onDone != null) {
                    final Runnable cb = onDone;
                    new android.os.Handler(app.getMainLooper()).post(cb);
                }
            }
        }, "sms-grant").start();
    }

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) {
            return;
        }
        if (!Telephony.Sms.Intents.SMS_RECEIVED_ACTION.equals(intent.getAction())) {
            return;
        }
        final Context app = context.getApplicationContext();
        // 档位闸门要放在最前面：精简版/标准版连广播都不处理，
        // 否则旧偏好里的「实时接收」还开着，装上就悄悄抓码，与档位定义不符
        if (!com.takegai.fastcode.FlavorConfig.hasSms()) {
            return;
        }
        if (!ThemeManager.isSmsRealtime(app) || !hasPermission(app)) {
            return;
        }
        android.util.Log.i("FastCodeScreen", "sms realtime hit");
        try {
            SmsMessage[] parts = Telephony.Sms.Intents.getMessagesFromIntent(intent);
            if (parts == null || parts.length == 0) {
                return;
            }
            // 长短信会被拆成多段，每段正文完整：按正文去重，同时留住发件人
            LinkedHashMap<String, String> bodies = new LinkedHashMap<String, String>();
            for (SmsMessage part : parts) {
                if (part == null) {
                    continue;
                }
                String body = part.getDisplayMessageBody();
                if (body == null || body.length() == 0) {
                    body = part.getMessageBody();
                }
                if (body != null && body.trim().length() > 0 && !bodies.containsKey(body)) {
                    bodies.put(body, part.getDisplayOriginatingAddress());
                }
            }
            final List<String> fresh = new ArrayList<String>();
            for (Map.Entry<String, String> entry : bodies.entrySet()) {
                // 10086 / 10010 这类官方短号的「编号」不是取件码
                if (com.takegai.fastcode.code.CodeExtractor.isCarrierSender(entry.getValue())) {
                    continue;
                }
                ScreenHarvest.Result r = AutoCapture.feed(app, entry.getKey(), "sms",
                        entry.getValue());
                if (r != null && r.added != null) {
                    for (String code : r.added) {
                        if (!fresh.contains(code)) {
                            fresh.add(code);
                        }
                    }
                }
            }
            if (fresh.isEmpty()) {
                return;
            }
            android.util.Log.i("FastCodeScreen",
                    "sms realtime parts=" + parts.length + " new=" + fresh.size());
            NewCodeAlert.show(app, fresh);
            final MainActivity home = MainActivity.alive;
            if (home != null) {
                home.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        home.refreshCodesNow();
                    }
                });
            }
        } catch (Throwable t) {
            android.util.Log.w("FastCodeScreen", "sms realtime parse failed", t);
        }
    }
}
