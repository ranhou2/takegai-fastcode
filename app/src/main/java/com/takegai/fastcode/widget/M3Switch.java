package com.takegai.fastcode.widget;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.Choreographer;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewParent;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import com.takegai.fastcode.Glass;
import com.takegai.fastcode.GlassBezel;
import com.takegai.fastcode.M3;
import com.takegai.fastcode.MochiGlow;
import com.takegai.fastcode.MochiSpring;
import com.takegai.fastcode.Tokens;
import com.takegai.fastcode.UiMotion;

/**
 * 开关：把 mochi-compose 的 MochiSwitch 用原生 View 复刻。
 *
 * <p>系统 {@code android.widget.Switch} 在 API 21 上是 Holo 的方块把手，换 thumb/track
 * 也只改皮、改不了轨道比例与按压反馈；引 material-components 又要多几 MB。这里自绘：
 * 64×28dp 轨道 + 38×24dp 胶囊旋钮（四周内缩 2dp），几何与手感来自 mochi
 * （数值在 {@link Tokens.MochiSwitch}）。</p>
 *
 * <p>交互：按住时旋钮放大到 1.22×1.34 并溢出轨道、投影加深、亮起跟手高光；横向拖动
 * 旋钮紧跟手指，越过两端受橡皮筋约束，松手按是否过中线决定开关；纯点击则让旋钮以弹簧
 * 滑向对侧，高速段沿运动方向果冻拉伸、到位压扁回弹；状态改变时给一次确认触感。</p>
 */
public class M3Switch extends View implements Choreographer.FrameCallback {

    public interface OnCheckedChangeListener {
        void onCheckedChanged(M3Switch view, boolean checked);
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private boolean checked;
    private OnCheckedChangeListener listener;

    /** 旋钮中心相对行程起点的位移（dp），0 = 关，travel = 开 */
    private final MochiSpring pos = new MochiSpring(0f, Tokens.MochiPress.HOLD_RESPONSE,
            Tokens.MochiPress.HOLD_DAMPING);
    private final MochiSpring thumbScaleX = new MochiSpring(1f, Tokens.MochiPress.HOLD_RESPONSE,
            Tokens.MochiPress.HOLD_DAMPING).setEpsilon(0.0015f);
    private final MochiSpring thumbScaleY = new MochiSpring(1f, Tokens.MochiPress.HOLD_RESPONSE,
            Tokens.MochiPress.HOLD_DAMPING).setEpsilon(0.0015f);
    private final MochiGlow glow;
    /** 旋钮的拿起程度：0 = 静止磨砂，1 = 按住 / 拖动时的液态 */
    private final MochiSpring knobLift = new MochiSpring(0f, Tokens.Dock.LIFT_RESPONSE,
            Tokens.Dock.LIFT_DAMPING);
    /** 静止态旋钮：白色磨砂（玻璃体 + 颗粒） */
    private Drawable frostedKnob;

    private boolean pressed;
    private boolean dragging;
    /** 松手后等旋钮滑到位再让液态退成磨砂 */
    private boolean dropping;
    private boolean running;
    private boolean motionEnabled;
    private long lastFrame;
    /** 上一次真正收到帧的时刻（uptime），帧循环自愈用 */
    private long lastTickAt;
    private float downX;
    private float downY;
    private float dragStartDp;
    private float velocity;
    private float lastPos = -1f;

    private int colorOn;
    private int colorOff;
    private int thumbColor;
    private int outlineColor;

    private final float density;
    private final int touchSlop;

    public M3Switch(Context context) {
        this(context, null);
    }

