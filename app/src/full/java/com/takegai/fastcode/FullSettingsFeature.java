package com.takegai.fastcode;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * 标准版 / 专业版的设置页功能层：读屏取码（三种方式、开关、状态徽章）、
 * 短信四页（手动回补、回补范围、自动记录、检测间隔）、驿站地址簿、桌面组件透明度。
 *
 * <p>只存在于 {@code src/full}。精简版的编译单元看不到这个文件，
 * {@code AddressBook} / {@code ScreenHarvest} / {@code SmsWatchService} 这些类
 * 也就不会进精简版的 dex。设置页那边只认父类 {@link SettingsFeature}。</p>
 */
public class FullSettingsFeature extends SettingsFeature {

    /** 通知权限的请求码，和首页那边别的请求码错开就行 */
    private static final int REQ_NOTIFY = 0x51;
    /** 实时收短信：RECEIVE_SMS 是危险权限，必须走系统授权对话框 */
    private static final int REQ_SMS = 0x52;

    /** 入口页的短信天数滑杆只绑一次监听，onShown 里只同步进度与文案 */

    private static final int[] MODE_ROWS = {
            R.id.row_mode_accessibility,
            R.id.row_mode_shizuku,
            R.id.row_mode_root,
    };
    private static final int[] MODE_STATES = {
            R.id.mode_accessibility_state,
            R.id.mode_shizuku_state,
            R.id.mode_root_state,
    };
    private static final int[] MODE_IDS = {
            ThemeManager.MODE_ACCESSIBILITY,
            ThemeManager.MODE_SHIZUKU,
            ThemeManager.MODE_ROOT,
    };


    public FullSettingsFeature(MainActivity host, SettingsPanel panel) {
        super(host, panel);
    }

    @Override
    public void applyTier() {
        super.applyTier();
        // 标准版把「读屏取码」拆成无障碍独立入口；专业版继续用聚合行。
        boolean standard = !com.takegai.fastcode.FlavorConfig.hasShellModes();
        showIf(R.id.row_hub_accessibility, standard);
        showIf(R.id.div_hub_codes_access, standard);
        if (standard) {
            showIf(R.id.row_hub_screen, false);
            showIf(R.id.div_hub_codes_1, false);
        }
    }

    private void showIf(int id, boolean show) {
        android.view.View view = findViewById(id);
        if (view != null) {
            view.setVisibility(show ? android.view.View.VISIBLE : android.view.View.GONE);
        }
    }

    @Override
    public void bindPages() {
        setupOcrEngine();
        setupAiConfig();
        setupScreenMode();
        setupScreen();
        setupScreenKeepAlive();
        setupHubSwitch();
        setupHubScreenEntries();
        setupAutoCapture();
        setupAddressPage();
        setupWidgetPrefs();
        setupBackupPage();
    }

    @Override
    public void onShown() {
        updateScreenState();
        updateModeStates();
        updateOcrEngine();
        updateAutoState();
        updateRealtimeState();
        updateAddressBadge();
        syncHubShortcuts();
        renderAddresses();
        updateBackupState();
    }

    /**
     * 入口页两项快捷入口的当前值：取屏方式、定时记录短信。
     *
     * <p>这两项原本只在「读屏取码」二级页里，用户找不到，等于功能丢了。
     * 提到入口页后在这里回填真实状态，点进去仍是原来那张二级页。</p>
     */
    private void syncHubShortcuts() {
        // 短信通道现在由谁驱动：实时接管 / 轮询兜底 / 未开启。
        // 一句话让用户不用点进去就知道短信是怎么被记下来的。
        TextView record = (TextView) findViewById(R.id.tv_hub_sms_record_value);
        if (record != null) {
            record.setText(com.takegai.fastcode.screen.SmsWatchService.driveLabel(host));
        }
    }

    @Override
    public boolean onPageEnter(int page) {
        if (page == SettingsPanel.PAGE_ADDRESS) {
            renderAddresses();
            return true;
        }
        return false;
    }

    @Override
    public void onPageShown(int page) {
        if (page == SettingsPanel.PAGE_SCREEN) {
            updateModeStates();
            updateScreenState();
            updateOcrEngine();
            updateAutoState();
        } else if (page == SettingsPanel.PAGE_HUB) {
            // 入口那行的「读屏取码 [已开启]」也要跟着真实状态走
            updateScreenState();
            updateAddressBadge();
            syncHubShortcuts();
            // 回补范围滑杆：首次打开设置时也必须跑一遍。
            // 以前这里漏了它——只有 onShown()（从系统设置返回时才触发）会调，
            // 结果首次进设置「回补范围」右边的天数一直是空的，滑杆的
            // OnSeekBarChangeListener 也没绑上：拖得动圆点，但不写偏好、
            // 首页「读取短信 · 回补 N 天」永远停在旧数字，看着就是「调不了」。
        } else if (page == SettingsPanel.PAGE_SMS) {
            // 从别处改过偏好、或调试广播直接跳进来时，控件要对得上真实值，
            // 不能停在建页那一刻。
            syncSmsControls();
        } else if (page == SettingsPanel.PAGE_BACKUP) {
            updateBackupState();
        }
    }

    @Override
    public void applyPageSkin() {
        skinSmsPage();
        skinAddButton();
        skinWidgetSeek();
        // AI 识别的分段器和配置徽章也要按当前明暗重算
        View ocrSeg = findViewById(R.id.seg_ocr_engine);
        if (ocrSeg instanceof com.takegai.fastcode.widget.LiquidSegmented) {
            ((com.takegai.fastcode.widget.LiquidSegmented) ocrSeg).refreshColors();
        }
        skinSmsBadge((TextView) findViewById(R.id.ai_config_state));
        // 小组件页的胶囊 / 预览卡颜色都按深浅色现算，换肤后要重算一遍
        refreshWidgetControls();
        skinBackupButtons();
        // 状态徽章的颜色按「选没选中」变，换肤后要重算一遍
        updateModeStates();
    }

    @Override
    public void refreshAddressPage() {
        renderAddresses();
    }

    @Override
    public void openAddressEditor() {
        com.takegai.fastcode.code.AddressDialogs.editor(host, null, null, null);
    }

    // ────────────────────────────── 从设置页搬过来的实现 ──────────────────────────────

    /**
     * 识别方式：离线（本机 PP-OCR）/ AI（用户自己的 OpenAI 兼容视觉接口）。
     *
     * <p>默认离线。切到 AI 但三项配置没填时只提示，不拦着——用户可以先去填配置，
     * 回来不用再切一次；真正识别时 {@code AiOcr.isReady} 会判不通过，自动走离线。</p>
     */
    private void setupOcrEngine() {
        final com.takegai.fastcode.widget.LiquidSegmented seg =
                (com.takegai.fastcode.widget.LiquidSegmented) findViewById(R.id.seg_ocr_engine);
        if (seg == null) {
            return;
        }
        updateOcrEngine();
        seg.setOnSegmentSelected(new com.takegai.fastcode.widget.LiquidSegmented
                .OnSegmentSelected() {
            @Override
            public void onSegmentSelected(int index) {
                int engine = index == 1 ? ThemeManager.OCR_AI : ThemeManager.OCR_OFFLINE;
                if (ThemeManager.getOcrEngine(host) == engine) {
                    return;
                }
                ThemeManager.setOcrEngine(host, engine);
                updateOcrEngine();
                updateScreenState();
                if (engine == ThemeManager.OCR_AI
                        && !com.takegai.fastcode.code.AiOcr.configured(host)) {
                    UiToast.showLong(host, R.string.ai_need_config);
                } else {
                    UiToast.show(host, engine == ThemeManager.OCR_AI
                            ? R.string.ai_engine_on : R.string.ai_engine_off);
                }
            }
        });
    }

