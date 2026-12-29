# 取件快码 —— 混淆规则
#
# 项目开 R8 只为裁体积（release minifyEnabled true），关闭了 shrinkResources：
# 桌面小组件用 getIdentifier("widget_code_" + i) 动态找资源，资源裁剪有误删风险。
# 下面 keep 的都是「代码里看不见的入口」：反射按字符串找的类、JNI 按命名绑定的类。
#
# 四大组件（Activity / Receiver / AppWidgetProvider / Service）由 AGP 的默认规则
# 自动 keep（已在 mapping.txt 里核对：widget.*Provider、screen.* 均为原名），不用手写。

# Shizuku：ShizukuShell 里 Class.forName("rikka.shizuku.Shizuku")
# + getMethod / getDeclaredMethod("requireService")，类名和方法名都不能改。
# moe.shizuku.** 是 Shizuku 的 AIDL 接口 / Parcel 协议类，DESCRIPTOR 字符串必须
# 保持原包名：R8 一重命名，checkSelfPermission 和 newProcess 都会因
# "Binder invocation to an incorrect interface" 失败，表现就是一直「待授权」、
# 读屏用不了。整个包一起 keep，别只 keep rikka。
-keep class rikka.shizuku.** { *; }
-dontwarn rikka.shizuku.**
-keep class moe.shizuku.** { *; }
-dontwarn moe.shizuku.**

# 屏幕识别宿主：FullHomeFeature 里 Class.forName("...screen.ScreenHost")
# + getMethod("setOverlaySuppressed")
-keep class com.takegai.fastcode.screen.** { *; }
-dontwarn com.takegai.fastcode.screen.**

# Tesseract：JNI 按 Java_com_googlecode_tesseract_android_... 命名绑定
-keep class com.googlecode.tesseract.** { *; }
-dontwarn com.googlecode.tesseract.**

# ONNX Runtime：JNI 同样按 Java_ai_onnxruntime_... 命名绑定
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**
