package com.takegai.jump.taobao;

import android.app.Activity;
import android.os.Bundle;

/**
 * 无界面启动器。
 *
 * <p>主题固定为 {@code @android:style/Theme.NoDisplay}，所以这里刻意不调用
 * {@code setContentView}：窗口从一开始就不会被绘制，也不会有转场动画。
 * 进来就把深链交给淘宝，然后立刻把自己结束掉，桌面上看不到任何"进入应用"的过程。</p>
 *
 * <p>注意：NoDisplay 主题要求 Activity 在 onCreate 内 finish()，否则系统会抛
 * "did not call finish() prior to onResume() completing"。</p>
 */
public class DirectJumpActivity extends Activity {

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        DirectJumper.jump(this);

        finish();
        overridePendingTransition(0, 0);
    }
}
