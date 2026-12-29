package com.takegai.fastcode;

import android.content.Intent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.takegai.fastcode.code.CodesActions;
import com.takegai.fastcode.code.OcrFlow;
import com.takegai.fastcode.screen.AutoCapture;
import com.takegai.fastcode.screen.CaptureMode;
import com.takegai.fastcode.screen.ScreenHarvest;
import com.takegai.fastcode.screen.SmsReceiver;
import com.takegai.fastcode.screen.SmsWatchService;
import com.takegai.fastcode.widget.WidgetPreview;

/**
 * 标准版 / 专业版的首页功能层：取件码区块、粘贴 / 手动 / 读取短信、读屏开关、
 * 取件码页那一层、OCR 自测钩子、组件预览。
 *
 * <p>整个类只存在于 {@code src/full}，精简版编译时看不到这个文件，也不会
 * 把 {@code code} / {@code screen} 包拖进 dex。首页那边只认它的父类
 * {@link HomeFeature}。</p>
 */
public class FullHomeFeature extends HomeFeature {

    /** 首页取件码区块（列表 + 空态） */
    private com.takegai.fastcode.code.CodesPanel codesPanel;

    /** 取件码页：首页窗口里盖上来的一层 View，不是 Activity */
    private CodesPanel codesLayer;

    /** 组件预览那一层（调试用） */
    private View widgetPreview;

    /** 新增 / 标记 / 删除之后重画区块 */
    private final Runnable refreshCodes = new Runnable() {
        @Override
        public void run() {
            if (codesPanel != null) {
                codesPanel.render();
            }
        }
    };

    public FullHomeFeature(MainActivity host) {
        super(host);
    }

