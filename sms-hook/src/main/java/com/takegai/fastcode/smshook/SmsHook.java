package com.takegai.fastcode.smshook;

import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.XposedHelpers;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * 最小可用版短信桥。
 *
 * <p>只 hook 一个点：系统电话数据库进程里的 {@code SmsProvider.insert}。
 * 收到短信后短信 App 会把原文写进 {@code content://sms/inbox}，这里在写入完成后
 * 把 address / body 用显式广播发给主 App。相比 App 侧定时查库：
 * 不需要默认短信应用、不需要 READ_SMS、不需要前台服务，也不耗电。</p>
 *
 * <p>安全：广播用固定 token 校验（主 App 同样硬编码），只允许本模块触发；
 * 这是无签名权限下的最小可行做法。</p>
 */
public final class SmsHook implements IXposedHookLoadPackage {

    /** 只有专业版包名，标准版/精简版不接 */
    private static final String APP_PACKAGE = "com.takegai.fastcode";
    private static final String ACTION = "com.takegai.fastcode.SMS_BRIDGE";
    /** 与主 App SmsBridgeReceiver.TOKEN 保持一致 */
    private static final String TOKEN = "fc_bridge_7Qm4K2x9Pz";

    private static final String PROVIDER_PACKAGE = "com.android.providers.telephony";
    private static final String PROVIDER_CLASS = "com.android.providers.telephony.SmsProvider";

    @Override
    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lpparam) {
        if (lpparam == null || !PROVIDER_PACKAGE.equals(lpparam.packageName)) {
            return;
        }
        try {
            XposedHelpers.findAndHookMethod(PROVIDER_CLASS, lpparam.classLoader, "insert",
                    Uri.class, ContentValues.class, new XC_MethodHook() {
                        @Override
                        protected void afterHookedMethod(MethodHookParam param) {
                            try {
                                handleInsert(param);
                            } catch (Throwable t) {
                                XposedBridge.log(t);
                            }
                        }
                    });
            XposedBridge.log("短信桥已挂载: " + PROVIDER_PACKAGE);
        } catch (Throwable t) {
            // 不同 ROM 的 SmsProvider 类名可能不同，挂不上就只记日志，不打扰系统
            XposedBridge.log("短信桥挂载失败: " + t);
        }
    }

    private void handleInsert(XC_MethodHook.MethodHookParam param) {
        Uri uri = (Uri) param.args[0];
        ContentValues values = (ContentValues) param.args[1];
        if (uri == null || values == null) {
            return;
        }
        // 只接「收件箱」：部分 ROM 用 content://sms/inbox，部分用 content://sms + type=1
        Integer type = values.getAsInteger("type");
        boolean inbox = uri.toString().contains("inbox") || (type != null && type == 1);
        if (!inbox) {
            return;
        }
        String body = values.getAsString("body");
        if (body == null || body.trim().isEmpty()) {
            return;
        }
        String address = values.getAsString("address");
        Context context = (Context) XposedHelpers.callMethod(param.thisObject, "getContext");
        if (context == null) {
            return;
        }
        Intent intent = new Intent(ACTION);
        intent.setPackage(APP_PACKAGE);
        intent.addFlags(Intent.FLAG_RECEIVER_FOREGROUND);
        intent.putExtra("token", TOKEN);
        intent.putExtra("address", address == null ? "" : address);
        intent.putExtra("body", body);
        context.sendBroadcast(intent);
        XposedBridge.log("短信桥已转发: " + address);
    }
}
