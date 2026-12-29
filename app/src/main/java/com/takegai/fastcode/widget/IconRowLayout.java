package com.takegai.fastcode.widget;

import android.content.Context;
import android.util.AttributeSet;
import android.view.Choreographer;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.List;
import com.takegai.fastcode.MochiPress;
import com.takegai.fastcode.Tokens;

/**
 * 一组入口（可单列，也可多列网格），负责"按给定顺序 + 网格排布"。
 *
 * <p>排序有两条路：分组标题右边的「+」里点数字，或者在本类里长按某个入口直接拖到新位置。
 * 拖动期间不重挂 View（重挂会把正在跟手的那一条 detach 掉，手势立刻断），
 * 只交换 {@code order[]} 再 requestLayout，被拖的格子用 translation 跟手。</p>
 *
 * <p>被隐藏（{@link View#GONE}）的入口不参与布局，但仍是子 View——
 * 用户随时可以在「+」里把它们加回来，所以不能真的删掉。</p>
 */
public class IconRowLayout extends LinearLayout {

    public interface OnOrderChangedListener {
        /** 顺序变化后回调，参数是这一组内部的顺序（0..count-1） */
        void onOrderChanged(int[] order);
    }

    /** 这一组第一个入口在 JumpManager.Entry 里的下标 */
    private int baseIndex;
    /** 当前可见的入口个数 */
    private int count;

    /** buttons[组内下标] = 对应按钮（隐藏的入口为 null） */
    private EntryButton[] buttons;
    /** order[槽位] = 组内下标 */
    private int[] order;

    private final List<EntryButton> hidden = new ArrayList<EntryButton>();

    private boolean inflated;
    private OnOrderChangedListener listener;

    /** 列数：1 = 整行大按钮，2 或 3 = 一行两个/三个 */
    private int columns = 1;

    /** 方形格子：查询快递用，格子是正方形而不是固定高度 */
    private boolean square;

    // 布局几何，onMeasure/onLayout 里算好
    private int cellW;
    private int cellH;
    /** 单列时的格子高度（dp），多列时调用方会调大，避免文字挤在一起 */
    private int cellHeightDp = 64;
    private int gap;

    // ---------------------------------------------------------------- 长按拖动
    /** 正在拖的格子；null 表示没在拖 */
    private EntryButton dragChild;
    /** 它现在占的槽位（order 的下标） */
    private int dragFrom = -1;
    private boolean dragActive;
    /** 按下点相对格子左上角的偏移，拖动时用来保持"捏住"的感觉 */
    private float dragGrabDx;
    private float dragGrabDy;
    private float downRawX;
    private float downRawY;

