package com.takegai.fastcode.widget;

import android.content.Context;
import android.util.AttributeSet;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.takegai.fastcode.JumpManager;
import com.takegai.fastcode.M3;
import com.takegai.fastcode.M3Icons;
import com.takegai.fastcode.R;
import com.takegai.fastcode.Tokens;

/**
 * 首页入口行（Material 3 ListItem）。
 *
 * <p>结构：32dp 圆角图标磁贴 → 加粗入口名称 → 细 chevron。整行是一张
 * surface-container-low 卡片，点击有状态层；长按进入拖动模式，由
 * {@link IconRowLayout} 负责换位。</p>
 *
 * <p>2 列 / 3 列时切成「图标在上、名字在下」，去掉 chevron，避免名字被挤成省略号。</p>
 */
public class EntryButton extends LinearLayout {

    private ImageView icon;
    private TextView label;
    private ImageView arrow;

    /** 多列网格：图标在上、名字在下，名字允许折两行 */
    private boolean gridMode;

    /** 正在被长按拖动：底色从磨砂换成液态玻璃 */
    private boolean dragging;

    public EntryButton(Context context) {
        super(context);
        initRow();
    }

    public EntryButton(Context context, AttributeSet attrs) {
        super(context, attrs);
        initRow();
    }

    public EntryButton(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        initRow();
    }

