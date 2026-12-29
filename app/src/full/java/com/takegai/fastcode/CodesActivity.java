package com.takegai.fastcode;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;

/**
 * 纯转交：系统分享面板要一个 Activity 才能接收「分享到取件快码」，而真正的取件码界面
 * 是首页上的一层 View（{@link CodesPanel}）。
 *
 * <p>它们曾经是两回事：CodesActivity 是个独立的全屏窗口，进去时首页被 onStop、Surface
 * 被回收，返回时重建整屏的那一下正好压在退场动画上（和设置页 2.6.5 修掉的是同一个毛病）。
 * 现在系统分享仍然落在这个可导出的 Activity 上，它自己不画任何东西
 * （{@code windowNoDisplay}），把原文交给首页推上取件码层，然后立刻 finish。</p>
 */
public class CodesActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setTheme(ThemeManager.isDark(this) ? R.style.AppTheme_Dark_Shell : R.style.AppTheme_Light_Shell);
        super.onCreate(savedInstanceState);
        Intent intent = getIntent();
        String shared = intent != null && Intent.ACTION_SEND.equals(intent.getAction())
                ? intent.getStringExtra(Intent.EXTRA_TEXT) : null;
        Intent home = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra("open_codes", true);
        if (!TextUtils.isEmpty(shared)) {
            home.putExtra("shared_text", shared);
        }
        startActivity(home);
        finish();
    }
}
