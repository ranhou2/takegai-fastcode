package com.takegai.fastcode;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.takegai.fastcode.widget.EntryButton;
import com.takegai.fastcode.widget.WidgetRefresh;
import com.takegai.fastcode.widget.IconRowLayout;

/**
 * 首页。
 *
 * 两件事：显示两组入口（身份码 / 查询快递）、点击跳转、长按拖动排序（组内上下拖）。
 * 没有启动页、没有加载动画、没有网络请求，onCreate 里也不做任何耗时操作。
 */
public class MainActivity extends Activity {

    /** 合并后的唯一网格：身份码和查件混在一起，顺序由用户定 */
    private IconRowLayout rowAll;
    /** 被隐藏的入口序号（JumpManager.Entry.ordinal()） */
    private java.util.Set<Integer> hidden;
    /** 强制阅读页的倒计时，退出时要取消，避免持有已销毁的 Activity */
    private final Handler splashHandler = new Handler();

    /** 底栏三页：取件码 / 身份码 / 设置。精简版没有第一页，见 barPages() */
    static final int PAGE_CODES = 0;
    static final int PAGE_ENTRIES = 1;
    static final int PAGE_SETTINGS = 2;

    /** 当前页（内部页码，不是底栏下标） */
    private int currentPage = PAGE_CODES;

    /** mochi 风格浮起胶囊底栏 */
    private com.takegai.fastcode.widget.MochiTabBar tabBar;
    /** 液态款的 Compose 底栏（琉璃匣同款组件）；其余样式为 null */
    private View liquidBarView;

    /**
     * 取件码 / 识屏 / 短信这一层。
     *
     * <p>类型是 {@link HomeFeature}——抽象类，实现在 {@code src/full}，精简版拿到的是
     * 空实现。首页因此不需要 import 任何 code / screen 包里的类，
     * 精简版的 dex 里也就不存在它们。</p>
     */
    HomeFeature feature;

    /** 当前活着的首页实例：调试广播要用它把设置层打开 / 触发返回 */
    public static MainActivity alive;

    /**
     * 设置页这一层。不是 Activity——同一窗口里盖上来的一层 View，
     * 关掉时只是把它摘下去，首页自始至终没被停过、没重绘过。
     */
    SettingsPanel settingsPanel;

    /** 上一次换肤用的「风格组合」，一样就跳过整树重刷 */
    private long lastSkinKey = Long.MIN_VALUE;

    /** 底部淡化层：自定义壁纸时整层隐藏，否则底栏上方会糊出一片白 */
    private View bottomFade;

    /**
     * 影响首页外观的所有设置项打包成一个数，任何一项变了都会得到不同的值。
     *
     * <p>用 long 是因为自定义壁纸的 token 每次换图都自增、透明度又有 101 档，
     * 放到低位会把风格组合顶溢出；现在这两项各占一段高位，互不干扰。</p>
     */
    private long skinKey() {
        return ThemeManager.getCardStyle(this) * 1000000000000L
                + ThemeManager.getCustomWallpaperToken(this) * 1000000000L
                + ThemeManager.getWallpaperTransparency(this) * 1000000L
                + (ThemeManager.isEntryLiquid(this) ? 100000 : 0)
                + ThemeManager.getBarStyle(this) * 20000
                + (ThemeManager.isWallpaperTint(this) ? 10000 : 0)
                + ThemeManager.getUiStyle(this) * 1000
                + (ThemeManager.isDark(this) ? 100 : 0)
                + ThemeManager.getColumns(this) * 10
                + ThemeManager.getIconStyle(this);
    }

    private Runnable splashTick;
    private View splashView;

    /**
     * 自定义壁纸的解码挪到了后台线程。解完只重铺一次页面背景 / 系统栏，
     * 不整树重刷，避免回调正好压在当前这帧上。
     */
    private final Runnable wallpaperReady = new Runnable() {
        @Override
        public void run() {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            refreshWallpaperBackgroundNow();
        }
    };
    /** 一次冷启动只读一遍：Activity 重建（比如切深浅色）不再弹 */
    private static boolean splashShown;

    /**
     * 按 hidden 设置显示/隐藏，然后让两组重新排版。
     *
     * <p>一组被整组关掉是允许的：只留一个「还没有显示项」的提示，不自动恢复。
     * （1.41 曾经加过「整组空掉就自动还原」的保护，但那是替用户做决定，
     * 这里按用户要求去掉了。）</p>
     */
    private void applyHidden() {
        // 数组下标必须和 JumpManager.Entry 的序号一一对应：hidden 里存的是 ordinal。
        // 2.8.7/2.8.8 新增的淘宝闪购、美团只加了布局和绑定，漏在这里补一行，
        // 结果「+」里取消勾选、存进 prefs 了，首页仍然照常显示——就是这次报的问题。
        int[] ids = {
                R.id.btn_cainiao_code, R.id.btn_taobao_code, R.id.btn_taobao_cainiao, R.id.btn_pdd_code, R.id.btn_pdd_pick, R.id.btn_jd_code,
                R.id.btn_taobao_pending, R.id.btn_pdd_pending, R.id.btn_jd_pending,
                R.id.btn_douyin_pending, R.id.btn_douyin_lite_pending, R.id.btn_kuaishou_pending, R.id.btn_dewu_pending,
                R.id.btn_xhs_pending, R.id.btn_eleme_pending, R.id.btn_meituan_order
        };
        for (int i = 0; i < ids.length; i++) {
            View view = findViewById(ids[i]);
            if (view != null) {
                view.setVisibility(hidden.contains(i) ? View.GONE : View.VISIBLE);
            }
        }
        if (rowAll != null) {
            rowAll.rebuild();
            int count = rowAll.getOrder().length;
            if (count > 0) {
                rowAll.setOrder(ThemeManager.getOrder(this, ThemeManager.KEY_ORDER_ALL, count));
            }
            showEmptyHint(R.id.tv_empty, count == 0);
        }
        refreshWidgets();
        // 长按桌面图标的那几个快捷方式也跟随同一份顺序与勾选（widget/ShortcutSync）
        com.takegai.fastcode.widget.ShortcutSync.syncAsync(this);
    }
    /** 桌面上的两个组件跟随首页的显示与顺序，改完立刻重画 */
    private void refreshWidgets() {
        WidgetRefresh.update(this);
    }

    /** 一组里一个入口都没显示时，给一行提示，避免出现"标题下面空一块" */
    private void showEmptyHint(int id, boolean empty) {
        View hint = findViewById(id);
        if (hint != null) {
            hint.setVisibility(empty ? View.VISIBLE : View.GONE);
        }
    }

    /**
     * 「+」：点一下给编号，按点击顺序排列；再点一下取消显示。
     *
     * <p>没有长按拖动，排序完全靠这里点数字，手指不用拖着东西走。</p>
     */
    /** PROBE 直接摊开「选择入口」对话框：走和首页「+」完全一样的点击路径 */
    public void openAddDialogForProbe() {
        View add = findViewById(R.id.btn_add_all);
        if (add != null) {
            add.performClick();
        }
    }

    /**
     * 调试用：把「我的入口」顺序整体翻转一次。
     *
     * <p>只改顺序、不改显示项，用来验证「首页换顺序 → 长按菜单 / 桌面组件跟着换」；
     * 再发一次就翻回原样，不会把用户的排法弄丢。</p>
     */
    public void reverseEntryOrderForProbe() {
        if (rowAll == null) {
            return;
        }
        int[] order = rowAll.getOrder();
        for (int i = 0, j = order.length - 1; i < j; i++, j--) {
            int tmp = order[i];
            order[i] = order[j];
            order[j] = tmp;
        }
        rowAll.setOrder(order);
        ThemeManager.saveOrder(this, ThemeManager.KEY_ORDER_ALL, order);
        com.takegai.fastcode.widget.ShortcutSync.syncAsync(this);
        refreshWidgets();
    }

    /** 调试用：把「我的入口」滚到底。入口按顺序排，新增的那个总在最后，截图核对要能看到它。 */
    public void scrollEntriesToBottom() {
        switchPage(PAGE_ENTRIES, false);
        View page = findViewById(R.id.page_entries);
        if (page instanceof android.widget.ScrollView) {
            ((android.widget.ScrollView) page).fullScroll(View.FOCUS_DOWN);
        }
    }

