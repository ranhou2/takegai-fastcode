package com.takegai.fastcode;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;

/**
 * 桌面小组件的跳转跳板。
 *
 * 为什么需要它：
 *   Android 10+ 对「后台启动 Activity」有限制，广播接收器里直接 startActivity 可能被系统拦掉。
 *   小组件点击时，PendingIntent 由桌面（前台可见）发出，用一个透明 Activity 承接是系统允许的路径，
 *   因此这里不显示任何界面，跳完立刻 finish，用户感知就是"点一下直接到了目标 App"。
 */
public class QuickJumpActivity extends Activity {

    /** 跳转动作，供 ParcelWidgetProvider 拼 PendingIntent */
    public static final String ACTION_JUMP = "com.takegai.fastcode.action.JUMP";

    /** 入口 key：taobao / pinduoduo / jd / douyin */
    public static final String EXTRA_ENTRY = "entry";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Intent intent = getIntent();
        String key = intent == null ? null : intent.getStringExtra(EXTRA_ENTRY);
        JumpManager.Entry entry = JumpManager.fromKey(key);
        if (entry != null) {
            JumpManager.jump(this, entry);
        }
        // 透明落地页：不 retain 任何界面，立即结束
        finish();
        overridePendingTransition(0, 0);
    }
}
