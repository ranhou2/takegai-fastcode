package com.takegai.fastcode.screen;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.View;
import android.widget.TextView;

import com.takegai.fastcode.MainActivity;
import com.takegai.fastcode.R;
import com.takegai.fastcode.code.CodeStore;
import com.takegai.fastcode.code.CodesActions;
import com.takegai.fastcode.code.PickupCode;

import java.util.List;
import com.takegai.fastcode.Tokens;
import com.takegai.fastcode.DialogSkin;

/**
 * 「自动识别到取件码」的提示。
 *
 * <p>两条路，按当前状态自动选：</p>
 * <ul>
 *   <li><b>App 就在眼前</b>（首页有焦点）→ 弹一张卡片，显示码和取件点，可以就地复制。
 *       用户刚发完短信、正开着 App 等结果，这条最直观。</li>
 *   <li><b>App 在后台</b> → 用 {@link ScreenToast} 在屏幕上方浮一条横幅。
 *       后台不能随便弹 Activity 对话框（会抢焦点、也会被系统拦），
 *       悬浮窗权限没有时 ScreenToast 自己退回 Toast，不会崩。</li>
 * </ul>
 *
 * <p>只做提示，不负责入库——码在 {@code AutoCapture.feed} 那一步已经存好了。</p>
 */
public final class NewCodeAlert {

    /** 卡片自己收起来，免得用户不在手机前时一直挡着 */
    private static final long AUTO_DISMISS_MS = 15_000L;

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private NewCodeAlert() {
        // 工具类，不允许实例化
    }

    /**
     * @param codes 这次新存下的码（一条或多条）
     */
    public static void show(Context context, List<String> codes) {
        if (context == null || codes == null || codes.isEmpty()) {
            return;
        }
        final Context app = context.getApplicationContext();
        final MainActivity host = MainActivity.alive;
        boolean canDialog = host != null
                && !host.isFinishing()
                && !host.isDestroyed()
                && host.hasWindowFocus();
        if (canDialog) {
            final List<String> copy = new java.util.ArrayList<String>(codes);
            host.runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    showDialog(host, copy);
                }
            });
            return;
        }
        String text = codes.size() == 1
                ? app.getString(R.string.new_code_toast, codes.get(0))
                : app.getString(R.string.new_code_toast_multi, codes.size(),
                        TextUtils.join(" · ", codes));
        ScreenToast.show(app, text, 4500L);
    }

    private static void showDialog(final Activity activity, final List<String> codes) {
        if (activity.isFinishing()) {
            return;
        }
        View content = activity.getLayoutInflater().inflate(R.layout.dialog_new_code, null);
        DialogSkin.apply(activity, content);
        TextView codeView = (TextView) content.findViewById(R.id.dlg_new_code);
        TextView detailView = (TextView) content.findViewById(R.id.dlg_new_detail);

        String joined = TextUtils.join("  ", codes);
        codeView.setText(joined);
        // 多条码挤一行会顶到边，字号跟着收一点
        if (codes.size() > 1) {
            codeView.setTextSize(Tokens.TypeScale.HEADLINE);
            com.takegai.fastcode.M3.applyLineHeight(codeView);
        }
        String detail = detailOf(activity, codes.get(0), codes.size());
        if (detail.length() == 0) {
            detailView.setVisibility(View.GONE);
        } else {
            detailView.setText(detail);
        }

        final AlertDialog dialog = new AlertDialog.Builder(activity)
                .setView(content)
                .create();
        dialog.setCanceledOnTouchOutside(true);

        content.findViewById(R.id.dlg_new_copy).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                CodesActions.copy(activity, TextUtils.join(" ", codes));
                dialog.dismiss();
            }
        });
        content.findViewById(R.id.dlg_new_ok).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dialog.dismiss();
            }
        });

        final Runnable dismiss = new Runnable() {
            @Override
            public void run() {
                try {
                    dialog.dismiss();
                } catch (Throwable ignored) {
                    // 已经关了
                }
            }
        };
        dialog.setOnDismissListener(new android.content.DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(android.content.DialogInterface d) {
                MAIN.removeCallbacks(dismiss);
            }
        });

        if (!com.takegai.fastcode.Dialogs.showCard(activity, dialog, false)) {
            // Activity 在这一瞬间退出了，提示弹不出来也没关系，码已经存下
            return;
        }
        MAIN.removeCallbacks(dismiss);
        MAIN.postDelayed(dismiss, AUTO_DISMISS_MS);
    }

    /** 卡片第二行：快递 · 取件点 · 地址，能拿到多少写多少 */
    private static String detailOf(Context context, String code, int count) {
        PickupCode hit = null;
        for (PickupCode item : CodeStore.all(context)) {
            if (item.code.equalsIgnoreCase(code)) {
                hit = item;
                break;
            }
        }
        StringBuilder sb = new StringBuilder();
        if (count > 1) {
            sb.append(context.getString(R.string.new_code_more, count));
        }
        if (hit != null) {
            if (!TextUtils.isEmpty(hit.courier)) {
                append(sb, hit.courier);
            }
            if (!TextUtils.isEmpty(hit.place)) {
                append(sb, hit.place);
            } else if (!TextUtils.isEmpty(hit.address)) {
                append(sb, hit.address);
            }
        }
        return sb.toString();
    }

    private static void append(StringBuilder sb, String part) {
        if (sb.length() > 0) {
            sb.append(" · ");
        }
        sb.append(part);
    }
}