    public M3Switch(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public M3Switch(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        density = context.getResources().getDisplayMetrics().density;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        motionEnabled = UiMotion.enabled(context);
        glow = new MochiGlow(this);
        frostedKnob = Glass.frosted(context, 100f, Glass.Spec.frostedKnob());
        setClickable(true);
        setFocusable(true);
        refreshColors();
    }

    /** 换肤后调用：深浅色变了，轨道与把手的色值要重取 */
    public void refreshColors() {
        Context context = getContext();
        colorOn = M3.color(context, M3.PRIMARY);
        colorOff = M3.color(context, M3.SURFACE_HIGH);
        thumbColor = 0xFFFFFFFF;
        outlineColor = M3.color(context, M3.OUTLINE_VARIANT);
        motionEnabled = UiMotion.enabled(context);
        frostedKnob = Glass.frosted(context, 100f, Glass.Spec.frostedKnob());
        invalidate();
    }

    public void setOnCheckedChangeListener(OnCheckedChangeListener listener) {
        this.listener = listener;
    }

    /** 程序化设置，不回调；用于页面刷新时对齐真实状态 */
    public void setChecked(boolean value) {
        if (checked == value) {
            return;
        }
        checked = value;
        if (motionEnabled) {
            pos.target = value ? travelDp() : 0f;
        } else {
            pos.snap(value ? travelDp() : 0f);
        }
        start();
        invalidate();
        // 状态变了要让读屏知道，否则 TalkBack 缓存的还是旧的开/关
        sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
    }

    /**
     * 自绘 View 默认对 TalkBack 只是一块「无文字的空白」：不声明类名和状态，
     * 读屏用户既不知道这是个开关，也听不到当前是开是关。声明成系统的 Switch
     * 类名后，TalkBack 播报「开关，已开启/已关闭」，双击走 performClick 正常切换。
     */
    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName("android.widget.Switch");
        info.setCheckable(true);
        info.setChecked(checked);
    }

    @Override
    public CharSequence getAccessibilityClassName() {
        return "android.widget.Switch";
    }

    /** 用户点击后带动画地切换，并回调 */
    public void toggle() {
        setChecked(!checked);
        confirmHaptic();
        if (listener != null) {
            listener.onCheckedChanged(this, checked);
        }
    }

    @Override
    public boolean performClick() {
        // 先走系统默认（TalkBack 播报 + 点击音 + 无障碍 click 事件），再切换状态。
        // 直接 return true 会让读屏用户点开关时没有任何反馈。
        boolean handled = super.performClick();
        toggle();
        return handled;
    }

    // ------------------------------------------------------------------ 几何

    private float trackWidthPx() {
        return Tokens.MochiSwitch.TRACK_WIDTH_DP * density;
    }

    private float trackHeightPx() {
        return Tokens.MochiSwitch.TRACK_HEIGHT_DP * density;
    }

    private float thumbWidthPx() {
        return Tokens.MochiSwitch.THUMB_WIDTH_DP * density;
    }

    private float thumbHeightPx() {
        return Tokens.MochiSwitch.THUMB_HEIGHT_DP * density;
    }

    private float travelDp() {
        return Math.max(1f, Tokens.MochiSwitch.TRACK_WIDTH_DP
                - Tokens.MochiSwitch.THUMB_INSET_DP * 2f
                - Tokens.MochiSwitch.THUMB_WIDTH_DP);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        setMeasuredDimension(
                resolveSize(Math.round(trackWidthPx()), widthMeasureSpec),
                resolveSize(Math.round(trackHeightPx()), heightMeasureSpec));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float tw = trackWidthPx();
        float th = trackHeightPx();
        float left = (getWidth() - tw) / 2f;
        float top = (getHeight() - th) / 2f;

        // 轨道：胶囊，颜色随旋钮位置连续插值（不是开关到一半再跳色）
        float progress = travelDp() <= 0f ? (checked ? 1f : 0f)
                : Math.max(0f, Math.min(1f, pos.value / travelDp()));
        rect.set(left, top, left + tw, top + th);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(blend(colorOff, colorOn, progress));
        canvas.drawRoundRect(rect, th / 2f, th / 2f, paint);

        if (progress < 0.02f) {
            // 关态补一道描边，压在白卡上才看得出边界
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1, Math.round(density)));
            paint.setColor(outlineColor);
            canvas.drawRoundRect(rect, th / 2f, th / 2f, paint);
            paint.setStyle(Paint.Style.FILL);
        }

        // 旋钮：默认 38×24，按下放大；拖动时沿运动方向果冻拉伸
        float thumbW = thumbWidthPx() * thumbScaleX.value;
        float thumbH = thumbHeightPx() * thumbScaleY.value;
        float gel = Tokens.MochiSwitch.GEL * clamp(velocity / 2600f, -1f, 1f) * 0.16f;
        thumbW *= 1f + gel;
        thumbH *= 1f - gel * 0.4f;

        float inset = Tokens.MochiSwitch.THUMB_INSET_DP * density;
        float cx = left + inset + thumbWidthPx() / 2f + pos.value * density;
        float cy = getHeight() / 2f;

