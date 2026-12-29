package com.takegai.fastcode.widget;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.Choreographer;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewParent;
import android.view.accessibility.AccessibilityNodeInfo;

import android.graphics.drawable.Drawable;

import com.takegai.fastcode.Glass;
import com.takegai.fastcode.GlassBezel;
import com.takegai.fastcode.M3;
import com.takegai.fastcode.MochiGlow;
import com.takegai.fastcode.MochiSpring;
import com.takegai.fastcode.Tokens;
import com.takegai.fastcode.UiMotion;

/**
 * 滑块：把 mochi-compose 的 MochiSlider 用原生 View 复刻。
 *
 * <p>几何与手感都来自 mochi（数值在 {@link Tokens.MochiSlider}）：44dp 热区、6dp 细轨道、
 * 38×24dp 胶囊旋钮；按住时旋钮宽 1.2×、高 1.25×，轨道加粗到 1.35×，并亮起跟手高光；
 * 拖拽是<b>相对位移</b>——手指按在轨道任何位置都不会让旋钮跳过去；横向位移不小于纵向
 * 时才接管手势，纵向滑动仍交给外层 ScrollView；快速拖动时旋钮沿运动方向果冻拉伸，
 * 拖出两端整条滑块以橡皮筋阻尼拉长（上限 10dp），越过刻度有轻触感。</p>
 *
 * <p>为什么不继承 SeekBar：AbsSeekBar 的绘制、拇指偏移、RTL 与拖拽位移全都写死在
 * framework 里，换 thumb/progressDrawable 只能改皮，改不了“按下放大”“果冻”“橡皮筋”。
 * 这里自绘一份，只保留 SeekBar 的数值语义与读屏类名，调用点几乎不用改。</p>
 */
public class MochiSlider extends View implements Choreographer.FrameCallback {

    /** 与 SeekBar 的监听器同名同参，调用点从 OnSeekBarChangeListener 换过来即可 */
    public interface OnSliderChangeListener {
        void onProgressChanged(MochiSlider slider, int progress, boolean fromUser);

        void onStartTrackingTouch(MochiSlider slider);

        void onStopTrackingTouch(MochiSlider slider);
    }

    private float min = 0f;
    private float max = 100f;
    private float value = 0f;
    /** 拖动中的连续值：松手才吸附到刻度，但跟手过程不能一格一格跳 */
    private float rawValue = 0f;
    /** 两端之间的刻度数，0 = 无级 */
    private int steps = 0;
    /** 大号玻璃「调整条」样式：整条胶囊轨道 + 蓝环圆钮，数字由外部单独显示 */
    private boolean glassBar;

    private OnSliderChangeListener listener;

    private final MochiSpring thumbScaleX = new MochiSpring(1f, Tokens.MochiPress.HOLD_RESPONSE,
            Tokens.MochiPress.HOLD_DAMPING).setEpsilon(0.0015f);
    private final MochiSpring thumbScaleY = new MochiSpring(1f, Tokens.MochiPress.HOLD_RESPONSE,
            Tokens.MochiPress.HOLD_DAMPING).setEpsilon(0.0015f);
    private final MochiSpring trackScale = new MochiSpring(1f, Tokens.MochiPress.HOLD_RESPONSE,
            Tokens.MochiPress.HOLD_DAMPING).setEpsilon(0.0015f);
    private final MochiSpring overDrag = new MochiSpring(0f, com.takegai.fastcode.Tokens.MochiMotion.SLIDER_OVERSHOOT_RESPONSE,
                    com.takegai.fastcode.Tokens.MochiMotion.SLIDER_OVERSHOOT_DAMPING);
    /**
     * 松手后旋钮回落到刻度的位置弹簧：单位是「行程比例 0..1」，不是像素。
     * 阈值必须比像素档细两个数量级——用 0.05 会让旋钮停在离刻度 5% 行程（十几 dp）的地方，
     * 刻度线和旋钮对不齐。
     */
    private final MochiSpring settle = new MochiSpring(0f, Tokens.MochiPress.RELEASE_RESPONSE,
            Tokens.MochiPress.RELEASE_DAMPING).setEpsilon(0.0008f);
    private final MochiGlow glow;
    /** 旋钮的拿起程度：0 = 静止磨砂，1 = 按住/拖动时的液态 */
    private final MochiSpring knobLift = new MochiSpring(0f, Tokens.Dock.LIFT_RESPONSE,
            Tokens.Dock.LIFT_DAMPING);
    /** 静止态旋钮：白色磨砂（玻璃体 + 颗粒） */
    private Drawable frostedKnob;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private boolean pressed;
    private boolean dragging;
    /** 松手后等旋钮吸附到位再让液态退成磨砂 */
    private boolean dropping;
    private boolean running;
    private boolean motionEnabled;
    private long lastFrame;
    /** 上一次真正收到帧的时刻（uptime），帧循环自愈用 */
    private long lastTickAt;
    private float downX;
    private float downY;
    private float lastMoveX;
    private float velocity;
    private float lastCenterX = -1f;
    private int lastTick = Integer.MIN_VALUE;

