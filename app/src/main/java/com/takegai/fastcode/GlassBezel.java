package com.takegai.fastcode;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.RuntimeShader;
import android.os.Build;

/**
 * 玻璃倒角的光学层：用 AGSL 在 GPU 上按距离场算「边缘截面」，再据此打光。
 *
 * <p>为什么不能只靠渐变：一块纯色胶囊 + 一条从上到下的渐变，光永远只沿着<b>水平方向</b>的
 * 上沿走，左右两端的圆弧完全不受光——眼睛一眼就能看出那是贴纸而不是玻璃。真玻璃的亮边
 * 是<b>跟着轮廓</b>走的：法线朝向光源的那一段弧亮，背光的那一段暗，贴边处因为有厚度而压暗，
 * 边缘还会挂一条极细的光谱彩边。</p>
 *
 * <p>取样思路来自两个 Android 原生实现：
 * <ul>
 *   <li>QWEA0/Liquid-Glass-Android：贴边逆幂衰减 {@code (1 + x/k)^-p} 形成压缩环，
 *       高光只落在倒角带里，色散沿法向分三通道；</li>
 *   <li>styropyr0/Prismal：圆弧截面高度场 {@code h = √(2t − t²)}（轮廓处厚度为零），
 *       由高度场求法线做双瓣 Blinn-Phong，两侧边缘各有一条亮线。</li>
 * </ul>
 * 这里把两者合起来：用圆弧高度场求法线，用逆幂指数收紧贴边，用双瓣打光 + 三通道偏移做色散。</p>
 *
 * <p>只在 API 33+ 走这条路径；低版本 {@link Glass.Material} 仍用分层画法兜底。</p>
 */
public final class GlassBezel {

