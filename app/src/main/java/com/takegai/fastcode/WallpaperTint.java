package com.takegai.fastcode;

import android.app.WallpaperManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.os.Build;

/**
 * 壁纸动态取色：从系统壁纸取一个种子色，把整套 M3 角色色往这个色相上带，
 * 得到「全局跟壁纸走」的配色，而不是只给背景染一层。
 *
 * <p>取色思路对齐 Monet：先找出壁纸上真正占面积的主色（色相直方图 + 面积/饱和度
 * 加权，再在胜出的色相附近求平均），而不是只挑最艳的像素；如果壁纸本身没有明显色彩，
 * 就返回 0，整套配色保持原样，不强行上色。</p>
 *
 * <p>上色时保持每个角色原来的明度（V）不变，只换色相、按角色分档调整饱和度：
 * 表面几乎中性（只带一点色相），容器是低饱和的浅色，主色 / 强调色才明显着色。
 * 这样页面不会被壁纸染成一块亮色底，按钮、选中态、开关这些「强调」位置才显出色相，
 * 就是 M3 / Monet 的观感。</p>
 *
 * <p>取色优先级：
 * <ol>
 *   <li>Android 8.1+ 的 {@link WallpaperManager#getWallpaperColors}（系统已算好的主色）</li>
 *   <li>退到把壁纸缩成 64×64 采样，用色相直方图找主色</li>
 * </ol>
 * 都拿不到时返回 0，不改变现有观感。</p>
 */
public final class WallpaperTint {

    private static Integer cachedSeed;
    private static boolean cached = false;

    /**
     * 角色色缓存：同一份（明暗 + 壁纸种子）下，29 个角色最多各算一次。
     *
     * <p>玻璃卡片的 {@code draw()} 每帧都要取好几次角色色，没缓存时每次都做
     * 两次 HSV 转换、建两个 float[3]——列表一滚动就是每帧上百次小对象分配。
     * 这里把结果按「明暗 | 开关 | 种子色」做键缓存；种子色本身已经是内存缓存，
     * 所以键的计算不碰磁盘。</p>
     */
    private static int roleKey = Integer.MIN_VALUE;
    private static final int[] roleCache = new int[Tokens.ROLE_COUNT];
    /** 当前键下的壁纸种子色 HSV，避免每个角色都重算一遍 */
    private static final float[] seedHsv = new float[3];

    private WallpaperTint() {
    }

    /** 换壁纸 / 切换开关后丢缓存，下次取色重新算 */
    public static void clearCache() {
        cachedSeed = null;
        cached = false;
        roleKey = Integer.MIN_VALUE;
    }

