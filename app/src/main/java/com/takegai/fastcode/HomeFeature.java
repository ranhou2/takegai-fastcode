package com.takegai.fastcode;

import android.content.Intent;

/**
 * 首页上「取件码 / 识别屏幕 / 短信」这一整层的接线口。
 *
 * <p>为什么要这个类：精简版的安装包里不能有取件码、识屏、短信的代码。可这些东西
 * 长在首页上（取件码区块、三个次按钮、读屏按钮、返回键要先关掉取件码层），而首页
 * 本身三个档位共用一份 {@link MainActivity}。如果 MainActivity 直接
 * {@code new CodesPanel(...)}，精简版就必须把 CodesPanel 一起编译进去，
 * 于是 .class 还是进了 dex——那还是「藏」，不是「没有」。</p>
 *
 * <p>所以把这条边界切在这里：</p>
 * <ul>
 *   <li>本类声明在 {@code src/main}，只有空实现，三个档位都编译它；</li>
 *   <li>{@code src/full} 里的 {@code FullHomeFeature} 覆盖全部方法，是真正的功能；</li>
 *   <li>{@code src/lite} 的 {@link FeatureFactory} 直接 new 这个空实现。</li>
 * </ul>
 *
 * <p>MainActivity 只认本类，不认识 {@code FullHomeFeature}，也就不可能把
 * code / screen 包拖进精简版的编译单元。工厂见 {@link FeatureFactory}——
 * 那个类每个档位各有一份，是编译期的分叉点，不需要反射。</p>
 */
public class HomeFeature {

    protected final MainActivity host;

    public HomeFeature(MainActivity host) {
        this.host = host;
    }

    /**
     * onCreate 末尾调用：绑定首页取件码区块、粘贴 / 手动 / 读取短信三个次按钮、
     * 收起展开、以及开发期的 OCR 自测钩子。
     */
    public void bind() {
    }

    /**
     * 冷启动后检查新版本。三档共用这一份实现，检查放在后台线程、
     * 失败静默；发现新版本才弹一张卡。每次启动都查，
     * 由 {@code update.UpdateAgent} 接住。
     */
    public void checkUpdateOnLaunch() {
        com.takegai.fastcode.update.UpdateAgent.check(host, true);
    }

    /** onResume：列表可能变了、授权可能变了、短信监听该跟着开关走 */
    public void onResume() {
    }

    /**
     * 底栏换页：取件码 / 身份码 / 设置。
     *
     * <p>标准版与专业版用它决定「读这一屏」悬浮按钮的去留——那是挂在整个系统上的
     * 无障碍悬浮层，不该压在本应用的底栏上。精简版没有这个层，空实现。</p>
     */
    public void onTabChanged(int page) {
    }

    /** 应用退到后台（包括跳去别的 App）：悬浮层该放出来了，它本来就是给别的 App 用的 */
    public void onLeaveApp() {
    }

    /** 换肤后重设按钮文案与配色（「读屏取码」的三种状态字要跟着新配色走） */
    public void refreshButtons() {
    }

    /** onDestroy：松开对取件码页的引用，别让它攥着已销毁的 Activity */
    public void onDestroy() {
    }

    /**
     * 返回键。取件码层或组件预览开着时由这里先处理。
     *
     * @return true 表示这一下已经消费掉，不要再交给系统
     */
    public boolean onBack() {
        return false;
    }

    /** 打开取件码页；{@code sharedText} 是系统分享过来的原文，可以为空 */
    public void showCodes(String sharedText) {
    }

    /** 分享面板转交：层已经开着就只补数据，没开就新建一层 */
    public void acceptSharedText(String sharedText) {
    }

    /** 首页取件码列表重画（调试广播、后台服务回调都会用） */
    public void refresh() {
    }

    /** 设置层要盖上来之前把取件码层摘掉，两层不叠在一起 */
    public void dismissCodesLayer() {
    }

    /** 图库挑完图回来：解码 → OCR → 抽码入库 */
    public void onActivityResult(int requestCode, int resultCode, Intent data) {
    }

    /** 换了深浅色 / 皮肤：取件码层要按新皮肤重建 */
    public void reapplySkin() {
    }

    /** 设置层滑走之后：列表可能被改过，按钮文案也可能要跟着权限变 */
    public void onSettingsClosed() {
    }

    /** 调试：把取件码桌面组件 inflate 出来盖在首页上截图核对 */
    public void showWidgetPreview(boolean gridOnly) {
    }

    /** 调试：只摊开两个入口组件 */
    public void showEntryWidgetPreview() {
    }

    /** 调试：等价于点一下取件码页标题右边的「清空已取」 */
    public void clearTakenForProbe() {
    }

    /** 开发期自测：intent 里带 {@code ocr_selftest} 时跑一遍识别，结果写 logcat */
    public void runSelfTestIfAsked() {
    }
}
