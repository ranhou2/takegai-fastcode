package com.takegai.fastcode.widget;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Canvas;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.Choreographer;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.TextView;

import com.takegai.fastcode.Glass;
import com.takegai.fastcode.GlassFrost;
import com.takegai.fastcode.GlassLens;
import com.takegai.fastcode.M3;
import com.takegai.fastcode.MochiSpring;
import com.takegai.fastcode.Tokens;
import com.takegai.fastcode.UiMotion;

/**
 * 分段控件：轨道上浮着一枚<b>液态玻璃药丸</b>，点、按、拖都能换段。
 *
 * <p>深色模式原来是三段各自一个可点胶囊（选中换底色 + 文字前补勾）。那种做法有三个问题：
 * 切换时没有「从这一段滑到那一段」的连续性；按下没有任何反馈；手指划过控件时不会换段。
 * 现在换成「轨道 + 一枚会动的玻璃药丸」：</p>
 * <ul>
 *   <li><b>玻璃</b>：药丸用 {@link Glass} 的小面积材质（染色 / 镜面高光 / 轮廓环 / 外投影）。
 *       药丸背后是轨道那层纯色，折射采不到新东西，所以省掉背景录制，只留撑起玻璃感的三层；</li>
 *   <li><b>弹簧</b>：药丸位置跑二阶弹簧（{@link MochiSpring}），与滑块、开关同一套手感；</li>
 *   <li><b>拖拽</b>：横向位移超过 touchSlop 才接管手势，药丸连续跟手，越过中点就换选中色，
 *       松手吸附到最近一段——纵向滑动照旧交给外层 ScrollView；</li>
 *   <li><b>果冻</b>：点击或拖动时按速度横向拉长、纵向收薄（与麻薯底栏同一套 gel 公式），停下回弹。</li>
 * </ul>
 *
 * <p>子 View 仍是普通 TextView（布局里沿用原有的 id 与样式），这里只负责等分排布与上色，
 * 文字不会因为药丸移动而重排。</p>
 */
public class LiquidSegmented extends ViewGroup implements Choreographer.FrameCallback {

    /** 换段回调：只在松手/点击真正改变了选中项时触发一次 */
    public interface OnSegmentSelected {
        void onSegmentSelected(int index);
    }

    /** 药丸位置的弹簧：单位是「第几段」，允许小数，所以能停在两段中间 */
    private final MochiSpring pos = new MochiSpring(0f, Tokens.Segmented.MOVE_RESPONSE,
            Tokens.Segmented.MOVE_DAMPING).setEpsilon(0.002f);
    /** 果冻系数（-10% ~ +16%）；速度换算后打目标，松手归零 */
    private final MochiSpring stretch = new MochiSpring(0f, com.takegai.fastcode.Tokens.MochiMotion.SEGMENT_STRETCH_RESPONSE,
                    com.takegai.fastcode.Tokens.MochiMotion.SEGMENT_STRETCH_DAMPING)
            .setEpsilon(0.0008f);
    /** 拖在药丸后面的水滴：跟得比位置弹簧慢半拍，停下后自己并回药丸 */
    private final MochiSpring tail = new MochiSpring(0f, 0.24f, 0.9f).setEpsilon(0.0008f);
    /**
     * 拿起程度 0→1：0 = 静止的磨砂药丸，1 = 拿起来的液态。
     *
     * <p>弹簧而不是布尔值：按下、拖动、松手后滑向目标、落地，这一串都该是同一个
     * 连续量。硬切会在松手那一帧看到「液态突然变成磨砂」，像掉帧。</p>
     */
    private final MochiSpring lift = new MochiSpring(0f, Tokens.Dock.LIFT_RESPONSE,
            Tokens.Dock.LIFT_DAMPING);

    private final RectF pillRect = new RectF();
    private Drawable pill;
    /** 静止态：磨砂（奶玻璃 + 颗粒） */
    private Drawable frostedPill;
    /** 松手后等药丸落位再让液态退回去：浮起 → 滑过去 → 落地 */
    private boolean dropping;
    /** 折射用的背景小图：卡片底 + 轨道，只在尺寸/主题变化时重建 */
    private Bitmap backdrop;
    private int backdropMargin;
    private final RectF pillLocal = new RectF();

    private OnSegmentSelected listener;

