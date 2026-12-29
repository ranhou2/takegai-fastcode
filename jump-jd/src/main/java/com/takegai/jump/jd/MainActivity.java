package com.takegai.jump.jd;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

/**
 * 唯一的界面：说明 + 授权入口 + 一个跳转按钮。
 *
 * <p>全应用就这一屏，没有启动页、没有广告、不联网、不保存任何数据。</p>
 */
public class MainActivity extends Activity {

    private static final String PKG_JD = "com.jingdong.app.mall";

    private TextView status;
    private TextView logView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        status = (TextView) findViewById(R.id.tv_status);
        logView = (TextView) findViewById(R.id.tv_log);

        findViewById(R.id.btn_accessibility).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
                } catch (RuntimeException e) {
                    Toast.makeText(MainActivity.this, R.string.tip_open_by_hand, Toast.LENGTH_LONG).show();
                }
            }
        });

        Button jump = (Button) findViewById(R.id.btn_jump);
        jump.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startJump();
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
    }

    private void refreshStatus() {
        boolean on = isServiceOn();
        status.setText(on ? R.string.status_on : R.string.status_off);
        if (logView != null) {
            logView.setText(NavLog.dump());
        }
    }

    private void startJump() {
        if (!isServiceOn()) {
            Toast.makeText(this, R.string.tip_need_service, Toast.LENGTH_LONG).show();
            try {
                startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
            } catch (RuntimeException ignored) {
                // 个别 ROM 没有这个入口，提示已经给过了
            }
            return;
        }
        if (!isInstalled()) {
            Toast.makeText(this, R.string.tip_no_jd, Toast.LENGTH_LONG).show();
            return;
        }
        Intent launch = getPackageManager().getLaunchIntentForPackage(PKG_JD);
        if (launch == null) {
            Toast.makeText(this, R.string.tip_no_jd, Toast.LENGTH_LONG).show();
            return;
        }
        // 先开会话，再启动京东：服务收到第一帧窗口事件时才有事可做
        NavLog.clear();
        NavSession.start();
        NavLog.add("session start");
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        startActivity(launch);
        Toast.makeText(this, R.string.tip_running, Toast.LENGTH_SHORT).show();
    }

    private boolean isInstalled() {
        try {
            getPackageManager().getPackageInfo(PKG_JD, 0);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** 读系统设置判断本应用的无障碍服务有没有被启用（不需要权限） */
    private boolean isServiceOn() {
        String enabled = Settings.Secure.getString(
                getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (TextUtils.isEmpty(enabled)) {
            return false;
        }
        String full = getPackageName() + "/" + JdCodeService.class.getName();
        String shortName = getPackageName() + "/.JdCodeService";
        return enabled.contains(full) || enabled.contains(shortName);
    }
}
