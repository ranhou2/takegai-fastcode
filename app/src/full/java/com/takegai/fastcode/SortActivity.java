package com.takegai.fastcode;

import android.app.Activity;
import android.content.res.Resources;
import android.graphics.Color;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.takegai.fastcode.code.CodeMeta;
import com.takegai.fastcode.code.CodeStore;
import com.takegai.fastcode.code.PickupCode;

import java.util.ArrayList;
import java.util.List;

/**
 * 取件码排序界面：桌面小组件受 RemoteViews 限制没法长按拖动，这个页面补上那一步。
 *
 * <p>从「二十格 / 十二格」组件的码值区点进来，长按一行上下拖动改顺序，写盘走
 * {@link CodeStore#reorder}；点右侧「已取」标记已取、这一行消失。改动会由 CodeStore.save()
 * 自动刷新桌面所有取件码组件，返回桌面就是新顺序。</p>
 */
public class SortActivity extends Activity {

    private LinearLayout container;
    private List<PickupCode> shown;

    // 拖动状态（照搬首页 code/CodesPanel 的成熟做法：只改 translationY，松手一次写盘）
    private View dragView;
    private int dragFrom;
    private int dragSlot;
    private float dragDownRawY;
    private int rowStride;

    private boolean dark;
    private int primary;
    private int secondary;
    private int accent;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        dark = ThemeManager.isDark(this);
        setTheme(dark ? R.style.AppTheme_Dark : R.style.AppTheme_Light);
        super.onCreate(savedInstanceState);

        Resources r = getResources();
        primary = M3.color(dark, M3.ON_SURFACE);
        secondary = M3.color(dark, M3.ON_SURFACE_VARIANT);
        accent = M3.color(dark, M3.PRIMARY);

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(20);
        root.setPadding(pad, dp(16), pad, dp(28));

        TextView title = new TextView(this);
        title.setText(R.string.sort_title);
        title.setTextColor(primary);
        title.setTextSize(Tokens.TypeScale.HEADLINE);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        // 行高在定完字体之后算：applyLineHeight 读的是当前字体度量
        M3.applyLineHeight(title);
        root.addView(title);

        TextView hint = new TextView(this);
        hint.setText(R.string.sort_hint);
        hint.setTextColor(secondary);
        hint.setTextSize(Tokens.TypeScale.CAPTION);
        M3.applyLineHeight(hint);
        hint.setPadding(0, dp(4), 0, 0);
        root.addView(hint);

        container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        cp.topMargin = dp(16);
        root.addView(container, cp);

        TextView done = new TextView(this);
        done.setText(R.string.sort_done);
        done.setTextColor(Color.WHITE);
        done.setTextSize(Tokens.TypeScale.BODY);
        M3.applyLineHeight(done);
        done.setGravity(Gravity.CENTER);
        done.setPadding(dp(20), dp(12), dp(20), dp(12));
        done.setBackground(UiSkin.primaryPill(this, dark));
        done.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        LinearLayout.LayoutParams dp2 = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        dp2.topMargin = dp(24);
        root.addView(done, dp2);

        scroll.addView(root, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        setContentView(scroll);
        UiSkin.applySystemBars(this, ThemeManager.getUiStyle(this), dark);
        render();
    }

