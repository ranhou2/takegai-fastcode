package com.takegai.fastcode;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;

/**
 * Material 3 设计令牌与组件工厂。
 *
 * <p>这个类只做两件事：把 M3 的「颜色角色」翻成具体色值，把「形状 + 状态层」
 * 拼成可直接用的 Drawable。业务代码不再写十六进制、不再自己算圆角。</p>
 *
 * <p>规格取自 Material 3（material-components-android 的 tonal surface 方案）：
 * 页面底用 surface，卡片用 surface-container-low，按下的行升到 surface-container-high；
 * 主按钮 filled（primary / on-primary），次按钮 tonal（secondary-container），
 * 胶囊 selected 用 primary-container。深色不是把浅色反相，而是独立一套 tone 80/30 的令牌。</p>
 *
 * <p>零依赖：全部用 framework 的 GradientDrawable / RippleDrawable 现场拼，
 * 不引 material-components，精简版体积不受影响。</p>
 */
public final class M3 {

    // ---------------------------------------------------------------- 形状刻度
    // 数值来自令牌层的 shape scale；R_LG=20 / R_XS=8 是本应用卡片的刻度，
    // 与官方 16/28 之间取了一档折中，改这里之前先看 dist/设计系统令牌化.md。
    public static final float R_XS = Tokens.Shape.SMALL;
    public static final float R_SM = Tokens.Shape.MEDIUM;
    public static final float R_MD = Tokens.Shape.LARGE;
    public static final float R_LG = Tokens.Shape.CARD;
    public static final float R_XL = Tokens.Shape.EXTRA_LARGE;
    /** 胶囊：给足够大的半径，任何高度都会收成半圆 */
    public static final float R_PILL = Tokens.Shape.FULL;

    // ---------------------------------------------------------------- 颜色角色
    // 顺序必须与 Tokens.LIGHT / DARK 数组一致；两处都由 tools/gen_tokens.py 产出，
    // 改角色 = 改 tools/m3_tokens.json 再重跑脚本，不要在任何一个文件里手插。
    public static final int PRIMARY = 0;
    public static final int ON_PRIMARY = 1;
    public static final int PRIMARY_CONTAINER = 2;
    public static final int ON_PRIMARY_CONTAINER = 3;
    public static final int SECONDARY = 4;
    public static final int ON_SECONDARY = 5;
    public static final int SECONDARY_CONTAINER = 6;
    public static final int ON_SECONDARY_CONTAINER = 7;
    public static final int SURFACE = 8;
    public static final int SURFACE_LOWEST = 9;
    public static final int SURFACE_LOW = 10;
    public static final int SURFACE_CONTAINER = 11;
    public static final int SURFACE_HIGH = 12;
    public static final int SURFACE_HIGHEST = 13;
    public static final int ON_SURFACE = 14;
    public static final int ON_SURFACE_VARIANT = 15;
    public static final int OUTLINE = 16;
    public static final int OUTLINE_VARIANT = 17;
    public static final int ERROR = 18;
    // 以下 10 个角色此前缺失，M3 规范里有；补上后 snackbar / 反色提示 / 错误容器
    // 不用再自己拼十六进制，也避免了「深色下某一处忘了换色」。
    public static final int INVERSE_SURFACE = 19;
    public static final int INVERSE_ON_SURFACE = 20;
    public static final int INVERSE_PRIMARY = 21;
    public static final int SURFACE_DIM = 22;
    public static final int SURFACE_BRIGHT = 23;
    public static final int ON_ERROR = 24;
    public static final int ERROR_CONTAINER = 25;
    public static final int ON_ERROR_CONTAINER = 26;
    public static final int SCRIM = 27;
    /** 状态层用色（按下 / 聚焦时叠在容器上的那一层） */
    public static final int RIPPLE = 28;

    private M3() {
    }

    public static boolean dark(Context context) {
        return ThemeManager.isDark(context);
    }