    private void setupAiConfig() {
        View row = findViewById(R.id.row_ai_config);
        if (row != null) {
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    editAiConfig();
                }
            });
        }
        updateOcrEngine();
    }

    /** 分段器与右侧状态：未配置 / 当前模型名 */
    private void updateOcrEngine() {
        com.takegai.fastcode.widget.LiquidSegmented seg =
                (com.takegai.fastcode.widget.LiquidSegmented) findViewById(R.id.seg_ocr_engine);
        if (seg != null) {
            seg.setSelectedIndex(ThemeManager.getOcrEngine(host), seg.isLaidOut());
        }
        TextView state = (TextView) findViewById(R.id.ai_config_state);
        if (state == null) {
            return;
        }
        if (!com.takegai.fastcode.code.AiOcr.configured(host)) {
            state.setText(R.string.ai_config_unset);
        } else {
            state.setText(ThemeManager.getAiModel(host));
        }
    }

    /**
     * AI 接口编辑框：地址 / Key / 模型。
     *
     * <p>用和预设地址同一个弹窗规范（DialogSkin + showCard），深浅色、玻璃背景
     * 和输入框都跟其它弹窗一致。</p>
     */
    private void editAiConfig() {
        View content = android.view.LayoutInflater.from(host)
                .inflate(R.layout.dialog_ai, null);
        DialogSkin.apply(host, content);
        final android.widget.EditText base =
                (android.widget.EditText) content.findViewById(R.id.ai_base_input);
        final android.widget.EditText key =
                (android.widget.EditText) content.findViewById(R.id.ai_key_input);
        final android.widget.EditText model =
                (android.widget.EditText) content.findViewById(R.id.ai_model_input);
        base.setText(ThemeManager.getAiBase(host));
        key.setText(ThemeManager.getAiKey(host));
        model.setText(ThemeManager.getAiModel(host));
        if (base.getText().length() > 0) {
            base.setSelection(base.getText().length());
        }

        final android.app.AlertDialog dialog = new android.app.AlertDialog.Builder(host)
                .setView(content)
                .create();
        final TextView test = (TextView) content.findViewById(R.id.dlg_test);
        final TextView state = (TextView) content.findViewById(R.id.ai_test_state);
        test.setTextColor(com.takegai.fastcode.M3.color(host,
                com.takegai.fastcode.M3.PRIMARY));
        state.setTextColor(com.takegai.fastcode.M3.color(host,
                com.takegai.fastcode.M3.ON_SURFACE_VARIANT));
        final boolean[] testing = {false};

        test.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (testing[0]) {
                    return;
                }
                final String b = base.getText().toString().trim();
                final String k = key.getText().toString().trim();
                final String m = model.getText().toString().trim();
                if (b.length() == 0 || k.length() == 0 || m.length() == 0) {
                    UiToast.show(host, R.string.ai_incomplete);
                    return;
                }
                if (!b.startsWith("http://") && !b.startsWith("https://")) {
                    UiToast.show(host, R.string.ai_base_invalid);
                    return;
                }
                testing[0] = true;
                test.setEnabled(false);
                state.setTextColor(com.takegai.fastcode.M3.color(host,
                        com.takegai.fastcode.M3.ON_SURFACE_VARIANT));
                state.setText(R.string.ai_testing);
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        try {
                            com.takegai.fastcode.code.AiOcr.test(host, b, k, m);
                            host.runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    testing[0] = false;
                                    test.setEnabled(true);
                                    if (host.isFinishing()) {
                                        return;
                                    }
                                    state.setTextColor(com.takegai.fastcode.M3.color(host,
                                            com.takegai.fastcode.M3.PRIMARY));
                                    state.setText(R.string.ai_test_ok);
                                }
                            });
                        } catch (final Throwable t) {
                            final String why = com.takegai.fastcode.code.AiOcr.describe(t);
                            host.runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    testing[0] = false;
                                    test.setEnabled(true);
                                    if (host.isFinishing()) {
                                        return;
                                    }
                                    state.setTextColor(com.takegai.fastcode.M3.color(host,
                                            com.takegai.fastcode.M3.ERROR));
                                    state.setText(host.getString(
                                            R.string.ai_test_fail, why));
                                }
                            });
                        }
                    }
                }, "fastcode-ai-test").start();
            }
        });

        TextView save = (TextView) content.findViewById(R.id.dlg_save);
        save.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String b = base.getText().toString().trim();
                String k = key.getText().toString().trim();
                String m = model.getText().toString().trim();
                // 三项都清空 = 删除配置，方便把 Key 从本机抹掉
                if (b.length() == 0 && k.length() == 0 && m.length() == 0) {
                    ThemeManager.setAiBase(host, "");
                    ThemeManager.setAiKey(host, "");
                    ThemeManager.setAiModel(host, "");
                    dialog.dismiss();
                    updateOcrEngine();
                    updateScreenState();
                    UiToast.show(host, R.string.ai_cleared);
                    return;
                }
                if (b.length() == 0 || k.length() == 0 || m.length() == 0) {
                    UiToast.show(host, R.string.ai_incomplete);
                    return;
                }
                if (!b.startsWith("http://") && !b.startsWith("https://")) {
                    UiToast.show(host, R.string.ai_base_invalid);
                    return;
                }
                ThemeManager.setAiBase(host, b);
                ThemeManager.setAiKey(host, k);
                ThemeManager.setAiModel(host, m);
                dialog.dismiss();
                updateOcrEngine();
                updateScreenState();
                UiToast.show(host, R.string.ai_saved);
            }
        });
        content.findViewById(R.id.dlg_cancel).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
            }
        });
        Dialogs.showCard(host, dialog, true);
    }

    /**
     * 取屏方式：无障碍 / Shizuku / Root，点一行切一行。
     *
     * <p>三种是「优先用哪个」，不是「只允许哪个」——切到 Shizuku 但那边不可用时，
     * 识别会自动回落到无障碍，并在提示里说清楚，不会静默变成「点了没反应」。</p>
     *
     * <p>Shizuku 那行没授权时，点它是去要授权（Shizuku 自己弹框），
     * 而不是切过去——先切过去的话用户看到的按钮点了没反应，更难理解。</p>
     */
    private void setupScreenMode() {
        for (int i = 0; i < MODE_ROWS.length; i++) {
            final int mode = MODE_IDS[i];
            View row = findViewById(MODE_ROWS[i]);
            if (row == null) {
                continue;
            }
            // 标准版只有无障碍；专业版：无障碍 + Shizuku + Root。
            // 不用的行连绑定都不做，点了也不可能有反应。
            boolean shell = com.takegai.fastcode.FlavorConfig.hasShellModes();
            boolean show = mode == ThemeManager.MODE_ACCESSIBILITY || shell;
            if (!show) {
                row.setVisibility(View.GONE);
                continue;
            }
            row.setVisibility(View.VISIBLE);
            row.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    chooseMode(mode);
                }
            });
        }
        updateModeStates();
    }

    private void chooseMode(int mode) {
        // 「三者可随意切换」：选哪个就切到哪个，哪怕它现在还不可用。
        // 以前这里是「不可用就拦住、什么都不做」，结果用户点了 Shizuku 那行，
        // 界面一点反应都没有，还得自己去猜是没装、没开还是没授权。
        // 现在一律切过去，再把「还差哪一步」说清楚：Shizuku 直接弹它的授权框，
        // Root 说清 su 没找到，无障碍说清要去系统的「已下载的应用」里开。
        boolean usable = com.takegai.fastcode.screen.CaptureMode.usable(host, mode);
        ThemeManager.setScreenMode(host, mode);

        if (mode == ThemeManager.MODE_SHIZUKU && !usable) {
            // 没装 Shizuku 也照样切过去：装上、开起来之后不用再回来点一次。
            if (com.takegai.fastcode.screen.ShizukuShell.available()) {
                com.takegai.fastcode.screen.ShizukuShell.request();
                UiToast.showLong(host, R.string.mode_shizuku_denied);
            } else {
                UiToast.showLong(host, hintFor(mode));
            }
        } else if (!usable) {
            UiToast.showLong(host, hintFor(mode));
            // 选无障碍但还没授权：直接把用户送到授权页，省得自己翻三层设置
            if (mode == ThemeManager.MODE_ACCESSIBILITY) {
                com.takegai.fastcode.screen.CaptureMode.openAccessibilityPage(host);
            }
        } else {
            UiToast.show(host, getString(R.string.mode_switched,
                    com.takegai.fastcode.screen.CaptureMode.label(host, mode)));
        }

        // 切了模式就把开关打开：不给开的话，用户授权完回到桌面，
        // 屏幕上还是什么都没有，还得再回首页点一次「读屏取码」才出按钮。
        if (!com.takegai.fastcode.screen.ScreenHarvest.isOn(host)) {
            com.takegai.fastcode.screen.ScreenHarvest.setOn(host, true);
        }
        com.takegai.fastcode.screen.HarvestService.refresh(host);
        updateModeStates();
        updateScreenState();
        updateAutoState();
    }

    private int hintFor(int mode) {
        if (mode == ThemeManager.MODE_SHIZUKU) {
            return com.takegai.fastcode.screen.ShizukuShell.available()
                    ? R.string.mode_shizuku_denied : R.string.mode_shizuku_missing;
        }
        if (mode == ThemeManager.MODE_ROOT) {
            return R.string.mode_root_missing;
        }
        return R.string.mode_fallback_need;
    }

    /**
     * 三行右边各自写「可用 / 不可用」，选中的那行字换成「已选用」。
     *
     * <p>选中行同时把 View 设成 selected：布局里的 {@code bg_mode_row} 是个 selector，
     * 靠 selected 状态给整行铺一层浅蓝底，用户一眼能看出当前用的是哪条路，
     * 不用去读右边那几个字。</p>
     */
    private void updateModeStates() {
        int current = ThemeManager.getScreenMode(host);
        for (int i = 0; i < MODE_ROWS.length; i++) {
            TextView state = (TextView) findViewById(MODE_STATES[i]);
            View row = findViewById(MODE_ROWS[i]);
            boolean usable = com.takegai.fastcode.screen.CaptureMode.usable(host, MODE_IDS[i]);
            boolean selected = current == MODE_IDS[i];
            if (row != null) {
                row.setSelected(selected);
                // bg_mode_row / bg_mode_icon 是写死的浅色资源，深色下会变成
                // 「浅底白字」。选中态和行首圆牌都按当前主题现算。
                row.setBackground(selected
                        ? M3.round(host, M3.PRIMARY_CONTAINER, 16f) : null);
                if (row instanceof ViewGroup && ((ViewGroup) row).getChildCount() > 0) {
                    View icon = ((ViewGroup) row).getChildAt(0);
                    if (icon instanceof TextView) {
                        icon.setBackground(M3.round(host, M3.PRIMARY_CONTAINER, 15f));
                        ((TextView) icon).setTextColor(M3.color(host, M3.ON_PRIMARY_CONTAINER));
                    }
                }
            }
            if (state == null) {
                continue;
            }
            if (selected) {
                if (usable) {
                    state.setText(R.string.mode_selected);
                } else if (MODE_IDS[i] == ThemeManager.MODE_ACCESSIBILITY) {
                    // 无障碍是「还没授权」，不是这条路不存在
                    state.setText(R.string.mode_selected_pending);
                } else {
                    state.setText(R.string.mode_selected_bad);
                }
            } else if (MODE_IDS[i] == ThemeManager.MODE_ACCESSIBILITY) {
                // 未选中的无障碍随时可以点开授权，不写「不可用」
                state.setText(usable ? R.string.mode_ready : R.string.mode_not_on);
            } else {
                state.setText(usable ? R.string.mode_ready : R.string.mode_not_ready);
            }
            // 选中态是 primary 实心，字反白；未选中是 primary-container，字用深色
            state.setBackground(M3.badge(host, selected));
            state.setTextColor(M3.color(host,
                    selected ? M3.ON_PRIMARY : M3.ON_PRIMARY_CONTAINER));
        }
    }

    /**
     * 读屏取码开关。
     *
     * <p>点一下就是「我想要这个功能」：先开开关，再没授权就跳系统无障碍页；
     * 已经授权了就直接开/关，屏幕上那个「读这一屏」小按钮跟着出现或消失。</p>
     */
    private void setupScreen() {
        View row = findViewById(R.id.row_screen);
        if (row == null) {
            return;
        }
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleScreen(!com.takegai.fastcode.screen.ScreenHarvest.isOn(host));
            }
        });
        // 长按：申请电池白名单。MIUI 速冻会把进程冻掉、授权跟着回落，
        // 「每次都要重新授权」多半就是它在捣乱，而这步在设置里藏得很深
        row.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                try {
                    android.os.PowerManager pm = (android.os.PowerManager)
                            host.getSystemService(android.content.Context.POWER_SERVICE);
                    if (pm != null && pm.isIgnoringBatteryOptimizations(host.getPackageName())) {
                        UiToast.show(host, R.string.screen_normal_hint);
                        return true;
                    }
                    Intent intent = new Intent(
                            android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                    intent.setData(android.net.Uri.parse("package:" + host.getPackageName()));
                    host.startActivity(intent);
                } catch (Throwable t) {
                    try {
                        host.startActivity(new Intent(android.provider.Settings
                                .ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                    } catch (Throwable ignored) {
                        UiToast.showLong(host, R.string.screen_battery_manual);
                    }
                }
                return true;
            }
        });
        updateScreenState();
    }

    /**
     * 入口页那枚 M3 Switch：点它直接切读屏，点整行其余部分进二级页选取屏方式。
     *
     * <p>Switch 自己是 clickable 的，触摸事件被它消费后不会冒泡到父行的
     * OnClickListener，两个动作互不打架。它和二级页 {@code row_screen} 共用
     * {@link #toggleScreen(boolean)}，授权提示、服务刷新、状态回写只留一份。</p>
     */
    private void setupHubSwitch() {
        final com.takegai.fastcode.widget.M3Switch sw =
                (com.takegai.fastcode.widget.M3Switch) findViewById(R.id.hub_screen_switch);
        if (sw == null) {
            return;
        }
        sw.setChecked(com.takegai.fastcode.screen.ScreenHarvest.isOn(host));
        sw.setOnCheckedChangeListener(
                new com.takegai.fastcode.widget.M3Switch.OnCheckedChangeListener() {
                    @Override
                    public void onCheckedChanged(
                            com.takegai.fastcode.widget.M3Switch view, boolean checked) {
                        toggleScreen(checked);
                    }
                });
        updateScreenState();
    }

    /** 入口开关与二级页开关共用的切换逻辑 */
    private void toggleScreen(boolean wantOn) {
        // 判断全部收进 CaptureMode.toggle：它知道当前选的是哪条路。
        // 这里以前只看「无障碍服务连上没有」，选了 Root 的用户点一下照样被送去
        // 系统无障碍页——明明 su 通着，等于这条路白做了。
        int result = com.takegai.fastcode.screen.CaptureMode.toggle(host, wantOn);
        switch (result) {
            case com.takegai.fastcode.screen.CaptureMode.RESULT_ON: {
                int mode = ThemeManager.getScreenMode(host);
                UiToast.show(host, mode == ThemeManager.MODE_ACCESSIBILITY
                                ? host.getString(R.string.screen_on_hint)
                                : host.getString(R.string.mode_on_hint,
                                        com.takegai.fastcode.screen.CaptureMode.label(host, mode)));
                if (mode == ThemeManager.MODE_ACCESSIBILITY) {
                    // 读屏靠系统无障碍：把常驻通知的权限要一次，再把掉线自检排上
                    ensureNotifyPermission();
                    com.takegai.fastcode.screen.ScreenKeepAlive.scheduleCheck(host);
                }
                break;
            }
            case com.takegai.fastcode.screen.CaptureMode.RESULT_OFF:
                // 用户主动关掉读屏：停止自检，并把之前的掉线提醒清掉，不再打扰
                com.takegai.fastcode.screen.ScreenKeepAlive.cancelCheck(host);
                UiToast.show(host, R.string.screen_off_hint);
                break;
            case com.takegai.fastcode.screen.CaptureMode.RESULT_NEED_SHELL:
                // 选的是 Shizuku / Root 但那边还差一步：说清差什么，不跳无障碍
                UiToast.showLong(host, hintFor(ThemeManager.getScreenMode(host)));
                break;
            default:
                // 真的只有无障碍这一条路：这一次点击一律当作「想开」，送到授权页
                UiToast.showLong(host, R.string.screen_need_service);
                com.takegai.fastcode.screen.CaptureMode.openAccessibilityPage(host);
                break;
        }
        syncHubSwitch();
        updateScreenState();
        updateAutoState();
        // 模式可能被自动改道（无障碍没开但机器有 root）：二级页那三行和入口页那行都要跟着改
        updateModeStates();
        syncHubShortcuts();
    }

    /** 把真实状态写回入口开关（setChecked 不带动画和回调） */
    private void syncHubSwitch() {
        com.takegai.fastcode.widget.M3Switch sw =
                (com.takegai.fastcode.widget.M3Switch) findViewById(R.id.hub_screen_switch);
        if (sw != null) {
            sw.setChecked(com.takegai.fastcode.screen.ScreenHarvest.isOn(host));
        }
    }

    /**
     * 标准版首页的无障碍独立入口。
     *
     * <p>和专业版那行「读屏取码」不同：这里没有二级页里的方式选择，只有一枚开关，
     * 开就自动成为当前方式；关掉就停掉读屏。</p>
     */
    private void setupHubScreenEntries() {
        if (com.takegai.fastcode.FlavorConfig.hasShellModes()) {
            return;
        }
        final com.takegai.fastcode.widget.M3Switch accessibility =
                (com.takegai.fastcode.widget.M3Switch) findViewById(R.id.hub_accessibility_switch);
        if (accessibility != null) {
            accessibility.setOnCheckedChangeListener(
                    new com.takegai.fastcode.widget.M3Switch.OnCheckedChangeListener() {
                        @Override
                        public void onCheckedChanged(
                                com.takegai.fastcode.widget.M3Switch view, boolean checked) {
                            onHubModeToggle(ThemeManager.MODE_ACCESSIBILITY, checked);
                        }
                    });
        }
        android.view.View accessibilityRow = findViewById(R.id.row_hub_accessibility);
        if (accessibilityRow != null) {
            accessibilityRow.setOnClickListener(new android.view.View.OnClickListener() {
                @Override
                public void onClick(android.view.View v) {
                    // 整行点进去看取屏方式和「服务保活」，开关仍然单独负责开/关；
                    // 之前整行是切换开关，标准版根本走不到保活那几行。
                    panel.showPage(SettingsPanel.PAGE_SCREEN);
                }
            });
        }
        updateHubModeStates();
    }

    private void onHubModeToggle(int mode, boolean wantOn) {
        if (!wantOn) {
            if (ThemeManager.getScreenMode(host) == mode) {
                turnOffScreen();
            } else {
                updateHubModeStates();
            }
            return;
        }
        if (ThemeManager.getScreenMode(host) != mode) {
            ThemeManager.setScreenMode(host, mode);
        }
        if (!com.takegai.fastcode.screen.ScreenHarvest.isServiceOn(host)) {
            // 无障碍还差系统授权：开关先开着，人直接送到系统页
            com.takegai.fastcode.screen.ScreenHarvest.setOn(host, true);
            com.takegai.fastcode.screen.HarvestService.refresh(host);
            // 和专业版同一条保活链：通知权限要一次，掉线自检排上
            ensureNotifyPermission();
            com.takegai.fastcode.screen.ScreenKeepAlive.scheduleCheck(host);
            updateScreenState();
            updateHubModeStates();
            UiToast.showLong(host, R.string.screen_need_service);
            com.takegai.fastcode.screen.CaptureMode.openAccessibilityPage(host);
            return;
        }
        toggleScreen(true);
        updateHubModeStates();
    }

    /** 独立开关关掉：直接落状态，不复用 toggle 的「开关没跑起来就重试」语义 */
    private void turnOffScreen() {
        com.takegai.fastcode.screen.ScreenHarvest.setOn(host, false);
        com.takegai.fastcode.screen.HarvestService.refresh(host);
        // 和专业版一致：主动关掉就读屏自检一起停，别再提醒
        com.takegai.fastcode.screen.ScreenKeepAlive.cancelCheck(host);
        UiToast.show(host, R.string.screen_off_hint);
        updateScreenState();
        updateHubModeStates();
        updateAutoState();
    }

    /** 无障碍入口的副标题与开关：未启用时写「未启用」，不和「已关闭」混在一起 */
    private void updateHubModeStates() {
        if (com.takegai.fastcode.FlavorConfig.hasShellModes()) {
            return;
        }
        int mode = ThemeManager.getScreenMode(host);
        boolean on = com.takegai.fastcode.screen.ScreenHarvest.isOn(host);
        boolean accessibility = mode == ThemeManager.MODE_ACCESSIBILITY;
        setHubModeState(R.id.hub_accessibility_state, accessibility, on,
                com.takegai.fastcode.screen.CaptureMode.usable(host,
                        ThemeManager.MODE_ACCESSIBILITY), R.string.hub_accessibility_desc_short);
        setSwitch(R.id.hub_accessibility_switch, on && accessibility);
    }

    private void setHubModeState(int id, boolean selected, boolean screenOn,
                                 boolean ready, int desc) {
        android.widget.TextView state = (android.widget.TextView) findViewById(id);
        if (state == null) {
            return;
        }
        String tail;
        if (!selected) {
            tail = getString(R.string.hub_mode_inactive);
        } else if (!screenOn) {
            tail = getString(R.string.screen_state_off);
        } else if (ready) {
            tail = getString(R.string.screen_state_on);
        } else {
            tail = getString(R.string.screen_state_pending);
        }
        state.setText(getString(desc) + " · " + tail);
    }

    private void setSwitch(int id, boolean checked) {
        com.takegai.fastcode.widget.M3Switch sw =
                (com.takegai.fastcode.widget.M3Switch) findViewById(id);
        if (sw != null) {
            sw.setChecked(checked);
        }
    }


    /**
     * 「回补三天短信」：点一下，借 Shizuku / Root 的 shell 身份把最近三天的短信
     * 认一遍存下，然后就结束。不常驻、不轮询、不读通知——所以没有常驻开关，
     * 这一行只是个「干活」的按钮。
     */
    private void setupAutoCapture() {
        View row = findViewById(R.id.row_auto_capture);
        if (row == null) {
            return;
        }
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final int mode = ThemeManager.getScreenMode(host);
                boolean shell = mode == ThemeManager.MODE_SHIZUKU || mode == ThemeManager.MODE_ROOT;
                if (!shell) {
                    UiToast.showLong(host, R.string.auto_need_shell_hint);
                    return;
                }
                UiToast.show(host, R.string.auto_start_hint);
                // 借不到 shell（比如 Shizuku 没授权 / su 不在）时 AutoCapture 会给空结果，
                // 小提示里会如实说「没读到」，不用在这里再判一次。
                com.takegai.fastcode.screen.AutoCapture.runOnceAsync(host);
            }
        });
        TextView state = (TextView) findViewById(R.id.auto_state);
        if (state != null) {
            state.setText(R.string.auto_state_off);
        }
        setupSmsAuto();
        setupSmsDays();
        setupSmsInterval();
        setupSmsRealtime();
        setupKeepAlive();
    }

    /**
     * 实时接收：短信一到就入库，不轮询。
     *
     * <p>短信权限借 root / Shizuku 自己开，不弹系统授权框；两条 shell 都借不到时
     * 保持「待授权」，由定时轮询兜住，不会因为开了这个开关反而什么都不抓。</p>
     */
    private void setupSmsRealtime() {
        View row = findViewById(R.id.row_sms_realtime);
        updateRealtimeState();
        if (row == null) {
            return;
        }
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean on = !ThemeManager.isSmsRealtime(host);
                ThemeManager.setSmsRealtime(host, on);
                if (!on) {
                    updateRealtimeState();
                    com.takegai.fastcode.screen.SmsWatchService.sync(host);
                    UiToast.show(host, R.string.sms_realtime_back_to_poll);
                    return;
                }
                TextView state = (TextView) findViewById(R.id.sms_realtime_state);
                if (state != null) {
                    state.setText(R.string.sms_realtime_working);
                }
                // RECEIVE_SMS 是 dangerous 权限：以前只靠 root/Shizuku 的 pm grant，
                // 没有 shell 的机器上开关等于白开。现在先走系统授权框。
                if (!com.takegai.fastcode.screen.SmsReceiver.hasPermission(host)) {
                    com.takegai.fastcode.screen.SmsReceiver.resetGrantTried();
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                        host.requestPermissions(
                                new String[]{android.Manifest.permission.RECEIVE_SMS}, REQ_SMS);
                    }
                }
                com.takegai.fastcode.screen.SmsReceiver.ensurePermissionAsync(host,
                        new Runnable() {
                            @Override
                            public void run() {
                                updateRealtimeState();
                                com.takegai.fastcode.screen.SmsWatchService.sync(host);
                                UiToast.show(host, com.takegai.fastcode.screen.SmsReceiver.hasPermission(host)
                                                ? R.string.sms_realtime_on_toast
                                                : R.string.sms_realtime_no_perm);
                            }
                        });
            }
        });
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        if (requestCode != REQ_SMS) {
            return;
        }
        // 用户点了「允许」：实时通道立刻接管；拒绝则保留轮询兜底
        com.takegai.fastcode.screen.SmsReceiver.resetGrantTried();
        com.takegai.fastcode.screen.SmsReceiver.ensurePermissionAsync(host, null);
        com.takegai.fastcode.screen.SmsWatchService.sync(host);
        updateRealtimeState();
        boolean ok = com.takegai.fastcode.screen.SmsReceiver.hasPermission(host);
        UiToast.show(host, ok ? R.string.sms_realtime_on_toast
                : R.string.sms_realtime_perm_result);
    }

    private void updateRealtimeState() {
        TextView state = (TextView) findViewById(R.id.sms_realtime_state);
        if (state != null) {
            if (!ThemeManager.isSmsRealtime(host)) {
                state.setText(R.string.sms_realtime_off);
            } else if (com.takegai.fastcode.screen.SmsReceiver.hasPermission(host)) {
                state.setText(R.string.sms_realtime_on);
            } else {
                state.setText(R.string.sms_realtime_need);
            }
        }
        // 联动「自动记录短信」的徽章：实时接管时轮询其实没在跑，别显示成已开启
        updateAutoState();
    }

    /** 后台保活：跳到系统省电 / 自启动页，不替用户改设置，只负责带路 */
    private void setupKeepAlive() {
        View row = findViewById(R.id.row_keep_alive);
        if (row == null) {
            return;
        }
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!openBatteryPage()) {
                    UiToast.showLong(host, R.string.screen_battery_manual);
                }
            }
        });
    }

    /** 优先跳 MIUI / HyperOS 的自启动管理，其次系统电池优化列表，最后退到应用详情页 */
    private boolean openBatteryPage() {
        try {
            Intent mi = new Intent();
            mi.setComponent(new android.content.ComponentName("com.miui.securitycenter",
                    "com.miui.permcenter.autostart.AutoStartManagementActivity"));
            if (mi.resolveActivity(host.getPackageManager()) != null) {
                host.startActivity(mi);
                return true;
            }
        } catch (Throwable ignored) {
        }
        try {
            host.startActivity(new Intent(
                    android.provider.Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            return true;
        } catch (Throwable ignored) {
        }
        try {
            host.startActivity(new Intent(
                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.parse("package:" + host.getPackageName())));
            return true;
        } catch (Throwable ignored) {
        }
        return false;
    }

    /** 自动记录短信：没有短信权限时的兜底通道，定时查收件箱 */
    private void setupSmsAuto() {
        View row = findViewById(R.id.row_sms_auto);
        updateAutoState();
        if (row == null) {
            return;
        }
        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean on = !ThemeManager.isSmsAuto(host);
                ThemeManager.setSmsAuto(host, on);
                updateAutoState();
                if (on) {
                    // 常驻通知要靠这条权限才画得出来，没有它服务照样跑但用户看不见
                    ensureNotifyPermission();
                }
                com.takegai.fastcode.screen.SmsWatchService.sync(host);
                UiToast.show(host, on ? R.string.sms_watch_on_toast : R.string.sms_watch_off_toast);
            }
        });
    }

    /**
     * Android 13+ 的通知权限。
     *
     * <p>以前只在 manifest 里声明了前台服务，没要 POST_NOTIFICATIONS：系统把服务的
     * 常驻通知静默拦掉，服务其实在跑，用户却以为没开。开关打开时顺手要一次，
     * 拒绝了也不影响监听，只是看不到那条常驻提示。</p>
     */
    private void ensureNotifyPermission() {
        if (android.os.Build.VERSION.SDK_INT < 33) {
            return;
        }
        try {
            if (host.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                    == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                return;
            }
            host.requestPermissions(
                    new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIFY);
        } catch (Throwable ignored) {
            // 个别 ROM 会在这抛，权限没给就算了，不影响服务本身
        }
    }

    /** 「当前：实时接管 / 轮询 · 30 秒 / 未开启」，一行说清现在谁在干活 */
    private void updateSmsNow() {
        TextView now = (TextView) findViewById(R.id.tv_sms_now);
        if (now != null) {
            now.setText(host.getString(R.string.sms_now_fmt,
                    com.takegai.fastcode.screen.SmsWatchService.driveLabel(host)));
        }
    }

    /** 回补结束 / 页面重新可见时把徽章复位 */
    private void updateAutoState() {
        // 实时/轮询/未开变了，入口页那行「短信取码 [实时接管]」也要跟着换字
        syncHubShortcuts();
        updateSmsNow();
        TextView state = (TextView) findViewById(R.id.sms_auto_state);
        if (state == null) {
            return;
        }
        // 实时通道在跑的时候，轮询服务其实是停的：徽章要如实写「实时接管」
        boolean driven = ThemeManager.isSmsRealtime(host)
                && com.takegai.fastcode.screen.SmsReceiver.hasPermission(host);
        if (driven) {
            state.setText(R.string.sms_auto_realtime);
        } else {
            state.setText(ThemeManager.isSmsAuto(host)
                    ? R.string.sms_auto_on : R.string.sms_auto_off);
        }
        // 首页右上角的短信徽标（实时 / 轮询 / 未开）同步刷新：
        // 设置层盖在首页上，关闭时不会触发 Activity 的 onResume
        host.feature.refreshButtons();
    }

    /** 回补范围：1~7 天一根滑杆，右侧实时显示「最近 N 天」 */
    private void setupSmsDays() {
        final com.takegai.fastcode.widget.MochiSlider seek =
                (com.takegai.fastcode.widget.MochiSlider) findViewById(R.id.sms_days_seek);
        if (seek == null) {
            return;
        }
        seek.setMax(6);
        // 1~7 天正好 7 个刻度点：MochiSlider 的 steps 是「两端之间的段数」，
        // 传 5 → 单位步长 1、画面 7 个点，拖动每跨一天给一次轻震。
        seek.setSteps(5);
        seek.setProgress(ThemeManager.getSmsDays(host) - 1);
        seek.setOnSliderChangeListener(new com.takegai.fastcode.widget.MochiSlider
                .OnSliderChangeListener() {
            @Override
            public void onProgressChanged(com.takegai.fastcode.widget.MochiSlider s,
                                          int progress, boolean fromUser) {
                int days = clampSmsDays(progress + 1);
                TextView value = (TextView) findViewById(R.id.tv_sms_days_value);
                if (value != null) {
                    value.setText(host.getString(R.string.sms_days_value, days));
                }
                if (fromUser && ThemeManager.getSmsDays(host) != days) {
                    ThemeManager.setSmsDays(host, days);
                    // 首页全宽按钮写着「读取短信 · 回补 N 天」，立刻同步
                    host.feature.refreshButtons();
                }
            }

            @Override
            public void onStartTrackingTouch(com.takegai.fastcode.widget.MochiSlider s) {
            }

            @Override
            public void onStopTrackingTouch(com.takegai.fastcode.widget.MochiSlider s) {
                int days = clampSmsDays(s.getProgress() + 1);
                if (ThemeManager.getSmsDays(host) != days) {
                    ThemeManager.setSmsDays(host, days);
                    host.feature.refreshButtons();
                }
            }
        });
    }

    private static int clampSmsDays(int days) {
        return Math.max(1, Math.min(7, days));
    }

    /** 检测间隔：五段液态分段器，标签统一按「秒 / 分钟」生成 */
    private void setupSmsInterval() {
        com.takegai.fastcode.widget.LiquidSegmented seg =
                (com.takegai.fastcode.widget.LiquidSegmented) findViewById(R.id.seg_sms_interval);
        if (seg == null) {
            return;
        }
        final int[] options = ThemeManager.smsIntervals();
        for (int i = 0; i < options.length && i < seg.getChildCount(); i++) {
            if (seg.getChildAt(i) instanceof TextView) {
                ((TextView) seg.getChildAt(i))
                        .setText(ThemeManager.intervalLabel(host, options[i]));
            }
        }
        seg.setSelectedIndex(intervalIndex(options, ThemeManager.getSmsIntervalSec(host)), false);
        seg.setOnSegmentSelected(new com.takegai.fastcode.widget.LiquidSegmented
                .OnSegmentSelected() {
            @Override
            public void onSegmentSelected(int index) {
                int seconds = options[Math.max(0, Math.min(options.length - 1, index))];
                ThemeManager.setSmsIntervalSec(host, seconds);
                TextView value = (TextView) findViewById(R.id.tv_sms_interval_value);
                if (value != null) {
                    value.setText(ThemeManager.intervalLabel(host, seconds));
                }
                // 正在跑的服务立刻按新间隔重排；入口页那行「轮询 · N 秒」跟着换字
                com.takegai.fastcode.screen.SmsWatchService.onIntervalChanged(host);
                updateAutoState();
            }
        });
    }

    private static int intervalIndex(int[] options, int seconds) {
        for (int i = 0; i < options.length; i++) {
            if (options[i] == seconds) {
                return i;
            }
        }
        return 1;
    }

    /** 短信页每次展示：分段器、滑杆、两个值、徽章与「当前」全按偏好对齐 */
    private void syncSmsControls() {
        com.takegai.fastcode.widget.LiquidSegmented seg =
                (com.takegai.fastcode.widget.LiquidSegmented) findViewById(R.id.seg_sms_interval);
        if (seg != null) {
            int[] options = ThemeManager.smsIntervals();
            seg.setSelectedIndex(intervalIndex(options, ThemeManager.getSmsIntervalSec(host)), false);
        }
        com.takegai.fastcode.widget.MochiSlider seek =
                (com.takegai.fastcode.widget.MochiSlider) findViewById(R.id.sms_days_seek);
        if (seek != null) {
            seek.setProgress(ThemeManager.getSmsDays(host) - 1);
        }
        TextView days = (TextView) findViewById(R.id.tv_sms_days_value);
        if (days != null) {
            days.setText(host.getString(R.string.sms_days_value, ThemeManager.getSmsDays(host)));
        }
        TextView interval = (TextView) findViewById(R.id.tv_sms_interval_value);
        if (interval != null) {
            interval.setText(ThemeManager.intervalLabel(host, ThemeManager.getSmsIntervalSec(host)));
        }
        updateRealtimeState();
    }

    /** 短信页三张白卡、分段器、滑杆按当前明暗重取材质 */
    private void skinSmsPage() {
        int[] cards = {R.id.card_sms_channel, R.id.card_sms_polling, R.id.card_sms_keepalive};
        for (int id : cards) {
            View card = findViewById(id);
            if (card != null) {
                card.setBackground(M3.card(host, true));
            }
        }
        View seg = findViewById(R.id.seg_sms_interval);
        if (seg instanceof com.takegai.fastcode.widget.LiquidSegmented) {
            ((com.takegai.fastcode.widget.LiquidSegmented) seg).refreshColors();
        }
        View seek = findViewById(R.id.sms_days_seek);
        if (seek instanceof com.takegai.fastcode.widget.MochiSlider) {
            ((com.takegai.fastcode.widget.MochiSlider) seek).refreshColors();
        }
        // 徽章别用 XML 里那张固定的浅色底：深色模式下会变成「浅底浅字」。
        // 统一走 M3.badge 的弱态（primary-container 底 + on-primary-container 字）。
        skinSmsBadge((TextView) findViewById(R.id.sms_realtime_state));
        skinSmsBadge((TextView) findViewById(R.id.sms_auto_state));
        skinSmsBadge((TextView) findViewById(R.id.auto_state));
        skinSmsBadge((TextView) findViewById(R.id.keep_alive_state));
        skinSmsBadge((TextView) findViewById(R.id.screen_state));
    }

    private void skinSmsBadge(TextView badge) {
        if (badge == null) {
            return;
        }
        badge.setBackground(M3.badge(host, false));
        badge.setTextColor(M3.color(host, M3.ON_PRIMARY_CONTAINER));
    }

    private void setupAddressPage() {
        View add = findViewById(R.id.btn_address_add);
        if (add != null) {
            add.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    com.takegai.fastcode.code.AddressDialogs.editor(host,
                            null, null, new Runnable() {
                                @Override
                                public void run() {
                                    renderAddresses();
                                }
                            });
                }
            });
        }
        skinAddButton();
        renderAddresses();
    }

    /** 「+ 添加取件点」：白底 + 一圈淡描边，跟着深浅色走（XML 里的背景不区分主题，这里覆盖） */
    private void skinAddButton() {
        View add = findViewById(R.id.btn_address_add);
        if (!(add instanceof TextView)) {
            return;
        }
        add.setBackground(M3.outlinedButton(host));
        ((TextView) add).setTextColor(M3.color(host, M3.PRIMARY));
    }

    // ────────────────────────────── 数据与备份 ──────────────────────────────

    private static final int REQ_BACKUP_EXPORT = 0x61;
    private static final int REQ_BACKUP_EXPORT_ENC = 0x62;
    private static final int REQ_BACKUP_RESTORE = 0x63;
    /** 备份文件再大也不该超过这个数；超过直接按「读取失败」处理 */
    private static final long MAX_BACKUP_BYTES = 8L * 1024 * 1024;

    /** 密码输入回调：拿到的是字符数组，用完立即清零，不长期持有 */
    private interface PasswordSink {
        void onPassword(char[] password);
    }

    /** 最近一次操作的回执，显示在「当前有 N 条…」后面 */
    private String backupLastState = "";
    /** 等文件选择器回来时要写出去的 JSON（明文 / 加密共用） */
    private String backupPendingJson;
    /** 加密导出用的密码，写完后立即清零 */
    private char[] backupPendingPassword;
    /** 正在读写 / 解析，防止连点 */
    private boolean backupBusy;

    private void setupBackupPage() {
        View json = findViewById(R.id.btn_backup_export_json);
        if (json != null) {
            json.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    beginExport(false);
                }
            });
        }
        View encrypted = findViewById(R.id.btn_backup_export_encrypted);
        if (encrypted != null) {
            encrypted.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    beginExport(true);
                }
            });
        }
        View restore = findViewById(R.id.btn_backup_restore);
        if (restore != null) {
            restore.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    beginRestore();
                }
            });
        }
        View snapshot = findViewById(R.id.btn_backup_snapshot);
        if (snapshot != null) {
            snapshot.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    restoreSnapshot();
                }
            });
        }
        skinBackupButtons();
        updateBackupState();
    }

    private void skinBackupButtons() {
        int[] ids = {
                R.id.btn_backup_export_json,
                R.id.btn_backup_export_encrypted,
                R.id.btn_backup_restore,
                R.id.btn_backup_snapshot,
        };
        for (int id : ids) {
            View view = findViewById(id);
            if (!(view instanceof TextView)) {
                continue;
            }
            view.setBackground(M3.outlinedButton(host));
            ((TextView) view).setTextColor(M3.color(host, M3.PRIMARY));
        }
    }

    private void updateBackupState() {
        TextView state = (TextView) findViewById(R.id.tv_backup_state);
        if (state == null) {
            return;
        }
        int codes = com.takegai.fastcode.code.CodeStore.all(host).size();
        int addresses = com.takegai.fastcode.code.AddressBook.count(host);
        if (backupLastState.length() == 0) {
            state.setText(getString(R.string.backup_state_empty, codes, addresses));
        } else {
            state.setText(getString(R.string.backup_state_last, codes, addresses,
                    backupLastState));
        }
    }

    private void beginExport(final boolean encrypted) {
        if (backupBusy) {
            return;
        }
        if (!encrypted) {
            backupPendingJson = com.takegai.fastcode.code.BackupManager.exportJson(host);
            backupPendingPassword = null;
            launchCreateDocument(false);
            return;
        }
        askPassword(R.string.backup_password_title, true, new PasswordSink() {
            @Override
            public void onPassword(char[] password) {
                backupPendingJson = com.takegai.fastcode.code.BackupManager.exportJson(host);
                backupPendingPassword = password;
                launchCreateDocument(true);
            }
        });
    }

    private void beginRestore() {
        if (backupBusy) {
            return;
        }
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*");
        host.startActivityForResult(intent, REQ_BACKUP_RESTORE);
    }

    private void launchCreateDocument(boolean encrypted) {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType(encrypted ? "application/octet-stream"
                        : com.takegai.fastcode.code.BackupManager.MIME_JSON)
                .putExtra(Intent.EXTRA_TITLE,
                        com.takegai.fastcode.code.BackupManager.suggestedName(host,
                                encrypted, System.currentTimeMillis()));
        host.startActivityForResult(intent,
                encrypted ? REQ_BACKUP_EXPORT_ENC : REQ_BACKUP_EXPORT);
    }

    /**
     * 统一的密码输入框：标题不同，创建 / 恢复共用同一套玻璃弹窗。
     *
     * @param enforceMin 创建备份时要求至少 6 位；恢复时交给 GCM 校验，不拦长度
     */
    private void askPassword(int titleRes, final boolean enforceMin, final PasswordSink sink) {
        final EditText input = new EditText(host);
        input.setHint(R.string.backup_password_hint);
        input.setSingleLine(true);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        int pad = dp(20);
        LinearLayout box = new LinearLayout(host);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(pad, dp(8), pad, 0);
        box.addView(input, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        final AlertDialog dialog = new AlertDialog.Builder(host)
                .setTitle(titleRes)
                .setView(box)
                .setNegativeButton(R.string.backup_cancel, null)
                .setPositiveButton(R.string.backup_continue, null)
                .create();
        // 必须先挂 OnShowListener 再 show：Dialogs.show 内部会立刻 dialog.show()，
        // 之后再设置就收不到回调，确定键会直接关窗、什么都不做。
        dialog.setOnShowListener(new DialogInterface.OnShowListener() {
            @Override
            public void onShow(DialogInterface d) {
                dialog.getButton(DialogInterface.BUTTON_POSITIVE)
                        .setOnClickListener(new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                String text = input.getText() == null
                                        ? "" : input.getText().toString();
                                if (text.length() == 0) {
                                    UiToast.show(host, enforceMin
                                            ? R.string.backup_password_short
                                            : R.string.backup_password_wrong);
                                    return;
                                }
                                if (enforceMin && text.length() < 6) {
                                    UiToast.show(host, R.string.backup_password_short);
                                    return;
                                }
                                char[] password = text.toCharArray();
                                dialog.dismiss();
                                sink.onPassword(password);
                            }
                        });
            }
        });
        Dialogs.show(host, dialog);
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode != REQ_BACKUP_EXPORT && requestCode != REQ_BACKUP_EXPORT_ENC
                && requestCode != REQ_BACKUP_RESTORE) {
            return;
        }
        if (resultCode != android.app.Activity.RESULT_OK || data == null
                || data.getData() == null) {
            clearBackupPending();
            return;
        }
        Uri uri = data.getData();
        if (requestCode == REQ_BACKUP_RESTORE) {
            readAndPreview(uri);
        } else {
            writeExport(uri);
        }
    }

    private void writeExport(final Uri uri) {
        final String json = backupPendingJson;
        final char[] password = backupPendingPassword;
        final boolean encrypted = password != null;
        backupPendingJson = null;
        backupPendingPassword = null;
        if (json == null) {
            return;
        }
        backupBusy = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                boolean ok = false;
                try {
                    byte[] bytes = encrypted
                            ? com.takegai.fastcode.code.BackupManager.encrypt(json, password)
                            : json.getBytes("UTF-8");
                    java.io.OutputStream out = host.getContentResolver()
                            .openOutputStream(uri, "wt");
                    if (out == null) {
                        throw new java.io.IOException("no output stream");
                    }
                    try {
                        out.write(bytes);
                        out.flush();
                    } finally {
                        out.close();
                    }
                    ok = true;
                } catch (Throwable t) {
                    android.util.Log.w("FastCode", "backup export failed", t);
                } finally {
                    if (password != null) {
                        java.util.Arrays.fill(password, '\0');
                    }
                }
                final boolean done = ok;
                host.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        backupBusy = false;
                        if (!done) {
                            UiToast.showLong(host, R.string.backup_export_failed);
                            return;
                        }
                        backupLastState = getString(encrypted
                                ? R.string.backup_state_encrypted
                                : R.string.backup_state_exported);
                        updateBackupState();
                        UiToast.show(host, R.string.backup_export_ok);
                    }
                });
            }
        }).start();
    }

    private void readAndPreview(final Uri uri) {
        backupBusy = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                byte[] bytes = null;
                try {
                    java.io.InputStream in = host.getContentResolver().openInputStream(uri);
                    if (in == null) {
                        throw new java.io.IOException("no input stream");
                    }
                    java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                    try {
                        byte[] buf = new byte[8192];
                        int n;
                        long total = 0;
                        while ((n = in.read(buf)) > 0) {
                            total += n;
                            // 备份只有几 KB，给 8 MB 上限：个别文件提供方（模拟器共享目录）
                            // 的流不会正常结束，不设上限会把进程读到 OOM。
                            if (total > MAX_BACKUP_BYTES) {
                                throw new java.io.IOException("backup file too large");
                            }
                            out.write(buf, 0, n);
                        }
                    } finally {
                        in.close();
                    }
                    bytes = out.toByteArray();
                } catch (Throwable t) {
                    android.util.Log.w("FastCode", "backup read failed", t);
                }
                final byte[] data = bytes;
                host.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        backupBusy = false;
                        if (data == null || data.length == 0) {
                            UiToast.showLong(host, R.string.backup_read_failed);
                            return;
                        }
                        if (com.takegai.fastcode.code.BackupManager.isEncrypted(data)) {
                            askPassword(R.string.backup_password_title_restore, false,
                                    new PasswordSink() {
                                        @Override
                                        public void onPassword(char[] password) {
                                            parseAndPreview(data, password);
                                        }
                                    });
                        } else {
                            parseAndPreview(data, null);
                        }
                    }
                });
            }
        }).start();
    }

    private void parseAndPreview(final byte[] data, final char[] password) {
        if (backupBusy) {
            return;
        }
        backupBusy = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                com.takegai.fastcode.code.BackupManager.Preview preview = null;
                int error = 0;
                try {
                    preview = com.takegai.fastcode.code.BackupManager.parse(host, data, password);
                    if (!preview.checksumValid) {
                        error = R.string.backup_checksum_failed;
                    }
                } catch (com.takegai.fastcode.code.BackupManager.BackupException e) {
                    android.util.Log.w("FastCode", "backup preview failed: " + e.getMessage(), e);
                    error = backupErrorRes(e);
                } catch (Throwable t) {
                    android.util.Log.w("FastCode", "backup preview crashed", t);
                    error = R.string.backup_unknown_error;
                } finally {
                    if (password != null) {
                        java.util.Arrays.fill(password, '\0');
                    }
                }
                final com.takegai.fastcode.code.BackupManager.Preview result = preview;
                final int errorRes = error;
                host.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        backupBusy = false;
                        if (errorRes != 0) {
                            UiToast.showLong(host, errorRes);
                        } else {
                            showPreviewDialog(result);
                        }
                    }
                });
            }
        }).start();
    }

    private int backupErrorRes(com.takegai.fastcode.code.BackupManager.BackupException e) {
        String reason = e.getMessage();
        if ("password_short".equals(reason)) {
            return R.string.backup_password_short;
        }
        if ("bad_password".equals(reason) || "password_required".equals(reason)) {
            return R.string.backup_password_wrong;
        }
        if ("checksum".equals(reason)) {
            return R.string.backup_checksum_failed;
        }
        if ("bad_format".equals(reason) || "bad_version".equals(reason)
                || "empty".equals(reason)) {
            return R.string.backup_bad_format;
        }
        if ("write_failed".equals(reason)) {
            return R.string.backup_write_failed;
        }
        return R.string.backup_unknown_error;
    }

    private void showPreviewDialog(final com.takegai.fastcode.code.BackupManager.Preview preview) {
        AlertDialog dialog = new AlertDialog.Builder(host)
                .setTitle(R.string.backup_confirm_restore_title)
                .setMessage(previewMessage(preview))
                .setNegativeButton(R.string.backup_cancel, null)
                .setNeutralButton(R.string.backup_merge, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        doRestore(preview, false, R.string.backup_state_restored);
                    }
                })
                .setPositiveButton(R.string.backup_overwrite, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        confirmOverwrite(preview);
                    }
                })
                .create();
        Dialogs.show(host, dialog);
    }

    /** 预览里那几行：时间 / 条数 / 校验结果 / 本地已有多少会冲突 */
    private String previewMessage(com.takegai.fastcode.code.BackupManager.Preview preview) {
        long time = preview.createdAt > 0 ? preview.createdAt : System.currentTimeMillis();
        String date = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm",
                java.util.Locale.getDefault()).format(new java.util.Date(time));
        String checksum = getString(preview.checksumValid
                ? R.string.backup_checksum_ok : R.string.backup_checksum_bad);
        return getString(R.string.backup_confirm_restore_msg, date,
                preview.codes.size(), preview.pendingCount(), preview.addresses.size(),
                checksum, preview.conflictCodes, preview.conflictAddresses);
    }

    private void confirmOverwrite(final com.takegai.fastcode.code.BackupManager.Preview preview) {
        AlertDialog dialog = new AlertDialog.Builder(host)
                .setTitle(R.string.backup_overwrite_confirm_title)
                .setMessage(R.string.backup_overwrite_confirm_msg)
                .setNegativeButton(R.string.backup_cancel, null)
                .setPositiveButton(R.string.backup_continue, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        doRestore(preview, true, R.string.backup_state_restored);
                    }
                })
                .create();
        Dialogs.show(host, dialog);
    }

    private void restoreSnapshot() {
        if (backupBusy) {
            return;
        }
        final com.takegai.fastcode.code.BackupManager.Preview preview =
                com.takegai.fastcode.code.BackupManager.latestSnapshot(host);
        if (preview == null) {
            UiToast.showLong(host, R.string.backup_nothing_to_restore);
            return;
        }
        AlertDialog dialog = new AlertDialog.Builder(host)
                .setTitle(R.string.backup_restore_snapshot)
                .setMessage(previewMessage(preview))
                .setNegativeButton(R.string.backup_cancel, null)
                .setPositiveButton(R.string.backup_continue, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        doRestore(preview, true, R.string.backup_state_snapshot_restored);
                    }
                })
                .create();
        Dialogs.show(host, dialog);
    }

    private void doRestore(final com.takegai.fastcode.code.BackupManager.Preview preview,
                           final boolean overwrite, final int stateRes) {
        if (backupBusy) {
            return;
        }
        backupBusy = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                boolean ok = false;
                try {
                    ok = com.takegai.fastcode.code.BackupManager.restore(host, preview, overwrite);
                } catch (Throwable t) {
                    android.util.Log.w("FastCode", "backup restore failed", t);
                }
                final boolean done = ok;
                host.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        backupBusy = false;
                        if (!done) {
                            UiToast.showLong(host, R.string.backup_write_failed);
                            return;
                        }
                        backupLastState = getString(stateRes);
                        updateBackupState();
                        renderAddresses();
                        host.refreshCodesNow();
                        UiToast.show(host, stateRes);
                    }
                });
            }
        }).start();
    }

    private void clearBackupPending() {
        backupPendingJson = null;
        if (backupPendingPassword != null) {
            java.util.Arrays.fill(backupPendingPassword, '\0');
            backupPendingPassword = null;
        }
        backupBusy = false;
    }

    /** 桌面组件透明度滑杆：和入口页的短信天数滑杆共用同一套 MochiSlider */
    private void skinWidgetSeek() {
        com.takegai.fastcode.widget.MochiSlider seek =
                (com.takegai.fastcode.widget.MochiSlider) findViewById(R.id.widget_alpha_seek);
        if (seek == null) {
            return;
        }
        // 自绘控件换肤只要重取色，进度 / 刻度都在控件自己身上，不会被重置
        seek.refreshColors();
    }

    /** 重画地址列表：一条一张卡，点卡片改，右边「删」或长按删 */
    private void renderAddresses() {
        android.widget.LinearLayout list =
                (android.widget.LinearLayout) findViewById(R.id.address_list);
        if (list == null) {
            return;
        }
        java.util.List<com.takegai.fastcode.code.AddressBook.Preset> presets =
                com.takegai.fastcode.code.AddressBook.all(host);
        int style = ThemeManager.getUiStyle(host);
        boolean dark = ThemeManager.isDark(host);
        int primary = M3.color(host, M3.ON_SURFACE);
        int secondary = M3.color(host, M3.ON_SURFACE_VARIANT);
        int accent = M3.color(host, M3.PRIMARY);

        list.removeAllViews();
        for (int i = 0; i < presets.size(); i++) {
            list.addView(addressRow(presets.get(i), style, dark, primary, secondary, accent));
        }
        TextView empty = (TextView) findViewById(R.id.address_empty);
        if (empty != null) {
            empty.setVisibility(presets.isEmpty() ? View.VISIBLE : View.GONE);
        }
        updateAddressBadge();
    }

    private View addressRow(final com.takegai.fastcode.code.AddressBook.Preset preset,
                            int style, boolean dark, int primary, int secondary, int accent) {
        android.widget.LinearLayout row = new android.widget.LinearLayout(host);
        row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setBackground(UiSkin.card(host, style, dark, false));
        // 16dp：和设置页其它卡片的内边距一致，文字起点才能全部落在同一条竖线上
        int pad = dp(16);
        row.setPadding(pad, pad, pad, pad);
        android.widget.LinearLayout.LayoutParams rowParams =
                new android.widget.LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rowParams.bottomMargin = dp(10);
        row.setLayoutParams(rowParams);

        android.widget.LinearLayout column = new android.widget.LinearLayout(host);
        column.setOrientation(android.widget.LinearLayout.VERTICAL);
        column.setLayoutParams(new android.widget.LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        android.widget.LinearLayout head = new android.widget.LinearLayout(host);
        head.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        head.setGravity(android.view.Gravity.CENTER_VERTICAL);

        TextView tag = new TextView(host);
        tag.setText(preset.label);
        tag.setTextSize(Tokens.TypeScale.LABEL);
        M3.applyLineHeight(tag);
        tag.setTextColor(accent);
        tag.setBackground(UiSkin.tag(host, dark));
        tag.setPadding(dp(7), dp(2), dp(7), dp(2));
        tag.setSingleLine(true);
        head.addView(tag);

        TextView addr = new TextView(host);
        addr.setText(preset.address);
        addr.setTextSize(Tokens.TypeScale.CAPTION);
        M3.applyLineHeight(addr);
        addr.setTextColor(primary);
        // 地址常常三十多个字，单行会只剩「省市区…」，给两行就基本能看全
        addr.setMaxLines(2);
        addr.setEllipsize(android.text.TextUtils.TruncateAt.END);
        android.widget.LinearLayout.LayoutParams addrParams =
                new android.widget.LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        addrParams.leftMargin = dp(8);
        head.addView(addr, addrParams);
        column.addView(head);

        TextView hint = new TextView(host);
        boolean vague = com.takegai.fastcode.code.AddressBook.isVague(preset.address);
        hint.setText(vague ? R.string.address_row_vague : R.string.address_row_hint);
        hint.setTextSize(Tokens.TypeScale.LABEL);
        M3.applyLineHeight(hint);
        hint.setTextColor(vague ? accent : secondary);
        hint.setPadding(0, dp(4), 0, 0);
        column.addView(hint);
        row.addView(column);

        TextView del = new TextView(host);
        del.setText(R.string.address_delete);
        del.setTextSize(Tokens.TypeScale.CAPTION);
        M3.applyLineHeight(del);
        del.setTextColor(secondary);
        // 删除是低频动作：一行小字就够了，给个胶囊反而比地址本身还显眼
        del.setPadding(dp(8), dp(8), dp(8), dp(8));
        del.setGravity(android.view.Gravity.CENTER);
        del.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                com.takegai.fastcode.code.AddressDialogs.confirmDelete(host,
                        preset, new Runnable() {
                            @Override
                            public void run() {
                                renderAddresses();
                            }
                        });
            }
        });
        android.widget.LinearLayout.LayoutParams delParams =
                new android.widget.LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        delParams.leftMargin = dp(10);
        row.addView(del, delParams);

        row.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                com.takegai.fastcode.code.AddressDialogs.editor(host,
                        preset, null, new Runnable() {
                            @Override
                            public void run() {
                                renderAddresses();
                            }
                        });
            }
        });
        return row;
    }

    /** 入口「驿站地址簿」行右侧的当前值：存了几个地址 */
    private void updateAddressBadge() {
        TextView value = (TextView) findViewById(R.id.tv_address_value);
        if (value == null) {
            return;
        }
        int count = com.takegai.fastcode.code.AddressBook.count(host);
        value.setText(getString(R.string.address_count_unit, count));
    }

    private int dp(float value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }


    /** 三种状态分开说：关着 / 开关开了但系统没授权 / 真的在跑 */
    private void updateScreenState() {
        TextView state = (TextView) findViewById(R.id.screen_state);
        // 入口列表那行右边也挂着同一个状态：不刷的话它永远停在布局里的默认「已关闭」，
        // 开关明明开着却写已关闭，纯属骗人。
        TextView hub = (TextView) findViewById(R.id.hub_screen_state);
        boolean on = com.takegai.fastcode.screen.ScreenHarvest.isOn(host);
        int mode = ThemeManager.getScreenMode(host);
        // Shizuku / Root 模式跟系统无障碍授权没关系，不能再用 isServiceOn 判。
        // 以前这里不分模式，用 Shizuku 明明能用，设置页却写着「授权已失效」，纯属误导。
        boolean ready = com.takegai.fastcode.screen.ScreenHarvest.isCaptureReady(host);
        int text;
        if (on && ready) {
            text = R.string.screen_state_on;
            // 记一笔：下次授权没了就能分辨出「是掉了」而不是「没配过」
            if (mode == ThemeManager.MODE_ACCESSIBILITY) {
                ThemeManager.setScreenGranted(host, true);
            }
        } else if (on) {
            if (mode == ThemeManager.MODE_ACCESSIBILITY) {
                // 授权过、现在没了——最常见的原因就是刚装完新包
                text = ThemeManager.wasScreenGranted(host)
                        ? R.string.screen_state_lost : R.string.screen_state_pending;
            } else {
                // Shizuku 没同意 / 没有 su：这不是「授权丢了」，是这条路本来就没通
                text = R.string.screen_state_pending;
            }
        } else {
            text = R.string.screen_state_off;
        }
        if (state != null) {
            state.setText(text);
        }
        if (hub != null) {
            // 入口副标题直接写出当前走的是哪条路：共享屏幕 / 无障碍 / Shizuku / Root，
            // 再拼状态。用户不用进二级页也能看出现在靠什么取屏。
            int shortState = text == R.string.screen_state_lost
                    ? R.string.screen_state_pending : text;
            String modeLabel = com.takegai.fastcode.screen.CaptureMode.label(host, mode);
            String line = modeLabel + " · " + getString(shortState);
            // 首页那行也标一下当前识别方式：AI 开着但用户忘了切回去时能一眼看到
            if (ThemeManager.getOcrEngine(host) == ThemeManager.OCR_AI
                    && com.takegai.fastcode.code.AiOcr.configured(host)) {
                line = "AI · " + line;
            }
            hub.setText(line);
        }
        syncHubSwitch();
        updateHubModeStates();
        updateKeepAliveState();
    }

    /**
     * 服务保活的三行：读屏服务状态、电池优化白名单、厂商自启动管理。
     *
     * <p>只负责带路和显示真实状态，不改系统设置：无障碍开关必须用户自己点，
     * 电池白名单也只能拉起系统对话框让用户确认。</p>
     */
    private void setupScreenKeepAlive() {
        View live = findViewById(R.id.row_screen_live);
        if (live != null) {
            live.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (com.takegai.fastcode.screen.ScreenHarvest.isServiceOn(host)) {
                        UiToast.show(host, R.string.screen_live_on_hint);
                        return;
                    }
                    UiToast.showLong(host, R.string.screen_live_off_hint);
                    com.takegai.fastcode.screen.ScreenKeepAlive.openAccessibilityPage(host);
                }
            });
        }

        View battery = findViewById(R.id.row_battery_opt);
        if (battery != null) {
            battery.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (com.takegai.fastcode.screen.ScreenKeepAlive.isIgnoringBattery(host)) {
                        UiToast.show(host, R.string.battery_opt_done);
                        return;
                    }
                    com.takegai.fastcode.screen.ScreenKeepAlive.openBatteryWhitelist(host);
                }
            });
        }

        View auto = findViewById(R.id.row_oem_autostart);
        if (auto != null) {
            auto.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (!com.takegai.fastcode.screen.ScreenKeepAlive.openAutoStart(host)) {
                        UiToast.showLong(host, R.string.autostart_manual);
                    }
                }
            });
        }
        updateKeepAliveState();
    }

    /** 保活三行的当前状态：运行中/已断开、已加入/去加入，自启副标题写当前机型 */
    private void updateKeepAliveState() {
        TextView live = (TextView) findViewById(R.id.screen_live_state);
        if (live != null) {
            live.setText(com.takegai.fastcode.screen.ScreenHarvest.isServiceOn(host)
                    ? R.string.screen_live_on : R.string.screen_live_off);
        }
        TextView battery = (TextView) findViewById(R.id.battery_opt_state);
        if (battery != null) {
            battery.setText(com.takegai.fastcode.screen.ScreenKeepAlive.isIgnoringBattery(host)
                    ? R.string.battery_opt_on : R.string.battery_opt_off);
        }
        TextView autoDesc = (TextView) findViewById(R.id.autostart_desc);
        if (autoDesc != null) {
            autoDesc.setText(getString(R.string.autostart_oem_fmt,
                    com.takegai.fastcode.screen.ScreenKeepAlive.oemName()));
        }
    }

    /** 十个小组件的存档 key（顺序即选择器里的顺序：码类在前，入口类在后） */
    private static final String[] WIDGET_KEYS = {
            com.takegai.fastcode.widget.WidgetPrefs.KEY_CODES,
            com.takegai.fastcode.widget.WidgetPrefs.KEY_CODES_BIG,
            com.takegai.fastcode.widget.WidgetPrefs.KEY_CODES_MID,
            com.takegai.fastcode.widget.WidgetPrefs.KEY_CODES_GRID,
            com.takegai.fastcode.widget.WidgetPrefs.KEY_CODES_TINY,
            com.takegai.fastcode.widget.WidgetPrefs.KEY_SMALL,
            com.takegai.fastcode.widget.WidgetPrefs.KEY_LARGE,
            com.takegai.fastcode.widget.WidgetPrefs.KEY_ENTRY_ONE,
            com.takegai.fastcode.widget.WidgetPrefs.KEY_ENTRY_TWO,
            com.takegai.fastcode.widget.WidgetPrefs.KEY_ENTRY_FIVE,
    };

    /** 与 WIDGET_KEYS 一一对应的组件名 */
    private static final int[] WIDGET_NAMES = {
            R.string.widget_name_codes,
            R.string.widget_name_big,
            R.string.widget_name_codes_mid,
            R.string.widget_name_grid,
            R.string.widget_name_tiny,
            R.string.widget_name_small,
            R.string.widget_name_large,
            R.string.widget_name_entry_one,
            R.string.widget_name_entry_two,
            R.string.widget_name_entry_five,
    };

    /** 设置页当前正在调的组件 */
    private String widgetKey = com.takegai.fastcode.widget.WidgetPrefs.KEY_CODES;

    /** 顶部的组件选择胶囊，换肤时要重算选中态 */
    private final java.util.List<TextView> pickerChips = new java.util.ArrayList<TextView>();

    /**
     * 桌面小组件外观：逐组件选择 + 实时预览 + 透明度滑块 + 底色三选一。
     *
     * <p>十种组件各自存一份「底色 × 透明度」（WidgetPrefs 按 widgetKey 存），
     * 顶部胶囊选组件，下面改的就是当前选中的这份，预览卡即时跟着变。
     * 没单独调过的组件回落全局默认（老版本数据），升级不丢外观；
     * 「应用到全部」把当前这份抄到十个组件与全局默认。
     * 滑块停手才刷桌面（RemoteViews 重建有成本）。</p>
     */
    private void setupWidgetPrefs() {
        final com.takegai.fastcode.widget.MochiSlider seek =
                (com.takegai.fastcode.widget.MochiSlider) findViewById(R.id.widget_alpha_seek);
        final TextView value = (TextView) findViewById(R.id.widget_alpha_value);
        // 这根滑杆用 Mochi 自绘样式，换肤时由 applyPageSkin() 再刷一次。
        skinWidgetSeek();
        if (seek != null) {
            // 大号玻璃调整条：整条胶囊 + 蓝环圆钮，数值由下方「10 透明度」承担
            seek.setGlassBar(true);
        }

        // 顶部组件选择胶囊：横向滚动一行，逐个点选
        LinearLayout row = (LinearLayout) findViewById(R.id.widget_picker_row);
        if (row != null) {
            row.removeAllViews();
            pickerChips.clear();
            float density = host.getResources().getDisplayMetrics().density;
            int padH = Math.round(14 * density);
            int chipH = Math.round(36 * density);
            for (int i = 0; i < WIDGET_KEYS.length; i++) {
                final String key = WIDGET_KEYS[i];
                TextView chip = new TextView(host);
                chip.setText(WIDGET_NAMES[i]);
                chip.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, Tokens.TypeScale.FOOTNOTE);
                com.takegai.fastcode.M3.applyLineHeight(chip);
                chip.setPadding(padH, 0, padH, 0);
                chip.setGravity(android.view.Gravity.CENTER);
                chip.setSingleLine(true);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, chipH);
                if (i > 0) {
                    lp.setMarginStart(Math.round(8 * density));
                }
                chip.setLayoutParams(lp);
                chip.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        widgetKey = key;
                        refreshWidgetControls();
                    }
                });
                row.addView(chip);
                pickerChips.add(chip);
            }
        }

        // 「应用到全部」：当前这份外观抄到十个组件 + 全局默认
        View applyAll = findViewById(R.id.widget_apply_all);
        if (applyAll != null) {
            applyAll.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    com.takegai.fastcode.widget.WidgetPrefs.applyToAll(host, widgetKey);
                    refreshWidgetControls();
                    refreshAllWidgets();
                    com.takegai.fastcode.UiToast.show(host,
                            host.getString(R.string.widget_apply_all_done));
                }
            });
        }

        // 「整理小组件的取件码顺序」：进排序页长按拖动。
        // 排的是全局顺序（CodeStore.reorder），桌面组件和首页一起跟着变；
        // save() 会刷一遍 RemoteViews，回来不用手动刷新。
        View sortCodes = findViewById(R.id.widget_sort_codes);
        if (sortCodes != null) {
            sortCodes.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    host.startActivity(new Intent(host,
                            com.takegai.fastcode.SortActivity.class));
                }
            });
        }

        if (seek != null && value != null) {
            seek.setOnSliderChangeListener(new com.takegai.fastcode.widget.MochiSlider
                    .OnSliderChangeListener() {
                @Override
                public void onProgressChanged(com.takegai.fastcode.widget.MochiSlider s,
                                              int progress, boolean fromUser) {
                    value.setText(String.valueOf(progress));
                }

                @Override
                public void onStartTrackingTouch(com.takegai.fastcode.widget.MochiSlider s) {
                }

                @Override
                public void onStopTrackingTouch(com.takegai.fastcode.widget.MochiSlider s) {
                    // 滑杆显示的是透明度，落库仍存不透明度
                    com.takegai.fastcode.widget.WidgetPrefs.setAlpha(host, widgetKey,
                            100 - s.getProgress());
                    refreshWidgetControls();
                    refreshAllWidgets();
                }
            });
        }
        final int[] tintVals = {
                com.takegai.fastcode.widget.WidgetPrefs.TINT_WHITE,
                com.takegai.fastcode.widget.WidgetPrefs.TINT_TEAL,
                com.takegai.fastcode.widget.WidgetPrefs.TINT_DARK
        };
        final int[] tintIds = {
                R.id.widget_tint_white, R.id.widget_tint_teal, R.id.widget_tint_dark
        };
        for (int i = 0; i < tintIds.length; i++) {
            final int chosen = tintVals[i];
            View chip = findViewById(tintIds[i]);
            if (chip != null) {
                chip.setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        com.takegai.fastcode.widget.WidgetPrefs.setTint(host, widgetKey, chosen);
                        refreshWidgetControls();
                        refreshAllWidgets();
                    }
                });
            }
        }
        refreshWidgetControls();
    }

    /** 按当前选中的组件刷一遍：滑块、底色选中态、预览卡、选择胶囊 */
    private void refreshWidgetControls() {
        final com.takegai.fastcode.widget.MochiSlider seek =
                (com.takegai.fastcode.widget.MochiSlider) findViewById(R.id.widget_alpha_seek);
        final TextView value = (TextView) findViewById(R.id.widget_alpha_value);
        int saved = com.takegai.fastcode.widget.WidgetPrefs.alpha(host, widgetKey);
        // 存的是不透明度（100 = 完全不透明），界面展示的是透明度，两者互补
        int transparency = 100 - saved;
        if (seek != null) {
            seek.setProgress(transparency);
        }
        if (value != null) {
            value.setText(String.valueOf(transparency));
        }
        // 「应用到全部」是描边按钮样式，深浅色切换时跟着重算
        View applyAll = findViewById(R.id.widget_apply_all);
        if (applyAll instanceof TextView) {
            ((TextView) applyAll).setTextColor(M3.color(host, M3.PRIMARY));
            applyAll.setBackground(M3.outlinedButton(host));
        }
        View sortCodes = findViewById(R.id.widget_sort_codes);
        if (sortCodes instanceof TextView) {
            ((TextView) sortCodes).setTextColor(M3.color(host, M3.PRIMARY));
            sortCodes.setBackground(M3.outlinedButton(host));
        }
        updateWidgetTintSelection();
        updateWidgetPicker();
        updateWidgetPreview();
    }

    /** 底色三选一的选中态：选中是 primary-container 浅蓝底 + 深蓝字，未选中是 surface-container */
    private void updateWidgetTintSelection() {
        int current = com.takegai.fastcode.widget.WidgetPrefs.tint(host, widgetKey);
        int[] ids = {R.id.widget_tint_white, R.id.widget_tint_teal, R.id.widget_tint_dark};
        int[] vals = {
                com.takegai.fastcode.widget.WidgetPrefs.TINT_WHITE,
                com.takegai.fastcode.widget.WidgetPrefs.TINT_TEAL,
                com.takegai.fastcode.widget.WidgetPrefs.TINT_DARK
        };
        for (int i = 0; i < ids.length; i++) {
            TextView chip = (TextView) findViewById(ids[i]);
            if (chip == null) {
                continue;
            }
            boolean selected = vals[i] == current;
            chip.setBackground(M3.chip(host, selected));
            chip.setTextColor(M3.color(host, selected
                    ? M3.ON_PRIMARY_CONTAINER : M3.ON_SURFACE));
            // 选中补勾、未选中放同宽透明占位：三个胶囊等宽居中，切换时文字不横跳
            M3.applyChoice(chip, selected, M3.color(host, M3.ON_PRIMARY_CONTAINER));
        }
    }

    /** 顶部组件选择胶囊的选中态 */
    private void updateWidgetPicker() {
        for (TextView chip : pickerChips) {
            if (chip == null) {
                continue;
            }
            // 胶囊上直接摆组件名，选中态按 key 对上（同一名字可能出现一次，顺序即 WIDGET_KEYS）
            int index = pickerChips.indexOf(chip);
            boolean selected = index >= 0 && index < WIDGET_KEYS.length
                    && WIDGET_KEYS[index].equals(widgetKey);
            chip.setBackground(M3.chip(host, selected));
            chip.setTextColor(M3.color(host, selected
                    ? M3.ON_PRIMARY_CONTAINER : M3.ON_SURFACE));
        }
    }

    /** 实时预览卡：当前组件按「底色 × 透明度」画的圆角卡，深底自动换浅字 */
    private void updateWidgetPreview() {
        View card = findViewById(R.id.widget_preview_card);
        TextView label = (TextView) findViewById(R.id.widget_preview_text);
        if (card != null) {
            card.setBackgroundResource(
                    com.takegai.fastcode.widget.WidgetPrefs.backgroundResId(host, widgetKey));
        }
        if (label != null) {
            boolean darkBg = com.takegai.fastcode.widget.WidgetPrefs.isDarkTint(host, widgetKey);
            label.setTextColor(M3.color(darkBg, M3.ON_SURFACE));
        }
    }

    /** 改完外观把桌面上的十类组件都刷一遍（没摆上桌面的组件系统会忽略） */
    private void refreshAllWidgets() {
        com.takegai.fastcode.widget.WidgetRefresh.update(host);
        com.takegai.fastcode.widget.CodesWidgetProvider.refresh(host);
        com.takegai.fastcode.widget.GridCodesWidgetProvider.refresh(host);
    }
}