    /** 用 pendingFirst：保持用户拖出来的保存顺序，不做地址分组 */
    private void render() {
        container.removeAllViews();
        dragView = null;
        shown = new ArrayList<PickupCode>();
        for (PickupCode item : CodeStore.pendingFirst(this)) {
            if (!item.taken) {
                shown.add(item);
            }
        }
        if (shown.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText(R.string.widget_codes_empty);
            empty.setTextColor(secondary);
            empty.setTextSize(Tokens.TypeScale.BODY);
            M3.applyLineHeight(empty);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, dp(48), 0, dp(48));
            container.addView(empty);
            return;
        }
        for (int i = 0; i < shown.size(); i++) {
            container.addView(rowOf(shown.get(i)));
        }
    }

    private View rowOf(final PickupCode item) {
        final LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(UiSkin.card(this, ThemeManager.getUiStyle(this), dark, false));
        row.setPadding(dp(14), dp(14), dp(14), dp(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(8);
        row.setLayoutParams(lp);

        TextView grip = new TextView(this);
        grip.setText("≡");
        grip.setTextColor(secondary);
        grip.setTextSize(Tokens.TypeScale.HEADLINE);
        M3.applyLineHeight(grip);
        grip.setPadding(0, 0, dp(12), 0);
        row.addView(grip);

        LinearInfo info = new LinearInfo(this, item, primary, secondary, accent);
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        row.addView(info, ip);

        TextView take = new TextView(this);
        take.setText(R.string.codes_take_short);
        take.setTextColor(accent);
        take.setTextSize(Tokens.TypeScale.CAPTION);
        M3.applyLineHeight(take);
        take.setPadding(dp(14), dp(8), dp(14), dp(8));
        take.setBackground(UiSkin.chip(this, false, dark));
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        take.setLayoutParams(tp);
        take.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                com.takegai.fastcode.code.TakeAnimation.play(row, new Runnable() {
                    @Override
                    public void run() {
                        CodeStore.setTaken(SortActivity.this, item.code, true);
                        render();
                        UiToast.show(SortActivity.this, R.string.codes_take_done);
                    }
                });
            }
        });
        row.addView(take);

        MochiPress.attach(take);
        row.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                startDrag(v);
                return true;
            }
        });
        // 交给 MochiPress 串接：按压反馈旁听，消费权仍归这里的拖拽
        MochiPress.claim(row, new View.OnTouchListener() {
            @Override
            public boolean onTouch(View v, MotionEvent event) {
                int action = event.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    dragDownRawY = event.getRawY();
                    return false;
                }
                if (dragView != v) {
                    return false;
                }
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
        });
        // 拖拽监听器已经通过 claim() 登记，这里不用再 attach
        return row;
    }

    private void startDrag(View view) {
        if (container.getChildCount() < 2) {
            return;
        }
        dragView = view;
        // 按压反馈正在每帧写 scale/translation，先让它让出这个 View
        MochiPress.suspend(view);
        dragFrom = container.indexOfChild(view);
        dragSlot = dragFrom;
        rowStride = view.getHeight() + dp(8);
        if (rowStride <= 0) {
            rowStride = dp(72);
        }
        view.setElevation(dp(8));
        view.setAlpha(0.96f);
        view.getParent().requestDisallowInterceptTouchEvent(true);
    }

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

    private void endDrag() {
        if (dragView == null) {
            return;
        }
        dragView.getParent().requestDisallowInterceptTouchEvent(false);
        dragView.setAlpha(1f);
        dragView = null;
        if (dragSlot != dragFrom && shown.size() > dragFrom && dragSlot < shown.size()) {
            List<String> order = new ArrayList<String>();
            for (PickupCode item : shown) {
                order.add(item.code);
            }
            String moved = order.remove(dragFrom);
            order.add(dragSlot, moved);
            CodeStore.reorder(this, order);
            render();
        } else {
            render();
        }
    }

    /** 每行左侧：快递两字简称 + 码值，两行排 */
    private static final class LinearInfo extends LinearLayout {
        LinearInfo(Activity a, PickupCode item, int primary, int secondary, int accent) {
            super(a);
            setOrientation(VERTICAL);
            String shortName = CodeMeta.courierShort(item.courier);
            if (TextUtils.isEmpty(shortName)) {
                shortName = a.getString(R.string.widget_grid_no_courier);
            }
            TextView courier = new TextView(a);
            courier.setText(shortName);
            courier.setTextColor(accent);
            courier.setTextSize(Tokens.TypeScale.LABEL);
            courier.setTypeface(null, android.graphics.Typeface.BOLD);
            M3.applyLineHeight(courier);
            addView(courier);

            TextView code = new TextView(a);
            code.setText(item.code);
            code.setTextColor(primary);
            code.setTextSize(Tokens.TypeScale.SECTION);
            code.setTypeface(null, android.graphics.Typeface.BOLD);
            M3.applyLineHeight(code);
            addView(code);
        }
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