    @Override
    public void bind() {
        // 趁首页这会儿空闲，后台先探一遍三条取屏路是否可用。
        // 只在选了 Root / Shizuku 时才真去探：su 会弹系统授权框，无障碍用户不该看见它。
        CaptureMode.warmUp(host);

        codesPanel = com.takegai.fastcode.code.CodesPanel.bind(host,
                (LinearLayout) host.findViewById(R.id.codes_panel),
                host.findViewById(R.id.codes_empty),
                new Runnable() {
                    @Override
                    public void run() {
                        codesPanel.render();
                    }
                });
        refreshCodes.run();

        // 自测钩子：adb am start ... --es ocr_selftest <文件名>
        runSelfTestIfAsked();

        bindClick(R.id.btn_paste, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                CodesActions.paste(host, refreshCodes);
            }
        });
        bindClick(R.id.btn_manual, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                CodesActions.manual(host, null, refreshCodes);
            }
        });
        bindClick(R.id.btn_read_sms, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!canReadSms()) {
                    UiToast.showLong(host, R.string.auto_need_shell_hint);
                    host.showSettings(2, false);
                    return;
                }
                UiToast.show(host, R.string.auto_start_hint);
                AutoCapture.runOnceAsync(host, refreshCodes);
            }
        });
        bindClick(R.id.btn_screen, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                toggleScreen();
            }
        });
        bindLongClick(R.id.btn_screen, new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View v) {
                openAccessibilityDownloads();
                UiToast.show(host, R.string.screen_long_press_hint);
                return true;
            }
        });
        bindClick(R.id.btn_codes_all, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showCodes(null);
            }
        });
        View codesToggle = host.findViewById(R.id.btn_codes_toggle);
        if (codesToggle != null) {
            codesToggle.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    boolean collapsed = !ThemeManager.isCodesCollapsed(host);
                    ThemeManager.setCodesCollapsed(host, collapsed);
                    applyCodesCollapsed(collapsed);
                }
            });
            applyCodesCollapsed(ThemeManager.isCodesCollapsed(host));
        }
        updateReadSmsButton();
    }

    @Override
    public void onResume() {
        refreshCodes.run();
        updateScreenButton();
        updateReadSmsButton();
        // 短信自动监听随开关启停（没 Shizuku 时服务会自己退出，不影响别的路）。
        // 标准版没有短信功能，连 sync 都不用发，避免拉起一个马上退出的前台服务
        updateSmsBadge();
        if (FlavorConfig.hasSms()) {
            SmsWatchService.sync(host);
            SmsReceiver.ensurePermissionAsync(host);
        }
    }

    @Override
    public void onTabChanged(int page) {
        // 应用在前台时一律收起：本应用里不需要它，而且它会压住底栏和自己的列表；
        // 用户切去菜鸟 / 短信页时 onPause 会把它放出来
        suppressFloating(true);
    }

    @Override
    public void onLeaveApp() {
        suppressFloating(false);
    }

    private void suppressFloating(boolean suppressed) {
        com.takegai.fastcode.screen.HarvestService.setOverlaySuppressed(suppressed);
        // ScreenHost 只编进专业版（src/shell），标准版照着写会找不到类；
        // 这里按类名问一下，专业版有就调用，标准版自然走 catch
        if (FlavorConfig.hasShellModes()) {
            try {
                Class<?> host = Class.forName("com.takegai.fastcode.screen.ScreenHost");
                host.getMethod("setOverlaySuppressed", boolean.class)
                        .invoke(null, suppressed);
            } catch (Throwable ignored) {
                // 专业版打包后才会有；反射失败就当没有这条悬浮层
            }
        }
    }

    @Override
    public void refreshButtons() {
        updateScreenButton();
        updateReadSmsButton();
        // 设置里切了实时/轮询或天数，回到首页时右上角徽标要立刻是新状态，
        // 不能等下一次 Activity onResume（设置层是盖在首页上的，不会触发 onResume）
        updateSmsBadge();
    }

    @Override
    public void onDestroy() {
        codesLayer = null;
    }

    @Override
    public boolean onBack() {
        if (widgetPreview != null) {
            hideWidgetPreview();
            return true;
        }
        return codesLayer != null && codesLayer.onBack();
    }

    @Override
    public void acceptSharedText(String sharedText) {
        if (codesLayer != null) {
            codesLayer.acceptText(sharedText);
        } else {
            showCodes(sharedText);
        }
    }

    @Override
    public void refresh() {
        refreshCodes.run();
        updateSmsBadge();
    }

    /** 首页右上角的短信状态徽标：只展示不控制，点一下进设置看详情 */
    private void updateSmsBadge() {
        TextView badge = (TextView) host.findViewById(R.id.badge_sms);
        if (badge == null || !FlavorConfig.hasSms()) {
            if (badge != null) {
                badge.setVisibility(View.GONE);
            }
            return;
        }
        int state = SmsWatchService.driveState(host);
        badge.setVisibility(View.VISIBLE);
        if (state == 0) {
            badge.setText(R.string.home_sms_realtime);
            badge.setTextColor(M3.color(host, M3.PRIMARY));
        } else if (state == 1) {
            badge.setText(R.string.home_sms_poll);
            badge.setTextColor(M3.color(host, M3.ON_SURFACE_VARIANT));
        } else {
            badge.setText(R.string.home_sms_off);
            badge.setTextColor(M3.color(host, M3.OUTLINE));
        }
        badge.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                host.showSettings(com.takegai.fastcode.SettingsPanel.PAGE_SMS, false);
            }
        });
    }

    @Override
    public void dismissCodesLayer() {
        if (codesLayer == null) {
            return;
        }
        View old = codesLayer.getView();
        ViewGroup parent = (ViewGroup) old.getParent();
        if (parent != null) {
            parent.removeView(old);
        }
        codesLayer = null;
        // 从「全部」返回是浮层关闭，不走 Activity onResume——这里必须主动重画首页。
        // 否则在全部页撤销「已取」后，首页仍拿旧指纹短路，要杀进程才更新。
        refreshCodes.run();
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, Intent data) {
        OcrFlow.handleResult(host, requestCode, resultCode, data, refreshCodes);
    }

    @Override
    public void reapplySkin() {
        if (codesLayer != null) {
            hideCodes();
            showCodes(null);
        }
    }

    @Override
    public void onSettingsClosed() {
        refreshCodes.run();
        updateScreenButton();
        updateReadSmsButton();
    }

    @Override
    public void showWidgetPreview(boolean gridOnly) {
        if (gridOnly) {
            showWidgetPreviewOf(new int[]{WidgetPreview.GRID});
        } else {
            showWidgetPreviewOf(new int[]{0, 1, 2, 3, WidgetPreview.MID,
                    WidgetPreview.ENTRY_ONE, WidgetPreview.ENTRY_TWO, WidgetPreview.ENTRY_FIVE});
        }
    }

    @Override
    public void showEntryWidgetPreview() {
        showWidgetPreviewOf(new int[]{WidgetPreview.ENTRY_ONE, WidgetPreview.ENTRY_TWO,
                WidgetPreview.ENTRY_FIVE});
    }

    @Override
    public void clearTakenForProbe() {
        if (codesLayer != null) {
            codesLayer.clearTakenForProbe();
        }
    }

    // ────────────────────────────── 从首页搬过来的实现 ──────────────────────────────


    /**
     * 读屏取码开关。
     *
     * <p>没授权时这一下永远当作「我想用」：开开关 + 提示 + 跳到系统无障碍页，
     * 而不是把开关关掉——用户点它就是为了用起来。授权之后才是真正的开关切换。</p>
     *
     * <p>开着的时候屏幕上会挂一个「读这一屏」小按钮，点一次识别一次，这里不负责识别。</p>
     */
    private void toggleScreen() {
        // 判定全在 CaptureMode.toggle 里：选的是 Root / Shizuku 就只看那条 shell 路，
        // 永远不会把人送去无障碍设置页。首页和设置页共用同一份逻辑，
        // 以后改判断只改一处。
        boolean wantOn = !com.takegai.fastcode.screen.ScreenHarvest.isOn(host);
        int mode = ThemeManager.getScreenMode(host);
        int result = com.takegai.fastcode.screen.CaptureMode.toggle(host, wantOn);
        switch (result) {
            case com.takegai.fastcode.screen.CaptureMode.RESULT_ON:
                UiToast.show(host, mode == ThemeManager.MODE_ACCESSIBILITY
                                ? host.getString(R.string.screen_on_hint)
                                : host.getString(R.string.mode_on_hint,
                                        com.takegai.fastcode.screen.CaptureMode.label(host, mode)));
                break;
            case com.takegai.fastcode.screen.CaptureMode.RESULT_OFF:
                UiToast.show(host, R.string.screen_off_hint);
                break;
            case com.takegai.fastcode.screen.CaptureMode.RESULT_NEED_SHELL:
                // 模式可能刚被自动改道（无障碍没开、机器上有 root），重读一次再报名字
                int now = ThemeManager.getScreenMode(host);
                UiToast.showLong(host, now == ThemeManager.MODE_SHIZUKU
                                ? R.string.mode_shizuku_missing : R.string.mode_root_missing);
                break;
            default:
                UiToast.showLong(host, R.string.screen_need_service);
                com.takegai.fastcode.screen.CaptureMode.openAccessibilityPage(host);
                break;
        }
        updateScreenButton();
    }


    /**
     * 按钮上的字要诚实。
     *
     * <p>覆盖安装 APK 一定会把无障碍授权清掉，而偏好里的开关还留着，
     * 所以只看开关会显示成「已开」骗人——必须两个条件同时成立才算开着。</p>
     *
     * <p>Shizuku / Root 模式下「授权」指的是那条 shell 路通不通，
     * 不再看无障碍服务——用户可能就是不想开无障碍才选的这两条。</p>
     */
    private void updateScreenButton() {
        TextView button = (TextView) host.findViewById(R.id.btn_screen);
        if (button == null) {
            return;
        }
        boolean wantOn = com.takegai.fastcode.screen.ScreenHarvest.isOn(host);
        int mode = ThemeManager.getScreenMode(host);
        boolean granted = com.takegai.fastcode.screen.CaptureMode.usable(host, mode);
        // 三种状态都要说清楚，尤其是中间那个：开关是开的、但那条路不可用了
        // （覆盖安装、被速冻、Shizuku 服务停掉都会这样）。以前这里只显示「读屏取码」，
        // 和「用户根本没开过」长得一模一样，用户完全看不出是授权掉了。
        int text;
        if (wantOn && granted) {
            text = R.string.screen_button_on;
        } else if (wantOn) {
            text = R.string.screen_button_pending;
        } else {
            text = R.string.screen_button;
        }
        button.setText(text);
    }


    /** 当前模式能不能借 shell 身份回补短信 */
    private boolean canReadSms() {
        int mode = ThemeManager.getScreenMode(host);
        return (mode == ThemeManager.MODE_SHIZUKU || mode == ThemeManager.MODE_ROOT)
                && com.takegai.fastcode.screen.CaptureMode.usable(host, mode);
    }


    /** 主按钮文案随能力切换：能回补时说回补，不能时引导去开启 */
    public void updateReadSmsButton() {
        TextView button = (TextView) host.findViewById(R.id.btn_read_sms);
        if (button == null) {
            return;
        }
        button.setText(canReadSms()
                ? host.getString(R.string.read_sms_ready_days, ThemeManager.getSmsDays(host))
                : host.getString(R.string.read_sms_setup));
    }


    /**
     * 直接跳到「无障碍 → 已下载的应用」那一页。
     *
     * <p>实现搬到 {@link com.takegai.fastcode.screen.CaptureMode#openAccessibilityPage}，
     * 设置页那条路径也用它——以前设置页只跳入口页，用户还得再翻两层。</p>
     */
    private void openAccessibilityDownloads() {
        com.takegai.fastcode.screen.CaptureMode.openAccessibilityPage(host);
    }


    /** 按折叠状态收起 / 展开取件码区块，并同步标题旁那个「收起 / 展开」的字 */
    private void applyCodesCollapsed(boolean collapsed) {
        View body = host.findViewById(R.id.codes_body);
        TextView toggle = (TextView) host.findViewById(R.id.btn_codes_toggle);
        if (body != null) {
            // 精简版压根没有取件码：这里不能按「展开」把它救回来，
            // 否则 onCreate 里刚隐藏的整块会被这一句重新设成 VISIBLE
            body.setVisibility(!FlavorConfig.hasCodes() || collapsed
                    ? View.GONE : View.VISIBLE);
        }
        TextView more = (TextView) host.findViewById(R.id.btn_codes_all);
        if (more != null) {
            // 收起时「全部 ›」留着——收起只是不在首页占地方，历史记录还是要能进去
            more.setVisibility(View.VISIBLE);
        }
        if (toggle != null) {
            toggle.setText(collapsed ? R.string.codes_toggle_show : R.string.codes_toggle_hide);
        }
    }


    /**
     * 打开取件码页：和设置页同一套路——盖一层 View、从右滑进来、不动窗口。
     *
     * @param sharedText 系统分享面板转交过来的原文，可以为空
     */
    public void showCodes(String sharedText) {
        if (codesLayer != null) {
            if (sharedText != null) {
                codesLayer.acceptText(sharedText);
            }
            return;
        }
        // 设置现在是底栏第三页，取件码浮层要独占整屏：让宿主把这页摘掉，
        // 并把底栏切回取件码页（两层不叠着活）
        host.detachSettingsForCodes();
        codesLayer = new CodesPanel(host, sharedText);
        final View layer = codesLayer.getView();
        ((ViewGroup) host.findViewById(android.R.id.content)).addView(layer,
                new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
        layer.setTranslationX(host.getResources().getDisplayMetrics().widthPixels);
        layer.post(new Runnable() {
            @Override
            public void run() {
                if (codesLayer != null && codesLayer.getView() == layer) {
                    UiMotion.panelIn(layer);
                }
            }
        });
    }


    /** 取件码层滑出去了：摘掉它，首页的码列表可能刚被改过，同步一下 */
    void hideCodes() {
        if (codesLayer == null) {
            return;
        }
        View layer = codesLayer.getView();
        ViewGroup parent = (ViewGroup) layer.getParent();
        if (parent != null) {
            parent.removeView(layer);
        }
        codesLayer = null;
        if (codesPanel != null) {
            refreshCodes.run();
        }
    }

private void showWidgetPreviewOf(int[] kinds) {
        hideWidgetPreview();
        LinearLayout box = new LinearLayout(host);
        box.setOrientation(LinearLayout.VERTICAL);
        int previewBg = M3.color(host, M3.SURFACE_CONTAINER);
        box.setBackgroundColor(previewBg);
        int pad = Math.round(16 * host.getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad + 60, pad, pad);
        int gap = Math.round(16 * host.getResources().getDisplayMetrics().density);
        for (int i = 0; i < kinds.length; i++) {
            View preview = com.takegai.fastcode.widget.WidgetPreview.build(host, kinds[i]);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    preview.getLayoutParams().width, preview.getLayoutParams().height);
            lp.bottomMargin = gap;
            box.addView(preview, lp);
        }
        // 八个组件叠起来超过一屏，套一层 ScrollView，截图时能滚着看全
        android.widget.ScrollView scroll = new android.widget.ScrollView(host);
        scroll.setVerticalScrollBarEnabled(false);
        // 底色刷在 ScrollView 上：内容比一屏短时，下半屏也不会透出首页
        scroll.setBackgroundColor(previewBg);
        scroll.addView(box);
        ((ViewGroup) host.findViewById(android.R.id.content)).addView(scroll,
                new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT));
        widgetPreview = scroll;
    }

