package com.takegai.fastcode;

import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.ContentValues;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.provider.MediaStore;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;


/**
 * 设置页：三张分组卡片。
 *
 * <p><b>为什么是「盖在首页上的一层 View」而不是一个 Activity</b>：换个 Activity 就得
 * 换窗口。这台机器上只要新窗口把任务铺满，系统就会把首页 onStop、回收它的 Surface；
 * 返回时首页要从零建窗口、重绘一整屏 1200×2670，这一下正好压在转场动画头上——
 * 「按了返回，画面先愣一下才动」就是这么来的。做成同一窗口里的一层 View 之后，
 * 首页一直在那儿画着，进退场只是这一层的 translationX，没有任何窗口重建。</p>
 *
 * <p>配色不走 {@code ?android:attr/textColorPrimary}：切深浅色时 Activity 会被
 * {@code configChanges} 拦住不重建，主题里的颜色属性不会刷新，标题就会在深色底上印黑字
 * （1.49 踩过这个坑）。这里让布局里的每个 TextView 带 {@code android:tag}，按 tag 递归上色。</p>
 */
public class SettingsPanel {

    /** 宿主：Toast、startActivity、getString 都借它 */
    private final MainActivity host;
    /** 这一层的根（activity_settings 的 ScrollView） */
    private final View root;

    /** QQ 群邀请链接（取件快码交流群），点一下用系统浏览器 / QQ 打开 */
    private static final String GROUP_URL =
            "https://qun.qq.com/universal-share/share?ac=1"
                    + "&authKey=mQTq2Q8mdtLuhywN3rsDvKgMRQDe1NryGw0fz5OTokkheVGvnT02HE2g3pRSwR72"
                    + "&busi_data=eyJncm91cENvZGUiOiIxMDAxMzAwNzAzIiwidG9rZW4iOiJsb1pUR0E5NjIzTGlqeUdtdlk5cmFJWG1NeERleDY4NkZ0VzhlVFVJZ1gxVTJlUE8yb09GY1grMm5SRGR0YkEzIiwidWluIjoiMTM3MDE2MjMxMiJ9"
                    + "&data=ciSEBNYgjszXRviel35C6HeTbJ-gM_st2YJCgwtdr-iSLB31yrrZVulY7lFWfy3lD6nOKoswSunNnCRH4vYYUQ"
                    + "&svctype=4&tempid=h5_group_info";

    /** 作者主页：酷安个人页与 GitHub 主页 */
    private static final String COOLAPK_URL = "https://www.coolapk.com/u/27888540";
    private static final String GITHUB_URL = "https://github.com/ranhou2";

    private static final int[] ICON_VIEW_IDS = {
            R.id.icon_style_0,
            R.id.icon_style_1,
            R.id.icon_style_2
    };

    // 每张分组卡的背景在 applySkin 里统一设成 M3 surface-container-low
    private static final int[] CARD_IDS = {
            R.id.card_hub_appearance,
            R.id.card_hub_codes,
            R.id.card_hub_other,
            R.id.card_general,
            R.id.card_screen,
            R.id.card_about,
            R.id.card_support
    };

    /** 入口页：可搜索、可跳转的行（每行只对应一个目的地，不再重复入口） */
    private static final int[] HUB_ROW_IDS = {
            R.id.row_hub_look,
            R.id.row_hub_start_page,
            R.id.row_hub_accessibility, R.id.row_hub_screen,
            R.id.row_hub_sms_record, R.id.row_hub_address, R.id.row_hub_widget,
            R.id.row_hub_backup, R.id.row_hub_about, R.id.row_hub_support
    };

    /** 页码：0 是入口列表，1~5 是五个二级页 */
    static final int PAGE_HUB = 0;
    static final int PAGE_APPEARANCE = 1;
    static final int PAGE_SCREEN = 2;
    static final int PAGE_SUPPORT = 3;
    static final int PAGE_ABOUT = 4;
    public static final int PAGE_ADDRESS = 5;
    static final int PAGE_WIDGET = 6;
    static final int PAGE_SMS = 7;
    static final int PAGE_BACKUP = 8;

    /** 通知权限的请求码，和 MainActivity 里别的请求码错开就行 */

    private static final int[] PAGE_VIEWS = {
            R.id.page_hub,
            R.id.page_appearance,
            R.id.page_screen,
            R.id.page_support,
            R.id.page_about,
            R.id.page_address,
            R.id.page_widget,
            R.id.page_sms,
            R.id.page_backup,
    };

    /** 每页自己的标题 / 副标题，切页时换掉，不然进「外观」还写着「设置」很怪 */
    private static final int[] PAGE_TITLES = {
            R.string.settings_title,
            R.string.settings_appearance_title,
            R.string.settings_screen_title,
            R.string.settings_support_title,
            R.string.settings_about_title,
            R.string.settings_address_page_title,
            R.string.setting_widget,
            R.string.hub_sms_title,
            R.string.settings_backup_title,
    };

    private static final int[] PAGE_SUBS = {
            R.string.settings_subtitle,
            R.string.settings_appearance_sub,
            R.string.settings_screen_sub,
            R.string.settings_support_sub,
            R.string.settings_about_sub,
            R.string.settings_address_page_sub,
            R.string.setting_widget_desc,
            R.string.sms_page_sub,
            R.string.settings_backup_sub,
    };

    /**
     * 每行点进去是哪一页（与 {@link #HUB_ROW_IDS} 一一对应）。
     *
     * <p>搜索的索引不只取行内那几个字：行点进去的那一页里所有文案（选项名、说明、
     * 页头标题副标题）都算这一行的关键字。否则「两列」「Shizuku」「透明度」这些
     * 只出现在二级页上的东西，在设置搜索里一个都搜不到。</p>
     */
    private static final int[] ROW_PAGES = {
            PAGE_APPEARANCE,    // 外观与主题
            PAGE_HUB,           // 启动页：弹窗选择，不跳页
            PAGE_SCREEN,        // 无障碍（搜索时带上取屏页文案）
            PAGE_SCREEN,        // 读屏取码聚合行（专业版）
            PAGE_SMS,           // 短信取码（实时/轮询/回补/间隔）
            PAGE_ADDRESS,       // 驿站地址
            PAGE_WIDGET,        // 桌面小组件
            PAGE_BACKUP,        // 数据与备份
            PAGE_ABOUT,         // 关于
            PAGE_SUPPORT,       // 支持
    };

    /** 读屏 / 短信 / 驿站 / 组件这四页的接线口：full 有实现，lite 是空壳 */
    private final SettingsFeature feature;

    private int page = PAGE_HUB;
    /** 上一次真正显示过的页；-1 表示这一轮还没显示过（第一次显示） */
    private int lastPage = -1;

    /**
     * 内嵌模式：整个设置页作为首页底栏的第三页，而不是盖在首页上的浮层。
     * 内嵌时没有「收起」这个动作，返回键由 MainActivity 处理，左上角返回钮藏掉。
     */
    private boolean embedded;

    /** 离开入口页时的滚动位置：从二级页回来要落回原处，而不是回顶部 */
    private int hubScrollY = -1;

    /**
     * 每个二级页的图标块色系（顺序对齐 PAGE_VIEWS；-1 = 入口页不显示）。
     * 色系与来源行完全一致——页头这块渐变色就是「你从哪行进来的」的视觉锚点。
     */
    /** 被档位裁掉、不参与搜索的行 */
    private final java.util.Set<Integer> hubDisabled = new java.util.HashSet<Integer>();

    SettingsPanel(MainActivity host, int startPage, boolean addrDialog) {
        this.host = host;
        this.root = android.view.LayoutInflater.from(host)
                .inflate(R.layout.activity_settings, null);

        feature = FeatureFactory.settings(host, this);

        applySkin();
        feature.applyTier();
        setupHub();
        setupDarkModePicker();
        setupColumnPicker();
        setupBarStylePicker();
        setupCardStylePicker();
        setupWallpaperTint();
        setupCustomWallpaper();
        setupEntryLiquid();
        setupIconPicker();
        feature.bindPages();
        setupAbout();
        setupSupport();
        if (startPage < PAGE_HUB || startPage >= PAGE_VIEWS.length) {
            startPage = PAGE_HUB;
        }
        showPage(startPage);
        if (addrDialog) {
            // 调试入口：PROBE 广播带 --ez addr_dialog true 时把弹窗直接摊开，方便截图核对
            feature.openAddressEditor();
        }
    }

    /** 交给宿主挂到内容层上 */
    View getView() {
        return root;
    }

    /** 当前页码，深层换肤后原地重建设置层时要回到同一页 */
    int getCurrentPage() {
        return page;
    }

    /**
     * 切成内嵌模式：第三页时调用。
     *
     * <p>三件事：藏掉左上角返回钮（页面切换交给底栏 / 系统返回）、
     * 顶部留白从「盖在状态栏上」的 44dp 收成 10dp（外面的 FrameLayout 已经
     * 让出状态栏），底部加到底栏以上，最后一行不会被胶囊压住。</p>
     */
    void setEmbedded(boolean embedded) {
        this.embedded = embedded;
        if (!embedded) {
            return;
        }
        View back = findViewById(R.id.btn_settings_back);
        if (back != null) {
            back.setVisibility(View.GONE);
        }
        float density = host.getResources().getDisplayMetrics().density;
        View content = findViewById(R.id.settings_content);
        if (content != null) {
            content.setPadding(content.getPaddingLeft(), Math.round(10 * density),
                    content.getPaddingRight(), Math.round(112 * density));
        }
    }

