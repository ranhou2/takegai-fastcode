package com.takegai.fastcode.screen;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * 定时自检的接收器。
 *
 * <p>必须是清单里静态注册的：进程被系统清掉之后，AlarmManager 的广播仍要能
 * 把进程拉起来做一次「无障碍授权还在不在」的检查，否则服务被关掉时用户
 * 永远收不到提醒。</p>
 *
 * <p>只做检查，不改任何设置、不尝试自行开启无障碍。</p>
 */
public final class KeepAliveReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        try {
            if (intent == null
                    || !ScreenKeepAlive.ACTION_CHECK.equals(intent.getAction())) {
                return;
            }
            ScreenKeepAlive.runCheck(context.getApplicationContext(), false);
        } catch (Throwable t) {
            // 自检失败不能反过来把进程搞崩
            android.util.Log.w("FastCodeScreen", "keep-alive receiver failed", t);
        }
    }
}
