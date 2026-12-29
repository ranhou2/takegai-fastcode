package com.takegai.fastcode;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.os.Build;

/**
 * 背景折射：移植 Kyant0/AndroidLiquidGlass 的圆角矩形容器折射着色器。
 *
 * <p>它和 {@link GlassBezel} 是两种完全不同的思路。Bezel 是「画一块玻璃」——
 * 玻璃有颜色、有渐变、有高光；这边是「<b>让玻璃后面的东西自己弯</b>」：
 * 片元着色器把采样坐标沿法线往外推，推到轮廓外几毫米去取背景，
 * 玻璃体显示的其实就是被压进来的背景，再叠一层几近透明的染色和一条边缘高光。
 * 所以玻璃看起来是真的「透」，因为它显示的本来就是真的背景。</p>
 *
 * <p>关键公式来自原实现（Apache-2.0）：
 * <pre>
 *   d = circleMap(1 − x / refractionHeight) · refractionAmount
 *   circleMap(u) = 1 − √(1 − u²)
 *   refractedCoord = coord + d · normalize(gradSd)
 * </pre>
 * {@code d} 在轮廓处最大（整段折射量），往里按圆弧衰减到 0，所以弯折全部压在贴边一带，
 * 内侧保持不动——这正是镜头边缘的样子。色散按 {@code x·y/(hx·hy)} 分象限错开，
 * 使得彩虹边落在两侧而不是整圈。</p>
 */
public final class GlassLens {

    private static final String AGSL =
            "uniform shader content;\n"
            + "uniform float2 uSize;\n"

            + "uniform float uRadius;\n"
            + "uniform float uHeight;\n"
            + "uniform float uAmount;\n"
            + "uniform float uDispersion;\n"
            + "uniform float2 uLight;\n"
            + "uniform float uRimAlpha;\n"
            + "uniform float uRimFalloff;\n"
            + "uniform float uRimWidth;\n"
            + "uniform float uRimUpAlpha;\n"
            + "uniform float uRimDownAlpha;\n"
            + "uniform float2 uSpecCenter;\n"
            + "uniform float2 uSpecScale;\n"
            + "uniform float uSpecRadius;\n"
            + "uniform float uSpecAlpha;\n"
            + "uniform float uSaturate;\n"
            + "uniform float uTintAlpha;\n"
            + "uniform float3 uTintColor;\n"
            + "\n"
            + "float sdRound(float2 p, float2 hs, float r) {\n"
            + "    float2 q = abs(p) - (hs - float2(r));\n"
            + "    return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;\n"
            + "}\n"
            + "\n"
            + "float2 gradSd(float2 p, float2 hs, float r) {\n"
            + "    float2 q = abs(p) - (hs - float2(r));\n"
            + "    if (q.x >= 0.0 || q.y >= 0.0) {\n"
            + "        return sign(p) * normalize(max(q, float2(1e-5)));\n"
            + "    }\n"
            + "    float gx = step(q.y, q.x);\n"
            + "    return sign(p) * float2(gx, 1.0 - gx);\n"
            + "}\n"
            + "\n"
            + "float circleMap(float x) {\n"
            + "    return 1.0 - sqrt(max(0.0, 1.0 - x * x));\n"
            + "}\n"
            + "\n"
            + "// 左上角那道径向高光弧：135 度方向的一束光擦过玻璃表面\n"
            + "float specular(float2 coord) {\n"
            + "    float2 rp = (coord - uSpecCenter * uSize) / (uSpecScale * uSize);\n"
            + "    return uSpecAlpha * (1.0 - smoothstep(0.0, uSpecRadius, length(rp)));\n"
            + "}\n"
            + "\n"
            + "half4 main(float2 coord) {\n"
            + "    float2 hs = uSize * 0.5;\n"
            + "    float2 c = coord - hs;\n"
            + "    float sd = sdRound(c, hs, uRadius);\n"
            + "    if (-sd >= uHeight) {\n"
            + "        // 远离边缘：完全不弯，只留一层极淡的染色\n"
            + "        half4 flat0 = content.eval(coord);\n"
            + "        half3 c0 = flat0.rgb;\n"
            + "        float l0 = dot(c0, half3(0.2126, 0.7152, 0.0722));\n"
            + "        c0 = mix(half3(l0), c0, half(uSaturate));\n"
            + "        c0 = mix(c0, half3(uTintColor), half(uTintAlpha));\n"
            + "        return half4(c0 + half3(half(specular(coord))), flat0.a);\n"
            + "    }\n"
            + "    float x = -min(sd, 0.0);\n"
            + "    float gradRadius = min(uRadius * 1.5, min(hs.x, hs.y));\n"
            + "    float2 g = normalize(gradSd(c, hs, gradRadius) + float2(1e-5));\n"
            + "    float amt = circleMap(1.0 - x / uHeight) * uAmount;\n"
            + "    float2 rc = coord + amt * g;\n"
            + "\n"
            + "    // 色散：两轴乘积决定方向，彩虹边只落在对角的两侧\n"
            + "    float sign2 = (c.x * c.y) / max(hs.x * hs.y, 1.0);\n"
            + "    float2 spread = amt * g * uDispersion * sign2;\n"
            + "    half4 col = content.eval(rc) * half(0.5)\n"
            + "              + content.eval(rc + spread) * half(0.3)\n"
            + "              + content.eval(rc - spread) * half(0.2);\n"
            + "\n"
            + "    // 边缘高光：法线与光向的点积，两侧各有一条（原实现的 DefaultHighlight）\n"
            + "    // 高光只挂在边上：原实现是「宽度 + 模糊」的描边，不是整块面发光\n"
            + "    float rimMask = 1.0 - smoothstep(0.0, uRimWidth, x);\n"
            + "    float rim = pow(abs(dot(g, uLight)), uRimFalloff) * uRimAlpha * rimMask;\n"
            + "    // 双色边：上缘受光、下缘背光（真实水滴就是这么一条亮一条暗）\n"
            + "    float up = max(-g.y, 0.0);\n"
            + "    float down = max(g.y, 0.0);\n"
            + "    col.rgb = mix(col.rgb, half3(uTintColor), half(uTintAlpha));\n"
            + "    col.rgb += half3(half(rim), half(rim), half(rim));\n"
            + "    col.rgb += half3(half(rimMask * up * uRimUpAlpha));\n"
            + "    col.rgb *= half(1.0 - rimMask * down * uRimDownAlpha);\n"
            + "    col.rgb += half3(half(specular(coord)));\n"
            + "    return col;\n"
            + "}\n";

