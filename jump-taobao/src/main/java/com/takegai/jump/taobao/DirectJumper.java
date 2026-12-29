package com.takegai.jump.taobao;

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
 * 淘宝「取件身份码」深链跳转。
 *
 * <p>流程（任何一步成功就不再往下走）：</p>
 * <ol>
 *   <li>淘宝装了 → 依次尝试下面的深链，某个版本接不住会自然落到下一条；</li>
 *   <li>深链全不认 → 打开淘宝首页，提示用户从首页进身份码；</li>
 *   <li>淘宝没装 → 用浏览器打开官方网页版身份码页。</li>
 * </ol>
 *
 * <p>所有 startActivity 都吞掉异常，调用方不需要 try/catch；
 * 因为这个应用没有界面，失败时只用 Toast 反馈，绝不停留。</p>
 */
public final class DirectJumper {

    private static final String TAG = "PickupDirect";

    private static final String PKG_TAOBAO = "com.taobao.taobao";

    /**
     * taobao:// 与 tbopen:// 两套入口，淘宝对不同版本支持的不一样，两个都试。
     * h5Url 指向官方「取件身份码」H5（authCode.html）；
     * 后两条是 2025 版 last-mile 身份码页，旧版本接不住会跳过。
     */
    private static final String[] TAOBAO_URIS = {
            "taobao://m.taobao.com/tbopen/index.html?h5Url=https%3A%2F%2Fmarket.m.taobao.com%2Fapp%2Fcn-yz%2Fmulti-activity%2FauthCode.html",
            "tbopen://m.taobao.com/tbopen/index.html?h5Url=https%3A%2F%2Fmarket.m.taobao.com%2Fapp%2Fcn-yz%2Fmulti-activity%2FauthCode.html",
            "taobao://m.taobao.com/tbopen/index.html?h5Url=https%3A%2F%2Fpages-fast.m.taobao.com%2Fwow%2Fz%2Funiapp%2F1011717%2Flast-mile-fe%2Fend-collect-platform%2Fidentity-code",
            "tbopen://m.taobao.com/tbopen/index.html?h5Url=https%3A%2F%2Fpages-fast.m.taobao.com%2Fwow%2Fz%2Funiapp%2F1011717%2Flast-mile-fe%2Fend-collect-platform%2Fidentity-code"
    };

    /** 官方网页版身份码页：淘宝没装、或者所有深链都失效时的最后兜底 */
    private static final String WEB_TAOBAO =
            "https://market.m.taobao.com/app/cn-yz/multi-activity/authCode.html";

    private DirectJumper() {
    }

    /** 对外唯一入口：跳过去，跳不动就兜底，永远不抛异常 */
    public static void jump(Context context) {
        if (context == null) {
            return;
        }

        if (isInstalled(context, PKG_TAOBAO)) {
            for (String uri : TAOBAO_URIS) {
                if (tryOpen(context, uri, PKG_TAOBAO)) {
                    return;
                }
            }
            // 深链一个都没被接住：至少把淘宝打开，并告诉用户点哪里
            if (openInstalledApp(context, PKG_TAOBAO)) {
                toast(context, R.string.guide_open_in_app);
                return;
            }
        }

        // 没装淘宝，或者连启动都不行：用浏览器打开官方网页版
        if (tryOpen(context, WEB_TAOBAO, null)) {
            toast(context, R.string.guide_web_fallback);
            return;
        }

        toast(context, R.string.toast_fail);
    }

    // ---------------------------------------------------------------- 内部实现

    /** App 是否安装 */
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
     * A. 隐式 Intent + 包名锁定（最标准，浏览器抢不走）；
     * B. 隐式 Intent 不锁包名（个别 ROM 包可见性限制会让 A 解析不到）；
     * C. 把 resolveActivity 结果显式化成 ComponentName 再发。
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

    /** 只加 NEW_TASK + SINGLE_TOP：让目标 App 在自己的任务里开深链页，不做清栈 */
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

    /** 真正发出去，失败一律返回 false */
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

    /** 打开 App 主界面 */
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

    /** 这个 Activity 马上就要 finish，用 ApplicationContext 发 Toast 更安全 */
    private static void toast(Context context, int resId) {
        try {
            Toast.makeText(context.getApplicationContext(), resId, Toast.LENGTH_SHORT).show();
        } catch (RuntimeException ignored) {
            // Toast 失败不影响主流程
        }
    }
}
