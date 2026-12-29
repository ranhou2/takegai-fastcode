package com.takegai.fastcode.code;

import android.app.Activity;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.graphics.drawable.GradientDrawable;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.takegai.fastcode.R;
import com.takegai.fastcode.ThemeManager;
import com.takegai.fastcode.UiMotion;
import com.takegai.fastcode.UiSkin;

import java.util.ArrayList;
import java.util.List;
import com.takegai.fastcode.M3;
import com.takegai.fastcode.MochiPress;
import com.takegai.fastcode.MochiSpring;
import com.takegai.fastcode.Tokens;

/**
 * 首页上的「取件码」区块。
 *
 * <p>待取的码有几条显示几条，不再截前三条——手动加进来的码以前会被挤到看不见，
 * 用户以为没存上。列表长了首页就往下滚，本来首页就是可滚动的。
 * 点一下复制，左滑删除，右滑编辑，长按直接上下拖动改顺序。
 * 拖动全程只改 translationY，不重排、不做动画，所以跟手且不卡；
 * 左右滑只改卡片的 translationX，操作块在后面跟着滑动进度淡入 / 缩放。</p>
 */
public final class CodesPanel {

    /** 进场动画最多给几行做错峰：再多就一起淡入，别让最后一行等两秒 */
    private static final int STAGGER_MAX = 6;

    /** 左右滑露出的操作区宽度（dp） */
    private static final float SWIPE_ACTION_DP = 92f;
    /** 滑动超过这个距离松手才触发动作（dp） */
    private static final float SWIPE_TRIGGER_DP = 58f;

    private final Activity activity;
    private final LinearLayout container;
    /** 空态卡根（共享布局 view_empty_state：图标 + 标题 + 说明） */
    private final View emptyView;
    private final TextView emptyTitle;
    private final TextView emptySub;
    private final Runnable onChange;

    /** 当前显示的码，按显示顺序 */
    private final List<String> shown = new ArrayList<String>();

    /**
     * 这一次渲染要不要做进场动画。
     *
     * <p>只在两种情况下做：这个界面第一次画（进入首页，卡片依次浮起），
     * 或者条目变多了（刚识别出一条新码，让新的那几条浮上来）。
     * 反过来，标记已取、删除、拖动排序之后重画都不做——那时候用户刚做完动作，
     * 界面再集体动一遍会显得吵。</p>
     */
    private boolean firstRender = true;
    private int lastCount = -1;

    /** 正在拖的那一行；为 null 表示没在拖 */
    private View dragView;
    private int dragFrom;
    private int dragSlot;
    private float dragDownRawY;
    private float downX;
    private float downY;
    private int rowStride;

    /** 正在左右滑的那一行（同一时刻只可能有一行） */
    private View swipeCard;
    private View swipeShell;
    private View swipeEditAction;
    private View swipeDeleteAction;
    private float swipeDownX;
    private int swipeActionWidth;
    private boolean swiping;
    /** 松手时继承手指速度，弹簧才会「接着滑」而不是重新起步 */
    private VelocityTracker swipeVelocity;
    private Runnable swipeSpring;

    private CodesPanel(Activity activity, LinearLayout container, View emptyView, Runnable onChange) {
        this.activity = activity;
        this.container = container;
        this.emptyView = emptyView;
        this.emptyTitle = (TextView) emptyView.findViewById(R.id.empty_title);
        this.emptySub = (TextView) emptyView.findViewById(R.id.empty_sub);
        this.onChange = onChange;
        // 卡片按压会放大一点点（MochiPress 每边最多 6dp），祖先容器默认都裁子 View，
        // 左右两边会把卡片边框切掉一条；一路放开到滚动容器，让它画进页面留白
        android.view.ViewGroup clip = container;
        while (clip != null && !(clip instanceof android.widget.ScrollView)) {
            clip.setClipChildren(false);
            android.view.ViewParent up = clip.getParent();
            if (!(up instanceof android.view.ViewGroup)) {
                break;
            }
            clip = (android.view.ViewGroup) up;
        }
    }

