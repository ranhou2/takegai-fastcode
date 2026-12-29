package com.takegai.fastcode.widget;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.LinearLayout;

/**
 * 一个「知道自己不会重叠」的 LinearLayout。
 *
 * <p>{@link android.view.ViewGroup#hasOverlappingRendering()} 默认返回 true——框架
 * 不能假设子 View 之间没有覆盖，只好保守处理。代价是：对这样的容器做 alpha 动画时，
 * 系统必须先把整棵子树渲染到一张离屏缓冲，再把这张缓冲整体半透明地贴回去。
 * 一整屏页面的离屏缓冲在这个分辨率下是 1220×2712×4 ≈ 13MB，每帧 clear + 重绘 + 合成，
 * GPU 直接顶满——表现出来就是翻页那一瞬间的掉帧（实测翻页后几帧 GPU 每帧要 25ms）。</p>
 *
 * <p>这个应用里的页面容器和卡片行都是顺序排列、互相不重叠的，所以可以如实回答 false：
 * alpha 交给 GPU 在合成每个子 View 时分别应用，不需要离屏缓冲。淡入的观感一点没变，
 * 帧时间能掉一大半。</p>
 *
 * <p>唯一的前提是「真的不重叠」。往这上面放 elevation（阴影会画到子 View 之外）、
 * 或者手工让子 View 互相压盖时，要换回普通 LinearLayout，否则重叠区域的 alpha 会算错。</p>
 */
public class FlatLinearLayout extends LinearLayout {

    public FlatLinearLayout(Context context) {
        super(context);
    }

    public FlatLinearLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
    }

    public FlatLinearLayout(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
    }

    @Override
    public boolean hasOverlappingRendering() {
        return false;
    }
}
