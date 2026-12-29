package com.takegai.fastcode.code;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.graphics.Rect;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import com.takegai.fastcode.Tokens;
import com.takegai.fastcode.UiMotion;

import java.util.ArrayList;
import java.util.List;

/**
 * 点「已取」后那一行的退场动画：向右滑出 + 淡出，动画结束再真正改数据、重画列表，
 * 后面没取的码就顺势顶上来。
 *
 * <p>为什么要等动画结束才 render：先 render 会把这一行瞬间抽掉，动画根本来不及放。</p>
 *
 * <p><b>为什么不逐帧改 layoutParams.height</b>：早先的写法每帧改一次高度，
 * 整条列表都要重新 measure + layout，一帧的预算大半花在排版上，实机手感发涩。
 * 现在全程只动绘制属性：这一行 {@code translationX} 滑出、{@link View#setClipBounds}
 * 让底边同步往上收、透明度淡出，后面几张卡用 {@code translationY} 补位。
 * 观感和原来一致（滑走的同时后面的码顶上来），但一帧都不排版。</p>
 */
public final class TakeAnimation {

    private TakeAnimation() {
    }

    public static void play(final View row, final Runnable onDone) {
        if (row == null) {
            if (onDone != null) {
                onDone.run();
            }
            return;
        }
        final int startH = row.getHeight() > 0 ? row.getHeight() : row.getLayoutParams().height;
        final int width = row.getWidth();
        if (startH <= 0 || width <= 0 || !UiMotion.enabled(row.getContext())) {
            // 尺寸还没量出来（列表刚建好）或动画被关：跳过动画，直接办正事
            if (onDone != null) {
                onDone.run();
            }
            return;
        }
        final float slide = width * 0.45f;

        // 后面几张卡跟着往上顶：只搬视觉位置，不动布局。
        final List<View> followers = new ArrayList<View>();
        ViewParent parent = row.getParent();
        if (parent instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) parent;
            int index = group.indexOfChild(row);
            for (int i = index + 1; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (child != null) {
                    followers.add(child);
                }
            }
        }

        row.setClipBounds(new Rect(0, 0, width, startH));

        final ValueAnimator anim = ValueAnimator.ofFloat(0f, 1f);
        // onDone 只跑一次：动画结束与超时看门狗可能竞争。
        // onDone 是「真正改数据、重画列表」——停帧导致 onAnimationEnd 不来时，
        // 用户看到的就是点了「已取」没反应（UiMotion.drive 同款兜底）。
        final boolean[] done = {false};
        final Runnable finish = new Runnable() {
            @Override
            public void run() {
                if (done[0]) {
                    return;
                }
                done[0] = true;
                anim.cancel();
                row.setClipBounds(null);
                row.setTranslationX(0f);
                row.setAlpha(1f);
                for (int i = 0; i < followers.size(); i++) {
                    followers.get(i).setTranslationY(0f);
                }
                if (onDone != null) {
                    onDone.run();
                }
            }
        };

        anim.setDuration(Tokens.Motion.TAKE_ROW);
        anim.setInterpolator(UiMotion.in());
        anim.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator a) {
                float f = (Float) a.getAnimatedValue();
                row.setTranslationX(slide * f);
                row.setAlpha(1f - f);
                // 底边跟着滑走同步往上收：视觉高度真的变小，下面顶上来时才不会
                // 和它叠在一起（只靠上移、不裁高度的话两张卡会重叠一两帧）。
                int clipH = Math.max(1, Math.round(startH * (1f - f)));
                row.setClipBounds(new Rect(0, 0, width, clipH));
                float lift = startH - clipH;
                for (int i = 0; i < followers.size(); i++) {
                    followers.get(i).setTranslationY(-lift);
                }
            }
        });
        anim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator a) {
                finish.run();
            }
        });
        anim.start();
        row.postDelayed(finish, Tokens.Motion.TAKE_ROW + 800);
    }
}