    /**
     * 按角色取色；深浅色自动切换。
     *
     * <p>色值不在这里维护：全部来自 {@link Tokens}，而 Tokens 由 token 源生成。
     * 这样 XML（colors_generated.xml）与代码永远是同一份数据。</p>
     */
    public static int color(Context context, int role) {
        boolean dark = dark(context);
        // 壁纸取色：整页角色色统一走 WallpaperTint，开关关闭时原样返回
        return WallpaperTint.role(context, role, Tokens.role(dark, role), dark);
    }

    /** 无 Context 的角落（桌面小组件、通知小图）用；与 color(Context, role) 同源 */
    public static int color(boolean dark, int role) {
        return Tokens.role(dark, role);
    }


    public static int withAlpha(int color, float alpha) {
        float clamped = Math.max(0f, Math.min(1f, alpha));
        return (color & 0x00FFFFFF) | (Math.round(clamped * 255) << 24);
    }

    public static int ripple(Context context) {
        return color(context, RIPPLE);
    }

    public static int ink(Context context) {
        return color(context, ON_SURFACE);
    }

    public static int inkVariant(Context context) {
        return color(context, ON_SURFACE_VARIANT);
    }

    // ---------------------------------------------------------------- 形状工厂

    private static GradientDrawable shape(Context context, int fill, float radiusDp,
                                          int strokeWidthDp, int stroke) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(context, radiusDp));
        if (strokeWidthDp > 0) {
            drawable.setStroke(Math.max(1, Math.round(dp(context, strokeWidthDp))), stroke);
        }
        return drawable;
    }

    /** 纯色圆角块（无涟漪） */
    public static Drawable round(Context context, int fillRole, float radiusDp) {
        return shape(context, color(context, fillRole), radiusDp, 0, Color.TRANSPARENT);
    }

    /** 圆角块：1dp 描边 */
    public static Drawable roundOutlined(Context context, int fillRole, int strokeRole,
                                         float radiusDp) {
        return shape(context, color(context, fillRole), radiusDp, 1,
                color(context, strokeRole));
    }

    /**
     * 内容卡（V2 WhiteCard）：白 0.82 半透 + 顶部内高光，24dp 圆角，不描边。
     *
     * <p>和入口格的 {@link #frostedCard} 同源（都用 {@code Spec.frosted}），
     * 差别只在没有颗粒层与发丝边——设置页/取件码行的卡是「读」的，不是「拿」的。
     * 半透明让 #EFF1F8 的底色与极淡渐变从卡面透上来，白卡才不是一块贴纸。</p>
     */
    public static Drawable card(Context context, boolean clickable) {
        Drawable content;
        if (ThemeManager.getCardStyle(context) == ThemeManager.CARD_BLACK
                && ThemeManager.isDark(context)) {
            // 纯黑卡片：不透明 surface-container，没有玻璃高光和颗粒，
            // 就是一块干净的深色卡。浅色模式回退玻璃，避免深字深底看不清。
            content = round(context, SURFACE_CONTAINER, R_LG);
        } else {
            content = Glass.material(context, R_LG,
                    Glass.Spec.frosted(SURFACE_LOW, SURFACE_CONTAINER));
        }
        return clickable
                ? new RippleDrawable(ColorStateList.valueOf(ripple(context)), content, null)
                : content;
    }

    /**
     * 入口格子的磨砂底：奶白半透明 + 一层很弱的柔光。
     *
     * <p>静止态。不用倒角着色——磨砂面被蚀过，光被打散，既没有锐利亮边也没有彩边；
     * 那两样是「液态」的特征，只在拿起来的时候出现（{@link #liquidCard}）。</p>
     */
    public static Drawable frostedCard(Context context) {
        return cardGlass(context, Glass.Spec.frosted(SURFACE_LOW, SURFACE_CONTAINER), true);
    }

    /** 长按拿起来 / 开关打开时的液态底：薄纱 + 倒角高光 + 贴边色散 */
    public static Drawable liquidCard(Context context) {
        return cardGlass(context, Glass.Spec.entryLiquid(), false);
    }

    /**
     * 玻璃底。磨砂款再叠颗粒与一条 outline-variant 发丝边，
     * 半透明之后仍然看得出边界；液态款什么都不叠——
     * 灰描边会盖住玻璃自己的亮边，光滑的液态玻璃边界应由倒角高光来定义。
     *
     * @param grain true = 磨砂（颗粒 + 发丝边）；false = 液态（只有玻璃体）
     */
    private static Drawable cardGlass(Context context, Glass.Spec spec, boolean grain) {
        Drawable glass = Glass.material(context, R_LG, spec);
        Drawable content = glass;
        if (grain) {
            // 描边单独建一个 GradientDrawable：不能用 roundOutlined 传「透明」当填充，
            // 那里的第一个参数是颜色 role 而不是 ARGB，0 会被解析成默认色（整块变蓝）
            android.graphics.drawable.GradientDrawable outline =
                    new android.graphics.drawable.GradientDrawable();
            outline.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
            outline.setCornerRadius(dp(context, R_LG));
            outline.setColor(Color.TRANSPARENT);
            outline.setStroke(Math.max(1, Math.round(dp(context, 0.8f))),
                    color(context, OUTLINE_VARIANT));
            // 磨砂 vs 液态的分界就在这层颗粒：磨过的面是有细砂感的，光滑面没有
            content = new android.graphics.drawable.LayerDrawable(new Drawable[]{
                    glass, new GrainDrawable(context, R_LG, dark(context)), outline});
        }
        return new RippleDrawable(ColorStateList.valueOf(ripple(context)), content, null);
    }

    /**
     * 磨砂的颗粒层：一张 96×96 的白噪点位图平铺，透明度极低。
     *
     * <p>玻璃被蚀过之后表面是无数细小的凹坑，光在上面散开——在纯色页面背景上，
     * 这一点颗粒正是「磨砂」和「白卡」的全部区别。图案只生成一次并缓存，
     * 平铺由 BitmapShader 完成，每帧成本就是一次 drawRoundRect。</p>
     */
    static final class GrainDrawable extends Drawable {

        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float radiusPx;

        GrainDrawable(Context context, float radiusDp, boolean dark) {
            radiusPx = dp(context, radiusDp);
            paint.setShader(new android.graphics.BitmapShader(tile(dark),
                    Shader.TileMode.REPEAT, Shader.TileMode.REPEAT));
        }

        /**
         * 颗粒贴图，深浅各缓存一张。
         *
         * <p>以前只有一张静态 tile，先渲染深色再切浅色时颗粒仍是白噪点——
         * 白底上那层几乎透明的白点等于没有，磨砂就消失了。分两张是必须的。</p>
         */
        private static synchronized android.graphics.Bitmap tile(boolean dark) {
            android.graphics.Bitmap cached = dark ? tileDark : tileLight;
            if (cached != null) {
                return cached;
            }
            int size = 96;
            android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(
                    size, size, android.graphics.Bitmap.Config.ARGB_8888);
            int[] pixels = new int[size * size];
            java.util.Random random = new java.util.Random(7);
            // 深色下颗粒要更亮一点才看得见（白噪点叠在深底上才显形）
            int base = dark ? 255 : 0;
            for (int i = 0; i < pixels.length; i++) {
                int v = random.nextInt(100);
                int alpha = v < 55 ? 0 : (dark ? 10 : 7);
                pixels[i] = (alpha << 24) | (base << 16) | (base << 8) | base;
            }
            bitmap.setPixels(pixels, 0, size, 0, 0, size, size);
            if (dark) {
                tileDark = bitmap;
            } else {
                tileLight = bitmap;
            }
            return bitmap;
        }

        @Override
        public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            if (bounds.isEmpty()) {
                return;
            }
            canvas.drawRoundRect(bounds.left, bounds.top, bounds.right, bounds.bottom,
                    radiusPx, radiusPx, paint);
        }

        @Override
        public void setAlpha(int alpha) {
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
        }

        @Override
        public int getOpacity() {
            return android.graphics.PixelFormat.TRANSLUCENT;
        }
    }

    private static android.graphics.Bitmap tileLight;
    private static android.graphics.Bitmap tileDark;

    /** 不透明的浮层卡（弹窗 / 首启说明） */
    public static Drawable floatingCard(Context context) {
        return roundOutlined(context, SURFACE_LOW, OUTLINE_VARIANT, R_XL);
    }


    /**
     * 通透按钮底：面色只到六成上下，底下的卡面透上来；上沿受光、下沿收边、贴地一层淡影。
     *
     * <p>按钮和分段药丸用同一份材质（{@link Glass} 的小控件版），所以首页主按钮、
     * 次按钮、筛选胶囊、搜索框看着是「同一种玻璃」。卡片仍是不透明的——
     * 通透的只是浮在卡面上的控件，透出来的正是卡面本身的颜色。</p>
     *
     * <p>为什么不用渐变 shape：GradientDrawable 的描边只能是一色，画不出
     * 「上白下黑」的透镜边，也画不出顶部的镜面高光——那两层才是玻璃感所在。</p>
     */
    private static Drawable glassTone(Context context, int role, float alphaLight,
                                      float alphaDark, float radiusDp) {
        return Glass.material(context, radiusDp,
                Glass.Spec.tone(role, alphaLight, alphaDark));
    }

    /**
     * 任意面色 + 任意圆角的通透块（不带动效层）。
     *
     * <p>给没有专用工厂的按钮用：比如首页的加号钮、禁用态的主按钮。
     * 以前它们写 {@code round(...)} 是实心块，放在一片玻璃按钮里就像贴了张纸。</p>
     */
    public static Drawable glassSurface(Context context, int role, float radiusDp) {
        return glassTone(context, role, Tokens.Segmented.TONE_CHIP_LIGHT,
                Tokens.Segmented.TONE_CHIP_DARK, radiusDp);
    }


    /** 通透底 + 涟漪（涟漪颜色跟着明暗走） */
    private static Drawable glassTone(Context context, int role, float alphaLight,
                                      float alphaDark, float radiusDp, int rippleColor) {
        return new RippleDrawable(ColorStateList.valueOf(rippleColor),
                glassTone(context, role, alphaLight, alphaDark, radiusDp), null);
    }

    /**
     * 悬浮玻璃件（V2 GlassFloat）：白 0.62 + 1px 白描边。
     * 用于搜索框、分段器容器、齿轮 / 返回键 / 加号这类圆钮——
     * 玻璃感集中在这里，内容卡保持接近纯白。
     */
    public static Drawable glassFloat(Context context, float radiusDp, boolean ripple) {
        Drawable glass = glassTone(context, SURFACE_LOWEST,
                Tokens.Segmented.TONE_FLOAT_LIGHT, Tokens.Segmented.TONE_FLOAT_DARK,
                radiusDp);
        android.graphics.drawable.GradientDrawable stroke =
                new android.graphics.drawable.GradientDrawable();
        stroke.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        stroke.setCornerRadius(dp(context, radiusDp));
        stroke.setColor(Color.TRANSPARENT);
        boolean dark = dark(context);
        stroke.setStroke(Math.max(1, Math.round(dp(context, 0.8f))),
                dark ? 0x33FFFFFF : 0xB3FFFFFF);
        Drawable content = new android.graphics.drawable.LayerDrawable(
                new Drawable[]{glass, stroke});
        return ripple
                ? new RippleDrawable(ColorStateList.valueOf(ripple(context)), content, null)
                : content;
    }

    /**
     * 分段控件的轨道：视觉上要比所在卡片「低一层」，药丸才浮得起来。
     *
     * <p>原先浅色下也用玻璃浮层（白 0.62 + 白描边）——那套只在灰底页面上成立：
     * 搜索框坐在页面底色上，看得出来；轨道坐在纯白卡片里，白叠白等于没有轨道，
     * 只剩下三行文字和一个几乎看不见的药丸，用户根本认不出这是个三选一。
     * 现在两个明暗都从令牌取色：浅色用比白卡深一档的容器色，深色用比深卡亮一档的
     * 高档面，药丸（奶玻璃）在两个主题下都能浮起来。</p>
     */
    public static Drawable segmentedTrack(Context context, float radiusDp) {
        boolean dark = dark(context);
        android.graphics.drawable.GradientDrawable track =
                new android.graphics.drawable.GradientDrawable();
        track.setShape(android.graphics.drawable.GradientDrawable.RECTANGLE);
        track.setCornerRadius(dp(context, radiusDp));
        // 两个明暗都从令牌取：浅色比白卡深一档，深色比深卡亮一档，药丸才有「浮起来」的层次。
        // 不要写死半透明白——浅色下白叠白整条轨道会消失，深色下又会亮成一条灰杠。
        track.setColor(color(context, dark ? SURFACE_HIGH : SURFACE_CONTAINER));
        track.setStroke(Math.max(1, Math.round(dp(context, 1f))),
                color(context, OUTLINE_VARIANT));
        return track;
    }

    /**
     * mochi 的字阶行高：按「居中分配」给定档位的行高，让文字和旁边的图标、
     * 开关、「›」在同一条线上。代码里动态创建的 TextView 调用这一处，
     * 布局里走 @dimen/ts_line_xxx，两者同源于 m3_tokens.json。
     *
     * <p><b>算法必须和 XML 的 android:lineHeight 完全一致</b>：TextView.setLineHeight()
     * 内部就是 {@code setLineSpacing(行高 - 字体自身行高, 1f)}。早先这里写成
     * {@code setLineSpacing(0f, 行高/字号)}——倍数是乘在「字体自身行高」上的，而中文字体
     * 自身行高约 1.35em（17sp 实测 fm 高 46px），于是 14sp 正文被撑到 54px 一行，
     * 比布局里同字号文本（40px）松三分之一；四处又用 1.25 的倍数手工往回压，越改越
     * 对不齐。改成同一种加法以后，动态文本和布局文本的行盒逐像素相同。</p>
     *
     * <p>另外：令牌行高小于字体自身高度时（22sp 标题给 28sp 行高），TextView 不会把
     * 行盒压到字体下面去，实际就是字体高度——这一点 XML 和这里表现一致，无需额外处理。</p>
     *
     * <p><b>和布局的唯一差别</b>：{@code android:lineHeight} 是 API 28+ 的属性，minSdk 21
     * 意味着 Android 5–8 上系统会忽略它，那几档纯 XML 文本的行距退回字体自带行高
     * （14sp 约紧 1–2sp，不裁字）。这个方法用的是 setLineSpacing，所有版本都生效，
     * 所以动态文本在旧系统上反而比布局文本更贴近设计稿。要彻底消除差异只能把 minSdk
     * 提到 28——代价是不再支持 Android 5–8，不值得为 1–2sp 付这个钱。</p>
     */
    public static void applyLineHeight(android.widget.TextView view) {
        if (view == null) {
            return;
        }
        android.util.DisplayMetrics dm = view.getResources().getDisplayMetrics();
        if (dm.scaledDensity <= 0f) {
            return;
        }
        float sp = view.getTextSize() / dm.scaledDensity;
        float lineSp = lineHeightFor(sp);
        if (lineSp <= 0f) {
            return;
        }
        android.graphics.Paint.FontMetricsInt fm = view.getPaint().getFontMetricsInt();
        int linePx = Math.round(lineSp * dm.scaledDensity);
        view.setLineSpacing(linePx - (fm.bottom - fm.top), 1f);
    }

    /** 字号 -> 行高（与 m3_tokens.json typeScale 的 line 一致） */
    private static float lineHeightFor(float sp) {
        if (sp <= 10.5f) {
            return 14;
        }
        if (sp <= 12.5f) {
            return 16;
        }
        if (sp <= 13.5f) {
            return 18;
        }
        if (sp <= 15f) {
            return 20;
        }
        if (sp <= 17.5f) {
            return 22;
        }
        if (sp <= 20f) {
            return 24;
        }
        if (sp <= 25f) {
            return 28;
        }
        if (sp <= 30f) {
            return 36;
        }
        return 41;
    }

    /** Filled Button：primary + on-primary，胶囊形 */
    public static Drawable filledButton(Context context) {
        // V2：主按钮 = 主蓝实色胶囊。按压反馈 = MochiPress 的放大 + 手指处高光，
        // 不再叠 ripple——mochi v0.3.0 的按钮没有状态层，两层反馈叠着会糊。
        return round(context, PRIMARY, R_PILL);
    }

    /** Filled Tonal Button：secondary-container + on-secondary-container */
    public static Drawable tonalButton(Context context) {
        // V2：次按钮 = #F1F3F9 灰胶囊实色，按压反馈交给 MochiPress（同 mochi，无 ripple）
        return round(context, SECONDARY_CONTAINER, R_PILL);
    }

    /** Outlined Button：透明底 + 1dp outline */
    public static Drawable outlinedButton(Context context) {
        Drawable content = shape(context, Color.TRANSPARENT, R_PILL, 1,
                color(context, OUTLINE));
        return new RippleDrawable(ColorStateList.valueOf(ripple(context)), content, null);
    }

    /** 圆形图标按钮：surface-container 底 + 涟漪 */
    public static Drawable circleButton(Context context) {
        // V2：齿轮 / 返回键 / 加号 = 白玻璃圆钮，按压反馈交给 MochiPress
        return glassFloat(context, R_PILL, false);
    }

    /** 分组标题旁的小文字按钮（收起 / 全部）的背景：透明 + 涟漪 */
    public static Drawable textButton(Context context) {
        GradientDrawable content = new GradientDrawable();
        content.setShape(GradientDrawable.RECTANGLE);
        content.setColor(Color.TRANSPARENT);
        content.setCornerRadius(dp(context, R_PILL));
        return new RippleDrawable(ColorStateList.valueOf(ripple(context)), content, null);
    }


    /**
     * 胶囊（assist / filter chip）。
     *
     * <p>选中：primary-container 底 + on-primary-container 字，不描边；
     * 未选中：surface-container 底 + on-surface-variant 字。两种状态都留 8dp 内边距，
     * 触摸高度由调用方保证 ≥ 40dp（M3 建议 48dp，首页三个次操作取 40dp 保持紧凑）。</p>
     */
    public static Drawable chip(Context context, boolean selected) {
        // 底色用 surface-high：半透明后要跟页面底色差出可见的一档，
        // 用 surface-container 在浅色页上几乎看不见（透明会把差值一起抹掉）
        return glassTone(context, selected ? PRIMARY_CONTAINER : SURFACE_HIGH,
                Tokens.Segmented.TONE_CHIP_LIGHT, Tokens.Segmented.TONE_CHIP_DARK,
                R_PILL, ripple(context));
    }


    /** 设置入口 / 列表行前面的图标磁贴 */
    public static Drawable iconTile(Context context, boolean selected) {
        // 选中态原来是 2dp primary 描边，现在描边换成透镜边，靠「更亮 + 更实」区分
        return glassTone(context, PRIMARY_CONTAINER,
                selected ? 0.78f : Tokens.Segmented.TONE_CHIP_LIGHT,
                selected ? 0.74f : Tokens.Segmented.TONE_CHIP_DARK, R_SM);
    }

    /** 地址标签（家 / 公司）：小圆角，低调一档 */
    public static Drawable tag(Context context) {
        return glassTone(context, PRIMARY_CONTAINER, Tokens.Segmented.TONE_CHIP_LIGHT,
                Tokens.Segmented.TONE_CHIP_DARK, Tokens.Shape.TAG);
    }

    /** 状态徽章：强态用 primary 实心，弱态用 primary-container */
    public static Drawable badge(Context context, boolean strong) {
        return glassTone(context, strong ? PRIMARY : PRIMARY_CONTAINER,
                Tokens.Segmented.TONE_CHIP_LIGHT, Tokens.Segmented.TONE_CHIP_DARK, R_PILL);
    }

    /** 搜索框：surface-container 实底，无描边 */
    public static Drawable searchField(Context context) {
        // V2：搜索框 = 悬浮玻璃胶囊（白 0.62 + 白描边）
        return glassFloat(context, R_PILL, false);
    }

    /** 输入框（弹窗里）：surface-container + 1dp outline */
    public static Drawable input(Context context) {
        return shape(context, color(context, SURFACE_CONTAINER), R_SM, 1,
                color(context, OUTLINE_VARIANT));
    }

    /** 1dp 分隔线（列表行之间，左右留 16dp 由布局给） */
    public static Drawable divider(Context context) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setColor(color(context, OUTLINE_VARIANT));
        return drawable;
    }

    // ---------------------------------------------------------------- 控件底

    /** 弹窗 / PopupMenu 的底：surface-low + 卡片档圆角 */
    public static Drawable menu(Context context) {
        return shape(context, color(context, SURFACE_LOW), R_LG, 1,
                color(context, OUTLINE_VARIANT));
    }

    public static float dp(Context context, float value) {
        return value * context.getResources().getDisplayMetrics().density;
    }

    public static int dpi(Context context, float value) {
        return Math.round(dp(context, value));
    }

    /**
     * 单选控件的「选中勾」：把 check 拼进文本流，而不是用 compound drawable。
     *
     * <p>{@code gravity="center"} 的 TextView 里，compound drawable 会被摆到内容区
     * 最左边，文字却单独居中——两者之间空出一大截，截图上就是一枚游离的符号。
     * 用 ImageSpan 塞进文本后，勾和选项作为一个整体居中，才是 M3 分段控件的长相。
     * 未选中时插同宽的透明勾占位，切换选项时文字不会左右横跳。</p>
     *
     * <p>标签原文记在 {@code R.id.tag_choice_label} 上：勾是拼进文本的，
     * 上色/换肤会重复调用，不能再从 {@code getText()} 里取（会把上一枚勾当标签）。</p>
     */
    public static void applyChoice(android.widget.TextView view, boolean selected, int checkColor) {
        if (view == null) {
            return;
        }
        Object stored = view.getTag(R.id.tag_choice_label);
        CharSequence label = stored instanceof CharSequence
                ? (CharSequence) stored : view.getText();
        if (!(stored instanceof CharSequence)) {
            if (label == null) {
                return;
            }
            view.setTag(R.id.tag_choice_label, label);
        }
        int size = dpi(view.getContext(), 13f);
        Drawable check = M3Icons.tinted(view.getContext(), M3Icons.CHECK,
                selected ? checkColor : Color.TRANSPARENT);
        check.setBounds(0, 0, size, size);
        android.text.SpannableStringBuilder text =
                new android.text.SpannableStringBuilder(" ");
        text.setSpan(new android.text.style.ImageSpan(check), 0, 1,
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        // 不换行空格当间距：勾和文字之间留 4~5dp，比" "稳定（不会被两端对齐拉开）
        text.append('\u00A0').append(label);
        view.setText(text);
    }
}
