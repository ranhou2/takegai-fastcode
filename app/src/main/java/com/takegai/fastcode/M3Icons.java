package com.takegai.fastcode;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;

/**
 * M3 线性图标：24dp 网格的几何，运行时画，不往 APK 里加图片文件。
 *
 * <p>和 {@link HubIcons} 同一套路：白描边、96×96 画布，调用方用
 * {@link #tinted} 或 {@code setColorFilter} 染成 on-surface / primary。
 * 这样深浅色只需要换一个颜色，不用维护两套 PNG。</p>
 */
public final class M3Icons {

    public static final int GEAR = 0;
    public static final int MORE = 1;
    public static final int BACK = 2;
    public static final int SEARCH = 3;
    public static final int SMS = 4;
    public static final int PLUS = 5;
    public static final int CHEVRON = 6;
    public static final int COPY = 7;
    public static final int CHECK = 8;
    public static final int PHONE = 9;
    public static final int CLOSE = 10;
    public static final int BOX = 11;
    /** 人像：身份码 / 我的入口 */
    public static final int PERSON = 12;

    private static final int SIZE = 96;
    private static final float STROKE = 7f;

    private M3Icons() {
    }

    /** 白色图标（用 tint 上色） */
    public static Drawable get(Context context, int kind) {
        Bitmap bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(STROKE);
        paint.setColor(Color.WHITE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);

        switch (kind) {
            case GEAR:
                drawGear(canvas, paint);
                break;
            case MORE:
                drawMore(canvas, paint);
                break;
            case BACK:
                drawBack(canvas, paint);
                break;
            case SEARCH:
                drawSearch(canvas, paint);
                break;
            case SMS:
                drawSms(canvas, paint);
                break;
            case PLUS:
                drawPlus(canvas, paint);
                break;
            case CHEVRON:
                drawChevron(canvas, paint);
                break;
            case COPY:
                drawCopy(canvas, paint);
                break;
            case CHECK:
                drawCheck(canvas, paint);
                break;
            case PHONE:
                drawPhone(canvas, paint);
                break;
            case CLOSE:
                drawClose(canvas, paint);
                break;
            case BOX:
                drawBox(canvas, paint);
                break;
            case PERSON:
                drawPerson(canvas, paint);
                break;
            default:
                break;
        }
        return new BitmapDrawable(context.getResources(), bitmap);
    }

    /** 直接给一张染好色的图标，省掉调用方每次写 colorFilter */
    public static Drawable tinted(Context context, int kind, int color) {
        Drawable drawable = get(context, kind);
        drawable.setColorFilter(color, android.graphics.PorterDuff.Mode.SRC_IN);
        return drawable;
    }

    /** 设置：一圈齿轮 + 中心孔 */
    private static void drawGear(Canvas c, Paint p) {
        c.drawCircle(48, 48, 20, p);
        c.drawCircle(48, 48, 7, p);
        for (int i = 0; i < 8; i++) {
            double a = Math.PI * 2 * i / 8;
            float x1 = (float) (48 + Math.cos(a) * 24);
            float y1 = (float) (48 + Math.sin(a) * 24);
            float x2 = (float) (48 + Math.cos(a) * 32);
            float y2 = (float) (48 + Math.sin(a) * 32);
            c.drawLine(x1, y1, x2, y2, p);
        }
    }

    /** 更多：三个实心点 */
    private static void drawMore(Canvas c, Paint p) {
        Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        dot.setStyle(Paint.Style.FILL);
        dot.setColor(Color.WHITE);
        c.drawCircle(48, 26, 5, dot);
        c.drawCircle(48, 48, 5, dot);
        c.drawCircle(48, 70, 5, dot);
    }

    /** 返回：一横 + 左上箭头 */
    private static void drawBack(Canvas c, Paint p) {
        c.drawLine(26, 48, 72, 48, p);
        c.drawLine(26, 48, 44, 30, p);
        c.drawLine(26, 48, 44, 66, p);
    }

    /** 搜索：圆 + 柄 */
    private static void drawSearch(Canvas c, Paint p) {
        c.drawCircle(42, 42, 19, p);
        c.drawLine(56, 56, 72, 72, p);
    }

    /** 短信：圆角气泡 + 两条短线 */
    private static void drawSms(Canvas c, Paint p) {
        RectF bubble = new RectF(16, 20, 80, 66);
        c.drawRoundRect(bubble, 16, 16, p);
        Path tail = new Path();
        tail.moveTo(32, 64);
        tail.lineTo(30, 80);
        tail.lineTo(46, 65);
        c.drawPath(tail, p);
        c.drawLine(32, 38, 64, 38, p);
        c.drawLine(32, 50, 54, 50, p);
    }

    private static void drawPlus(Canvas c, Paint p) {
        c.drawLine(48, 26, 48, 70, p);
        c.drawLine(26, 48, 70, 48, p);
    }

    private static void drawChevron(Canvas c, Paint p) {
        c.drawLine(40, 28, 58, 48, p);
        c.drawLine(58, 48, 40, 68, p);
    }

    /** 复制：两张错开的圆角纸 */
    private static void drawCopy(Canvas c, Paint p) {
        // 后层：右下角露出的圆角矩形
        RectF back = new RectF(26, 28, 66, 80);
        c.drawRoundRect(back, 10, 10, p);
        // 前层：左上角的圆角矩形，右/下两段边隐藏在后面
        Path front = new Path();
        front.moveTo(32, 16);
        front.lineTo(58, 16);
        front.quadTo(70, 16, 70, 28);
        front.lineTo(70, 54);
        c.drawPath(front, p);
    }

    private static void drawCheck(Canvas c, Paint p) {
        c.drawLine(26, 50, 42, 66, p);
        c.drawLine(42, 66, 72, 32, p);
    }

    /** 手机：圆角矩形 + Home 线 */
    private static void drawPhone(Canvas c, Paint p) {
        RectF body = new RectF(30, 14, 66, 82);
        c.drawRoundRect(body, 10, 10, p);
        c.drawLine(43, 72, 53, 72, p);
    }

    private static void drawClose(Canvas c, Paint p) {
        c.drawLine(32, 32, 64, 64, p);
        c.drawLine(64, 32, 32, 64, p);
    }

    /** 包裹：等距立方体，空态卡用 */
    private static void drawBox(Canvas c, Paint p) {
        Path box = new Path();
        box.moveTo(48, 16);
        box.lineTo(80, 32);
        box.lineTo(80, 64);
        box.lineTo(48, 80);
        box.lineTo(16, 64);
        box.lineTo(16, 32);
        box.close();
        c.drawPath(box, p);
        c.drawLine(16, 32, 48, 48, p);
        c.drawLine(48, 48, 80, 32, p);
        c.drawLine(48, 48, 48, 80, p);
    }

    /** 人像：圆头 + 肩线，身份码那栏用 */
    private static void drawPerson(Canvas c, Paint p) {
        c.drawCircle(48, 32, 13, p);
        Path shoulders = new Path();
        shoulders.moveTo(18, 84);
        shoulders.cubicTo(18, 62, 32, 54, 48, 54);
        shoulders.cubicTo(64, 54, 78, 62, 78, 84);
        c.drawPath(shoulders, p);
    }
}