    private int colorTrack;
    private int colorActive;
    private int colorThumb;
    private int colorTick;

    private final int touchSlop;
    private final float density;

    public MochiSlider(Context context) {
        this(context, null);
    }

    public MochiSlider(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public MochiSlider(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        density = context.getResources().getDisplayMetrics().density;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        motionEnabled = UiMotion.enabled(context);
        glow = new MochiGlow(this);
        frostedKnob = Glass.frosted(context, 100f, Glass.Spec.frostedKnob());
        setClickable(true);
        setFocusable(true);
        // 布局里沿用 SeekBar 的 android:max / android:progress，自定义 View 不会自动读，
        // 这里显式取一次，XML 与旧代码的写法都不用改。
        if (attrs != null) {
            android.content.res.TypedArray a = context.obtainStyledAttributes(attrs,
                    new int[]{android.R.attr.max, android.R.attr.progress});
            int m = a.getInt(0, 100);
            int p = a.getInt(1, 0);
            a.recycle();
            if (m > 0) {
                setMax(m);
            }
            setProgress(p);
        }
        refreshColors();
    }

    // ------------------------------------------------------------------ 对外 API

    /** 换肤后调用：深浅色变了，轨道 / 旋钮 / 刻度都要重取 */
    public void refreshColors() {
        Context context = getContext();
        colorTrack = M3.color(context, M3.SURFACE_HIGH);
        colorActive = M3.color(context, M3.PRIMARY);
        colorThumb = 0xFFFFFFFF;
        colorTick = M3.withAlpha(M3.color(context, M3.ON_SURFACE_VARIANT),
                Tokens.MochiSlider.TICK_ALPHA);
        motionEnabled = UiMotion.enabled(context);
        frostedKnob = Glass.frosted(context, 100f, Glass.Spec.frostedKnob());
        invalidate();
    }

    public void setOnSliderChangeListener(OnSliderChangeListener listener) {
        this.listener = listener;
    }

    /** 两端之间的刻度数；0 表示无级连续调节。已选值会吸附到最近刻度 */
    public void setSteps(int steps) {
        this.steps = Math.max(0, steps);
        this.value = snap(value);
        invalidate();
    }

    /** 切到大号玻璃调整条：轨道变高变厚，圆钮带一圈主色环 */
    public void setGlassBar(boolean on) {
        if (glassBar == on) {
            return;
        }
        glassBar = on;
        requestLayout();
        invalidate();
    }

    public void setMax(int max) {
        this.max = Math.max(1, max);
        if (this.min >= this.max) {
            this.min = 0f;
        }
        this.value = clamp(this.value, this.min, this.max);
        this.rawValue = this.value;
        invalidate();
    }

    /** 程序化设置，不回调；用于换肤 / 页面刷新时对齐真实值 */
    public void setProgress(int progress) {
        float v = clamp(progress, min, max);
        value = snap(v);
        rawValue = value;
        settle.snap(normalized(value));
        overDrag.snap(0f);
        overDrag.target = 0f;
        invalidate();
    }

    public int getProgress() {
        return Math.round(value);
    }

    public float getValue() {
        return value;
    }

    @Override
    public CharSequence getAccessibilityClassName() {
        return "android.widget.SeekBar";
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName("android.widget.SeekBar");
        info.setRangeInfo(AccessibilityNodeInfo.RangeInfo.obtain(
                AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT, min, max, value));
        if (isEnabled()) {
            if (value < max) {
                info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
            }
            if (value > min) {
                info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
            }
        }
    }

    @Override
    public boolean performAccessibilityAction(int action, android.os.Bundle args) {
        if (super.performAccessibilityAction(action, args)) {
            return true;
        }
        float stepSize = steps > 0 ? (max - min) / (steps + 1) : Math.max(1f, (max - min) / 20f);
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) {
            setProgress(Math.round(Math.min(max, value + stepSize)));
            dispatch(true);
            return true;
        }
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) {
            setProgress(Math.round(Math.max(min, value - stepSize)));
            dispatch(true);
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ 测量与绘制

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int height = Math.round((glassBar
                ? Tokens.MochiSlider.GLASS_HEIGHT_DP
                : Tokens.MochiSlider.HEIGHT_DP) * density);
        int width = MeasureSpec.getSize(widthMeasureSpec);
        setMeasuredDimension(resolveSize(width, widthMeasureSpec),
                resolveSize(height, heightMeasureSpec));
    }

