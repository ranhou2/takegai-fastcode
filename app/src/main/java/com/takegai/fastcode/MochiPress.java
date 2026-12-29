package com.takegai.fastcode;

import android.view.Choreographer;
import android.view.MotionEvent;
import android.view.View;

import java.util.WeakHashMap;

/**
 * 按钮按压反馈：把 mochi-compose 的 MochiButton 交互用原生 View 复刻。
 *
 * <p>三件事，全部只作用于 {@link View} 的绘制 / 变换层，不改布局、不消耗事件：</p>
 * <ol>
 *   <li><b>按压缩放</b>：按下放大到 1.08×（宽按钮按每边 6dp 封顶），松手带一点回弹；</li>
 *   <li><b>跟手形变</b>：朝手指方向位移最多 4dp，并按位移量沿该轴略微拉长；</li>
 *   <li><b>触点高光</b>：从手指处亮起一片柔光，光心带阻尼地追过去，松手淡出。</li>
 * </ol>
 *
 * <p>所有数值都来自 {@link Tokens.MochiPress}（真值在 tools/m3_tokens.json 的 mochiPress），
 * 与 mochi-compose 0.3.0 的 MochiButtonDefaults / MochiGlowDefaults 同源。弹簧与光斑在
 * {@link MochiSpring} / {@link MochiGlow} 里，滑块与开关共用同一份实现。</p>
 *
 * <p><b>为什么返回 false</b>：{@code onTouch} 只观察事件，不改变消费方。原有的 setOnClickListener、
 * 长按、拖拽（取件码行、排序行）照旧工作。取消判定也沿用 Android 自己的规则——按到按钮外松手
 * 系统本就不发 click；这里的 cancelSlop 只用来提前收回形变与高光。</p>
 */
public final class MochiPress {

    private static final WeakHashMap<View, State> STATES = new WeakHashMap<View, State>();

    /**
     * 自己带触摸逻辑的控件在这里登记自己的监听器。
     *
     * <p>为什么不用反射读 {@code mOnTouchListener}：Android 17 上这个隐藏字段已经读不到，
     * {@code setAccessible} 直接抛。早期版本靠反射把「原有监听器」串进来，读失败时就会装一个
     * 不转发事件的包装器，把拖拽监听器整个顶掉——表现是长按能震动、格子却拖不动。
     * 现在改成显式登记：谁自己吃触摸，谁在装监听器时顺手 {@link #claim} 一下。</p>
     */
    private static final WeakHashMap<View, View.OnTouchListener> OWNERS =
            new WeakHashMap<View, View.OnTouchListener>();

    /**
     * 给一个可点控件挂上按压反馈。重复调用是幂等的。
     *
     * <p>有些行（取件码、排序、入口图标）自己带 OnTouchListener 做拖拽——这里把它们串起来，
     * 原来的监听器照常先收到事件，返回值也照常透传，反馈只是「旁听」。</p>
     */
    public static void attach(View view) {
        if (view == null || STATES.containsKey(view)) {
            return;
        }
        // mochi v0.3.0 的 LocalMochiReduceMotion：系统开了「减少动画」就别再放大跟手，
        // 按钮保持原生点击反馈（UiMotion 里的动画开关也是同一处系统设置）
        if (!UiMotion.enabled(view.getContext())) {
            return;
        }
        State state = new State(view);
        STATES.put(view, state);
        installWrapper(view, state, existingTouchListener(view));
    }

    /**
     * 自带触摸逻辑的控件（取件码行、排序行、我的入口）用它把监听器交给 MochiPress 串接。
     *
     * <p>调用顺序无所谓：先 attach 后 claim 也能纠正过来，因为这里会重新包一层。</p>
     */
    public static void claim(View view, View.OnTouchListener owner) {
        if (view == null || owner == null) {
            return;
        }
        OWNERS.put(view, owner);
        State state = STATES.get(view);
        if (state == null) {
            state = new State(view);
            STATES.put(view, state);
        }
        installWrapper(view, state, owner);
    }

    /**
     * 控件转交给拖拽：立刻收回按压缩放与光斑，并且不再写 translation/scale。
     *
     * <p>按压反馈是靠每帧 setScaleX / setTranslationX 做出来的，拖拽也用同一对属性。
     * 不让出的话，帧回调（在绘制前）会一直把拖拽刚写进去的位移盖掉——格子会被"吸"
     * 在原地不动，只有槽位在换，看着就是长按拖不动。</p>
     */
    public static void suspend(View view) {
        if (view == null) {
            return;
        }
        State state = STATES.get(view);
        if (state != null) {
            state.suspend();
        }
    }

