package com.takegai.fastcode;

/**
 * 编译期的档位分叉点（精简版这一侧）。
 *
 * <p>精简版只保留「我的入口」跳转，所以这里返回的全是抽象类的空实现：
 * {@link HomeFeature} 的每个方法都不做事，{@link SettingsFeature} 只保留
 * {@link SettingsFeature#applyTier()} 那段纯界面裁剪。</p>
 *
 * <p>关键点：本文件与 {@code src/full} 里的同名类互斥，精简版编译时
 * {@code FullHomeFeature} / {@code FullSettingsFeature} 不存在，它们引用的
 * {@code code} / {@code screen} 包也不会被编译进来。取件码、识屏、短信的
 * .class 因此不会出现在精简版的 dex 里——不是隐藏，是根本没有。</p>
 */
public final class FeatureFactory {

    private FeatureFactory() {
    }

    public static HomeFeature home(MainActivity host) {
        return new HomeFeature(host);
    }

    public static SettingsFeature settings(MainActivity host, SettingsPanel panel) {
        return new SettingsFeature(host, panel);
    }
}
