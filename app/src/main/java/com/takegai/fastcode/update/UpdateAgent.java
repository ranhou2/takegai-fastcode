package com.takegai.fastcode.update;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Toast;

import com.takegai.fastcode.Dialogs;
import com.takegai.fastcode.R;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;

/**
 * 三档共用的版本推送：拉 version.json → 比较 versionCode → 下载 APK → 交给系统安装器。
 *
 * <p>只存在于 {@code src/shell}，所以只有专业版的 dex 里有这个类；
 * 标准版拿的是 {@code src/standard} 里的同名空壳，精简版根本不编译这个包。</p>
 *
 * <p>版本文件放在对象存储的固定直链上（见 {@link #META_URL}），
 * 格式：</p>
 * <pre>
 * {
 *   "versionCode": 360,
 *   "versionName": "3.6.0",
 *   "apkUrl": "https://github.com/owner/repo/releases/download/v3.6.0/takegai-pro-v3.6.0.apk",
 *   "sha256": "…",
 *   "changelog": ["读屏保活优化", "新增淘宝菜鸟驿站入口"],
 *   "force": false
 * }
 * </pre>
 *
 * <p>安装一律走系统安装器（PackageInstaller），不碰 Root、不弹「用哪个应用打开」；
 * 签名不一致、versionCode 不递增时系统自己会拒装，应用数据保留。</p>
 */
public final class UpdateAgent {

    /** 版本信息地址：发布前替换成你自己的 version.json 直链（例如 GitHub Releases / 对象存储） */
    private static final String META_URL = "https://example.com/takegai/version.json";

    private static final int CONNECT_TIMEOUT = 5000;
    private static final int READ_TIMEOUT = 8000;
    private static final String APK_NAME = "takegai-update.apk";
    /** 备用下载地址：版本文件里可用 "panUrl" 覆盖，请替换成你自己的下载页 */
    private static final String PAN_URL = "https://example.com/takegai/download";
    /** logcat 过滤：adb logcat -s FastCodeUpdate */
    private static final String TAG = "FastCodeUpdate";

    private static final String PREFS_NAME = "update_prefs";
    private static final String KEY_IGNORED_VERSION = "ignored_version_code";

    /** 同一时间只让一张更新卡存在，避免启动检查与手动检查撞车 */
    private static boolean dialogShowing = false;

    private UpdateAgent() {
    }

    /** 是否具备检查更新的能力（标准版的空壳返回 false） */
    public static boolean supported() {
        return true;
    }

    /**
     * 检查新版本。
     *
     * @param silent true = 冷启动静默检查（失败不提示、无新版不打扰）；false = 用户手动点
     */
    /** 正在检查：首页和设置页会各调一次，别开两个线程、发两次请求 */
    private static volatile boolean checking;

