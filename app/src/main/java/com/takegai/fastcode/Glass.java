package com.takegai.fastcode;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.Window;

/**
 * 液态玻璃材质：把 mochi 的 MochiGlass 材质层用原生 Drawable 复刻。
 *
 * <p>mochi 在 Android 13+ 用 AGSL 着色器做分级金字塔：背景取样 → 多级模糊 → 折射 / 渗色
 * → 外投影 / 内环 / 镜面高光 / 染色。这里没有 AGSL（minSdk 21，且不引 Compose），
 * 用等价的四层近似，观感对齐、成本可控：</p>
 * <ol>
 *   <li><b>背景录制</b>：把玻璃背后的窗口树画进一张 0.3× 的位图，做大半径盒式模糊。
 *       缩放本身就是最便宜的下采样，模糊完再放大回去，看不出锯齿；</li>
 *   <li><b>折射</b>：把采样范围按 1/scale 向内收再铺满控件，边缘处的背景被“折”进来，
 *       与 AGSL 的折射方向一致——中心像素不动，越靠边偏得越多；</li>
 *   <li><b>染色</b>：一层半透明面色，保证玻璃上的正文对比度；</li>
 *   <li><b>收尾</b>：顶部镜面高光渐变 + 轮廓环（上亮下暗）+ 底部内阴影 + 外投影。</li>
 * </ol>
 *
 * <p>玻璃只该出现在“浮在内容之上”的表面：弹窗、首启卡。设置页的卡片铺在纯色底上，
 * 玻璃化只会变成一层灰雾，所以不接。捕获失败（无窗口、内存不足）时返回 false，
 * 调用方退回原来的不透明卡片，绝不出现半成品。</p>
 */
public final class Glass {

    private Glass() {
    }

    /** 给普通 View 铺玻璃；返回 false 表示当前环境做不了，调用方自行退回纯色卡片 */
    public static boolean apply(View target, Activity activity, float radiusDp) {
        return apply(target, activity, radiusDp, null);
    }

    /**
     * 同上，但允许调用方先录好背景。
     *
     * <p>首启卡要把“还没加进窗口的自己”从背景里排除掉，只能在 addView 之前录制，
     * 所以留了这个入口。</p>
     */
    public static boolean apply(View target, Activity activity, float radiusDp, Bitmap backdrop) {
        if (target == null || activity == null) {
            return false;
        }
        View source = rootView(activity);
        if (source == null) {
            return false;
        }
        Skin skin = new Skin(target, source, radiusDp, backdrop);
        skin.absorbPadding(target);
        skin.prepare();
        target.setBackground(skin);
        return true;
    }

