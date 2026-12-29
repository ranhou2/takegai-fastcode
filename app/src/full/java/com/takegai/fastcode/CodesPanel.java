package com.takegai.fastcode;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import com.takegai.fastcode.code.CodeExtractor;
import com.takegai.fastcode.code.CodeStore;
import com.takegai.fastcode.code.CodesActions;
import com.takegai.fastcode.code.PickupCode;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 取件码页：识别、保存、勾掉。<b>首页窗口里盖上来的一层 View</b>，不是 Activity。
 *
 * <p>为什么不做 Activity：见 {@link SettingsPanel} 的类注释——独立窗口会把首页
 * onStop、回收它的 Surface，返回时整屏重建正好压在退场动画上，就是「按返回愣一下」。
 * 这里跟设置页一样只动 {@code translationX}，首页一直活着。</p>
 *
 * <p>三条入口都汇到这里：别人分享一段文字过来（由 {@link CodesActivity} 转交）、
 * 从剪贴板粘贴、或者干脆手打。识别用 {@link CodeExtractor} 的正则，不联网、
 * 不上传、不申请任何权限。</p>
 */
public class CodesPanel {

    /** 宿主：Toast、startActivity、getString、各种 Store 调用都借它 */
    private final MainActivity host;
    /** 这一层的根（activity_codes 的 ScrollView） */
    private final View root;