    public static CodesPanel bind(Activity activity, LinearLayout container, View emptyView,
                                  Runnable onChange) {
        return new CodesPanel(activity, container, emptyView, onChange);
    }

    /** 上一次画出来的是哪几条，一样就不再重建 */
    private String lastSignature;
    /** 上一帧的码值：新增一条时只让这一行做入场动画，其余行原地不动 */
    private java.util.List<String> lastShown = new java.util.ArrayList<String>();

    /**
     * 这一屏要显示的内容指纹。
     *
     * <p>首页每次 onResume 都会调 {@link #render()}（从设置页、列表页、分享进来的
     * 条码页返回都要同步），但绝大多数时候列表一个字都没变。以前是照单全收——
     * removeAllViews 再一屏重建，十几二十个 View 的开销正好落在返回的转场动画上，
     * 就是那一下顿。现在先比指纹，没变直接返回，容器原封不动。</p>
     */
    private String signatureOf(List<PickupCode> all, List<PickupCode> pending) {
        // 用滚动哈希代替拼整串：列表几百条时，以前每次刷新都要新建一个几十 KB 的
        // StringBuilder 再比字符串，现在是一次线性扫描 + 一个 long
        long h = 1125899906842597L;
        h = h * 31 + all.size();
        h = h * 31 + pending.size();
        for (PickupCode c : all) {
            h = mix(h, c.code);
            h = h * 31 + (c.taken ? 1 : 0);
            h = h * 31 + c.time;
            h = mix(h, c.addrLabel);
            // 物品在下方的详情行里显示，改了它也得重画
            h = mix(h, c.goods);
            // 详情行还会显示快递/取件点/地址/单号：编辑只补这几样时码值和 time 都不变，
            // 若不算进指纹，render() 会被短路，回到首页那一行仍是旧的"手动添加"。
            h = mix(h, c.courier);
            h = mix(h, c.place);
            h = mix(h, c.address);
            h = mix(h, c.tracking);
            h = mix(h, c.source);
        }
        return Long.toHexString(h);
    }

    private static long mix(long h, String s) {
        if (s == null) {
            return h * 31;
        }
        for (int i = 0; i < s.length(); i++) {
            h = h * 31 + s.charAt(i);
        }
        return h;
    }

    /** 重画列表：只列待取的，已取的沉到列表页去，首页保持清爽 */
    public void render() {
        List<PickupCode> all = CodeStore.pendingGroupedByAddress(activity);
        List<PickupCode> pending = new java.util.ArrayList<PickupCode>();
        for (PickupCode item : all) {
            if (!item.taken) {
                pending.add(item);
            }
        }
        String signature = signatureOf(all, pending);
        int expectRows = pending.size();
        if (!firstRender && signature.equals(lastSignature)
                && container.getChildCount() == expectRows) {
            return;
        }
        lastSignature = signature;

        dragView = null;
        swipeCard = null;
        swiping = false;
        cancelSwipeSpring();
        shown.clear();
        container.removeAllViews();

        if (emptyView != null) {
            if (all.isEmpty()) {
                emptyTitle.setText(R.string.codes_empty_title);
                emptySub.setText(R.string.codes_empty_sub);
                emptyView.setVisibility(View.VISIBLE);
            } else if (pending.isEmpty()) {
                emptyTitle.setText(R.string.codes_done_title);
                emptySub.setText(R.string.codes_done_sub);
                emptyView.setVisibility(View.VISIBLE);
            } else {
                emptyView.setVisibility(View.GONE);
            }
        }
        if (pending.isEmpty()) {
            firstRender = false;
            lastCount = 0;
            lastShown = new java.util.ArrayList<String>();
            return;
        }
        int count = pending.size();
        java.util.List<String> prev = lastShown;
        int riseIndex = 0;
        for (int i = 0; i < count; i++) {
            PickupCode item = pending.get(i);
            // 只有「上一帧没见过的码」才做入场：以前是 count 一变大就整屏重播，
            // 列表长了每加一条都要抖一遍
            boolean rise = firstRender || !prev.contains(item.code);
            shown.add(item.code);
            View row = rowOf(item);
            if (rise) {
                // 先摆成透明 + 下沉，addView 之后第一帧才不会整块闪出来
                com.takegai.fastcode.UiMotion.armRise(row);
            }
            container.addView(row);
            if (rise) {
                // 最多错峰 6 行，否则最后一行要等一秒多
                com.takegai.fastcode.UiMotion.playRise(row, Math.min(riseIndex, STAGGER_MAX) * 45L);
                riseIndex++;
            }
        }
        lastShown = new java.util.ArrayList<String>(shown);
        firstRender = false;
        lastCount = count;
    }