    /** 打开「添加取件点」弹窗（调试广播 / 外部转交用） */
    void openAddressEditor() {
        feature.openAddressEditor();
    }

    /** 再点一次「设置」标签：回到设置首页顶部 */
    void scrollTop() {
        View root = findViewById(R.id.settings_root);
        if (root instanceof android.widget.ScrollView) {
            ((android.widget.ScrollView) root).smoothScrollTo(0, 0);
        }
    }

    /** 每次重新显示时把状态重新算一遍（授权可能是在系统设置里改的） */
    void onShown() {
        updateStartPageValue();
        feature.onShown();
    }

    /** 权限对话框关闭：转给真正绑了开关的功能层 */
    void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        feature.onRequestPermissionsResult(requestCode, permissions, grantResults);
    }

    /** 备份 / 恢复用的系统文件选择器回来了：转给功能层解析 */
    void onActivityResult(int requestCode, int resultCode, android.content.Intent data) {
        feature.onActivityResult(requestCode, resultCode, data);
    }

    /**
     * 设置首页每一行左侧的字形：{视图 id, {@link HubIcons} 字形} 一一配对。
     *
     * <p>写成配对表，而不是「id 数组 + 按小标取字形」：那种写法一旦删行（比如已下线的
     * 「界面风格」占位行）后面所有行都会串位，图标和文字对不上，还没有任何编译期提示。</p>
     */
    private static final int[][] HUB_ICONS = {
            {R.id.hub_icon_look, HubIcons.APPEARANCE},
            {R.id.hub_icon_start_page, HubIcons.DEVICE},
            {R.id.hub_icon_accessibility, HubIcons.SCREEN},
            {R.id.hub_icon_screen, HubIcons.SCREEN},
            {R.id.hub_icon_sms_record, HubIcons.SMS},
            {R.id.hub_icon_address, HubIcons.ADDRESS},
            {R.id.hub_icon_widget, HubIcons.WIDGET},
            {R.id.hub_icon_backup, HubIcons.BACKUP},
            {R.id.hub_icon_about, HubIcons.ABOUT},
            {R.id.hub_icon_support, HubIcons.SUPPORT},
            {R.id.device_icon, HubIcons.DEVICE}
    };

    /**
     * 入口列表：三组入口，点进各自的二级页。
     *
     * <p>原来一页到底，四组卡片摞起来要滑两三屏，「取屏方式」这种刚需夹在中间。
     * 现在一级只放入口，二级才放具体选项，每页都短。</p>
     */
    private void setupHub() {
        // 图标只画一次（纯白字形），颜色由 applySkin 用 colorFilter 统一染成 on-surface
        for (int[] spec : HUB_ICONS) {
            ImageView icon = (ImageView) findViewById(spec[0]);
            if (icon != null) {
                icon.setImageDrawable(HubIcons.get(host, spec[1]));
            }
        }
        ImageView search = (ImageView) findViewById(R.id.search_icon);
        if (search != null) {
            search.setImageDrawable(M3Icons.get(host, M3Icons.SEARCH));
        }
        ImageView back = (ImageView) findViewById(R.id.btn_settings_back);
        if (back != null) {
            back.setImageDrawable(M3Icons.get(host, M3Icons.BACK));
            back.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    // 入口页按返回 = 收起设置层；二级页 = 回入口页
                    onBack();
                }
            });
        }

        click(R.id.row_hub_look, PAGE_APPEARANCE);
        click(R.id.hub_section_appearance, PAGE_APPEARANCE);
        click(R.id.row_hub_screen, PAGE_SCREEN);
        // 「短信取码」进聚合页：实时/轮询/回补/间隔一页管完
        click(R.id.row_hub_sms_record, PAGE_SMS);
        click(R.id.row_hub_address, PAGE_ADDRESS);
        click(R.id.row_hub_widget, PAGE_WIDGET);
        click(R.id.row_hub_backup, PAGE_BACKUP);
        click(R.id.row_hub_about, PAGE_ABOUT);
        click(R.id.row_hub_support, PAGE_SUPPORT);

        // 启动页是弹窗选择，不跳页，单独接线
        View startPage = findViewById(R.id.row_hub_start_page);
        if (startPage != null) {
            startPage.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showStartPageDialog();
                }
            });
        }
        updateStartPageValue();

        // 本机信息卡：档位 + 版本，和安装包必须对得上
        TextView deviceTitle = (TextView) findViewById(R.id.tv_device_title);
        if (deviceTitle != null) {
            String tier = FlavorConfig.tierName(host);
            deviceTitle.setText(getString(R.string.settings_device_title,
                    tier.length() == 0 ? FlavorConfig.displayName(host) : tier));
        }
        TextView deviceVersion = (TextView) findViewById(R.id.tv_device_version);
        if (deviceVersion != null) {
            deviceVersion.setText("v" + FlavorConfig.versionName(host));
        }

        // 搜索框：只过滤入口页的行，不动二级页
        android.widget.EditText searchBox =
                (android.widget.EditText) findViewById(R.id.et_settings_search);
        if (searchBox != null) {
            searchBox.addTextChangedListener(new android.text.TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {
                }

                @Override
                public void onTextChanged(CharSequence s, int start, int before, int count) {
                }

                @Override
                public void afterTextChanged(android.text.Editable s) {
                    applySearch(s == null ? "" : s.toString().trim());
                }
            });
        }
        // 先记下档位裁掉了哪些行（applyTier 已经跑过），搜索时不再把它们放出来
        hubDisabled.clear();
        for (int id : HUB_ROW_IDS) {
            View row = findViewById(id);
            if (row == null || row.getVisibility() == View.GONE) {
                hubDisabled.add(id);
            }
        }
        applySearch("");
    }

    /** 调试探针用：adb input text 灌不了中文，查询词由 ProbeReceiver 广播进来 */
    public void probeSearch(String query) {
        applySearch(query);
    }

    /**
     * 设置搜索：按行内文案做包含匹配，再顺手把空掉的分组与分隔线收起来。
     *
     * <p>档位裁剪先于这里执行（GONE 的行不会因为搜索再被放出来），
     * 所以精简版搜不到「读屏取码」这种它本来就没有的设置。</p>
     */
    /**
     * 启动页三选一：取件码 / 身份码 / 设置。
     *
     * <p>精简版没有取件码页，只给后两项；存的值在启动时还会再按档位兜一次底。</p>
     */
    private void showStartPageDialog() {
        final boolean hasCodes = FlavorConfig.hasCodes();
        final int[] pages = hasCodes
                ? new int[]{ThemeManager.START_CODES, ThemeManager.START_IDENTITY,
                        ThemeManager.START_SETTINGS}
                : new int[]{ThemeManager.START_IDENTITY, ThemeManager.START_SETTINGS};
        final String[] labels = hasCodes
                ? new String[]{getString(R.string.start_page_codes),
                        getString(R.string.start_page_identity),
                        getString(R.string.start_page_settings)}
                : new String[]{getString(R.string.start_page_identity),
                        getString(R.string.start_page_settings)};
        int saved = ThemeManager.getStartPage(host);
        int checked = 0;
        for (int i = 0; i < pages.length; i++) {
            if (pages[i] == saved) {
                checked = i;
                break;
            }
        }
        AlertDialog dialog = new AlertDialog.Builder(host)
                .setTitle(R.string.settings_start_page)
                .setSingleChoiceItems(labels, checked,
                        new android.content.DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(android.content.DialogInterface d, int which) {
                                ThemeManager.setStartPage(host, pages[which]);
                                updateStartPageValue();
                                UiToast.show(host,
                                        getString(R.string.start_page_saved, labels[which]));
                                d.dismiss();
                            }
                        })
                .create();
        // 和其它弹窗同一套玻璃卡、字阶和圆角，不再弹裸系统面板
        Dialogs.show(host, dialog);
    }

    /** 启动页右侧的当前值；精简版的默认取件码要显示成身份码 */
    private void updateStartPageValue() {
        TextView value = (TextView) findViewById(R.id.tv_hub_start_page_value);
        if (value == null) {
            return;
        }
        int saved = ThemeManager.getStartPage(host);
        if (saved == ThemeManager.START_CODES && !FlavorConfig.hasCodes()) {
            saved = ThemeManager.START_IDENTITY;
        }
        int text = saved == ThemeManager.START_SETTINGS ? R.string.start_page_settings
                : saved == ThemeManager.START_IDENTITY ? R.string.start_page_identity
                : R.string.start_page_codes;
        value.setText(text);
    }

    private void applySearch(String query) {
        String q = query == null ? "" : query.trim().toLowerCase(java.util.Locale.getDefault());
        int[] sectionLabels = {R.id.hub_section_appearance, R.id.hub_section_codes,
                R.id.hub_section_other};
        int[] sectionCards = {R.id.card_hub_appearance, R.id.card_hub_codes,
                R.id.card_hub_other};
        int[][] sectionRows = {
                {R.id.row_hub_look, R.id.row_hub_start_page},
                {R.id.row_hub_accessibility, R.id.row_hub_screen,
                        R.id.row_hub_sms_record, R.id.row_hub_address, R.id.row_hub_widget},
                {R.id.row_hub_backup, R.id.row_hub_about, R.id.row_hub_support}
        };

        boolean[] rowVisible = new boolean[HUB_ROW_IDS.length];
        // 二级页文案按页缓存：十行里有多行指向同一页，没必要每次重走一遍 View 树
        java.util.HashMap<Integer, String> pageText = new java.util.HashMap<Integer, String>();
        for (int i = 0; i < HUB_ROW_IDS.length; i++) {
            View row = findViewById(HUB_ROW_IDS[i]);
            if (row == null) {
                continue;
            }
            // 已经被档位裁掉的行不再参与搜索
            boolean allowed = !hubDisabled.contains(HUB_ROW_IDS[i]);
            String haystack = plainText(row);
            int target = i < ROW_PAGES.length ? ROW_PAGES[i] : PAGE_HUB;
            if (target != PAGE_HUB) {
                // 行点进去那一页的文案也算：搜「两列」「Shizuku」「透明度」都能落到对应行
                haystack = haystack + ' ' + pageHaystack(target, pageText);
            }
            boolean match = q.length() == 0
                    || haystack.toLowerCase(java.util.Locale.getDefault()).contains(q);
            boolean visible = allowed && match;
            row.setVisibility(visible ? View.VISIBLE : View.GONE);
            rowVisible[i] = visible;
        }

        boolean anyVisible = false;
        for (int s = 0; s < sectionRows.length; s++) {
            boolean any = false;
            for (int id : sectionRows[s]) {
                int index = indexOfRow(id);
                if (index >= 0 && rowVisible[index]) {
                    any = true;
                    break;
                }
            }
            View label = findViewById(sectionLabels[s]);
            View card = findViewById(sectionCards[s]);
            if (label != null) {
                label.setVisibility(any ? View.VISIBLE : View.GONE);
            }
            if (card != null) {
                card.setVisibility(any ? View.VISIBLE : View.GONE);
            }
            anyVisible |= any;
        }

        // 分隔线只在上下两行都可见时保留。按行 ID 查索引，避免插入新行后硬编码错位。
        dividerBetween(R.id.div_hub_appearance_1,
                R.id.row_hub_look, R.id.row_hub_start_page, rowVisible);
        dividerBetween(R.id.div_hub_codes_access,
                R.id.row_hub_accessibility, R.id.row_hub_sms_record, rowVisible);
        dividerBetween(R.id.div_hub_codes_1, R.id.row_hub_screen, R.id.row_hub_sms_record, rowVisible);
        dividerBetween(R.id.div_hub_codes_2, R.id.row_hub_sms_record, R.id.row_hub_address, rowVisible);
        dividerBetween(R.id.div_hub_codes_3, R.id.row_hub_address, R.id.row_hub_widget, rowVisible);
        dividerBetween(R.id.div_hub_other_backup,
                R.id.row_hub_backup, R.id.row_hub_about, rowVisible);
        dividerBetween(R.id.div_hub_other_1, R.id.row_hub_about, R.id.row_hub_support, rowVisible);

        View empty = findViewById(R.id.tv_search_empty);
        if (empty != null) {
            empty.setVisibility(q.length() > 0 && !anyVisible ? View.VISIBLE : View.GONE);
        }
    }

    private void setDivider(int id, boolean visible) {
        View divider = findViewById(id);
        if (divider != null) {
            divider.setVisibility(visible ? View.VISIBLE : View.GONE);
        }
    }

    /** 上下两行都可见时，才保留它们之间的分隔线 */
    private void dividerBetween(int dividerId, int aboveId, int belowId, boolean[] rowVisible) {
        int a = indexOfRow(aboveId);
        int b = indexOfRow(belowId);
        boolean visible = a >= 0 && b >= 0 && rowVisible[a] && rowVisible[b];
        setDivider(dividerId, visible);
    }

    private int indexOfRow(int id) {
        for (int i = 0; i < HUB_ROW_IDS.length; i++) {
            if (HUB_ROW_IDS[i] == id) {
                return i;
            }
        }
        return -1;
    }

    /** 把一行里所有文案拼起来，作为搜索索引 */
    private String plainText(View view) {
        StringBuilder builder = new StringBuilder();
        collectText(view, builder);
        return builder.toString();
    }

    private void collectText(View view, StringBuilder builder) {
        if (view instanceof TextView) {
            CharSequence text = ((TextView) view).getText();
            if (text != null) {
                builder.append(text).append(' ');
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                collectText(group.getChildAt(i), builder);
            }
        }
    }

    /**
     * 一个二级页的搜索索引：页头标题 + 副标题 + 页里所有文案。
     *
     * <p>页是常驻在布局树里的（切页只是 visibility），所以隐藏状态下也能取到文字，
     * 不必先打开那一页。选项文字是运行时写进 TextView 的（比如「Root」「3 天」），
     * 这里取的是当前值，正好和用户看到的对得上。</p>
     */
    private String pageHaystack(int page, java.util.HashMap<Integer, String> cache) {
        String cached = cache.get(page);
        if (cached != null) {
            return cached;
        }
        StringBuilder builder = new StringBuilder();
        if (page >= 0 && page < PAGE_TITLES.length) {
            builder.append(getString(PAGE_TITLES[page])).append(' ')
                    .append(getString(PAGE_SUBS[page])).append(' ');
        }
        if (page >= 0 && page < PAGE_VIEWS.length) {
            View view = findViewById(PAGE_VIEWS[page]);
            if (view != null) {
                collectText(view, builder);
            }
        }
        String text = builder.toString();
        cache.put(page, text);
        return text;
    }

    private void click(int rowId, final int target) {
        View row = findViewById(rowId);
        if (row == null) {
            return;
        }
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showPage(target);
            }
        });
    }

    private void hideView(int id) {
        View view = findViewById(id);
        if (view != null) {
            view.setVisibility(View.GONE);
        }
    }

    /**
     * 收起一组连续设置行，连同它们中间和末尾的分隔线。
     *
     * <p>行与分隔线都是同一个 LinearLayout 的直接子 View，只 GONE 行会留下一排
     * 孤零零的横线，看起来像界面坏了。这里按首尾 index 整段处理。</p>
     */
    void hideRows(int... rowIds) {
        if (rowIds.length == 0) {
            return;
        }
        View first = findViewById(rowIds[0]);
        if (first == null || !(first.getParent() instanceof ViewGroup)) {
            return;
        }
        ViewGroup parent = (ViewGroup) first.getParent();
        int from = parent.indexOfChild(first);
        int to = from;
        for (int i = 1; i < rowIds.length; i++) {
            View row = findViewById(rowIds[i]);
            if (row != null && row.getParent() == parent) {
                to = Math.max(to, parent.indexOfChild(row));
            }
        }
        // 组前面那条分隔线（上一行和本组之间）也属于这里
        if (from > 0 && !(parent.getChildAt(from - 1) instanceof LinearLayout)) {
            from--;
        }
        // 组末尾的分隔线同理
        if (to + 1 < parent.getChildCount()
                && !(parent.getChildAt(to + 1) instanceof LinearLayout)) {
            to++;
        }
        for (int i = from; i <= to; i++) {
            parent.getChildAt(i).setVisibility(View.GONE);
        }
    }

    /** 这一页在当前档位里存不存在（不存在的页进去也是空的，不如直接退回） */
    private boolean pageAllowed(int target) {
        if (target == PAGE_SCREEN) {
            return FlavorConfig.hasScreenCapture();
        }
        if (target == PAGE_WIDGET) {
            return FlavorConfig.hasWidget();
        }
        if (target == PAGE_ADDRESS) {
            return FlavorConfig.hasAddressBook();
        }
        if (target == PAGE_SMS) {
            return FlavorConfig.hasSms();
        }
        if (target == PAGE_BACKUP) {
            return FlavorConfig.hasBackup();
        }
        return true;
    }

    /**
     * 切页：只显示当前那页，顺手换标题、显示/隐藏返回，并把滚动条拉回顶部。
     *
     * <p>不换 Activity 是有意的——换了以后每个二级页都要各自 applySkin、
     * 各自恢复一遍状态，而这里所有控件本来就是同一棵树上的。</p>
     *
     * <p>翻页有方向：从入口列表往里是「进去」（新页从右侧浮上来），
     * 从二级页回入口列表是「退回」（新页从左侧浮上来）。方向靠上一页是谁来判断，
     * 不靠点击顺序——按返回键和点「‹ 返回」走的是同一条路，方向必须一样。</p>
     */
    /** 二级页页头的白字形：与来源入口行的图标一一对应 */
    private android.graphics.drawable.Drawable glyphForPage(int page) {
        switch (page) {
            case PAGE_APPEARANCE:
                return HubIcons.get(host, HubIcons.APPEARANCE);
            case PAGE_SCREEN:
                return HubIcons.get(host, HubIcons.SCREEN);
            case PAGE_SUPPORT:
                return HubIcons.get(host, HubIcons.SUPPORT);
            case PAGE_ABOUT:
                return HubIcons.get(host, HubIcons.ABOUT);
            case PAGE_ADDRESS:
                return HubIcons.get(host, HubIcons.ADDRESS);
            case PAGE_WIDGET:
                return HubIcons.get(host, HubIcons.WIDGET);
            case PAGE_SMS:
                return M3Icons.get(host, M3Icons.SMS);
            case PAGE_BACKUP:
                return HubIcons.get(host, HubIcons.BACKUP);
            default:
                return null;
        }
    }

    void showPage(int target) {
        // 调试广播 / 旧数据可能直接指向当前档位没有的页，统一退回入口页
        if (!pageAllowed(target)) {
            target = PAGE_HUB;
        }
        int from = page;
        // 第一次显示（onCreate 里那次、换深浅色后原地重建，或调试广播直接落在某一页）：
        // 既不做翻页动画，状态也要按「全部」刷——见下面 refresh 的注释。
        final boolean firstShow = lastPage < 0;
        boolean animate = !firstShow && from != target && UiMotion.enabled(host);
        int direction = (from == PAGE_HUB || target > from) ? 1 : -1;
        lastPage = target;
        page = target;

        for (int i = 0; i < PAGE_VIEWS.length; i++) {
            View view = findViewById(PAGE_VIEWS[i]);
            if (view == null) {
                continue;
            }
            if (i == target) {
                if (animate) {
                    UiMotion.showPage(view, direction);
                } else if (view.getVisibility() != View.VISIBLE) {
                    view.setVisibility(View.VISIBLE);
                    view.setAlpha(1f);
                    view.setTranslationX(0f);
                }
            } else if (animate) {
                UiMotion.hidePage(view);
            } else if (view.getVisibility() != View.GONE) {
                view.setVisibility(View.GONE);
            }
        }
        // 页头锚点：二级页标题旁放一枚与来源行同款的线条图标，
        // 从哪行进来、落到哪页，字形对得上就丢不了。图标不铺底色。
        ImageView pageIcon = (ImageView) findViewById(R.id.settings_page_icon);
        if (pageIcon != null) {
            if (target == PAGE_HUB) {
                pageIcon.setVisibility(View.GONE);
            } else {
                pageIcon.setImageDrawable(glyphForPage(target));
                pageIcon.setColorFilter(M3.color(host, M3.ON_SURFACE));
                pageIcon.setBackground(null);
                pageIcon.setVisibility(View.VISIBLE);
            }
        }
        TextView title = (TextView) findViewById(R.id.tv_settings_title);
        if (title != null) {
            title.setText(PAGE_TITLES[target]);
            if (animate) {
                UiMotion.showText(title, direction);
            }
        }
        TextView sub = (TextView) findViewById(R.id.tv_settings_subtitle);
        if (sub != null) {
            sub.setText(PAGE_SUBS[target]);
            // 三页页头统一：入口页也保留一句副标题，和取件码 / 身份码一致
            sub.setVisibility(View.VISIBLE);
            if (animate) {
                UiMotion.showText(sub, direction);
            }
        }
        // 搜索框 + 本机信息卡只在入口页出现
        View hubHeader = findViewById(R.id.hub_header);
        if (hubHeader != null) {
            hubHeader.setVisibility(target == PAGE_HUB ? View.VISIBLE : View.GONE);
        }
        View back = findViewById(R.id.btn_settings_back);
        if (back != null) {
            // 浮层模式始终留在左上角：入口页按它是收起设置层，二级页是回入口页；
            // 内嵌模式它是底栏的第三页，没有「收起」，直接藏掉
            back.setVisibility(embedded ? View.GONE : View.VISIBLE);
            back.setAlpha(1f);
        }
        if (target == PAGE_HUB) {
            android.widget.EditText searchBox =
                    (android.widget.EditText) findViewById(R.id.et_settings_search);
            if (searchBox != null && searchBox.length() > 0) {
                searchBox.setText("");
            }
        }
        // 共享一个 ScrollView：进二级页滚到顶（那页从头部开始看），
        // 回入口页恢复离开时的位置——从「预设取件点」返回却被甩回页首很难受
        View root = findViewById(R.id.settings_root);
        if (root instanceof android.widget.ScrollView) {
            final android.widget.ScrollView scroll = (android.widget.ScrollView) root;
            if (target == PAGE_HUB && !firstShow) {
                final int restoreY = hubScrollY;
                if (restoreY > 0) {
                    // 等上一页 GONE、本页重新布局后再落位，否则会被旧的高度钳住
                    scroll.post(new Runnable() {
                        @Override
                        public void run() {
                            scroll.scrollTo(0, restoreY);
                        }
                    });
                } else {
                    scroll.scrollTo(0, 0);
                }
            } else {
                if (from == PAGE_HUB && target != PAGE_HUB) {
                    hubScrollY = scroll.getScrollY();
                }
                scroll.scrollTo(0, 0);
            }
        }
        // 每页进来时状态都重新算一遍：授权可能是在别处改的。
        // 但刷新状态会把徽章背景、文字、显隐一口气改掉，这些 View 都要重画——
        // 压在翻页动画的帧里，等于给这几帧额外加活。徽章迟到 160ms 没人看得出来，
        // 动画掉帧却一眼就能看出来，所以有动画时等滑完再刷。
        final int want = target;
        // 地址卡是那页的主体内容，滑进来时不能是空的，只能当场建
        if (feature.onPageEnter(want)) {
            // 这一页自己建好了内容，其余状态仍要算一遍（首帧不走 onResume，等不到宿主那次刷新）
            if (firstShow) {
                feature.onShown();
            }
            return;
        }
        Runnable refresh = new Runnable() {
            @Override
            public void run() {
                if (page != want) {
                    return;
                }
                // 设置里的值可能刚被改过，先同步右侧文案
                updateStartPageValue();
                // 首次显示先走一遍「全部状态」，再走「这一页」的刷新。
                // 只走 onPageShown 的话，落在别的页（调试广播直接跳页、换深浅色后
                // reopenSettings 重建到当前页）时，短信徽章、回补滑杆、地址卡就会停在
                // 布局里的默认值上——和上次「回补天数调了不回显」是同一类问题：
                // 状态刷新绑在了某一条进入路径上。这两步都是幂等的，重复跑不贵。
                if (firstShow) {
                    feature.onShown();
                }
                feature.onPageShown(want);
            }
        };
        if (animate) {
            View targetView = findViewById(PAGE_VIEWS[target]);
            if (targetView != null) {
                targetView.postDelayed(refresh, UiMotion.pageDuration() + 24);
                return;
            }
        }
        refresh.run();
    }

    /**
     * 返回键：二级页先回入口列表，已经在入口列表就滑出去、交给宿主摘掉这一层。
     *
     * @return true 表示这一层吃掉了返回键，宿主不要再处理
     */
    boolean onBack() {
        if (page != PAGE_HUB) {
            showPage(PAGE_HUB);
            return true;
        }
        // 先让下面那页重画一帧再开始滑。
        // 这层盖着的时候首页一直没画过，它的显示列表会被系统（这个 ROM 上叫 RenderLite）
        // 回收掉；直接开滑的话，头三四帧要一边滑一边把整屏首页重新光栅化，
        // 实测那几帧 21/26/34ms，肉眼就是「顿一下才动」。先烘一帧，滑的时候只剩合成。
        host.warmUpHome();
        root.postDelayed(new Runnable() {
            @Override
            public void run() {
                UiMotion.panelOut(root, new Runnable() {
                    @Override
                    public void run() {
                        host.hideSettings();
                    }
                });
            }
        }, 32);
        return true;
    }

    // ------------------------------------------------------------------ 宿主转发
    // 下面这几个是为了让页面代码保持原来「像在 Activity 里」的写法：换宿主时
    // 只改这一层，1130 行页面逻辑一个字都不用动。

    View findViewById(int id) {
        return root.findViewById(id);
    }

    private String getString(int id) {
        return host.getString(id);
    }

    private String getString(int id, Object... args) {
        return host.getString(id, args);
    }

    private android.content.res.Resources getResources() {
        return host.getResources();
    }

    private Context getContext() {
        return host;
    }

    private Object getSystemService(String name) {
        return host.getSystemService(name);
    }

    private String getPackageName() {
        return host.getPackageName();
    }

    private android.content.pm.PackageManager getPackageManager() {
        return host.getPackageManager();
    }

    private void startActivity(Intent intent) {
        host.startActivity(intent);
    }

    private void runOnUiThread(Runnable runnable) {
        host.runOnUiThread(runnable);
    }




    

    









    















    /** 调试用：把设置页滚到底，截图核对靠后的那几行 */
    public void scrollBottom() {
        View root = findViewById(R.id.settings_root);
        if (root instanceof android.widget.ScrollView) {
            ((android.widget.ScrollView) root).fullScroll(View.FOCUS_DOWN);
        }
    }





    





    



    



    // 状态刷新在 onShown()：从系统无障碍页 / Shizuku 授权框回来时宿主会再调一次，
    // 别让「待授权」一直挂着



    /** 页面底色、卡片、文字与系统栏一起跟着界面风格走，和首页保持一致 */
    /** 换肤时把一个三段选择器按新明暗重建（轨道、药丸、字色一起） */
    private void refreshSegment(int id) {
        View view = findViewById(id);
        if (view instanceof com.takegai.fastcode.widget.LiquidSegmented) {
            ((com.takegai.fastcode.widget.LiquidSegmented) view).refreshColors();
        }
    }

    private void applySkin() {
        int style = ThemeManager.getUiStyle(host);
        boolean dark = ThemeManager.isDark(host);
        View rootView = findViewById(R.id.settings_root);
        if (rootView != null) {
            rootView.setBackground(UiSkin.root(host, style, dark));
        }
        for (int id : CARD_IDS) {
            View card = findViewById(id);
            if (card != null) {
                card.setBackground(M3.card(host, true));
            }
        }
        // 设备卡降为普通卡片：整块 primary-container 太抢，减法后白卡即可；
        // 版本号去底，一行灰字已足够
        View device = findViewById(R.id.card_device);
        if (device != null) {
            device.setBackground(M3.card(host, true));
        }
        View version = findViewById(R.id.tv_device_version);
        if (version != null) {
            version.setBackground(null);
            ((TextView) version).setTextColor(M3.color(host, M3.ON_SURFACE_VARIANT));
        }
        // 两个三段选择器（深色模式 / 每行个数）同一套材质，换肤时按新明暗整块重建
        refreshSegment(R.id.seg_dark);
        refreshSegment(R.id.seg_columns);
        refreshSegment(R.id.seg_bar_style);
        // 搜索框的外框（EditText 的父容器）
        View search = findViewById(R.id.et_settings_search);
        if (search != null) {
            search.setBackgroundColor(android.graphics.Color.TRANSPARENT);
            if (search.getParent() instanceof View) {
                ((View) search.getParent()).setBackground(M3.searchField(host));
            }
        }
        // 读屏开关跟着深浅色重取轨道色
        com.takegai.fastcode.widget.M3Switch hubSwitch =
                (com.takegai.fastcode.widget.M3Switch) findViewById(R.id.hub_screen_switch);
        if (hubSwitch != null) {
            hubSwitch.refreshColors();
        }
        // 壁纸取色开关同样跟着深浅色重取轨道色
        com.takegai.fastcode.widget.M3Switch tintSwitch =
                (com.takegai.fastcode.widget.M3Switch) findViewById(R.id.switch_wallpaper_tint);
        if (tintSwitch != null) {
            tintSwitch.refreshColors();
        }
        // 入口液态玻璃开关也重取一次轨道色
        com.takegai.fastcode.widget.M3Switch entrySwitch =
                (com.takegai.fastcode.widget.M3Switch) findViewById(R.id.switch_entry_liquid);
        if (entrySwitch != null) {
            entrySwitch.refreshColors();
        }
        // 自定义壁纸的说明文案与「清除」按钮跟着当前状态走
        updateCustomWallpaperRow();

        UiSkin.applySystemBars(host, style, dark);

        int primary = M3.color(host, M3.ON_SURFACE);
        int secondary = M3.color(host, M3.ON_SURFACE_VARIANT);
        int accent = M3.color(host, M3.PRIMARY);
        if (rootView != null) {
            tintText(rootView, primary, secondary, accent);
        }
        // 本机卡：与其他分组卡同一材质（V2 WhiteCard，白 0.82 / 24dp，深浅自适应）——
        // 布局里那张静态的 primary-container 淡蓝卡是旧版残留，V2 后格格不入
        View deviceCard = findViewById(R.id.card_device);
        if (deviceCard != null) {
            deviceCard.setBackground(M3.card(host, false));
        }
        // 图标一律无底色：只保留线条字形，用主文字色染色，跟整页的素净白卡一致
        for (int[] spec : HUB_ICONS) {
            ImageView icon = (ImageView) findViewById(spec[0]);
            if (icon != null) {
                icon.setColorFilter(M3.color(host, M3.ON_SURFACE));
                icon.setBackground(null);
            }
        }
        ImageView pageIcon = (ImageView) findViewById(R.id.settings_page_icon);
        if (pageIcon != null) {
            pageIcon.setColorFilter(M3.color(host, M3.ON_SURFACE));
            pageIcon.setBackground(null);
        }
        ImageView back = (ImageView) findViewById(R.id.btn_settings_back);
        if (back != null) {
            // V2：返回键 = 白玻璃圆钮，箭头用主文字色（白底上要看得见）
            back.setBackground(M3.circleButton(host));
            back.setColorFilter(primary);
        }
        ImageView searchIcon = (ImageView) findViewById(R.id.search_icon);
        if (searchIcon != null) {
            searchIcon.setColorFilter(secondary);
        }
        // 三个风格胶囊本身也要重画：深色下它是深底 + 描边
        updateColumnSelection(ThemeManager.getColumns(host));
        updateDarkSelection(ThemeManager.getDarkMode(host));
        updateIconSelection(ThemeManager.getIconStyle(host));
        // 二级页（读屏徽章、地址卡、加号）的配色一起重算
        feature.applyPageSkin();
        // 地址卡现场 new 一堆 View：压在 onCreate 到首帧之间会让进设置页的转场晚一帧，
        // 挪到第一帧画完之后再做，用户看不见差别，动画却顺了
        if (rootView != null) {
            rootView.post(new Runnable() {
                @Override
                public void run() {
                    feature.refreshAddressPage();
                }
            });
        } else {
            feature.refreshAddressPage();
        }
    }

    /**
     * 按 tag 递归上色：primary 主文字、secondary 说明文字、accent 强调（右侧箭头）。
     * 没有 tag 的 View 原样跳过，所以布局里可以混着放 Switch、ImageView。
     */
    private void tintText(View view, int primary, int secondary, int accent) {
        if (view instanceof TextView) {
            Object tag = view.getTag();
            if (tag instanceof String) {
                String role = (String) tag;
                TextView text = (TextView) view;
                if ("primary".equals(role)) {
                    text.setTextColor(primary);
                } else if ("secondary".equals(role)) {
                    text.setTextColor(secondary);
                } else if ("accent".equals(role)) {
                    text.setTextColor(accent);
                } else if ("chevron".equals(role)) {
                    // 箭头是提示，用 outline 一档的灰，不跟标题抢注意力
                    text.setTextColor(M3.withAlpha(secondary, 0.7f));
                }
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                tintText(group.getChildAt(i), primary, secondary, accent);
            }
        }
    }

    /**
     * 底栏样式：实心 / 玻璃 / 液态。选中即落库，
     * 回首页时 skinKey 变了会重刷底栏，不用重启应用。
     */
    private void setupBarStylePicker() {
        com.takegai.fastcode.widget.LiquidSegmented seg =
                (com.takegai.fastcode.widget.LiquidSegmented) findViewById(R.id.seg_bar_style);
        if (seg == null) {
            return;
        }
        seg.setSelectedIndex(ThemeManager.getBarStyle(host), false);
        seg.setOnSegmentSelected(new com.takegai.fastcode.widget.LiquidSegmented
                .OnSegmentSelected() {
            @Override
            public void onSegmentSelected(int index) {
                if (ThemeManager.getBarStyle(host) == index) {
                    return;
                }
                ThemeManager.setBarStyle(host, index);
                host.reopenSettings(page);
            }
        });
    }

    /**
     * 卡片样式：玻璃 / 纯黑。纯黑只在深色模式生效，浅色下自动回退玻璃，
     * 避免深色卡配深色字。选中即落库并重建设置层，首页靠 skinKey 重刷。
     */
    private void setupCardStylePicker() {
        com.takegai.fastcode.widget.LiquidSegmented seg =
                (com.takegai.fastcode.widget.LiquidSegmented) findViewById(R.id.seg_card_style);
        if (seg == null) {
            return;
        }
        seg.setSelectedIndex(ThemeManager.getCardStyle(host), false);
        seg.setOnSegmentSelected(new com.takegai.fastcode.widget.LiquidSegmented
                .OnSegmentSelected() {
            @Override
            public void onSegmentSelected(int index) {
                if (ThemeManager.getCardStyle(host) == index) {
                    return;
                }
                ThemeManager.setCardStyle(host, index);
                host.reopenSettings(page);
            }
        });
    }

    /**
     * 壁纸取色开关：打开后整套角色色（页面、卡片、按钮、底栏）跟随壁纸主色。
     *
     * <p>开关只是记录偏好；真正生效在关闭设置层回首页时（skinKey 变了，整树换肤）。
     * 切换时丢一次取色缓存，换壁纸后重新打开也会重算。</p>
     */
    private void setupWallpaperTint() {
        final com.takegai.fastcode.widget.M3Switch sw =
                (com.takegai.fastcode.widget.M3Switch) findViewById(R.id.switch_wallpaper_tint);
        if (sw == null) {
            return;
        }
        sw.setChecked(ThemeManager.isWallpaperTint(host));
        sw.setOnCheckedChangeListener(new com.takegai.fastcode.widget.M3Switch
                .OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(com.takegai.fastcode.widget.M3Switch view,
                                         boolean checked) {
                if (ThemeManager.isWallpaperTint(host) == checked) {
                    return;
                }
                ThemeManager.setWallpaperTint(host, checked);
                WallpaperTint.clearCache();
                host.reopenSettings(page);
            }
        });
        View row = findViewById(R.id.row_wallpaper_tint);
        if (row != null) {
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    sw.setChecked(!ThemeManager.isWallpaperTint(host));
                }
            });
        }
    }

    /**
     * 自定义壁纸：点行选图，右侧「清除」恢复默认底色。
     *
     * <p>选图走系统 SAF（ACTION_OPEN_DOCUMENT），不需要存储权限；图片由
     * {@link CustomWallpaper} 在后台复制进私有目录，结果回到
     * {@code MainActivity.onActivityResult} 处理，成功后重建设置层。</p>
     */
    private void setupCustomWallpaper() {
        updateCustomWallpaperRow();
        View row = findViewById(R.id.row_custom_wallpaper);
        if (row != null) {
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    CustomWallpaper.pick(host);
                }
            });
        }
        View clear = findViewById(R.id.btn_custom_wallpaper_clear);
        if (clear != null) {
            clear.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    CustomWallpaper.clear(host);
                    host.reopenSettings(page);
                }
            });
        }
        com.takegai.fastcode.widget.MochiSlider seek =
                (com.takegai.fastcode.widget.MochiSlider) findViewById(R.id.seek_wallpaper_alpha);
        if (seek != null) {
            seek.setMax(100);
            seek.setProgress(ThemeManager.getWallpaperTransparency(host));
            seek.setOnSliderChangeListener(new com.takegai.fastcode.widget.MochiSlider
                    .OnSliderChangeListener() {
                @Override
                public void onProgressChanged(com.takegai.fastcode.widget.MochiSlider slider,
                                              int progress, boolean fromUser) {
                    if (!fromUser) {
                        return;
                    }
                    ThemeManager.setWallpaperTransparency(host, progress);
                    updateWallpaperAlphaLabel(progress);
                    // 只重铺背景与系统栏，不重建整页：拖动过程中每格都要即时跟手
                    host.refreshWallpaperBackgroundNow();
                }

                @Override
                public void onStartTrackingTouch(com.takegai.fastcode.widget.MochiSlider slider) {
                    // 无需额外处理
                }

                @Override
                public void onStopTrackingTouch(com.takegai.fastcode.widget.MochiSlider slider) {
                    // 拖动中已经实时落库并刷新，松手不用再重复一次
                }
            });
        }
    }

    /** 壁纸状态变了以后，说明文案、「清除」按钮和透明度滑杆一起换 */
    private void updateCustomWallpaperRow() {
        boolean has = ThemeManager.hasCustomWallpaper(host);
        TextView desc = (TextView) findViewById(R.id.tv_custom_wallpaper_desc);
        if (desc != null) {
            desc.setText(has
                    ? R.string.setting_custom_wallpaper_on
                    : R.string.setting_custom_wallpaper_desc);
        }
        View clear = findViewById(R.id.btn_custom_wallpaper_clear);
        if (clear != null) {
            clear.setVisibility(has ? View.VISIBLE : View.GONE);
        }
        updateWallpaperAlphaRow();
    }

    /** 透明度块：没设置壁纸时整块藏起来；有壁纸时同步滑杆位置与百分比 */
    private void updateWallpaperAlphaRow() {
        boolean has = ThemeManager.hasCustomWallpaper(host);
        View block = findViewById(R.id.wallpaper_alpha_block);
        if (block != null) {
            block.setVisibility(has ? View.VISIBLE : View.GONE);
        }
        int value = ThemeManager.getWallpaperTransparency(host);
        updateWallpaperAlphaLabel(value);
        com.takegai.fastcode.widget.MochiSlider seek =
                (com.takegai.fastcode.widget.MochiSlider) findViewById(R.id.seek_wallpaper_alpha);
        if (seek != null) {
            seek.setMax(100);
            seek.setProgress(value);
            // applySkin 会走到这里：深浅色换了以后滑杆轨道 / 旋钮也要重取色
            seek.refreshColors();
        }
    }

    private void updateWallpaperAlphaLabel(int value) {
        TextView label = (TextView) findViewById(R.id.tv_wallpaper_alpha_value);
        if (label != null) {
            label.setText(value + "%");
        }
    }

    /** 只重铺设置页背景：拖动透明度时用，不重建整页 */
    void applyWallpaperBackground() {
        View rootView = findViewById(R.id.settings_root);
        if (rootView != null) {
            rootView.setBackground(UiSkin.root(host,
                    ThemeManager.getUiStyle(host), ThemeManager.isDark(host)));
        }
    }

    /**
     * 入口液态玻璃开关：控制「我的入口」的跳转格子用液态还是磨砂。
     *
     * <p>开 = 薄纱底 + 倒角高光 + 贴边色散，和拿起来拖动时同一种材质；
     * 关 = 静止磨砂白卡，只在长按拿起时短暂变液态。落库后原地重建设置层，
     * 首页按新的 skinKey 在 applyUiStyle 里整组重刷。</p>
     */
    private void setupEntryLiquid() {
        final com.takegai.fastcode.widget.M3Switch sw =
                (com.takegai.fastcode.widget.M3Switch) findViewById(R.id.switch_entry_liquid);
        if (sw == null) {
            return;
        }
        sw.setChecked(ThemeManager.isEntryLiquid(host));
        sw.setOnCheckedChangeListener(new com.takegai.fastcode.widget.M3Switch
                .OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(com.takegai.fastcode.widget.M3Switch view,
                                         boolean checked) {
                if (ThemeManager.isEntryLiquid(host) == checked) {
                    return;
                }
                ThemeManager.setEntryLiquid(host, checked);
                host.reopenSettings(page);
            }
        });
        View row = findViewById(R.id.row_entry_liquid);
        if (row != null) {
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    sw.setChecked(!ThemeManager.isEntryLiquid(host));
                }
            });
        }
    }

    /**
     * 深浅色：跟随系统 / 固定浅色 / 固定深色。
     *
     * <p>控件本身负责点、按、拖：手指横划过三段会实时换选中色，松手才落到最近的一段，
     * 这里只接「最后落在哪」这一个结果。所以监听器只挂一个，不再给三段各挂 onClick。</p>
     */
    private void setupDarkModePicker() {
        updateDarkSelection(ThemeManager.getDarkMode(host));
        com.takegai.fastcode.widget.LiquidSegmented seg =
                (com.takegai.fastcode.widget.LiquidSegmented) findViewById(R.id.seg_dark);
        if (seg == null) {
            return;
        }
        seg.setOnSegmentSelected(new com.takegai.fastcode.widget.LiquidSegmented
                .OnSegmentSelected() {
            @Override
            public void onSegmentSelected(int index) {
                if (ThemeManager.getDarkMode(host) == index) {
                    return;
                }
                ThemeManager.setDarkMode(host, index);
                host.reopenSettings(page);
            }
        });
    }

    /**
     * 选中态交给控件：药丸滑到那一段，文字用 primary，其余段 on-surface-variant。
     *
     * <p>不再给每段画 primary-container 胶囊、也不再补勾——指示器本身就是药丸，
     * 再加一层底色和勾是三套高亮叠在一起。</p>
     */
    private void updateDarkSelection(int mode) {
        com.takegai.fastcode.widget.LiquidSegmented seg =
                (com.takegai.fastcode.widget.LiquidSegmented) findViewById(R.id.seg_dark);
        if (seg != null) {
            secClearChoice((TextView) findViewById(R.id.dark_follow));
            secClearChoice((TextView) findViewById(R.id.dark_light));
            secClearChoice((TextView) findViewById(R.id.dark_dark));
            seg.setSelectedIndex(mode, false);
        }
    }

    /** 去掉 {@link M3#applyChoice} 拼进文本的透明勾占位，标签恢复成原标题 */
    private void secClearChoice(TextView view) {
        if (view == null) {
            return;
        }
        view.setBackground(null);
        Object stored = view.getTag(R.id.tag_choice_label);
        if (stored instanceof CharSequence) {
            view.setText((CharSequence) stored);
        }
    }

    /** 每行个数 1/2/3：选完回到首页就是新的排法 */
    /**
     * 每行个数：1 / 2 / 3。
     *
     * <p>和「深色模式」共用 {@link com.takegai.fastcode.widget.LiquidSegmented}——
     * 之前这里用的是另一套 DockChooser，拖动只改它自己的选中项、从不回调业务侧，
     * 于是拖到「两列」看着像选中了，返回首页仍是单列，再进来又跳回去。
     * 现在选中即落库，关掉设置层时首页按 skinKey 重排。</p>
     */
    private void setupColumnPicker() {
        com.takegai.fastcode.widget.LiquidSegmented seg =
                (com.takegai.fastcode.widget.LiquidSegmented) findViewById(R.id.seg_columns);
        if (seg == null) {
            return;
        }
        updateColumnSelection(ThemeManager.getColumns(host));
        seg.setOnSegmentSelected(new com.takegai.fastcode.widget.LiquidSegmented
                .OnSegmentSelected() {
            @Override
            public void onSegmentSelected(int index) {
                int columns = index + 1;
                if (ThemeManager.getColumns(host) == columns) {
                    return;
                }
                ThemeManager.setColumns(host, columns);
            }
        });
    }

    /** 把药丸挪到当前值上；控件自己管底色与字色，这里只给位置 */
    private void updateColumnSelection(int columns) {
        com.takegai.fastcode.widget.LiquidSegmented seg =
                (com.takegai.fastcode.widget.LiquidSegmented) findViewById(R.id.seg_columns);
        if (seg != null) {
            // 已经显示在屏幕上就让它自己滑过去；首次展开（还没 layout）直接落位
            seg.setSelectedIndex(Math.max(0, columns - 1), seg.isLaidOut());
        }
    }

    /**
     * 胶囊选中/未选中的字色。
     *
     * <p>选中态是 primary-container 浅蓝底，字用 on-primary-container 深蓝；
     * 未选中是 surface-container 底 + on-surface 正文色，两者都在 M3 令牌里取。</p>
     */
    int chipInk(boolean selected, boolean dark) {
        if (selected) {
            return M3.color(host, M3.ON_PRIMARY_CONTAINER);
        }
        return M3.color(host, M3.ON_SURFACE);
    }

    private void setupIconPicker() {
        int current = ThemeManager.getIconStyle(host);
        updateIconSelection(current);

        for (int i = 0; i < ICON_VIEW_IDS.length; i++) {
            final int style = i;
            View view = findViewById(ICON_VIEW_IDS[i]);
            if (view == null) {
                continue;
            }
            view.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (ThemeManager.getIconStyle(host) == style) {
                        return;
                    }
                    ThemeManager.setIconStyle(host, style);
                    updateIconSelection(style);
                    UiToast.show(host, R.string.icon_changed);
                }
            });
        }
    }

    /** 当前选中的图标加一圈深青描边，其余淡化——暗色图标靠描边才认得出选的是哪个 */
    private void updateIconSelection(int style) {
        boolean dark = ThemeManager.isDark(host);
        for (int i = 0; i < ICON_VIEW_IDS.length; i++) {
            View view = findViewById(ICON_VIEW_IDS[i]);
            if (view == null) {
                continue;
            }
            boolean selected = i == style;
            view.setSelected(selected);
            view.setAlpha(selected ? 1f : 0.55f);
            view.setBackground(UiSkin.iconTile(host, selected, dark));
        }
    }

    /**
     * 关于卡片：软件名 + 档位 + 版本号。
     *
     * <p>名字不写死，来自 flavor 资源里的 app_name；版本号从 PackageManager 读。
     * 效果是「取件快码-精简版 v3.0.0」，档位和安装包必须对得上。</p>
     */
    private void setupAbout() {
        TextView version = (TextView) findViewById(R.id.tv_version);
        if (version != null) {
            version.setText(FlavorConfig.versionLine(host));
        }
        // 入口页页脚空间小，用短档位名 + 版本：「标准版 v3.0.0」
        TextView footer = (TextView) findViewById(R.id.tv_hub_version);
        if (footer != null) {
            String tier = FlavorConfig.tierName(host);
            String v = FlavorConfig.versionName(host);
            footer.setText(tier.length() == 0 ? "v" + v : tier + " v" + v);
        }

        // 检查更新：三档都显示这一行，点了走 feature -> UpdateAgent
        View updateRow = findViewById(R.id.row_about_update);
        boolean canUpdate = true;
        if (updateRow != null) {
            updateRow.setVisibility(canUpdate ? View.VISIBLE : View.GONE);
            if (canUpdate) {
                updateRow.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        feature.checkUpdate();
                    }
                });
            }
        }

        // 酷安 / GitHub 主页：交给系统 resolve，装了对应 App 或浏览器都能打开
        View coolapk = findViewById(R.id.row_coolapk);
        if (coolapk != null) {
            coolapk.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openUrl(COOLAPK_URL);
                }
            });
        }
        View github = findViewById(R.id.row_github);
        if (github != null) {
            github.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openUrl(GITHUB_URL);
                }
            });
        }

        // 更新日志：点开可滚动的简要版本记录
        View changelog = findViewById(R.id.row_changelog);
        if (changelog != null) {
            changelog.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showChangelogDialog(host);
                }
            });
        }

        // 免责声明：点开可滚动的完整声明（权限承诺 / 使用责任 / 开源致谢）
        View disclaimer = findViewById(R.id.row_disclaimer);
        if (disclaimer != null) {
            disclaimer.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showDisclaimerDialog(host);
                }
            });
        }
    }

    /** 3.7.x 的更新条目：新的在上，同类问题合并成一条，只写用户能感知到的现象 */
    public static final String[][] CHANGELOG_375 = {
            {"新增", "取件码可以填「物品」：编辑弹窗里点预设一键填入，也能自己写，新词自动记成预设"},
            {"优化", "首页和取件码列表的副标题优先显示物品，一眼看清这趟取的是什么"},
            {"新增", "桌面新增 4×2 取件码横板组件：最多四条待取码，驿站地址与码值排在同一行"},
            {"新增", "桌面新增 5×1 五个入口组件：五个常用入口一排直达，适合 5 列桌面"},
            {"修复", "取件码识别更准：极兔、淘宝的「12-152」「12-60」这类两段式码，以及得物「Y-11-4」这类字母码都能认出来"},
            {"修复", "状态栏号码、通知栏里的数字不再被误认成取件码（如 130360）"},
            {"优化", "自定义壁纸改为后台解码，冷启动和切页不再被解码卡住首帧"},
            {"优化", "壁纸取色结果缓存，列表滚动时不再每帧重复计算、重复创建对象"},
            {"优化", "「清空已取」支持 6 秒撤销，误删可一键恢复，不再需要确认弹窗"},
            {"优化", "「数据与备份」升级：支持导出 / 导入、加密备份、自动快照与完整性校验"},
            {"优化", "记录落盘改为原子写入，文件异常时自动留档并回退，避免整份记录读不出来"},
            {"优化", "取件码识别更稳：新增快递单号提取，单号、手机号和订单号不再混进取件码"},
            {"优化", "识别结果补充「可能已过期 / 待核对」提示，过期码不再误导"},
            {"优化", "检查更新每次启动只跑一次，减少后台重复请求"},
            {"修复", "专业版 Shizuku 模式一直显示「待授权」、读屏和短信查询无法执行的问题"},
            {"修复", "加强壁纸上的文字对比度，深色壁纸下副标题、说明和空态更清楚"},
            {"修复", "旋转屏幕或弹出键盘时页面反复重建、列表位置丢失的问题"},
            {"修复", "记录文件解析失败后列表整份变空的问题，自动回退到最近一次可用备份"},
    };

    /**
     * 更新日志弹窗：顶部是最新版本的标签条目，下面保留 3.0.0 以来的历史版本。
     */
    public static void showChangelogDialog(android.content.Context context) {
        android.content.res.Resources res = context.getResources();
        android.util.DisplayMetrics metrics = res.getDisplayMetrics();
        float density = metrics.density;
        int pad = Math.round(18 * density);

        com.takegai.fastcode.widget.MaxHeightScrollView scroll =
                new com.takegai.fastcode.widget.MaxHeightScrollView(context);
        scroll.setMaxHeight(Math.round(metrics.heightPixels * 0.55f));

        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);

        // 版本号：跟随 BuildConfig，发版后不用再回来改日志
        TextView version = new TextView(context);
        version.setText("v" + FlavorConfig.versionName(context));
        version.setTextSize(Tokens.TypeScale.SECTION);
        version.setTypeface(version.getTypeface(), android.graphics.Typeface.BOLD);
        version.setTextColor(M3.color(context, M3.ON_SURFACE));
        content.addView(version, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        for (int i = 0; i < CHANGELOG_375.length; i++) {
            addChangelogRow(context, content, CHANGELOG_375[i][0], CHANGELOG_375[i][1], i == 0);
        }

        // 历史版本：分隔线 + 折叠说明（长文本直接滚动看）
        View divider = new View(context);
        divider.setBackgroundColor(M3.color(context, M3.OUTLINE_VARIANT));
        LinearLayout.LayoutParams dividerParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Math.round(density)));
        dividerParams.topMargin = Math.round(18 * density);
        dividerParams.bottomMargin = Math.round(14 * density);
        content.addView(divider, dividerParams);

        TextView historyTitle = new TextView(context);
        historyTitle.setText(R.string.changelog_history);
        historyTitle.setTextSize(Tokens.TypeScale.FOOTNOTE);
        historyTitle.setTypeface(historyTitle.getTypeface(), android.graphics.Typeface.BOLD);
        historyTitle.setTextColor(M3.color(context, M3.ON_SURFACE_VARIANT));
        content.addView(historyTitle);

        TextView history = new TextView(context);
        history.setText(R.string.changelog_body);
        history.setTextSize(Tokens.TypeScale.FOOTNOTE);
        M3.applyLineHeight(history);
        history.setTextColor(M3.color(context, M3.ON_SURFACE_VARIANT));
        LinearLayout.LayoutParams historyParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        historyParams.topMargin = Math.round(6 * density);
        content.addView(history, historyParams);

        scroll.setPadding(pad, pad, pad, pad);
        scroll.addView(content, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final AlertDialog dialog = new AlertDialog.Builder(context)
                .setTitle(R.string.changelog_title)
                .setView(scroll)
                .setPositiveButton(android.R.string.ok, null)
                .create();
        Dialogs.show(context, dialog);
    }

    /** 更新日志单行：左侧「优化 / 修复」标签，右侧说明文字 */
    private static void addChangelogRow(Context context, LinearLayout parent,
                                        String tag, String text, boolean first) {
        float density = context.getResources().getDisplayMetrics().density;
        boolean optimize = context.getString(R.string.changelog_optimize).equals(tag);

        LinearLayout row = new LinearLayout(context);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowParams.topMargin = Math.round((first ? 12 : 10) * density);
        row.setLayoutParams(rowParams);

        TextView chip = new TextView(context);
        chip.setText(tag);
        chip.setTextSize(Tokens.TypeScale.CAPTION);
        chip.setTypeface(chip.getTypeface(), android.graphics.Typeface.BOLD);
        chip.setIncludeFontPadding(false);
        chip.setGravity(android.view.Gravity.CENTER);
        chip.setTextColor(M3.color(context,
                optimize ? M3.ON_PRIMARY_CONTAINER : M3.ON_SURFACE_VARIANT));
        chip.setBackground(optimize
                ? M3.tag(context)
                : M3.round(context, M3.SURFACE_HIGH, Tokens.Shape.TAG));
        int hPad = Math.round(8 * density);
        int vPad = Math.round(3 * density);
        chip.setPadding(hPad, vPad, hPad, vPad);
        row.addView(chip, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView desc = new TextView(context);
        desc.setText(text);
        desc.setTextSize(Tokens.TypeScale.BODY);
        M3.applyLineHeight(desc);
        desc.setTextColor(M3.color(context, M3.ON_SURFACE));
        LinearLayout.LayoutParams descParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        descParams.leftMargin = Math.round(10 * density);
        row.addView(desc, descParams);

        parent.addView(row);
    }

    /**
     * 免责声明弹窗：长文本套 ScrollView，样式与项目其它浮层一致。
     *
     * <p>用系统 AlertDialog 而不另起 Activity，是为了让它挂在设置层所在的窗口里，
     * 切深浅色跟着重绘；标题/按钮/正文三处颜色都显式设，避免系统主题在深色底上印黑字。</p>
     */
    public static void showDisclaimerDialog(android.content.Context context) {
        android.content.res.Resources res = context.getResources();
        android.util.DisplayMetrics metrics = res.getDisplayMetrics();
        // 正文封顶到屏幕的 46%：留出标题、按钮与上下留白，弹窗才像一张卡而不是一整屏
        com.takegai.fastcode.widget.MaxHeightScrollView scroll =
                new com.takegai.fastcode.widget.MaxHeightScrollView(context);
        scroll.setMaxHeight(Math.round(metrics.heightPixels * 0.46f));
        int pad = Math.round(18 * metrics.density);
        TextView body = new TextView(context);
        body.setText(R.string.disclaimer_body);
        body.setTextSize(Tokens.TypeScale.BODY);
        M3.applyLineHeight(body);
        body.setTextColor(M3.color(context, M3.ON_SURFACE));
        scroll.setPadding(pad, pad, pad, pad);
        scroll.addView(body, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        int inkPrimary = M3.color(context, M3.ON_SURFACE);
        int accent = M3.color(context, M3.PRIMARY);
        final AlertDialog dialog = new AlertDialog.Builder(context)
                .setTitle(R.string.disclaimer_title)
                .setView(scroll)
                .setPositiveButton(android.R.string.ok, null)
                .create();
        Dialogs.show(context, dialog);
    }

    /**
     * 支持卡片：交流群直接跳 QQ，赞赏码弹大图。
     *
     * <p>群链接是 {@code qun.qq.com} 的分享页，装了 QQ 会被 QQ 接住，没装就用浏览器打开，
     * 两种都能进群；这里不判断包名，交给系统 resolve。</p>
     */
    private void setupSupport() {
        View group = findViewById(R.id.row_group);
        if (group != null) {
            group.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    openUrl(GROUP_URL);
                }
            });
        }

        View reward = findViewById(R.id.row_reward);
        if (reward != null) {
            reward.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showRewardDialog(R.string.reward_dialog_title,
                            R.string.reward_dialog_hint,
                            R.drawable.reward_qr);
                }
            });
        }

        // 支付宝赞赏码：同一套大图弹窗，换标题、说明和图
        View rewardAlipay = findViewById(R.id.row_reward_alipay);
        if (rewardAlipay != null) {
            rewardAlipay.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showRewardDialog(R.string.reward_alipay_dialog_title,
                            R.string.reward_alipay_dialog_hint,
                            R.drawable.reward_alipay);
                }
            });
        }
    }





    private void openUrl(String url) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            startActivity(intent);
        } catch (ActivityNotFoundException e) {
            UiToast.show(host, R.string.link_failed);
        } catch (SecurityException e) {
            UiToast.show(host, R.string.link_failed);
        }
    }

    /**
     * 赞赏码用大图弹窗看，比在列表里塞一张 200dp 的图干净。
     *
     * <p>微信、支付宝两张码共用一个弹窗，只有标题、说明和图片不同，所以都从参数来。</p>
     */
    private void showRewardDialog(int titleRes, int hintRes, int imageRes) {
        float density = getResources().getDisplayMetrics().density;
        int size = Math.round(260 * density);

        ImageView image = new ImageView(host);
        image.setImageResource(imageRes);
        image.setAdjustViewBounds(true);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setPadding(0, Math.round(8 * density), 0, 0);
        image.setImportantForAccessibility(ImageView.IMPORTANT_FOR_ACCESSIBILITY_NO);
        // 点图就存——不用让用户去找「保存」两个字，也不用长按（长按在部分码图上会弹系统菜单）
        image.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                saveRewardImage(imageRes);
            }
        });

        LinearLayoutHost box = new LinearLayoutHost(host);
        box.addView(image, new ViewGroup.LayoutParams(size, size));

        // 图下面再放一枚大按钮：两种入口并存，手指点哪都行（「宽松一点」）
        TextView save = new TextView(host);
        save.setText(R.string.reward_save);
        save.setTextSize(Tokens.TypeScale.BODY);
        M3.applyLineHeight(save);
        save.setGravity(android.view.Gravity.CENTER);
        save.setTextColor(M3.color(host, M3.ON_SECONDARY_CONTAINER));
        save.setBackground(M3.tonalButton(host));
        int padH = Math.round(22 * density);
        int padV = Math.round(11 * density);
        save.setPadding(padH, padV, padH, padV);
        save.setClickable(true);
        save.setFocusable(true);
        save.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                saveRewardImage(imageRes);
            }
        });
        MochiPress.attach(save);
        box.addView(save, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView hint = new TextView(host);
        hint.setText(hintRes);
        hint.setTextSize(Tokens.TypeScale.CAPTION);
        M3.applyLineHeight(hint);
        hint.setTextColor(M3.color(host, M3.ON_SURFACE_VARIANT));
        hint.setGravity(android.view.Gravity.CENTER);
        box.addView(hint, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        AlertDialog reward = new AlertDialog.Builder(host)
                .setTitle(titleRes)
                .setView(box)
                .setPositiveButton(android.R.string.ok, null)
                .create();
        Dialogs.show(host, reward);
    }

    /**
     * 把赞赏码存进相册。宽松处理：不申请任何权限、不给权限弹窗——
     * MediaStore 由系统写入，Android 10+ 走带 RELATIVE_PATH 的集合，低版本用老 insert；
     * 系统相册写不进（部分 ROM 限制 MediaStore）就退到应用自己的 Pictures 目录，
     * 保证「点了总有个地方能找到」，最差也给一句明确提示。
     */
    private void saveRewardImage(int imageRes) {
        Bitmap bitmap = null;
        try {
            bitmap = BitmapFactory.decodeResource(host.getResources(), imageRes);
        } catch (Throwable ignored) {
        }
        if (bitmap == null) {
            UiToast.show(host, R.string.reward_save_failed);
            return;
        }
        String name = "取件快码-赞赏码-" + System.currentTimeMillis() + ".png";
        // 第一路：系统相册（不需要 WRITE_EXTERNAL_STORAGE，全版本通用）
        try {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Images.Media.DISPLAY_NAME, name);
            values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                values.put(MediaStore.Images.Media.RELATIVE_PATH,
                        android.os.Environment.DIRECTORY_PICTURES + "/取件快码");
            }
            Uri uri = host.getContentResolver()
                    .insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            if (uri != null) {
                java.io.OutputStream out = host.getContentResolver().openOutputStream(uri);
                if (out != null) {
                    try {
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
                        out.flush();
                        UiToast.show(host, R.string.reward_saved);
                        return;
                    } finally {
                        out.close();
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        // 第二路：应用私有 Pictures（不需要权限，文件管理器里能找到）
        try {
            java.io.File dir = new java.io.File(host.getExternalFilesDir(
                    android.os.Environment.DIRECTORY_PICTURES), "取件快码");
            if (!dir.exists()) {
                dir.mkdirs();
            }
            java.io.File file = new java.io.File(dir, "reward_" + imageRes + ".png");
            java.io.OutputStream out = new java.io.FileOutputStream(file);
            try {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
                out.flush();
            } finally {
                out.close();
            }
            UiToast.showLong(host, R.string.reward_saved_private);
        } catch (Throwable ignored) {
            UiToast.show(host, R.string.reward_save_failed);
        }
    }

    /** 弹窗里的竖排容器：ImageView 与说明文字居中上下排 */
    private static class LinearLayoutHost extends android.widget.LinearLayout {
        LinearLayoutHost(android.app.Activity activity) {
            super(activity);
            setOrientation(VERTICAL);
            setGravity(android.view.Gravity.CENTER_HORIZONTAL);
            int pad = Math.round(20 * activity.getResources().getDisplayMetrics().density);
            setPadding(pad, pad, pad, 0);
        }
    }
}