    /**
     * 对话框顶端那对「全部显示 / 全部删除」胶囊：同一套描边底、同一字号、同一种字色，
     * 只有文字不同。删除只改显示状态、随时能加回来，所以不涂 error 色。
     */
    private TextView actionButton(int labelRes, int ink) {
        TextView button = new TextView(this);
        button.setText(labelRes);
        button.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, Tokens.TypeScale.BODY);
        button.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        // 行高放最后：applyLineHeight 按当前字体度量折算，先设字体再算才对得上令牌
        M3.applyLineHeight(button);
        button.setGravity(android.view.Gravity.CENTER);
        button.setSingleLine(true);
        button.setBackground(com.takegai.fastcode.M3.outlinedButton(this));
        button.setTextColor(ink);
        button.setClickable(true);
        button.setFocusable(true);
        return button;
    }

    private void showAddDialog(final IconRowLayout row, final String prefKey,
                               final JumpManager.Entry[] entries, int titleRes) {
        final boolean dark = ThemeManager.isDark(this);
        // M3 深色不用纯白：on-surface 是 84% 白，压在深底上比死白柔和
        final int inkPrimary = M3.color(this, M3.ON_SURFACE);
        final int inkSecondary = M3.color(this, M3.ON_SURFACE_VARIANT);
        final int accentColor = M3.color(this, M3.PRIMARY);
        final float density = getResources().getDisplayMetrics().density;
        final java.util.List<Integer> picks = new java.util.ArrayList<Integer>();
        for (int i = 0; i < entries.length; i++) {
            if (!hidden.contains(entries[i].ordinal())) {
                picks.add(i);
            }
        }
        // 先按已保存的顺序摆好；数量对不上就用默认顺序
        final int visibleCount = picks.size();
        if (visibleCount > 1) {
            int[] saved = ThemeManager.getOrder(this, prefKey, visibleCount);
            if (saved.length == visibleCount) {
                java.util.List<Integer> sorted = new java.util.ArrayList<Integer>(picks);
                java.util.Collections.sort(sorted);
                java.util.List<Integer> ordered = new java.util.ArrayList<Integer>();
                for (int i = 0; i < visibleCount; i++) {
                    ordered.add(sorted.get(Math.max(0, Math.min(visibleCount - 1, saved[i]))));
                }
                picks.clear();
                picks.addAll(ordered);
            }
        }

        final android.widget.LinearLayout box = new android.widget.LinearLayout(this);
        box.setOrientation(android.widget.LinearLayout.VERTICAL);
        int pad = Math.round(16 * density);
        box.setPadding(pad, Math.round(8 * density), pad, Math.round(12 * density));

        final Runnable[] renderRef = new Runnable[1];
        // render 在 dialog 创建前就定义好了，用一个一格数组把 dialog 递进来，
        // 让「全部删除」确认后能同时关掉选择对话框。
        final android.app.AlertDialog[] dialogRef = new android.app.AlertDialog[1];
        final Runnable render = new Runnable() {
            @Override
            public void run() {
                box.removeAllViews();

                // 「全部显示 / 全部删除」并排放在列表顶端，做成一对同款描边胶囊。
                // 两个队列级操作放在一起、同一个样式，才不会一个像列表行、
                // 一个像底部按钮那样不协调。删除只改显示状态，随时能加回来，
                // 所以给一次确认就够了。
                android.widget.LinearLayout actions =
                        new android.widget.LinearLayout(MainActivity.this);
                actions.setOrientation(android.widget.LinearLayout.HORIZONTAL);
                int actionH = Math.round(42 * density);
                android.widget.LinearLayout.LayoutParams alp =
                        new android.widget.LinearLayout.LayoutParams(
                                android.widget.LinearLayout.LayoutParams.MATCH_PARENT, actionH);
                alp.bottomMargin = Math.round(12 * density);
                actions.setLayoutParams(alp);

                android.widget.TextView showAll = actionButton(R.string.dialog_show_all,
                        accentColor);
                android.widget.LinearLayout.LayoutParams showLp =
                        new android.widget.LinearLayout.LayoutParams(
                                0, actionH, 1f);
                showLp.rightMargin = Math.round(6 * density);
                showAll.setLayoutParams(showLp);
                showAll.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        picks.clear();
                        for (int i = 0; i < entries.length; i++) {
                            picks.add(Integer.valueOf(i));
                        }
                        renderRef[0].run();
                    }
                });
                actions.addView(showAll);

                android.widget.TextView hideAll = actionButton(R.string.dialog_hide_all,
                        accentColor);
                android.widget.LinearLayout.LayoutParams hideLp =
                        new android.widget.LinearLayout.LayoutParams(
                                0, actionH, 1f);
                hideLp.leftMargin = Math.round(6 * density);
                hideAll.setLayoutParams(hideLp);
                hideAll.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        android.app.AlertDialog confirm =
                                new android.app.AlertDialog.Builder(MainActivity.this)
                                        .setTitle(R.string.dialog_hide_all)
                                        .setMessage(R.string.dialog_hide_all_confirm)
                                        .setPositiveButton(R.string.dialog_hide_all,
                                                new android.content.DialogInterface.OnClickListener() {
                                                    @Override
                                                    public void onClick(
                                                            android.content.DialogInterface d,
                                                            int which) {
                                                        picks.clear();
                                                        savePicks(prefKey, entries, picks);
                                                        d.dismiss();
                                                        if (dialogRef[0] != null) {
                                                            dialogRef[0].dismiss();
                                                        }
                                                        UiToast.show(MainActivity.this, R.string.dialog_hide_all_done);
                                                    }
                                                })
                                        .setNegativeButton(android.R.string.cancel, null)
                                        .create();
                        // 确认框和父对话框同款皮肤：玻璃卡 + 字阶 + 统一按钮色
                        // （UiMotion.dialog 的入栈由 Dialogs.show 统一做，返回键仍先关它）
                        Dialogs.show(MainActivity.this, confirm);
                    }
                });
                actions.addView(hideAll);
                box.addView(actions);

                for (int i = 0; i < entries.length; i++) {
                    final int idx = i;
                    int pos = picks.indexOf(Integer.valueOf(idx));

                    android.widget.LinearLayout row = new android.widget.LinearLayout(MainActivity.this);
                    row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
                    row.setGravity(android.view.Gravity.CENTER_VERTICAL);
                    row.setBackgroundResource(dark ? R.drawable.bg_dialog_row_dark : R.drawable.bg_dialog_row);
                    int rowH = Math.round(50 * density);
                    android.widget.LinearLayout.LayoutParams rlp =
                            new android.widget.LinearLayout.LayoutParams(
                                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT, rowH);
                    rlp.bottomMargin = Math.round(6 * density);
                    row.setLayoutParams(rlp);
                    row.setPadding(Math.round(12 * density), 0, Math.round(12 * density), 0);

                    android.widget.TextView num = new android.widget.TextView(MainActivity.this);
                    int chip = Math.round(24 * density);
                    num.setLayoutParams(new android.widget.LinearLayout.LayoutParams(chip, chip));
                    num.setGravity(android.view.Gravity.CENTER);
                    num.setTextSize(Tokens.TypeScale.CAPTION);
                    M3.applyLineHeight(num);
                    if (pos >= 0) {
                        num.setText(String.valueOf(pos + 1));
                        num.setBackgroundResource(R.drawable.bg_num_chip_on);
                        num.setTextColor(M3.color(MainActivity.this, M3.ON_PRIMARY));
                    } else {
                        num.setText("·");
                        num.setBackgroundResource(R.drawable.bg_num_chip_off);
                        num.setTextColor(M3.color(MainActivity.this, M3.ON_SURFACE_VARIANT));
                    }
                    row.addView(num);

                    android.widget.TextView name = new android.widget.TextView(MainActivity.this);
                    android.widget.LinearLayout.LayoutParams nlp =
                            new android.widget.LinearLayout.LayoutParams(0,
                                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
                    nlp.leftMargin = Math.round(12 * density);
                    name.setLayoutParams(nlp);
                    name.setText(JumpManager.titleOf(MainActivity.this, entries[idx]));
                    name.setTextSize(Tokens.TypeScale.BODY);
                    M3.applyLineHeight(name);
                    // 2.8.3：名称看不见的根因就在这里——原来先设了固定深色，又用
                    // getThemeColor(textColorPrimary) 覆盖。深色主题对话框换成深色卡（见下方
                    // setBackgroundDrawable），但这里取到的主题色未必是白，于是黑底黑字。
                    // 直接用 inkPrimary：它和对话框背景是同一套判断（dark 白 / 浅色 深）。
                    name.setTextColor(inkPrimary);
                    row.addView(name);

                    android.widget.TextView state = new android.widget.TextView(MainActivity.this);
                    state.setTextSize(Tokens.TypeScale.CAPTION);
                    M3.applyLineHeight(state);
                    state.setTextColor(accentColor);
                    state.setText(pos >= 0 ? getString(R.string.order_shown)
                            : getString(R.string.order_hidden));
                    row.addView(state);

                    row.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            int at = picks.indexOf(Integer.valueOf(idx));
                            if (at >= 0) {
                                picks.remove(at);
                            } else {
                                picks.add(Integer.valueOf(idx));
                            }
                            renderRef[0].run();
                        }
                    });
                    box.addView(row);
                }
            }
        };
        renderRef[0] = render;
        render.run();

        // 列表封顶到屏幕的 50%：入口一多，系统会把对话框撑到近乎满屏，
        // 留出标题与按钮的行高后，弹窗才是一张“卡”。
        com.takegai.fastcode.widget.MaxHeightScrollView scroll =
                new com.takegai.fastcode.widget.MaxHeightScrollView(this);
        scroll.setMaxHeight(Math.round(getResources().getDisplayMetrics().heightPixels * 0.46f));
        scroll.addView(box);
        scroll.setVerticalScrollBarEnabled(false);

        final android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(this)
                .setTitle(titleRes)
                .setView(scroll)
                .setPositiveButton(R.string.add_done,
                        new android.content.DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(android.content.DialogInterface d, int which) {
                                savePicks(prefKey, entries, picks);
                            }
                        })
                // 「全部显示」已移到列表顶端，和「全部删除」做成一对；底部只留完成/取消。
                .setNegativeButton(android.R.string.cancel, null)
                .create();
        dialogRef[0] = dialog;
        // 皮肤、遮罩、宽度、标题与按钮上色统一交给 Dialogs——
        // 它里面再弹「全部删除」时也走同一套，两层不会一个是玻璃一个是裸面板
        Dialogs.show(this, dialog);
    }

    /** 把「显示哪些、按什么顺序」写进 prefs，并立刻重排界面 */
    private void savePicks(String prefKey, JumpManager.Entry[] entries, java.util.List<Integer> picks) {
        // 先继承另一组的隐藏状态，再只覆盖本组——否则改一组会把另一组全部还原
        java.util.Set<Integer> newHidden = new java.util.HashSet<Integer>(hidden);
        for (int i = 0; i < entries.length; i++) {
            newHidden.remove(Integer.valueOf(entries[i].ordinal()));
        }
        for (int i = 0; i < entries.length; i++) {
            if (!picks.contains(Integer.valueOf(i))) {
                newHidden.add(entries[i].ordinal());
            }
        }
        java.util.List<Integer> sorted = new java.util.ArrayList<Integer>(picks);
        java.util.Collections.sort(sorted);
        int[] order = new int[picks.size()];
        for (int i = 0; i < picks.size(); i++) {
            order[i] = sorted.indexOf(picks.get(i));
        }
        hidden.clear();
        hidden.addAll(newHidden);
        ThemeManager.setHidden(this, hidden);
        ThemeManager.saveOrder(this, prefKey, order);
        applyHidden();
    }

    // ---------------------------------------------------------------- 底栏三页

    /** 底栏下标 → 内部页码。精简版没有取件码页，两个下标都往后挪一格 */
    private int pageForBar(int barIndex) {
        return FlavorConfig.hasCodes() ? barIndex : barIndex + 1;
    }

    private int barForPage(int page) {
        return FlavorConfig.hasCodes() ? page : page - 1;
    }

    /**
     * 建底栏并落到首页。
     *
     * <p>底栏项从 {@link FlavorConfig#hasCodes()} 来：标准版 / 专业版三项，
     * 精简版两项（身份码 / 设置）。底栏控件本身不认识档位，只认传进来的项。</p>
     */
    private void setupTabs() {
        tabBar = (com.takegai.fastcode.widget.MochiTabBar) findViewById(R.id.tab_bar);
        if (tabBar == null) {
            return;
        }
        tabBar.setBarStyle(ThemeManager.getBarStyle(this));
        java.util.List<com.takegai.fastcode.widget.MochiTabBar.Item> items = buildTabItems();
        tabBar.setItems(items);
        // 液态款：底栏本体换成 Compose 的 LiquidBottomTabs（琉璃匣同款源码），
        // View 底栏隐藏但保留接线（insets / 切页照旧，经桥同步）
        if (ThemeManager.getBarStyle(this) == ThemeManager.BAR_LIQUID) {
            installLiquidBar(items);
        }
        tabBar.setOnTabSelectedListener(new com.takegai.fastcode.widget.MochiTabBar
                .OnTabSelectedListener() {
            @Override
            public void onTabSelected(int index) {
                switchPage(pageForBar(index), true);
            }

            @Override
            public void onTabReselected(int index) {
                reselectPage(pageForBar(index));
            }
        });
        // 用户设置的启动页；精简版没有取件码页，落回身份码
        int initial = ThemeManager.getStartPage(this);
        if (!FlavorConfig.hasCodes() && initial == ThemeManager.START_CODES) {
            initial = ThemeManager.START_IDENTITY;
        }
        if (initial < PAGE_CODES || initial > PAGE_SETTINGS) {
            initial = FlavorConfig.hasCodes() ? PAGE_CODES : PAGE_ENTRIES;
        }
        showPageImmediate(initial);
        tabBar.setSelectedIndex(barForPage(initial), false);
        syncLiquidBarSelection(initial);
    }

    /** 底栏 tab 内容（精简版没有取件码页，只有两格） */
    private java.util.List<com.takegai.fastcode.widget.MochiTabBar.Item> buildTabItems() {
        java.util.List<com.takegai.fastcode.widget.MochiTabBar.Item> items =
                new java.util.ArrayList<com.takegai.fastcode.widget.MochiTabBar.Item>();
        if (FlavorConfig.hasCodes()) {
            items.add(new com.takegai.fastcode.widget.MochiTabBar.Item(
                    getString(R.string.tab_codes), M3Icons.BOX));
        }
        items.add(new com.takegai.fastcode.widget.MochiTabBar.Item(
                getString(R.string.tab_identity), M3Icons.PERSON));
        items.add(new com.takegai.fastcode.widget.MochiTabBar.Item(
                getString(R.string.tab_settings), M3Icons.GEAR));
        return items;
    }

    /** 液态款：把 Compose 底栏装进 root；页面内容经 CanvasBackdrop 桥喂给折射 */
    private void installLiquidBar(java.util.List<com.takegai.fastcode.widget.MochiTabBar.Item> items) {
        android.view.ViewGroup root = (android.view.ViewGroup) findViewById(R.id.root);
        // onCreate 里 applyUiStyle 先于 setupTabs：那时 tabBar 还没 findViewById，
        // 这里直接跳过，等 setupTabs 自己装（样式是液态的话）
        if (root == null || tabBar == null) {
            return;
        }
        com.takegai.fastcode.compose.LiquidBarBridge bridge =
                com.takegai.fastcode.compose.LiquidBarBridge.INSTANCE;
        bridge.setHost(root);
        bridge.setDark(M3.dark(this));
        java.util.List<android.graphics.Bitmap> icons = new java.util.ArrayList<>();
        java.util.List<String> labels = new java.util.ArrayList<>();
        int color = M3.dark(this) ? 0xFFFFFFFF : 0xFF000000;
        int size = Math.round(22f * getResources().getDisplayMetrics().density);
        for (int i = 0; i < items.size(); i++) {
            com.takegai.fastcode.widget.MochiTabBar.Item item = items.get(i);
            android.graphics.Bitmap bitmap = android.graphics.Bitmap.createBitmap(
                    size, size, android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Canvas canvas = new android.graphics.Canvas(bitmap);
            android.graphics.drawable.Drawable drawable = M3Icons.get(this, item.icon);
            drawable.setColorFilter(new android.graphics.PorterDuffColorFilter(
                    color, android.graphics.PorterDuff.Mode.SRC_IN));
            drawable.setBounds(0, 0, size, size);
            drawable.draw(canvas);
            icons.add(bitmap);
            labels.add(item.label);
        }
        bridge.setIcons(icons);
        bridge.setLabels(labels);
        bridge.setOnSelect(index -> {
            com.takegai.fastcode.compose.LiquidBarBridge.INSTANCE.getSelected().setValue(index);
            switchPage(pageForBar(index), true);
            return kotlin.Unit.INSTANCE;
        });

        View view = new com.takegai.fastcode.compose.LiquidBarView(this);
        bridge.setExcluded(view);
        view.addOnLayoutChangeListener((v, left, top, right, bottom,
                ol, ot, or2, ob) -> {
            int[] loc = new int[2];
            v.getLocationOnScreen(loc);
            bridge.setBarLeft(loc[0]);
            bridge.setBarTop(loc[1]);
        });
        // 与 View 版底栏同样：内容自适应宽度、水平居中
        android.widget.FrameLayout.LayoutParams lp = new android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT,
                android.view.Gravity.BOTTOM | android.view.Gravity.CENTER_HORIZONTAL);
        view.setLayoutParams(lp);
        root.addView(view);
        liquidBarView = view;
        tabBar.setVisibility(View.GONE);
        // 底栏是在 insets 首次分发之后才挂上来的，主动再要一次
        // 让底部安全区（胶囊离底 12dp + 导航栏）立刻生效
        root.requestApplyInsets();
    }

    /** 切回实心/玻璃款：摘掉 Compose 底栏，恢复 View 底栏 */
    private void uninstallLiquidBar() {
        if (liquidBarView == null) {
            return;
        }
        android.view.ViewGroup root = (android.view.ViewGroup) findViewById(R.id.root);
        if (root != null) {
            root.removeView(liquidBarView);
        }
        liquidBarView = null;
        // 桥里是静态引用：卸载时清掉，别让旧页面的 View 树一直被它攥着
        com.takegai.fastcode.compose.LiquidBarBridge bridge =
                com.takegai.fastcode.compose.LiquidBarBridge.INSTANCE;
        bridge.setHost(null);
        bridge.setExcluded(null);
        if (tabBar != null) {
            tabBar.setVisibility(View.VISIBLE);
            tabBar.setSelectedIndex(barForPage(currentPage), false);
        }
    }

    /** 页面切换 / 首屏时同步 Compose 底栏的选中下标 */
    private void syncLiquidBarSelection(int page) {
        if (liquidBarView == null) {
            return;
        }
        com.takegai.fastcode.compose.LiquidBarBridge.INSTANCE.getSelected()
                .setValue(barForPage(page));
    }

    /** 首屏 / 重建：不做动画，直接把三页摆成一份确定状态 */
    private void showPageImmediate(int page) {
        currentPage = page;
        setPageVisible(PAGE_CODES, page == PAGE_CODES);
        setPageVisible(PAGE_ENTRIES, page == PAGE_ENTRIES);
        setPageVisible(PAGE_SETTINGS, page == PAGE_SETTINGS);
        if (page == PAGE_SETTINGS) {
            ensureSettings(SettingsPanel.PAGE_HUB, false);
        }
    }

    private void setPageVisible(int page, boolean visible) {
        View view = findViewById(pageViewId(page));
        if (view == null) {
            return;
        }
        view.animate().cancel();
        view.setVisibility(visible ? View.VISIBLE : View.GONE);
        view.setAlpha(1f);
        view.setScaleX(1f);
        view.setScaleY(1f);
    }

    private int pageViewId(int page) {
        return page == PAGE_CODES ? R.id.page_codes
                : page == PAGE_ENTRIES ? R.id.page_entries : R.id.page_settings;
    }

    /**
     * 三页切换。动效按 mochi 的 MochiTabScaffold：两页做同一次 crossfade，
     * 旧页缩到 0.94 淡出，新页从 0.94 淡入，和底栏选中块同一时刻起步、同一时刻停。
     */
    private void switchPage(int page, boolean animate) {
        if (page < PAGE_CODES || page > PAGE_SETTINGS) {
            return;
        }
        if (!FlavorConfig.hasCodes() && page == PAGE_CODES) {
            page = PAGE_ENTRIES;
        }
        if (page == PAGE_SETTINGS && settingsPanel == null) {
            ensureSettings(SettingsPanel.PAGE_HUB, false);
        }
        final int previous = currentPage;
        if (page == previous) {
            if (page == PAGE_SETTINGS && settingsPanel != null) {
                settingsPanel.onShown();
            }
            return;
        }
        // 离开设置页时把首页按钮 / 徽章同步一遍（设置里可能刚改过）
        if (settingsPanel != null && page != PAGE_SETTINGS) {
            feature.onSettingsClosed();
        }
        currentPage = page;
        // 「每行个数」这类设置是选中即落库、不重建设置页的；切页时这里补一次换肤
        // （skinKey 判脏，没变就直接返回），否则要等下次进前台才轮到 onResume 刷。
        applyUiStyle();
        // 功能层按页收放能力：身份码 / 设置页把「读这一屏」悬浮层收起来
        feature.onTabChanged(page);
        if (tabBar != null) {
            tabBar.setSelectedIndex(barForPage(page), animate);
        }
        syncLiquidBarSelection(page);
        View in = findViewById(pageViewId(page));
        View out = findViewById(pageViewId(previous));
        if (in == null || out == null) {
            return;
        }
        in.animate().cancel();
        out.animate().cancel();
        if (!animate || !UiMotion.enabled(this)) {
            setPageVisible(page, true);
            setPageVisible(previous, false);
        } else {
            in.setVisibility(View.VISIBLE);
            in.setAlpha(0f);
            in.setScaleX(0.94f);
            in.setScaleY(0.94f);
            in.animate().alpha(1f).scaleX(1f).scaleY(1f)
                    .setDuration((long) (Tokens.MochiMotion.FADE_MS + 63))
                    .setInterpolator(UiMotion.in())
                    .start();
            final View goingOut = out;
            out.animate().alpha(0f).scaleX(0.94f).scaleY(0.94f)
                    .setDuration((long) (Tokens.MochiMotion.FADE_MS + 16))
                    .setInterpolator(UiMotion.out())
                    .withEndAction(new Runnable() {
                        @Override
                        public void run() {
                            goingOut.setVisibility(View.GONE);
                            goingOut.setAlpha(1f);
                            goingOut.setScaleX(1f);
                            goingOut.setScaleY(1f);
                        }
                    })
                    .start();
        }
        if (page == PAGE_SETTINGS && settingsPanel != null) {
            settingsPanel.onShown();
        }
    }

    /** 再点一下当前标签：回到该页顶部；设置页在二级页时先回入口页 */
    private void reselectPage(int page) {
        if (page == PAGE_SETTINGS) {
            if (settingsPanel == null) {
                return;
            }
            if (settingsPanel.getCurrentPage() != SettingsPanel.PAGE_HUB) {
                settingsPanel.showPage(SettingsPanel.PAGE_HUB);
            } else {
                settingsPanel.scrollTop();
            }
            return;
        }
        View view = findViewById(pageViewId(page));
        if (view instanceof android.widget.ScrollView) {
            ((android.widget.ScrollView) view).smoothScrollTo(0, 0);
        }
    }

    /**
     * 设置页是第三页，不再是盖在首页上的浮层：第一次进设置时才造它，
     * 造完整棵子树塞进 page_settings，底栏照常浮在上面。
     */
    private void ensureSettings(int startPage, boolean addrDialog) {
        ViewGroup holder = (ViewGroup) findViewById(R.id.page_settings);
        if (settingsPanel == null) {
            int page = startPage < 0 ? SettingsPanel.PAGE_HUB : startPage;
            settingsPanel = new SettingsPanel(this, page, false);
            settingsPanel.setEmbedded(true);
            if (holder != null) {
                holder.removeAllViews();
                holder.addView(settingsPanel.getView(), new ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
            }
            MochiPress.install(settingsPanel.getView());
            if (addrDialog) {
                settingsPanel.openAddressEditor();
            }
        } else {
            if (startPage >= 0) {
                settingsPanel.showPage(startPage);
            }
            if (addrDialog) {
                settingsPanel.openAddressEditor();
            }
        }
    }

    /** 调试探针：直接落到某一页（0 取件码 / 1 身份码 / 2 设置），精简版会自动跳过第一页 */
    public void showTabForProbe(int index) {
        switchPage(pageForBar(index), false);
    }

    /** 打开取件码浮层前调用：把内嵌的设置页摘掉，避免两层同时活着 */
    void detachSettingsForCodes() {
        if (settingsPanel != null) {
            ViewGroup holder = (ViewGroup) findViewById(R.id.page_settings);
            if (holder != null) {
                holder.removeAllViews();
            }
            settingsPanel = null;
        }
        if (currentPage == PAGE_SETTINGS) {
            switchPage(FlavorConfig.hasCodes() ? PAGE_CODES : PAGE_ENTRIES, false);
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        // 必须在 super.onCreate 之前设置主题，避免深色模式启动时先闪白
        ThemeManager.applyTheme(this);
        super.onCreate(savedInstanceState);
        // 让 prefs 里的图标样式与 PM 里 alias 的真实启用状态对齐：升级/恢复后
        // 两者失同步时，设置页点同一项会被短路挡掉，桌面图标长期是错的。
        ThemeManager.reconcileIconStyle(this);
        setContentView(R.layout.activity_main);
        alive = this;
        // 自定义壁纸首次解码在后台完成，好了以后回调这里重铺背景
        CustomWallpaper.observe(wallpaperReady);
        // 功能层先建出来：applyFlavor / applyUiStyle 在 onCreate 里就会碰到它
        // （标题、副标题、按钮文案都要问档位），晚建一步就是一次空指针。
        feature = FeatureFactory.home(this);
        // 档位裁剪要抢在首屏布局之前：精简版不该先闪一下取件码区再消失
        applyFlavor();

        rowAll = (IconRowLayout) findViewById(R.id.row_all);
        // 状态栏透明后，内容要自己让出状态栏高度
        findViewById(R.id.root).setPadding(0, statusBarHeight(), 0, 0);
        applyNavBarInsets();
        setupBottomFade();

        bindGroup(rowAll, ThemeManager.KEY_ORDER_ALL);

        bindEntry(R.id.btn_cainiao_code, JumpManager.Entry.CAINIAO_CODE);
        bindEntry(R.id.btn_taobao_code, JumpManager.Entry.TAOBAO_CODE);
        bindEntry(R.id.btn_taobao_cainiao, JumpManager.Entry.TAOBAO_CAINIAO);
        bindEntry(R.id.btn_pdd_code, JumpManager.Entry.PDD_CODE);
        bindEntry(R.id.btn_pdd_pick, JumpManager.Entry.PDD_PICK);
        bindEntry(R.id.btn_jd_code, JumpManager.Entry.JD_CODE);
        bindEntry(R.id.btn_taobao_pending, JumpManager.Entry.TAOBAO_PENDING);
        bindEntry(R.id.btn_pdd_pending, JumpManager.Entry.PDD_PENDING);
        bindEntry(R.id.btn_jd_pending, JumpManager.Entry.JD_PENDING);
        bindEntry(R.id.btn_douyin_pending, JumpManager.Entry.DOUYIN_PENDING);
        bindEntry(R.id.btn_douyin_lite_pending, JumpManager.Entry.DOUYIN_LITE_PENDING);
        bindEntry(R.id.btn_kuaishou_pending, JumpManager.Entry.KUAISHOU_PENDING);
        bindEntry(R.id.btn_dewu_pending, JumpManager.Entry.DEWU_PENDING);
        bindEntry(R.id.btn_xhs_pending, JumpManager.Entry.XHS_PENDING);
        bindEntry(R.id.btn_eleme_pending, JumpManager.Entry.ELEME_PENDING);
        bindEntry(R.id.btn_meituan_order, JumpManager.Entry.MEITUAN_ORDER);

        // 用户上次在「+」里隐藏掉的入口
        ThemeManager.ensureSchema(this);
        hidden = ThemeManager.getHidden(this);
        applyHidden();

        findViewById(R.id.btn_add_all).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showAddDialog(rowAll, ThemeManager.KEY_ORDER_ALL, JumpManager.Entry.values(),
                        R.string.add_title_all);
            }
        });

        applyUiStyle();

        // 底栏要等首页皮肤上完再建：它按当前深浅色取一次颜色，
        // 图标位图也在那时候染好；applyUiStyle 之后建不会先闪一帧旧色。
        setupTabs();

        // 取件码 / 识屏 / 短信这一层。全文只在 FeatureFactory 里分叉：
        // 标准版与专业版拿到完整实现，精简版拿到空实现——
        // 首页因此不需要（也编译不到）code / screen 包里的任何类。
        feature.bind();
        // 专业版每次冷启动查一次新版本；标准版 / 精简版是空方法，不联网
        feature.checkUpdateOnLaunch();

        showSplash();
        // 从系统无障碍页的「设置」入口转交过来时，直接把设置层推上来
        handleOpenSettings(getIntent());
        // 从系统分享面板转交过来时，直接推取件码层并把原文认一遍
        handleOpenCodes(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleOpenSettings(intent);
        handleOpenCodes(intent);
    }

    /** 处理「转交壳」带过来的 open_settings：打开设置层后把这个标记清掉，避免重复触发 */
    private void handleOpenSettings(Intent intent) {
        if (intent == null || !intent.getBooleanExtra("open_settings", false)) {
            return;
        }
        intent.removeExtra("open_settings");
        showSettings(intent.getIntExtra("page", 0), false);
    }

    /** 分享文字的转交：层已经开着就只补数据，不然新建一层 */
    private void handleOpenCodes(Intent intent) {
        if (intent == null || !intent.getBooleanExtra("open_codes", false)) {
            return;
        }
        intent.removeExtra("open_codes");
        String shared = intent.getStringExtra("shared_text");
        intent.removeExtra("shared_text");
        feature.acceptSharedText(shared);
    }

    /** 调试用：设置层开着时把它滚到底，截图核对靠后的行 */
    public void scrollSettingsBottom() {
        if (settingsPanel != null) {
            settingsPanel.scrollBottom();
        }
    }

    /** 让首页按库里的最新数据重画取件码（调试广播、后台服务回调都用它） */
    public void refreshCodesNow() {
        feature.refresh();
    }

    /** 调试广播用：把「读取短信 / 读屏取码」两个按钮的文案重算一遍 */
    public void refreshFeatureButtons() {
        feature.refreshButtons();
    }

    /** 「扫码辅助」说明与开关入口 */
    /**
     * 打开就盖一层「使用前先读一遍」，5 秒后按钮才能点。
     *
     * <p>做成首页上的一层，而不是单独的 Activity：不进出任务栈、不额外登记组件，
     * 也不影响三个换图标用的 activity-alias。</p>
     */
    private void showSplash() {
        if (splashShown || ThemeManager.isSplashDone(this)) {
            return;
        }
        final ViewGroup decor = (ViewGroup) findViewById(android.R.id.content);
        if (decor == null) {
            return;
        }
        splashView = getLayoutInflater().inflate(R.layout.view_splash, decor, false);
        decor.addView(splashView);
        // 录背景放在 addView 之后：此时遮罩已经在这一层里（要的就是被压暗后的背景），
        // 而卡片还没经过 layout、尺寸为 0，不会把自己录进去。
        android.graphics.Bitmap splashBackdrop = Glass.capture(this);

        // 遮罩把页面压暗了，但盖不到状态栏——不跟着压的话，上面浅一截下面深一块，
        // 新装的三个版本首启看起来都像「状态栏和软件不统一」
        dimStatusBarForSplash(true);

        // 启动说明卡是浮层，和弹窗共用同一套 M3 语义色，不再读旧皮肤色键
        int onSurface = M3.color(this, M3.ON_SURFACE);
        int onSurfaceVariant = M3.color(this, M3.ON_SURFACE_VARIANT);
        int accent = M3.color(this, M3.PRIMARY);

        View card = splashView.findViewById(R.id.splash_card);
        if (card != null) {
            if (!Glass.apply(card, this, Tokens.Shape.EXTRA_LARGE, splashBackdrop)) {
                card.setBackground(M3.floatingCard(this));
            }
        }
        TextView author = (TextView) splashView.findViewById(R.id.splash_author);
        if (author != null) {
            author.setTextColor(onSurfaceVariant);
        }
        TextView kucan = (TextView) splashView.findViewById(R.id.splash_kucan);
        if (kucan != null) {
            kucan.setTextColor(accent);
        }
        TextView splashDisclaimer = (TextView) splashView.findViewById(R.id.splash_disclaimer);
        if (splashDisclaimer != null) {
            splashDisclaimer.setTextColor(onSurfaceVariant);
        }

        int splashPrimary = onSurface;
        TextView splashTitle = (TextView) splashView.findViewById(R.id.splash_title);
        if (splashTitle != null) {
            splashTitle.setTextColor(splashPrimary);
        }
        TextView splashBody = (TextView) splashView.findViewById(R.id.splash_body);
        if (splashBody != null) {
            splashBody.setTextColor(splashPrimary);
        }
        TextView tip = (TextView) splashView.findViewById(R.id.splash_tip);
        if (tip != null) {
            tip.setTextColor(accent);
        }

        final TextView note = (TextView) splashView.findViewById(R.id.splash_note);
        final TextView button = (TextView) splashView.findViewById(R.id.splash_btn);
        if (button != null) {
            // 主操作用 Filled Button；倒计时期间按 M3 disabled 规范降级
            //（on-surface 12% 底 + 38% 字），不能整块 setAlpha —— 白字压在半透明蓝上会糊掉
            setSplashButtonEnabled(button, false);
            button.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    dismissSplash();
                }
            });
        }
        if (note != null) {
            note.setText(getString(R.string.splash_wait_first));
        }

        // 进场：整层淡入 + 卡片从 96% 轻放大。
        // 这层是盖在首页上的，不做动画的话它就是一整块「砸」下来的白板；
        // 淡入之后它看起来更像一张浮上来的说明卡
        if (UiMotion.enabled(this)) {
            splashView.setAlpha(0f);
            splashView.animate().alpha(1f).setDuration(Tokens.Motion.SPLASH_IN)
                    .setInterpolator(UiMotion.in())
                    .start();
            if (card != null) {
                card.setScaleX(0.96f);
                card.setScaleY(0.96f);
                card.animate().scaleX(1f).scaleY(1f)
                        .setDuration(Tokens.Motion.SPLASH_CARD)
                        .setInterpolator(UiMotion.in())
                        .start();
            }
        }

        final int[] left = {5};
        final boolean[] ready = {false};
        // 倒计时结束后整层可点：点屏幕任意处即可进入
        splashView.setClickable(true);
        splashView.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (ready[0]) {
                    dismissSplash();
                }
            }
        });
        splashTick = new Runnable() {
            @Override
            public void run() {
                left[0]--;
                if (left[0] > 0) {
                    if (note != null) {
                        note.setText(getString(R.string.splash_wait, left[0]));
                    }
                    splashHandler.postDelayed(this, 1000);
                } else {
                    ready[0] = true;
                    if (note != null) {
                        note.setText(getString(R.string.splash_tap_anywhere));
                    }
                    if (button != null) {
                        setSplashButtonEnabled(button, true);
                    }
                }
            }
        };
        splashHandler.postDelayed(splashTick, 1000);
    }

    /** 首启说明层的主按钮：可点 / 倒计时中两种样式，后者按 M3 disabled 令牌降级 */
    private void setSplashButtonEnabled(TextView button, boolean enabled) {
        if (button == null) {
            return;
        }
        button.setEnabled(enabled);
        button.setAlpha(1f);
        if (enabled) {
            button.setBackground(M3.filledButton(this));
            button.setTextColor(M3.color(this, M3.ON_PRIMARY));
        } else {
            button.setBackground(M3.glassSurface(this, M3.SURFACE_CONTAINER, M3.R_PILL));
            button.setTextColor(M3.withAlpha(M3.color(this, M3.ON_SURFACE),
                    Tokens.State.DISABLED_CONTENT));
        }
    }

    /** 调试探针专用：把首启说明层收掉（真机注入不了触摸，截图核对前先关它） */    public void dismissSplashForProbe() {
        dismissSplash();
    }

    /**
     * 首启说明期间状态栏与遮罩同步：显示时把 surface 按 60% 黑压暗（与
     * view_splash 的 #99000000 遮罩同款），图标切白；关闭时交还给
     * UiSkin.applySystemBars 恢复成页面底色。
     */
    private void dimStatusBarForSplash(boolean dim) {
        android.view.Window window = getWindow();
        if (window == null) {
            return;
        }
        if (!dim) {
            UiSkin.applySystemBars(this, ThemeManager.getUiStyle(this), ThemeManager.isDark(this));
            return;
        }
        int surface = UiSkin.barColor(this,
                ThemeManager.getUiStyle(this), ThemeManager.isDark(this));
        // 1 - 0x99/255 ≈ 0.4：遮罩是 60% 黑，页面只剩四成亮度
        final float keep = 1f - 0x99 / 255f;
        int dimmed = android.graphics.Color.rgb(
                Math.round(android.graphics.Color.red(surface) * keep),
                Math.round(android.graphics.Color.green(surface) * keep),
                Math.round(android.graphics.Color.blue(surface) * keep));
        window.setStatusBarColor(dimmed);
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
            View decor = window.getDecorView();
            int flags = decor.getSystemUiVisibility();
            flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
            decor.setSystemUiVisibility(flags);
        }
    }

    private void dismissSplash() {
        splashShown = true;
        ThemeManager.setSplashDone(this);
        if (splashTick != null) {
            splashHandler.removeCallbacks(splashTick);
            splashTick = null;
        }
        dimStatusBarForSplash(false);
        if (splashView != null) {
            // 淡出后再移除：直接 removeView 是一刀切，看起来像被掐断
            View gone = splashView;
            splashView = null;
            UiMotion.fadeOutAndRemove(gone, 1f, null);
        }
    }

    @Override
    protected void onDestroy() {
        if (splashTick != null) {
            splashHandler.removeCallbacks(splashTick);
            splashTick = null;
        }
        settingsPanel = null;
        // 自定义壁纸解码是后台线程，页面销毁后不再回调
        CustomWallpaper.forget(wallpaperReady);
        // 液态底栏的桥是静态的，页面销毁时释放，避免泄漏整棵 View 树
        if (liquidBarView != null) {
            com.takegai.fastcode.compose.LiquidBarBridge bridge =
                    com.takegai.fastcode.compose.LiquidBarBridge.INSTANCE;
            bridge.setHost(null);
            bridge.setExcluded(null);
        }
        if (feature != null) {
            feature.onDestroy();
        }
        if (alive == this) {
            alive = null;
        }
        super.onDestroy();
    }

    /**
     * 打开设置页（第三页）。
     *
     * <p>3.5 起设置不再是盖在首页上的浮层，而是底栏的第三页；从图标别名 /
     * 分享面板 / 短信徽章转交过来时，先落到设置页再把页码切过去。</p>
     */
    public void showSettings(int page, boolean addrDialog) {
        // 两层互斥：从系统分享面板进来时取件码层可能还开着，直接摘掉（不放动画）
        feature.dismissCodesLayer();
        if (page < 0) {
            page = SettingsPanel.PAGE_HUB;
        }
        ensureSettings(page, addrDialog);
        switchPage(PAGE_SETTINGS, true);
        if (settingsPanel != null) {
            settingsPanel.onShown();
        }
    }

    /** 设置页回到第一页（旧的「收起设置层」语义，保留给返回键兜底） */
    void hideSettings() {
        switchPage(FlavorConfig.hasCodes() ? PAGE_CODES : PAGE_ENTRIES, true);
    }

    /** 调试探针（ProbeReceiver）用：真机 input 注入常被拒，搜索词只能走广播 */
    public void probeSearch(String query) {
        SettingsPanel panel = settingsPanel;
        if (panel != null) {
            panel.probeSearch(query);
        }
    }

    /** 打开取件码页；精简版没有这一层，实现里什么都不做 */
    public void showCodes(String sharedText) {
        feature.showCodes(sharedText);
    }

    /** PROBE 用：等价于点一下取件码页标题右边的「清空已取」 */
    public void clearTakenForProbe() {
        feature.clearTakenForProbe();
    }

    /** 开发期自测：把取件码组件 inflate 出来盖在首页上，方便截图核对（PROBE 用） */
    public void showWidgetPreview() {
        feature.showWidgetPreview(false);
    }

    /** gridOnly=true 时只摊开 20 格组件，单独截图核对排版用 */
    public void showWidgetPreview(boolean gridOnly) {
        feature.showWidgetPreview(gridOnly);
    }

    /** 只摊开 1×1 / 1×2 两个跳转组件（PROBE 用） */
    public void showEntryWidgetPreview() {
        feature.showEntryWidgetPreview();
    }

    /**
     * 设置页里换了深浅色：原地重建第三页。
     *
     * <p>颜色是初始化时逐个 View 写死的（不走主题属性，见 SettingsPanel 的注释），
     * 换深浅色只能整棵重建。换的时候不放动画：用户刚点的是「深色」开关，
     * 界面应该立刻变过去。</p>
     */
    void reopenSettings(int page) {
        ViewGroup holder = (ViewGroup) findViewById(R.id.page_settings);
        if (settingsPanel != null) {
            if (holder != null) {
                holder.removeAllViews();
            }
            settingsPanel = null;
        }
        // 设设置页内切深浅色时 applyUiStyle 的判脏键也会变，但这里直接强制重刷一次，
        // 首页、底栏、状态栏都不至于停在旧颜色上
        lastSkinKey = Long.MIN_VALUE;
        settingsPanel = new SettingsPanel(this, page, false);
        settingsPanel.setEmbedded(true);
        if (holder != null) {
            holder.addView(settingsPanel.getView(), new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
        }
        MochiPress.install(settingsPanel.getView());
        applyUiStyle();
        settingsPanel.onShown();
    }

    /**
     * 让首页先画一帧，把显示列表烘热。
     *
     * <p>设置层盖着的时候首页一次都没画过，系统会把它的显示列表回收掉；
     * 等设置层滑走时再重建，那几帧就特别重。滑之前先 invalidate 一次，
     * 把这次重建挪到动画开始之前。</p>
     */
    void warmUpHome() {
        View home = findViewById(R.id.root);
        if (home != null) {
            home.invalidate();
        }
    }

    @Override
    public void onBackPressed() {
        // 取件码层 / 组件预览开着时由功能层先吃掉这一下（精简版永远返回 false）
        if (feature.onBack()) {
            return;
        }
        // 弹窗（手动添加 / 改码 / 地址 / 赞赏码）都挂在首页窗口上，返回键应先关它，
        // 否则会出现「弹窗还在、底下的页面已经切走」的错位
        if (UiMotion.dismissTopDialog()) {
            return;
        }
        // 设置页：二级页先回入口页；已经在入口页就回第一页（精简版第一页是身份码）
        int home = FlavorConfig.hasCodes() ? PAGE_CODES : PAGE_ENTRIES;
        if (currentPage == PAGE_SETTINGS && settingsPanel != null) {
            if (settingsPanel.getCurrentPage() != SettingsPanel.PAGE_HUB) {
                settingsPanel.showPage(SettingsPanel.PAGE_HUB);
                return;
            }
            switchPage(home, true);
            return;
        }
        // 其他页的返回 = 先回第一页，再按一次才退出
        if (currentPage != home) {
            switchPage(home, true);
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // 设置页可能刚换过界面风格，回到首页立刻生效
        applyUiStyle();
        // 列表可能刚被改过、无障碍授权也可能刚在系统设置里变过，全交给功能层刷一遍
        feature.onResume();
        // 服务可能是这次回来才连上的：按当前页重放一次「悬浮按钮收 / 放」
        feature.onTabChanged(currentPage);
        // 按钮按压反馈：整树挂一次（幂等）。onResume 时列表 / 设置层都已就位，
        // 动态 new 出来的行也能覆盖到；换肤只改背景，不会碰这里挂的 OnTouchListener。
        View content = findViewById(android.R.id.content);
        if (content != null) {
            MochiPress.install(content);
        }
        // 设置层还在（比如刚去系统无障碍页给完授权回来）：把它的徽章也刷一遍
        if (settingsPanel != null) {
            settingsPanel.onShown();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        // 离开应用时把「读这一屏」放出来：它本来就是给别的 App 用的。
        // 回到应用后 onResume 会再收起，不会压住底栏和自己的列表。
        feature.onLeaveApp();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        // 选自定义壁纸回来：后台复制进私有目录，完成后重建设置层、首页按新 skinKey 换肤
        if (requestCode == CustomWallpaper.REQUEST_PICK) {
            CustomWallpaper.handleResult(this, resultCode, data, new Runnable() {
                @Override
                public void run() {
                    if (settingsPanel != null) {
                        reopenSettings(settingsPanel.getCurrentPage());
                    } else {
                        lastSkinKey = Long.MIN_VALUE;
                        applyUiStyle();
                    }
                }
            });
            return;
        }
        // 备份 / 恢复的系统文件选择器：交给设置层解析
        if (settingsPanel != null) {
            settingsPanel.onActivityResult(requestCode, resultCode, data);
        }
        // 图库里挑完图回来：解码 → OCR → 抽码存下（识别在后台线程，回调里刷新列表）
        feature.onActivityResult(requestCode, resultCode, data);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (settingsPanel != null) {
            settingsPanel.onRequestPermissionsResult(requestCode, permissions, grantResults);
        }
    }


    /**
     * 拖动「壁纸透明度」时的轻量刷新：只换首页 / 设置页的背景与系统栏，
     * 不遍历整棵树重新上色。滑杆每动一格都会走这里。
     */
    void refreshWallpaperBackgroundNow() {
        int style = ThemeManager.getUiStyle(this);
        boolean dark = ThemeManager.isDark(this);
        View root = findViewById(R.id.root);
        if (root != null) {
            root.setBackground(UiSkin.root(this, style, dark));
        }
        UiSkin.applySystemBars(this, style, dark);
        updateBottomFadeVisibility();
        if (settingsPanel != null) {
            settingsPanel.applyWallpaperBackground();
        }
        // 背景已经是最新的，记下当前组合，避免下次 onResume 再整树重刷
        lastSkinKey = skinKey();
    }

    /**
     * 调试入口用：深色 / 皮肤被 PROBE 改过后，原地重建当前所有层的皮肤。
     * onResume 里那套 applyUiStyle 有 skinKey 判脏、一般不会重刷，这里强制走一遍。
     */
    public void reapplySkin() {
        // 首页和状态栏先刷一遍（applySystemBars 在这里面），否则盖着层时切皮肤
        // 会出现状态栏还是旧颜色、和页面对不上的断层
        lastSkinKey = Long.MIN_VALUE;
        applyUiStyle();
        if (settingsPanel != null) {
            reopenSettings(settingsPanel.getCurrentPage());
        } else {
            feature.reapplySkin();
        }
    }

    /**
     * Apply the selected UI style: page background, card background, shadow,
     * settings button and the small title bar.
     *
     * <p>FLAT = 青简（白底 + 浅青卡片）, GLASS = 雾青（渐变 + 毛玻璃）, PAPER = 素白（浅灰底 + 纯白卡 + 投影）.</p>
     */
    /**
     * 按档位裁剪首页与标题。
     *
     * <p>精简版只留「我的入口」；标准版保留取件码，但短信回补那条全宽主按钮属于专业版，
     * 要一起收掉。判断全走 {@link FlavorConfig}，这里不出现任何档位字符串常量。</p>
     *
     * <p>首页标题固定写「取件快码」而不是 app_name：档位全名八到九个字，22sp 下会撞到
     * 右上角的设置按钮；档位改放在副标题行首，一眼也能看出装的是哪一版。</p>
     */
    private void applyFlavor() {
        TextView title = (TextView) findViewById(R.id.tv_title);
        if (title != null) {
            title.setText(R.string.home_title);
        }
        TextView sub = (TextView) findViewById(R.id.tv_subtitle);
        if (sub != null) {
            String tier = FlavorConfig.tierName(this);
            sub.setText(tier.length() == 0
                    ? getString(R.string.home_subtitle)
                    : tier + " · " + getString(R.string.home_subtitle));
        }
        if (!FlavorConfig.hasCodes()) {
            // 精简版的 inc_home_codes 是空 View，整块只剩外层容器和 22dp 上边距；
            // 容器一起收掉，首页才不会在副标题下面留一道空白
            hideView(R.id.codes_section);
            hideView(R.id.codes_header);
            hideView(R.id.codes_body);
        } else if (!FlavorConfig.hasSms()) {
            hideView(R.id.btn_read_sms);
        }
    }

    private void hideView(int id) {
        View view = findViewById(id);
        if (view != null) {
            view.setVisibility(View.GONE);
        }
    }

    /**
     * 给按钮挂点击。控件在当前档位的布局里可能压根不存在（精简版没有取件码那一块），
     * 这时什么都不做——比在每个调用点写一遍判空干净。
     */
    private void bindClick(int id, View.OnClickListener listener) {
        View view = findViewById(id);
        if (view != null) {
            view.setOnClickListener(listener);
        }
    }

    private void bindLongClick(int id, View.OnLongClickListener listener) {
        View view = findViewById(id);
        if (view != null) {
            view.setOnLongClickListener(listener);
        }
    }

    private void applyUiStyle() {
        // 这套换肤要遍历整棵首页树重新设背景和文字色，一次几十个 View。
        // onResume 每次都会调它（用户可能刚在设置里换了风格），但绝大多数时候
        // 什么都没变——那时候再整树刷一遍，正好压在返回首页的转场动画上。
        long key = skinKey();
        if (key == lastSkinKey) {
            return;
        }
        lastSkinKey = key;

        int style = ThemeManager.getUiStyle(this);
        boolean dark = ThemeManager.isDark(this);

        View root = findViewById(R.id.root);
        if (root != null) {
            root.setBackground(UiSkin.root(this, style, dark));
        }
        // 状态栏、导航栏跟着页面底色一起换
        UiSkin.applySystemBars(this, style, dark);
        // 壁纸铺满时底部不要再盖一层底栏色的雾
        updateBottomFadeVisibility();

        int columns = ThemeManager.getColumns(this);
        rowAll.setColumns(columns);
        rowAll.setSquare(false);
        // 单列是 60dp 的 M3 列表项；多列时格子更高，图标在上名字在下
        rowAll.setCellHeightDp(columns == 1 ? 60 : 104);
        applyGridMode(rowAll, columns > 1);
        applyToGroup(rowAll, style, dark);

        // 文字颜色一律在这里定死，不依赖主题属性。
        // 原因：Activity 声明了 configChanges="uiMode"，在设置里切深浅色时不会重建，
        // 主题仍是旧的，?android:attr/textColorPrimary 会把标题画成黑底黑字。
        int primary = M3.color(this, M3.ON_SURFACE);
        int secondary = M3.color(this, M3.ON_SURFACE_VARIANT);
        int accent = M3.color(this, M3.PRIMARY);
        TextView title = (TextView) findViewById(R.id.tv_title);
        if (title != null) {
            title.setTextColor(primary);
        }
        TextView subtitle = (TextView) findViewById(R.id.tv_subtitle);
        if (subtitle != null) {
            subtitle.setTextColor(secondary);
        }
        TextView entriesTitle = (TextView) findViewById(R.id.tv_title_entries);
        if (entriesTitle != null) {
            entriesTitle.setTextColor(primary);
        }
        TextView entriesSub = (TextView) findViewById(R.id.tv_subtitle_entries);
        if (entriesSub != null) {
            entriesSub.setTextColor(secondary);
        }
        TextView sectionAll = (TextView) findViewById(R.id.section_all);
        if (sectionAll != null) {
            sectionAll.setTextColor(primary);
        }
        ImageView addAll = (ImageView) findViewById(R.id.btn_add_all);
        if (addAll != null) {
            // 减法：加号钮从中性灰圆（surface-high）+ 深墨加号，
            // 不再用 primary-container 淡蓝——蓝色只留给主按钮。
            // V2：加号 = 白玻璃圆钮（悬浮件材质）
            addAll.setBackground(M3.circleButton(this));
            addAll.setImageDrawable(M3Icons.tinted(this, M3Icons.PLUS,
                    M3.color(this, M3.ON_SURFACE)));
        }
        TextView hint = (TextView) findViewById(R.id.tv_hint);
        if (hint != null) {
            hint.setTextColor(secondary);
            hint.setVisibility(style == ThemeManager.UI_PAPER ? View.GONE : View.VISIBLE);
        }

        // 取件码区块
        TextView codesSection = (TextView) findViewById(R.id.codes_section_title);
        if (codesSection != null) {
            codesSection.setTextColor(primary);
        }
        TextView codesHint = (TextView) findViewById(R.id.codes_hint);
        if (codesHint != null) {
            codesHint.setTextColor(secondary);
        }
        TextView codesToggle = (TextView) findViewById(R.id.btn_codes_toggle);
        if (codesToggle != null) {
            codesToggle.setTextColor(secondary);
            // 与「我的入口」的加号、设置页图标按钮共用同一套 M3 涟漪底，
            // 按下去的反馈不再依赖系统默认的 borderless（各 ROM 表现不一）
            codesToggle.setBackground(M3.textButton(this));
        }
        TextView codesMore = (TextView) findViewById(R.id.btn_codes_all);
        if (codesMore != null) {
            codesMore.setTextColor(accent);
            codesMore.setBackground(M3.textButton(this));
        }
        // 主操作：Filled Button，纯文字。页面唯一的蓝色块——它是用户进来要点的那个键
        TextView readSms = (TextView) findViewById(R.id.btn_read_sms);
        if (readSms != null) {
            readSms.setBackground(UiSkin.primaryPill(this, dark));
            // 深色下 primary 是浅蓝，字必须用 on-primary（深蓝）；写死白色在深色里几乎看不见
            readSms.setTextColor(M3.color(this, M3.ON_PRIMARY));
            readSms.setCompoundDrawablesRelative(null, null, null, null);
        }
        // 三个次操作全部用麻薯「描边」按钮：白底 + 细蓝边 + 蓝字，各自独立
        int[] actionIds = {R.id.btn_paste, R.id.btn_manual, R.id.btn_screen};
        for (int id : actionIds) {
            TextView action = (TextView) findViewById(id);
            if (action != null) {
                action.setBackground(M3.outlinedButton(this));
                action.setTextColor(M3.color(this, M3.PRIMARY));
            }
        }
        // 换肤会改按钮文字颜色，功能层那边把「读屏取码」的三种状态重设一遍
        if (feature != null) {
            feature.refreshButtons();
        }
        // 取件码空态与「我的入口」空态：同一套三段结构，换肤一起刷
        applyEmptyStateLook(findViewById(R.id.codes_empty), primary, secondary, accent);
        applyEmptyStateLook(findViewById(R.id.tv_empty), primary, secondary, accent);
        // 底栏容器 / 选中块 / 图标染色按新明暗重算。
        // 液态款与 View 底栏互斥：换样式时必须双向切换，否则会停在旧的那套上。
        // 液态款的图标是按明暗预染的位图，深浅色变了也要重建，所以这里总是重装。
        boolean liquid = ThemeManager.getBarStyle(this) == ThemeManager.BAR_LIQUID;
        if (liquid) {
            uninstallLiquidBar();
            installLiquidBar(buildTabItems());
            syncLiquidBarSelection(currentPage);
        } else {
            uninstallLiquidBar();
        }
        if (tabBar != null) {
            tabBar.setBarStyle(ThemeManager.getBarStyle(this));
            tabBar.refreshColors();
            tabBar.setVisibility(liquid ? View.GONE : View.VISIBLE);
        }
    }

    /**
     * 空态卡换肤：surface-container 底 + 包裹图标（primary）+ 标题/说明两级墨色。
     * 颜色不在 XML 写死，深浅色切换全靠这里重刷。
     */
    /**
     * 空态换肤：无卡无底——减法后空态就是居中的三段文字，一张小图标。
     * 卡片背景和图标的圆底磁贴都撤掉，页面上不再多出一块「框」。
     */
    private void applyEmptyStateLook(View root, int primaryInk, int subInk, int accentInk) {
        if (root == null) {
            return;
        }
        root.setBackground(null);
        ImageView icon = (ImageView) root.findViewById(R.id.empty_icon);
        if (icon != null) {
            icon.setBackground(null);
            icon.setPadding(0, 0, 0, 0);
            icon.setImageDrawable(M3Icons.tinted(this, M3Icons.BOX,
                    M3.color(this, M3.OUTLINE)));
        }
        TextView title = (TextView) root.findViewById(R.id.empty_title);
        if (title != null) {
            title.setTextColor(primaryInk);
        }
        TextView sub = (TextView) root.findViewById(R.id.empty_sub);
        if (sub != null) {
            sub.setTextColor(subInk);
        }
    }

    /** 二列 / 三列时把每一格换成"图标在上、名字在下"，避免名字被挤成省略号 */
    private void applyGridMode(LinearLayout group, boolean grid) {
        if (group == null) {
            return;
        }
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child instanceof EntryButton) {
                ((EntryButton) child).setGridMode(grid);
            }
        }
    }
    private void applyToGroup(LinearLayout group, int style, boolean dark) {
        if (group == null) {
            return;
        }
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child instanceof EntryButton) {
                ((EntryButton) child).setUiStyle(style, dark);
            }
        }
    }

    /** 状态栏高度（px）：透明状态栏下自己补 padding，避免标题被状态栏压住 */
    private int statusBarHeight() {
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : 0;
    }

    /**
     * 底部导航区（三键栏 / 手势小白条）适配：页面铺到屏幕底，只把页面和浮动
     * 底栏让出系统手势条的安全区，避免底部出现一条异色带。
     */
    private void applyNavBarInsets() {
        final View root = findViewById(R.id.root);
        final View tabBar = findViewById(R.id.tab_bar);
        if (root == null) {
            return;
        }
        // 部分 ROM 在手势模式（小白条）下给应用的 inset 是 0，但小白条仍然
        // 悬浮在应用之上——底栏会被压到屏幕底缘。手势模式强制保留安全边距，
        // 三个档位共用这段逻辑
        final boolean gestureNav = isGestureNav();
        final float dm = getResources().getDisplayMetrics().density;
        final int gestureLo = Math.round(12f * dm);
        final int gestureHi = Math.round(16f * dm);
        // 底栏视图高 88dp，胶囊在视图内上边距 12dp：margin 归零时胶囊正好离底 12dp
        final int baseMargin = 0;
        root.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View v, WindowInsets insets) {
                int bottom = insets.getSystemWindowInsetBottom();
                if (gestureNav) {
                    // 手势模式：既不贴底（压住小白条），也不悬空（和小白条脱节）
                    bottom = Math.max(gestureLo, Math.min(bottom, gestureHi));
                }
                if (tabBar != null) {
                    ViewGroup.MarginLayoutParams lp =
                            (ViewGroup.MarginLayoutParams) tabBar.getLayoutParams();
                    lp.bottomMargin = baseMargin + bottom;
                    tabBar.setLayoutParams(lp);
                }
                if (liquidBarView != null) {
                    ViewGroup.MarginLayoutParams lp =
                            (ViewGroup.MarginLayoutParams) liquidBarView.getLayoutParams();
                    // View 版视图高 88dp、胶囊顶部留 12dp，胶囊底边 = margin + 12dp；
                    // 液态视图高度就是胶囊，这里补同样的 12dp，两者胶囊位置完全重合
                    lp.bottomMargin = bottom + Math.round(12 * dm);
                    liquidBarView.setLayoutParams(lp);
                }
                padPageBottom(R.id.page_codes, bottom);
                padPageBottom(R.id.page_entries, bottom);
                padPageBottom(R.id.page_settings, bottom);
                return insets;
            }
        });
        root.requestApplyInsets();
    }

    /**
     * 底部淡化：一层「透明 → 底栏填充色」的渐变盖在页面下缘、底栏之下。
     * 终点色用底栏自己的颜色（实心款 = 底栏底色，玻璃/液态款 = 页面底色），
     * 底栏像从一层自己颜色的雾里长出来，而不是贴在内容上。
     */
    private void setupBottomFade() {
        final View root = findViewById(R.id.root);
        final View tabBar = findViewById(R.id.tab_bar);
        if (!(root instanceof android.view.ViewGroup) || !(tabBar != null
                && tabBar.getParent() == root)) {
            return;
        }
        int barStyle = ThemeManager.getBarStyle(this);
        int endColor;
        if (barStyle == ThemeManager.BAR_SOLID) {
            // 实心款：与底栏填充色用同一个混合比（surfaceContainer → surface 55%），
            // 雾的尽头正好是底栏的颜色
            int sc = M3.color(this, M3.SURFACE_CONTAINER);
            int sf = M3.color(this, M3.SURFACE);
            endColor = 0xFF000000
                    | (Math.round(((sc >> 16) & 0xFF) * 0.45f + ((sf >> 16) & 0xFF) * 0.55f) << 16)
                    | (Math.round(((sc >> 8) & 0xFF) * 0.45f + ((sf >> 8) & 0xFF) * 0.55f) << 8)
                    | Math.round((sc & 0xFF) * 0.45f + (sf & 0xFF) * 0.55f);
        } else {
            endColor = M3.color(this, M3.SURFACE);
        }
        int rgb = endColor & 0x00FFFFFF;
        // 顶部全透明 → 底部实色；到底栏顶部一线雾已基本成形，
        // 卡片在碰到底栏之前就完全融进雾里
        android.graphics.drawable.GradientDrawable gradient =
                new android.graphics.drawable.GradientDrawable(
                        android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                        new int[]{rgb, (0xB3 << 24) | rgb, endColor});
        View fade = new View(this);
        fade.setBackground(gradient);
        fade.setClickable(false);
        fade.setFocusable(false);
        fade.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        float dm = getResources().getDisplayMetrics().density;
        android.widget.FrameLayout.LayoutParams lp =
                new android.widget.FrameLayout.LayoutParams(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        Math.round(110f * dm),
                        android.view.Gravity.BOTTOM);
        android.view.ViewGroup parent = (android.view.ViewGroup) root;
        parent.addView(fade, parent.indexOfChild(tabBar), lp);
        bottomFade = fade;
        updateBottomFadeVisibility();
    }

    /** 自定义壁纸铺满页面时，底部不要再蒙一层底栏色的白雾 */
    private void updateBottomFadeVisibility() {
        if (bottomFade != null) {
            bottomFade.setVisibility(CustomWallpaper.isShown(this) ? View.GONE : View.VISIBLE);
        }
    }

    /** 手势导航（小白条）模式判定：其余导航方式交给系统 inset */
    private boolean isGestureNav() {
        try {
            int mode = android.provider.Settings.Secure.getInt(
                    getContentResolver(), "navigation_mode", 0);
            if (mode == 2) {
                return true;
            }
        } catch (Throwable t) {
            // 读不到就交给系统 inset
        }
        return false;
    }

    private void padPageBottom(int id, int bottom) {
        View page = findViewById(id);
        if (page == null) {
            return;
        }
        if (page instanceof android.widget.ScrollView) {
            // 让内容止步于安全区，不钻进手势条
            ((android.widget.ScrollView) page).setClipToPadding(true);
        }
        page.setPadding(page.getPaddingLeft(), page.getPaddingTop(),
                page.getPaddingRight(), bottom);
    }

    /** 恢复某一组上次的顺序 */
    private void bindGroup(final IconRowLayout row, final String prefKey) {
        if (row == null) {
            return;
        }
        final int count = row.getOrder().length;
        if (count > 0) {
            row.setOrder(ThemeManager.getOrder(this, prefKey, count));
        }
        row.setOnOrderChangedListener(new IconRowLayout.OnOrderChangedListener() {
            @Override
            public void onOrderChanged(int[] order) {
                ThemeManager.saveOrder(MainActivity.this, prefKey, order);
                // 拖动换位后长按菜单也要立刻换顺序，不等下次启动
                com.takegai.fastcode.widget.ShortcutSync.syncAsync(MainActivity.this);
            }
        });
    }

    /** 单击跳转（排序改到分组标题的「+」里点数字） */
    private void bindEntry(int viewId, final JumpManager.Entry entry) {
        EntryButton button = (EntryButton) findViewById(viewId);
        if (button == null) {
            return;
        }
        button.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {

                JumpManager.jump(MainActivity.this, entry);
            }
        });


    }
}