    private View rowOf(final PickupCode item) {
        int style = ThemeManager.getUiStyle(activity);
        boolean dark = ThemeManager.isDark(activity);

        // 外层壳子承载滑动与拖动：左右滑时它不动，卡片在里面平移
        final FrameLayout shell = new FrameLayout(activity);
        LinearLayout.LayoutParams shellParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        shellParams.bottomMargin = dp(8);
        shell.setLayoutParams(shellParams);
        // 同上：按压放大 / 左右滑动时，卡片别被卡槽裁掉边
        shell.setClipChildren(false);

        // 右滑露出「编辑」，左滑露出「删除」；操作块铺在卡片下面，
        // 做成和卡片同圆角的柔和胶囊（tonal 色底 + 图标），不要整条红砖
        final View editAction = swipeAction(R.drawable.ic_code_edit, R.string.codes_edit,
                M3.PRIMARY_CONTAINER, M3.PRIMARY);
        FrameLayout.LayoutParams editParams = new FrameLayout.LayoutParams(
                dp(SWIPE_ACTION_DP), FrameLayout.LayoutParams.MATCH_PARENT);
        editParams.gravity = Gravity.START;
        editParams.topMargin = dp(6);
        editParams.bottomMargin = dp(6);
        shell.addView(editAction, editParams);

        final View deleteAction = swipeAction(R.drawable.ic_code_delete, R.string.codes_delete,
                M3.ERROR_CONTAINER, M3.ERROR);
        FrameLayout.LayoutParams deleteParams = new FrameLayout.LayoutParams(
                dp(SWIPE_ACTION_DP), FrameLayout.LayoutParams.MATCH_PARENT);
        deleteParams.gravity = Gravity.END;
        deleteParams.topMargin = dp(6);
        deleteParams.bottomMargin = dp(6);
        shell.addView(deleteAction, deleteParams);
        // 触摸监听里靠这个拿到两侧操作块
        shell.setTag(new View[]{editAction, deleteAction});

        final LinearLayout row = new com.takegai.fastcode.widget.FlatLinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(UiSkin.card(activity, style, dark, false));
        row.setMinimumHeight(dp(84));
        row.setLayoutParams(new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));
        int padH = dp(18);
        row.setPadding(padH, dp(14), padH, dp(14));

        // 左边：码值 + 来源，都靠左排
        LinearLayout texts = new LinearLayout(activity);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setGravity(Gravity.START);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        // 码值 + 预设取件点胶囊排一行：胶囊紧跟码值，一眼看出在哪个站
        LinearLayout codeLine = new LinearLayout(activity);
        codeLine.setOrientation(LinearLayout.HORIZONTAL);
        codeLine.setGravity(Gravity.CENTER_VERTICAL);
        codeLine.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView code = new TextView(activity);
        code.setText(item.code);
        code.setTextSize(Tokens.TypeScale.HEADLINE);
        code.setTextColor(ink(dark, true));
        code.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        // 行高必须在定完字号与字体之后算：applyLineHeight 读的是当前字体的度量，
        // 换成 bold 之后再补算，行盒才会和布局里的 ts_line_xxx 一致
        M3.applyLineHeight(code);
        code.setLetterSpacing(0.01f);
        code.setSingleLine(true);
        code.setEllipsize(android.text.TextUtils.TruncateAt.END);
        codeLine.addView(code);

