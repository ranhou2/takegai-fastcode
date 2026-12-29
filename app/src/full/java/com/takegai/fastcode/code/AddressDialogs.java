package com.takegai.fastcode.code;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;

import com.takegai.fastcode.Dialogs;
import com.takegai.fastcode.UiToast;

import com.takegai.fastcode.R;
import com.takegai.fastcode.DialogSkin;

/**
 * 预设地址的编辑弹窗。
 *
 * <p>设置页「添加 / 修改」和取件码页「设为预设地址」共用这一份，
 * 免得两个入口各写一遍、将来校验规则改漏一处。</p>
 */
public final class AddressDialogs {

    private AddressDialogs() {
    }

    /**
     * 打开编辑弹窗。
     *
     * @param preset      要改的那条；为 null 表示新增
     * @param seedAddress 新增时预填的地址（从取件码记录里带过来），可为 null
     * @param after       保存成功后回调（刷新列表用），可为 null
     */
    public static void editor(final Activity activity, final AddressBook.Preset preset,
                              String seedAddress, final Runnable after) {
        View content = activity.getLayoutInflater().inflate(R.layout.dialog_address, null);
        DialogSkin.apply(activity, content);
        final TextView title = (TextView) content.findViewById(R.id.addr_title);
        final TextView sub = (TextView) content.findViewById(R.id.addr_sub);
        final EditText labelInput = (EditText) content.findViewById(R.id.addr_label_input);
        final EditText addrInput = (EditText) content.findViewById(R.id.addr_input);
        final TextView save = (TextView) content.findViewById(R.id.addr_save);

        if (preset == null) {
            title.setText(R.string.address_dialog_title);
            sub.setText(R.string.address_dialog_sub);
            String seed = seedAddress == null ? "" : seedAddress.trim();
            if (seed.length() > 0) {
                addrInput.setText(seed);
                addrInput.setSelection(addrInput.getText().length());
                labelInput.setText(guessLabel(seed));
                labelInput.setSelection(labelInput.getText().length());
            }
        } else {
            title.setText(R.string.address_dialog_title_edit);
            sub.setText(R.string.address_dialog_sub_edit);
            labelInput.setText(preset.label);
            addrInput.setText(preset.address);
            addrInput.setSelection(addrInput.getText().length());
            save.setText(R.string.codes_edit_save);
        }

        final AlertDialog dialog = new AlertDialog.Builder(activity)
                .setView(content)
                .create();
        dialog.setCanceledOnTouchOutside(true);

        save.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String label = labelInput.getText().toString().trim();
                String address = addrInput.getText().toString().trim();
                if (address.length() < 4) {
                    UiToast.show(activity, R.string.address_invalid);
                    return;
                }
                if (preset == null) {
                    AddressBook.add(activity, label, address);
                } else {
                    AddressBook.update(activity, preset.id, label, address);
                }
                dialog.dismiss();
                boolean vague = AddressBook.isVague(address);
                if (vague) {
                    UiToast.showLong(activity, R.string.address_saved_vague);
                } else {
                    UiToast.show(activity, R.string.address_saved);
                }
                if (after != null) {
                    after.run();
                }
            }
        });
        content.findViewById(R.id.addr_cancel).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
            }
        });

        // 内容视图自己带玻璃（DialogSkin.apply），窗口走 showCard 的透明卡规范
        Dialogs.showCard(activity, dialog, true);
    }

    /** 删除一条预设：先问一句，免得点错 */
    public static void confirmDelete(final Activity activity, final AddressBook.Preset preset,
                                     final Runnable after) {
        if (preset == null) {
            return;
        }
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.address_delete_title)
                .setMessage(activity.getString(R.string.address_delete_message,
                        preset.label, preset.address))
                .setNegativeButton(R.string.codes_cancel, null)
                .setPositiveButton(R.string.address_delete, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int which) {
                        AddressBook.remove(activity, preset.id);
                        if (after != null) {
                            after.run();
                        }
                    }
                })
                .create();
        Dialogs.show(activity, dialog);
    }

    /**
     * 猜一个标签，省得用户每次都从空白开始敲。
     *
     * <p>只看关键词，猜错也无所谓——输入框里是可选中的文本，改一个词就行。</p>
     */
    public static String guessLabel(String address) {
        String text = address == null ? "" : address;
        if (containsAny(text, "公司", "大厦", "写字楼", "产业园", "科技园", "创业园", "办公")) {
            return "公司";
        }
        if (containsAny(text, "大学", "学院", "学校", "校区", "高中", "中学", "小学", "宿舍")) {
            return "学校";
        }
        if (containsAny(text, "父母", "爸妈", "老家", "爷爷", "奶奶", "外公", "外婆")) {
            return "老家";
        }
        return "家";
    }

    private static boolean containsAny(String text, String... keys) {
        for (int i = 0; i < keys.length; i++) {
            if (text.contains(keys[i])) {
                return true;
            }
        }
        return false;
    }
}
