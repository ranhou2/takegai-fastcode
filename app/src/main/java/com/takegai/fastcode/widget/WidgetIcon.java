package com.takegai.fastcode.widget;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;

import com.takegai.fastcode.JumpManager;

import java.util.HashMap;
import java.util.Map;

/**
 * 小组件上的图标：圆角方块（俗称 squircle）+ 一个白字。
 *
 * <p>原来是圆形彩色底，桌面上一排圆点看着像通知角标；1.84 起改成手机 App 图标那种
 * 圆角方块——方块比圆形更像「一个应用」，也更好对齐。</p>
 *
 * <p>全部用 Canvas 现画，不新增任何 PNG：一来 APK 不再变大，二来换颜色只改这里一行。
 * 画好的位图按入口缓存，组件刷新时不会每次重画。</p>
 */
final class WidgetIcon {

    /** 位图边长，组件里显示 26dp，画大一点缩放才不糊 */
    private static final int SIZE = 128;
    /** 圆角半径占边长的比例，接近 iOS / 各家桌面图标的观感 */
    private static final float CORNER_RATIO = 0.26f;

    private static final Map<JumpManager.Entry, Bitmap> CACHE =
            new HashMap<JumpManager.Entry, Bitmap>();

    private WidgetIcon() {
    }

    static Bitmap of(Context context, JumpManager.Entry entry) {
        Bitmap cached = CACHE.get(entry);
        if (cached != null && !cached.isRecycled()) {
            return cached;
        }
        Bitmap bitmap = draw(entry);
        CACHE.put(entry, bitmap);
        return bitmap;
    }

    private static Bitmap draw(JumpManager.Entry entry) {
        Bitmap bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);

        Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        bg.setColor(colorOf(entry));
        float radius = SIZE * CORNER_RATIO;
        canvas.drawRoundRect(new RectF(0, 0, SIZE, SIZE), radius, radius, bg);

        Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        text.setColor(textColorOf(entry));
        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        text.setTextSize(SIZE * 0.54f);
        Paint.FontMetrics fm = text.getFontMetrics();
        float baseline = SIZE / 2f - (fm.ascent + fm.descent) / 2f;
        canvas.drawText(glyphOf(entry), SIZE / 2f, baseline, text);

        return bitmap;
    }

    /** 图标上那个字：一个字最好认，两个字会挤 */
    private static String glyphOf(JumpManager.Entry entry) {
        switch (entry) {
            case CAINIAO_CODE:
            case TAOBAO_CAINIAO:
                return "菜";
            case TAOBAO_CODE:
            case TAOBAO_PENDING:
                return "淘";
            case PDD_CODE:
            case PDD_PICK:
            case PDD_PENDING:
                return "拼";
            case JD_CODE:
            case JD_PENDING:
                return "京";
            case DOUYIN_PENDING:
            case DOUYIN_LITE_PENDING:
                return "抖";
            case KUAISHOU_PENDING:
                return "快";
            case DEWU_PENDING:
                return "得";
            case ELEME_PENDING:
                return "闪";
            case MEITUAN_ORDER:
                return "美";
            case XHS_PENDING:
            default:
                return "书";
        }
    }

    /**
     * 字色。默认白字，但美团的品牌黄（#FFD100）本身就是亮色，
     * 白字压上去几乎看不见，所以那一格改用品牌同款的深墨色。
     */
    private static int textColorOf(JumpManager.Entry entry) {
        if (entry == JumpManager.Entry.MEITUAN_ORDER) {
            return 0xFF231815;
        }
        return Color.WHITE;
    }

    /** 各家品牌色，暗一点更耐看，也和原来的圆形图标保持一致 */
    private static int colorOf(JumpManager.Entry entry) {
        switch (entry) {
            case CAINIAO_CODE:
                return 0xFF17A6D8;
            case TAOBAO_CAINIAO:
                return 0xFF12996F;
            case TAOBAO_CODE:
            case TAOBAO_PENDING:
                return 0xFFFF5000;
            case PDD_CODE:
            case PDD_PICK:
            case PDD_PENDING:
                return 0xFFE02E24;
            case JD_CODE:
            case JD_PENDING:
                return 0xFFE1251B;
            case DOUYIN_PENDING:
            case DOUYIN_LITE_PENDING:
                return 0xFF161823;
            case KUAISHOU_PENDING:
                return 0xFFFF6A00;
            case DEWU_PENDING:
                return 0xFF101010;
            case ELEME_PENDING:
                return 0xFFFF7A00;
            case MEITUAN_ORDER:
                return 0xFFFFD100;
            case XHS_PENDING:
            default:
                return 0xFFFF2442;
        }
    }
}
