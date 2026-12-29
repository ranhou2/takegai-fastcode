package com.takegai.fastcode;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * LSPosed 短信桥的入口：模块在系统电话数据库进程里截到新短信后，
 * 用带 token 的显式广播发到这里。
 *
 * <p>为什么是导出广播：模块代码跑在 {@code com.android.providers.telephony}
 * 进程里，UID 不是模块自己的，没法使用签名权限；用固定 token 做最小校验。
 * 没有短信功能的精简版直接忽略。</p>
 *
 * <p>token 必须与 sms-hook 模块里的 TOKEN 保持一致。</p>
 */
public final class SmsBridgeReceiver extends BroadcastReceiver {

    private static final String ACTION = "com.takegai.fastcode.SMS_BRIDGE";
    /** 与 sms-hook/SmsHook.java 的 TOKEN 一致 */
    public static final String TOKEN = "fc_bridge_7Qm4K2x9Pz";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION.equals(intent.getAction())) {
            return;
        }
        if (!TOKEN.equals(intent.getStringExtra("token"))) {
            return;
        }
        if (!FlavorConfig.hasSms()) {
            return;
        }
        String body = intent.getStringExtra("body");
        String address = intent.getStringExtra("address");
        if (body == null || body.trim().isEmpty()) {
            return;
        }
        try {
            // 全量档的实现只在 standard / pro 的源码集里，这里用反射避免精简版编译不到
            Class<?> bridge = Class.forName("com.takegai.fastcode.screen.SmsBridge");
            bridge.getMethod("deliver", Context.class, String.class, String.class)
                    .invoke(null, context.getApplicationContext(), body, address);
        } catch (Throwable t) {
            android.util.Log.w("FastCodeScreen", "sms bridge deliver failed", t);
        }
    }
}
