package com.takegai.fastcode;

import android.content.Intent;
import android.content.res.Resources;
import android.view.View;

/**
 * 设置页里「读屏取码 / 短信 / 驿站地址簿 / 桌面组件」这几页的接线口。
 *
 * <p>和 {@link HomeFeature} 是同一个理由：精简版不能把
 * {@code code.AddressBook}、{@code screen.ScreenHarvest}、{@code screen.SmsWatchService}
 * 这些类编译进安装包。这一层声明在 {@code src/main}，只有一个空壳；
 * {@code src/full} 的 {@code FullSettingsFeature} 才是真正的实现。</p>
 *
 * <p>入口页的「读屏取码 / 驿站地址簿 / 桌面组件」三行要不要显示，属于纯界面裁剪，
 * 不需要碰功能代码，所以放在本类的 {@link #applyTier()} 里——精简版用的也是它。</p>
 */
public class SettingsFeature {

    protected final MainActivity host;
    protected final SettingsPanel panel;

    public SettingsFeature(MainActivity host, SettingsPanel panel) {
        this.host = host;
        this.panel = panel;
    }

    // ────────────────────────────── 页面绑定与状态刷新 ──────────────────────────────

    /** 构造末尾调用：绑定读屏页、短信四页、驿站页、组件页的全部交互 */
    public void bindPages() {
    }

    /** 「关于」页点「检查更新」：三档共用同一套检查，走网盘下载 */
    public void checkUpdate() {
        com.takegai.fastcode.update.UpdateAgent.check(host, false);
    }

    /** 每次重新显示设置层时把状态重算一遍（授权可能是在系统设置里改的） */
    public void onShown() {
    }

    /**
     * 系统权限对话框关闭。设置页里的开关（比如实时收短信）需要知道用户授没授权。
     */
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
    }

    /**
     * 设置页里发起的系统文件选择器（备份导出 / 恢复）回来了。
     * 精简版没有这条路径，空实现。
     */
    public void onActivityResult(int requestCode, int resultCode, Intent data) {
    }

    /**
     * 切到某页之前。返回 true 表示这页要当场建好内容（地址卡不能空着滑进来），
     * 由本类接住，不再走延迟刷新。
     */
    public boolean onPageEnter(int page) {
        return false;
    }

    /** 切到某页之后刷新那一页的状态（延迟到翻页动画结束再刷） */
    public void onPageShown(int page) {
    }

    /** 换肤之后：二级页里那些「现画」的 View（徽章底色、加号、地址卡）跟着重设 */
    public void applyPageSkin() {
    }

    /** 地址卡重画（换肤后、增删改之后） */
    public void refreshAddressPage() {
    }

    /** 调试入口：直接把地址编辑弹窗摊开 */
    public void openAddressEditor() {
    }

    // ────────────────────────────── 档位裁剪 ──────────────────────────────

    /**
     * 按档位收起入口页与读屏页里不属于当前版本的部分。
     *
     * <p>精简版只留外观 / 关于 / 支持；标准版多一个「读屏取码」，但短信六行
     * （实时接收、手动回补、回补范围、自动记录、检测间隔、后台保活）以及
     * 桌面组件、预设取件点都归专业版。判断一律走 {@link FlavorConfig}。</p>
     */
    public void applyTier() {
        if (!FlavorConfig.hasScreenCapture()) {
            hide(R.id.row_hub_screen);
        }
        if (!FlavorConfig.hasSms()) {
            // 定时记录短信属于专业版，标准版和精简版不显示这个入口
            hide(R.id.row_hub_sms_record);
        }
        if (!FlavorConfig.hasWidget()) {
            hide(R.id.row_hub_widget);
        }
        if (!FlavorConfig.hasAddressBook()) {
            hide(R.id.row_hub_address);
        }
        if (!FlavorConfig.hasBackup()) {
            // 精简版没有取件码数据，也就没有备份可做
            hide(R.id.row_hub_backup);
            hide(R.id.div_hub_other_backup);
        }
        if (!FlavorConfig.hasSms()) {
            // 短信聚合页那几行在 full 源集里，精简版根本没有；
            // 标准版虽然画得出来，但入口已藏、页面 pageAllowed 也不放行，这里再收一道保险。
            panel.hideRows(R.id.row_sms_realtime, R.id.row_auto_capture,
                    R.id.row_sms_auto, R.id.row_keep_alive);
        }
    }

    protected void hide(int id) {
        View view = findViewById(id);
        if (view != null) {
            view.setVisibility(View.GONE);
        }
    }

    // ────────────────────────────── 给实现类用的宿主转发 ──────────────────────────────

    protected View findViewById(int id) {
        return panel.findViewById(id);
    }

    protected String getString(int id) {
        return host.getString(id);
    }

    protected String getString(int id, Object... args) {
        return host.getString(id, args);
    }

    protected Resources getResources() {
        return host.getResources();
    }
}
