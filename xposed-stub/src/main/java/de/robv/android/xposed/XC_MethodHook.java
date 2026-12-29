package de.robv.android.xposed;

/** 方法 Hook 回调的编译桩；二进制名 XC_MethodHook$MethodHookParam 与真实 API 一致。 */
public abstract class XC_MethodHook {

    protected void beforeHookedMethod(MethodHookParam param) throws Throwable {
    }

    protected void afterHookedMethod(MethodHookParam param) throws Throwable {
    }

    public static final class MethodHookParam {
        public Object[] args;
        public Object thisObject;

        public Object getResult() {
            return null;
        }

        public void setResult(Object result) {
        }

        public Throwable getThrowable() {
            return null;
        }
    }

    public static class Unhook {
    }
}