    /**
     * 按壁纸种子色改写一个角色色。关闭开关、取不到壁纸或角色属于中性文字时原样返回。
     *
     * @param base 该角色在当前明暗下的原始颜色（可能带 alpha）
     */
    public static int role(Context context, int role, int base, boolean dark) {
        if (!ThemeManager.isWallpaperTint(context)) {
            return base;
        }
        int seed = seed(context);
        if (seed == 0) {
            return base;
        }
        int key = (dark ? 1 : 0) | (seed << 1);
        if (key != roleKey) {
            roleKey = key;
            Color.colorToHSV(seed, seedHsv);
            for (int i = 0; i < roleCache.length; i++) {
                roleCache[i] = Integer.MIN_VALUE;
            }
        }
        if (role >= 0 && role < roleCache.length && roleCache[role] != Integer.MIN_VALUE) {
            return roleCache[role];
        }

        float seedHue = seedHsv[0];
        float seedSat = seedHsv[1];
        float seedVal = seedHsv[2];

        float[] hsv = new float[3];
        Color.colorToHSV(base, hsv);
        int alpha = Color.alpha(base);

        if (isSurface(role)) {
            // 表面几乎中性：只保留一点壁纸色相，页面不会再被染成一块亮色底
            boolean raised = role == M3.SURFACE_CONTAINER
                    || role == M3.SURFACE_HIGH || role == M3.SURFACE_HIGHEST;
            hsv[0] = seedHue;
            hsv[1] = clamp(seedSat * (raised ? 0.16f : 0.10f),
                    raised ? (dark ? 0.025f : 0.02f) : (dark ? 0.015f : 0.012f),
                    raised ? (dark ? 0.08f : 0.06f) : (dark ? 0.05f : 0.045f));
        } else if (role == M3.PRIMARY_CONTAINER) {
            // 容器：能看出色相，但仍是一块浅色底
            hsv[0] = seedHue;
            hsv[1] = clamp(seedSat * 0.4f, 0.06f, 0.14f);
        } else if (role == M3.SECONDARY_CONTAINER) {
            hsv[0] = seedHue;
            hsv[1] = clamp(seedSat * 0.3f, 0.03f, 0.09f);
        } else if (role == M3.PRIMARY) {
            // 主色：饱和度封顶，亮度也跟着壁纸走——深色壁纸不会再被拉成荧光浅蓝
            hsv[0] = seedHue;
            hsv[1] = clamp(seedSat * 0.6f, 0.32f, 0.55f);
            hsv[2] = dark
                    ? clamp(0.70f + seedVal * 0.18f, 0.72f, 0.88f)
                    : clamp(0.48f + seedVal * 0.30f, 0.55f, 0.72f);
        } else if (role == M3.INVERSE_PRIMARY) {
            // 反色主色用在反色表面上，明暗和主题相反
            hsv[0] = seedHue;
            hsv[1] = clamp(seedSat * 0.55f, 0.30f, 0.55f);
            hsv[2] = dark ? 0.55f : 0.85f;
        } else if (role == M3.SECONDARY) {
            hsv[0] = seedHue;
            hsv[1] = clamp(seedSat * 0.35f, 0.14f, 0.30f);
        } else if (role == M3.OUTLINE || role == M3.OUTLINE_VARIANT) {
            hsv[0] = seedHue;
            hsv[1] = clamp(seedSat * 0.12f, 0.015f, 0.05f);
        }
        // 其余（on-surface / error / scrim 等）保持原样：正文和错误色不能被壁纸带跑

        int out = Color.HSVToColor(hsv);
        out = (out & 0x00FFFFFF) | (alpha << 24);
        if (role >= 0 && role < roleCache.length) {
            roleCache[role] = out;
        }
        return out;
    }

    private static boolean isSurface(int role) {
        switch (role) {
            case M3.SURFACE:
            case M3.SURFACE_LOWEST:
            case M3.SURFACE_LOW:
            case M3.SURFACE_CONTAINER:
            case M3.SURFACE_HIGH:
            case M3.SURFACE_HIGHEST:
            case M3.SURFACE_DIM:
            case M3.SURFACE_BRIGHT:
            case M3.INVERSE_SURFACE:
                return true;
            default:
                return false;
        }
    }

    /**
     * 壁纸主色。返回 0 表示取不到或壁纸没有明显色彩。
     * 结果在内存里缓存，避免每次取色都解一次壁纸。
     */
    public static int seed(Context context) {
        if (cached) {
            return cachedSeed == null ? 0 : cachedSeed;
        }
        cached = true;
        cachedSeed = null;
        int seed = 0;
        int wc = 0;
        int sampled = 0;
        WallpaperManager wm = null;
        try {
            wm = WallpaperManager.getInstance(context);
            if (wm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                wc = fromWallpaperColors(wm.getWallpaperColors(WallpaperManager.FLAG_SYSTEM));
            }
        } catch (Throwable ignored) {
            // 某些 ROM 在取系统取色结果时会抛，继续试自己采样
        }
        seed = wc;
        if (seed == 0 && wm != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            try {
                sampled = sampleFromBitmap(wm.getDrawable());
            } catch (Throwable ignored) {
                // 壁纸图较大 / ROM 限制时 getDrawable 可能失败，取不到就当没开
            }
            seed = sampled;
        }
        cachedSeed = seed == 0 ? null : seed;
        return seed;
    }

