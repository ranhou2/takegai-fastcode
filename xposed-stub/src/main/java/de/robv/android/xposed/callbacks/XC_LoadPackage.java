package de.robv.android.xposed.callbacks;

/** 加载包回调的编译桩；字段名与真实 API 一致，运行期按字段名解析。 */
public abstract class XC_LoadPackage {

    public static class LoadPackageParam {
        public String packageName;
        public String processName;
        public ClassLoader classLoader;
        public boolean isFirstApplication;
    }
}
