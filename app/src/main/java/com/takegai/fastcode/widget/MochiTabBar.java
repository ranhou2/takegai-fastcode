package com.takegai.fastcode.widget;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewOutlineProvider;
import android.view.ViewParent;

import com.takegai.fastcode.Glass;
import com.takegai.fastcode.GlassLens;
import com.takegai.fastcode.M3;
import com.takegai.fastcode.M3Icons;
import com.takegai.fastcode.MochiSpring;
import com.takegai.fastcode.ThemeManager;
import com.takegai.fastcode.Tokens;
import com.takegai.fastcode.UiMotion;

import java.util.ArrayList;
import java.util.List;

/**
 * 底部浮起胶囊标签栏，按 mochi-compose 0.3.0 的 {@code MochiTabBar} 复刻：
 *
 * <ul>
 *   <li>64dp 浮起胶囊，左右各留 24dp，底边离内容区 12dp；选中块是 56dp 的内嵌胶囊；</li>
 *   <li>选中块滑向新标签时按速度朝反方向拉长（果冻），松手带一点回弹；</li>
 *   <li>按住任意位置：底栏被手指轻轻带着走、轻震；选中块保持纯透明，只靠图标与文字变色；</li>
 *   <li>手指横滑扫过标签时轻震，松手吸附到最近的一项；</li>
 *   <li>只有选中项显示标签：未选中图标落在格子正中，选中时图标上浮、标签淡入；</li>
 *   <li>点已选中的标签会回调 reselect（iOS：再点一次回到顶部）。</li>
 * </ul>
 *
 * <p>为什么不用 Compose / 不引 mochi 库：本工程是纯 View、无 AndroidX，
 * minSdk 21 且安装包要小。这里用 Canvas + {@link MochiSpring} 复刻同一套手感，
 * 参数取自 {@link Tokens.Dock} 与 {@link Tokens.MochiMotion}，与其他 mochi 控件同源。</p>
 */
public class MochiTabBar extends View {

    /** 一项：标签名 + M3Icons 图标种类 */
    public static final class Item {
        public final String label;
        public final int icon;

        public Item(String label, int icon) {
            this.label = label;
            this.icon = icon;
        }
    }

    public interface OnTabSelectedListener {
        /** 用户点选 / 滑选到另一项 */
        void onTabSelected(int index);

        /** 又点了一下已经选中的那一项 */
        void onTabReselected(int index);
    }

    private static final float HEIGHT_DP = 64f;
    /** 视图比胶囊高出一圈：液态镜片按压放大时会探出底栏，留出绘制空间 */
    private static final float VIEW_HEIGHT_DP = 88f;
    /** 胶囊在视图里的上边距，上下各 12dp */
    private static final float BAR_TOP_DP = 12f;
    private static final float PAD_DP = 4f;
    private static final float ITEM_WIDTH_DP = 92f;
    private static final float ICON_DP = 22f;
    private static final float ICON_LABEL_GAP_DP = 3f;
    private static final float LABEL_SP = 10f;
    /** 实心款浮起投影用系统 elevation；玻璃款不画投影，这个值足够轻，不会糊成一圈黑边 */
    private static final float ELEVATION_DP = 8f;

    private final float density;
    private final float scaledDensity;
    /** 胶囊（可见底栏）高度 */
    private final float heightPx;
    /** 视图总高度 = 胶囊 + 上下留白 */
    private final float viewHeightPx;
    /** 胶囊在视图里的上边距 */
    private final float barTopPx;
    private final float padPx;
    private final float itemPx;
    private final float iconPx;
    private final float labelGapPx;