    /**
     * 系统取色结果：优先用 primary（系统认定的壁纸主色），
     * 只有它偏灰 / 太暗时才退到 secondary、tertiary 里挑最有色彩的那个。
     */
    private static int fromWallpaperColors(android.app.WallpaperColors colors) {
        if (colors == null) {
            return 0;
        }
        float[] hsv = new float[3];
        android.graphics.Color primary = colors.getPrimaryColor();
        if (primary != null) {
            int argb = primary.toArgb();
            Color.colorToHSV(argb, hsv);
            if (hsv[2] >= 0.12f && hsv[1] >= 0.10f) {
                return argb;
            }
        }
        android.graphics.Color[] candidates = new android.graphics.Color[]{
                colors.getSecondaryColor(), colors.getTertiaryColor()};
        int best = 0;
        float bestScore = 0f;
        for (android.graphics.Color candidate : candidates) {
            if (candidate == null) {
                continue;
            }
            int argb = candidate.toArgb();
            Color.colorToHSV(argb, hsv);
            if (hsv[2] < 0.12f || hsv[1] < 0.08f) {
                continue;
            }
            float score = hsv[1] * (0.3f + 0.7f * hsv[2]);
            if (score > bestScore) {
                bestScore = score;
                best = argb;
            }
        }
        return best;
    }

    /**
     * 壁纸缩到 64×64 后找主色：先按色相分 24 个桶投票（面积 + 饱和度加权），
     * 再在胜出的色相桶及左右邻居里求平均色。比「取最饱和像素」更接近壁纸的
     * 整体观感，也不会被一小块高饱和装饰物带偏。
     */
    private static int sampleFromBitmap(Drawable drawable) {
        if (drawable == null) {
            return 0;
        }
        final int size = 64;
        final int bins = 24;
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        drawable.setBounds(0, 0, size, size);
        drawable.draw(canvas);

        int[] pixels = new int[size * size];
        bitmap.getPixels(pixels, 0, size, 0, 0, size, size);

        float[] hsv = new float[3];
        double[] votes = new double[bins];
        for (int pixel : pixels) {
            if (Color.alpha(pixel) < 16) {
                continue;
            }
            Color.colorToHSV(pixel, hsv);
            if (isIgnorable(hsv)) {
                continue;
            }
            votes[hueBin(hsv[0], bins)] += weight(hsv);
        }

        int best = -1;
        double bestVotes = 0;
        for (int i = 0; i < bins; i++) {
            if (votes[i] > bestVotes) {
                bestVotes = votes[i];
                best = i;
            }
        }
        if (best < 0) {
            bitmap.recycle();
            return 0;
        }

        double sumX = 0;
        double sumY = 0;
        double sumSat = 0;
        double sumVal = 0;
        double sumWeight = 0;
        for (int pixel : pixels) {
            if (Color.alpha(pixel) < 16) {
                continue;
            }
            Color.colorToHSV(pixel, hsv);
            if (isIgnorable(hsv) || hueDistance(hueBin(hsv[0], bins), best, bins) > 1) {
                continue;
            }
            double w = weight(hsv);
            double rad = Math.toRadians(hsv[0]);
            // 色相是环形的，用向量平均避免 350° 与 10° 被平均成 180°
            sumX += Math.cos(rad) * w;
            sumY += Math.sin(rad) * w;
            sumSat += hsv[1] * w;
            sumVal += hsv[2] * w;
            sumWeight += w;
        }
        bitmap.recycle();
        if (sumWeight <= 0) {
            return 0;
        }
        float sat = (float) (sumSat / sumWeight);
        if (sat < 0.10f) {
            // 壁纸本身没有明显色彩，不强行染色
            return 0;
        }
        float hue = (float) ((Math.toDegrees(Math.atan2(sumY, sumX)) + 360) % 360);
        float val = (float) (sumVal / sumWeight);
        return Color.HSVToColor(new float[]{hue, clamp(sat, 0.25f, 0.9f),
                clamp(val, 0.15f, 0.95f)});
    }

    /** 纯黑 / 纯白 / 近灰的像素对「主色」贡献太小，直接跳过 */
    private static boolean isIgnorable(float[] hsv) {
        return hsv[2] < 0.10f || (hsv[2] > 0.96f && hsv[1] < 0.08f);
    }

    /** 面积打底 + 饱和度加权：既看「占得多」，也看「够不够有颜色」 */
    private static double weight(float[] hsv) {
        return 0.25 + hsv[1] * hsv[1] * hsv[2];
    }

    private static int hueBin(float hue, int bins) {
        return Math.min(bins - 1, (int) (hue * bins / 360f));
    }

    private static int hueDistance(int a, int b, int bins) {
        int d = Math.abs(a - b);
        return Math.min(d, bins - d);
    }

    private static float clamp(float v, float min, float max) {
        return v < min ? min : Math.min(v, max);
    }
}
