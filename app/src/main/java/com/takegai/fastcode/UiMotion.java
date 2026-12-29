package com.takegai.fastcode;

import android.animation.ValueAnimator;
import android.app.Dialog;
import android.content.Context;
import android.os.Build;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Choreographer;
import android.view.View;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;

/**
 * 界面里所有「动一下」的地方都收在这里。
 *
 * <p>为什么单独一个类而不是散在各个 Activity 里：动画要的是一致的手感，
 * 时长、位移、插值器只要有一处不一样，用户就会觉得「这个页面比那个页面卡」。
 * 集中以后改一个数字，全应用一起变。</p>
 *
 * <p>三条纪律：</p>
 * <ul>
 *   <li><b>短</b>：150~300ms。工具类应用是「打开—看一眼—关掉」的节奏，
 *       动画只负责让切换不突兀，不该让用户等；</li>
 *   <li><b>只动该动的</b>：位移 8~20dp 这个量级，够读出方向，又不会整屏甩；</li>
 *   <li><b>可以被关掉</b>：系统里把「动画时长缩放」设成 0（开发者选项或无障碍设置）
 *       时全部跳过，直接到位——这类设置是用户明确要求「别动」。</li>
 * </ul>
 */
public final class UiMotion {

    // 时长全部来自 Tokens.Motion 的应用语义档（真值在 tools/m3_tokens.json 的
    // appMotion，每个值都吸附在 M3 官方时长刻度上），这里不再自持数字。

    /** 页内位移量（dp）；只做「看得出方向」的量 */
    private static final float PAGE_SHIFT_DP = 20f;

    /** 标题这类跟随元素的位移，比页面小一半，形成层次 */
    private static final float TEXT_SHIFT_DP = 10f;
    /** 列表项浮起的起始高度 */
    private static final float ITEM_RISE_DP = 12f;

    /**
     * 全应用只有两支手感曲线，都来自 M3 官方 easing：
     * <ul>
     *   <li><b>进</b>：emphasized (0.2, 0, 0, 1)——起步快、收尾长，一切出现的动作；</li>
     *   <li><b>出</b>：emphasized-accelerate (0.3, 0, 0.8, 0.15)——越退越快，一切消失的动作。</li>
     * </ul>
     * 以前进退混用 1.0/1.2/1.4/1.6 四档 Decelerate 加 cubic，同一页面两种曲线
     * 叠在一起，用户说不出哪不对但就是觉得「各动各的」。现在时长统一到 Tokens.Motion，
     * 曲线统一到这里，两维都只剩一支。
     */
    private static final Interpolator EMPHASIZED_IN =
            new PathInterpolator(0.2f, 0f, 0f, 1f);
    private static final Interpolator EMPHASIZED_OUT =
            new PathInterpolator(0.3f, 0f, 0.8f, 0.15f);

    /** 进场手感（出现、滑入、浮起）。XML 侧对应 @interpolator/m3_emphasized_in */
    public static Interpolator in() {
        return EMPHASIZED_IN;
    }

    /** 退场手感（消失、滑出、收起）。XML 侧对应 @interpolator/m3_emphasized_out */
    public static Interpolator out() {
        return EMPHASIZED_OUT;
    }

    private UiMotion() {
    }

