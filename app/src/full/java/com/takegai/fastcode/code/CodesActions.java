package com.takegai.fastcode.code;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.takegai.fastcode.Dialogs;
import com.takegai.fastcode.M3;
import com.takegai.fastcode.SettingsPanel;
import com.takegai.fastcode.UiToast;
import com.takegai.fastcode.widget.MaxHeightScrollView;

import com.takegai.fastcode.R;

import java.util.Locale;
import com.takegai.fastcode.DialogSkin;

/**
 * 取件码的几个动作：读剪贴板、弹手动对话框、复制、拼接预览文案。
 *
 * <p>首页的「取件码」区块和独立的取件码页用的是同一套动作，所以抽到这里，
 * 免得两处各写一遍、将来改规则改漏一处。</p>
 */
public final class CodesActions {

    private CodesActions() {
    }

    /** 读剪贴板里的文字，认得就存，认不得就把原文塞进手动对话框 */
    public static void paste(Activity activity, Runnable after) {
        ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
        CharSequence text = null;
        if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip() != null
                && cm.getPrimaryClip().getItemCount() > 0) {
            text = cm.getPrimaryClip().getItemAt(0).coerceToText(activity);
        }
        if (TextUtils.isEmpty(text)) {
            manual(activity, null, after);
            return;
        }
        handleText(activity, text.toString(),
                activity.getString(R.string.codes_source_paste), after);
    }

    /**
     * 已经定好是哪几条码（例如 OCR 三路投票的结果）时走这里：码用传进来的，
     * 快递公司/取件点/单号/地址仍从原文里按气泡归属抽。
     */
    public static void handleCodes(Activity activity, java.util.List<String> codes, String text,
                                   String source, Runnable after) {
        if (codes == null || codes.isEmpty()) {
            handleText(activity, text, source, after);
            return;
        }
        saveAndReport(activity, codes, text, source, after);
    }

    /** 拿到一段文字：认得出就直接存（有几条存几条），认不出就原样放进对话框让用户自己挑 */
    public static void handleText(Activity activity, String text, String source, Runnable after) {
        java.util.List<String> codes = CodeExtractor.extractAll(text);
        if (codes.isEmpty()) {
            manual(activity, text, after);
            return;
        }
        saveAndReport(activity, codes, text, source, after);
    }

    /**
     * 逐条存，然后把「新增几条 / 跳过几条已取」说清楚。
     *
     * <p>以前只要码已经在库里就一律弹「已经在列表里」，于是点了「已取」之后再扫同一条
     * 短信，用户完全看不出是「系统知道这条取过了、故意不记」。现在把两种情况分开说。</p>
     */
    private static void saveAndReport(Activity activity, java.util.List<String> codes,
                                      String text, String source, Runnable after) {
        int fresh = 0;
        int skipped = 0;
        String newCode = "";
        String newLabel = "";
        for (String code : codes) {
            // 一张图里常有几条码，快递公司/取件点各在各的气泡里：先按段落给每条码
            // 找它自己那一段，找不到再用整段文本当兜底
            String scope = blockOf(text, code);
            CodeSaver.Saved saved = CodeSaver.save(activity, code, text, scope, source, false);
            if (saved.isNew()) {
                fresh++;
                newCode = code;
                newLabel = saved.label;
            } else if (saved.isTaken()) {
                skipped++;
            }
        }
        if (fresh == 1) {
            UiToast.show(activity, newLabel.length() == 0
                            ? activity.getString(R.string.codes_saved, newCode)
                            : activity.getString(R.string.codes_saved_label, newCode, newLabel));
        } else if (fresh > 1) {
            UiToast.show(activity, activity.getString(R.string.codes_saved_multi, fresh));
        } else if (skipped >= codes.size()) {
            String msg = skipped > 1
                    ? activity.getString(R.string.codes_taken_skipped_multi, skipped)
                    : activity.getString(R.string.codes_taken_skipped, codes.get(0));
            UiToast.show(activity, msg);
        } else {
            UiToast.show(activity, activity.getString(R.string.codes_exists, codes.get(0)));
        }
        if (after != null) {
            after.run();
        }
    }

    /**
     * 找出这条码所在的那一段（按空行 / 【】标题切块）。多气泡截图里，
     * 「圆通」「妈妈驿站」只该贴给同一气泡里的那条码，不该整段共用。
     */
    private static String blockOf(String text, String code) {
        String needle = code.replace("-", "");
        String[] lines = text.split("\n");
        int hit = -1;
        for (int i = 0; i < lines.length; i++) {
            if (lines[i].replace("-", "").contains(needle)
                    || lines[i].replaceAll("[^0-9A-Za-z]", "").contains(needle)) {
                hit = i;
                break;
            }
        }
        if (hit < 0) {
            return text;
        }
        int from = hit;
        while (from > 0 && !lines[from - 1].trim().isEmpty()) {
            from--;
        }
        int to = hit;
        while (to < lines.length - 1 && !lines[to + 1].trim().isEmpty()) {
            to++;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = from; i <= to; i++) {
            sb.append(lines[i]).append('\n');
        }
        return sb.toString();
    }

    /**
     * 手动添加弹窗：圆角卡片、自绘输入框，底部一行实时识别结果。
     *
     * @param seed 预填内容（从剪贴板或分享进来的原文），可为 null
     */
    public static void manual(final Activity activity, String seed, final Runnable after) {
        View content = activity.getLayoutInflater().inflate(R.layout.dialog_add_code, null);
        DialogSkin.apply(activity, content);
        final EditText input = (EditText) content.findViewById(R.id.dlg_input);
        final TextView preview = (TextView) content.findViewById(R.id.dlg_preview);
        final EditText goodsInput = bindGoods(activity, content);
        if (!TextUtils.isEmpty(seed)) {
            input.setText(seed);
            input.setSelection(input.getText().length());
        }

        final AlertDialog dialog = new AlertDialog.Builder(activity)
                .setView(content)
                .create();
        dialog.setCanceledOnTouchOutside(true);

        content.findViewById(R.id.dlg_save).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String raw = input.getText().toString();
                String code = CodeExtractor.extract(raw);
                if (code == null) {
                    // 认不出就按用户输入的原样存（去空格、转大写），不硬套规则
                    code = CodeExtractor.normalize(raw).trim().toUpperCase(Locale.CHINA);
                    if (code.length() == 0) {
                        UiToast.show(activity, R.string.codes_invalid);
                        return;
                    }
                }
                // 手动敲码是明确「我要记这一条」：哪怕之前已经点过已取，也翻回来重记
                boolean wasTaken = CodeStore.isTaken(activity, code);
                CodeSaver.Saved saved = CodeSaver.save(activity, code, raw, raw,
                        activity.getString(R.string.codes_source_manual), true);
                // 物品是用户自己填的：只在这条记录上写，绝不参与「只补空值」的合并；
                // 顺手收进预设，下次点一下就能选
                String goods = goodsInput == null
                        ? "" : ItemBook.clean(goodsInput.getText().toString());
                if (goods.length() > 0) {
                    CodeStore.setGoods(activity, code, goods);
                    ItemBook.remember(activity, goods);
                }
                dialog.dismiss();
                if (saved.isNew()) {
                    UiToast.show(activity, saved.label.length() == 0
                                    ? activity.getString(R.string.codes_saved, code)
                                    : activity.getString(R.string.codes_saved_label, code, saved.label));
                } else if (wasTaken) {
                    UiToast.show(activity, activity.getString(R.string.codes_revived, code));
                } else {
                    UiToast.show(activity, activity.getString(R.string.codes_exists, code));
                }
                if (after != null) {
                    after.run();
                }
            }
        });
        content.findViewById(R.id.dlg_cancel).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
            }
        });

        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                preview.setText(previewOf(activity, s.toString()));
            }
        });
        preview.setText(previewOf(activity, input.getText().toString()));

        Dialogs.showCard(activity, dialog, true);
    }

    /**
     * 改一条已有记录的码值。
     *
     * <p>为什么需要它：识别不是百分之百准（截图 OCR 会把 34 认成 54，粘贴识别偶尔会
     * 挑错那一段），而码是要拿到驿站扫码枪前面用的，错一位就白跑一趟。以前遇到
     * 认错的码只能删掉重敲，位置和时间都丢了。这里直接改码值，其余信息全保留。</p>
     *
     * <p>输入框里允许直接敲码，也允许粘一整条短信——粘原文时按 {@link CodeExtractor}
     * 再认一次，认不出来就按用户敲的原样存（和「手动添加」一致）。</p>
     */
    public static void edit(final Activity activity, final PickupCode item, final Runnable after) {
        View content = activity.getLayoutInflater().inflate(R.layout.dialog_add_code, null);
        DialogSkin.apply(activity, content);
        final TextView title = (TextView) content.findViewById(R.id.dlg_title);
        final TextView sub = (TextView) content.findViewById(R.id.dlg_sub);
        final EditText input = (EditText) content.findViewById(R.id.dlg_input);
        final TextView preview = (TextView) content.findViewById(R.id.dlg_preview);
        final TextView save = (TextView) content.findViewById(R.id.dlg_save);

        title.setText(R.string.codes_edit_title);
        sub.setText(R.string.codes_edit_sub);
        save.setText(R.string.codes_edit_save);
        input.setText(item.code);
        input.setSelection(input.getText().length());
        // 物品：预填这条记录已经填过的，改 / 清空都以弹窗里的为准
        final EditText goodsInput = bindGoods(activity, content);
        if (goodsInput != null && !TextUtils.isEmpty(item.goods)) {
            goodsInput.setText(item.goods);
            goodsInput.setSelection(goodsInput.getText().length());
        }

        // 预设取件点入口收进编辑弹窗：平时列表里没有标签就不占位
        final TextView pointRow = (TextView) content.findViewById(R.id.dlg_point);
        pointRow.setVisibility(View.VISIBLE);
        final String[] chosenLabel = {item.addrLabel};
        final String[] chosenAddress = {""};
        final boolean[] pointTouched = {false};
        updatePointRow(pointRow, chosenLabel[0]);
        pointRow.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (AddressBook.all(activity).isEmpty()) {
                    UiToast.show(activity, R.string.codes_point_empty);
                    return;
                }
                showPicker(activity, item.code, chosenLabel[0], new PointPick() {
                    @Override
                    public void onPicked(AddressBook.Preset preset) {
                        chosenLabel[0] = preset == null ? "" : preset.label;
                        chosenAddress[0] = preset == null ? "" : preset.address;
                        pointTouched[0] = true;
                        updatePointRow(pointRow, chosenLabel[0]);
                    }
                });
            }
        });

        final AlertDialog dialog = new AlertDialog.Builder(activity)
                .setView(content)
                .create();
        dialog.setCanceledOnTouchOutside(true);

        content.findViewById(R.id.dlg_save).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String raw = input.getText().toString();
                String code = CodeExtractor.extract(raw);
                if (code == null) {
                    // 认不出就当用户直接敲了码值：去空格、转大写，不硬套规则
                    code = CodeExtractor.normalize(raw).trim().toUpperCase(Locale.CHINA);
                }
                if (code.length() == 0) {
                    UiToast.show(activity, R.string.codes_invalid);
                    return;
                }
                String courier = CodeMeta.courier(raw);
                String place = CodeMeta.place(raw);
                String tracking = CodeMeta.tracking(raw);
                String address = CodeMeta.address(raw);
                // 顺手再匹配一次预设地址：当初没认出来的，粘一遍整条短信可能就补上了
                String label = "";
                AddressBook.Match match = AddressBook.resolve(activity, address, raw);
                if (match != null) {
                    label = match.preset.label;
                    if (address.length() == 0) {
                        address = match.preset.address;
                    }
                }
                if (pointTouched[0]) {
                    // 用户在弹窗里手动选过 / 清过，以他的选择为准
                    label = chosenLabel[0];
                    if (!TextUtils.isEmpty(label) && address.length() == 0) {
                        address = chosenAddress[0];
                    }
                }
                boolean same = code.equalsIgnoreCase(item.code);
                // 码没改也可能粘了整条短信进来——这种情况还是要走一遍，
                // 好把当初没认出来的快递公司、驿站补上；只是不弹「已改成」。
                boolean ok = CodeStore.update(activity, item.code, code,
                        courier, place, tracking, address, label);
                if (ok && pointTouched[0]) {
                    // update 的合并只补空值，手动改标签 / 清标签要再强制落一次
                    CodeStore.setAddrLabel(activity, code, label);
                }
                // 物品同理：弹窗里写成什么就是什么，清空也要真的清掉
                String goods = goodsInput == null
                        ? item.goods : ItemBook.clean(goodsInput.getText().toString());
                if (ok && !goods.equals(item.goods)) {
                    CodeStore.setGoods(activity, code, goods);
                }
                if (ok && goods.length() > 0) {
                    ItemBook.remember(activity, goods);
                }
                dialog.dismiss();
                if (!ok) {
                    UiToast.show(activity, R.string.codes_edit_failed);
                } else if (!same) {
                    UiToast.show(activity, activity.getString(R.string.codes_edited, code));
                } else {
                    UiToast.show(activity, R.string.codes_edit_meta_only);
                }
                if (after != null) {
                    after.run();
                }
            }
        });
        content.findViewById(R.id.dlg_cancel).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
            }
        });

        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                preview.setText(previewOf(activity, s.toString()));
            }
        });
        preview.setText(previewOf(activity, input.getText().toString()));

        Dialogs.showCard(activity, dialog, true);
    }

    /** 弹窗底部那行「识别成什么」，没认出来就提示会按原文存 */    public static String previewOf(Activity activity, String raw) {
        if (TextUtils.isEmpty(raw)) {
            return activity.getString(R.string.codes_preview_empty);
        }
        String code = CodeExtractor.extract(raw);
        if (code == null) {
            return activity.getString(R.string.codes_preview_none);
        }
        StringBuilder sb = new StringBuilder();
        sb.append(activity.getString(R.string.codes_preview_code, code));
        String courier = CodeMeta.courier(raw);
        if (!TextUtils.isEmpty(courier)) {
            sb.append(" · ").append(courier);
        }
        String tracking = CodeMeta.tracking(raw);
        if (!TextUtils.isEmpty(tracking)) {
            sb.append(" · ").append(activity.getString(R.string.codes_preview_tracking, tracking));
        }
        String place = CodeMeta.place(raw);
        if (!TextUtils.isEmpty(place)) {
            sb.append("\n").append(activity.getString(R.string.codes_preview_place, place));
        }
        String address = CodeMeta.address(raw);
        if (!TextUtils.isEmpty(address)) {
            AddressBook.Match match = AddressBook.matchAddress(activity, address);
            String shown = match == null ? address : match.preset.label + " · " + address;
            sb.append("\n").append(activity.getString(R.string.codes_preview_address, shown));
        } else {
            AddressBook.Match match = AddressBook.resolve(activity, "", raw);
            if (match != null) {
                // 原文里没有完整地址，但小区名对上了某条预设：提前告诉用户会贴哪个标签
                sb.append("\n").append(activity.getString(R.string.codes_preview_address,
                        match.preset.label + " · " + match.preset.address));
            }
        }
        return sb.toString();
    }

    /** 复制到剪贴板并提示 */
    public static void copy(Activity activity, String code) {
        ClipboardManager cm = (ClipboardManager) activity.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("pickup_code", code));
            UiToast.show(activity, activity.getString(R.string.codes_copied, code));
        }
    }

    /**
     * 点码后面的胶囊改预设：直接落库并刷新。
     *
     * <p>没有标签时行里不占位，添加入口在「右滑 → 编辑」的弹窗里。</p>
     */
    public static void pickPoint(final Activity activity, final PickupCode item,
                                 final Runnable after) {
        if (activity == null || item == null) {
            return;
        }
        showPicker(activity, item.code, item.addrLabel, new PointPick() {
            @Override
            public void onPicked(AddressBook.Preset preset) {
                String label = preset == null ? "" : preset.label;
                CodeStore.setAddrLabel(activity, item.code, label);
                if (TextUtils.isEmpty(label)) {
                    UiToast.show(activity, R.string.codes_point_cleared);
                } else {
                    UiToast.show(activity, activity.getString(R.string.codes_point_picked, label));
                }
                if (after != null) {
                    after.run();
                }
            }
        });
    }

    /** 选择结果回调：只读回选中的预设，写不写由调用方决定（编辑弹窗要等保存） */
    private interface PointPick {
        void onPicked(AddressBook.Preset preset);
    }

    /** 预设选择弹窗；currentLabel 只用来打勾，不会改数据 */
    private static void showPicker(final Activity activity, String code, String currentLabel,
                                   final PointPick pick) {
        View content = activity.getLayoutInflater().inflate(R.layout.dialog_pick_point, null);
        DialogSkin.apply(activity, content);
        TextView sub = (TextView) content.findViewById(R.id.pick_sub);
        sub.setText(activity.getString(R.string.codes_point_pick_sub, code));
        MaxHeightScrollView scroll =
                (MaxHeightScrollView) content.findViewById(R.id.pick_scroll);
        scroll.setMaxHeight(Math.round(
                activity.getResources().getDisplayMetrics().heightPixels * 0.5f));
        final LinearLayout list = (LinearLayout) content.findViewById(R.id.pick_list);
        final AlertDialog dialog = new AlertDialog.Builder(activity)
                .setView(content)
                .create();
        dialog.setCanceledOnTouchOutside(true);

        java.util.List<AddressBook.Preset> presets = AddressBook.all(activity);
        if (presets.isEmpty()) {
            list.addView(infoRow(activity, activity.getString(R.string.codes_point_empty), false));
            list.addView(actionRow(activity, activity.getString(R.string.codes_point_manage),
                    new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            dialog.dismiss();
                            if (activity instanceof com.takegai.fastcode.MainActivity) {
                                ((com.takegai.fastcode.MainActivity) activity)
                                        .showSettings(SettingsPanel.PAGE_ADDRESS, false);
                            }
                        }
                    }));
        } else {
            for (int i = 0; i < presets.size(); i++) {
                final AddressBook.Preset preset = presets.get(i);
                boolean selected = preset.label.equals(currentLabel);
                list.addView(pointRow(activity, preset.label, preset.address, selected,
                        new View.OnClickListener() {
                            @Override
                            public void onClick(View v) {
                                dialog.dismiss();
                                pick.onPicked(preset);
                            }
                        }));
            }
            list.addView(pointRow(activity, activity.getString(R.string.codes_point_none),
                    null, TextUtils.isEmpty(currentLabel), new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            dialog.dismiss();
                            pick.onPicked(null);
                        }
                    }));
        }

        content.findViewById(R.id.pick_cancel).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
            }
        });
        Dialogs.showCard(activity, dialog, false);
    }

    private static void updatePointRow(TextView row, String label) {
        String value = TextUtils.isEmpty(label)
                ? row.getContext().getString(R.string.codes_point_unset) : label;
        row.setText(row.getContext().getString(R.string.codes_edit_point_row, value));
    }

    // ------------------------------------------------------------------ 物品

    /**
     * 弹窗里的「物品」：一个输入框 + 一排预设胶囊。
     *
     * <p>物品是从原文里认不出来的（短信只写「您的快递到了」），只能人自己填。
     * 但每次手敲一遍「生鲜」太烦，所以这里给一排预设：点一下填进去，
     * 新敲的词保存时自动收进预设，长按胶囊可以删。
     *
     * @return 输入框；布局里没有（老布局）时返回 null，调用方按「没有物品字段」处理
     */
    private static EditText bindGoods(final Activity activity, View content) {
        final EditText input = (EditText) content.findViewById(R.id.dlg_goods);
        final LinearLayout chips = (LinearLayout) content.findViewById(R.id.dlg_goods_presets);
        if (input == null || chips == null) {
            return input;
        }
        renderGoodsChips(activity, chips, input);
        input.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                tintGoodsChips(activity, chips, s.toString());
            }
        });
        return input;
    }

    private static void renderGoodsChips(final Activity activity, final LinearLayout chips,
                                         final EditText input) {
        chips.removeAllViews();
        java.util.List<String> presets = ItemBook.all(activity);
        for (int i = 0; i < presets.size(); i++) {
            final String name = presets.get(i);
            final TextView chip = new TextView(activity);
            chip.setText(name);
            chip.setTextSize(13f);
            chip.setTag(name);
            chip.setGravity(android.view.Gravity.CENTER);
            chip.setPadding(dp(activity, 12), dp(activity, 6), dp(activity, 12), dp(activity, 6));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(activity, 6);
            chip.setLayoutParams(lp);
            chip.setClickable(true);
            chip.setFocusable(true);
            chip.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    input.setText(name);
                    input.setSelection(input.getText().length());
                }
            });
            chip.setOnLongClickListener(new View.OnLongClickListener() {
                @Override
                public boolean onLongClick(View v) {
                    ItemBook.remove(activity, name);
                    renderGoodsChips(activity, chips, input);
                    UiToast.show(activity,
                            activity.getString(R.string.codes_goods_preset_removed, name));
                    return true;
                }
            });
            chips.addView(chip);
        }
        tintGoodsChips(activity, chips, input.getText().toString());
    }

    /** 选中的那枚预设换成强调色底，其余是淡淡的 tonal 底 */
    private static void tintGoodsChips(Activity activity, LinearLayout chips, String current) {
        if (chips == null) {
            return;
        }
        String value = ItemBook.clean(current);
        for (int i = 0; i < chips.getChildCount(); i++) {
            View child = chips.getChildAt(i);
            if (!(child instanceof TextView)) {
                continue;
            }
            TextView chip = (TextView) child;
            boolean on = value.length() > 0 && value.equals(chip.getTag());
            android.graphics.drawable.GradientDrawable bg =
                    new android.graphics.drawable.GradientDrawable();
            bg.setColor(M3.color(activity, on ? M3.PRIMARY_CONTAINER : M3.SECONDARY_CONTAINER));
            bg.setCornerRadius(dp(activity, 14));
            chip.setBackground(bg);
            chip.setTextColor(M3.color(activity,
                    on ? M3.ON_PRIMARY_CONTAINER : M3.ON_SECONDARY_CONTAINER));
        }
    }

    /** 一条预设：简称 + 完整地址，选中时铺 tonal 底并打勾 */
    private static View pointRow(Activity activity, String label, String address,
                                 boolean selected, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(activity);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(dp(activity, 14), dp(activity, 10), dp(activity, 14), dp(activity, 10));
        if (selected) {
            row.setBackground(M3.round(activity, M3.SECONDARY_CONTAINER, 16f));
        }

        LinearLayout texts = new LinearLayout(activity);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setLayoutParams(new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView name = new TextView(activity);
        name.setText(label);
        name.setTextSize(15f);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        name.setTextColor(M3.color(activity, M3.ON_SURFACE));
        texts.addView(name);

        if (!TextUtils.isEmpty(address)) {
            TextView addr = new TextView(activity);
            addr.setText(address);
            addr.setTextSize(12f);
            addr.setTextColor(M3.color(activity, M3.ON_SURFACE_VARIANT));
            addr.setSingleLine(true);
            addr.setEllipsize(android.text.TextUtils.TruncateAt.END);
            addr.setPadding(0, dp(activity, 2), 0, 0);
            texts.addView(addr);
        }
        row.addView(texts);

        if (selected) {
            TextView check = new TextView(activity);
            check.setText("✓");
            check.setTextSize(16f);
            check.setTypeface(Typeface.DEFAULT_BOLD);
            check.setTextColor(M3.color(activity, M3.PRIMARY));
            check.setPadding(dp(activity, 8), 0, 0, 0);
            row.addView(check);
        }

        row.setClickable(true);
        row.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(activity, 6);
        row.setLayoutParams(lp);
        return row;
    }

    private static View infoRow(Activity activity, String text, boolean primary) {
        TextView row = new TextView(activity);
        row.setText(text);
        row.setTextSize(14f);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(dp(activity, 14), dp(activity, 14), dp(activity, 14), dp(activity, 14));
        row.setTextColor(M3.color(activity,
                primary ? M3.PRIMARY : M3.ON_SURFACE_VARIANT));
        row.setTypeface(primary ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        row.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return row;
    }

    private static View actionRow(Activity activity, String text, View.OnClickListener click) {
        TextView row = (TextView) infoRow(activity, text, true);
        row.setClickable(true);
        row.setFocusable(true);
        row.setOnClickListener(click);
        row.setBackground(M3.round(activity, M3.PRIMARY_CONTAINER, 16f));
        return row;
    }

    private static int dp(Activity activity, float value) {
        return Math.round(value * activity.getResources().getDisplayMetrics().density);
    }
}