    private static Boolean available;
    private static RuntimeShader shader;
    private static final Paint PAINT = new Paint(Paint.ANTI_ALIAS_FLAG);

    private GlassLens() {
    }

    public static boolean supported() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return false;
        }
        if (available == null) {
            try {
                available = new RuntimeShader(AGSL) != null;
            } catch (Throwable t) {
                android.util.Log.w("GlassLens", "AGSL 折射编译失败", t);
                available = Boolean.FALSE;
            }
        }
        return available;
    }

    /**
     * 把一块背景「当玻璃」画出来。
     *
     * @param backdrop 背景位图（轨道 + 卡片），坐标与 View 本地坐标一致的一小块
     * @param rect     玻璃的矩形（View 本地坐标）
     * @param backdropDx 背景位图像素 (0,0) 相对当前画布的偏移
     */
    public static boolean draw(Canvas canvas, Context context, RectF rect, float radiusPx,
                        Bitmap backdrop, float backdropDx, float backdropDy,
                        boolean dark, int tintColor) {
        return draw(canvas, context, rect, radiusPx, backdrop, backdropDx, backdropDy,
                dark, tintColor, Tokens.Lens.HEIGHT_DP, Tokens.Lens.AMOUNT_DP,
                Tokens.Lens.DISPERSION, dark ? Tokens.Lens.TINT_DARK : Tokens.Lens.TINT_LIGHT,
                Tokens.Lens.RIM_ALPHA);
    }

    /**
     * 同上，但折射高度 / 量 / 色散 / 染色 / 边缘高光可调：底栏的液态镜片比分段控件大得多，
     * 需要更强的弯折和色散。
     */
    public static boolean draw(Canvas canvas, Context context, RectF rect, float radiusPx,
                        Bitmap backdrop, float backdropDx, float backdropDy,
                        boolean dark, int tintColor,
                        float heightDp, float amountDp, float dispersion, float tintAlpha,
                        float rimAlpha) {
        if (!supported() || backdrop == null || backdrop.isRecycled()
                || rect.width() <= 0 || rect.height() <= 0) {
            return false;
        }
        try {
            if (shader == null) {
                shader = new RuntimeShader(AGSL);
            }
            float density = context.getResources().getDisplayMetrics().density;
            BitmapShader backdropShader = new BitmapShader(backdrop,
                    Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            android.graphics.Matrix m = new android.graphics.Matrix();
            m.setTranslate(backdropDx, backdropDy);
            backdropShader.setLocalMatrix(m);

            double angle = Math.toRadians(Tokens.Bezel.LIGHT_ANGLE_DEG);
            shader.setInputShader("content", backdropShader);
            shader.setFloatUniform("uSize", rect.width(), rect.height());
            shader.setFloatUniform("uRadius", radiusPx);
            shader.setFloatUniform("uHeight", Math.max(1f, heightDp * density));
            shader.setFloatUniform("uAmount", amountDp * density);
            shader.setFloatUniform("uDispersion", dispersion);
            shader.setFloatUniform("uLight", (float) Math.cos(angle), (float) Math.sin(angle));
            shader.setFloatUniform("uRimAlpha", rimAlpha);
            shader.setFloatUniform("uRimFalloff", Tokens.Lens.RIM_FALLOFF);
            shader.setFloatUniform("uRimWidth", Math.max(1f, Tokens.Lens.RIM_WIDTH_PX * density));
            shader.setFloatUniform("uRimUpAlpha", Tokens.Lens.RIM_UP_ALPHA);
            shader.setFloatUniform("uRimDownAlpha", Tokens.Lens.RIM_DOWN_ALPHA);
            shader.setFloatUniform("uSpecCenter", Tokens.Lens.SPEC_CENTER_X,
                    Tokens.Lens.SPEC_CENTER_Y);
            shader.setFloatUniform("uSpecScale", 1.3f, 0.78f);
            shader.setFloatUniform("uSpecRadius", Tokens.Lens.SPEC_RADIUS);
            shader.setFloatUniform("uSpecAlpha", Tokens.Lens.SPEC_ALPHA);
            shader.setFloatUniform("uSaturate", Tokens.Lens.SATURATE);
            shader.setFloatUniform("uTintAlpha", tintAlpha);
            shader.setFloatUniform("uTintColor",
                    Color.red(tintColor) / 255f, Color.green(tintColor) / 255f,
                    Color.blue(tintColor) / 255f);

            PAINT.setShader(shader);
            canvas.drawRoundRect(rect, radiusPx, radiusPx, PAINT);
            PAINT.setShader(null);
            return true;
        } catch (Throwable t) {
            android.util.Log.w("GlassLens", "AGSL 折射不可用，退回倒角画法", t);
            available = Boolean.FALSE;
            PAINT.setShader(null);
            return false;
        }
    }

    // ==================================================================
    // 原版移植：以下 AGSL 逐行取自 Kyant0/AndroidLiquidGlass（Apache-2.0）
    // backdrop/src/commonMain/kotlin/com/kyant/backdrop/internal/Shaders.kt，
    // uniform 装配照搬 effects/Lens.kt 与 highlight/HighlightStyle.kt。
    // ==================================================================

    /** 圆角矩形 SDF：原版 RoundedRectSDF 原文 */
    private static final String SDF =
            "float radiusAt(float2 centeredCoord, float4 radii) {\n"
            + "    if (centeredCoord.x >= 0.0) {\n"
            + "        if (centeredCoord.y <= 0.0) return radii.y;\n"
            + "        else return radii.z;\n"
            + "    } else {\n"
            + "        if (centeredCoord.y <= 0.0) return radii.x;\n"
            + "        else return radii.w;\n"
            + "    }\n"
            + "}\n"
            + "\n"
            + "float sdRoundedRect(float2 coord, float2 halfSize, float radius) {\n"
            + "    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));\n"
            + "    float outside = length(max(cornerCoord, 0.0)) - radius;\n"
            + "    float inside = min(max(cornerCoord.x, cornerCoord.y), 0.0);\n"
            + "    return outside + inside;\n"
            + "}\n"
            + "\n"
            + "float2 gradSdRoundedRect(float2 coord, float2 halfSize, float radius) {\n"
            + "    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));\n"
            + "    if (cornerCoord.x >= 0.0 || cornerCoord.y >= 0.0) {\n"
            + "        return sign(coord) * normalize(max(cornerCoord, 0.0));\n"
            + "    } else {\n"
            + "        float gradX = step(cornerCoord.y, cornerCoord.x);\n"
            + "        return sign(coord) * float2(gradX, 1.0 - gradX);\n"
            + "    }\n"
            + "}";

    /** 原版 RoundedRectRefractionWithDispersionShaderString：七采样彩虹色散 */
    private static final String REFRACTION_DISPERSION =
            "uniform shader content;\n"
            + "uniform float2 size;\n"
            + "uniform float2 offset;\n"
            + "uniform float4 cornerRadii;\n"
            + "uniform float refractionHeight;\n"
            + "uniform float refractionAmount;\n"
            + "uniform float depthEffect;\n"
            + "uniform float chromaticAberration;\n"
            + "\n"
            + SDF + "\n"
            + "\n"
            + "float circleMap(float x) {\n"
            + "    return 1.0 - sqrt(1.0 - x * x);\n"
            + "}\n"
            + "\n"
            + "half4 main(float2 coord) {\n"
            + "    float2 halfSize = size * 0.5;\n"
            + "    float2 centeredCoord = (coord + offset) - halfSize;\n"
            + "    float radius = radiusAt(centeredCoord, cornerRadii);\n"
            + "    \n"
            + "    float sd = sdRoundedRect(centeredCoord, halfSize, radius);\n"
            + "    if (-sd >= refractionHeight) {\n"
            + "        return content.eval(coord);\n"
            + "    }\n"
            + "    sd = min(sd, 0.0);\n"
            + "    \n"
            + "    float d = circleMap(1.0 - -sd / refractionHeight) * refractionAmount;\n"
            + "    float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));\n"
            + "    float2 grad = normalize(gradSdRoundedRect(centeredCoord, halfSize, gradRadius) + depthEffect * normalize(centeredCoord));\n"
            + "    \n"
            + "    float2 refractedCoord = coord + d * grad;\n"
            + "    float dispersionIntensity = chromaticAberration * ((centeredCoord.x * centeredCoord.y) / (halfSize.x * halfSize.y));\n"
            + "    float2 dispersedCoord = d * grad * dispersionIntensity;\n"
            + "    \n"
            + "    half4 color = half4(0.0);\n"
            + "    \n"
            + "    half4 red = content.eval(refractedCoord + dispersedCoord);\n"
            + "    color.r += red.r / 3.5;\n"
            + "    color.a += red.a / 7.0;\n"
            + "    \n"
            + "    half4 orange = content.eval(refractedCoord + dispersedCoord * (2.0 / 3.0));\n"
            + "    color.r += orange.r / 3.5;\n"
            + "    color.g += orange.g / 7.0;\n"
            + "    color.a += orange.a / 7.0;\n"
            + "    \n"
            + "    half4 yellow = content.eval(refractedCoord + dispersedCoord * (1.0 / 3.0));\n"
            + "    color.r += yellow.r / 3.5;\n"
            + "    color.g += yellow.g / 3.5;\n"
            + "    color.a += yellow.a / 7.0;\n"
            + "    \n"
            + "    half4 green = content.eval(refractedCoord);\n"
            + "    color.g += green.g / 3.5;\n"
            + "    color.a += green.a / 7.0;\n"
            + "    \n"
            + "    half4 cyan = content.eval(refractedCoord - dispersedCoord * (1.0 / 3.0));\n"
            + "    color.g += cyan.g / 3.5;\n"
            + "    color.b += cyan.b / 3.0;\n"
            + "    color.a += cyan.a / 7.0;\n"
            + "    \n"
            + "    half4 blue = content.eval(refractedCoord - dispersedCoord * (2.0 / 3.0));\n"
            + "    color.b += blue.b / 3.0;\n"
            + "    color.a += blue.a / 7.0;\n"
            + "    \n"
            + "    half4 purple = content.eval(refractedCoord - dispersedCoord);\n"
            + "    color.r += purple.r / 7.0;\n"
            + "    color.b += purple.b / 3.0;\n"
            + "    color.a += purple.a / 7.0;\n"
            + "    \n"
            + "    return color;\n"
            + "}";

    /** 原版 DefaultHighlightShaderString：45° 白色边缘高光 */
    private static final String HIGHLIGHT =
            "uniform float2 size;\n"
            + "uniform float4 cornerRadii;\n"
            + "layout(color) uniform half4 color;\n"
            + "uniform float angle;\n"
            + "uniform float falloff;\n"
            + "\n"
            + SDF + "\n"
            + "\n"
            + "half4 main(float2 coord) {\n"
            + "    float2 halfSize = size * 0.5;\n"
            + "    float2 centeredCoord = coord - halfSize;\n"
            + "    float radius = radiusAt(centeredCoord, cornerRadii);\n"
            + "    \n"
            + "    float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));\n"
            + "    float2 grad = gradSdRoundedRect(centeredCoord, halfSize, gradRadius);\n"
            + "    float2 normal = float2(cos(angle), sin(angle));\n"
            + "    float d = dot(grad, normal);\n"
            + "    float intensity = pow(abs(d), falloff);\n"
            + "    return color * intensity;\n"
            + "}";

    private static RuntimeShader refractionShaderOriginal;
    private static RuntimeShader highlightShaderOriginal;

    /**
     * 原版 {@code lens(height, amount, chromaticAberration = true)} 折射。
     * 与原版一致：refractionAmount 传正数、装配时取负（采样往内弯）。
     */
    public static boolean drawLiquid(Canvas canvas, RectF rect, float radiusPx,
                             Bitmap backdrop, float backdropDx, float backdropDy,
                             float refractionHeightPx, float refractionAmountPx) {
        if (!supported() || backdrop == null || backdrop.isRecycled()
                || rect.width() <= 0 || rect.height() <= 0) {
            return false;
        }
        try {
            if (refractionShaderOriginal == null) {
                refractionShaderOriginal = new RuntimeShader(REFRACTION_DISPERSION);
            }
            BitmapShader backdropShader = new BitmapShader(backdrop,
                    Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            Matrix m = new Matrix();
            m.setTranslate(backdropDx, backdropDy);
            backdropShader.setLocalMatrix(m);
            refractionShaderOriginal.setInputShader("content", backdropShader);
            refractionShaderOriginal.setFloatUniform("size", rect.width(), rect.height());
            refractionShaderOriginal.setFloatUniform("offset", -rect.left, -rect.top);
            refractionShaderOriginal.setFloatUniform("cornerRadii",
                    radiusPx, radiusPx, radiusPx, radiusPx);
            refractionShaderOriginal.setFloatUniform("refractionHeight", refractionHeightPx);
            refractionShaderOriginal.setFloatUniform("refractionAmount", -refractionAmountPx);
            refractionShaderOriginal.setFloatUniform("depthEffect", 0f);
            refractionShaderOriginal.setFloatUniform("chromaticAberration", 1f);
            PAINT.setShader(refractionShaderOriginal);
            canvas.drawRoundRect(rect, radiusPx, radiusPx, PAINT);
            PAINT.setShader(null);
            return true;
        } catch (Throwable t) {
            android.util.Log.w("GlassLens", "原版折射着色器不可用", t);
            refractionShaderOriginal = null;
            PAINT.setShader(null);
            return false;
        }
    }

    /**
     * 原版 Highlight：宽 0.5dp 的轮廓描边 + Default 样式着色（白、45°、falloff 1），
     * Plus 叠加。
     */
    public static boolean drawHighlight(Canvas canvas, RectF rect, float radiusPx,
                                float density, float alpha) {
        if (!supported() || rect.width() <= 0 || rect.height() <= 0 || alpha <= 0f) {
            return false;
        }
        try {
            if (highlightShaderOriginal == null) {
                highlightShaderOriginal = new RuntimeShader(HIGHLIGHT);
            }
            highlightShaderOriginal.setFloatUniform("size", rect.width(), rect.height());
            highlightShaderOriginal.setFloatUniform("cornerRadii",
                    radiusPx, radiusPx, radiusPx, radiusPx);
            // alpha 直接烘进颜色里：RuntimeShader 的 paint alpha 不一定参与调制
            highlightShaderOriginal.setColorUniform("color",
                    android.graphics.Color.valueOf(1f, 1f, 1f, alpha));
            highlightShaderOriginal.setFloatUniform("angle", (float) Math.toRadians(45f));
            highlightShaderOriginal.setFloatUniform("falloff", 1f);
            PAINT.setShader(highlightShaderOriginal);
            PAINT.setStyle(Paint.Style.STROKE);
            PAINT.setStrokeWidth(Math.max(0.5f, 0.5f * density) * 4f);
            PAINT.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.ADD));
            float inset = PAINT.getStrokeWidth() / 2f;
            RectF strokeRect = new RectF(rect);
            strokeRect.inset(inset, inset);
            canvas.drawRoundRect(strokeRect,
                    Math.max(0f, radiusPx - inset), Math.max(0f, radiusPx - inset), PAINT);
            PAINT.setXfermode(null);
            PAINT.setShader(null);
            PAINT.setStyle(Paint.Style.FILL);
            return true;
        } catch (Throwable t) {
            android.util.Log.w("GlassLens", "原版高光着色器不可用", t);
            highlightShaderOriginal = null;
            PAINT.setShader(null);
            PAINT.setXfermode(null);
            PAINT.setAlpha(255);
            PAINT.setStyle(Paint.Style.FILL);
            return false;
        }
    }
}