    // ---- 拖拽手感：拿起 + 果冻（弹簧参数来自 mochi-compose v0.3.0 的 iOS 档位）----
    /** 拿起程度：1 = 静止，1 + lift = 按玻璃按压公式放大。 */
    private final com.takegai.fastcode.MochiSpring lift =
            new com.takegai.fastcode.MochiSpring(1f,
                    com.takegai.fastcode.Tokens.MochiPress.GLASS_HOLD_RESPONSE,
                    com.takegai.fastcode.Tokens.MochiPress.GLASS_HOLD_DAMPING);
    /** 果冻拉伸量（0..stretchMax）：拖动速度驱动，松手弹回。 */
    private final com.takegai.fastcode.MochiSpring jelly =
            new com.takegai.fastcode.MochiSpring(0f,
                    com.takegai.fastcode.Tokens.MochiPress.GLASS_HOLD_RESPONSE,
                    com.takegai.fastcode.Tokens.MochiPress.GLASS_HOLD_DAMPING);
    /** 速度的低通滤波：原始逐事件差分噪声很大，直接喂弹簧会抖 */
    private float emaVx;
    private float emaVy;
    /** 果冻的主导轴：0 = 横向拉、纵向压；1 = 反之 */
    private int jellyAxis;
    /** 拖拽抓取目标：null 时不写变换 */
    private EntryButton jellyTarget;
    private float lastRawX;
    private float lastRawY;
    private long lastMoveAt;
    private boolean frameRunning;
    private final Choreographer.FrameCallback frameCallback = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long frameTimeNanos) {
            float dt = lastMoveAt == 0L ? 1f / 60f
                    : (frameTimeNanos / 1_000_000L - lastMoveAt) / 1000f;
            if (dt > 0.05f) {
                dt = 0.05f;
            }
            if (dt <= 0f) {
                dt = 1f / 60f;
            }
            lift.step(dt);
            jelly.step(dt);
            EntryButton target = jellyTarget;
            if (target != null) {
                float sc = lift.value;
                float j = Math.abs(jelly.value);
                if (jellyAxis == 0) {
                    target.setScaleX(sc * (1f + j));
                    target.setScaleY(Math.max(0.82f, sc * (1f - j * 1.4f)));
                } else {
                    target.setScaleX(Math.max(0.82f, sc * (1f - j * 1.4f)));
                    target.setScaleY(sc * (1f + j));
                }
            }
            boolean active = dragActive || !lift.settled() || !jelly.settled();
            if (active) {
                Choreographer.getInstance().postFrameCallback(this);
            } else {
                frameRunning = false;
                if (jellyTarget != null) {
                    jellyTarget.setScaleX(1f);
                    jellyTarget.setScaleY(1f);
                }
            }
        }
    };

    public IconRowLayout(Context context) {
        super(context);
        init();
    }

    public IconRowLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public IconRowLayout(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        setOrientation(VERTICAL);
        // M3 列表：行与行 8dp 间隔，卡片各自独立，不做成一整张贴边的列表
        gap = Math.round(8 * getResources().getDisplayMetrics().density);
        cellH = Math.round(cellHeightDp * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onFinishInflate() {
        super.onFinishInflate();
        collect();
        applyOrder();
    }

    /**
     * 重新收集可见的子 View（用户改了显示项之后调用）。
     * 顺序会回到默认的入口顺序，调用方随后可以再用 {@link #setOrder(int[])} 恢复。
     */
    public void rebuild() {
        collect();
        applyOrder();
    }

    private void collect() {
        int children = getChildCount();
        int min = Integer.MAX_VALUE;
        int max = -1;
        hidden.clear();
        for (int i = 0; i < children; i++) {
            View child = getChildAt(i);
            if (!(child instanceof EntryButton)) {
                continue;
            }
            EntryButton button = (EntryButton) child;
            int index = button.getEntryIndex();
            min = Math.min(min, index);
            if (button.getVisibility() == View.GONE) {
                hidden.add(button);
            } else {
                max = Math.max(max, index);
            }
        }
        if (min == Integer.MAX_VALUE) {
            baseIndex = 0;
            count = 0;
            buttons = new EntryButton[0];
            order = new int[0];
            inflated = true;
            return;
        }
        baseIndex = min;
        int size = max < 0 ? 0 : max - min + 1;
        buttons = new EntryButton[size];
        for (int i = 0; i < children; i++) {
            View child = getChildAt(i);
            if (!(child instanceof EntryButton)) {
                continue;
            }
            EntryButton button = (EntryButton) child;
            int local = button.getEntryIndex() - baseIndex;
            if (local >= 0 && local < size && button.getVisibility() != View.GONE) {
                buttons[local] = button;
            }
        }
        // 默认顺序 = 入口下标升序
        List<Integer> visible = new ArrayList<Integer>();
        for (int i = 0; i < size; i++) {
            if (buttons[i] != null) {
                visible.add(i);
            }
        }
        count = visible.size();
        order = new int[count];
        for (int i = 0; i < count; i++) {
            order[i] = visible.get(i);
        }
        inflated = true;
    }

    // ---------------------------------------------------------------- 对外 API

    /** 列数：1 = 整行大按钮，2 或 3 = 一行两个/三个 */
    public void setColumns(int columns) {
        this.columns = Math.max(1, columns);
        requestLayout();
    }

    /** 方形格子：高度跟随宽度，用于方形卡片 */
    /** 1 列 64dp；2/3 列时加高到 96dp，图标与两行文字才排得开 */
    public void setCellHeightDp(int dp) {
        cellHeightDp = dp < 48 ? 48 : dp;
        cellH = Math.round(cellHeightDp * getResources().getDisplayMetrics().density);
        requestLayout();
    }
    public void setSquare(boolean square) {
        this.square = square;
        requestLayout();
    }

    public void setOnOrderChangedListener(OnOrderChangedListener l) {
        this.listener = l;
    }

    /** 按指定顺序重排入口（会立即生效） */
    public void setOrder(int[] newOrder) {
        if (!inflated || newOrder == null || newOrder.length != count) {
            return;
        }
        boolean[] seen = new boolean[count];
        for (int i = 0; i < count; i++) {
            int v = newOrder[i];
            if (v < 0 || v >= count || seen[v]) {
                return; // 数据非法就不接受，保持原顺序
            }
            seen[v] = true;
        }
        // 存的是 0..count-1 的序号，映射到实际组内下标
        int[] visible = new int[count];
        int p = 0;
        for (int i = 0; i < buttons.length; i++) {
            if (buttons[i] != null) {
                visible[p++] = i;
            }
        }
        for (int i = 0; i < count; i++) {
            order[i] = visible[newOrder[i]];
        }
        applyOrder();
    }

    /**
     * 直接换位（槽位下标，0 起）：拖动走的就是这里，调试也用它。
     *
     * <p>和拖动不同的只是多调一次 applyOrder —— 拖动时正在跟手的 View 绝不能重挂，
     * 所以那条路径只交换 order[] 再 requestLayout。</p>
     */
    public void moveItem(int from, int to) {
        if (!inflated || from == to || from < 0 || to < 0 || from >= count || to >= count) {
            return;
        }
        moveSlot(from, to);
        applyOrder();
        notifyOrderChanged();
    }

    /** 返回当前顺序（0..count-1 的序号，可直接存 prefs） */
    public int[] getOrder() {        if (!inflated) {
            return new int[0];
        }
        int[] visible = new int[count];
        int p = 0;
        for (int i = 0; i < buttons.length; i++) {
            if (buttons[i] != null) {
                visible[p++] = i;
            }
        }
        int[] copy = new int[count];
        for (int i = 0; i < count; i++) {
            int local = order[i];
            for (int v = 0; v < count; v++) {
                if (visible[v] == local) {
                    copy[i] = v;
                    break;
                }
            }
        }
        return copy;
    }

    // ---------------------------------------------------------------- 布局

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int totalWidth = MeasureSpec.getSize(widthMeasureSpec);
        int contentW = totalWidth - getPaddingLeft() - getPaddingRight();
        if (count > 0) {
            cellW = Math.max(1, (contentW - gap * (columns - 1)) / columns);
        }
        if (square && cellW > 0) {
            cellH = cellW;
        }
        int rows = count <= 0 ? 0 : (count + columns - 1) / columns;
        if (rows == 0) {
            setMeasuredDimension(totalWidth, 0);
            return;
        }
        int totalHeight = getPaddingTop() + getPaddingBottom() + rows * cellH
                + Math.max(0, rows - 1) * gap;

        for (int i = 0; i < count; i++) {
            View child = buttons[order[i]];
            if (child == null) {
                continue;
            }
            ViewGroup.LayoutParams lp = child.getLayoutParams();
            lp.width = cellW;
            lp.height = cellH;
            if (lp instanceof MarginLayoutParams) {
                ((MarginLayoutParams) lp).setMargins(0, 0, 0, 0);
            }
            child.setLayoutParams(lp);
            child.measure(MeasureSpec.makeMeasureSpec(cellW, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(cellH, MeasureSpec.EXACTLY));
        }
        setMeasuredDimension(totalWidth, totalHeight);
    }

    @Override
    protected void onLayout(boolean changed, int l, int t, int r, int b) {
        for (int i = 0; i < count; i++) {
            View child = buttons[order[i]];
            if (child == null) {
                continue;
            }
            int col = i % columns;
            int row = i / columns;
            int x = getPaddingLeft() + col * (cellW + gap);
            int y = getPaddingTop() + row * (cellH + gap);
            child.layout(x, y, x + cellW, y + cellH);
        }
    }

    // ---------------------------------------------------------------- 内部工具

    /**
     * 按 order 把可见按钮重新挂到最前面，隐藏的按钮（GONE）挂到末尾。
     * 可见按钮因此总是占据 child 下标 0..count-1。
     */
    private void applyOrder() {
        if (!inflated) {
            return;
        }
        // 重挂 View 会把正在拖的那条 detach 掉，拖动态一律清掉
        dragActive = false;
        dragChild = null;
        dragFrom = -1;
        jellyTarget = null;
        lift.snap(1f);
        jelly.snap(0f);
        removeAllViews();
        for (int i = 0; i < count; i++) {
            EntryButton button = buttons[order[i]];
            if (button != null) {
                button.setTranslationX(0f);
                button.setTranslationY(0f);
                button.setTranslationZ(0f);
                button.setVisibility(View.VISIBLE);
                installDrag(button);
                addView(button);
            }
        }
        for (int i = 0; i < hidden.size(); i++) {
            EntryButton gone = hidden.get(i);
            gone.setVisibility(View.GONE);
            addView(gone);
        }
        requestLayout();
    }

    // ---------------------------------------------------------------- 拖动实现

    /**
     * 给一个入口装上「长按进拖动 + 跟手换位」。
     *
     * <p>触摸监听只在拖动生效后才消费事件，没进拖动时返回 false，
     * 单击跳转照旧走原来的 OnClickListener，互不干扰。</p>
     */
    private void installDrag(final EntryButton button) {
        button.setOnLongClickListener(new OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                startDrag((EntryButton) v);
                return true;
            }
        });
        // 拖拽监听器交给 MochiPress 串接：按压反馈旁听，消费权仍归拖拽。
        // 不能用 setOnTouchListener 直接装——onResume 里那次 install 会把它顶掉。
        MochiPress.claim(button, new OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent e) {
                int action = e.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    downRawX = e.getRawX();
                    downRawY = e.getRawY();
                    return false; // 不吃 DOWN，单击/长按仍由系统判定
                }
                if (!dragActive || dragChild != v) {
                    return false;
                }
                if (action == MotionEvent.ACTION_MOVE) {
                    moveDrag(e.getRawX(), e.getRawY());
                    return true;
                }
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    endDrag();
                    return true;
                }
                return false;
            }
        });
    }

    private void startDrag(EntryButton button) {
        int from = indexOfOrder(button);
        if (from < 0) {
            return;
        }
        dragActive = true;
        dragChild = button;
        dragFrom = from;
        // 按压反馈正在每帧写 scale/translation，先让它让出这个 View
        com.takegai.fastcode.MochiPress.suspend(button);
        // 长按把 View 置成了 pressed：之后的 MOVE/UP 都被拖拽监听消费，
        // View.onTouchEvent 收不到 UP，蓝色 ripple 会永远展开（按钮「一直变蓝」的根因）
        button.setPressed(false);
        int[] loc = new int[2];
        button.getLocationOnScreen(loc);
        dragGrabDx = downRawX - loc[0];
        dragGrabDy = downRawY - loc[1];
        // 拿起来：磨砂 -> 液态
        button.setDragging(true);
        // 把格子提到最上层；放大交给 lift 弹簧（玻璃按压公式），不再用
        // elevation 投影——一圈硬阴影正是拖动时的「边界感」来源
        button.bringToFront();
        button.setTranslationZ(0f);
        button.setAlpha(0.96f);
        lift.configure(com.takegai.fastcode.Tokens.MochiPress.GLASS_HOLD_RESPONSE,
                com.takegai.fastcode.Tokens.MochiPress.GLASS_HOLD_DAMPING);
        lift.target = liftScale(button);
        jelly.configure(com.takegai.fastcode.Tokens.MochiPress.GLASS_HOLD_RESPONSE,
                com.takegai.fastcode.Tokens.MochiPress.GLASS_HOLD_DAMPING);
        jelly.target = 0f;
        jellyTarget = button;
        lastRawX = downRawX;
        lastRawY = downRawY;
        lastMoveAt = 0L;
        emaVx = 0f;
        emaVy = 0f;
        startFrame();
        button.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
        // 关键：告诉外层 ScrollView 别抢竖滑，否则拖到一半就被判成滚动
        requestDisallowInterceptTouchEvent(true);
        android.util.Log.i("FastCodeScreen", "entry drag start from=" + from);
    }

    private void moveDrag(float rawX, float rawY) {
        if (dragChild == null || cellW <= 0) {
            return;
        }
        int[] loc = new int[2];
        getLocationOnScreen(loc);
        float x = rawX - loc[0] - getPaddingLeft();
        float y = rawY - loc[1] - getPaddingTop();
        int col = (int) Math.floor(x / (cellW + gap));
        int row = (int) Math.floor(y / (cellH + gap));
        col = Math.max(0, Math.min(columns - 1, col));
        row = Math.max(0, row);
        int slot = Math.max(0, Math.min(count - 1, row * columns + col));
        if (slot != dragFrom) {
            moveSlot(dragFrom, slot);
            dragFrom = slot;
            requestLayout();
        }
        int c = dragFrom % columns;
        int r = dragFrom / columns;
        float targetX = getPaddingLeft() + c * (cellW + gap);
        float targetY = getPaddingTop() + r * (cellH + gap);
        dragChild.setTranslationX(rawX - dragGrabDx - (loc[0] + targetX));
        dragChild.setTranslationY(rawY - dragGrabDy - (loc[1] + targetY));
        // 果冻：拉伸量跟随拖动速度（tanh 归一），沿主导轴拉、交叉轴压
        long now = android.os.SystemClock.uptimeMillis();
        if (lastMoveAt > 0L) {
            float dt = (now - lastMoveAt) / 1000f;
            if (dt >= 0.004f && dt <= 0.1f) {
                float vx = (rawX - lastRawX) / dt;
                float vy = (rawY - lastRawY) / dt;
                // 低通滤波：手指微颤产生的速度尖峰是抖动的直接来源
                emaVx = emaVx * 0.6f + vx * 0.4f;
                emaVy = emaVy * 0.6f + vy * 0.4f;
                float density = getResources().getDisplayMetrics().density;
                float speedDp = (float) Math.hypot(emaVx, emaVy) / density;
                float j = (float) Math.tanh(speedDp
                        / com.takegai.fastcode.Tokens.Dock.ENTRY_JELLY_SPEED)
                        * com.takegai.fastcode.Tokens.Dock.ENTRY_JELLY_STRETCH;
                jellyAxis = Math.abs(emaVx) >= Math.abs(emaVy) ? 0 : 1;
                if (Math.abs(jelly.target - j) > 1e-3f) {
                    jelly.target = j;
                }
            }
        }
        lastRawX = rawX;
        lastRawY = rawY;
        lastMoveAt = now;
        startFrame();
    }

    /** 拿起放大：_UIFlexInteraction 公式——(长边 + 16dp) / 长边，格子都在 120dp 内 */
    private float liftScale(View cell) {
        float density = getResources().getDisplayMetrics().density;
        float longSide = Math.max(cell.getWidth(), cell.getHeight()) / density;
        float scale = (longSide + com.takegai.fastcode.Tokens.MochiPress.GLASS_LIFT_DP)
                / Math.max(1f, longSide);
        return Math.min(1.18f, scale);
    }

    private void startFrame() {
        if (frameRunning) {
            return;
        }
        frameRunning = true;
        lastMoveAt = 0L;
        Choreographer.getInstance().postFrameCallback(frameCallback);
    }

    private void endDrag() {
        final EntryButton child = dragChild;
        dragActive = false;
        dragChild = null;
        dragFrom = -1;
        requestDisallowInterceptTouchEvent(false);
        if (child == null) {
            return;
        }
        // 松手：位移弹回原槽，缩放交给 lift/jelly 弹簧带一点果冻回弹地收
        child.animate().translationX(0f).translationY(0f)
                .setDuration(Tokens.Motion.FADE_SMALL)
                .setInterpolator(com.takegai.fastcode.UiMotion.out()).start();
        child.setTranslationZ(0f);
        child.setAlpha(1f);
        child.setPressed(false);
        lift.configure(com.takegai.fastcode.Tokens.MochiPress.GLASS_RELEASE_RESPONSE,
                com.takegai.fastcode.Tokens.MochiPress.GLASS_RELEASE_DAMPING);
        lift.target = 1f;
        // 回弹只留给松手：追踪期用按压弹簧（0.625 阻尼稳），松手换 Bounce 弹回去
        jelly.configure(com.takegai.fastcode.Tokens.MochiMotion.BOUNCE_RESPONSE,
                com.takegai.fastcode.Tokens.MochiMotion.BOUNCE_DAMPING);
        jelly.target = 0f;
        // 落回原位的过程中保持液态，动画结束再变回磨砂——当场换会闪一下
        child.postDelayed(new Runnable() {
            @Override
            public void run() {
                child.setDragging(false);
            }
        }, Tokens.Motion.FADE_SMALL);
        android.util.Log.i("FastCodeScreen", "entry drag drop at=" + indexOfOrder(child));
        notifyOrderChanged();
    }

    /** 把 from 槽位的入口挪到 to，其余顺移（只动 order[]，不重挂 View） */
    private void moveSlot(int from, int to) {
        if (from == to) {
            return;
        }
        int moved = order[from];
        if (from < to) {
            System.arraycopy(order, from + 1, order, from, to - from);
        } else {
            System.arraycopy(order, to, order, to + 1, from - to);
        }
        order[to] = moved;
    }

    /** 某个入口现在排在 order 的第几位 */
    private int indexOfOrder(EntryButton button) {
        for (int i = 0; i < count; i++) {
            if (buttons[order[i]] == button) {
                return i;
            }
        }
        return -1;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void notifyOrderChanged() {
        if (listener != null) {
            listener.onOrderChanged(getOrder());
        }
    }
}