    private float thumbWidthPx() {
        return (glassBar ? Tokens.MochiSlider.GLASS_KNOB_DP : Tokens.MochiSlider.THUMB_WIDTH_DP)
                * density;
    }

    private float thumbHeightPx() {
        return (glassBar ? Tokens.MochiSlider.GLASS_KNOB_DP : Tokens.MochiSlider.THUMB_HEIGHT_DP)
                * density;
    }

    /** 旋钮中心的行程：两端各内缩半个旋钮宽，端点处旋钮与轨道内切 */
    private float travelPx() {
        return Math.max(1f, getWidth() - thumbWidthPx());
    }

    private float normalized(float v) {
        float range = max - min;
        return range <= 0f ? 0f : (v - min) / range;
    }

    private float snap(float v) {
        if (steps <= 0) {
            return clamp(v, min, max);
        }
        float range = max - min;
        float unit = range / (steps + 1);
        float snapped = min + Math.round((v - min) / unit) * unit;
        return clamp(snapped, min, max);
    }

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        float cy = h / 2f;
        float trackH = Tokens.MochiSlider.TRACK_DP * density * trackScale.value;
        float radius = trackH / 2f;
        float thumbW = thumbWidthPx() * thumbScaleX.value;
        float thumbH = thumbHeightPx() * thumbScaleY.value;

        float centerX = thumbWidthPx() / 2f + settle.value * travelPx() + overDrag.value;
        // 拖出端点时旋钮微幅压扁（mochi 的 over-stretch）
        if (Math.abs(overDrag.value) > 0.5f) {
            float squash = Math.min(0.1f, Math.abs(overDrag.value) / (travelPx() * 0.6f));
            thumbW *= 1f + squash * 0.6f;
            thumbH *= 1f - squash * 0.3f;
        }
        // 拖动中的果冻：沿运动方向拉长、垂直方向压扁
        float gel = Tokens.MochiSlider.GEL * clamp(velocity / 3200f, -1f, 1f) * 0.18f;
        thumbW *= 1f + gel;
        thumbH *= 1f - gel * 0.45f;

        if (glassBar) {
            drawGlassBar(canvas, w, h, centerX, thumbW, thumbH);
            return;
        }

        // 未激活轨道：整条铺满，左右端点与上方文字对齐
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(colorTrack);
        rect.set(0f, cy - trackH / 2f, w, cy + trackH / 2f);
        canvas.drawRoundRect(rect, radius, radius, paint);

        // 激活轨道：从起点铺到旋钮中心
        paint.setColor(colorActive);
        rect.set(0f, cy - trackH / 2f, centerX, cy + trackH / 2f);
        canvas.drawRoundRect(rect, radius, radius, paint);

        // 刻度点：两端 + 中间，已越过的一段用白色，未到达的用半透明前景色
        if (steps > 0) {
            float tickR = Tokens.MochiSlider.TICK_DP * density / 2f;
            float unit = travelPx() / (steps + 1);
            for (int i = 0; i <= steps + 1; i++) {
                float x = thumbWidthPx() / 2f + i * unit;
                // 旋钮盖住的点不画，否则会从旋钮边上露出一小截
                if (Math.abs(x - centerX) < thumbW / 2f - tickR) {
                    continue;
                }
                paint.setColor(i <= currentStep() ? 0xB3FFFFFF : colorTick);
                canvas.drawCircle(x, cy, tickR, paint);
            }
        }