    /**
     * 弹窗玻璃。
     *
     * <p>不能铺在窗口背景上：AlertDialog 自带一块带投影的面板（material 的
     * {@code dialog_material_background}），它盖在窗口背景之上，只从边上露出一圈——
     * 那一圈正是玻璃，结果卡片边框变成一条被投影压暗的深色带。这里把窗口底擦透明、
     * 清掉面板投影，玻璃直接铺在面板自己身上，玻璃边界 = 卡片边界。</p>
     */
    public static boolean applyWindow(Dialog dialog, Context context, float radiusDp) {
        Activity activity = activityOf(context);
        if (dialog == null || activity == null) {
            return false;
        }
        Window window = dialog.getWindow();
        if (window == null) {
            return false;
        }
        View source = rootView(activity);
        View content = window.findViewById(android.R.id.content);
        if (source == null || !(content instanceof android.view.ViewGroup)) {
            return false;
        }
        android.view.ViewGroup group = (android.view.ViewGroup) content;
        if (group.getChildCount() == 0) {
            return false;
        }
        // 面板自带一块带投影的 material 背景，会盖在窗口背景上只从边上露出一圈。
        // 把它擦透明、投影归零，玻璃铺满整个窗口背景，卡片边界才和玻璃边界重合。
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            child.setBackground(null);
            child.setElevation(0f);
        }
        View decor = window.getDecorView();
        Skin skin = new Skin(decor, source, radiusDp, null);
        skin.prepare();
        window.setBackgroundDrawable(skin);
        return true;
    }

    /** 先录制当前窗口内容；用于“玻璃自己也在窗口里”的场景（首启层） */
    public static Bitmap capture(Activity activity) {
        View source = rootView(activity);
        if (source == null) {
            return null;
        }
        return record(source);
    }

    private static View rootView(Activity activity) {
        if (activity == null || activity.getWindow() == null) {
            return null;
        }
        return activity.getWindow().getDecorView();
    }

    private static Activity activityOf(Context context) {
        Context c = context;
        while (c instanceof ContextWrapper) {
            if (c instanceof Activity) {
                return (Activity) c;
            }
            c = ((ContextWrapper) c).getBaseContext();
        }
        return null;
    }

    // ------------------------------------------------------------------ 背景录制

    /** 把窗口树画进 0.3× 位图并模糊；结果在缩放回原尺寸时自然平滑 */
    private static Bitmap record(View source) {
        int w = source.getWidth();
        int h = source.getHeight();
        if (w <= 0 || h <= 0) {
            return null;
        }
        float scale = Math.max(0.12f, Math.min(0.5f, Tokens.Glass.CAPTURE_SCALE));
        try {
            Bitmap bitmap = Bitmap.createBitmap(Math.max(1, (int) (w * scale)),
                    Math.max(1, (int) (h * scale)), Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            canvas.scale(bitmap.getWidth() / (float) w, bitmap.getHeight() / (float) h);
            source.draw(canvas);
            blur(bitmap, Math.round(Tokens.Glass.BLUR_DP
                    * source.getResources().getDisplayMetrics().density * scale));
            return bitmap;
        } catch (Throwable t) {
            // 内存不足或硬件层无法回放：交回 null，走纯色兜底
            return null;
        }
    }

    /**
     * 盒式模糊（两轮 = 近似高斯）。只在小位图上跑，360×800 量级几十毫秒，
     * 弹窗打开时一次性成本，不占帧预算。
     */
    private static void blur(Bitmap bitmap, int radius) {
        if (radius < 1) {
            return;
        }
        int w = bitmap.getWidth();
        int h = bitmap.getHeight();
        if (w < 2 || h < 2) {
            return;
        }
        int[] pixels = new int[w * h];
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h);
        // 半径不许超过短边的 1/3：再大只是把整块糊成一个色块
        int r = Math.min(radius, Math.max(1, Math.min(w, h) / 3));
        for (int pass = 0; pass < 2; pass++) {
            boxH(pixels, w, h, r);
            boxV(pixels, w, h, r);
        }
        bitmap.setPixels(pixels, 0, w, 0, 0, w, h);
    }

    private static void boxH(int[] pixels, int w, int h, int r) {
        int[] line = new int[w];
        for (int y = 0; y < h; y++) {
            int base = y * w;
            System.arraycopy(pixels, base, line, 0, w);
            int sumA = 0, sumR = 0, sumG = 0, sumB = 0;
            int count = 0;
            for (int i = -r; i <= r; i++) {
                int c = line[Math.max(0, Math.min(w - 1, i))];
                sumA += (c >>> 24) & 0xFF;
                sumR += (c >> 16) & 0xFF;
                sumG += (c >> 8) & 0xFF;
                sumB += c & 0xFF;
                count++;
            }
            for (int x = 0; x < w; x++) {
                pixels[base + x] = ((sumA / count) << 24) | ((sumR / count) << 16)
                        | ((sumG / count) << 8) | (sumB / count);
                int out = Math.max(0, Math.min(w - 1, x - r));
                int in = Math.max(0, Math.min(w - 1, x + r + 1));
                int co = line[out];
                int ci = line[in];
                sumA += ((ci >>> 24) & 0xFF) - ((co >>> 24) & 0xFF);
                sumR += ((ci >> 16) & 0xFF) - ((co >> 16) & 0xFF);
                sumG += ((ci >> 8) & 0xFF) - ((co >> 8) & 0xFF);
                sumB += (ci & 0xFF) - (co & 0xFF);
            }
        }
    }

    private static void boxV(int[] pixels, int w, int h, int r) {
        int[] column = new int[h];
        for (int x = 0; x < w; x++) {
            for (int y = 0; y < h; y++) {
                column[y] = pixels[y * w + x];
            }
            int sumA = 0, sumR = 0, sumG = 0, sumB = 0;
            int count = 0;
            for (int i = -r; i <= r; i++) {
                int c = column[Math.max(0, Math.min(h - 1, i))];
                sumA += (c >>> 24) & 0xFF;
                sumR += (c >> 16) & 0xFF;
                sumG += (c >> 8) & 0xFF;
                sumB += c & 0xFF;
                count++;
            }
            for (int y = 0; y < h; y++) {
                pixels[y * w + x] = ((sumA / count) << 24) | ((sumR / count) << 16)
                        | ((sumG / count) << 8) | (sumB / count);
                int out = Math.max(0, Math.min(h - 1, y - r));
                int in = Math.max(0, Math.min(h - 1, y + r + 1));
                int co = column[out];
                int ci = column[in];
                sumA += ((ci >>> 24) & 0xFF) - ((co >>> 24) & 0xFF);
                sumR += ((ci >> 16) & 0xFF) - ((co >> 16) & 0xFF);
                sumG += ((ci >> 8) & 0xFF) - ((co >> 8) & 0xFF);
                sumB += (ci & 0xFF) - (co & 0xFF);
            }
        }
    }

    // ------------------------------------------------------------------ 材质

    /** 一块玻璃。绑定「绘制目标」和「背景来源」两个 View，绘制时再算屏幕偏移 */
    private static final class Skin extends Drawable {

        private final View target;
        private final View source;
        private final float radiusPx;
        private final boolean dark;

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Path clip = new Path();
        private final RectF rect = new RectF();
        private final Rect srcRect = new Rect();
        private final Rect dstRect = new Rect();
        private final int[] targetLoc = new int[2];
        private final int[] sourceLoc = new int[2];
        /**
         * 渗色：把折射进来的背景降饱和。mochi 的 AGSL 在面色层做的是同一件事——
         * 不降饱和的话，卡片边缘的红色图标会在玻璃上留一团粉斑，看着像污渍。
         */
        private final ColorMatrixColorFilter soak = new ColorMatrixColorFilter(
                saturated(0.5f));
        /** 原背景的 padding：换成玻璃后内容位置必须一模一样 */
        private final Rect padding = new Rect();

        private Bitmap backdrop;
        private boolean captured;

        Skin(View target, View source, float radiusDp, Bitmap preRecorded) {
            this.target = target;
            this.source = source;
            this.dark = M3.dark(target.getContext());
            this.radiusPx = M3.dp(target.getContext(), radiusDp);
            this.backdrop = preRecorded;
            this.captured = preRecorded != null;
        }

        /** 继承原背景的 padding：换背景不能把内容往里挤或往外挪 */
        void absorbPadding(View view) {
            Drawable old = view.getBackground();
            if (old == null) {
                return;
            }
            old.getPadding(padding);
        }

        private Bitmap backdrop() {
            if (!captured) {
                captured = true;
                backdrop = record(source);
            }
            return backdrop;
        }

        /** 提前录制，别把成本压到第一帧上 */
        void prepare() {
            backdrop();
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (b.width() <= 0 || b.height() <= 0) {
                return;
            }
            rect.set(b);
            float radius = Math.min(radiusPx, Math.min(b.width(), b.height()) / 2f);
            // 这里不画外投影：Skin 要么铺在窗口背景上、要么是某个 View 的背景，
            // 两者的画布都被裁到自己的矩形里，投影只会变成贴边一圈灰（暗角）。
            // 弹窗的层次交给系统窗口阴影与背后那层 dim。

            clip.reset();
            clip.addRoundRect(rect, radius, radius, Path.Direction.CW);
            canvas.save();
            canvas.clipPath(clip);

            Bitmap bitmap = backdrop();
            if (bitmap != null) {
                drawRefracted(canvas, bitmap, b);
            } else {
                // 没有背景源：mochi 同样退回材质纯色
                paint.setShader(null);
                paint.setColor(M3.color(target.getContext(), M3.SURFACE_LOW));
                canvas.drawRect(rect, paint);
            }
            drawTint(canvas);
            drawSpecular(canvas, b);
            canvas.restore();

            drawRim(canvas, radius);
        }

        /** 折射：采样范围按 1/scale 内收，铺满控件 → 中心不动、边缘把外侧内容折进来 */
        private void drawRefracted(Canvas canvas, Bitmap bitmap, Rect b) {
            target.getLocationOnScreen(targetLoc);
            source.getLocationOnScreen(sourceLoc);
            int offsetX = targetLoc[0] - sourceLoc[0];
            int offsetY = targetLoc[1] - sourceLoc[1];
            float scale = Math.max(0.12f, bitmap.getWidth() / (float) Math.max(1, source.getWidth()));
            float k = Math.max(1f, Tokens.Glass.SCALE);

            // 控件在屏幕上的矩形 → 位图坐标
            float cx = b.exactCenterX() + offsetX;
            float cy = b.exactCenterY() + offsetY;
            float halfW = b.width() / (2f * k);
            float halfH = b.height() / (2f * k);

            srcRect.set(Math.round((cx - halfW) * scale), Math.round((cy - halfH) * scale),
                    Math.round((cx + halfW) * scale), Math.round((cy + halfH) * scale));
            if (!srcRect.intersect(0, 0, bitmap.getWidth(), bitmap.getHeight())) {
                return;
            }
            dstRect.set(b);

            paint.setShader(null);
            paint.setAlpha(255);
            paint.setColorFilter(soak);
            canvas.drawBitmap(bitmap, srcRect, dstRect, paint);
            paint.setColorFilter(null);
        }

        /** 饱和度矩阵：0 = 灰度，1 = 原色 */
        private static android.graphics.ColorMatrix saturated(float s) {
            android.graphics.ColorMatrix m = new android.graphics.ColorMatrix();
            m.setSaturation(s);
            return m;
        }

        private void drawTint(Canvas canvas) {
            // 收尾四层与 Material 共用同一份实现，面板和小控件不会各长各的。
            // 浓度取毛玻璃那一档（0.62 / 0.52，参考 haze 的 thin 材质）：
            // 比原来 0.72/0.66 更透，背后的内容能透上来一层，才叫玻璃而不是磨砂塑料。
            Glass.drawTint(canvas, paint, rect, M3.color(target.getContext(), M3.SURFACE_LOW),
                    dark ? Tokens.Frost.TINT_DARK : Tokens.Frost.TINT_LIGHT);
        }

        private void drawSpecular(Canvas canvas, Rect b) {
            Glass.drawSpecular(canvas, paint, rect, dark,
                    Tokens.Glass.SPECULAR_LIGHT, Tokens.Glass.SPECULAR_DARK);
        }

        private void drawRim(Canvas canvas, float radius) {
            Glass.drawRim(canvas, paint, rect, radius, target.getContext(), dark,
                    Tokens.Glass.RIM_WIDTH_DP, Tokens.Glass.RIM_LIGHT, Tokens.Glass.RIM_DARK);
        }

        @Override
        public void setAlpha(int alpha) {
            // 材质本身不接整体透明度：半透明玻璃靠 tint 控制，不是把整层乘 alpha
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            paint.setColorFilter(colorFilter);
            invalidateSelf();
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }

        @Override
        public boolean getPadding(Rect out) {
            out.set(padding);
            return !padding.isEmpty();
        }
    }

    /** 相对亮度（0..255），用来判断一个面色在深色下该不该换成白色薄纱 */
    private static float luminance(int color) {
        return 0.2126f * Color.red(color) + 0.7152f * Color.green(color)
                + 0.0722f * Color.blue(color);
    }

    // ------------------------------------------------------------------ 小面积控件用的玻璃

    /**
     * 小面积控件的材质参数（分段药丸、徽章）。面积小、背后是纯色轨道，
     * 染色要比大面板淡——淡了才透出轨道，才像玻璃；太实就成了一块白膏药。
     */
    public static final class Spec {

        /** 玻璃体的基色（颜色 role），深浅各取一次；同一个 role 在深色下自带深色值 */
        public final int baseRoleLight;
        public final int baseRoleDark;
        public final float tintLight;
        public final float tintDark;
        public final float specularLight;
        public final float specularDark;
        /** 上边缘亮度：玻璃受光那一侧 */
        public final float rimLight;
        public final float rimDark;
        /** 下边缘暗度：光从玻璃里折出来，底边会压出一道细暗线，玻璃的「厚度」全靠它 */
        public final float edgeLight;
        public final float edgeDark;
        public final float rimWidthDp;
        public final float shadowAlpha;
        public final float shadowSpreadDp;
        /**
         * 要不要走 AGSL 倒角着色。
         *
         * <p>倒角算出来的是「锐利的高光边 + 贴边色散 + 底部焦散」——那是<b>液态</b>玻璃的特征。
         * 磨砂玻璃表面被蚀过，光被打散，既没有锐边也没有彩边，所以它关掉着色，
         * 只留分层画法（奶白渐变 + 极弱柔光 + 一条淡边）。</p>
         */
        public final boolean bezel;
        /**
         * 深色下是否自动换成「白色薄纱」。
         *
         * <p>液态玻璃在深色里是一层薄薄的白，密度低才透；磨砂是奶玻璃，得保持自己的灰度。</p>
         */
        public final boolean autoVeil;

        private Spec(int baseRoleLight, int baseRoleDark,
                     float tintLight, float tintDark, float specularLight, float specularDark,
                     float rimLight, float rimDark, float edgeLight, float edgeDark,
                     float rimWidthDp, float shadowAlpha, float shadowSpreadDp,
                     boolean bezel, boolean autoVeil) {
            this.baseRoleLight = baseRoleLight;
            this.baseRoleDark = baseRoleDark;
            this.tintLight = tintLight;
            this.tintDark = tintDark;
            this.specularLight = specularLight;
            this.specularDark = specularDark;
            this.rimLight = rimLight;
            this.rimDark = rimDark;
            this.edgeLight = edgeLight;
            this.edgeDark = edgeDark;
            this.rimWidthDp = rimWidthDp;
            this.shadowAlpha = shadowAlpha;
            this.shadowSpreadDp = shadowSpreadDp;
            this.bezel = bezel;
            this.autoVeil = autoVeil;
        }

        /** 小控件：淡染色 + 更强的镜面 + 上下两条不同色的边 */
        public static Spec pill() {
            return new Spec(M3.SURFACE_LOW, M3.SURFACE_HIGH,
                    Tokens.Segmented.PILL_TINT_LIGHT, Tokens.Segmented.PILL_TINT_DARK,
                    Tokens.Segmented.PILL_SPECULAR_LIGHT, Tokens.Segmented.PILL_SPECULAR_DARK,
                    Tokens.Segmented.PILL_RIM_LIGHT, Tokens.Segmented.PILL_RIM_DARK,
                    Tokens.Segmented.PILL_EDGE_LIGHT, Tokens.Segmented.PILL_EDGE_DARK,
                    Tokens.Glass.RIM_WIDTH_DP,
                    Tokens.Segmented.PILL_SHADOW_ALPHA,
                    Tokens.Segmented.PILL_SHADOW_SPREAD_DP, true, true);
        }

        /**
         * 磨砂：奶白半透明，表面蚀过，只有一层很弱的柔光。
         *
         * <p>不跑倒角着色——那圈锐利的亮边和彩边正是「液态」的标志，磨砂面上不该出现。
         * 保持自己的灰度（autoVeil = false），深色下才是一块灰玻璃而不是一层雾。</p>
         */
        public static Spec frosted(int roleLight, int roleDark) {
            // V2 白卡：接近纯白（0.82），轻微透即可——玻璃的重点让给悬浮件
            return new Spec(roleLight, roleDark, 0.82f, 0.6f,
                    0.2f, 0.14f,
                    0.52f, 0.24f,
                    0.05f, 0.16f,
                    Tokens.Glass.RIM_WIDTH_DP, 0f, 0f, false, false);
        }

        /** 液态：薄纱底 + 倒角高光 + 贴边色散，拿起来的时候用 */
        public static Spec liquid(int roleLight, int roleDark) {
            return new Spec(roleLight, roleDark, 0.42f, 0.32f,
                    Tokens.Segmented.PILL_SPECULAR_LIGHT, Tokens.Segmented.PILL_SPECULAR_DARK,
                    Tokens.Segmented.PILL_RIM_LIGHT, Tokens.Segmented.PILL_RIM_DARK,
                    Tokens.Segmented.PILL_EDGE_LIGHT, Tokens.Segmented.PILL_EDGE_DARK,
                    Tokens.Glass.RIM_WIDTH_DP, 0f, 0f, true, true);
        }

        /**
         * 入口格子的液态玻璃。
         *
         * <p>页面底接近纯白，玻璃如果也用近白的面色，卡面、底色、高光全是白的，
         * 肉眼分不出液态和磨砂白卡（真机踩过）。这里把基色压到 surface-container
         * （比页底深半档），倒角高光才有地方显形；深色取 surface-high 并关掉
         * 自动白纱，玻璃比页底亮一档，不会糊成一片雾。</p>
         *
         * <p>入口格子走分层打光（bezel = false）而不是 AGSL 倒角：60dp 的小卡上
         * 倒角亮边只有 1–2px，截图和真机都几乎看不见；分层版的顶部柔光与
         * 上白下黑的透镜边更宽，隔着一段距离也能把这块面读成玻璃。</p>
         */
        public static Spec entryLiquid() {
            return new Spec(M3.SURFACE_CONTAINER, M3.SURFACE_HIGH,
                    0.72f, 0.55f,
                    Tokens.Segmented.PILL_SPECULAR_LIGHT, Tokens.Segmented.PILL_SPECULAR_DARK,
                    Tokens.Segmented.PILL_RIM_LIGHT, Tokens.Segmented.PILL_RIM_DARK,
                    Tokens.Segmented.PILL_EDGE_LIGHT, Tokens.Segmented.PILL_EDGE_DARK,
                    Tokens.Glass.RIM_WIDTH_DP, 0f, 0f, false, false);
        }

        /**
         * 底栏玻璃：mochi Regular 的中性玻璃面。
         *
         * <p>mochi 的玻璃表面本身不跟主题染色，只有选中态用主题色；玻璃体是一层
         * 中性白（浅色）/ 浅灰（深色），靠倒角高光和贴边色散表现厚度。这里照同一思路，
         * 避免整条底栏被壁纸色染成一块色带；底子比液态款更透，也不带投影。</p>
         */
        public static Spec barGlass() {
            return new Spec(M3.ON_PRIMARY, M3.SURFACE_HIGH,
                    0.38f, 0.34f,
                    Tokens.Glass.SPECULAR_LIGHT, Tokens.Glass.SPECULAR_DARK,
                    Tokens.Glass.RIM_LIGHT, Tokens.Glass.RIM_DARK,
                    0.05f, 0.08f,
                    Tokens.Glass.RIM_WIDTH_DP, 0f, 0f, true, false);
        }

        /**
         * 滑动控件的<b>静止态</b>：奶蓝磨砂药丸。
         *
         * <p>基色仍取 primary-container——药丸是「当前选中」的唯一视觉标记，
         * 换成中性白就跟轨道糊成一片了；只把不透明度提到六成并加颗粒，
         * 让它看着像一块磨过、还没被光穿透的玻璃。深色下换 surface-high 当底，
         * 否则深蓝叠深轨道会像一块凹坑。</p>
         */
        public static Spec frostedChip() {
            // V2：选中项 = 白色凸起胶囊（0.92）。深色换 on-surface 当基色：
            // primary-container 在深色里是深蓝，压在深色轨道上等于没有药丸（真机踩过）。
            // 深色不透明度从 0.30 提到 0.62：0.30 出来是一块中灰，药丸里的字只能压深色墨，
            // 选中的那一段反而比未选中的更闷；提亮到接近白以后，深色的选中项和浅色一致。
            return new Spec(M3.SURFACE_LOWEST, M3.ON_SURFACE,
                    0.92f, 0.62f,
                    0.14f, 0.10f,
                    0.42f, 0.20f,
                    0.05f, 0.14f,
                    Tokens.Glass.RIM_WIDTH_DP, 0f, 0f, false, false);
        }

        /**
         * 滑块旋钮的静止态：白色磨砂。
         *
         * <p>浅色下几乎白（surface-low），深色下不能跟着变暗——旋钮是轨道上唯一
         * 可以抓的东西，深色里如果也变成灰块，就找不到它在哪了。所以深色取
         * on-surface（E6EAF2）当基色，出来是一枚半透明的浅灰白玻璃。</p>
         */
        public static Spec frostedKnob() {
            return new Spec(M3.SURFACE_LOW, M3.ON_SURFACE,
                    0.78f, 0.6f,
                    0.2f, 0.14f,
                    0.5f, 0.26f,
                    0.05f, 0.16f,
                    Tokens.Glass.RIM_WIDTH_DP, 0f, 0f, false, false);
        }

        /**
         * 按钮用的通透材质：基色是按钮自己的面色（蓝、浅蓝、灰都行），
         * 只把不透明度降到六成左右，让底下的卡面透上来。
         *
         * <p>镜面高光、上白下黑的透镜边、贴地投影都跟药丸同一套，
         * 所以首页的主按钮、次按钮、筛选胶囊、搜索框看起来是同一种材质做的。</p>
         */
        public static Spec tone(int role, float alphaLight, float alphaDark) {
            return new Spec(role, role, alphaLight, alphaDark,
                    Tokens.Segmented.TONE_SPECULAR_LIGHT, Tokens.Segmented.TONE_SPECULAR_DARK,
                    Tokens.Segmented.PILL_RIM_LIGHT, Tokens.Segmented.PILL_RIM_DARK,
                    Tokens.Segmented.PILL_EDGE_LIGHT, Tokens.Segmented.PILL_EDGE_DARK,
                    Tokens.Glass.RIM_WIDTH_DP,
                    Tokens.Segmented.PILL_SHADOW_ALPHA,
                    Tokens.Segmented.PILL_SHADOW_SPREAD_DP, true, true);
        }
    }

    /**
     * 不做背景取样的玻璃：染色 + 镜面高光 + 透镜边 + 外投影。
     *
     * <p>为什么能省掉折射——它只用在分段控件的药丸上，药丸背后是轨道那层
     * {@code surface-container} 纯色。折射采样采到的就是同一个色值，采了等于没采；
     * 省掉还能免去录制整窗背景的几十毫秒与一块位图。</p>
     *
     * <p>那么玻璃感从哪来：<b>透</b>（染色只到六成，轨道从底下透上来）、
     * <b>亮</b>（顶部镜面渐层）、<b>厚</b>（一圈上白下黑的渐变描边，底边那道细暗线
     * 是整块玻璃看着有厚度的关键）。三者缺一，白底上就退化成一块白膏药。</p>
     *
     * <p>尺寸由 {@link #setBounds} 决定，每帧改 bounds 就能跟着弹簧移动。</p>
     */
    static final class Material extends Drawable {

        private final Context context;
        private final Spec spec;
        private final boolean dark;
        private final float radiusPx;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clip = new Path();
        private final RectF rect = new RectF();

        Material(Context context, float radiusDp, Spec spec) {
            this.context = context;
            this.spec = spec;
            this.dark = M3.dark(context);
            this.radiusPx = M3.dp(context, radiusDp);
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (b.width() <= 0 || b.height() <= 0) {
                return;
            }
            rect.set(b);
            float radius = Math.min(radiusPx, Math.min(b.width(), b.height()) / 2f);
            // 优先走 GPU 的倒角光学（AGSL）：高光跟着轮廓走、贴边压暗、边缘有细彩边，
            // 这三样是画渐变画不出来的。低版本或着色器建不起来时，下面还有分层画法兜底。
            int roleColor = M3.color(context, dark ? spec.baseRoleDark : spec.baseRoleLight);
            float tintAlpha = dark ? spec.tintDark : spec.tintLight;
            // 深色下，暗色底不能直接拿来当玻璃色——那样是一块实心深灰。
            // 真正的中性玻璃是「白色薄纱」叠在底色上；本身就是亮色的底（主按钮那种浅蓝）
            // 则保留自己的色相，只当一层有颜色的玻璃。
            if (dark && spec.autoVeil && luminance(roleColor) < 110f) {
                roleColor = Color.WHITE;
                tintAlpha = Math.min(tintAlpha, 0.09f);
            }
            if (spec.bezel
                    && GlassBezel.draw(canvas, context, rect, radius, dark, roleColor, tintAlpha)) {
                return;
            }
            // Skia 里画笔 alpha 会和着色器相乘。任何一步把 alpha 留成半透明再换着色器，
            // 整块玻璃就会按那个 alpha 一起变淡（蓝按钮会变成几乎看不见的淡影）。
            paint.setAlpha(255);
            clip.reset();
            clip.addRoundRect(rect, radius, radius, Path.Direction.CW);
            canvas.save();
            canvas.clipPath(clip);
            drawBody(canvas);
            drawGloss(canvas);
            canvas.restore();
            drawEdge(canvas, radius);
        }

        /**
         * 柔光：从顶沿往下铺满整块，先急后缓地衰减到透明。
         *
         * <p>面板那版高光只画到 55% 高度就截断，用在只有 40dp 高的药丸上，
         * 截断位置正好落在字形附近，看着像一道水平的接缝。这里铺满全高、
         * 中间加一个折点，衰减是一条连续的曲线。</p>
         */
        private void drawGloss(Canvas canvas) {
            float alpha = dark ? spec.specularDark : spec.specularLight;
            if (alpha <= 0f) {
                return;
            }
            paint.setAlpha(255);
            paint.setShader(new LinearGradient(rect.left, rect.top, rect.left, rect.bottom,
                    new int[]{M3.withAlpha(Color.WHITE, Math.min(1f, alpha * 1.9f)),
                            M3.withAlpha(Color.WHITE, alpha * 0.45f),
                            Color.TRANSPARENT},
                    new float[]{0f, 0.42f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawRect(rect, paint);
            paint.setShader(null);
        }

        /**
         * 玻璃体：一层竖直渐变，顶部比底部亮一档。
         *
         * <p>平板一块纯色在白底上永远像贴纸；玻璃的「透」是靠上下浓淡差看出来的——
         * 上沿迎着光更实，下沿透出轨道更多。三段 alpha 差得不多（1.18 / 1.0 / 0.78），
         * 但眼睛能立刻把这块面读成弧面而不是平面。</p>
         */
        private void drawBody(Canvas canvas) {
            int base = M3.color(context, dark ? spec.baseRoleDark : spec.baseRoleLight);
            float a = dark ? spec.tintDark : spec.tintLight;
            paint.setShader(new LinearGradient(rect.left, rect.top, rect.left, rect.bottom,
                    new int[]{M3.withAlpha(base, Math.min(1f, a * 1.18f)),
                            M3.withAlpha(base, a),
                            M3.withAlpha(base, Math.max(0f, a * 0.78f))},
                    new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawRect(rect, paint);
            paint.setShader(null);
        }

        /**
         * 透镜边：一圈描边，顶白、腰透、底黑。用一条渐变描边而不是「白环 + 黑发丝」两笔，
         * 圆角处的过渡才自然；浅底上那道白边负责受光，深底上反过来由暗线收边。
         */
        private void drawEdge(Canvas canvas, float radius) {
            float width = M3.dp(context, spec.rimWidthDp);
            RectF outline = new RectF(rect);
            outline.inset(width / 2f, width / 2f);
            float top = Math.min(1f, dark ? spec.rimDark : spec.rimLight);
            float bottom = Math.min(1f, dark ? spec.edgeDark : spec.edgeLight);
            paint.setShader(new LinearGradient(outline.left, outline.top,
                    outline.left, outline.bottom,
                    new int[]{M3.withAlpha(Color.WHITE, top),
                            Color.TRANSPARENT,
                            M3.withAlpha(Color.BLACK, bottom)},
                    new float[]{0f, 0.42f, 1f}, Shader.TileMode.CLAMP));
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(width);
            canvas.drawRoundRect(outline, radius, radius, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(null);
        }

        @Override
        public void setAlpha(int alpha) {
            // 同 Skin：材质整体不接 alpha，浓淡由 tint 决定
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            paint.setColorFilter(colorFilter);
            invalidateSelf();
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }

    /** 小控件玻璃：药丸、徽章这类没有背景可采样的表面 */
    public static Drawable material(Context context, float radiusDp, Spec spec) {
        return new Material(context, radiusDp, spec == null ? Spec.pill() : spec);
    }

    /**
     * 小面积<b>磨砂</b>材质：奶玻璃 + 一层噪点。
     *
     * <p>滑动控件静止的时候用这个。磨砂和液态的区别不在透明度，在<b>表面</b>：
     * 蚀过的玻璃有无数细小凹坑，光在上面散开；光滑的液态玻璃没有，反而会在边缘
     * 拉出锐利的高光。纯色背景上一块半透明白面有没有颗粒，就是「白卡」和「磨砂」
     * 的全部分界。</p>
     *
     * <p>颗粒单独铺一层而不是画进玻璃体：玻璃体的着色器会重算整块面，
     * 把噪点画进去会被它抹平。</p>
     */
    public static Drawable frosted(Context context, float radiusDp) {
        return frosted(context, radiusDp, Spec.frosted(M3.SURFACE_LOW, M3.SURFACE_HIGH));
    }

    /** 同上，材质参数由调用方给（滑动药丸要带选中色，不能用中性灰） */
    public static Drawable frosted(Context context, float radiusDp, Spec spec) {
        Drawable glass = material(context, radiusDp, spec);
        Drawable grain = new M3.GrainDrawable(context, radiusDp, M3.dark(context));
        return new android.graphics.drawable.LayerDrawable(new Drawable[]{glass, grain});
    }

    /** 小面积<b>液态</b>材质：薄纱 + 倒角高光，拿起来 / 拖拽时用 */
    public static Drawable liquid(Context context, float radiusDp) {
        return material(context, radiusDp, Spec.liquid(M3.SURFACE_LOW, M3.SURFACE_HIGH));
    }

    // ------------------------------------------------------------------ 材质层（Skin / Material 共用）

    /** 染色：保证玻璃上的正文对比度。基色由调用方给——深色里玻璃要比轨道亮一档才不是一块洞 */
    private static void drawTint(Canvas canvas, Paint paint, RectF rect, int baseColor,
                                 float alpha) {
        paint.setShader(null);
        paint.setColor(M3.withAlpha(baseColor, alpha));
        canvas.drawRect(rect, paint);
    }

    /** 顶部镜面高光：从边缘往下 55% 高度内衰减，模拟光从上方擦过玻璃表面 */
    private static void drawSpecular(Canvas canvas, Paint paint, RectF rect, boolean dark,
                                     float light, float darkAlpha) {
        float alpha = dark ? darkAlpha : light;
        if (alpha <= 0f) {
            return;
        }
        paint.setShader(new LinearGradient(rect.left, rect.top,
                rect.left, rect.top + rect.height() * 0.55f,
                M3.withAlpha(Color.WHITE, alpha), Color.TRANSPARENT, Shader.TileMode.CLAMP));
        canvas.drawRect(rect, paint);
        paint.setShader(null);
    }

    /** 轮廓环：上亮下暗，边缘才有“厚度” */
    private static void drawRim(Canvas canvas, Paint paint, RectF rect, float radius,
                                Context context, boolean dark, float widthDp,
                                float light, float darkAlpha) {
        float width = M3.dp(context, widthDp);
        float alpha = dark ? darkAlpha : light;
        RectF outline = new RectF(rect);
        outline.inset(width / 2f, width / 2f);
        paint.setShader(new LinearGradient(outline.left, outline.top,
                outline.left, outline.bottom,
                new int[]{M3.withAlpha(Color.WHITE, Math.min(1f, alpha * 1.6f)),
                        M3.withAlpha(Color.WHITE, alpha * 0.5f),
                        M3.withAlpha(Color.WHITE, 0.06f)},
                new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(width);
        canvas.drawRoundRect(outline, radius, radius, paint);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
    }
}
