package com.takegai.fastcode;

/**
 * 编译期的档位分叉点（标准版 / 专业版这一侧）。
 *
 * <p>这个类在两个源集里各有一份同名实现：{@code src/full} 返回真正的功能层，
 * {@code src/lite} 返回抽象类的空实现。首页与设置页只调这里，
 * 不 import 任何具体实现类——于是精简版编译时，{@code FullHomeFeature} /
 * {@code FullSettingsFeature} 以及它们引用的 code / screen 包根本不在编译单元里，
 * 也就不会出现在 dex 中。</p>
 *
 * <p>用两份同名源文件而不是反射：编译期就能定下来，混淆、启动速度、
 * 代码可读性都不受影响。</p>
 */
public final class FeatureFactory {

    private FeatureFactory() {
    }

    public static HomeFeature home(MainActivity host) {
        return new FullHomeFeature(host);
    }

    public static SettingsFeature settings(MainActivity host, SettingsPanel panel) {
        return new FullSettingsFeature(host, panel);
    }
}
