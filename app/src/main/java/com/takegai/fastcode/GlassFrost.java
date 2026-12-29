package com.takegai.fastcode;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.os.Build;

/**
 * 毛玻璃：把背后的东西<b>真模糊</b>之后敷上一层，再撒一层噪点。
 *
 * <p>参考 chrisbanes/haze 的三段式：背景模糊 → 材质染色 → 噪点。和本项目的液态玻璃
 * 是两套东西，不要混：</p>
 * <ul>
 *   <li><b>液态</b>（{@link GlassLens} / {@link GlassBezel}）＝ 不模糊，按圆弧剖面<b>折射</b>背景，
 *       边缘有锐利高光与色散。用来做「拿起来」的那一下。</li>
 *   <li><b>毛玻璃</b>（本类）＝ 背景被高斯抹开、染成 surface 色、表面有细砂。用来做静止态：
 *       它没有方向性的高光，所以看起来是「雾面」，不是「水滴」。</li>
 * </ul>
 *
 * <p>为什么必须真模糊：磨砂玻璃的物理成因是表面被蚀出无数微坑，光在上面散射——背景的
 * <b>细节被抹掉、只剩大块色块</b>。只加半透明白和噪点画不出这个「抹掉」的过程，
 * 有文字或分界线经过时，边缘会清清楚楚地透出来，一眼就露馅。</p>
 *
 * <p>模糊用 13 个采样点近似高斯（中心 0.20 + 轴向 4×0.12 + 近斜 4×0.06 + 远斜 4×0.03）。
 * 药丸只有几十 dp，13 次采样在 GPU 上是免费的；换成两趟可分离卷积反而要两张离屏位图。</p>
 *
 * <p>只在 API 33+ 走这条路径；低版本继续用 {@link Glass#frosted} 的分层画法 + 颗粒。</p>
 */
public final class GlassFrost {

    private static final String AGSL =
            "uniform shader uBackdrop;\n"
            + "uniform float2 uOrigin;\n"        // 位图左上角在当前画布上的位置
            + "uniform float2 uRectOrigin;\n"    // 圆角矩形左上角
            + "uniform float2 uSize;\n"
            + "uniform float uRadius;\n"
            + "uniform float uBlur;\n"
            + "uniform float4 uTint;\n"
            + "uniform float uNoise;\n"
            + "uniform float uSat;\n"
            + "uniform float uLift;\n"
            + "\n"
            + "float sdRoundBox(float2 p, float2 b, float r) {\n"
            + "    float2 q = abs(p) - b + float2(r);\n"
            + "    return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;\n"
            + "}\n"
            + "\n"
            + "float hash(float2 p) {\n"
            + "    return fract(sin(dot(p, float2(12.9898, 78.233))) * 43758.5453);\n"
            + "}\n"
            + "\n"
            + "half4 main(float2 fragCoord) {\n"
            + "    float2 local = fragCoord - uRectOrigin;\n"
            + "    float2 c = local - uSize * 0.5;\n"
            + "    float d = sdRoundBox(c, uSize * 0.5 - uRadius, uRadius);\n"
            + "    float mask = 1.0 - smoothstep(-0.7, 0.7, d);\n"
            + "    if (mask <= 0.001) { return half4(0.0); }\n"
            + "\n"
            + "    // 位图内坐标：模糊采样就落在这张「药丸背后的世界」上\n"
            + "    float2 uv = fragCoord - uOrigin;\n"
            + "    float r = max(uBlur, 0.0);\n"
            + "    float s = r * 0.7071;\n"
            + "    float t = r * 1.4142;\n"
            + "    half4 col = uBackdrop.eval(uv) * 0.20;\n"
            + "    col += (uBackdrop.eval(uv + float2(r, 0.0)) + uBackdrop.eval(uv - float2(r, 0.0))\n"
            + "          + uBackdrop.eval(uv + float2(0.0, r)) + uBackdrop.eval(uv - float2(0.0, r)))\n"
            + "          * 0.12;\n"
            + "    col += (uBackdrop.eval(uv + float2(s, s)) + uBackdrop.eval(uv + float2(-s, s))\n"
            + "          + uBackdrop.eval(uv + float2(s, -s)) + uBackdrop.eval(uv + float2(-s, -s)))\n"
            + "          * 0.06;\n"
            + "    col += (uBackdrop.eval(uv + float2(t, 0.0)) + uBackdrop.eval(uv - float2(t, 0.0))\n"
            + "          + uBackdrop.eval(uv + float2(0.0, t)) + uBackdrop.eval(uv - float2(0.0, t)))\n"
            + "          * 0.03;\n"
            + "    col /= 1.04;\n"
            + "\n"
            + "    float3 rgb = col.rgb;\n"
            + "    // 饱和度：模糊会把颜色搅灰，稍补一点回来才像玻璃后面的东西\n"
            + "    float luma = dot(rgb, float3(0.299, 0.587, 0.114));\n"
            + "    rgb = mix(float3(luma), rgb, uSat);\n"
            + "    rgb = mix(rgb, uTint.rgb, uTint.a);\n"
            + "    rgb += uLift;\n"
            + "    // 细噪点：磨砂的「砂」。高频、极低幅度，放大看是颗粒，正常看是雾\n"
            + "    rgb += (hash(fragCoord) - 0.5) * uNoise;\n"
            + "    // 贴边一条极淡的亮线：材质总得有边界，否则和背景糊成一片\n"
            + "    float edge = 1.0 - smoothstep(0.0, 1.1, -d);\n"
            + "    rgb += edge * 0.09;\n"
            + "    rgb = clamp(rgb, 0.0, 1.0);\n"
            + "    return half4(half3(rgb * mask), half(mask));\n"
            + "}\n";

