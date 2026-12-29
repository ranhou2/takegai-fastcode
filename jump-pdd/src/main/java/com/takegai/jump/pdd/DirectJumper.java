package com.takegai.jump.pdd;

import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.text.TextUtils;
import android.util.Log;
import android.widget.Toast;

/**
 * 拼多多「取件身份码」深链跳转。
 *
 * <p>流程（任何一步成功就不再往下走）：</p>
 * <ol>
 *   <li>拼多多装了 → 依次尝试下面的深链（mdkd/package 是包裹页，tab=ID_CODE 直接落在身份码）；</li>
 *   <li>深链全不认 → 打开拼多多首页，提示用户自己进身份码；</li>
 *   <li>拼多多没装 → 用浏览器打开官方网页版。</li>
 * </ol>
 *
 * <p>应用没有界面，失败只用 Toast 反馈，绝不停留。</p>
 */
public final class DirectJumper {

    private static final String TAG = "PickupDirect";

    private static final String PKG_PINDUODUO = "com.xunmeng.pinduoduo";

    /**
     * 三条写法按"尽量直达身份码"排序：
     * 第一条带完整参数（部分版本要求 refer_page_* 才认），
     * 第二条只留 tab=ID_CODE，第三条只到包裹页。
     */
    private static final String[] PINDUODUO_URIS = {
            "pinduoduo://com.xunmeng.pinduoduo/mdkd/package?tab=ID_CODE&entry_source=11&refer_page_name=login&refer_page_sn=10169",
            "pinduoduo://com.xunmeng.pinduoduo/mdkd/package?tab=ID_CODE&entry_source=11",
            "pinduoduo://com.xunmeng.pinduoduo/mdkd/package"
    };

    /** 官方网页版：拼多多没装、或深链全部失效时的兜底 */
    private static final String WEB_PINDUODUO =
            "https://m.pinduoduo.net/mdkd/package?entry_source=18&extra_params=from_wx_jump%3D1&p_channel=0";

    private DirectJumper() {
    }

    /** 对外唯一入口：跳过去，跳不动就兜底，永远不抛异常 */
    public static void jump(Context context) {
        if (context == null) {
            return;
        }

        if (isInstalled(context, PKG_PINDUODUO)) {
            for (String uri : PINDUODUO_URIS) {
                if (tryOpen(context, uri, PKG_PINDUODUO)) {
                    return;
                }
            }
            if (openInstalledApp(context, PKG_PINDUODUO)) {
                toast(context, R.string.guide_open_in_app);
                return;
            }
        }

        if (tryOpen(context, WEB_PINDUODUO, null)) {
            toast(context, R.string.guide_web_fallback);
            return;
        }

        toast(context, R.string.toast_fail);
    }

    // ---------------------------------------------------------------- 内部实现

    private static boolean isInstalled(Context context, String pkg) {
        if (TextUtils.isEmpty(pkg)) {
            return false;
        }
        try {
            PackageManager pm = context.getPackageManager();
            return pm.getLaunchIntentForPackage(pkg) != null
                    || pm.getPackageInfo(pkg, 0) != null;
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 发一条深链，依次尝试三种发法，任意一种成功即返回 true：
     * A. 隐式 Intent + 包名锁定；B. 不锁包名；C. 显式化成 ComponentName 再发。
     */
    private static boolean tryOpen(Context context, String uri, String pkg) {
        if (TextUtils.isEmpty(uri)) {
            return false;
        }
        Uri data = Uri.parse(uri);

        if (start(context, buildIntent(data, pkg))) {
            return true;
        }
        if (pkg != null && start(context, buildIntent(data, null))) {
            return true;
        }
        if (pkg != null) {
            Intent probe = buildIntent(data, pkg);
            ComponentName target = resolve(context, probe);
            if (target != null) {
                Intent explicit = new Intent(probe);
                explicit.setComponent(target);
                if (start(context, explicit)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static Intent buildIntent(Uri data, String pkg) {
        Intent intent = new Intent(Intent.ACTION_VIEW, data);
        if (pkg != null) {
            intent.setPackage(pkg);
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return intent;
    }

    private static ComponentName resolve(Context context, Intent intent) {
        try {
            return intent.resolveActivity(context.getPackageManager());
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static boolean start(Context context, Intent intent) {
        try {
            context.startActivity(intent);
            Log.i(TAG, "started " + intent.getDataString());
            return true;
        } catch (ActivityNotFoundException e) {
            Log.i(TAG, "not found: " + intent.getDataString());
        } catch (SecurityException e) {
            Log.i(TAG, "security: " + intent.getDataString());
        } catch (IllegalArgumentException e) {
            Log.i(TAG, "illegal: " + intent.getDataString());
        } catch (RuntimeException e) {
            Log.i(TAG, "failed: " + intent.getDataString());
        }
        return false;
    }

    private static boolean openInstalledApp(Context context, String pkg) {
        try {
            Intent intent = context.getPackageManager().getLaunchIntentForPackage(pkg);
            if (intent == null) {
                return false;
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            context.startActivity(intent);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static void toast(Context context, int resId) {
        try {
            Toast.makeText(context.getApplicationContext(), resId, Toast.LENGTH_SHORT).show();
        } catch (RuntimeException ignored) {
            // Toast 失败不影响主流程
        }
    }
}