    /**
     * 现在该不该做动画。
     *
     * <p>Android 11 起系统设置里能直接关「动画时长缩放」，关掉以后所有
     * ValueAnimator 的时长都是 0；这里顺手把这个状态读出来，自己写的
     * 那部分动画也一起停掉，免得系统动画停了、应用里还在动。</p>
     */
    public static boolean enabled(Context context) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                return ValueAnimator.areAnimatorsEnabled();
            }
            float scale = Settings.Global.getFloat(context.getContentResolver(),
                    Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
            return scale > 0f;
        } catch (Throwable t) {
            // 读不到就当作「可以动」——宁可多动一下，也不要该有的反馈没有
            return true;
        }
    }

    public static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    /**
     * 自绘控件的帧循环自愈探针。
     *
     * <p>这些控件用「running 标志 + Choreographer.postFrameCallback」驱动，靠 doFrame 里
     * 的返回值决定要不要续排。系统整帧丢掉回调时（页面静止、MIUI 动态降帧）没人复位
     * running，控件就永久哑掉——按压没反馈、药丸不再滑动，且没有任何异常可查。
     * 下一次交互时用这个判断「上一轮其实已经死了」，重挂而不是直接 return。</p>
     *
     * @param lastTickAt 上一次收到帧的 {@code SystemClock.uptimeMillis()}
     * @param timeoutMs  多久没帧算死
     */
    public static boolean loopStalled(long lastTickAt, long timeoutMs) {
        return lastTickAt == 0L || SystemClock.uptimeMillis() - lastTickAt > timeoutMs;
    }

    /** 翻页动画时长；调用方要「等动画放完再刷新」时按它排期，别自己抄一个数字 */
    public static long pageDuration() {
        return Tokens.Motion.PAGE_MOVE;
    }

    // ------------------------------------------------------------------ 翻页

    /**
     * 把上一页收起来。
     *
     * <p>直接 GONE，不做淡出：这些页面是纵向 LinearLayout 里并排的兄弟节点，
     * 两页同时 VISIBLE 会让页面瞬间被撑高一屏再缩回来。旧页一刀切掉、新页淡入，
     * 视觉上就是一次交叉溶解，还不影响布局。</p>
     */
    public static void hidePage(View view) {
        if (view == null) {
            return;
        }
        view.animate().cancel();
        view.setAlpha(1f);
        view.setTranslationX(0f);
        view.setTranslationY(0f);
        // 只在真的要变的时候改：setVisibility 每次都 requestLayout，
        // 一屏里五个页面各来一次，测量次数白翻一倍
        if (view.getVisibility() != View.GONE) {
            view.setVisibility(View.GONE);
        }
    }

    /**
     * 新页面进场：从侧后方滑到原位。
     *
     * <p><b>为什么只位移、不做透明度</b>：这是整页动画。旧的写法是 alpha 0→1 加位移，
     * 测下来翻页后连续四五帧 GPU 每帧要 25ms——一屏画面做 alpha 时，框架要先把整棵
     * 子树渲染到一张 1200×2670 的离屏缓冲里，再整体半透明贴回去，每帧一次。
     * 改成纯位移以后，动的是 RenderNode 的 translationX，不再有那层全屏合成。</p>
     *
     * <p><b>试过但没采用的</b>：给这一页提前建硬件层（{@code LAYER_TYPE_HARDWARE}），
     * 动画期间只移动纹理。理论很美好，实测更糟——每翻一次都要分配、渲染、释放一张
     * 1200×2670 的缓冲区（约 13MB），掉帧率从 10% 涨到 45%。别再加回来。</p>
     *
     * @param direction +1 = 往里进（从右边来）；-1 = 返回（从左边来）
     */
    public static void showPage(View view, int direction) {
        if (view == null) {
            return;
        }
        Context context = view.getContext();
        view.animate().cancel();
        view.setAlpha(1f);
        view.setTranslationY(0f);
        if (view.getVisibility() != View.VISIBLE) {
            view.setVisibility(View.VISIBLE);
        }
        if (!enabled(context)) {
            view.setTranslationX(0f);
            return;
        }
        view.setTranslationX(direction * dp(context, PAGE_SHIFT_DP));
        view.animate()
                .translationX(0f)
                .setDuration(Tokens.Motion.PAGE_MOVE)
                .setInterpolator(EMPHASIZED_IN)
                .start();
    }

    /**
     * 标题 / 副标题这类跟着翻页一起换的元素。
     *
     * <p>位移比页面小：它是「附着在页面上」的信息，动得太远会像自己在飞。</p>
     *
     * <p>不做透明度。以前是 alpha 0→1，结果翻页的头 100ms 里标题和副标题是
     * 半透明到全透明的，画面看过去像「页面缺了头部」，比硬切还怪。
     * 反正文字本来就在同一帧换掉，给一点横向归位就够了。</p>
     */
    public static void showText(View view, int direction) {
        if (view == null) {
            return;
        }
        Context context = view.getContext();
        view.animate().cancel();
        view.setAlpha(1f);
        if (!enabled(context)) {
            view.setTranslationX(0f);
            return;
        }
        view.setTranslationX(direction * dp(context, TEXT_SHIFT_DP));
        view.animate()
                .translationX(0f)
                .setDuration(Tokens.Motion.PAGE_MOVE)
                .setInterpolator(EMPHASIZED_IN)
                .start();
    }

    // ------------------------------------------------------------------ 列表

    /**
     * 列表项进场前的准备：先摆成「透明 + 下沉一点」。
     *
     * <p>必须在 addView 之前调，否则第一帧会以完整状态闪一下再跳回去。</p>
     */
    public static void armRise(View view) {
        if (view == null) {
            return;
        }
        Context context = view.getContext();
        if (!enabled(context)) {
            view.setAlpha(1f);
            view.setTranslationY(0f);
            return;
        }
        view.animate().cancel();
        view.setAlpha(0f);
        view.setTranslationY(dp(context, ITEM_RISE_DP));
    }

    /** 按 delay 依次浮到原位，和 {@link #armRise} 配对 */
    public static void playRise(View view, long delay) {
        if (view == null) {
            return;
        }
        if (!enabled(view.getContext())) {
            view.setAlpha(1f);
            view.setTranslationY(0f);
            return;
        }
        view.animate()
                .alpha(1f)
                .translationY(0f)
                .setStartDelay(Math.max(0, delay))
                .setDuration(Tokens.Motion.ITEM_RISE)
                .setInterpolator(EMPHASIZED_IN)
                .start();
    }

    // ------------------------------------------------------------------ 二级页

    /**
     * 二级页进场：整页从右滑进来。
     *
     * <p>这个位移是应用自己画的，不是窗口动画：二级页声明成浮动全屏窗口
     * （{@code AppTheme.Light.Panel}），不参与系统 Activity 转场，所以进退场
     * 完全在这里控制。好处是只动一个 View 的 translationX，没有系统那套
     * 「缩放 + 圆角 + 双层合成」的重活。</p>
     *
     * <p>调用前 View 已经摆在屏幕外（{@code setTranslationX(width)}），
     * 所以第一帧不会先闪一下原位置。</p>
     */
    public static void panelIn(View content) {
        if (content == null) {
            return;
        }
        final int width = content.getResources().getDisplayMetrics().widthPixels;
        content.animate().cancel();
        content.setAlpha(1f);
        content.setTranslationX(width);
        if (!enabled(content.getContext())) {
            content.setTranslationX(0f);
            return;
        }
        // mochi 编排：面板滑入用 PRESENT 档弹簧（0.42/0.86），收尾带一点自然减速，
        // 比 tween 的匀速减速更「到位」；透明度不跟弹簧（mochi 纪律）
        MochiSpring spring = new MochiSpring(width, Tokens.MochiMotion.PRESENT_RESPONSE,
                Tokens.MochiMotion.PRESENT_DAMPING);
        spring.target = 0f;
        // 掉帧兜底交给 drive() 自己的超时收尾：那里会把 translationX 精确落到 target。
        // 这里不再单独挂 700ms 看门狗——弹簧收敛判据现在带速度项，落位可能比 700ms
        // 稍晚一点点，提前抢跑反而会看到一次小幅跳位。
        drive(spring, content, null);
    }

    /** 弹簧帧回调：每帧拿到当前值，由调用方写到需要的属性上 */
    public interface SpringFrame {
        void onSpringFrame(float value);
    }

    /**
     * 用 mochi 弹簧驱动任意属性：每帧 step 后回调，收敛后精确落位再执行 done。
     *
     * <p>和 {@link #drive} 用同一套看门狗：页面静止后系统可能不出帧，光靠
     * Choreographer 会把动画停在半路。返回值是取消句柄，调用后不再写属性。</p>
     */
    public static Runnable spring(final MochiSpring spring, final View host,
                                  final SpringFrame frame, final Runnable done) {
        final boolean[] doneRun = {false};
        final Choreographer.FrameCallback[] callback = new Choreographer.FrameCallback[1];
        final Runnable cancel = new Runnable() {
            @Override
            public void run() {
                doneRun[0] = true;
                Choreographer.getInstance().removeFrameCallback(callback[0]);
            }
        };
        if (spring == null || host == null || frame == null) {
            if (done != null) {
                done.run();
            }
            return cancel;
        }
        if (!enabled(host.getContext())) {
            spring.land();
            frame.onSpringFrame(spring.value);
            if (done != null) {
                done.run();
            }
            return cancel;
        }
        final Runnable finish = new Runnable() {
            @Override
            public void run() {
                if (doneRun[0]) {
                    return;
                }
                doneRun[0] = true;
                Choreographer.getInstance().removeFrameCallback(callback[0]);
                spring.land();
                frame.onSpringFrame(spring.value);
                if (done != null) {
                    done.run();
                }
            }
        };
        final long[] last = {SystemClock.uptimeMillis()};
        callback[0] = new Choreographer.FrameCallback() {
            @Override
            public void doFrame(long frameTimeNanos) {
                if (doneRun[0]) {
                    return;
                }
                long now = SystemClock.uptimeMillis();
                float dt = (now - last[0]) / 1000f;
                last[0] = now;
                if (dt > 0.05f) {
                    dt = 0.05f;
                }
                if (dt <= 0f) {
                    dt = 1f / 120f;
                }
                spring.step(dt);
                frame.onSpringFrame(spring.value);
                if (spring.settled()) {
                    finish.run();
                    return;
                }
                Choreographer.getInstance().postFrameCallback(callback[0]);
            }
        };
        Choreographer.getInstance().postFrameCallback(callback[0]);
        host.postDelayed(finish, 1200);
        return cancel;
    }

    /** 弹簧帧驱动：每帧 step 一次并回调，settled 后落位收尾 */
    private static void drive(final MochiSpring spring, final View view, final Runnable done) {
        // done 只允许跑一次：帧回调与超时兜底可能竞争
        final boolean[] doneRun = {false};
        final Choreographer.FrameCallback[] callback = new Choreographer.FrameCallback[1];
        final Runnable finish = new Runnable() {
            @Override
            public void run() {
                if (doneRun[0]) {
                    return;
                }
                doneRun[0] = true;
                Choreographer.getInstance().removeFrameCallback(callback[0]);
                view.setTranslationX(spring.target);
                if (done != null) {
                    done.run();
                }
            }
        };
        final long[] last = {SystemClock.uptimeMillis()};
        callback[0] = new Choreographer.FrameCallback() {
            @Override
            public void doFrame(long frameTimeNanos) {
                if (doneRun[0]) {
                    return;
                }
                long now = SystemClock.uptimeMillis();
                float dt = (now - last[0]) / 1000f;
                last[0] = now;
                if (dt > 0.05f) {
                    dt = 0.05f;
                }
                if (dt <= 0f) {
                    dt = 1f / 120f;
                }
                spring.step(dt);
                view.setTranslationX(spring.value);
                if (spring.settled()) {
                    finish.run();
                    return;
                }
                Choreographer.getInstance().postFrameCallback(callback[0]);
            }
        };
        Choreographer.getInstance().postFrameCallback(callback[0]);
        // 超时兜底：页面静止后系统不出帧，Choreographer 回调会停格（MIUI 120Hz 动态
        // 降帧实测），弹簧停在离目标一丝的位置，done 永不执行、层悬挂在屏幕外。
        // 1 秒后不管弹簧走到哪都强制收尾——0.05px 内的差异肉眼不可见。
        view.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!doneRun[0]) {
                    // 只有帧回调整段丢失时才会走到这里，留着方便现场判断「层为什么忽然落位」
                    android.util.Log.w("FastCodeMotion", "drive timeout → force finish");
                    finish.run();
                }
            }
        }, 1000);
    }

    /**
     * 二级页退场：整页滑回右侧，滑完再执行 {@code done}（通常是 finish）。
     *
     * <p>先动画后 finish 是这台机器的关键：浮动窗口没有系统退场动画，
     * 直接 finish 就是硬切；滑出去再 finish，下面是首页原本那张已经画好的画面。
     */
    public static void panelOut(final View content, final Runnable done) {
        if (content == null) {
            if (done != null) {
                done.run();
            }
            return;
        }
        if (!enabled(content.getContext())) {
            if (done != null) {
                done.run();
            }
            return;
        }
        final int width = content.getResources().getDisplayMetrics().widthPixels;
        content.animate().cancel();
        // 退场用 SETTLE 档（0.28/1.0）：快、临界阻尼不回弹——mochi 的「收起统一不回弹」
        MochiSpring spring = new MochiSpring(content.getTranslationX(),
                Tokens.MochiMotion.SETTLE_RESPONSE, Tokens.MochiMotion.SETTLE_DAMPING);
        spring.target = width;
        drive(spring, content, done);
    }

    // ------------------------------------------------------------------ 弹窗

    /**
     * 当前活着的弹窗栈（弱引用）。设置 / 取件码页改成本窗口的 View 层后，弹窗也挂到了
     * 首页窗口上；返回键得先关最上面那层，不能一上来就把整层滑走。
     *
     * <p>用栈而不是单个引用：入口对话框里还会再弹「全部删除」确认框，只记一层的话，
     * 按返回会关掉底下那层，把确认框孤零零留在屏幕上。</p>
     */
    private static final java.util.List<java.lang.ref.WeakReference<Dialog>> sDialogs =
            new java.util.ArrayList<java.lang.ref.WeakReference<Dialog>>();

    public static void dialog(Dialog dialog) {
        if (dialog == null || dialog.getWindow() == null) {
            return;
        }
        // 动画可以关，但注册不能省：关了动画的用户同样需要返回键先关弹窗。
        if (enabled(dialog.getContext())) {
            dialog.getWindow().setWindowAnimations(R.style.MotionDialog);
        }
        sDialogs.add(new java.lang.ref.WeakReference<Dialog>(dialog));
        // 极端情况下（反复开关页面）不让已销毁的弱引用无限堆积
        while (sDialogs.size() > 8) {
            sDialogs.remove(0);
        }
    }

    /**
     * 返回键先关弹窗。关闭后返回 true 表示这一下已经被消费，不要再滑页面层。
     *
     * <p>物理返回键正常情况下由弹窗自己的窗口消费；但设置 / 取件码页现在是首页窗口里的
     * 一层 View，调试广播或者个别 ROM 上返回会先落到 Activity 上——那里必须自己判断。</p>
     */
    public static boolean dismissTopDialog() {
        while (!sDialogs.isEmpty()) {
            Dialog d = sDialogs.remove(sDialogs.size() - 1).get();
            if (d == null || !d.isShowing()) {
                continue;
            }
            try {
                d.dismiss();
            } catch (Throwable ignored) {
                // 已经销毁，当作关掉了
            }
            return true;
        }
        return false;
    }

    /**
     * 整层盖板淡出后移除（启动说明那一层用）。
     *
     * @param shrinkTo 0~1，退出时缩到的比例；1 表示不缩
     */
    public static void fadeOutAndRemove(final View view, final float shrinkTo,
                                        final Runnable onDone) {
        if (view == null) {
            if (onDone != null) {
                onDone.run();
            }
            return;
        }
        view.animate().cancel();
        if (!enabled(view.getContext())) {
            remove(view, onDone);
            return;
        }
        // 收尾只跑一次：withEndAction 与超时看门狗可能竞争。
        // 首启说明这层是 clickable 全屏盖板——若停帧导致收尾不来，
        // 遮罩会一直压在首页上把所有点击都吃掉。
        final boolean[] removed = {false};
        final Runnable finish = new Runnable() {
            @Override
            public void run() {
                if (removed[0]) {
                    return;
                }
                removed[0] = true;
                view.animate().cancel();
                remove(view, onDone);
            }
        };
        view.animate()
                .alpha(0f)
                .scaleX(shrinkTo)
                .scaleY(shrinkTo)
                .setDuration(Tokens.Motion.FADE_OVERLAY)
                .setInterpolator(EMPHASIZED_IN)
                .withEndAction(finish).start();
        view.postDelayed(finish, Tokens.Motion.FADE_OVERLAY + 800);
    }

    private static void remove(View view, Runnable onDone) {
        try {
            android.view.ViewParent parent = view.getParent();
            if (parent instanceof android.view.ViewGroup) {
                ((android.view.ViewGroup) parent).removeView(view);
            }
        } catch (Throwable ignored) {
            // 已经被移除过了
        }
        if (onDone != null) {
            onDone.run();
        }
    }
}