    private static final String AGSL =
            "uniform float2 uCenter;\n"
            + "uniform float2 uHalf;\n"
            + "uniform float uRadius;\n"
            + "uniform float uBezel;\n"
            + "uniform float uFalloff;\n"
            + "uniform float2 uLight;\n"
            + "uniform float uSpecGain;\n"
            + "uniform float uSharp;\n"
            + "uniform float uSoft;\n"
            + "uniform float uDisp;\n"
            + "uniform float uThickness;\n"
            + "uniform float uRim;\n"
            + "uniform float uTilt;\n"
            + "uniform float4 uTint;\n"
            + "uniform float uDark;\n"
            + "uniform float uRimUp;\n"
            + "uniform float uRimDown;\n"
            + "uniform float2 uSpecCenter;\n"
            + "uniform float2 uSpecScale;\n"
            + "uniform float uSpecRadius;\n"
            + "uniform float uSpecAlpha;\n"
            + "\n"
            + "float sdRoundBox(float2 p, float2 b, float r) {\n"
            + "    float2 q = abs(p) - b + float2(r);\n"
            + "    return length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - r;\n"
            + "}\n"
            + "\n"
            + "half4 main(float2 fragCoord) {\n"
            + "    float2 q = fragCoord - uCenter;\n"
            + "    float d = sdRoundBox(q, uHalf, uRadius);\n"
            + "    float x = -d;                                  // 距轮廓的内向深度\n"
            + "    float bezel = max(uBezel, 1.0);\n"
            + "    float t = clamp(x / bezel, 0.0, 1.0);\n"
            + "    // 圆弧截面：轮廓处厚度为零，内沿收平；falloff 把压缩带再收紧一点\n"
            + "    float arc = sqrt(max(0.0, 1.0 - (1.0 - t) * (1.0 - t)));\n"
            + "    float h = pow(arc, 1.0 + 0.35 * uFalloff);\n"
            + "    float slope = (1.0 - t) / max(h, 0.06);\n"
            + "\n"
            + "    float e = 1.0;\n"
            + "    float dx = sdRoundBox(q + float2(e, 0.0), uHalf, uRadius)\n"
            + "             - sdRoundBox(q - float2(e, 0.0), uHalf, uRadius);\n"
            + "    float dy = sdRoundBox(q + float2(0.0, e), uHalf, uRadius)\n"
            + "             - sdRoundBox(q - float2(0.0, e), uHalf, uRadius);\n"
            + "    float2 n2 = normalize(float2(dx, dy) + float2(1e-5));\n"
            + "    float tilt = min(slope, uTilt);\n"
            + "    float3 N = normalize(float3(n2 * tilt, 1.0));\n"
            + "    float3 L = normalize(float3(uLight * 0.85, 1.0));\n"
            + "    float3 H = normalize(L + float3(0.0, 0.0, 1.0));\n"
            + "\n"
            + "    float ndh = max(dot(N, H), 0.0);\n"
            + "    float lit = pow(ndh, uSharp) * uSpecGain;      // 锐利主高光：只出现在朝光那段弧上\n"
            + "    float sheen = pow(ndh, uSoft) * 0.018;         // 宽瓣只留一点点湿度，铺多了就是塑料\n"
            + "    // 背面：玻璃外壁把光折回来，形成对侧的弱亮线（Prismal 的双边高光）\n"
            + "    float3 Nb = normalize(float3(-n2 * tilt, 1.0));\n"
            + "    float back = pow(max(dot(Nb, H), 0.0), uSharp * 0.4) * 0.05;\n"
            + "    // 朝向：1 = 这一侧的法线朝着光\n"
            + "    float facing = clamp(dot(n2, uLight) * 0.5 + 0.5, 0.0, 1.0);\n"
            + "    // 贴边 2px 的细亮线。不能做成整圈等亮——整圈等亮就成了描边贴纸，\n"
            + "    // 玻璃的边只有朝向光的一段亮，背光那段只留一点反光。\n"
            + "    float edgeMask = 1.0 - smoothstep(0.0, 1.6, x);\n"
            + "    float edge = edgeMask * pow(abs(dot(n2, uLight)), 1.6) * uRim;\n"
            + "    float edgeBack = exp(-x / 2.2) * pow(1.0 - facing, 2.0) * uRim * 0.16;\n"
            + "\n"
            + "    // 底部内沿的焦散：光穿过透镜在背光侧收成一条亮带，液态玻璃的标志\n"
            + "    float caustic = exp(-pow((x - bezel * 0.22) / (bezel * 0.28), 2.0))\n"
            + "                  * pow(1.0 - facing, 2.0) * 0.07;\n"
            + "    // 双色边（wave2234 的配方）：上缘一条亮线、下缘一条暗线，\n"
            + "    // 真实水滴就是这样，只有亮没有暗会显得像塑料壳。\n"
            + "    float toneUp = 0.0;\n"
            + "    float toneDown = 0.0;\n"
            + "    float spec = lit + sheen + back + edge + edgeBack + caustic + toneUp;\n"
            + "\n"
            + "    // 色散：三条通道对贴边偏移量不同，边缘便挂出一条光谱彩边\n"
            + "    float fR = 1.0 - smoothstep(0.0, 1.7, x + uDisp);\n"
            + "    float fG = 1.0 - smoothstep(0.0, 1.7, x);\n"
            + "    float fB = 1.0 - smoothstep(0.0, 1.7, x - uDisp);\n"
            + "    float3 fringe = float3(fR * 0.05, fG * 0.028, fB * 0.058) * uRim\n"
            + "                  * (0.35 + 0.65 * (0.5 - clamp(dot(n2, uLight), -1.0, 1.0) * 0.5));\n"
            + "\n"
            + "    // 厚度吸收：只有贴边那一圈更厚，用 1.5 次幂把它压回轮廓附近\n"
            + "    float thick = pow(1.0 - h, 1.5) * uThickness;\n"
            + "    float3 base = uTint.rgb * (1.0 - thick);\n"
            + "    // 面上基本不做压暗：3x 屏上任何一条横向的暗带都会被读成阴影，\n"
            + "    // 而玻璃本来是没有阴影的。曲率感全部交给贴边那道亮线。\n"
            + "    base *= mix(0.985, 1.0, smoothstep(0.08, 0.9, clamp(N.z, 0.0, 1.0)));\n"
            + "    // 极轻的顶亮底暗，避免整块面在法线都是 +z 的地方死平\n"
            + "    float vert = (fragCoord.y - (uCenter.y - uHalf.y)) / max(uHalf.y * 2.0, 1.0);\n"
            + "    base *= mix(1.0 + 0.05, 1.0, clamp(vert, 0.0, 1.0));\n"
            + "    // 深色下玻璃会接住环境光，比轨道亮一点点才是「透」；\n"
            + "    // 比轨道还暗的话，眼睛读到的是一块凹进去的坑。\n"
            + "    if (uDark > 0.5) {\n"
            + "        base = mix(base, float3(1.0, 1.0, 1.0), 0.11);\n"
            + "    }\n"
            + "\n"
            + "    float a = clamp(uTint.a + spec * 0.42, 0.0, 1.0);\n"
            + "    float3 col = base * uTint.a + float3(spec, spec, spec) * 0.42 + fringe;\n"
            + "    // 剪影发丝：玻璃厚度在边缘收成一条极细的暗线，没有它边缘会糊进背景\n"
            + "    // 只在剪影最外面收一道极淡的暗线，不做底部压暗——\n"
            + "    // 底部的暗带会被读成阴影，而玻璃本身没有阴影。\n"
            + "    col *= (1.0 - (1.0 - clamp(x / 1.0, 0.0, 1.0)) * 0.07);\n"
            + "    col *= (1.0 - toneDown * 0.35);\n"
            + "    // 左上角一束擦过表面的光：一道径向亮弧，让大块面不再是死的\n"
            + "    float2 rp = (fragCoord - uCenter - uSpecCenter * (uHalf * 2.0))\n"
            + "                / (uSpecScale * (uHalf * 2.0));\n"
            + "    col += float3(1.0, 1.0, 1.0) * uSpecAlpha\n"
            + "         * (1.0 - smoothstep(0.0, uSpecRadius, length(rp)));\n"
            + "    col = min(col, float3(a, a, a));\n"
            + "    return half4(half3(col), half(a));\n"
            + "}\n";

