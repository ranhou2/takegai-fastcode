package com.takegai.fastcode.screen;

import android.content.Context;
import android.util.Log;

import com.takegai.fastcode.MainActivity;

/**
 * LSPosed 短信桥的落库实现（只存在于 standard / pro）。
 *
 * <p>和实时广播、轮询共用 {@link AutoCapture#feed(Context, String, String)}，
 * 重复的码由 CodeStore 去重，所以三条通道同时活着也只入库一次。</p>
 */
public final class SmsBridge {

    private static final String TAG = "FastCodeScreen";

    private SmsBridge() {
    }

    public static void deliver(Context context, String body, String address) {
        if (context == null || body == null || body.trim().isEmpty()) {
            return;
        }
        try {
            // tag 用 "sms"：和实时/轮询同一条落库路径——来源显示「短信」，
            // 同时沿用运营商官方号码的过滤规则
            ScreenHarvest.Result result = AutoCapture.feed(context, body, "sms", address);
            if (result == null || result.added == null || result.added.isEmpty()) {
                return;
            }
            Log.i(TAG, "sms bridge new=" + result.added.size());
            NewCodeAlert.show(context, result.added);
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
            Log.w(TAG, "sms bridge failed", t);
        }
    }
}
