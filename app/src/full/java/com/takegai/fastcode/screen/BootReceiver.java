package com.takegai.fastcode.screen;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * 开机 / 装新版本之后把监听接回来。
 *
 * <p>没有它的时候：重启手机后服务不会自己起，要用户手动打开一次 App 才恢复，
 * 这中间的取件短信就全漏了。轮询服务是 START_STICKY，但那只管进程被系统杀掉，
 * 管不到重启。</p>
 *
 * <p>开机广播允许启动前台服务，所以这里直接 {@link SmsWatchService#sync(Context)}：
 * 实时模式已就绪 → 什么服务都不起；否则起轮询。</p>
 */
public final class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) {
            return;
        }
        String action = intent.getAction();
        boolean boot = Intent.ACTION_BOOT_COMPLETED.equals(action)
                || "android.intent.action.QUICKBOOT_POWERON".equals(action)
                || "android.intent.action.MY_PACKAGE_REPLACED".equals(action);
        if (!boot) {
            return;
        }
        Context app = context.getApplicationContext();
        // 读屏：重启后有的 ROM 会把无障碍授权清掉，检查一次；顺手把自检闹钟排上。
        // Android 不允许应用自行开启无障碍，丢了只能发通知请用户点一下。
        try {
            if (com.takegai.fastcode.FlavorConfig.hasScreenCapture()) {
                ScreenKeepAlive.scheduleCheck(app);
                ScreenKeepAlive.runCheck(app, true);
            }
        } catch (Throwable t) {
            android.util.Log.w("FastCodeScreen", "boot screen keepalive failed", t);
        }
        // 精简版 / 标准版没有短信功能，开机不需要恢复任何监听
        if (!com.takegai.fastcode.FlavorConfig.hasSms()) {
            return;
        }
        // 先补一次短信授权（开机后 su 通常已经可用），再决定走实时还是轮询
        SmsReceiver.ensurePermissionAsync(app);
        SmsWatchService.sync(app);
    }
}
