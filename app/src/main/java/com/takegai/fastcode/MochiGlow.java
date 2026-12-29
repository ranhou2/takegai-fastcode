package com.takegai.fastcode;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.ViewOverlay;

/**
 * 触点柔光：以手指为中心的一片加色光，画在 ViewOverlay 上（不挡布局、不随换肤被替换）。
 *
 * <p>颜色曲线与 mochi 的 drawGlowBody 一致：0.85·exp(−r³·1.6)，12 段色标，
 * 用单位半径 RadialGradient + localMatrix 缩放平移——按压全程零 shader 重建。</p>
 *
 * <p>按钮、滑块旋钮、开关旋钮共用这一份：三者的按压光斑大小与衰减必须一致，
 * 否则并排看会觉得其中一个是别的库画出来的。</p>
 */
public final class MochiGlow extends Drawable {

    private static final int STOPS = 12;
    private static final float BODY_END = 1.76f; // (STOPS-1) × 0.16

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix matrix = new Matrix();
    private final Path clip = new Path();
    private final RectF clipRect = new RectF();
    private final RadialGradient gradient;
    private final View view;
    private final boolean dark;

    private final MochiSpring intensity = new MochiSpring(0f, 0.2f, 1f);
    private final MochiSpring radius = new MochiSpring(1f, 0.6f, 1f);
    private final MochiSpring centerX = new MochiSpring(0f, Tokens.MochiPress.GLOW_RESPONSE,
            Tokens.MochiPress.GLOW_DAMPING);
    private final MochiSpring centerY = new MochiSpring(0f, Tokens.MochiPress.GLOW_RESPONSE,
            Tokens.MochiPress.GLOW_DAMPING);

    private float radiusTargetPx;
    private boolean visible;

    public MochiGlow(View view) {
        this.view = view;
        this.dark = M3.dark(view.getContext());
        int[] colors = new int[STOPS];
        float[] positions = new float[STOPS];
        for (int i = 0; i < STOPS; i++) {
            positions[i] = (i * 0.16f) / BODY_END;
            float r = i * 0.16f;
            float weight = i == STOPS - 1 ? 0f
                    : Tokens.MochiPress.GLOW_BODY
                    * (float) Math.exp(-Math.pow(r, 3) * Tokens.MochiPress.GLOW_DECAY);
            colors[i] = ((int) (weight * 255f + 0.5f) << 24) | 0x00FFFFFF;
        }
        gradient = new RadialGradient(0f, 0f, 1f, colors, positions, Shader.TileMode.CLAMP);
        paint.setShader(gradient);
        // 加色叠加：mochi 用 Plus。原生 Canvas 在 ViewOverlay 上用 SCREEN 近似——
        // 高光是加亮而不是盖一层白，字不会被冲淡。
        paint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SCREEN));
        ViewOverlay overlay = view.getOverlay();
        if (overlay != null) {
            overlay.add(this);
        }
    }

    public void press(float x, float y) {
        float w = view.getWidth();
        float h = view.getHeight();
        float shortSide = Math.min(w, h);
        float longSide = Math.max(w, h);
        // 光半径：短边 ×1.2 + 长边 ×0.15，收在 40~160dp
        radiusTargetPx = Math.max(Tokens.MochiPress.GLOW_MIN_DP,
                Math.min(Tokens.MochiPress.GLOW_MAX_DP,
                        shortSide * Tokens.MochiPress.GLOW_SHORT
                                + longSide * Tokens.MochiPress.GLOW_LONG));
        radius.value = radiusTargetPx * 0.35f; // 从 35% 长到全径
        radius.target = radiusTargetPx;
        centerX.snap(x);
        centerY.snap(y);
        centerX.target = x;
        centerY.target = y;
        intensity.target = 1f;
        visible = true;
        setBounds(0, 0, (int) w, (int) h);
        invalidateSelf();
    }

    public void moveTo(float x, float y) {
        centerX.target = x;
        centerY.target = y;
    }

    public void release() {
        intensity.target = 0f;
    }

    public void step(float dt) {
        intensity.step(dt);
        radius.step(dt);
        centerX.step(dt);
        centerY.step(dt);
    }

    public boolean settled() {
        return intensity.settled() && radius.settled()
                && centerX.settled() && centerY.settled();
    }

    /** 未使用：光斑不随手指位置做弹性跟随以外的位移，保留以对齐 Drawable 契约 */
    public void invalidate() {
        if (visible) {
            invalidateSelf();
        }
    }

    @Override
    public void draw(Canvas canvas) {
        float a = intensity.value;
        if (a <= 0.01f || radius.value <= 1f) {
            return;
        }
        Rect b = getBounds();
        if (b.width() <= 0 || b.height() <= 0) {
            return;
        }
        // mochi 的 GlowPlusWeight=0.28 折进这里，别让按压处糊成一片白
        int alpha = (int) (255f * a * 0.28f
                * (dark ? Tokens.MochiPress.GLOW_ALPHA_DARK
                        : Tokens.MochiPress.GLOW_ALPHA_LIGHT));
        paint.setAlpha(Math.max(0, Math.min(255, alpha)));
        float scale = Math.max(0.01f, radius.value * BODY_END);
        matrix.setScale(scale, scale);
        matrix.postTranslate(centerX.value, centerY.value);
        gradient.setLocalMatrix(matrix);

        canvas.save();
        clipRect.set(b);
        // 圆角跟控件形态走：矮宽按胶囊，方/高按较大圆角
        float cr = Math.min(b.height() / 2f, b.width() / 2f);
        clip.reset();
        clip.addRoundRect(clipRect, cr, cr, Path.Direction.CW);
        canvas.clipPath(clip);
        canvas.drawRect(b, paint);
        canvas.restore();
    }

    @Override
    public void setAlpha(int alpha) {
        paint.setAlpha(alpha);
        invalidateSelf();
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