    /** 首次使用时试建一次；ROM 不支持就永久退回分层画法 */
    private static Boolean available;
    private static RuntimeShader shader;
    private static final Paint PAINT = new Paint(Paint.ANTI_ALIAS_FLAG);

    private GlassFrost() {
    }

    public static boolean supported() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return false;
        }
        if (available == null) {
            try {
                available = new RuntimeShader(AGSL) != null;
            } catch (Throwable t) {
                android.util.Log.w("GlassFrost", "AGSL 编译失败", t);
                available = Boolean.FALSE;
            }
        }
        return available;
    }

    /**
     * 画一块毛玻璃。
     *
     * @param rect      药丸/卡片在当前画布坐标里的矩形
     * @param radiusPx  圆角
     * @param backdrop  药丸背后那块世界的位图（含外扩边距）
     * @param bitmapX   位图左上角在当前画布坐标的 x
     * @param bitmapY   同上，y
     * @param tint      染色用的面色（ARGB，只用 rgb）
     * @return 成功返回 true；false 时调用方要用 {@link Glass#frosted} 兜底
     */
    public static boolean draw(Canvas canvas, Context context, RectF rect, float radiusPx,
                               Bitmap backdrop, float bitmapX, float bitmapY,
                               boolean dark, int tint, float tintAlpha) {
        if (!supported() || backdrop == null || backdrop.isRecycled()
                || rect.width() <= 0 || rect.height() <= 0) {
            return false;
        }
        try {
            if (shader == null) {
                shader = new RuntimeShader(AGSL);
            }
            float density = context.getResources().getDisplayMetrics().density;
            shader.setInputShader("uBackdrop", new BitmapShader(backdrop,
                    Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
            shader.setFloatUniform("uOrigin", bitmapX, bitmapY);
            shader.setFloatUniform("uRectOrigin", rect.left, rect.top);
            shader.setFloatUniform("uSize", rect.width(), rect.height());
            shader.setFloatUniform("uRadius", radiusPx);
            shader.setFloatUniform("uBlur", Tokens.Frost.BLUR_DP * density);
            shader.setFloatUniform("uTint",
                    Color.red(tint) / 255f, Color.green(tint) / 255f,
                    Color.blue(tint) / 255f,
                    tintAlpha > 0f ? tintAlpha : (dark ? Tokens.Frost.TINT_DARK
                            : Tokens.Frost.TINT_LIGHT));
            shader.setFloatUniform("uNoise", Tokens.Frost.NOISE);
            shader.setFloatUniform("uSat", Tokens.Frost.SATURATE);
            shader.setFloatUniform("uLift", dark ? Tokens.Frost.LIFT_DARK : Tokens.Frost.LIFT_LIGHT);
            PAINT.setShader(shader);
            canvas.drawRoundRect(rect, radiusPx, radiusPx, PAINT);
            PAINT.setShader(null);
            return true;
        } catch (Throwable t) {
            android.util.Log.w("GlassFrost", "毛玻璃着色失败，退回分层画法", t);
            available = Boolean.FALSE;
            PAINT.setShader(null);
            return false;
        }
    }
}
