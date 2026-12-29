package com.takegai.fastcode.update;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.widget.Toast;

import com.takegai.fastcode.R;

/**
 * 系统安装器回调：确认页状态回到这里。
 *
 * <p>PackageInstaller 的 commit 不会马上装完：Android 8+ 会先回调
 * {@code STATUS_PENDING_USER_ACTION}，把确认页的 Intent 交还给应用自己拉起；
 * 装完 / 失败再回调一次结果。这里只做三件事：拉起确认页、提示成功、提示失败。</p>
 */
public class UpdateInstallReceiver extends BroadcastReceiver {

    public static final String ACTION_INSTALL_RESULT =
            "com.takegai.fastcode.update.INSTALL_RESULT";

    public static final String EXTRA_SESSION = "session_id";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) {
            return;
        }
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS,
                PackageInstaller.STATUS_FAILURE);

        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirm != null) {
                try {
                    confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    context.startActivity(confirm);
                } catch (Throwable ignored) {
                    // 拉不起确认页时保持静默，下一轮检查还能再试
                }
            }
            return;
        }

        if (status == PackageInstaller.STATUS_SUCCESS) {
            toast(context, R.string.update_installed);
            return;
        }

        String message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        toast(context, message != null && message.length() > 0
                ? message
                : context.getString(R.string.update_install_failed));
    }

    private static void toast(Context context, int resId) {
        try {
            Toast.makeText(context.getApplicationContext(), resId, Toast.LENGTH_SHORT).show();
        } catch (Throwable ignored) {
            // Toast 失败不影响安装结果
        }
    }

    private static void toast(Context context, String text) {
        try {
            Toast.makeText(context.getApplicationContext(), text, Toast.LENGTH_LONG).show();
        } catch (Throwable ignored) {
            // Toast 失败不影响安装结果
        }
    }
}
