package com.takegai.fastcode;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/**
 * 纯转交：系统要一个 Activity 才能打开「设置」，而真正的设置界面是首页上的一层 View
 * （{@link SettingsPanel}）。
 *
 * <p>谁需要它：无障碍服务在系统设置里的那个「设置」入口（{@code android:settingsActivity}），
 * 系统是用 startActivity 打开的，必须是可导出的 Activity。</p>
 *
 * <p>它自己不画任何东西（{@code windowNoDisplay}），把首页叫起来、让它把设置层推上来，
 * 然后立刻 finish。这样从系统设置点进来看到的也是同一层，不会出现第二套设置页。</p>
 */
public class SettingsActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setTheme(ThemeManager.isDark(this) ? R.style.AppTheme_Dark_Shell : R.style.AppTheme_Light_Shell);
        super.onCreate(savedInstanceState);
        int page = getIntent() != null ? getIntent().getIntExtra("page", 0) : 0;
        Intent home = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("open_settings", true)
                .putExtra("page", page);
        startActivity(home);
        finish();
    }
}
