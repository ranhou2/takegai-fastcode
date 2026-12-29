package com.takegai.fastcode.widget;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.ScrollView;

/**
 * 有高度上限的 ScrollView：内容短时按内容高度收缩，内容长时封顶并滚动。
 *
 * <p>AlertDialog 里塞一段长文（免责声明这类）时，ScrollView 会把对话框顶到近乎满屏，
 * 上下只留一条缝，看着不像弹窗。给它一个上限（一般是屏幕高度的 52%）后，短内容仍然
 * 是一张小卡，长内容在框内滚动。</p>
 *
 * <p>为什么不在外面套一个固定高度的容器：那样短内容也会撑出一大块空白。这里的
 * {@code onMeasure} 先让父类按内容量一遍，超了再把自己压到上限。</p>
 */
public class MaxHeightScrollView extends ScrollView {

    private int maxHeight;

    public MaxHeightScrollView(Context context) {
        super(context);
    }

    public MaxHeightScrollView(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public MaxHeightScrollView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    public void setMaxHeight(int px) {
        if (maxHeight != px) {
            maxHeight = px;
            requestLayout();
        }
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec);
        if (maxHeight > 0 && getMeasuredHeight() > maxHeight) {
            setMeasuredDimension(getMeasuredWidth(), maxHeight);
        }
    }
}
