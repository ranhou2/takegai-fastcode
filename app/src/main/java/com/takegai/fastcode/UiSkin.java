package com.takegai.fastcode;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.view.View;
import android.view.Window;

/**
 * 皮肤门面：所有「按风格 / 深浅色取一个背景」的调用都从这里走。
 *
 * <p>3.3 起内部整体切到 Material 3 令牌（{@link M3}）。三个界面风格不再是三套
 * 完全不同的视觉，而是同一套 M3 语义色的三种底色变体：</p>
 * <ul>
 *   <li>青简（FLAT）：surface 实色底，白卡，最接近设计板</li>
 *   <li>雾青（GLASS）：极淡冷色渐变底，白卡，留一点点层次</li>
 *   <li>素白（PAPER）：更亮的灰白底，白卡 + 明确描边</li>
 * </ul>
 *
 * <p>方法签名保持原样，首页 / 设置 / 二级页 / 弹窗上百处调用不用改；
 * 以后要调圆角或状态层，只改 {@link M3} 一处。</p>
 */
public final class UiSkin {

    private UiSkin() {
    }

    /**
     * 页面背景。
     *
     * <p>优先用用户选的自定义壁纸（{@link CustomWallpaper}）；没设置时按风格铺底色。
     * 「壁纸取色」已在 M3.color(context, role) 里统一处理，与这里互不干扰。</p>
     */
    public static Drawable root(Context context, int style, boolean dark) {
        Drawable wallpaper = CustomWallpaper.pageBackground(context, dark);
        if (wallpaper != null) {
            return wallpaper;
        }
        if (style == ThemeManager.UI_GLASS) {
            // 极淡冷色渐变：surface-low 收向 surface，替掉旧的 mint 两组手调色
            return vertical(context, M3.color(context, M3.SURFACE_LOW),
                    M3.color(context, M3.SURFACE));
        }
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setColor(M3.color(context, M3.SURFACE));
        return drawable;
    }