    /** 首次使用时试建一次；ROM 不支持或出过异常就永久退回分层画法 */
    private static Boolean available;
    private static RuntimeShader shader;
    private static final Paint PAINT = new Paint(Paint.ANTI_ALIAS_FLAG);

    private GlassBezel() {
    }

    public static boolean supported() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return false;
        }
        if (available == null) {
            try {
                available = new RuntimeShader(AGSL) != null;
            } catch (Throwable t) {
                android.util.Log.w("GlassBezel", "AGSL 编译失败", t);
                available = Boolean.FALSE;
            }
        }
        return available;
    }

    /**
     * 画一块玻璃。成功返回 true；返回 false 时调用方要用分层画法兜底。
     *
     * @param tint 底色（不含透明度），透明度由 alpha 给
     */
    public static boolean draw(Canvas canvas, Context context, RectF rect, float radiusPx,
                        boolean dark, int tint, float alpha) {
        if (!supported() || rect.width() <= 0 || rect.height() <= 0) {
            return false;
        }
        // RippleDrawable 按下时会先把内容画进软件位图做涟漪遮罩；软件画布不支持
        // RuntimeShader。这一次退回分层画法即可，绝不能把 available 拉黑——
        // 那会让整个进程之后的硬件绘制也全部失去倒角高光（真机踩过）。
        if (!canvas.isHardwareAccelerated()) {
            return false;
        }
        try {
            if (shader == null) {
                shader = new RuntimeShader(AGSL);
            }
            float density = context.getResources().getDisplayMetrics().density;
            float bezel = Math.min(M3.dp(context, Tokens.Bezel.WIDTH_DP),
                    Math.min(rect.width(), rect.height()) * 0.45f);
            double angle = Math.toRadians(Tokens.Bezel.LIGHT_ANGLE_DEG);

            shader.setFloatUniform("uCenter", rect.centerX(), rect.centerY());
            shader.setFloatUniform("uHalf", rect.width() / 2f, rect.height() / 2f);
            shader.setFloatUniform("uRadius", radiusPx);
            shader.setFloatUniform("uBezel", bezel);
            shader.setFloatUniform("uFalloff", Tokens.Bezel.FALLOFF);
            shader.setFloatUniform("uLight", (float) Math.cos(angle), (float) Math.sin(angle));
            shader.setFloatUniform("uSpecGain", Tokens.Bezel.SPECULAR_GAIN);
            shader.setFloatUniform("uSharp", Tokens.Bezel.SPECULAR_SHARP);
            shader.setFloatUniform("uSoft", Tokens.Bezel.SPECULAR_SOFT);
            shader.setFloatUniform("uDisp", Tokens.Bezel.DISPERSION_PX * density);
            shader.setFloatUniform("uThickness", Tokens.Bezel.THICKNESS);
            shader.setFloatUniform("uRim", Tokens.Bezel.RIM_LIFT);
            shader.setFloatUniform("uTilt", Tokens.Bezel.WALL_MAX_TILT);
            shader.setFloatUniform("uTint",
                    Color.red(tint) / 255f, Color.green(tint) / 255f,
                    Color.blue(tint) / 255f, alpha);
            shader.setFloatUniform("uDark", dark ? 1f : 0f);
            shader.setFloatUniform("uRimUp", Tokens.Lens.RIM_UP_ALPHA);
            shader.setFloatUniform("uRimDown", Tokens.Lens.RIM_DOWN_ALPHA);
            shader.setFloatUniform("uSpecCenter", Tokens.Lens.SPEC_CENTER_X,
                    Tokens.Lens.SPEC_CENTER_Y);
            shader.setFloatUniform("uSpecScale", 1.3f, 0.78f);
            shader.setFloatUniform("uSpecRadius", Tokens.Lens.SPEC_RADIUS);
            shader.setFloatUniform("uSpecAlpha", Tokens.Lens.SPEC_ALPHA * 0.7f);

            PAINT.setShader(shader);
            canvas.drawRoundRect(rect, radiusPx, radiusPx, PAINT);
            PAINT.setShader(null);
            return true;
        } catch (Throwable t) {
            // 着色器建不起来就退回分层画法；留一行日志，方便在真机 logcat 里确认
            // 到底是「ROM 不支持」还是「这段 AGSL 编译不过」。
            android.util.Log.w("GlassBezel", "AGSL 倒角不可用，退回分层画法", t);
            available = Boolean.FALSE;
            PAINT.setShader(null);
            return false;
        }
    }
}