    CodesPanel(MainActivity host, String sharedText) {
        this.host = host;
        this.root = android.view.LayoutInflater.from(host)
                .inflate(R.layout.activity_codes, null);

        style = ThemeManager.getUiStyle(host);
        dark = ThemeManager.isDark(host);
        inkPrimary = M3.color(dark, M3.ON_SURFACE);
        inkSecondary = M3.color(dark, M3.ON_SURFACE_VARIANT);
        accent = M3.color(dark, M3.PRIMARY);

        listView = (LinearLayout) findViewById(R.id.codes_list);
        emptyView = findViewById(R.id.codes_empty);
        emptyIcon = (ImageView) emptyView.findViewById(R.id.empty_icon);
        emptyTitle = (TextView) emptyView.findViewById(R.id.empty_title);
        emptySub = (TextView) emptyView.findViewById(R.id.empty_sub);
        // 空态文案在共享布局里没写死（颜色也得代码刷），这里补上
        emptyTitle.setText(R.string.codes_empty_title);
        emptySub.setText(R.string.codes_empty_sub);
        clearTaken = (TextView) findViewById(R.id.btn_clear_taken);
        clearTaken.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                clearTakenCodes();
            }
        });

        findViewById(R.id.btn_paste).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                recognizeFromClipboard();
            }
        });
        findViewById(R.id.btn_manual).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showManualDialog(null);
            }
        });

        applySkin();
        buildUndoBar();
        render();
        if (!TextUtils.isEmpty(sharedText)) {
            handleIncomingText(sharedText, host.getString(R.string.codes_source_share));
        }
    }

    /** 交给宿主挂到内容层上 */
    View getView() {
        return root;
    }

    /** 分享文字在系统分享面板里点进来时，取件码层可能已经开着，这时只补数据 */
    void acceptText(String text) {
        if (!TextUtils.isEmpty(text)) {
            handleIncomingText(text, host.getString(R.string.codes_source_share));
        }
    }

    /** 返回首页：先烘一帧首页，再滑出去 */
    boolean onBack() {
        host.warmUpHome();
        root.postDelayed(new Runnable() {
            @Override
            public void run() {
                UiMotion.panelOut(root, new Runnable() {
                    @Override
                    public void run() {
                        host.feature.dismissCodesLayer();
                    }
                });
            }
        }, 32);
        return true;
    }

    // ------------------------------------------------------------------ 宿主转发
    // 让页面代码保持原来「像在 Activity 里」的写法：下面这几个是所有需要改的地方。

    private View findViewById(int id) { return root.findViewById(id); }
    private String getString(int id) { return host.getString(id); }
    private String getString(int id, Object... args) { return host.getString(id, args); }
    private int dp(float value) { return Math.round(value * host.getResources().getDisplayMetrics().density); }

    private int style;
    private boolean dark;
    private int inkPrimary;
    private int inkSecondary;
    private int accent;

    private LinearLayout listView;
    /** 空态卡：共享布局 view_empty_state（图标 + 标题 + 说明），背景与配色 applySkin 里刷 */
    private View emptyView;
    private ImageView emptyIcon;
    private TextView emptyTitle;
    private TextView emptySub;
    /** 标题右边的「清空已取」，有已取记录时才显示 */
    private TextView clearTaken;

    /** 页面底色、标题、按钮一起跟着界面风格走，和首页保持一致 */
    private void applySkin() {
        findViewById(R.id.codes_root).setBackground(UiSkin.root(host, style, dark));

        TextView title = (TextView) findViewById(R.id.codes_title);
        title.setTextColor(inkPrimary);
        TextView subtitle = (TextView) findViewById(R.id.codes_subtitle);
        subtitle.setTextColor(inkSecondary);
        TextView footer = (TextView) findViewById(R.id.codes_footer);
        footer.setTextColor(inkSecondary);
        emptyTitle.setTextColor(inkPrimary);
        emptySub.setTextColor(inkSecondary);
        if (emptyIcon != null) {
            // 与首页空态同一套减法：无圆底磁贴，图标染灰
            emptyIcon.setBackground(null);
            emptyIcon.setPadding(0, 0, 0, 0);
            emptyIcon.setImageDrawable(M3Icons.tinted(host, M3Icons.BOX,
                    M3.color(host, M3.OUTLINE)));
        }
        emptyView.setBackground(null);
        clearTaken.setTextColor(inkSecondary);

        // 三枚独立按钮统一 V2 次按钮材质（与 MainActivity.applyChipLook 同源）
        TextView paste = (TextView) findViewById(R.id.btn_paste);
        paste.setBackground(M3.tonalButton(host));
        paste.setTextColor(inkSecondary);
        TextView manual = (TextView) findViewById(R.id.btn_manual);
        manual.setBackground(M3.tonalButton(host));
        manual.setTextColor(inkSecondary);
    }

    private void render() {
        // 待取的在前、已取的沉底；点了「已取」那条自己就下去了
        List<PickupCode> items = CodeStore.pendingGroupedByAddress(host);
        listView.removeAllViews();
        emptyView.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);

        int takenCount = 0;
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).taken) {
                takenCount++;
            }
        }
        // 一条已取都没有时不摆这个按钮，免得占着标题栏却点不出东西
        clearTaken.setVisibility(takenCount > 0 ? View.VISIBLE : View.GONE);
        // 只在第一次进来时逐张浮起：这个列表动辄十几条，每次都做会晃眼。
        // 也排在屏幕外的那些给了延迟也看不到，前八张足够覆盖一屏
        boolean animate = firstRender && UiMotion.enabled(host);
        for (int i = 0; i < items.size(); i++) {
            View row = rowOf(items.get(i));
            if (animate && i < 8) {
                UiMotion.armRise(row);
            }
            listView.addView(row);
            if (animate && i < 8) {
                UiMotion.playRise(row, i * Tokens.Motion.STAGGER);
            }
        }
        firstRender = false;
    }

    /**
     * 清掉所有「已取」记录。
     *
     * <p>只删 taken 的那些，待取的一条不动。这一下没有确认弹窗（用户已经点了
     * 「清空已取」，再问一遍很烦），改为在列表上方给一条 6 秒的轻量撤销条：
     * 点「撤销」把刚删的记录原样放回去，不点就自动收起。</p>
     */
    private void clearTakenCodes() {
        List<PickupCode> snapshot = CodeStore.all(host);
        List<PickupCode> removed = new ArrayList<PickupCode>();
        for (PickupCode item : snapshot) {
            if (item.taken) {
                removed.add(item);
            }
        }
        int count = CodeStore.removeTaken(host);
        if (count > 0) {
            showUndoBar(count, removed);
        }
        render();
    }

    /** PROBE 用：等价于点一下标题右边的「清空已取」 */
    void clearTakenForProbe() {
        clearTakenCodes();
    }

    // ------------------------------------------------------------------ 撤销条

    /** 列表上方的轻量撤销条；没有操作时一直 GONE，不占版面 */
    private LinearLayout undoBar;
    private TextView undoText;
    /** 上一次清空删掉的记录，撤销时原样放回 */
    private final List<PickupCode> undoItems = new ArrayList<PickupCode>();
    private final Handler undoHandler = new Handler(Looper.getMainLooper());
    private final Runnable hideUndo = new Runnable() {
        @Override
        public void run() {
            hideUndoBar();
        }
    };

    private void buildUndoBar() {
        if (!(root instanceof android.view.ViewGroup)) {
            return;
        }
        android.view.ViewGroup scroll = (android.view.ViewGroup) root;
        if (scroll.getChildCount() == 0
                || !(scroll.getChildAt(0) instanceof android.view.ViewGroup)) {
            return;
        }
        android.view.ViewGroup content = (android.view.ViewGroup) scroll.getChildAt(0);

        undoBar = new LinearLayout(host);
        undoBar.setOrientation(LinearLayout.HORIZONTAL);
        undoBar.setGravity(Gravity.CENTER_VERTICAL);
        undoBar.setMinimumHeight(dp(44));
        undoBar.setPadding(dp(16), dp(6), dp(6), dp(6));
        undoBar.setBackground(M3.round(host, M3.SECONDARY_CONTAINER, Tokens.Shape.CARD));
        undoBar.setVisibility(View.GONE);

        undoText = new TextView(host);
        undoText.setTextSize(Tokens.TypeScale.CAPTION);
        undoText.setTextColor(inkSecondary);
        undoText.setMaxLines(2);
        undoBar.addView(undoText, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView undo = new TextView(host);
        undo.setText(R.string.codes_undo);
        undo.setTextSize(Tokens.TypeScale.CAPTION);
        undo.setTypeface(Typeface.DEFAULT_BOLD);
        undo.setTextColor(accent);
        undo.setGravity(Gravity.CENTER);
        undo.setPadding(dp(14), dp(10), dp(14), dp(10));
        undo.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                undoClear();
            }
        });
        undoBar.addView(undo, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        // 放在两个识别按钮下面、空态 / 列表上面：用户刚点完标题旁「清空已取」，
        // 视线还停在页面上半部分，撤销条要出现在这里才看得到。
        content.addView(undoBar, Math.min(3, content.getChildCount()), lp);
    }

    private void showUndoBar(int count, List<PickupCode> items) {
        if (undoBar == null) {
            return;
        }
        undoItems.clear();
        undoItems.addAll(items);
        undoText.setText(getString(R.string.codes_cleared_taken, count));
        undoBar.setVisibility(View.VISIBLE);
        undoHandler.removeCallbacks(hideUndo);
        undoHandler.postDelayed(hideUndo, 6000);
    }

    private void hideUndoBar() {
        undoHandler.removeCallbacks(hideUndo);
        if (undoBar != null) {
            undoBar.setVisibility(View.GONE);
        }
        undoItems.clear();
    }

    private void undoClear() {
        if (undoItems.isEmpty()) {
            hideUndoBar();
            return;
        }
        int restored = CodeStore.restore(host, undoItems);
        if (restored > 0) {
            UiToast.show(host, getString(R.string.codes_cleared_undo_done, restored));
        }
        hideUndoBar();
        render();
    }

    /** 这个界面第一次画列表 —— 只有这一次做逐张浮起 */
    private boolean firstRender = true;

    /** 一行一张卡：左边码值和元信息，右边「复制」 */
    private View rowOf(final PickupCode item) {
        // 同首页：整行淡入时不需要离屏缓冲
        final LinearLayout card = new com.takegai.fastcode.widget.FlatLinearLayout(host);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(UiSkin.card(host, style, dark, false));
        int pad = dp(18);
        card.setPadding(pad, pad, pad, pad);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        card.setLayoutParams(lp);

        LinearLayout column = new LinearLayout(host);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView code = new TextView(host);
        code.setText(item.code);
        code.setTextSize(Tokens.TypeScale.HEADLINE);
        M3.applyLineHeight(code);
        code.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        code.setLetterSpacing(0.02f);
        code.setTextColor(item.taken ? inkSecondary : inkPrimary);
        if (item.taken) {
            code.setPaintFlags(code.getPaintFlags() | android.graphics.Paint.STRIKE_THRU_TEXT_FLAG);
        }
        column.addView(code);

        TextView meta = new TextView(host);
        meta.setText(metaOf(item));
        meta.setTextSize(Tokens.TypeScale.CAPTION);
        M3.applyLineHeight(meta);
        meta.setTextColor(inkSecondary);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        mp.topMargin = dp(4);
        column.addView(meta, mp);

        View addrLine = addressOf(item);
        if (addrLine != null) {
            LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ap.topMargin = dp(6);
            column.addView(addrLine, ap);
        }
        card.addView(column);

        TextView take = new TextView(host);
        take.setText(item.taken ? getString(R.string.codes_untake_short) : getString(R.string.codes_take_short));
        take.setTextSize(Tokens.TypeScale.CAPTION);
        M3.applyLineHeight(take);
        take.setTextColor(accent);
        take.setGravity(Gravity.CENTER);
        take.setPadding(dp(14), dp(8), dp(14), dp(8));
        take.setBackground(UiSkin.chip(host, false, dark));
        take.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!item.taken) {
                    // 标记已取：先滑出淡出，再改数据重画，没取的顶上来
                    com.takegai.fastcode.code.TakeAnimation.play(card, new Runnable() {
                        @Override
                        public void run() {
                            CodeStore.setTaken(host, item.code, true);
                            render();
                        }
                    });
                } else {
                    // 撤销已取：直接恢复，不放动画
                    CodeStore.setTaken(host, item.code, false);
                    render();
                }
            }
        });
        LinearLayout.LayoutParams takeParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        takeParams.rightMargin = dp(8);
        card.addView(take, takeParams);

        TextView copy = new TextView(host);
        copy.setText(R.string.codes_copy);
        copy.setTextSize(Tokens.TypeScale.CAPTION);
        M3.applyLineHeight(copy);
        copy.setTextColor(accent);
        copy.setGravity(Gravity.CENTER);
        copy.setPadding(dp(14), dp(8), dp(14), dp(8));
        copy.setBackground(UiSkin.chip(host, false, dark));
        copy.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copyToClipboard(item.code);
            }
        });
        card.addView(copy);

        card.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                copyToClipboard(item.code);
            }
        });
        card.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                showItemMenu(item);
                return true;
            }
        });
        return card;
    }

    /**
     * 地址那一行：有预设标签就先挂一枚「家 / 公司」，后面跟详细地址。
     *
     * <p>没有地址也没有标签时不占位，卡片高度和以前一样。</p>
     */
    private View addressOf(PickupCode item) {
        boolean hasLabel = !TextUtils.isEmpty(item.addrLabel);
        boolean hasAddress = !TextUtils.isEmpty(item.address);
        if (!hasLabel && !hasAddress) {
            return null;
        }
        LinearLayout line = new LinearLayout(host);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);
        if (hasLabel) {
            TextView tag = new TextView(host);
            tag.setText(item.addrLabel);
            tag.setTextSize(Tokens.TypeScale.MICRO);
            M3.applyLineHeight(tag);
            tag.setTextColor(accent);
            tag.setBackground(UiSkin.tag(host, dark));
            tag.setPadding(dp(7), dp(2), dp(7), dp(2));
            tag.setSingleLine(true);
            line.addView(tag);
        }
        if (!hasLabel && hasAddress) {
            // 没有地址标签时补一枚定位针，让「这是地点」一眼可辨，不和驿站名混成一团
            ImageView pin = new ImageView(host);
            android.graphics.drawable.Drawable d = HubIcons.get(host, HubIcons.ADDRESS);
            if (d != null) {
                d.setTint(inkSecondary);
                pin.setImageDrawable(d);
            }
            int side = dp(13);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(side, side);
            ilp.rightMargin = dp(5);
            line.addView(pin, ilp);
        }
        if (hasAddress) {
            TextView addr = new TextView(host);
            addr.setText(item.address);
            addr.setTextSize(Tokens.TypeScale.CAPTION);
            M3.applyLineHeight(addr);
            addr.setTextColor(inkSecondary);
            addr.setSingleLine(true);
            addr.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (hasLabel) {
                lp.leftMargin = dp(7);
            }
            line.addView(addr, lp);
        }
        return line;
    }

    /** 纯 ASCII 的 source 是调试注入的内部值（probe 等），不给用户看 */
    private static boolean isInternalSource(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (s.charAt(i) > 0x7F) {
                return false;
            }
        }
        return true;
    }

    private String metaOf(PickupCode item) {
        SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA);
        String time = fmt.format(new Date(item.time));
        StringBuilder sb = new StringBuilder();
        // 物品排最前：这一趟取的是什么，比驿站名更先想看
        if (!TextUtils.isEmpty(item.goods)) {
            sb.append(item.goods);
        }
        if (!TextUtils.isEmpty(item.courier)) {
            if (sb.length() > 0) {
                sb.append(" · ");
            }
            sb.append(item.courier);
        }
        if (!TextUtils.isEmpty(item.place)) {
            if (sb.length() > 0) {
                sb.append(" · ");
            }
            sb.append(item.place);
        }
        if (sb.length() > 0) {
            sb.append("\n");
        }
        sb.append(time);
        if (!TextUtils.isEmpty(item.source) && !isInternalSource(item.source)) {
            sb.append(" · ").append(item.source);
        }
        if (item.taken) {
            sb.append(" · ").append(getString(R.string.codes_taken));
        }
        return sb.toString();
    }

    private void showItemMenu(final PickupCode item) {
        // 预设存的是「取件点」的位置，所以优先拿这条记录认出来的驿站/柜机；
        // 没认出站点时才退回收货地址，好歹有个能对的东西
        final String seed = !TextUtils.isEmpty(item.place) ? item.place : item.address;
        final boolean canPreset = !TextUtils.isEmpty(seed);
        String[] actions = canPreset
                ? new String[]{
                        getString(R.string.codes_edit),
                        getString(item.taken ? R.string.codes_untake : R.string.codes_take),
                        getString(R.string.codes_move_up),
                        getString(R.string.codes_move_down),
                        getString(R.string.address_save_as),
                        getString(R.string.codes_delete)}
                : new String[]{
                        getString(R.string.codes_edit),
                        getString(item.taken ? R.string.codes_untake : R.string.codes_take),
                        getString(R.string.codes_move_up),
                        getString(R.string.codes_move_down),
                        getString(R.string.codes_delete)};
        AlertDialog menu = new AlertDialog.Builder(host)
                .setTitle(item.code)
                .setItems(actions, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) {
                            editCode(item);
                            return;
                        }
                        if (which == 1) {
                            CodeStore.setTaken(host, item.code, !item.taken);
                        } else if (which == 2) {
                            CodeStore.move(host, item.code, -1);
                        } else if (which == 3) {
                            CodeStore.move(host, item.code, 1);
                        } else if (canPreset && which == 4) {
                            // 这个驿站看着眼熟？存成预设，下次扫到同一个站自动贴标签
                            com.takegai.fastcode.code.AddressDialogs.editor(host,
                                    null, seed, new Runnable() {
                                        @Override
                                        public void run() {
                                            // 顺手给这条记录也贴上标签（已取的不动，避免把它翻回来）
                                            if (!item.taken) {
                                                com.takegai.fastcode.code.AddressBook.Match m =
                                                        com.takegai.fastcode.code.AddressBook
                                                                .resolve(host,
                                                                        item.place, seed);
                                                if (m != null) {
                                                    CodeStore.update(host,
                                                            item.code, item.code,
                                                            "", "", "", "", m.preset.label);
                                                }
                                            }
                                            render();
                                        }
                                    });
                            return;
                        } else {
                            CodeStore.remove(host, item.code);
                        }
                        render();
                    }
                })
                .create();
        Dialogs.show(host, menu);
    }

    /** 改码值：弹同一个对话框，标题和按钮换成「改」的文案 */
    private void editCode(final PickupCode item) {
        CodesActions.edit(host, item, new Runnable() {
            @Override
            public void run() {
                render();
            }
        });
    }

    private void recognizeFromClipboard() {
        ClipboardManager cm = (ClipboardManager) host.getSystemService(Context.CLIPBOARD_SERVICE);
        CharSequence text = null;
        if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip() != null
                && cm.getPrimaryClip().getItemCount() > 0) {
            text = cm.getPrimaryClip().getItemAt(0).coerceToText(host);
        }
        if (TextUtils.isEmpty(text)) {
            showManualDialog(null);
            return;
        }
        handleIncomingText(text.toString(), host.getString(R.string.codes_source_paste));
        render();
    }

    /**
     * 拿到一段文字：认得出就直接存，认不出就把它原样放进手动对话框，让用户自己挑。
     *
     * <p>粘贴识别、手动添加、复制都走 {@link CodesActions}，和首页共用同一套规则，
     * 免得将来改识别逻辑时两处不一致。</p>
     */
    private void handleIncomingText(final String text, String source) {
        CodesActions.handleText(host, text, source, new Runnable() {
            @Override
            public void run() {
                render();
            }
        });
    }

    private void showManualDialog(String seed) {
        CodesActions.manual(host, seed, new Runnable() {
            @Override
            public void run() {
                render();
            }
        });
    }

    private void copyToClipboard(String code) {
        ClipboardManager cm = (ClipboardManager) host.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("pickup_code", code));
            UiToast.show(host, getString(R.string.codes_copied, code));
        }
    }

}