void hideWidgetPreview() {
        if (widgetPreview == null) {
            return;
        }
        ViewGroup parent = (ViewGroup) widgetPreview.getParent();
        if (parent != null) {
            parent.removeView(widgetPreview);
        }
        widgetPreview = null;
    }


    /**
     * 开发期自测：跑「两段式」OCR —— 先原图自动分页，没抽到码再用二值+放大+整块分页。
     *
     * <p>和 {@link com.takegai.fastcode.code.OcrFlow#handleResult} 里的兜底逻辑一致，
     * 用来在真机上验证宽扁裁切图能不能救回来。</p>
     */
    private void runOcrPipelineSelftest(final android.graphics.Bitmap bitmap, final long start) {
        com.takegai.fastcode.code.TextOcr.recognizeAsync(host.getApplicationContext(), bitmap,
                new com.takegai.fastcode.code.TextOcr.Callback() {
                    @Override
                    public void onText(String first) {
                        java.util.List<String> codes =
                                com.takegai.fastcode.code.CodeExtractor.extractAll(first);
                        android.util.Log.i("OCRSELFTEST", "pass1 cost="
                                + (System.currentTimeMillis() - start) + "ms codes="
                                + codes.size() + " " + codes);
                        if (!codes.isEmpty()) {
                            return;
                        }
                        final String fallback = first;
                        android.graphics.Bitmap prepared =
                                com.takegai.fastcode.code.TextOcr.prepareForBlock(bitmap);
                        if (prepared == null) {
                            return;
                        }
                        com.takegai.fastcode.code.TextOcr.recognizeAsync(host.getApplicationContext(),
                                prepared, 0, false,
                                com.takegai.fastcode.code.TextOcr.PSM_SINGLE_BLOCK,
                                new com.takegai.fastcode.code.TextOcr.Callback() {
                                    @Override
                                    public void onText(String second) {
                                        java.util.List<String> c2 = com.takegai.fastcode.code
                                                .CodeExtractor.extractAll(second);
                                        android.util.Log.i("OCRSELFTEST", "pass2 cost="
                                                + (System.currentTimeMillis() - start) + "ms codes="
                                                + c2.size() + " " + c2);
                                        android.util.Log.i("OCRSELFTEST", "text2>>>"
                                                + second.replace("\n", " / "));
                                        if (c2.isEmpty()) {
                                            android.util.Log.i("OCRSELFTEST", "text1>>>"
                                                    + fallback.replace("\n", " / "));
                                        }
                                    }

                                    @Override
                                    public void onError(String message) {
                                        android.util.Log.i("OCRSELFTEST", "pass2 error " + message);
                                    }
                                });
                    }

                    @Override
                    public void onError(String message) {
                        android.util.Log.i("OCRSELFTEST", "pass1 error " + message);
                    }
                });
    }


    /** 开发期自测：识别外部私有目录里的一张图，结果写 logcat（tag OCRSELFTEST） */    private void runOcrSelftestIfAsked() {
        Intent intent = host.getIntent();
        final String name = intent == null ? null : intent.getStringExtra("ocr_selftest");
        if (name == null || name.length() == 0) {
            return;
        }
        java.io.File file = new java.io.File(host.getExternalFilesDir(null), name);
        android.graphics.Bitmap bitmap;
        if (intent.getBooleanExtra("ocr_via_flow", false)) {
            // 走真实流程的取样逻辑（inSampleSize + shrink），用来验证分辨率没被压小
            android.graphics.Bitmap decoded;
            try {
                decoded = com.takegai.fastcode.code.OcrFlow.decode(host, android.net.Uri.fromFile(file));
            } catch (Exception e) {
                decoded = null;
            }
            bitmap = decoded;
        } else {
            bitmap = android.graphics.BitmapFactory.decodeFile(file.getAbsolutePath());
        }
        if (bitmap == null) {
            android.util.Log.i("OCRSELFTEST", "decode failed: " + file.getAbsolutePath());
            return;
        }
        final long start = System.currentTimeMillis();
        if (intent.getBooleanExtra("ocr_merge", false)) {
            final android.graphics.Bitmap mergeSrc = bitmap;
            final boolean save = intent.getBooleanExtra("ocr_save", false);
            new Thread(new Runnable() {
                @Override
                public void run() {
                    final com.takegai.fastcode.code.OcrFlow.Result res =
                            com.takegai.fastcode.code.OcrFlow.runPipeline(
                                    host.getApplicationContext(), mergeSrc);
                    final java.util.List<String> cs = res.codes;
                    android.util.Log.i("OCRSELFTEST", "merge cost="
                            + (System.currentTimeMillis() - start) + "ms codes=" + cs.size() + " " + cs);
                    if (save) {
                        // 走一遍真实的入库路径，用来验证「识别完立刻能看见」
                        host.runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                com.takegai.fastcode.code.CodesActions.handleCodes(
                                        host, cs, res.text,
                                        host.getString(R.string.codes_source_ocr), refreshCodes);
                            }
                        });
                    }
                }
            }).start();
            return;
        }
        if (intent.getBooleanExtra("ocr_lines", false)) {
            final android.graphics.Bitmap lineSrc = bitmap;
            new Thread(new Runnable() {
                @Override
                public void run() {
                    final java.util.List<String> refined =
                            com.takegai.fastcode.code.TextOcr.codesFromLines(
                                    host.getApplicationContext(), lineSrc);
                    android.util.Log.i("OCRSELFTEST", "lines cost="
                            + (System.currentTimeMillis() - start) + "ms count="
                            + refined.size() + " " + refined);
                }
            }).start();
            return;
        }
        if (intent.getBooleanExtra("ocr_force2", false)) {
            android.graphics.Bitmap prepared =
                    com.takegai.fastcode.code.TextOcr.prepareForBlock(bitmap);
            com.takegai.fastcode.code.TextOcr.recognizeAsync(host.getApplicationContext(), prepared,
                    0, false, com.takegai.fastcode.code.TextOcr.PSM_SINGLE_BLOCK,
                    new com.takegai.fastcode.code.TextOcr.Callback() {
                        @Override
                        public void onText(String text) {
                            java.util.List<String> codes =
                                    com.takegai.fastcode.code.CodeExtractor.extractAll(text);
                            android.util.Log.i("OCRSELFTEST", "pass2only cost="
                                    + (System.currentTimeMillis() - start) + "ms codes="
                                    + codes.size() + " " + codes);
                            android.util.Log.i("OCRSELFTEST", "text2>>>"
                                    + text.replace("\n", " / "));
                        }

                        @Override
                        public void onError(String message) {
                            android.util.Log.i("OCRSELFTEST", "pass2only error " + message);
                        }
                    });
            return;
        }
        if (intent.getBooleanExtra("ocr_pipeline", false)) {
            runOcrPipelineSelftest(bitmap, start);
            return;
        }
        int boost = intent.getIntExtra("ocr_boost", 0);
        if (boost > 0) {
            // 开发期对照实验：先放大再识别，看小字是否更稳（100 = 不放大）
            android.graphics.Bitmap big = android.graphics.Bitmap.createScaledBitmap(bitmap,
                    bitmap.getWidth() * boost / 100, bitmap.getHeight() * boost / 100, true);
            bitmap.recycle();
            bitmap = big;
        }
        if (intent.getBooleanExtra("ocr_red", false)) {
            // 开发期对照实验：蓝字取件码改用红通道二值，看是否更稳
            android.graphics.Bitmap mono =
                    com.takegai.fastcode.code.TextOcr.redChannel(bitmap);
            if (mono != null) {
                bitmap.recycle();
                bitmap = mono;
            }
        }
        int scale = intent.getIntExtra("ocr_scale", 0);
        boolean digits = intent.getBooleanExtra("ocr_digits", false);
        int psm = intent.getIntExtra("ocr_psm", 0);
        com.takegai.fastcode.code.TextOcr.recognizeAsync(host.getApplicationContext(), bitmap, scale,
                digits, psm,
                new com.takegai.fastcode.code.TextOcr.Callback() {
                    @Override
                    public void onText(String text) {
                        long cost = System.currentTimeMillis() - start;
                        java.util.List<String> codes =
                                com.takegai.fastcode.code.CodeExtractor.extractAll(text);
                        android.util.Log.i("OCRSELFTEST", "cost=" + cost + "ms codes="
                                + codes.size());
                        android.util.Log.i("OCRSELFTEST", "text chars=" + text.length());
                    }

                    @Override
                    public void onError(String message) {
                        android.util.Log.i("OCRSELFTEST", "error " + message);
                    }
                });
    }

    /** 给按钮挂点击；控件在当前档位的布局里可能不存在，这时什么都不做 */
    private void bindClick(int id, View.OnClickListener listener) {
        View view = host.findViewById(id);
        if (view != null) {
            view.setOnClickListener(listener);
        }
    }

    private void bindLongClick(int id, View.OnLongClickListener listener) {
        View view = host.findViewById(id);
        if (view != null) {
            view.setOnLongClickListener(listener);
        }
    }
}
