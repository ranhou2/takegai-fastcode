package com.takegai.fastcode.screen;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

import com.takegai.fastcode.MainActivity;
import com.takegai.fastcode.R;

/**
 * 快捷磁贴的透明中转页。
 *
 * <p>磁贴自己没法把通知栏收起来，直接读会把「互联网 / 飞行模式」那屏读进去。
 * 用 {@code startActivityAndCollapse} 拉起这个全透明页，系统会顺手收起通知栏；
 * 页面立刻 finish，等转场结束后再交给无障碍服务去读真正的屏幕。</p>
 */
public final class TileScanActivity extends Activity {

    /** 通知栏收起 + 转场动画收干净再读 */
    private static final long SETTLE_MS = 750L;

    public static Intent intent(Context context) {
        Intent intent = new Intent(context, TileScanActivity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        return intent;
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (ScreenHarvest.isServiceOn(this)) {
            // 点磁贴就是明确要读屏：App 里的开关顺带打开，否则无障碍服务虽然连着，
            // harvest 还是会被开关挡住，看起来像点了没反应
            if (!ScreenHarvest.isOn(this)) {
                ScreenHarvest.setOn(this, true);
                HarvestService.refresh(this);
            }
            Toast.makeText(this, R.string.tile_scanning, Toast.LENGTH_SHORT).show();
            finish();
            post(new Runnable() {
                @Override
                public void run() {
                    if (!HarvestService.harvestNow(getApplicationContext())) {
                        Toast.makeText(getApplicationContext(), R.string.tile_not_ready,
                                Toast.LENGTH_SHORT).show();
                    }
                }
            });
        } else {
            Toast.makeText(this, R.string.tile_need_setup, Toast.LENGTH_LONG).show();
            Intent open = new Intent(this, MainActivity.class);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
            startActivity(open);
            finish();
        }
    }

    private void post(Runnable action) {
        new Handler(Looper.getMainLooper()).postDelayed(action, SETTLE_MS);
    }
}