        // 旋钮：静止是磨砂，按住 / 拖动化成液态。
        // 外投影整层删掉：旋钮就贴在轨道上，一层外扩在 3x 屏上会被读成
        // 「这块东西陷进去了」，玻璃本身没有影子。
        float liquid = liquidAmount(knobLift.value);
        rect.set(cx - thumbW / 2f, cy - thumbH / 2f, cx + thumbW / 2f, cy + thumbH / 2f);
        float knobRadius = thumbH / 2f;
        boolean bezel = GlassBezel.supported();
        if (bezel) {
            if (liquid < 0.995f) {
                frostedKnob.setBounds(Math.round(rect.left), Math.round(rect.top),
                        Math.round(rect.right), Math.round(rect.bottom));
                canvas.saveLayerAlpha(rect, Math.round(255f * (1f - liquid)));
                frostedKnob.draw(canvas);
                canvas.restore();
            }
            if (liquid > 0.005f) {
                canvas.saveLayerAlpha(rect, Math.round(255f * liquid));
                boolean drawn = GlassBezel.draw(canvas, getContext(), rect, knobRadius,
                        M3.dark(getContext()), thumbColor, 0.72f);
                if (!drawn) {
                    paint.setColor(thumbColor);
                    canvas.drawRoundRect(rect, knobRadius, knobRadius, paint);
                }
                canvas.restore();
            }
        } else {
            frostedKnob.setBounds(Math.round(rect.left), Math.round(rect.top),
                    Math.round(rect.right), Math.round(rect.bottom));
            frostedKnob.draw(canvas);
            if (liquid > 0.005f) {
                paint.setShader(new android.graphics.LinearGradient(rect.left, rect.top,
                        rect.left, rect.bottom,
                        M3.withAlpha(0xFFFFFFFF, 0.22f * liquid), 0x00FFFFFF,
                        android.graphics.Shader.TileMode.CLAMP));
                canvas.drawRoundRect(rect, knobRadius, knobRadius, paint);
                paint.setShader(null);
            }
        }
    }

    /** 拿起程度 0→1 折成液态权重，与药丸 / 滑块同一套曲线 */
    private static float liquidAmount(float lift) {
        float t = Math.max(0f, Math.min(1f, (lift - 0.10f) / 0.55f));
        return t * t * (3f - 2f * t);
    }

    // ------------------------------------------------------------------ 触摸

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!isEnabled()) {
            return false;
        }
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX();
                downY = e.getY();
                dragStartDp = pos.value;
                velocity = 0f;
                dropping = false;
                pressed = true;
                if (motionEnabled) {
                    // 松手时把弹簧调软了，按下要调回按住档，否则下一次按下的追手会偏慢
                    pos.configure(Tokens.MochiPress.HOLD_RESPONSE, Tokens.MochiPress.HOLD_DAMPING);
                    thumbScaleX.configure(Tokens.MochiPress.HOLD_RESPONSE,
                            Tokens.MochiPress.HOLD_DAMPING);
                    thumbScaleY.configure(Tokens.MochiPress.HOLD_RESPONSE,
                            Tokens.MochiPress.HOLD_DAMPING);
                    thumbScaleX.target = Tokens.MochiSwitch.THUMB_PRESS_SCALE_X;
                    thumbScaleY.target = Tokens.MochiSwitch.THUMB_PRESS_SCALE_Y;
                }
                glow.press(downX, downY);
                if (motionEnabled) {
                    knobLift.configure(Tokens.Dock.LIFT_RESPONSE, Tokens.Dock.LIFT_DAMPING);
                    knobLift.target = 1f;
                }
                start();
                return true;
            case MotionEvent.ACTION_MOVE: {
                float x = e.getX();
                float y = e.getY();
                if (!dragging) {
                    float dx = x - downX;
                    float dy = y - downY;
                    if (Math.abs(dx) > touchSlop && Math.abs(dx) >= Math.abs(dy)) {
                        dragging = true;
                        ViewParent parent = getParent();
                        if (parent != null) {
                            parent.requestDisallowInterceptTouchEvent(true);
                        }
                    }
                }
                if (dragging) {
                    float travel = travelDp();
                    float over = Tokens.MochiSwitch.OVERDRAG_DP;
                    float target = dragStartDp + (x - downX) / density;
                    // 两端之外用 tanh 收口，最多拉出 overdrag
                    if (target > travel) {
                        target = travel + (float) Math.tanh((target - travel) / (over * 2f)) * over;
                    } else if (target < 0f) {
                        target = (float) Math.tanh(target / (over * 2f)) * over;
                    }
                    pos.snap(target);
                }
                glow.moveTo(x, y);
                start();
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                finish(e.getActionMasked() == MotionEvent.ACTION_UP);
                return true;
            default:
                return super.onTouchEvent(e);
        }
    }

    private void finish(boolean up) {
        if (!pressed) {
            return;
        }
        pressed = false;
        dropping = true;
        boolean wasDragging = dragging;
        if (motionEnabled) {
            thumbScaleX.target = 1f;
            thumbScaleY.target = 1f;
        }
        float travel = travelDp();
        boolean changed = false;
        if (wasDragging) {
            dragging = false;
            ViewParent parent = getParent();
            if (parent != null) {
                parent.requestDisallowInterceptTouchEvent(false);
            }
            // 过中线即翻面：与 mochi 一致，松手位置决定状态而不是被弹回原处
            boolean next = pos.value > travel / 2f;
            changed = next != checked;
            checked = next;
        }
        pos.target = checked ? travel : 0f;
        if (motionEnabled) {
            pos.configure(Tokens.MochiPress.RELEASE_RESPONSE, Tokens.MochiPress.RELEASE_DAMPING);
        }
        glow.release();
        start();
        invalidate();
        if (changed) {
            confirmHaptic();
            if (listener != null) {
                listener.onCheckedChanged(this, checked);
            }
            sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED);
        } else if (!wasDragging && up) {
            performClick();
        }
    }

    private void confirmHaptic() {
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
    }

    // ------------------------------------------------------------------ 帧循环

    private void start() {
        if (running) {
            // 帧回调被系统整帧丢掉时 running 复位不了，开关从此不动；超时重挂
            if (!UiMotion.loopStalled(lastTickAt, 400)) {
                return;
            }
            running = false;
        }
        running = true;
        lastFrame = 0L;
        lastPos = -1f;
        lastTickAt = android.os.SystemClock.uptimeMillis();
        Choreographer.getInstance().postFrameCallback(this);
    }

    @Override
    public void doFrame(long frameTimeNanos) {
        lastTickAt = android.os.SystemClock.uptimeMillis();
        float dt = lastFrame == 0L ? 1f / 60f : (frameTimeNanos - lastFrame) / 1_000_000_000f;
        lastFrame = frameTimeNanos;
        if (dt > 0.05f) {
            dt = 0.05f;
        }
        if (lastPos < 0f) {
            lastPos = pos.value;
        }
        float instant = (pos.value - lastPos) / Math.max(dt, 0.008f);
        lastPos = pos.value;
        velocity = velocity * 0.6f + instant * 0.4f;
        if (!pressed && Math.abs(velocity) < 60f) {
            velocity *= 0.6f;
        }
        pos.step(dt);
        thumbScaleX.step(dt);
        thumbScaleY.step(dt);
        knobLift.step(dt);
        glow.step(dt);
        if (dropping && !pressed && pos.settled()) {
            dropping = false;
            knobLift.configure(Tokens.Dock.LIFT_RELEASE_RESPONSE,
                    Tokens.Dock.LIFT_RELEASE_DAMPING);
            knobLift.target = 0f;
        }
        invalidate();

        boolean active = pressed || !pos.settled() || !thumbScaleX.settled()
                || !thumbScaleY.settled() || !glow.settled() || !knobLift.settled()
                || Math.abs(velocity) > 8f;
        if (active) {
            Choreographer.getInstance().postFrameCallback(this);
        } else {
            running = false;
            velocity = 0f;
            // 收敛残差锁到目标：旋钮停在离格 0.05dp 的地方肉眼看不出，但几何要精确
            pos.land();
            thumbScaleX.land();
            thumbScaleY.land();
            knobLift.land();
        }
    }

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private static int blend(int from, int to, float t) {
        float clamped = Math.max(0f, Math.min(1f, t));
        int a = (int) (android.graphics.Color.alpha(from)
                + (android.graphics.Color.alpha(to) - android.graphics.Color.alpha(from)) * clamped);
        int r = (int) (android.graphics.Color.red(from)
                + (android.graphics.Color.red(to) - android.graphics.Color.red(from)) * clamped);
        int g = (int) (android.graphics.Color.green(from)
                + (android.graphics.Color.green(to) - android.graphics.Color.green(from)) * clamped);
        int b = (int) (android.graphics.Color.blue(from)
                + (android.graphics.Color.blue(to) - android.graphics.Color.blue(from)) * clamped);
        return android.graphics.Color.argb(a, r, g, b);
    }
}