    private final Paint containerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconPaint = new Paint(Paint.FILTER_BITMAP_FLAG
            | Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final RectF rect = new RectF();
    private final android.graphics.Path capsulePath = new android.graphics.Path();

    /** 选中位置，单位是「第几项」，允许 0.37 这种中间值 */
    private final MochiSpring pos = new MochiSpring(0f,
            Tokens.Dock.TRAVEL_RESPONSE, Tokens.Dock.TRAVEL_DAMPING);
    /** 按住程度 0→1 */
    private final MochiSpring press = new MochiSpring(0f,
            Tokens.Dock.PRESS_RESPONSE, Tokens.Dock.PRESS_DAMPING);
    /** 底栏被手指带着走的位移 */
    private final MochiSpring shiftX = new MochiSpring(0f,
            Tokens.Dock.FOLLOW_RESPONSE, Tokens.Dock.FOLLOW_DAMPING);
    private final MochiSpring shiftY = new MochiSpring(0f,
            Tokens.Dock.FOLLOW_RESPONSE, Tokens.Dock.FOLLOW_DAMPING);

    private final List<Item> items = new ArrayList<Item>();
    private Bitmap[] iconOff = new Bitmap[0];
    private Bitmap[] iconOn = new Bitmap[0];
    /** 隐藏内容层：accent 蓝染色，只进快照喂给镜片折射（原版 tabsBackdrop 的做法） */
    private Bitmap[] iconAccent = new Bitmap[0];

    private int containerColor;
    private int selectedColor;
    private int contentColor;

    /** 玻璃款：容器用磨砂玻璃材质，选中项垫一枚 secondaryContainer 胶囊 */
    private Drawable glassContainer;
    /** 液态款：底栏自身 + 页面内容的离屏快照，镜片折射的就是它 */
    private Bitmap barBackdrop;
    private int backdropMargin;
    private boolean backdropDirty = true;
    /** 页面内容快照（不含底栏）：按下 / 尺寸 / 主题变化时才重抓 */
    private Bitmap pageBackdrop;
    private boolean pageDirty = true;
    /** 页面快照的重度降采样版：放大回去就是「伪高斯模糊」，磨砂容器面用 */
    private Bitmap blurredPage;
    private boolean blurredDirty = true;
    private final Paint blurPaint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final android.graphics.Rect blurDst = new android.graphics.Rect();
    /** 正在抓取页面快照：root.draw 会再次进入 onDraw，防递归 */
    private boolean capturingBackdrop;

    private final Paint indicatorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint lensDecorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF decorRect = new RectF();
    private int indicatorColor;
    private int barStyle = ThemeManager.BAR_SOLID;
    private boolean darkTheme;

    private int selected;
    private OnTabSelectedListener listener;
    private boolean reduceMotion;

    private boolean pressed;
    private float downX;
    private float downY;
    private int touchSlop;
    private int lastTickIndex = -1;

    private long lastFrame;
    private final Runnable frame = new Runnable() {
        @Override
        public void run() {
            long now = SystemClock.uptimeMillis();
            float dt = lastFrame == 0 ? 0.016f : Math.min(0.05f, (now - lastFrame) / 1000f);
            lastFrame = now;
            boolean busy = false;
            busy |= step(pos, dt);
            busy |= step(press, dt);
            busy |= step(shiftX, dt);
            busy |= step(shiftY, dt);
            invalidate();
            if (busy) {
                postOnAnimation(this);
            } else {
                lastFrame = 0;
            }
        }
    };

    public MochiTabBar(Context context) {
        this(context, null);
    }

    public MochiTabBar(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        scaledDensity = getResources().getDisplayMetrics().scaledDensity;
        heightPx = HEIGHT_DP * density;
        viewHeightPx = VIEW_HEIGHT_DP * density;
        barTopPx = BAR_TOP_DP * density;
        padPx = PAD_DP * density;
        itemPx = ITEM_WIDTH_DP * density;
        iconPx = ICON_DP * density;
        labelGapPx = ICON_LABEL_GAP_DP * density;
        reduceMotion = !UiMotion.enabled(context);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();

        labelPaint.setTextSize(LABEL_SP * scaledDensity);
        labelPaint.setTextAlign(Paint.Align.CENTER);
        // 10sp Semibold：系统没有真正的 semibold，用 medium 最接近
        labelPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        // 阴影交给系统 elevation：轮廓是圆角胶囊，投影天然平滑、四周一致，
        // 不会再出现自己拿 shadowLayer 画、结果被 View 边界切掉一圈的硬边。
        setElevation(ELEVATION_DP * density);
        setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                int count = Math.max(1, items.size());
                float width = padPx * 2f + itemPx * count;
                outline.setRoundRect(0, Math.round(barTopPx), Math.round(width),
                        Math.round(barTopPx + heightPx), heightPx / 2f);
            }
        });
        setFocusable(true);
        refreshColors();
    }

    /** 标签项。调用后回到第一项（或尽量保留当前下标）。 */
    public void setItems(List<Item> next) {
        items.clear();
        if (next != null) {
            items.addAll(next);
        }
        selected = Math.max(0, Math.min(selected, items.size() - 1));
        pos.configure(Tokens.Dock.TRAVEL_RESPONSE, Tokens.Dock.TRAVEL_DAMPING);
        pos.snap(selected);
        rebuildIcons();
        updateDescription();
        backdropDirty = true;
        requestLayout();
        invalidateOutline();
        invalidate();
    }

    public void setOnTabSelectedListener(OnTabSelectedListener listener) {
        this.listener = listener;
    }

    public int getSelectedIndex() {
        return selected;
    }

    /** 代码切页时调用；animate=false 直接落位（首屏、重建后） */
    public void setSelectedIndex(int index, boolean animate) {
        if (items.isEmpty()) {
            selected = 0;
            return;
        }
        int target = Math.max(0, Math.min(index, items.size() - 1));
        selected = target;
        backdropDirty = true;
        if (!animate || reduceMotion) {
            pos.snap(target);
            invalidate();
        } else if (Math.abs(pos.target - target) > 0.001f || !pos.settled()) {
            pos.configure(Tokens.Dock.TRAVEL_RESPONSE, Tokens.Dock.TRAVEL_DAMPING);
            pos.target = target;
            ensureFrame();
        }
        updateDescription();
    }

    /** 颜色插值：a 向 b 混合 t（0 = a，1 = b） */
    private static int blendColor(int a, int b, float t) {
        int ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
        int br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
        return 0xFF000000
                | (Math.round(ar + (br - ar) * t) << 16)
                | (Math.round(ag + (bg - ag) * t) << 8)
                | Math.round(ab + (bb - ab) * t);
    }

    /** 深浅色 / 界面风格换过后重取颜色；图标位图也要重染 */
    public void refreshColors() {
        Context context = getContext();
        reduceMotion = !UiMotion.enabled(context);
        darkTheme = M3.dark(context);
        pageDirty = true; // 主题变化：页面快照的底色已过时
        // 底色用 surfaceContainer（浅色淡蓝灰 / 深色深灰），而不是纯白或纯黑：
        // 纯白在浅色页面上会突兀，纯黑在深色页面上会像挖了个洞
        // 实心款底色向页面底色靠拢 55%：纯 surfaceContainer 的蓝紫灰压在
        // 白卡片上割裂感很明显，拉近之后底栏和页面是同一色系
        containerColor = blendColor(
                M3.color(context, M3.SURFACE_CONTAINER),
                M3.color(context, M3.SURFACE), 0.55f);
        if (barStyle == ThemeManager.BAR_LIQUID) {
            // 液态款：底栏仍是中性玻璃，选中项是一枚盖在内容上的折射镜片。
            // 镜片本身不带图标——看到的是被折弯的底栏内容（参考实现的做法）
            glassContainer = Glass.material(context, HEIGHT_DP / 2f, Glass.Spec.barGlass());
            selectedColor = M3.color(context, M3.ON_SURFACE);
            contentColor = M3.color(context, M3.ON_SURFACE_VARIANT);
            indicatorColor = 0;
        } else if (barStyle == ThemeManager.BAR_GLASS) {
            // mochi 玻璃款：中性玻璃面 + secondaryContainer 选中胶囊；
            // 选中内容用 primary、未选中用 onSurface（mochi 对玻璃底栏的取色约定）
            glassContainer = Glass.material(context, HEIGHT_DP / 2f, Glass.Spec.barGlass());
            indicatorColor = M3.color(context, M3.SECONDARY_CONTAINER);
            selectedColor = M3.color(context, M3.PRIMARY);
            contentColor = M3.color(context, M3.ON_SURFACE);
        } else {
            glassContainer = null;
            // 选中块纯透明：不铺任何底色，选中只由图标 / 文字变蓝来表达
            selectedColor = M3.color(context, M3.PRIMARY);
            contentColor = M3.color(context, M3.ON_SURFACE_VARIANT);
        }

        // mochi 的玻璃底栏不画投影：玻璃靠高光边和自己透出来的背景成形，
        // 再叠一层 elevation 阴影就会变成「白片下面拖一圈灰」
        setElevation(barStyle == ThemeManager.BAR_SOLID ? ELEVATION_DP * density : 0f);

        containerPaint.setColor(containerColor);
        containerPaint.setStyle(Paint.Style.FILL);
        // 颜色变了必须重染图标位图，否则切样式后图标还是上一次的颜色
        iconOff = new Bitmap[0];
        iconOn = new Bitmap[0];
        rebuildIcons();
        backdropDirty = true;
        invalidate();
    }

    /** 切换底栏样式；只重建材质与颜色，不改选中项 */
    public void setBarStyle(int style) {
        int next = (style == ThemeManager.BAR_GLASS || style == ThemeManager.BAR_LIQUID)
                ? style : ThemeManager.BAR_SOLID;
        if (barStyle == next) {
            return;
        }
        barStyle = next;
        refreshColors();
    }

    // ------------------------------------------------------------ 绘制

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int n = Math.max(1, items.size());
        int width = Math.round(padPx * 2f + itemPx * n);
        int height = Math.round(viewHeightPx);
        width = resolveSize(width, widthMeasureSpec);
        height = resolveSize(height, heightMeasureSpec);
        setMeasuredDimension(width, height);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        final int n = items.size();
        if (n == 0) {
            return;
        }
        final float barWidth = padPx * 2f + itemPx * n;
        final float radius = heightPx / 2f;

        // 液态款需要一张底栏自己的快照给镜片做折射；
        // 滑镜期间每帧重画合成层，让快照里的图标颜色和屏幕完全同步
        if (barStyle == ThemeManager.BAR_LIQUID) {
            if (Math.abs(pos.value - selected) > 0.001f) {
                backdropDirty = true;
            }
            ensureBarBackdrop(barWidth);
        }

        canvas.save();
        // 容器 layerBlock（原版）：整条底栏随按压 lerp(1, 1+16dp/宽, progress) 放大
        float bulge = 1f + (16f * density / Math.max(barWidth, 1f)) * press.value;
        canvas.translate(barWidth / 2f + shiftX.value, barTopPx + heightPx / 2f + shiftY.value);
        canvas.scale(bulge, bulge);
        canvas.translate(-barWidth / 2f, -heightPx / 2f);

        if (barStyle == ThemeManager.BAR_LIQUID) {
            drawBarSurface(canvas, barWidth, radius);
            // 图标颜色随 pos 连续过渡（原版就是这样）：镜片滑到哪，
            // 哪个图标正在变深，不会出现「镜片还没到、图标已经黑了」的脱节
            drawIcons(canvas, false, true);
            drawLiquidLens(canvas, barWidth);
        } else {
            drawBarSurface(canvas, barWidth, radius);
            // 玻璃款的选中指示器：一枚跟着 pos 滑动的胶囊，宽度比格子收一点
            if (barStyle == ThemeManager.BAR_GLASS) {
                float inset = 5f * density;
                float cx = padPx + (pos.value + 0.5f) * itemPx;
                float ih = heightPx - inset * 2f;
                rect.set(cx - itemPx / 2f + inset, inset,
                        cx + itemPx / 2f - inset, heightPx - inset);
                indicatorPaint.setColor(indicatorColor);
                canvas.drawRoundRect(rect, ih / 2f, ih / 2f, indicatorPaint);
            }
            // 图标 + 标签：只有选中项显示标签，滑动时两个标签交叉淡入淡出
            drawIcons(canvas, true, true);
        }
        canvas.restore();
    }

    /**
     * 底栏胶囊。液态款：原版容器表面是 FAFAFA 40%（浅色）/ 121212 40%（深色）的
     * 半透明面，vibrancy/blur 由系统实时计算；View 里无法实时模糊，
     * 用半透明面近似——透过它看到页面内容本身就是「模糊」的替代。
     * 玻璃款用材质；实心款用底色。
     */
    private void drawBarSurface(Canvas canvas, float barWidth, float radius) {
        if (barStyle == ThemeManager.BAR_LIQUID) {
            rect.set(0f, 0f, barWidth, heightPx);
            // 原版容器 effects = vibrancy + blur(8dp) + lens(24dp, 24dp)：
            // 磨砂底 + 容器边缘把背后的页面折弯。磨砂用降采样放大，
            // 边缘折射把磨砂层过一遍容器大小的镜片着色器
            Bitmap source = blurredPage != null ? blurredPage : pageBackdrop;
            boolean containerLensed = false;
            if (GlassLens.supported() && source != null) {
                try {
                    containerLensed = GlassLens.drawLiquid(canvas, rect, heightPx / 2f,
                            source, -backdropMargin, -backdropMargin,
                            24f * density, 24f * density);
                } catch (Throwable t) {
                    android.util.Log.w("MochiTabBar", "容器镜片不可用", t);
                    containerLensed = false;
                }
            }
            if (!containerLensed && source != null) {
                int saveCount = canvas.save();
                capsulePath.reset();
                capsulePath.addRoundRect(rect, heightPx / 2f, heightPx / 2f,
                        android.graphics.Path.Direction.CW);
                canvas.clipPath(capsulePath);
                blurDst.set(-backdropMargin, -backdropMargin,
                        Math.round(barWidth) + backdropMargin,
                        Math.round(heightPx) + backdropMargin);
                canvas.drawBitmap(source, null, blurDst, blurPaint);
                canvas.restoreToCount(saveCount);
            }
            // 原版容器表面：FAFAFA 40%（浅色）/ 121212 40%（深色）
            lensDecorPaint.setStyle(Paint.Style.FILL);
            lensDecorPaint.setShader(null);
            lensDecorPaint.setColor(darkTheme ? 0x66121212 : 0x66FAFAFA);
            canvas.drawRoundRect(rect, heightPx / 2f, heightPx / 2f, lensDecorPaint);
            return;
        }
        // 玻璃款：中性玻璃材质（自带高光与描边）；实心款：surfaceContainer 底色
        if (barStyle == ThemeManager.BAR_GLASS && glassContainer != null) {
            glassContainer.setBounds(0, 0, Math.round(barWidth), Math.round(heightPx));
            glassContainer.draw(canvas);
        } else {
            rect.set(0f, 0f, barWidth, heightPx);
            canvas.drawRoundRect(rect, radius, radius, containerPaint);
        }
    }

    /**
     * 画图标与标签。
     *
     * @param animateSelection true 时图标颜色跟着 pos 连续过渡（屏幕上）；
     *                         false 时按 {@link #selected} 直接定色（离屏快照里）
     */
    private void drawIcons(Canvas canvas, boolean showLabel, boolean animateSelection) {
        final int n = items.size();
        Paint.FontMetrics fm = labelPaint.getFontMetrics();
        float labelH = fm.descent - fm.ascent;
        float blockH = iconPx + labelGapPx + labelH;
        float iconTopSelected = (heightPx - blockH) / 2f;
        float iconTopIdle = (heightPx - iconPx) / 2f;
        for (int i = 0; i < n; i++) {
            Item item = items.get(i);
            float cellCenter = padPx + (i + 0.5f) * itemPx;
            float selectedness = animateSelection
                    ? Math.max(0f, 1f - Math.abs(pos.value - i))
                    : (i == selected ? 1f : 0f);
            float top = showLabel
                    ? iconTopIdle + (iconTopSelected - iconTopIdle) * selectedness
                    : iconTopIdle;
            float left = cellCenter - iconPx / 2f;

            if (i < iconOff.length && iconOff[i] != null) {
                // 原版内容随按压 lerp(1, 1.2, pressProgress) 放大，以图标中心为轴
                float iconScale = 1f + 0.2f * press.value;
                canvas.save();
                canvas.translate(cellCenter, top + iconPx / 2f);
                canvas.scale(iconScale, iconScale);
                canvas.translate(-cellCenter, -(top + iconPx / 2f));
                canvas.drawBitmap(iconOff[i], left, top, iconPaint);
                if (selectedness > 0.01f && i < iconOn.length && iconOn[i] != null) {
                    iconPaint.setAlpha(Math.round(255 * selectedness));
                    canvas.drawBitmap(iconOn[i], left, top, iconPaint);
                    iconPaint.setAlpha(255);
                }
                canvas.restore();
            }

            if (showLabel && selectedness > 0.01f) {
                float baseline = top + iconPx + labelGapPx - fm.ascent;
                labelPaint.setColor(selectedColor);
                labelPaint.setAlpha(Math.round(255 * selectedness));
                canvas.drawText(item.label, cellCenter, baseline, labelPaint);
                labelPaint.setAlpha(255);
            }
        }
    }

    /**
     * 生成液态镜片的采样背景：页面快照 + 底栏玻璃面 + 图标。
     *
     * <p>原版镜片的背景是 combined(app, tabsLayer)：透过底栏能看到页面内容，
     * 镜片折射它底下的图标和底栏边缘。拆成两层：</p>
     * <ul>
     *   <li>页面快照：整窗绘制较贵，只在按下 / 尺寸 / 主题变化时重抓；</li>
     *   <li>玻璃面 + 图标：便宜，滑镜期间每帧重画，图标颜色随 pos 连续过渡，
     *       和屏幕上的图标完全同步，不会出现「镜片还没到、图标已经黑了」。</li>
     * </ul>
     */
    private void ensureBarBackdrop(float barWidth) {
        int margin = Math.round(Tokens.Lens.MARGIN_DP * density);
        int bw = Math.round(barWidth) + margin * 2;
        int bh = Math.round(heightPx) + margin * 2;
        if (barBackdrop == null || barBackdrop.getWidth() != bw
                || barBackdrop.getHeight() != bh) {
            if (barBackdrop != null) {
                barBackdrop.recycle();
                barBackdrop = null;
            }
            try {
                barBackdrop = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
            } catch (Throwable t) {
                return;
            }
            backdropMargin = margin;
            backdropDirty = true;
            pageDirty = true;
        }
        if (barBackdrop == null) {
            return;
        }
        // 页面快照（贵）：按下 / 尺寸 / 主题变化时重抓
        if (pageDirty && !capturingBackdrop) {
            capturingBackdrop = true;
            try {
                if (pageBackdrop == null || pageBackdrop.getWidth() != bw
                        || pageBackdrop.getHeight() != bh) {
                    if (pageBackdrop != null) {
                        pageBackdrop.recycle();
                    }
                    pageBackdrop = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
                }
                Canvas c = new Canvas(pageBackdrop);
                float ox = 0f;
                float oy = 0f;
                View v = this;
                ViewParent vp = getParent();
                View root = getRootView();
                while (vp instanceof View && v != root) {
                    View pv = (View) vp;
                    ox += v.getLeft() - pv.getScrollX();
                    oy += v.getTop() - pv.getScrollY();
                    v = pv;
                    vp = pv.getParent();
                }
                c.translate(margin - ox, margin - oy);
                boolean drewPage = false;
                try {
                    setVisibility(INVISIBLE);
                    root.draw(c);
                    drewPage = true;
                } catch (Throwable t) {
                    android.util.Log.w("MochiTabBar", "页面快照失败，退回纯色背景", t);
                } finally {
                    setVisibility(VISIBLE);
                }
                if (!drewPage) {
                    pageBackdrop.eraseColor(M3.color(getContext(), M3.SURFACE));
                }
                pageDirty = false;
                blurredDirty = true;
            } catch (Throwable t) {
                android.util.Log.w("MochiTabBar", "页面快照异常", t);
                if (pageBackdrop != null && pageDirty) {
                    pageBackdrop.eraseColor(M3.color(getContext(), M3.SURFACE));
                    pageDirty = false;
                    blurredDirty = true;
                }
            } finally {
                capturingBackdrop = false;
            }
        }
        // 伪高斯模糊：把快照重度降采样，画容器面时放大回去（磨砂玻璃）
        if (blurredDirty && pageBackdrop != null) {
            try {
                int dw = Math.max(1, bw / 8);
                int dh = Math.max(1, bh / 8);
                Bitmap small = Bitmap.createBitmap(dw, dh, Bitmap.Config.ARGB_8888);
                Canvas sc = new Canvas(small);
                sc.drawBitmap(pageBackdrop, null,
                        new android.graphics.Rect(0, 0, dw, dh), blurPaint);
                if (blurredPage != null) {
                    blurredPage.recycle();
                }
                blurredPage = small;
            } catch (Throwable t) {
                android.util.Log.w("MochiTabBar", "磨砂层生成失败", t);
            }
            blurredDirty = false;
        }
        // 合成层（便宜）：页面 + 玻璃面 + 图标，滑镜期间每帧重画
        if (!backdropDirty || pageBackdrop == null) {
            return;
        }
        Canvas c = new Canvas(barBackdrop);
        c.drawBitmap(pageBackdrop, 0, 0, null);
        // 回到底栏本地坐标：bar-local b → 画布 b + (margin, margin)
        c.translate(backdropMargin, backdropMargin);
        // 隐藏层容器表面：与屏幕上一样的 40% 半透明面（原版 surface = containerColor）
        decorRect.set(0f, 0f, barWidth, heightPx);
        lensDecorPaint.setAlpha(255);
        lensDecorPaint.setStyle(Paint.Style.FILL);
        lensDecorPaint.setShader(null);
        lensDecorPaint.setColor(darkTheme ? 0x66121212 : 0x66FAFAFA);
        c.drawRoundRect(decorRect, heightPx / 2f, heightPx / 2f, lensDecorPaint);
        // 喂给镜片的内容层：accent 蓝染色的图标（原版 tabsBackdrop 的做法，
        // 折射带里的图标泛蓝就是它）；屏幕上的图标颜色不变
        drawAccentIcons(c);
        backdropDirty = false;
    }

    /** 快照里的隐藏内容层：accent 蓝染色的图标，只给镜片折射用（原版 tabsBackdrop） */
    private void drawAccentIcons(Canvas canvas) {
        float top = (heightPx - iconPx) / 2f;
        for (int i = 0; i < items.size() && i < iconAccent.length; i++) {
            if (iconAccent[i] == null) {
                continue;
            }
            canvas.drawBitmap(iconAccent[i],
                    padPx + (i + 0.5f) * itemPx - iconPx / 2f, top, iconPaint);
        }
    }

    /**
     * 液态选中镜片：逐行复刻琉璃匣 LiquidBottomTabs 的选中胶囊。
     *
     * <p>原版几何：宽 = 一整格（fillMaxWidth(1/tabsCount)）、高 56dp、胶囊形。
     * DampedDragAnimation 的 scale = lerp(1, 78/56, pressProgress)，叠加
     * 速度挤压（velocity/10 → 横向拉伸、纵向压缩）。效果层按原版顺序：</p>
     * <ol>
     *   <li>Shadow：alpha = progress</li>
     *   <li>lens(10dp·progress, 14dp·progress, chromaticAberration)：折射 + 七采样色散</li>
     *   <li>surface：静止染 10% 黑/白，按压淡出至 3%</li>
     *   <li>Highlight：0.5dp 白色轮廓描边，45°、Plus 叠加、alpha = progress</li>
     *   <li>InnerShadow：8dp·progress → 顶边内侧暗带</li>
     * </ol>
     */
    private void drawLiquidLens(Canvas canvas, float barWidth) {
        lensDecorPaint.setAlpha(255);
        // 原版的效果只在按压时出现；我们支持点按切换，滑镜飞行期间用
        // travel（随 |pos - selected| 衰减）补上这一段，落定后归于平静
        float travel = Math.min(1f, Math.abs(pos.value - selected) * 3f);
        float p = Math.max(press.value, travel);
        // DampedDragAnimation.scaleX/Y = lerp(1, pressedScale = 78/56, pressProgress)，
        // 叠加速度挤压：velocity/10 → 横向拉伸、纵向压缩（果冻手感）
        float s = 1f + (78f / 56f - 1f) * p;
        float v = pos.velocity / 10f;
        float sx = s / (1f - clamp(v * 0.75f, -0.2f, 0.2f));
        float sy = s * (1f - clamp(v * 0.25f, -0.2f, 0.2f));
        // 原版几何：宽 = 一整格、高 56dp，缩放直接进宽高
        float w = itemPx * sx;
        float h = 56f * density * sy;
        float radius = h / 2f;
        float cx = padPx + (pos.value + 0.5f) * itemPx;
        float half = w / 2f;
        // 头尾两格时把镜片收在底栏里，不然会戳出胶囊两端
        cx = clamp(cx, half + 1f * density, barWidth - half - 1f * density);
        float cy = heightPx / 2f;
        rect.set(cx - half, cy - h / 2f, cx + half, cy + h / 2f);

        // Shadow(alpha = progress)：原版默认黑 10%，两圈柔描边近似
        if (p > 0.01f) {
            lensDecorPaint.setStyle(Paint.Style.STROKE);
            lensDecorPaint.setShader(null);
            lensDecorPaint.setColor(Color.BLACK);
            for (int i = 2; i >= 1; i--) {
                float g = i * 2f * density;
                decorRect.set(rect);
                decorRect.inset(-g, -g);
                decorRect.offset(0f, 2f * density);
                lensDecorPaint.setStrokeWidth(2f * density);
                lensDecorPaint.setAlpha(Math.round(255f * 0.05f * p));
                canvas.drawRoundRect(decorRect, radius + g, radius + g, lensDecorPaint);
            }
            lensDecorPaint.setAlpha(255);
        }

        // lens(10dp·p, 14dp·p, chromaticAberration=true)：按压/滑镜时出现。
        // 与 LiquidSegmented 相同的做法：先把画布原点挪到镜片左上角，
        // 着色器里的坐标变成镜片内局部坐标，SDF 与背景采样才不会错位
        boolean lensed = false;
        if (p > 0.01f && barBackdrop != null) {
            float lensLeft = rect.left;
            float lensTop = rect.top;
            canvas.save();
            canvas.translate(Math.round(lensLeft), Math.round(lensTop));
            decorRect.set(0f, 0f, rect.width(), rect.height());
            lensed = GlassLens.drawLiquid(canvas, decorRect, radius,
                    barBackdrop,
                    -(backdropMargin + lensLeft), -(backdropMargin + lensTop),
                    10f * p * density, 14f * p * density);
            canvas.restore();
        }

        // onDrawSurface：静止染 10% 黑（浅色）/ 白（深色），按压淡出至 3%
        lensDecorPaint.setStyle(Paint.Style.FILL);
        lensDecorPaint.setShader(null);
        lensDecorPaint.setColor(darkTheme ? Color.WHITE : Color.BLACK);
        lensDecorPaint.setAlpha(Math.round(255f * (0.10f * (1f - p) + 0.03f * p)));
        canvas.drawRoundRect(rect, radius, radius, lensDecorPaint);
        lensDecorPaint.setAlpha(255);

        // Highlight.Default.copy(alpha = progress)：0.5dp 白色轮廓描边。
        // 高光着色器假定矩形在原点，挪原点后再画
        if (p > 0.01f) {
            float hlLeft = rect.left;
            float hlTop = rect.top;
            canvas.save();
            canvas.translate(Math.round(hlLeft), Math.round(hlTop));
            decorRect.set(0f, 0f, rect.width(), rect.height());
            GlassLens.drawHighlight(canvas, decorRect, radius, density, p);
            canvas.restore();
        }

        // InnerShadow：白壁内侧的灰色收边线，随按压加深
        if (p > 0.01f) {
            float band = 8f * density * p;
            int ia = Math.round(255f * 0.14f * p);
            decorRect.set(rect);
            decorRect.inset(band / 2f + 0.5f, band / 2f + 0.5f);
            float inner = Math.max(0f, radius - band / 2f - 0.5f);
            lensDecorPaint.setStyle(Paint.Style.STROKE);
            lensDecorPaint.setStrokeWidth(band);
            lensDecorPaint.setShader(new LinearGradient(0f, decorRect.top, 0f, decorRect.bottom,
                    new int[]{ia << 24, (ia / 2) << 24, 0},
                    new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawRoundRect(decorRect, inner, inner, lensDecorPaint);
            lensDecorPaint.setShader(null);
            lensDecorPaint.setStyle(Paint.Style.FILL);
        }
    }

    // ------------------------------------------------------------ 触摸

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        final int n = items.size();
        if (n == 0) {
            return false;
        }
        float barLeft = 0f;
        float barRight = padPx * 2f + itemPx * n;
        float x = event.getX();
        // 视图比胶囊高一圈，统一换成「胶囊内坐标」
        float y = event.getY() - barTopPx;

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                if (x < barLeft || x > barRight || y < 0 || y > heightPx) {
                    return false;
                }
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                pressed = true;
                downX = x;
                downY = y;
                // 按下时重抓页面快照：折射的是最新的页面内容
                pageDirty = true;
                backdropDirty = true;
                lastTickIndex = Math.max(0, Math.min(n - 1,
                        Math.round(pos.target)));
                pos.configure(Tokens.Dock.FOLLOW_RESPONSE, Tokens.Dock.FOLLOW_DAMPING);
                pos.target = posFromX(x, n);
                press.target = 1f;
                shiftX.target = 0f;
                shiftY.target = 0f;
                ensureFrame();
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (!pressed) {
                    return true;
                }
                pos.target = posFromX(x, n);
                // 底栏跟手：最多 4dp 横 / 2dp 竖，再远也不动
                shiftX.target = clamp((x - downX) * 0.08f, -4f * density, 4f * density);
                shiftY.target = clamp((y - downY) * 0.08f, -2f * density, 2f * density);
                int nearest = Math.round(pos.target);
                if (nearest != lastTickIndex) {
                    lastTickIndex = nearest;
                    haptic();
                }
                ensureFrame();
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                if (!pressed) {
                    return false;
                }
                pressed = false;
                press.target = 0f;
                shiftX.target = 0f;
                shiftY.target = 0f;
                boolean cancel = event.getActionMasked() == MotionEvent.ACTION_CANCEL;
                boolean tap = Math.abs(x - downX) < touchSlop
                        && Math.abs(y - downY) < touchSlop;
                int target = cancel ? selected
                        : Math.max(0, Math.min(n - 1,
                        tap ? indexFromX(x, n) : Math.round(pos.target)));
                pos.configure(Tokens.Dock.TRAVEL_RESPONSE, Tokens.Dock.TRAVEL_DAMPING);
                pos.target = target;
                if (target != selected) {
                    selected = target;
                    backdropDirty = true;
                    updateDescription();
                    haptic();
                    if (listener != null) {
                        listener.onTabSelected(target);
                    }
                } else if (!cancel && tap && listener != null) {
                    listener.onTabReselected(target);
                }
                ensureFrame();
                return true;
            }
            default:
                return true;
        }
    }

    private float posFromX(float x, int n) {
        float inner = (x - padPx) / itemPx - 0.5f;
        return Math.max(0f, Math.min(n - 1, inner));
    }

    private int indexFromX(float x, int n) {
        int index = (int) Math.floor((x - padPx) / itemPx);
        return Math.max(0, Math.min(n - 1, index));
    }

    private void haptic() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK);
        } else {
            performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
        }
    }

    // ------------------------------------------------------------ 内部

    private boolean step(MochiSpring spring, float dt) {
        if (spring.settled()) {
            spring.land();
            return false;
        }
        spring.step(dt);
        if (spring.settled()) {
            spring.land();
            return false;
        }
        return true;
    }

    private void ensureFrame() {
        if (reduceMotion) {
            pos.land();
            press.land();
            shiftX.land();
            shiftY.land();
            invalidate();
            return;
        }
        removeCallbacks(frame);
        lastFrame = 0;
        postOnAnimation(frame);
    }

    private void rebuildIcons() {
        int n = items.size();
        if (iconOff.length != n) {
            iconOff = new Bitmap[n];
            iconOn = new Bitmap[n];
            iconAccent = new Bitmap[n];
        }
        for (int i = 0; i < n; i++) {
            if (iconOff[i] == null || iconOn[i] == null || iconAccent[i] == null) {
                iconOff[i] = tintIcon(items.get(i).icon, contentColor);
                iconOn[i] = tintIcon(items.get(i).icon, selectedColor);
                iconAccent[i] = tintIcon(items.get(i).icon,
                        darkTheme ? 0xFF0091FF : 0xFF0088FF);
            }
        }
    }

    /** 把 M3Icons 的线条图标画进 22dp 的位图并按颜色染好，绘制时零分配 */
    private Bitmap tintIcon(int kind, int color) {
        int size = Math.max(1, Math.round(iconPx));
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Drawable drawable = M3Icons.get(getContext(), kind);
        drawable.setColorFilter(new PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN));
        drawable.setBounds(0, 0, size, size);
        drawable.draw(canvas);
        return bitmap;
    }

    private void updateDescription() {
        if (items.isEmpty()) {
            setContentDescription(null);
            return;
        }
        StringBuilder builder = new StringBuilder("底部导航");
        for (int i = 0; i < items.size(); i++) {
            builder.append(i == selected ? "，" : " / ").append(items.get(i).label);
        }
        setContentDescription(builder.toString());
    }

    private static float clamp(float value, float min, float max) {
        return value < min ? min : (value > max ? max : value);
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(frame);
        super.onDetachedFromWindow();
    }
}