    private static Drawable vertical(Context context, int top, int bottom) {
        GradientDrawable drawable = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{top, bottom});
        drawable.setShape(GradientDrawable.RECTANGLE);
        return drawable;
    }

    /** 卡片 / 列表行：M3 surface-container-low + 20dp 圆角 + 1dp 描边 */
    public static Drawable card(Context context, int style, boolean dark, boolean stacked) {
        return M3.card(context, true);
    }

    /** 底部「设置」胶囊 / 风格选择条：tonal 底 */
    public static Drawable pill(Context context, int style, boolean dark) {
        return M3.tonalButton(context);
    }

    /** 主操作按钮：Filled Button（primary 实心 + 白字） */
    public static Drawable primaryPill(Context context, boolean dark) {
        return M3.filledButton(context);
    }


    /**
     * 状态栏该用的颜色 = 页面 root 背景顶部那一格的颜色。
     * 雾青（GLASS）的页面是 SURFACE_LOW（白）渐变到 surface，状态栏若用
     * surface 就会差一档灰；其它风格 root 顶就是 surface。
     */
    public static int barColor(Context context, int style, boolean dark) {
        // 状态栏跟页面顶端那一格同色，避免出现第三条色带
        return M3.color(context, style == ThemeManager.UI_GLASS
                ? M3.SURFACE_LOW : M3.SURFACE);
    }

    /**
     * 状态栏 / 导航栏跟着页面底色走。
     *
     * <p>M3 里系统栏就是 surface 的延伸，不该出现第三种颜色；深色下把图标切成浅色。</p>
     */
    public static void applySystemBars(Activity activity, int style, boolean dark) {
        Window window = activity.getWindow();
        if (window == null) {
            return;
        }
        // 自定义壁纸：状态栏透明，让首页 root 的壁纸一直铺到屏幕顶端。
        // Home 的 root 已经有 statusBarHeight 的 padding，内容不会被状态栏压住。
        // 没壁纸时还是原来的 surface 纯色带。
        boolean wallpaper = CustomWallpaper.isShown(activity);
        int surface = barColor(activity, style, dark);
        window.setStatusBarColor(wallpaper ? android.graphics.Color.TRANSPARENT : surface);
        // 底部导航沉浸式：导航栏透明、内容铺到手势条后面，页面自己按 insets
        // 补底部安全区，避免深色页底部出现一条浅色带
        window.setNavigationBarColor(android.graphics.Color.TRANSPARENT);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            // 系统默认会给透明导航栏加对比度蒙层：浅色页面下小白条区域会变成一条白带，
            // 壁纸 / 渐变底就断在底部。关掉后手势条直接压在页面背景上
            window.setNavigationBarContrastEnforced(false);
            window.setStatusBarContrastEnforced(false);
        }

        View decor = window.getDecorView();
        int barFlags = decor.getSystemUiVisibility()
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
        if (wallpaper) {
            // 旧系统上让内容真正铺到状态栏后面；Android 15+ 本来就强制 edge-to-edge，
            // 这两个位已经是 no-op，留着不影响
            barFlags |= View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE;
        } else {
            barFlags &= ~(View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        }
        decor.setSystemUiVisibility(barFlags);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            int flags = decor.getSystemUiVisibility();
            if (dark) {
                flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            } else {
                flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                if (dark) {
                    flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                } else {
                    flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                }
            }
            decor.setSystemUiVisibility(flags);
        }
    }

    /**
     * 胶囊（筛选 / 分段 / 天数选择）。
     *
     * <p>选中态从「实心主色」改成 M3 的 primary-container：一眼能看出选中，
     * 又不至于一屏里出现七八个实心蓝块。字色配套见 {@code chipInk()}。</p>
     */
    public static Drawable chip(Context context, boolean selected, boolean dark) {
        return M3.chip(context, selected);
    }

    /** 状态徽章：强态 primary 实心，弱态 primary-container */
    public static Drawable badge(Context context, boolean strong, boolean dark) {
        return M3.badge(context, strong);
    }


    /** 图标选择方块 */
    public static Drawable iconTile(Context context, boolean selected, boolean dark) {
        return M3.iconTile(context, selected);
    }

    /** 地址标签（家 / 公司） */
    public static Drawable tag(Context context, boolean dark) {
        return M3.tag(context);
    }


    /**
     * 小红书图标：运行时画，不放 PNG。
     *
     * <p>这是刻意的取舍——1.21 之后新增的第一张二进制资源就是它，而 1.22 起在部分机器上
     * 装不上。把这张图改成代码画，APK 里就不再新增任何图片文件，变量只剩代码与字符串。</p>
     */
    public static Drawable xhsIcon(Context context) {
        return new android.graphics.drawable.BitmapDrawable(context.getResources(), xhsBitmap(context));
    }

    /** 同一张图，给桌面小组件用（RemoteViews 只能塞 Bitmap） */
    public static android.graphics.Bitmap xhsBitmap(Context context) {
        int size = Math.round(M3.dp(context, 48));
        android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(
                size, size, android.graphics.Bitmap.Config.ARGB_8888);
        android.graphics.Canvas canvas = new android.graphics.Canvas(bitmap);
        android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        paint.setColor(0xFFFF2442);
        // 正圆，与「我的入口」里其余纯色圆形品牌图标统一形状
        canvas.drawCircle(size / 2f, size / 2f, size / 2f, paint);
        paint.setColor(0xFFFFFFFF);
        paint.setTextSize(size * 0.56f);
        paint.setTextAlign(android.graphics.Paint.Align.CENTER);
        paint.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        android.graphics.Paint.FontMetrics fm = paint.getFontMetrics();
        float baseline = size / 2f - (fm.ascent + fm.descent) / 2f;
        canvas.drawText("书", size / 2f, baseline, paint);
        return bitmap;
    }

    /** 兼容旧调用：某些页面还会自己拼一个圆角块 */
    public static Drawable round(Context context, int color, float radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.RECTANGLE);
        drawable.setColor(color);
        drawable.setCornerRadius(M3.dp(context, radiusDp));
        return drawable;
    }

    /** 兼容旧调用：带涟漪的圆角块 */
    public static Drawable ripple(Context context, int color, float radiusDp, int rippleColor) {
        Drawable content = round(context, color, radiusDp);
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, null);
    }
}