    private void initRow() {
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setClipToOutline(true);
        // 背景是玻璃 Drawable，它自己不带 outline；给 View 一条圆角轮廓，
        // 拖动时的 elevation 阴影和圆角裁剪才还在
        final float radiusPx = getResources().getDisplayMetrics().density * M3.R_LG;
        setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(android.view.View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radiusPx);
            }
        });
        applyGlassBackground();

        icon = new ImageView(getContext());
        icon.setLayoutParams(new LayoutParams(dp(32), dp(32)));
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        // 品牌图标本身已是纯色圆形，直接呈现；不再套一层淡蓝圆角磁贴，
        // 否则出现「圆图标 + 方磁贴」的双层冲突（视觉不统一的根源）。
        icon.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(icon);

        label = new TextView(getContext());
        LayoutParams labelParams = new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f);
        labelParams.setMarginStart(dp(12));
        label.setLayoutParams(labelParams);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, Tokens.TypeScale.TITLE);
        label.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        // 行高在设完字体之后折算（applyLineHeight 读当前字体度量）
        M3.applyLineHeight(label);
        label.setTextColor(M3.ink(getContext()));
        label.setSingleLine(true);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        label.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(label);

        arrow = new ImageView(getContext());
        LayoutParams arrowParams = new LayoutParams(dp(16), dp(16));
        arrowParams.setMarginStart(dp(8));
        arrow.setLayoutParams(arrowParams);
        arrow.setImageDrawable(M3Icons.tinted(getContext(), M3Icons.CHEVRON,
                M3.inkVariant(getContext())));
        arrow.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(arrow);

        applyEntryLook();
    }

    /**
     * 入口下标，与 {@link JumpManager.Entry} 的顺序一一对应：
     * 0 菜鸟身份码 / 1 淘宝身份码 / 2 淘宝菜鸟驿站 / 3 拼多多身份码 / 4 拼多多取快递 / 5 京东身份码 /
     * 6 淘宝查询 / 7 拼多多查询 / 8 京东查询 / 9 抖音查询 / 10 抖音极速版查询 / 11 快手查询 / 12 得物查询 / 13 小红书查询 /
     * 14 淘宝闪购查询 / 15 美团查询。
     *
     * <p>新增入口必须在这里补一行：认不出的 id 会退回 0，被菜鸟那行顶掉，
     * 表现就是"列表里怎么都看不到新入口"。</p>
     */
    public int getEntryIndex() {
        int id = getId();
        if (id == R.id.btn_cainiao_code) {
            return 0;
        }
        if (id == R.id.btn_taobao_code) {
            return 1;
        }
        if (id == R.id.btn_taobao_cainiao) {
            return 2;
        }
        if (id == R.id.btn_pdd_code) {
            return 3;
        }
        if (id == R.id.btn_pdd_pick) {
            return 4;
        }
        if (id == R.id.btn_jd_code) {
            return 5;
        }
        if (id == R.id.btn_taobao_pending) {
            return 6;
        }
        if (id == R.id.btn_pdd_pending) {
            return 7;
        }
        if (id == R.id.btn_jd_pending) {
            return 8;
        }
        if (id == R.id.btn_douyin_pending) {
            return 9;
        }
        if (id == R.id.btn_douyin_lite_pending) {
            return 10;
        }
        if (id == R.id.btn_kuaishou_pending) {
            return 11;
        }
        if (id == R.id.btn_dewu_pending) {
            return 12;
        }
        if (id == R.id.btn_xhs_pending) {
            return 13;
        }
        if (id == R.id.btn_eleme_pending) {
            return 14;
        }
        if (id == R.id.btn_meituan_order) {
            return 15;
        }
        // 认不出的 id 一律当中第一个（Entry 表由 IconRowLayout 按 id 反查）
        return 0;
    }

    public void setUiStyle(int style) {
        setUiStyle(style, false);
    }

    /**
     * 深浅色 / 风格切换时重设整行。
     *
     * <p>M3 下三套风格共用同一套语义色，差异只在页面底色；行本身一律
     * surface-container-low，不再出现「一张卡一个样」的情况。</p>
     */
    public void setUiStyle(int style, boolean dark) {
        arrow.setVisibility(gridMode ? GONE : VISIBLE);
        applyGlassBackground();
        label.setTextColor(M3.ink(getContext()));
        arrow.setImageDrawable(M3Icons.tinted(getContext(), M3Icons.CHEVRON,
                M3.inkVariant(getContext())));
        // 入口卡一律贴地：真机（MIUI）上给半透明背景加 elevation，阴影会从卡面
        // 透出来把整张卡压成灰块。液态的边界交给材质自身的倒角高光。
        setElevation(0f);
    }

    /** 下标 -> 入口（下标就是 Entry 的序号，越界时退回第一个） */
    private static JumpManager.Entry entryOf(int index) {
        JumpManager.Entry[] all = JumpManager.Entry.values();
        if (index < 0 || index >= all.length) {
            return all[0];
        }
        return all[index];
    }

    /**
     * 多列网格模式：二列 / 三列时格子很窄，改成图标在上、名字在下，
     * 名字占满整格宽度并允许折两行。
     */
    public void setGridMode(boolean grid) {
        this.gridMode = grid;
        LayoutParams iconParams = (LayoutParams) icon.getLayoutParams();
        iconParams.width = dp(grid ? 28 : 32);
        iconParams.height = dp(grid ? 28 : 32);
        icon.setLayoutParams(iconParams);

        LayoutParams labelParams = (LayoutParams) label.getLayoutParams();
        if (grid) {
            setOrientation(VERTICAL);
            setGravity(Gravity.CENTER);
            labelParams.width = LayoutParams.MATCH_PARENT;
            labelParams.weight = 0f;
            labelParams.setMarginStart(0);
            labelParams.topMargin = dp(7);
            label.setLayoutParams(labelParams);
            label.setGravity(Gravity.CENTER_HORIZONTAL);
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, Tokens.TypeScale.FOOTNOTE);
            M3.applyLineHeight(label);
            label.setSingleLine(false);
            label.setMaxLines(2);
            label.setEllipsize(null);
        } else {
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            labelParams.width = 0;
            labelParams.weight = 1f;
            labelParams.setMarginStart(dp(12));
            labelParams.topMargin = 0;
            label.setLayoutParams(labelParams);
            label.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, Tokens.TypeScale.TITLE);
            M3.applyLineHeight(label);
            label.setSingleLine(true);
            label.setMaxLines(1);
            label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        }
        arrow.setVisibility(gridMode ? GONE : VISIBLE);
    }

    /**
     * 长按拿起来 / 放下。
     *
     * <p>静止是磨砂（奶白、柔光、无锐边），拿起来换成液态（薄纱、倒角高光、贴边色散）——
     * 手上一拿起，这块面从「磨过的」变成「有水膜的」，对应实体上的两种玻璃。</p>
     */
    public void setDragging(boolean value) {
        if (dragging == value) {
            return;
        }
        dragging = value;
        applyGlassBackground();
    }

    /**
     * 静止态材质：设置里开了「入口液态玻璃」就整块都用液态（薄纱 + 倒角高光），
     * 关着时维持磨砂白卡，只有长按拿起来的瞬间换液态。
     */
    private void applyGlassBackground() {
        boolean liquid = dragging
                || com.takegai.fastcode.ThemeManager.isEntryLiquid(getContext());
        setBackground(liquid
                ? M3.liquidCard(getContext())
                : M3.frostedCard(getContext()));
    }

    /** 图标与文字都跟入口下标绑定，改下标即可换内容 */
    private void applyEntryLook() {
        if (icon == null || label == null) {
            return;
        }
        int index = getEntryIndex();
        int res = iconRes(index);
        if (res != 0) {
            icon.setImageResource(res);
        } else {
            // 没有对应 PNG 的入口（小红书）当场画一张，APK 里不新增图片文件
            icon.setImageDrawable(com.takegai.fastcode.UiSkin.xhsIcon(getContext()));
        }
        label.setText(labelRes(index));
        // 行内 icon / 文字 / 箭头都被标成「无障碍不感兴趣」，整行的语义必须由
        // 容器自己扛：不然 TalkBack 扫到这 16 个入口时全是「未加标签，双击即可激活」。
        setContentDescription(labelRes(index) == 0
                ? "" : getContext().getString(labelRes(index)));
    }

    private static int iconRes(int index) {
        return WidgetEntries.iconRes(entryOf(index));
    }

    private static int labelRes(int index) {
        return JumpManager.titleRes(entryOf(index));
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