    private int selected;
    private int preview;
    private boolean dragging;
    private boolean running;
    private boolean motionEnabled;
    private long lastFrame;
    /** 上一次真正收到帧的时刻（uptime），帧循环自愈用 */
    private long lastTickAt;
    private float lastPos;
    private float velocity;

    private float downX;
    private float downY;
    /** 按下时是否落在 padding 空白处（这种情况收不到子 View 的点击，得自己判 UPPER） */
    private boolean downOnSelf;

    private final int touchSlop;
    private final float density;

    public LiquidSegmented(Context context) {
        this(context, null);
    }

    public LiquidSegmented(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public LiquidSegmented(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        density = context.getResources().getDisplayMetrics().density;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        motionEnabled = UiMotion.enabled(context);
        setWillNotDraw(false);
        int inset = Math.round(Tokens.Segmented.TRACK_INSET_DP * density);
        if (getPaddingLeft() == 0 && getPaddingTop() == 0
                && getPaddingRight() == 0 && getPaddingBottom() == 0) {
            // 布局没给内边距时按令牌留白，药丸不会贴着轨道边
            setPadding(inset, inset, inset, inset);
        }
        pill = newPill();
        frostedPill = Glass.frosted(context, 100f, Glass.Spec.frostedChip());
        // 轨道底：浅色下必须比白卡深一档，否则白叠白，控件看不出是个三选一
        setBackground(M3.segmentedTrack(context, TRACK_RADIUS_DP));
    }

    /** 轨道圆角，同 @dimen/radius_pill；超过半个高度时由框架收成胶囊 */
    private static final float TRACK_RADIUS_DP = 24f;

    /**
     * 药丸材质。半径给 100dp 是故意的：{@link Glass} 会把半径钳到「半个高度」，
     * 药丸永远是全圆角，以后改控件高度也不用跟着改半径。
     */
    private Drawable newPill() {
        return Glass.material(getContext(), 100f, Glass.Spec.pill());
    }

    public void setOnSegmentSelected(OnSegmentSelected listener) {
        this.listener = listener;
    }

    // ------------------------------------------------------------------ 排布

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        final int count = getChildCount();
        final int width = MeasureSpec.getSize(widthMeasureSpec);
        final int availW = Math.max(0, width - getPaddingLeft() - getPaddingRight());
        final int cellW = count > 0 ? availW / count : 0;

        final int heightSpec;
        final int cellH;
        if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.EXACTLY) {
            // 布局里给了 44dp：高度听布局的，四段等分
            heightSpec = MeasureSpec.getSize(heightMeasureSpec);
            cellH = Math.max(0, heightSpec - getPaddingTop() - getPaddingBottom());
        } else {
            // 没写死高度：按最高的一段撑开（字号变了也不会被裁）
            int max = 0;
            for (int i = 0; i < count; i++) {
                getChildAt(i).measure(MeasureSpec.makeMeasureSpec(cellW, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
                max = Math.max(max, getChildAt(i).getMeasuredHeight());
            }
            cellH = max;
            heightSpec = max + getPaddingTop() + getPaddingBottom();
        }
        for (int i = 0; i < count; i++) {
            getChildAt(i).measure(MeasureSpec.makeMeasureSpec(cellW, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(cellH, MeasureSpec.EXACTLY));
        }
        setMeasuredDimension(resolveSize(width, widthMeasureSpec),
                resolveSize(heightSpec, heightMeasureSpec));
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        final int count = getChildCount();
        if (count == 0) {
            return;
        }
        final int availW = getWidth() - getPaddingLeft() - getPaddingRight();
        final int cellW = availW / count;
        final int top = getPaddingTop();
        final int cellH = getHeight() - top - getPaddingBottom();
        for (int i = 0; i < count; i++) {
            View child = getChildAt(i);
            int left = getPaddingLeft() + i * cellW;
            child.layout(left, top, left + cellW, top + cellH);
        }
        buildBackdrop();
        if (!dragging && !running) {
            // 首次布局或屏宽变化后，药丸直接落在选中段上，不要从 0 段滑过来
            pos.snap(selected);
            tail.snap(selected);
            invalidate();
        }
    }

    // ------------------------------------------------------------------ 绘制

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        final int count = getChildCount();
        if (count == 0) {
            return;
        }
        final int availW = getWidth() - getPaddingLeft() - getPaddingRight();
        final int cellW = availW / count;
        if (cellW <= 0) {
            return;
        }
        float inset = M3.dp(getContext(), Tokens.Segmented.PILL_INSET_DP);
        float top = getPaddingTop() + inset;
        float bottom = getHeight() - getPaddingBottom() - inset;
        float left = getPaddingLeft() + pos.value * cellW + inset;
        float right = left + cellW - inset * 2f;

        // 果冻：用麻薯底栏同一套公式——按横向速度缩放宽、反向收高。
        // 点击切换时药丸也会先被「甩」长一点再弹回，不再只有拖拽才有形变。
        float gel = stretch.value;
        if (Math.abs(gel) > 0.0005f) {
            float width = right - left;
            float midY = (top + bottom) / 2f;
            // 尾端钉住、前端先探出去：比对称放大更像底栏那条被拉长的「虫」
            if (gel > 0f) {
                right += width * gel;
            } else {
                left += width * gel;
            }
            float newH = (bottom - top) / (1f + Math.abs(gel) * 0.6f);
            top = midY - newH / 2f;
            bottom = midY + newH / 2f;
            float minLeft = getPaddingLeft() + inset;
            float maxRight = getWidth() - getPaddingRight() - inset;
            left = Math.max(minLeft, left);
            right = Math.min(maxRight, right);
        }
        // 拖尾水滴：画在药丸底下，先落后再并回去
        drawTrail(canvas, cellW, left, top, right, bottom);
        pillRect.set(left, top, right, bottom);
        float radius = Math.min(M3.dp(getContext(), 100f), pillRect.height() / 2f);
        // 静止是磨砂，按下 / 拖动 / 飞行是液态：两层按 lift 交叉。
        // 真液态不是一块画出来的面，而是把背后的东西折进来——背景小图里是
        // 卡片底 + 轨道，轮廓处按圆弧剖面往外采样，轨道边界就被压进药丸两端。
        float liquid = liquidAmount(lift.value);
        if (liquid < 0.995f) {
            // 磨砂这一层始终画：它是药丸的"可见性兜底"，也是 haze 的 tint 层。
            // GlassFrost 再叠一层真模糊上去（背景被抹开、只剩大块色块），
            // 两者叠加才是完整的毛玻璃；就算 AGSL 在某个 ROM 上不出图，药丸也不会消失。
            frostedPill.setBounds(Math.round(pillRect.left), Math.round(pillRect.top),
                    Math.round(pillRect.right), Math.round(pillRect.bottom));
            canvas.saveLayerAlpha(pillRect, Math.round(255f * (1f - liquid)));
            frostedPill.draw(canvas);
            canvas.restore();
            if (GlassFrost.supported() && backdrop != null) {
                boolean dark = M3.dark(getContext());
                canvas.save();
                canvas.translate(Math.round(pillRect.left), Math.round(pillRect.top));
                pillLocal.set(0f, 0f, pillRect.width(), pillRect.height());
                // translate 之后画布原点在药丸左上角，位图左上角要跟着减掉这段位移，
                // 否则药丸越靠右，采到的越是位图左边那块背景（模糊/折射都会错位）
                GlassFrost.draw(canvas, getContext(), pillLocal, radius, backdrop,
                        -backdropMargin - pillRect.left, -backdropMargin - pillRect.top, dark,
                        Color.WHITE,
                        dark ? 0.14f : 0.24f);
                canvas.restore();
            }
        }
        if (liquid <= 0.005f) {
            return;
        }
        if (GlassLens.supported() && backdrop != null) {
            // 把画布原点挪到药丸左上角：着色器里的坐标就是药丸内的局部坐标，
            // SDF 不必再纠偏移；背景图的偏移量也按这个新原点算。
            canvas.save();
            canvas.translate(Math.round(pillRect.left), Math.round(pillRect.top));
            pillLocal.set(0f, 0f, pillRect.width(), pillRect.height());
            canvas.saveLayerAlpha(pillLocal, Math.round(255f * liquid));
            boolean lensed = GlassLens.draw(canvas, getContext(), pillLocal, radius, backdrop,
                    -backdropMargin - pillRect.left, -backdropMargin - pillRect.top,
                    M3.dark(getContext()), Color.WHITE);
            canvas.restore();
            canvas.restore();
            if (lensed) {
                return;
            }
        }
        // 折射用不了（低版本 / 没背景图）：用玻璃材质药丸顶上，别让液态那半截空着
        pill.setBounds(Math.round(pillRect.left), Math.round(pillRect.top),
                Math.round(pillRect.right), Math.round(pillRect.bottom));
        canvas.saveLayerAlpha(pillRect, Math.round(255f * liquid));
        pill.draw(canvas);
        canvas.restore();
    }

    /**
     * 药丸身后的拖尾水滴：比位置弹簧慢半拍，滑得越快拉得越长，停下自动并回去。
     * 用和药丸同一层磨砂材质画成一颗矮胶囊，露在药丸后面就像被拽出来的一滴。
     */
    private void drawTrail(Canvas canvas, float cellW, float left, float top, float right, float bottom) {
        float gap = Math.max(-0.5f, Math.min(0.5f, tail.value - pos.value));
        if (Math.abs(gap) < 0.02f) {
            return;
        }
        float edge = M3.dp(getContext(), 2f);
        float tailW = Math.abs(gap) * cellW;
        float tailH = (bottom - top) * 0.55f;
        float midY = (top + bottom) / 2f;
        float l;
        float r;
        if (gap < 0f) {
            r = left + edge;
            l = r - tailW;
        } else {
            l = right - edge;
            r = l + tailW;
        }
        float inset = M3.dp(getContext(), Tokens.Segmented.PILL_INSET_DP);
        l = Math.max(getPaddingLeft() + inset, l);
        r = Math.min(getWidth() - getPaddingRight() - inset, r);
        if (r - l < 1f) {
            return;
        }
        int alpha = Math.round(255f * 0.8f * Math.min(1f, Math.abs(gap) / 0.28f));
        frostedPill.setBounds(Math.round(l), Math.round(midY - tailH / 2f),
                Math.round(r), Math.round(midY + tailH / 2f));
        canvas.saveLayerAlpha(l, midY - tailH / 2f, r, midY + tailH / 2f, alpha);
        frostedPill.draw(canvas);
        canvas.restore();
    }

    /** lift 0→1 折成 0→1 的液态权重，中段用 smoothstep 收，切换点不硬 */
    private static float liquidAmount(float lift) {
        float t = Math.max(0f, Math.min(1f, (lift - 0.06f) / 0.34f));
        return t * t * (3f - 2f * t);
    }

    // ------------------------------------------------------------------ 状态

    /** 外部设置选中段（不回调）：换肤后重放当前值用，避免自己触发一次「切换」 */
    public void setSelectedIndex(int index, boolean animate) {
        int next = clamp(index);
        selected = next;
        preview = next;
        if (animate && motionEnabled) {
            pos.configure(Tokens.Segmented.MOVE_RESPONSE, Tokens.Segmented.MOVE_DAMPING);
            pos.target = next;
            start();
        } else {
            pos.snap(next);
            tail.snap(next);
            invalidate();
        }
        applyInk(next);
    }

    /**
     * 画一张「药丸背后的世界」：卡片底色打底，再把轨道画上去。
     *
     * <p>只取药丸活动范围外扩一个边距，不录整屏——折射只会往轮廓外采
     * {@code AMOUNT_DP} 那么远，多截的部分一点都用不上，还白占内存。</p>
     */
    private void buildBackdrop() {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        backdropMargin = Math.round(M3.dp(getContext(), Tokens.Lens.MARGIN_DP));
        int bw = w + backdropMargin * 2;
        int bh = h + backdropMargin * 2;
        if (backdrop != null && (backdrop.getWidth() != bw || backdrop.getHeight() != bh)) {
            backdrop.recycle();
            backdrop = null;
        }
        if (backdrop == null) {
            try {
                backdrop = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
            } catch (Throwable t) {
                backdrop = null;
                return;
            }
        }
        Canvas c = new Canvas(backdrop);
        c.translate(backdropMargin, backdropMargin);
        // 卡片底：轨道外面露出来的那一圈
        c.drawColor(M3.color(getContext(), M3.SURFACE_LOW));
        Drawable bg = getBackground();
        if (bg != null) {
            bg.setBounds(0, 0, w, h);
            bg.draw(c);
        }
    }

    /** 深浅色切换后重取色：药丸按新明暗重建，文字重新上色 */
    public void refreshColors() {
        pill = newPill();
        // 磨砂的奶白与颗粒都是按明暗取的，整块重建
        frostedPill = Glass.frosted(getContext(), 100f, Glass.Spec.frostedChip());
        setBackground(M3.segmentedTrack(getContext(), TRACK_RADIUS_DP));
        buildBackdrop();
        applyInk(dragging ? preview : selected);
        invalidate();
    }

    private void applyInk(int index) {
        // 选中字色要跟着药丸的明度走：药丸是「奶玻璃」，深浅两个主题下都偏中灰，
        // 深色里再用浅蓝压上去对比只有 1.9:1，选中的那一段反而最难读——改用反色墨。
        int active = M3.color(getContext(), M3.dark(getContext())
                ? M3.INVERSE_ON_SURFACE : M3.PRIMARY);
        int idle = M3.color(getContext(), M3.ON_SURFACE_VARIANT);
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child instanceof TextView) {
                ((TextView) child).setTextColor(i == index ? active : idle);
            }
            // 读屏靠 selected 播报「已选中」，不依赖颜色
            child.setSelected(i == index);
        }
    }

    private int clamp(int index) {
        return Math.max(0, Math.min(getChildCount() - 1, index));
    }

    /** 手指横坐标 → 段索引的浮点值：药丸可以停在两段之间 */
    private float fractionOf(float x) {
        final int count = getChildCount();
        final int availW = getWidth() - getPaddingLeft() - getPaddingRight();
        if (count <= 1 || availW <= 0) {
            return 0f;
        }
        final float cellW = availW / (float) count;
        float raw = (x - getPaddingLeft()) / cellW - 0.5f;
        return Math.max(0f, Math.min(count - 1, raw));
    }

    private static int nearest(float fraction) {
        return (int) Math.floor(fraction + 0.5f);
    }

    private void commit(int index) {
        int next = clamp(index);
        boolean changed = next != selected;
        selected = next;
        preview = next;
        pos.configure(Tokens.Segmented.MOVE_RESPONSE, Tokens.Segmented.MOVE_DAMPING);
        pos.target = next;
        applyInk(next);
        invalidate();
        // 液态一直留到药丸滑到位，落地才退回磨砂
        release();
        if (changed) {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            if (listener != null) {
                listener.onSegmentSelected(next);
            }
        }
    }

    // ------------------------------------------------------------------ 手势

    @Override
    public boolean onInterceptTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getX();
                downY = event.getY();
                downOnSelf = true;
                dragging = false;
                press();
                break;
            case MotionEvent.ACTION_MOVE:
                if (!dragging) {
                    float dx = event.getX() - downX;
                    float dy = event.getY() - downY;
                    // 横向明显大于纵向才接管：设置页本身在 ScrollView 里，纵向是翻页
                    if (Math.abs(dx) > touchSlop && Math.abs(dx) >= Math.abs(dy)) {
                        beginDrag();
                        return true;
                    }
                }
                break;
            default:
                break;
        }
        return false;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                // 落在 4dp 内边距上：子 View 不会接管，这里自己记一笔
                downX = event.getX();
                downY = event.getY();
                downOnSelf = true;
                press();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!dragging) {
                    float dx = event.getX() - downX;
                    float dy = event.getY() - downY;
                    if (Math.abs(dx) > touchSlop && Math.abs(dx) >= Math.abs(dy)) {
                        beginDrag();
                    }
                }
                if (dragging) {
                    track(event.getX());
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (dragging) {
                    endDrag(fractionOf(event.getX()));
                } else if (downOnSelf) {
                    performClick();
                    commit(nearest(fractionOf(event.getX())));
                } else {
                    // 子 View 接住了这一下：它自己的 onClick 会 commit，这里只负责落回去
                    release();
                }
                downOnSelf = false;
                return true;
            case MotionEvent.ACTION_CANCEL:
                if (dragging) {
                    // 被打断（外层翻页、来电）：药丸退回按下前选中的那一段
                    endDrag(selected);
                } else {
                    release();
                }
                downOnSelf = false;
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    /** 子 View 仍各自可点（读屏的 ACTION_CLICK 靠它），这里给它们接上换段 */
    @Override
    protected void onFinishInflate() {
        super.onFinishInflate();
        for (int i = 0; i < getChildCount(); i++) {
            final int index = i;
            View child = getChildAt(i);
            child.setClickable(true);
            child.setOnClickListener(new OnClickListener() {
                @Override
                public void onClick(View v) {
                    commit(index);
                }
            });
        }
        applyInk(selected);
    }

    private void beginDrag() {
        dragging = true;
        ViewParent parent = getParent();
        if (parent != null) {
            // 接管后别让外层 ScrollView 把横向拖拽抢回去
            parent.requestDisallowInterceptTouchEvent(true);
        }
        pos.configure(Tokens.Segmented.DRAG_RESPONSE, Tokens.Segmented.DRAG_DAMPING);
        start();
    }

    /**
     * 手指落到控件上：药丸从磨砂化成液态。
     *
     * <p>只在真的改变了状态时动弹簧，ACTION_MOVE 每帧都调也不会打架。</p>
     */
    private void press() {
        dropping = false;
        if (lift.target < 1f) {
            lift.configure(Tokens.Dock.LIFT_RESPONSE, Tokens.Dock.LIFT_DAMPING);
            lift.target = 1f;
            start();
        }
    }

    /** 松手：液态保持到药丸滑到位再退（浮起 → 滑过去 → 落地） */
    private void release() {
        dropping = true;
        start();
    }

    private void track(float x) {
        float fraction = fractionOf(x);
        pos.target = fraction;
        int index = nearest(fraction);
        if (index != preview) {
            preview = index;
            applyInk(index);
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        }
        start();
        invalidate();
    }

    private void endDrag(float fraction) {
        dragging = false;
        ViewParent parent = getParent();
        if (parent != null) {
            parent.requestDisallowInterceptTouchEvent(false);
        }
        commit(nearest(fraction));
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        info.setClassName("android.widget.RadioGroup");
    }

    // ------------------------------------------------------------------ 动画

    private void start() {
        if (!motionEnabled) {
            // 关了动效（开发者选项 / 无障碍设置）：直接落位，不留拖尾，也不做液态
            pos.snap(pos.target);
            tail.snap(pos.target);
            stretch.snap(0f);
            lift.snap(0f);
            dropping = false;
            invalidate();
            return;
        }
        if (running) {
            // 帧回调被系统整帧丢掉时 running 复位不了，药丸从此不滑动；超时重挂
            if (!UiMotion.loopStalled(lastTickAt, 400)) {
                return;
            }
            running = false;
        }
        running = true;
        lastFrame = 0L;
        lastPos = pos.value;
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
        // 速度用位置差分求，指一松手就掉下来，不会一直挂着拉伸
        float instant = (pos.value - lastPos) / Math.max(dt, 0.008f);
        lastPos = pos.value;
        velocity = velocity * 0.55f + instant * 0.45f;

        pos.step(dt);
        // 果冻：速度换算成麻薯底栏的 jellyStretch（限幅 -10%..16%），再乘 gel 强度。
        // 拖动和点击切换共用；松手后速度掉下来，目标自然回到 0。
        float jelly = Math.max(-0.10f, Math.min(0.16f, velocity * 0.045f))
                * Tokens.Segmented.GEL;
        stretch.target = jelly;
        stretch.step(dt);
        // 水滴追着药丸走，慢半拍；停下后并回去，界面上就看不到残留
        tail.target = pos.value;
        tail.step(dt);
        // 松手后：药丸滑到位才落地，液态跟着退回磨砂
        lift.step(dt);
        if (dropping && !dragging && pos.settled()) {
            dropping = false;
            lift.configure(Tokens.Dock.LIFT_RELEASE_RESPONSE,
                    Tokens.Dock.LIFT_RELEASE_DAMPING);
            lift.target = 0f;
        }

        invalidate();
        if (pos.settled() && tail.settled() && stretch.settled() && lift.settled()) {
            // 残差锁到目标：药丸必须精确落在这一段的正中，否则会偏出几 dp
            pos.land();
            tail.land();
            stretch.land();
            lift.land();
            stretch.value = 0f;
            stretch.target = 0f;
            tail.value = pos.value;
            tail.target = pos.value;
            lift.value = 0f;
            lift.target = 0f;
            running = false;
            velocity = 0f;
            invalidate();
            return;
        }
        Choreographer.getInstance().postFrameCallback(this);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        Choreographer.getInstance().removeFrameCallback(this);
        running = false;
    }
}