        // 旋钮：静止是磨砂，按住/拖动化成液态。
        // 外投影整层删掉了——旋钮压在细轨道上，任何一圈外扩在 3x 屏上都会被读成
        // 「这块东西陷进卡面里」，而玻璃本身没有影子。
        float liquid = liquidAmount(knobLift.value);
        rect.set(centerX - thumbW / 2f, cy - thumbH / 2f,
                centerX + thumbW / 2f, cy + thumbH / 2f);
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
                        M3.dark(getContext()), M3.color(getContext(), M3.ON_SURFACE), 0.72f);
                if (!drawn) {
                    paint.setColor(colorThumb);
                    canvas.drawRoundRect(rect, knobRadius, knobRadius, paint);
                }
                canvas.restore();
            }
        } else {
            // 低版本：磨砂旋钮 + 一层随拿起增强的高光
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

        // 一圈发丝描边：浅色卡片白到白，没有轮廓线旋钮就“消失”了
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, 0.7f * density));
        paint.setColor(0x14000000);
        canvas.drawRoundRect(rect, knobRadius, knobRadius, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    /** 大号调整条：整条玻璃胶囊 + 三个定位点 + 蓝环圆钮，数值由布局里的文字承担 */
    private void drawGlassBar(Canvas canvas, int w, int h, float centerX, float thumbW, float thumbH) {
        boolean dark = M3.dark(getContext());
        float barH = Math.min(Tokens.MochiSlider.GLASS_TRACK_DP * density, h - 8f * density);
        float top = (h - barH) / 2f;
        float radius = barH / 2f;

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(dark ? 0x1FFFFFFF : 0xF2FFFFFF);
        rect.set(0f, top, w, top + barH);
        canvas.drawRoundRect(rect, radius, radius, paint);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, density));
        paint.setColor(dark ? 0x26FFFFFF : 0x14000000);
        canvas.drawRoundRect(rect, radius, radius, paint);
        paint.setStyle(Paint.Style.FILL);

        // 25% / 50% / 75% 三个定位点，纯装饰不吸附
        float tickR = 2f * density;
        float tickTop = top + barH / 2f;
        paint.setColor(colorTick);
        for (int i = 1; i <= 3; i++) {
            float x = thumbWidthPx() / 2f + travelPx() * i / 4f;
            if (Math.abs(x - centerX) < thumbW / 2f - tickR) {
                continue;
            }
            canvas.drawCircle(x, tickTop, tickR, paint);
        }

        // 圆钮：白磨砂 + 一圈主色环（麻薯「调整条」的标志）
        rect.set(centerX - thumbW / 2f, h / 2f - thumbH / 2f,
                centerX + thumbW / 2f, h / 2f + thumbH / 2f);
        float knobRadius = thumbH / 2f;
        frostedKnob.setBounds(Math.round(rect.left), Math.round(rect.top),
                Math.round(rect.right), Math.round(rect.bottom));
        frostedKnob.draw(canvas);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Tokens.MochiSlider.GLASS_RING_DP * density);
        paint.setColor(colorActive);
        canvas.drawRoundRect(rect, knobRadius, knobRadius, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    /** 拿起程度 0→1 折成液态权重，和分段控件同一套曲线 */
    private static float liquidAmount(float lift) {
        float t = Math.max(0f, Math.min(1f, (lift - 0.10f) / 0.55f));
        return t * t * (3f - 2f * t);
    }

    private int currentStep() {
        if (steps <= 0) {
            return -1;
        }
        float unit = (max - min) / (steps + 1);
        return Math.round((snap(value) - min) / unit);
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
                lastMoveX = downX;
                rawValue = value;
                velocity = 0f;
                dropping = false;
                pressed = true;
                if (motionEnabled) {
                    // 松手时把弹簧调软了，按下要调回按住档，否则下一次按下的追手会偏慢
                    thumbScaleX.configure(Tokens.MochiPress.HOLD_RESPONSE,
                            Tokens.MochiPress.HOLD_DAMPING);
                    thumbScaleY.configure(Tokens.MochiPress.HOLD_RESPONSE,
                            Tokens.MochiPress.HOLD_DAMPING);
                    trackScale.configure(Tokens.MochiPress.HOLD_RESPONSE,
                            Tokens.MochiPress.HOLD_DAMPING);
                    thumbScaleX.target = Tokens.MochiSlider.THUMB_PRESS_SCALE_X;
                    thumbScaleY.target = Tokens.MochiSlider.THUMB_PRESS_SCALE_Y;
                    trackScale.target = Tokens.MochiSlider.TRACK_PRESS_SCALE;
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
                    // 横向位移不小于纵向才接管：纵向滑动留给外层 ScrollView
                    if (Math.abs(dx) > touchSlop && Math.abs(dx) >= Math.abs(dy)) {
                        dragging = true;
                        ViewParent parent = getParent();
                        if (parent != null) {
                            parent.requestDisallowInterceptTouchEvent(true);
                        }
                        lastMoveX = x;
                        if (listener != null) {
                            listener.onStartTrackingTouch(this);
                        }
                    }
                } else {
                    float dx = x - lastMoveX;
                    lastMoveX = x;
                    moveBy(dx);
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

    /** 相对位移：手指移动 dx 像素，值按行程比例增减，不读手指绝对位置 */
    private void moveBy(float dx) {
        float range = max - min;
        if (range <= 0f) {
            return;
        }
        float perPx = range / travelPx();
        rawValue += dx * perPx;

        // 两端之外留一点余量做橡皮筋，超出越多阻尼越硬
        float limit = range * 0.25f;
        rawValue = clamp(rawValue, min - limit, max + limit);

        float over;
        if (rawValue > max) {
            over = (rawValue - max) / range;
            overDrag.target = (float) Math.tanh(over * 3.2) * Tokens.MochiSlider.MAX_STRETCH_DP
                    * density;
        } else if (rawValue < min) {
            over = (min - rawValue) / range;
            overDrag.target = -(float) Math.tanh(over * 3.2) * Tokens.MochiSlider.MAX_STRETCH_DP
                    * density;
        } else {
            overDrag.target = 0f;
        }

        value = clamp(rawValue, min, max);
        settle.snap(normalized(value));
        clickTickIfCrossed();
        dispatch(true);
        invalidate();
    }

    /** 越过刻度时给一次轻震；拖出两端也补一次，手感与 mochi 的 IosLike 一致 */
    private void clickTickIfCrossed() {
        if (steps <= 0) {
            return;
        }
        int step = currentStep();
        if (step != lastTick) {
            lastTick = step;
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        }
    }

    private void finish(boolean up) {
        if (!pressed) {
            return;
        }
        pressed = false;
        dropping = true;
        if (motionEnabled) {
            thumbScaleX.target = 1f;
            thumbScaleY.target = 1f;
            trackScale.target = 1f;
        }
        overDrag.target = 0f;
        knobLift.configure(Tokens.Dock.LIFT_RELEASE_RESPONSE,
                Tokens.Dock.LIFT_RELEASE_DAMPING);
        knobLift.target = 0f;
        velocity = 0f;
        // 松手吸附到最近刻度；拖动中保持连续值，避免一格一格跳
        value = snap(value);
        rawValue = value;
        settle.target = normalized(value);
        if (dragging) {
            dragging = false;
            ViewParent parent = getParent();
            if (parent != null) {
                parent.requestDisallowInterceptTouchEvent(false);
            }
            if (listener != null) {
                listener.onStopTrackingTouch(this);
            }
        } else if (up) {
            performClick();
        }
        glow.release();
        dispatch(true);
        sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent
                .TYPE_VIEW_SCROLLED);
        start();
        invalidate();
    }

    private void dispatch(boolean fromUser) {
        if (listener != null) {
            listener.onProgressChanged(this, Math.round(value), fromUser);
        }
    }

    @Override
    public boolean performClick() {
        return super.performClick();
    }

    // ------------------------------------------------------------------ 帧循环

    private void start() {
        if (running) {
            // 帧回调被系统整帧丢掉时 running 复位不了，滑块从此不跟手；超时重挂
            if (!UiMotion.loopStalled(lastTickAt, 400)) {
                return;
            }
            running = false;
        }
        running = true;
        lastFrame = 0L;
        lastCenterX = -1f;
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
        // 旋钮横向速度：给果冻用，指数平滑避免单帧抖动
        float center = settle.value * travelPx() + overDrag.value;
        if (lastCenterX < 0f) {
            lastCenterX = center;
        }
        float instant = (center - lastCenterX) / Math.max(dt, 0.008f);
        lastCenterX = center;
        velocity = velocity * 0.6f + instant * 0.4f;
        if (!pressed && Math.abs(velocity) < 60f) {
            velocity *= 0.6f;
        }
        thumbScaleX.step(dt);
        thumbScaleY.step(dt);
        trackScale.step(dt);
        overDrag.step(dt);
        settle.step(dt);
        knobLift.step(dt);
        glow.step(dt);
        if (dropping && !pressed && settle.settled()) {
            dropping = false;
            knobLift.configure(Tokens.Dock.LIFT_RESPONSE, Tokens.Dock.LIFT_DAMPING);
            knobLift.target = 0f;
        }
        invalidate();

        boolean active = pressed || !thumbScaleX.settled() || !thumbScaleY.settled()
                || !trackScale.settled() || !overDrag.settled() || !glow.settled()
                || !knobLift.settled() || Math.abs(velocity) > 8f;
        if (active) {
            Choreographer.getInstance().postFrameCallback(this);
        } else {
            running = false;
            velocity = 0f;
            // 残差锁到目标：旋钮必须精确落在刻度上，缩放必须精确回到 1
            settle.land();
            overDrag.land();
            thumbScaleX.land();
            thumbScaleY.land();
            trackScale.land();
            knobLift.land();
        }
    }

    @Override
    protected void drawableStateChanged() {
        super.drawableStateChanged();
        invalidate();
    }
}