        // 没有预设标签就什么都不加，码后面不留空位；添加入口在右滑的编辑弹窗里
        if (!android.text.TextUtils.isEmpty(item.addrLabel)) {
            LinearLayout.LayoutParams pointParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, dp(24));
            pointParams.leftMargin = dp(8);
            codeLine.addView(pointChip(item), pointParams);
        }
        texts.addView(codeLine);

        TextView detail = new TextView(activity);
        detail.setText(detailOf(item));
        detail.setTextSize(Tokens.TypeScale.CAPTION);
        M3.applyLineHeight(detail);
        detail.setTextColor(ink(dark, false));
        detail.setGravity(Gravity.START);
        detail.setSingleLine(true);
        detail.setEllipsize(android.text.TextUtils.TruncateAt.END);
        detail.setPadding(0, dp(4), 0, 0);
        texts.addView(detail);
        row.addView(texts);

        row.setClickable(true);
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                CodesActions.copy(activity, item.code);
            }
        });

        row.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                startDrag(shell, row);
                return true;
            }
        });
        // 交给 MochiPress 串接：按压反馈旁听，消费权归这里的滑动 / 拖拽
        MochiPress.claim(row, new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    dragDownRawY = event.getRawY();
                    downX = event.getRawX();
                    downY = event.getRawY();
                    swipeDownX = downX;
                    swipeCard = null;
                    swiping = false;
                    if (swipeVelocity != null) {
                        swipeVelocity.recycle();
                    }
                    swipeVelocity = VelocityTracker.obtain();
                    swipeVelocity.addMovement(event);
                    return false;
                }
                if (swipeVelocity != null) {
                    swipeVelocity.addMovement(event);
                }
                // 长按之后优先走上下拖动
                if (dragView == shell) {
                    if (action == MotionEvent.ACTION_MOVE) {
                        dragTo(event.getRawY());
                        return true;
                    }
                    if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                        endDrag();
                        return true;
                    }
                    return false;
                }
                if (action == MotionEvent.ACTION_MOVE) {
                    float dx = event.getRawX() - swipeDownX;
                    float dy = event.getRawY() - downY;
                    if (!swiping) {
                        int slop = ViewConfiguration.get(activity).getScaledTouchSlop();
                        // 横向意图明显才接管，否则留给外层 ScrollView 纵向滚动
                        if (Math.abs(dx) > slop && Math.abs(dx) > Math.abs(dy) * 1.35f) {
                            beginSwipe(v);
                        }
                    }
                    if (swiping) {
                        moveSwipe(dx);
                        return true;
                    }
                    return false;
                }
                if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    if (swiping) {
                        float vx = 0f;
                        if (swipeVelocity != null) {
                            if (action == MotionEvent.ACTION_UP) {
                                swipeVelocity.computeCurrentVelocity(1000);
                                vx = swipeVelocity.getXVelocity();
                            }
                            swipeVelocity.recycle();
                            swipeVelocity = null;
                        }
                        float tx = action == MotionEvent.ACTION_CANCEL ? 0f : v.getTranslationX();
                        endSwipe(tx, vx, item);
                        return true;
                    }
                    return false;
                }
                return false;
            }
        });
        shell.addView(row);
        return shell;
    }

    /** 码后面那枚预设取件点胶囊：只有已经有标签时才出现，点它可改 / 清除 */
    private View pointChip(final PickupCode item) {
        TextView chip = new TextView(activity);
        chip.setText(item.addrLabel);
        chip.setTextSize(11f);
        chip.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        chip.setTextColor(M3.color(activity, M3.ON_SECONDARY_CONTAINER));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(M3.color(activity, M3.SECONDARY_CONTAINER));
        bg.setCornerRadius(dp(12));
        chip.setBackground(bg);
        chip.setGravity(Gravity.CENTER);
        chip.setPadding(dp(10), 0, dp(10), 0);
        chip.setMinHeight(dp(24));
        chip.setClickable(true);
        chip.setFocusable(true);
        chip.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                CodesActions.pickPoint(activity, item, new Runnable() {
                    @Override
                    public void run() {
                        render();
                        if (onChange != null) {
                            onChange.run();
                        }
                    }
                });
            }
        });
        return chip;
    }

    /** 滑动露出的操作块：半透明 tonal 胶囊 + 图标 + 小字，颜色走强调色，整体更淡 */
    private View swipeAction(int iconRes, int textRes, int fillRole, int inkRole) {
        int ink = M3.color(activity, inkRole);
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        // 胶囊底色只留一半透明度，滑出来是「淡淡的色块」，不是深色砖
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(withAlpha(M3.color(activity, fillRole), 0.5f));
        bg.setCornerRadius(dp(M3.R_LG));
        box.setBackground(bg);

        ImageView icon = new ImageView(activity);
        icon.setImageResource(iconRes);
        icon.setColorFilter(ink);
        icon.setAlpha(0.9f);
        box.addView(icon, new LinearLayout.LayoutParams(dp(20), dp(20)));

        TextView label = new TextView(activity);
        label.setText(textRes);
        label.setTextSize(11f);
        label.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        label.setTextColor(ink);
        label.setAlpha(0.9f);
        label.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        labelParams.topMargin = dp(4);
        box.addView(label, labelParams);

        box.setAlpha(0f);
        box.setScaleX(0.86f);
        box.setScaleY(0.86f);
        return box;
    }

    private static int withAlpha(int color, float factor) {
        int alpha = Math.round(android.graphics.Color.alpha(color) * factor);
        return (color & 0x00FFFFFF) | (alpha << 24);
    }

    // ------------------------------------------------------------ 左右滑动

    /** 横向滑动超过触摸阈值：接管手势，停止按压反馈与长按 */
    private void beginSwipe(View card) {
        // 上一次松手的弹簧可能还没停，先取消，避免和手指抢 translationX
        cancelSwipeSpring();
        swipeCard = card;
        swipeShell = (View) card.getParent();
        Object tag = swipeShell == null ? null : swipeShell.getTag();
        if (tag instanceof View[]) {
            View[] actions = (View[]) tag;
            swipeEditAction = actions[0];
            swipeDeleteAction = actions[1];
        } else {
            swipeEditAction = null;
            swipeDeleteAction = null;
        }
        swipeActionWidth = dp(SWIPE_ACTION_DP);
        swiping = true;
        // 手指已经横向移动，长按不能再触发
        card.cancelLongPress();
        // 按压反馈每帧会写 translationX，先让它让出
        MochiPress.suspend(card);
        card.animate().cancel();
        if (card.getParent() != null) {
            card.getParent().requestDisallowInterceptTouchEvent(true);
        }
    }

    /** 跟手平移卡片：超过操作区宽度后加阻尼，操作块按进度淡入并回弹放大 */
    private void moveSwipe(float dx) {
        if (swipeCard == null) {
            return;
        }
        float limit = swipeActionWidth * 1.18f;
        float tx = dx;
        if (Math.abs(tx) > limit) {
            tx = Math.signum(dx) * (limit + (Math.abs(dx) - limit) * 0.16f);
        }
        swipeCard.setTranslationX(tx);
        float progress = Math.min(1f, Math.abs(tx) / (float) swipeActionWidth);
        if (tx < 0) {
            applyActionProgress(swipeDeleteAction, progress);
            applyActionProgress(swipeEditAction, 0f);
        } else {
            applyActionProgress(swipeEditAction, progress);
            applyActionProgress(swipeDeleteAction, 0f);
        }
    }

    private void applyActionProgress(View action, float progress) {
        if (action == null) {
            return;
        }
        action.setAlpha(progress);
        float scale = 0.86f + 0.14f * progress;
        action.setScaleX(scale);
        action.setScaleY(scale);
    }

    /** 松手结算：跟手速度 + 距离一起决定是否触发；回弹 / 滑开都交给 mochi 弹簧 */
    private void endSwipe(float tx, float velocityX, final PickupCode item) {
        final View card = swipeCard;
        final View shell = swipeShell;
        final View editAction = swipeEditAction;
        final View deleteAction = swipeDeleteAction;
        final float actionWidth = swipeActionWidth;
        boolean toward = tx != 0f && Math.signum(velocityX) == Math.signum(tx);
        boolean fling = Math.abs(velocityX) > 1100f && toward
                && Math.abs(tx) > actionWidth * 0.35f;
        final boolean fired = Math.abs(tx) >= dp(SWIPE_TRIGGER_DP) || fling;
        swiping = false;
        swipeCard = null;
        swipeShell = null;
        swipeEditAction = null;
        swipeDeleteAction = null;
        if (card == null) {
            return;
        }
        if (card.getParent() != null) {
            card.getParent().requestDisallowInterceptTouchEvent(false);
        }
        cancelSwipeSpring();
        if (!fired) {
            // 没到阈值：mochi 松手档带一点回弹地归位
            swipeSpring = springCard(card, 0f, velocityX,
                    Tokens.MochiMotion.PRESS_RELEASE_RESPONSE,
                    Tokens.MochiMotion.PRESS_RELEASE_DAMPING, null);
            fadeAction(editAction);
            fadeAction(deleteAction);
            return;
        }
        if (tx < 0) {
            // 左滑删除：mochi 收起档（临界阻尼、不回弹）滑到操作区，再收高度
            swipeSpring = springCard(card, -actionWidth, velocityX,
                    Tokens.MochiMotion.SETTLE_RESPONSE,
                    Tokens.MochiMotion.SETTLE_DAMPING,
                    new Runnable() {
                        @Override
                        public void run() {
                            collapseRow(shell, item);
                        }
                    });
            if (editAction != null) {
                editAction.setAlpha(0f);
            }
        } else {
            // 右滑编辑：卡片按松手档弹回，编辑框同时打开
            swipeSpring = springCard(card, 0f, velocityX,
                    Tokens.MochiMotion.PRESS_RELEASE_RESPONSE,
                    Tokens.MochiMotion.PRESS_RELEASE_DAMPING, null);
            fadeAction(editAction);
            fadeAction(deleteAction);
            CodesActions.edit(activity, item, new Runnable() {
                @Override
                public void run() {
                    render();
                    if (onChange != null) {
                        onChange.run();
                    }
                }
            });
        }
    }

    /** 用 mochi 弹簧把卡片 translationX 推到目标，速度从手指继承 */
    private Runnable springCard(final View card, float target, float velocity,
                                float response, float damping, final Runnable done) {
        MochiSpring spring = new MochiSpring(card.getTranslationX(), response, damping);
        spring.target = target;
        spring.velocity = Math.max(-6000f, Math.min(6000f, velocity));
        return UiMotion.spring(spring, card, new UiMotion.SpringFrame() {
            @Override
            public void onSpringFrame(float value) {
                card.setTranslationX(value);
            }
        }, done);
    }

    private void cancelSwipeSpring() {
        if (swipeSpring != null) {
            swipeSpring.run();
            swipeSpring = null;
        }
    }

    /** 透明度不跟弹簧：mochi 的效果层是快速收束的缓动 */
    private void fadeAction(View action) {
        if (action == null) {
            return;
        }
        action.animate().alpha(0f).scaleX(0.86f).scaleY(0.86f)
                .setDuration(110)
                .setInterpolator(UiMotion.out())
                .start();
    }

    /** 删除尾段：高度按 mochi 收起档收到 0，透明度走缓动，再删库重画 */
    private void collapseRow(final View shell, final PickupCode item) {
        if (shell == null) {
            finishDelete(item);
            return;
        }
        final int fromHeight = shell.getHeight();
        final int fromMargin = dp(8);
        MochiSpring spring = new MochiSpring(1f,
                Tokens.MochiMotion.SETTLE_RESPONSE,
                Tokens.MochiMotion.SETTLE_DAMPING);
        spring.target = 0f;
        spring.setEpsilon(0.002f);
        swipeSpring = UiMotion.spring(spring, shell, new UiMotion.SpringFrame() {
            @Override
            public void onSpringFrame(float value) {
                if (shell.getLayoutParams() instanceof LinearLayout.LayoutParams) {
                    LinearLayout.LayoutParams lp =
                            (LinearLayout.LayoutParams) shell.getLayoutParams();
                    lp.height = Math.round(fromHeight * value);
                    lp.bottomMargin = Math.round(fromMargin * value);
                    shell.setLayoutParams(lp);
                }
            }
        }, new Runnable() {
            @Override
            public void run() {
                finishDelete(item);
            }
        });
        shell.animate().alpha(0f).setDuration(160)
                .setInterpolator(UiMotion.out()).start();
    }

    private void finishDelete(PickupCode item) {
        CodeStore.remove(activity, item.code);
        com.takegai.fastcode.UiToast.show(activity, R.string.codes_deleted);
        render();
        if (onChange != null) {
            onChange.run();
        }
    }

    /** 卡片底部操作按钮：三等分、40dp 高、同一套底和字色 */
    private TextView actionButton(Activity activity, boolean dark, String label,
                                  int colorRes, int startMargin) {
        TextView button = new TextView(activity);
        button.setText(label);
        button.setTextSize(Tokens.TypeScale.CAPTION);
        M3.applyLineHeight(button);
        button.setTextColor(activity.getResources().getColor(colorRes));
        button.setBackground(UiSkin.chip(activity, false, dark));
        button.setGravity(Gravity.CENTER);
        button.setClickable(true);
        button.setFocusable(true);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.MATCH_PARENT, 1f);
        params.leftMargin = startMargin;
        button.setLayoutParams(params);
        return button;
    }

    // ------------------------------------------------------------ 长按拖动排序

    /** 长按：进入拖动状态，顺手把外层的 ScrollView 拦下来，免得它半路抢手势 */
    private void startDrag(View shell, View card) {
        if (container.getChildCount() < 2) {
            return;
        }
        dragView = shell;
        // 按压反馈正在每帧写 scale/translation，先让它让出这个 View
        MochiPress.suspend(card);
        dragFrom = container.indexOfChild(shell);
        dragSlot = dragFrom;
        // 行距 = 卡片高度 + bottomMargin(8dp)，用 dp(8) 会逐行累积错位
        int margin = 0;
        android.view.ViewGroup.LayoutParams lp = shell.getLayoutParams();
        if (lp instanceof LinearLayout.LayoutParams) {
            margin = ((LinearLayout.LayoutParams) lp).bottomMargin;
        }
        rowStride = shell.getHeight() + margin;
        if (rowStride <= 0) {
            rowStride = dp(94);
        }
        // 长按发生在 DOWN 之后，起点要回到按下时的位置，否则一进拖动就跳一行
        dragDownRawY = downY;
        // 上一次滑动可能还留着横向位移 / 弹簧，拖动前先归零
        cancelSwipeSpring();
        card.animate().cancel();
        card.setTranslationX(0f);
        shell.setElevation(dp(8));
        shell.setAlpha(0.96f);
        shell.getParent().requestDisallowInterceptTouchEvent(true);
    }

    /** 手指移动：被拖的那行跟手，其余行按行高整块让位——全程只改 translationY */
    private void dragTo(float rawY) {
        if (dragView == null) {
            return;
        }
        float dy = rawY - dragDownRawY;
        dragView.setTranslationY(dy);

        int slot = dragFrom + Math.round(dy / (float) rowStride);
        int max = container.getChildCount() - 1;
        if (slot < 0) {
            slot = 0;
        } else if (slot > max) {
            slot = max;
        }
        if (slot != dragSlot) {
            dragSlot = slot;
            shiftOthers();
        }
    }

    /** 其余行瞬间摆到新位置上，没有动画就不会一帧一帧地重启动画 */
    private void shiftOthers() {
        int count = container.getChildCount();
        for (int i = 0; i < count; i++) {
            View child = container.getChildAt(i);
            if (child == dragView) {
                continue;
            }
            int newSlot = i;
            if (i > dragFrom && i <= dragSlot) {
                newSlot = i - 1;
            } else if (i < dragFrom && i >= dragSlot) {
                newSlot = i + 1;
            }
            child.setTranslationY((newSlot - i) * rowStride);
        }
    }

    /** 松手：把新顺序一次写盘，然后重画把位移清零 */
    private void endDrag() {
        if (dragView == null) {
            return;
        }
        dragView.getParent().requestDisallowInterceptTouchEvent(false);
        dragView.setAlpha(1f);
        dragView.setTranslationY(0f);
        dragView.setElevation(0f);
        dragView = null;

        if (dragSlot != dragFrom && shown.size() > dragFrom && dragSlot < shown.size()) {
            List<String> order = new ArrayList<String>(shown);
            String moved = order.remove(dragFrom);
            order.add(dragSlot, moved);
            CodeStore.reorder(activity, order);
            render();
            if (onChange != null) {
                onChange.run();
            }
        } else {
            // 没挪到别处，摆回去就好
            render();
        }
    }

    /**
     * 码值下方那一行：快递 · 取件点 · 地址。
     *
     * <p>原来 meta 和地址分两行、都靠左堆着，右边空一大块，地址长时卡片还被撑高。
     * 现在合成一行、居中留白由单行省略自然处理：先显示最有用的「快递 + 取件点」，
     * 地址接在后面，放不下就从尾部省略。</p>
     */
    private String detailOf(PickupCode item) {
        // 取件点（具体驿站 / 柜机名）比街道地址更精确，优先用它；没有再退回完整地址。
        String where = android.text.TextUtils.isEmpty(item.place)
                ? extraOf(item) : item.place;
        StringBuilder sb = new StringBuilder();
        // 物品是用户自己填的，最有用（一眼知道这趟取的是啥），排在这行最前面
        sb.append(item.goods == null ? "" : item.goods);
        // 预设标签已经做成码值后面的胶囊，这里不再重复
        if (!android.text.TextUtils.isEmpty(item.courier)) {
            if (sb.length() > 0) {
                sb.append(" · ");
            }
            sb.append(item.courier);
        }
        if (!android.text.TextUtils.isEmpty(where)) {
            if (sb.length() > 0) {
                sb.append(" · ");
            }
            sb.append(where);
        }
        if (android.text.TextUtils.isEmpty(where)
                && !android.text.TextUtils.isEmpty(item.tracking)) {
            // 没认出驿站 / 地址时，单号是唯一能帮用户对号的信息
            if (sb.length() > 0) {
                sb.append(" · ");
            }
            sb.append(item.tracking);
        }
        if (sb.length() == 0) {
            // 没有快递/取件点可显示时，退回真实来源（短信 / 通知 / 手动），
            // 不能一律写「手动」——短信桥进来的码会被误认成手输
            sb.append(android.text.TextUtils.isEmpty(item.source)
                    ? activity.getString(R.string.codes_source_manual) : item.source);
        }
        // 待取太久的件、自动识别但没认出快递/驿站的裸码，直接在第二行提示
        if (CodeHints.maybeExpired(item)) {
            sb.append(" · ").append(activity.getString(R.string.codes_hint_expired));
        }
        if (CodeHints.needsReview(item)) {
            sb.append(" · ").append(activity.getString(R.string.codes_hint_review));
        }
        return sb.toString();
    }

    /** 「码 · 快递 · 取件点」一行，缺的字段自动跳过 */
    private String metaOf(PickupCode item) {
        StringBuilder sb = new StringBuilder();
        if (!android.text.TextUtils.isEmpty(item.courier)) {
            sb.append(item.courier);
        }
        if (!android.text.TextUtils.isEmpty(item.place)) {
            if (sb.length() > 0) {
                sb.append(" · ");
            }
            sb.append(item.place);
        }
        if (item.taken) {
            if (sb.length() > 0) {
                sb.append(" · ");
            }
            sb.append(activity.getString(R.string.codes_taken));
        }
        if (sb.length() == 0) {
            sb.append(android.text.TextUtils.isEmpty(item.source)
                    ? activity.getString(R.string.codes_source_manual) : item.source);
        }
        return sb.toString();
    }

    /** 第二行：地址（用户明确不要快递单号，tracking 字段不再展示），没有就返回空串 */
    private String extraOf(PickupCode item) {
        return android.text.TextUtils.isEmpty(item.address) ? "" : item.address;
    }

    private int ink(boolean dark, boolean primary) {
        return com.takegai.fastcode.M3.color(activity,
                primary ? com.takegai.fastcode.M3.ON_SURFACE
                        : com.takegai.fastcode.M3.ON_SURFACE_VARIANT);
    }

    private int dp(float value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