    private static void installWrapper(final View view, final State state,
                                       final View.OnTouchListener previous) {
        view.setOnTouchListener(new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                boolean consumed = previous != null && previous.onTouch(v, event);
                state.onTouch(v, event);
                // 消费权完全交给原监听器；没有原监听器时返回 false，点击 / 长按照旧。
                return consumed;
            }
        });
    }

    /**
     * 读出 View 已有的 OnTouchListener。SDK 只有 setter 没有 getter，这里走反射——
     * mOnTouchListener 是 View 从 API 1 就有的私有字段，至今没改过名；读不到就当作没有，
     * 最坏情况是极少数自带拖拽的行少了反馈，不会有任何功能回归。
     */
    private static View.OnTouchListener existingTouchListener(View view) {
        View.OnTouchListener claimed = OWNERS.get(view);
        if (claimed != null) {
            return claimed;
        }
        try {
            java.lang.reflect.Field field = View.class.getDeclaredField("mOnTouchListener");
            field.setAccessible(true);
            return (View.OnTouchListener) field.get(view);
        } catch (Throwable t) {
            // Android 17 起这里已经不可读。自带拖拽的控件必须走 claim()，
            // 否则读不到就等于「原来的监听器不存在」，会被静默顶掉。
            if (!reflectionBlocked) {
                reflectionBlocked = true;
                android.util.Log.w("FastCodeScreen",
                        "press: mOnTouchListener 不可读，自带触摸的控件请用 MochiPress.claim()");
            }
            return null;
        }
    }

    private static boolean reflectionBlocked;

    /**
     * 遍历整棵 View 树，给所有 clickable / long-clickable 的控件挂反馈。
     * 供 Activity 在换肤完成后调一次——动态 new 出来的行也能被覆盖到，重复调用幂等。
     */
    public static void install(View root) {
        if (!(root instanceof android.view.ViewGroup)) {
            if (isInteractive(root)) {
                attach(root);
            }
            return;
        }
        android.view.ViewGroup group = (android.view.ViewGroup) root;
        if (isInteractive(group)) {
            attach(group);
        }
        for (int i = 0; i < group.getChildCount(); i++) {
            install(group.getChildAt(i));
        }
    }

    /**
     * 自绘控件（开关、滑块）自己就实现了 mochi 的按压形变与光斑，
     * 再套一层会在同一帧里叠两次缩放——按下时明显比周围按钮大一圈。
     */
    private static boolean isInteractive(View v) {
        if (v instanceof com.takegai.fastcode.widget.M3Switch
                || v instanceof com.takegai.fastcode.widget.MochiSlider) {
            return false;
        }
        return v.isClickable() || v.isLongClickable();
    }


    private MochiPress() {
    }

    // ------------------------------------------------------------------ 状态机

    /** 一个按钮此刻的按压状态：三根弹簧（缩放 + 两个位移）加一处高光。 */
    private static final class State implements Choreographer.FrameCallback {

        private final View view;
        /** 缩放是 1.0→1.08 的倍数，阈值必须比像素档细两个数量级，否则按不到 1.08 就判到位 */
        private final MochiSpring scale = new MochiSpring(1f, Tokens.MochiPress.HOLD_RESPONSE,
                Tokens.MochiPress.HOLD_DAMPING).setEpsilon(0.0015f);
        private final MochiSpring shiftX = new MochiSpring(0f, Tokens.MochiPress.HOLD_RESPONSE,
                Tokens.MochiPress.HOLD_DAMPING);
        private final MochiSpring shiftY = new MochiSpring(0f, Tokens.MochiPress.HOLD_RESPONSE,
                Tokens.MochiPress.HOLD_DAMPING);
        private final MochiGlow glow;

        private boolean held;
        private boolean suspended;
        private boolean running;
        private float fingerX;
        private float fingerY;
        private long lastFrame;
        /** 上一次真正收到帧的时刻（uptime），用于判断帧循环是否被系统丢掉 */
        private long lastTickAt;
        private final boolean motionEnabled;

        State(View view) {
            this.view = view;
            this.motionEnabled = UiMotion.enabled(view.getContext());
            this.glow = new MochiGlow(view);
            scale.target = 1f;
        }

        void onTouch(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    fingerX = e.getX();
                    fingerY = e.getY();
                    held = true;
                    suspended = false;
                    // 宽按钮封顶：每边最多长 maxGrow，避免大按钮放大后顶破卡片边缘
                    float w = Math.max(1f, v.getWidth());
                    float target = Math.min(Tokens.MochiPress.PRESS_SCALE,
                            1f + 2f * Tokens.MochiPress.MAX_GROW_DP * v.getResources()
                                    .getDisplayMetrics().density / w);
                    if (motionEnabled) {
                        scale.configure(Tokens.MochiPress.HOLD_RESPONSE,
                                Tokens.MochiPress.HOLD_DAMPING);
                        scale.target = target;
                    }
                    glow.press(fingerX, fingerY);
                    start();
                    break;
                case MotionEvent.ACTION_MOVE:
                    fingerX = e.getX();
                    fingerY = e.getY();
                    glow.moveTo(fingerX, fingerY);
                    if (held && motionEnabled) {
                        updateShiftTargets();
                        start();
                    }
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (!held) {
                        break;
                    }
                    held = false;
                    if (motionEnabled) {
                        scale.target = 1f;
                        // 跟手位移立刻归位：松手后手指常落在新位置上，若让位移
                        // 弹簧慢慢飞回去，这几百毫秒里点击会落在「视觉和可点区
                        // 不一致」的窗口里，长按拖过一圈回来就点不中了。
                        shiftX.snap(0f);
                        shiftY.snap(0f);
                        // 回弹只留给缩放（response 0.38 / damping 0.62）
                        scale.configure(Tokens.MochiPress.RELEASE_RESPONSE,
                                Tokens.MochiPress.RELEASE_DAMPING);
                        start();
                    }
                    glow.release();
                    break;
                default:
                    break;
            }
        }

        /** 交给拖拽：收回形变，之后的帧不再碰这个 View 的变换 */
        void suspend() {
            held = false;
            suspended = true;
            scale.target = 1f;
            shiftX.target = 0f;
            shiftY.target = 0f;
            glow.release();
            start();
        }

        /** 位移目标：follow × tanh((手指 - 中心) / 半宽)，到边缘自然饱和。 */
        private void updateShiftTargets() {
            float w = Math.max(1f, view.getWidth());
            float h = Math.max(1f, view.getHeight());
            float follow = Tokens.MochiPress.FOLLOW_DP * view.getResources()
                    .getDisplayMetrics().density;
            shiftX.target = follow * (float) Math.tanh((fingerX - w / 2f) / (w / 2f));
            shiftY.target = follow * (float) Math.tanh((fingerY - h / 2f) / (h / 2f));
        }

        private void start() {
            if (running) {
                // 帧回调被系统整帧丢掉时（页面静止、MIUI 降帧），没人来把 running 复位，
                // 之后再按就永远排不上帧——按钮从此没了按压反馈。超过 400ms 没收到帧就重挂。
                if (!com.takegai.fastcode.UiMotion.loopStalled(lastTickAt, 400)) {
                    return;
                }
                running = false;
            }
            running = true;
            lastFrame = 0L;
            lastTickAt = android.os.SystemClock.uptimeMillis();
            Choreographer.getInstance().postFrameCallback(this);
        }

        @Override
        public void doFrame(long frameTimeNanos) {
            lastTickAt = android.os.SystemClock.uptimeMillis();
            float dt = lastFrame == 0L ? 1f / 60f
                    : (frameTimeNanos - lastFrame) / 1_000_000_000f;
            lastFrame = frameTimeNanos;
            if (dt > 0.05f) {
                dt = 0.05f; // 切后台回来别让弹簧一步炸掉
            }
            scale.step(dt);
            shiftX.step(dt);
            shiftY.step(dt);
            glow.step(dt);
            if (!suspended) {
                apply();
            }

            boolean active = held || !scale.settled() || !shiftX.settled()
                    || !shiftY.settled() || !glow.settled();
            if (active) {
                Choreographer.getInstance().postFrameCallback(this);
            } else {
                running = false;
                // 收敛后把变换归零，静止态不留硬件图层。
                // 让给拖拽之后不能碰：那两条 translation 现在归拖拽写。
                if (!suspended) {
                    view.setScaleX(1f);
                    view.setScaleY(1f);
                    view.setTranslationX(0f);
                    view.setTranslationY(0f);
                }
            }
        }

        private void apply() {
            float s = scale.value;
            float dx = shiftX.value;
            float dy = shiftY.value;
            float w = Math.max(1f, view.getWidth());
            float h = Math.max(1f, view.getHeight());
            // 跟手时沿位移轴略微拉长，量级 0.6 × 位移/边长（mochi 的 pressTransform）
            view.setScaleX(s * (1f + Math.abs(dx) / w * Tokens.MochiPress.STRETCH));
            view.setScaleY(s * (1f + Math.abs(dy) / h * Tokens.MochiPress.STRETCH));
            view.setTranslationX(dx);
            view.setTranslationY(dy);
            glow.invalidate();
        }
    }
}