    public static void check(final Activity host, final boolean silent) {
        if (host == null) {
            return;
        }
        if (checking) {
            // 手动点仍给反馈，但不重复发请求
            if (!silent) {
                toast(host, R.string.update_checking);
            }
            return;
        }
        checking = true;
        // 手动点立刻给反馈：网络可能要等几秒，不能让按钮看起来没反应
        if (!silent) {
            toast(host, R.string.update_checking);
        }
        final Handler ui = new Handler(Looper.getMainLooper());
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                android.util.Log.i(TAG, "check start, silent=" + silent + ", url=" + META_URL);
                if (silent) {
                    // 冷启动时先让启动页落稳，避免更新卡和首页动画抢焦点
                    try {
                        Thread.sleep(1500);
                    } catch (InterruptedException ignored) {
                        return;
                    }
                }
                try {
                    final JSONObject meta = fetchJson(META_URL);
                    final int remote = meta.optInt("versionCode", 0);
                    final int current = currentVersionCode(host);
                    android.util.Log.i(TAG, "remote=" + remote + ", current=" + current);
                    if (remote <= current) {
                        if (!silent) {
                            final String name = meta.optString("versionName", "");
                            ui.post(new Runnable() {
                                @Override
                                public void run() {
                                    showResult(host, host.getString(
                                            R.string.update_latest_message, name));
                                }
                            });
                        }
                        return;
                    }
                    if (isIgnored(host, remote)) {
                        // 用户忽略过这个版本：静默时不打扰，手动点只回一句提示
                        if (!silent) {
                            final String name = meta.optString("versionName", "");
                            ui.post(new Runnable() {
                                @Override
                                public void run() {
                                    showResult(host, host.getString(
                                            R.string.update_ignored_message, name));
                                }
                            });
                        }
                        return;
                    }
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            if (!host.isFinishing()) {
                                showUpdateDialog(host, meta);
                            }
                        }
                    });
                } catch (final Throwable t) {
                    android.util.Log.w(TAG, "check failed: " + t.getClass().getSimpleName()
                            + " / " + t.getMessage(), t);
                    if (!silent) {
                        final String reason = t.getClass().getSimpleName()
                                + (t.getMessage() == null ? "" : " / " + t.getMessage());
                        ui.post(new Runnable() {
                            @Override
                            public void run() {
                                showResult(host, host.getString(
                                        R.string.update_failed_message, reason));
                            }
                        });
                    }
                }
                } finally {
                    checking = false;
                }
            }
        }, "update-check").start();
    }

    // ------------------------------------------------------------------ 弹窗

    private static void showUpdateDialog(final Activity host, JSONObject meta) {
        if (dialogShowing) {
            return;
        }
        dialogShowing = true;

        final String apkUrl = meta.optString("apkUrl", "");
        final String panUrl = meta.optString("panUrl", PAN_URL);
        final String sha256 = meta.optString("sha256", "");
        final boolean force = meta.optBoolean("force", false);
        String name = meta.optString("versionName", "");

        AlertDialog.Builder builder = new AlertDialog.Builder(host)
                .setTitle(host.getString(R.string.update_found_title, name))
                .setMessage(buildChangelog(meta, host))
                .setOnCancelListener(new DialogInterface.OnCancelListener() {
                    @Override
                    public void onCancel(DialogInterface dialog) {
                        dialogShowing = false;
                    }
                });

        if (panUrl.length() > 0) {
            // 配了网盘就只走网盘：GitHub 直链不出现在弹窗里
            builder.setPositiveButton(R.string.update_pan, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    dialogShowing = false;
                    openLink(host, panUrl);
                }
            });
        } else {
            builder.setPositiveButton(R.string.update_now, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    dialogShowing = false;
                    if (apkUrl.length() == 0) {
                        toast(host, R.string.update_download_failed);
                        return;
                    }
                    download(host, apkUrl, sha256);
                }
            });
        }
        if (!force) {
            builder.setNegativeButton(R.string.update_later, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    dialogShowing = false;
                    dialog.dismiss();
                }
            });
            builder.setNeutralButton(R.string.update_ignore, new DialogInterface.OnClickListener() {
                @Override
                public void onClick(DialogInterface dialog, int which) {
                    dialogShowing = false;
                    ignoreVersion(host, meta.optInt("versionCode", 0));
                }
            });
        }
        AlertDialog dialog = builder.create();
        dialog.setCancelable(!force);
        Dialogs.show(host, dialog);
    }

    /**
     * 手动检查的结果卡：已是最新 / 检查失败都走这里。
     * 必须从主线程调用——后台线程直接弹 Toast 会因为没有 Looper 而抛异常。
     */
    private static void showResult(Activity host, String message) {
        if (host == null || host.isFinishing()) {
            return;
        }
        AlertDialog dialog = new AlertDialog.Builder(host)
                .setTitle(R.string.update_check_title)
                .setMessage(message)
                .setPositiveButton(android.R.string.ok, null)
                .create();
        Dialogs.show(host, dialog);
    }

    private static void openLink(Activity host, String url) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            host.startActivity(intent);
        } catch (Throwable t) {
            android.util.Log.w(TAG, "open link failed: " + url, t);
        }
    }

    private static String buildChangelog(JSONObject meta, Context context) {
        JSONArray array = meta.optJSONArray("changelog");
        if (array == null || array.length() == 0) {
            return context.getString(R.string.update_no_changelog);
        }
        StringBuilder sb = new StringBuilder(context.getString(R.string.update_log_header));
        for (int i = 0; i < array.length(); i++) {
            String line = array.optString(i, "");
            if (line.length() == 0) {
                continue;
            }
            sb.append('\n').append("· ").append(line);
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ 下载

    private static void download(final Activity host, final String apkUrl, final String sha256) {
        final Handler ui = new Handler(Looper.getMainLooper());
        final AlertDialog progress = new AlertDialog.Builder(host)
                .setTitle(R.string.update_downloading_title)
                .setMessage(host.getString(R.string.update_downloading, 0))
                .setCancelable(false)
                .create();
        Dialogs.show(host, progress);

        new Thread(new Runnable() {
            @Override
            public void run() {
                File apk = new File(host.getCacheDir(), APK_NAME);
                android.util.Log.i(TAG, "download start " + apkUrl);
                try {
                    downloadTo(apkUrl, apk, new Progress() {
                        @Override
                        public void onProgress(final int percent) {
                            ui.post(new Runnable() {
                                @Override
                                public void run() {
                                    if (progress.isShowing()) {
                                        progress.setMessage(host.getString(
                                                R.string.update_downloading, percent));
                                    }
                                }
                            });
                        }
                    });
                    if (sha256.length() > 0 && !sha256.equalsIgnoreCase(sha256Of(apk))) {
                        throw new IllegalStateException("sha256 mismatch");
                    }
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            dismissQuietly(progress);
                            install(host, apk);
                        }
                    });
                } catch (final Throwable t) {
                    android.util.Log.w(TAG, "download failed: " + t.getClass().getSimpleName()
                            + " / " + t.getMessage(), t);
                    ui.post(new Runnable() {
                        @Override
                        public void run() {
                            dismissQuietly(progress);
                            toast(host, t instanceof IllegalStateException
                                    ? R.string.update_package_bad
                                    : R.string.update_download_failed);
                        }
                    });
                }
            }
        }, "update-download").start();
    }

    private static void downloadTo(String apkUrl, File target, Progress progress) throws Exception {
        HttpURLConnection conn = null;
        InputStream in = null;
        OutputStream out = null;
        try {
            conn = (HttpURLConnection) new URL(apkUrl).openConnection();
            conn.setConnectTimeout(CONNECT_TIMEOUT);
            conn.setReadTimeout(READ_TIMEOUT);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "TakegaiUpdater");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 400) {
                throw new IllegalStateException("http " + code);
            }
            long total = conn.getContentLength();
            in = conn.getInputStream();
            out = new FileOutputStream(target);
            byte[] buffer = new byte[16 * 1024];
            long done = 0;
            int lastPercent = -1;
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
                done += read;
                if (total > 0) {
                    int percent = (int) (done * 100 / total);
                    if (percent != lastPercent) {
                        lastPercent = percent;
                        progress.onProgress(percent);
                    }
                }
            }
            out.flush();
        } finally {
            closeQuietly(in);
            closeQuietly(out);
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    // ------------------------------------------------------------------ 安装

    private static void install(Activity host, File apk) {
        android.util.Log.i(TAG, "install begin, size=" + apk.length());
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                && !host.getPackageManager().canRequestPackageInstalls()) {
            android.util.Log.w(TAG, "no REQUEST_INSTALL_PACKAGES permission");
            try {
                Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + host.getPackageName()));
                host.startActivity(intent);
            } catch (Throwable ignored) {
                // 部分 ROM 没有这个页面，仍给出提示
            }
            toast(host, R.string.update_allow_install);
            return;
        }

        try {
            PackageInstaller installer = host.getPackageManager().getPackageInstaller();
            PackageInstaller.SessionParams params =
                    new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setAppPackageName(host.getPackageName());
            params.setSize(apk.length());
            int sessionId = installer.createSession(params);
            android.util.Log.i(TAG, "install session created " + sessionId);

            PackageInstaller.Session session = installer.openSession(sessionId);
            FileInputStream in = new FileInputStream(apk);
            OutputStream out = session.openWrite(APK_NAME, 0, apk.length());
            try {
                byte[] buffer = new byte[16 * 1024];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
                session.fsync(out);
            } finally {
                closeQuietly(in);
                closeQuietly(out);
            }

            Intent result = new Intent(host, UpdateInstallReceiver.class)
                    .setAction(UpdateInstallReceiver.ACTION_INSTALL_RESULT)
                    .putExtra(UpdateInstallReceiver.EXTRA_SESSION, sessionId);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 31) {
                flags |= PendingIntent.FLAG_MUTABLE;
            }
            PendingIntent pending = PendingIntent.getBroadcast(host, sessionId, result, flags);
            session.commit(pending.getIntentSender());
            session.close();
            android.util.Log.i(TAG, "install commit sent");

            toast(host, R.string.update_installing);
        } catch (Throwable t) {
            android.util.Log.w(TAG, "install failed: " + t.getClass().getSimpleName()
                    + " / " + t.getMessage(), t);
            toast(host, R.string.update_install_failed);
        }
    }

    // ------------------------------------------------------------------ 工具

    private static JSONObject fetchJson(String url) throws Exception {
        HttpURLConnection conn = null;
        InputStream in = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(CONNECT_TIMEOUT);
            conn.setReadTimeout(READ_TIMEOUT);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "TakegaiUpdater");
            int code = conn.getResponseCode();
            android.util.Log.i(TAG, "meta http " + code + ", final=" + conn.getURL());
            if (code < 200 || code >= 400) {
                throw new IllegalStateException("http " + code);
            }
            in = conn.getInputStream();
            StringBuilder sb = new StringBuilder();
            byte[] buffer = new byte[4096];
            int read;
            while ((read = in.read(buffer)) != -1) {
                sb.append(new String(buffer, 0, read, "UTF-8"));
                if (sb.length() > 64 * 1024) {
                    break;
                }
            }
            return new JSONObject(sb.toString());
        } finally {
            closeQuietly(in);
            if (conn != null) {
                conn.disconnect();
            }
        }
    }

    private static int currentVersionCode(Context context) {
        try {
            return context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0).versionCode;
        } catch (Throwable t) {
            return 0;
        }
    }

    /** 用户点过「忽略此版本」的 versionCode；换到更高版本后自动重新提示 */
    private static boolean isIgnored(Context context, int versionCode) {
        return prefs(context).getInt(KEY_IGNORED_VERSION, 0) == versionCode;
    }

    private static void ignoreVersion(Context context, int versionCode) {
        if (versionCode <= 0) {
            return;
        }
        prefs(context).edit().putInt(KEY_IGNORED_VERSION, versionCode).apply();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    private static String sha256Of(File file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        FileInputStream in = new FileInputStream(file);
        try {
            byte[] buffer = new byte[16 * 1024];
            int read;
            while ((read = in.read(buffer)) != -1) {
                digest.update(buffer, 0, read);
            }
        } finally {
            closeQuietly(in);
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : digest.digest()) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    private static void dismissQuietly(AlertDialog dialog) {
        try {
            if (dialog != null && dialog.isShowing()) {
                dialog.dismiss();
            }
        } catch (Throwable ignored) {
            // Activity 已经退出，不需要再关
        }
    }

    private static void toast(Activity host, int resId) {
        try {
            Toast.makeText(host.getApplicationContext(), resId, Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {
            // Toast 失败不影响主流程
        }
    }

    private static void closeQuietly(java.io.Closeable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (Throwable ignored) {
            // 关闭失败无所谓
        }
    }

    private interface Progress {
        void onProgress(int percent);
    }
}
