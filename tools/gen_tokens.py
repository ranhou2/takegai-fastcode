#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""
M3 令牌生成器：tools/m3_tokens.json -> 三份产物

  1. app/src/main/res/values/colors_generated.xml   角色色（明/暗两套）
  2. app/src/main/java/com/takegai/fastcode/Tokens.java  角色数组 + 形状/状态/动效/字阶
  3. dist/m3-palettes.json                          参考色调板（Lab 插值，0..100）

单一真值原则：色值只在 m3_tokens.json 里写一次。改色 -> 重跑本脚本 ->
XML 与 Java 同步更新，永远不会出现「代码里改了一份、drawable 里还是旧的」。
"""
import json
import os
import io
import re

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))

# 角色顺序。必须与 M3.java 里的常量顺序一字不差，否则颜色会串位。
ROLES = [
    ("primary", "primary"), ("onPrimary", "on_primary"),
    ("primaryContainer", "primary_container"), ("onPrimaryContainer", "on_primary_container"),
    ("secondary", "secondary"), ("onSecondary", "on_secondary"),
    ("secondaryContainer", "secondary_container"), ("onSecondaryContainer", "on_secondary_container"),
    ("surface", "surface"), ("surfaceLowest", "surface_lowest"), ("surfaceLow", "surface_low"),
    ("surfaceContainer", "surface_container"), ("surfaceHigh", "surface_high"),
    ("surfaceHighest", "surface_highest"), ("onSurface", "on_surface"),
    ("onSurfaceVariant", "on_surface_variant"), ("outline", "outline"),
    ("outlineVariant", "outline_variant"), ("error", "error"),
    ("inverseSurface", "inverse_surface"), ("inverseOnSurface", "inverse_on_surface"),
    ("inversePrimary", "inverse_primary"), ("surfaceDim", "surface_dim"),
    ("surfaceBright", "surface_bright"), ("onError", "on_error"),
    ("errorContainer", "error_container"), ("onErrorContainer", "on_error_container"),
    ("scrim", "scrim"), ("ripple", "ripple"),
]

JAVA_CONST = ["PRIMARY", "ON_PRIMARY", "PRIMARY_CONTAINER", "ON_PRIMARY_CONTAINER",
              "SECONDARY", "ON_SECONDARY", "SECONDARY_CONTAINER", "ON_SECONDARY_CONTAINER",
              "SURFACE", "SURFACE_LOWEST", "SURFACE_LOW", "SURFACE_CONTAINER",
              "SURFACE_HIGH", "SURFACE_HIGHEST", "ON_SURFACE", "ON_SURFACE_VARIANT",
              "OUTLINE", "OUTLINE_VARIANT", "ERROR", "INVERSE_SURFACE",
              "INVERSE_ON_SURFACE", "INVERSE_PRIMARY", "SURFACE_DIM", "SURFACE_BRIGHT",
              "ON_ERROR", "ERROR_CONTAINER", "ON_ERROR_CONTAINER", "SCRIM", "RIPPLE"]

# ---------------- Lab 插值（只用于参考色调板） ----------------

def _srgb_to_linear(c):
    c = c / 255.0
    return c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4


def _linear_to_srgb(c):
    c = max(0.0, min(1.0, c))
    return 12.92 * c if c <= 0.0031308 else 1.055 * (c ** (1 / 2.4)) - 0.055


def hex_to_lab(value):
    value = value.lstrip("#")
    r, g, b = (int(value[i:i + 2], 16) for i in (0, 2, 4))
    r, g, b = _srgb_to_linear(r), _srgb_to_linear(g), _srgb_to_linear(b)
    x = r * 0.4124 + g * 0.3576 + b * 0.1805
    y = r * 0.2126 + g * 0.7152 + b * 0.0722
    z = r * 0.0193 + g * 0.1192 + b * 0.9505
    x, y, z = x / 0.95047, y / 1.0, z / 1.08883

    def f(t):
        return t ** (1 / 3) if t > 0.008856 else (7.787 * t + 16 / 116)

    fx, fy, fz = f(x), f(y), f(z)
    return 116 * fy - 16, 500 * (fx - fy), 200 * (fy - fz)


def lab_to_hex(lab):
    l, a, b = lab
    fy = (l + 16) / 116
    fx = fy + a / 500
    fz = fy - b / 200

    def inv(t):
        return t ** 3 if t ** 3 > 0.008856 else (t - 16 / 116) / 7.787

    x, y, z = inv(fx) * 0.95047, inv(fy), inv(fz) * 1.08883
    r = x * 3.2406 + y * -1.5372 + z * -0.4986
    g = x * -0.9689 + y * 1.8758 + z * 0.0415
    bb = x * 0.0557 + y * -0.2040 + z * 1.0570
    out = []
    for c in (_linear_to_srgb(r), _linear_to_srgb(g), _linear_to_srgb(bb)):
        out.append(max(0, min(255, round(c * 255))))
    return "#%02X%02X%02X" % tuple(out)


def build_ramp(anchors):
    """anchors: [[tone, "#hex"], ...] -> 101 个 tone 的完整渐变（0 黑 / 100 白）"""
    pts = sorted([(0, hex_to_lab("#000000"))] + [(t, hex_to_lab(h)) for t, h in anchors]
                 + [(100, hex_to_lab("#FFFFFF"))], key=lambda p: p[0])
    ramp = {}
    for i in range(0, 100):
        lo, hi = pts[0], pts[-1]
        for j in range(len(pts) - 1):
            if pts[j][0] <= i <= pts[j + 1][0]:
                lo, hi = pts[j], pts[j + 1]
                break
        span = hi[0] - lo[0]
        k = 0.0 if span == 0 else (i - lo[0]) / span
        ramp[i] = lab_to_hex(tuple(lo[1][n] + (hi[1][n] - lo[1][n]) * k for n in range(3)))
    ramp[100] = "#FFFFFF"
    return ramp


# ---------------- 产物 ----------------

def emit_colors_xml(tokens):
    lines = ['<?xml version="1.0" encoding="utf-8"?>',
             "<!--",
             "  由 tools/gen_tokens.py 从 tools/m3_tokens.json 生成，不要手改。",
             "  角色顺序 = M3.java 常量顺序 = Tokens.java 数组下标。",
             "-->",
             "<resources>"]
    for scheme, prefix in (("light", "m3_"), ("dark", "m3d_")):
        values = tokens["schemes"][scheme]
        lines.append("")
        lines.append("    <!-- %s -->" % ("浅色" if scheme == "light" else "深色"))
        for key, suffix in ROLES:
            lines.append('    <color name="%s%s">%s</color>' % (prefix, suffix, values[key]))
    lines.append("</resources>")
    out = os.path.join(ROOT, "app/src/main/res/values/colors_generated.xml")
    io.open(out, "w", encoding="utf-8", newline="").write("\n".join(lines) + "\n")
    return out


def emit_java(tokens):
    light = tokens["schemes"]["light"]
    dark = tokens["schemes"]["dark"]
    shape = tokens["shape"]
    state = tokens["state"]
    motion = tokens["motion"]
    typ = tokens["type"]

    def arr(values):
        # 6 位十六进制在 Java 里是 0x00RRGGBB = 全透明，必须补 FF；
        # 8 位（带 alpha 的 scrim / ripple）原样保留。
        out = []
        for key, _ in ROLES:
            hexv = values[key].lstrip("#")
            if len(hexv) == 6:
                hexv = "FF" + hexv
            out.append("0x" + hexv.upper())
        return ",\n            ".join(out)

    body = []
    body.append("package com.takegai.fastcode;")
    body.append("")
    body.append("/**")
    body.append(" * M3 令牌层（生成文件，勿手改）。")
    body.append(" *")
    body.append(" * <p>来源：tools/m3_tokens.json，由 tools/gen_tokens.py 生成。</p>")
    body.append(" * <p>三层结构：角色色（LIGHT/DARK）→ 形状 / 状态层 / 动效 / 字阶。</p>")
    body.append(" * <p>数组顺序与 {@link M3} 的角色常量一一对应，两边必须同时改。</p>")
    body.append(" */")
    body.append("public final class Tokens {")
    body.append("")
    body.append("    /** 浅色方案：29 个角色，顺序同 M3 常量 0..28 */")
    body.append("    static final int[] LIGHT = {")
    body.append("            " + arr(light))
    body.append("    };")
    body.append("")
    body.append("    /** 深色方案 */")
    body.append("    static final int[] DARK = {")
    body.append("            " + arr(dark))
    body.append("    };")
    body.append("")
    body.append("    /**")
    body.append("     * 按角色取色。越界退回 on-surface，保证不会取到 0x00000000 的透明色。")
    body.append("     */")
    body.append("    static int role(boolean dark, int role) {")
    body.append("        int[] table = dark ? DARK : LIGHT;")
    body.append("        int index = role < 0 || role >= table.length ? 14 : role;")
    body.append("        return table[index];")
    body.append("    }")
    body.append("")
    body.append("    /** 角色总数：供断言 / 调试用 */")
    body.append("    public static final int ROLE_COUNT = " + str(len(ROLES)) + ";")
    body.append("")
    body.append("    /** 形状刻度（dp）：M3 shape scale */")
    body.append("    public static final class Shape {")
    body.append("        public static final float EXTRA_SMALL = %sf;" % shape["extraSmall"])
    body.append("        public static final float SMALL = %sf;" % shape["small"])
    body.append("        public static final float MEDIUM = %sf;" % shape["medium"])
    body.append("        public static final float LARGE = %sf;" % shape["large"])
    body.append("        public static final float EXTRA_LARGE = %sf;" % shape["extraLarge"])
    body.append("        public static final float FULL = 999f;")
    app_shape = tokens.get("appShape", {})
    if app_shape:
        body.append("")
        body.append("        // —— 应用语义档：散落在 drawable/Java 的半径值收口到这里，数值沿用现状 ——")
        for key, spec in app_shape.items():
            const = re.sub(r"([A-Z])", r"_\1", key).upper()
            body.append("        /** %s */" % spec["use"])
            body.append("        public static final float %s = %sf;" % (const, spec["dp"]))
    body.append("        private Shape() { }")
    body.append("    }")
    body.append("")
    press = tokens.get("mochiPress", {})
    if press:
        body.append("    /**")
        body.append("     * 按钮按压手感：取自 mochi-compose 0.3.0（MochiButtonDefaults / MochiGlowDefaults），")
        body.append("     * 由 MochiPress 用原生 View 复刻。response 为弹簧响应时间（秒），damping 为阻尼比。")
        body.append("     */")
        body.append("    public static final class MochiPress {")
        for key, val in press.items():
            if key == "note":
                continue
            const = re.sub(r"([A-Z])", r"_\1", key).upper()
            body.append("        public static final float %s = %sf;" % (const, val))
        body.append("        private MochiPress() { }")
        body.append("    }")
        body.append("")

    # —— mochi 的滑块 / 开关 / 液态玻璃：同一套「camelCase -> SNAKE 常量」规则 ——
    for section, cls, doc in (
        ("mochiSlider", "MochiSlider",
         ("滑块手感：取自 mochi-compose 0.3.0（MochiSliderDefaults），",
          "由 MochiSlider 用原生 View 复刻。长度单位 dp，比例单位 1。")),
        ("mochiSwitch", "MochiSwitch",
         ("开关手感：取自 mochi-compose 0.3.0（MochiSwitch），",
          "由 M3Switch 用原生 View 复刻。长度单位 dp，比例单位 1。")),
        ("glass", "Glass",
         ("液态玻璃材质：mochi 的 MochiGlass 材质层原生复刻。",
          "AGSL 着色器不可用时，折射用「放大背景切片」近似。")),
        ("bezel", "Bezel",
         ("倒角光学：贴边高度剖面（圆弧截面）驱动的双瓣法线高光 + 三通道色散。",
          "参数取自 QWEA0/Liquid-Glass-Android 的逆幂剖面与 styropyr0/Prismal 的",
          "circular-arc height field；角度单位度，其余为 px / 比例。")),
        ("lens", "Lens",
         ("背景折射：移植 Kyant0/AndroidLiquidGlass 的圆角矩形折射着色器。",
          "玻璃主体就是被折射的背景，只在上面叠一层极淡的染色与法线高光。")),
        ("mochiMotion", "MochiMotion",
         ("编排档位：mochi-compose 0.3.0 MochiMotionTokens，库里所有开关/位移/显影从这几档挑。",
          "同一次变化的参与者用同一档，才会同时起步同时停。透明度不跟弹簧。")),
        ("dock", "Dock",
         ("选项行的药丸：移植 fl_clash 的 navigation_dock.dart（iOS 26 tab bar）。",
          "按下抬起并长大、移动时拉长刹车时压扁、药丸下的内容染色放大、",
          "松手按速度飞向下一项。时间单位秒，长度单位 dp。")),
        ("segmented", "Segmented",
         ("分段控件：轨道 4dp 留白 + 玻璃药丸指示器，可点可按可拖。",
          "药丸的弹簧手感与 mochi 的滑块/开关同源（二阶弹簧）。")),
        ("frost", "Frost",
         ("毛玻璃（参考 chrisbanes/haze）：背景真实模糊 + surface 染色 + 细噪点。",
          "磨砂态用它；液态态用 lens / bezel。")),
    ):
        spec = tokens.get(section, {})
        if not spec:
            continue
        body.append("    /**")
        for line in doc:
            body.append("     * " + line)
        body.append("     */")
        body.append("    public static final class %s {" % cls)
        for key, val in spec.items():
            if key == "note":
                continue
            const = re.sub(r"([A-Z])", r"_\1", key).upper()
            body.append("        public static final float %s = %sf;" % (const, val))
        body.append("        private %s() { }" % cls)
        body.append("    }")
        body.append("")
    body.append("    /** 状态层不透明度：官方 spec 的 hover/focus/pressed/dragged 比例 */")
    body.append("    public static final class State {")
    body.append("        public static final float HOVER = %sf;" % state["hover"])
    body.append("        public static final float FOCUS = %sf;" % state["focus"])
    body.append("        public static final float PRESSED = %sf;" % state["pressed"])
    body.append("        public static final float DRAGGED = %sf;" % state["dragged"])
    body.append("        public static final float DISABLED_CONTAINER = %sf;" % state["disabledContainer"])
    body.append("        public static final float DISABLED_CONTENT = %sf;" % state["disabledContent"])
    body.append("        private State() { }")
    body.append("    }")
    body.append("")
    body.append("    /** 动效时长（ms）：M3 duration tokens */")
    body.append("    public static final class Motion {")
    for k in ("short1", "short2", "short3", "short4", "medium1", "medium2",
              "medium3", "medium4", "long1", "long2"):
        body.append("        public static final int %s = %d;" % (k.upper(), motion[k]))
    app_motion = tokens.get("appMotion", {})
    if app_motion:
        body.append("")
        body.append("        // —— 应用语义档：每个值都吸附在上面的官方刻度上 ——")
        for key, spec in app_motion.items():
            const = re.sub(r"([A-Z])", r"_\1", key).upper()
            body.append("        /** %s */" % spec["use"])
            body.append("        public static final int %s = %d;" % (const, spec["ms"]))
    body.append("        private Motion() { }")
    body.append("    }")
    body.append("")
    body.append("    /** 字阶（sp）：M3 type scale，只收本应用会用到的档位 */")
    body.append("    public static final class Type {")
    TYPE_NAMES = {
        "displayLarge": "DISPLAY_LARGE", "displayMedium": "DISPLAY_MEDIUM",
        "displaySmall": "DISPLAY_SMALL", "headlineLarge": "HEADLINE_LARGE",
        "headlineMedium": "HEADLINE_MEDIUM", "headlineSmall": "HEADLINE_SMALL",
        "titleLarge": "TITLE_LARGE", "titleMedium": "TITLE_MEDIUM",
        "titleSmall": "TITLE_SMALL", "bodyLarge": "BODY_LARGE",
        "bodyMedium": "BODY_MEDIUM", "bodySmall": "BODY_SMALL",
        "labelLarge": "LABEL_LARGE", "labelMedium": "LABEL_MEDIUM",
        "labelSmall": "LABEL_SMALL",
    }
    for k, const in TYPE_NAMES.items():
        body.append("        public static final float %s = %sf;" % (const, typ[k]))
    body.append("        private Type() { }")
    body.append("    }")
    body.append("")
    body.append("    /**")
    body.append("     * 应用字阶（sp）：布局用 @dimen/ts_xxx，代码用 Tokens.TypeScale.XXX。")
    body.append("     * 比官方 15 档少一半，但每一档都对应真实语义；改字号只改 json。")
    body.append("     */")
    body.append("    public static final class TypeScale {")
    for key, spec in tokens["typeScale"].items():
        body.append("        public static final float %s = %sf;" % (key.upper(), spec["size"]))
    body.append("        private TypeScale() { }")
    body.append("    }")
    body.append("")
    body.append("")
    body.append("    private Tokens() { }")
    body.append("}")
    out = os.path.join(ROOT, "app/src/main/java/com/takegai/fastcode/Tokens.java")
    io.open(out, "w", encoding="utf-8", newline="").write("\n".join(body) + "\n")
    return out


def emit_dimens(tokens):
    """应用字阶 + 应用圆角档 -> res/values/dimens.xml。

    字阶：typeScale 是「本应用实际落地的档位」，每一项都能对回官方某一档或
    两档之间的补位（section=18 补 16/22 之间的空档）。布局用 @dimen/ts_xxx，
    Java 用 Tokens.TypeScale.XXX。

    圆角：appShape 把散落在 drawable/Java 的半径收成语义档，drawable XML 用
    @dimen/radius_xxx，Java 用 Tokens.Shape.XXX，两者同源于 m3_tokens.json。
    桌面小组件（RemoteViews）按组件尺寸锁死尺寸，不在此列。
    """
    scale = tokens["typeScale"]
    shape = tokens["shape"]
    app_shape = tokens.get("appShape", {})
    lines = ['<?xml version="1.0" encoding="utf-8"?>',
             "<!--",
             "  由 tools/gen_tokens.py 从 tools/m3_tokens.json 生成，不要手改。",
             "  字号：布局 android:textSize=\"@dimen/ts_xxx\"；Java Tokens.TypeScale.XXX。",
             "  圆角：drawable android:radius=\"@dimen/radius_xxx\"；Java Tokens.Shape.XXX。",
             "  桌面小组件（RemoteViews）按组件尺寸锁死，不在此列。",
             "-->",
             "<resources>"]
    for key, spec in scale.items():
        lines.append('    <!-- %s -->' % spec["note"])
        lines.append('    <dimen name="ts_%s">%ssp</dimen>' % (key, spec["size"]))
        if spec.get("line"):
            lines.append('    <dimen name="ts_line_%s">%ssp</dimen>' % (key, spec["line"]))
    lines.append("")
    lines.append("    <!-- 官方形状刻度：整表输出，业务实际只用到其中几档；"
                 "没用到的保留作刻度对照（Lint 报 unused 属正常） -->")
    for key in ("extraSmall", "small", "medium", "large", "extraLarge"):
        lines.append('    <dimen name="radius_%s">%sdp</dimen>' % (key, shape[key]))
    lines.append('    <dimen name="radius_full">%sdp</dimen>' % shape["full"])
    if app_shape:
        lines.append("")
        lines.append("    <!-- 应用圆角档：数值沿用现状，只为消除散落的硬编码 -->")
        for key, spec in app_shape.items():
            lines.append('    <!-- %s -->' % spec["use"])
            lines.append('    <dimen name="radius_%s">%sdp</dimen>' % (key, spec["dp"]))
    lines.append("</resources>")
    out = os.path.join(ROOT, "app/src/main/res/values/dimens.xml")
    io.open(out, "w", encoding="utf-8", newline="").write("\n".join(lines) + "\n")
    return out


ANIM_DIR = os.path.join(ROOT, "app/src/main/res/anim")

ANIM_TEMPLATES = {
    "dialog_in": """<?xml version="1.0" encoding="utf-8"?>
<!--
  弹窗出现：从 94% 放大到 100%，同时淡入。

  缩放中心放在窗口正中（50%/50%），不是底部——这个应用里的弹窗是居中的卡片，
  从中心长出来最自然；从底部弹会让人以为还有一层抽屉要滑。

  由 tools/gen_tokens.py 生成，时长来自 m3_tokens.json 的 appMotion，不要手改。
-->
<set xmlns:android="http://schemas.android.com/apk/res/android"
    android:interpolator="@interpolator/m3_emphasized_in"
    android:shareInterpolator="true">
    <scale
        android:duration="@DIALOGIN@"
        android:fromXScale="0.94"
        android:fromYScale="0.94"
        android:pivotX="50%"
        android:pivotY="50%"
        android:toXScale="1"
        android:toYScale="1" />
    <alpha
        android:duration="@FADESMALL@"
        android:fromAlpha="0"
        android:toAlpha="1" />
</set>
""",
    "dialog_out": """<?xml version="1.0" encoding="utf-8"?>
<!--
  弹窗消失：比出现快，缩到 97% 淡出。
  退场比进场快是常识——关闭这个动作用户已经确认过了，不该再等。

  由 tools/gen_tokens.py 生成，时长来自 m3_tokens.json 的 appMotion，不要手改。
-->
<set xmlns:android="http://schemas.android.com/apk/res/android"
    android:interpolator="@interpolator/m3_emphasized_out"
    android:shareInterpolator="true">
    <scale
        android:duration="@DIALOGOUT@"
        android:fromXScale="1"
        android:fromYScale="1"
        android:pivotX="50%"
        android:pivotY="50%"
        android:toXScale="0.97"
        android:toYScale="0.97" />
    <alpha
        android:duration="@DIALOGOUT@"
        android:fromAlpha="1"
        android:toAlpha="0" />
</set>
""",
    "nav_in": """<?xml version="1.0" encoding="utf-8"?>
<!--
  进入下一个界面：新页从右侧 14% 处推到原位。

  只走 14% 而不是整屏，是因为这个应用里最远的跳转也只是「首页 → 设置」，
  整屏横移在这个距离上显得太用力；14% 已经足够让眼睛读出「往里进了一层」。

  写法上刻意和系统 @android:anim/slide_in_left 保持一致：<set> 包一层、
  插值器用 decelerate。裸的 <translate> 当根节点在这种窗口动画里会被当成
  「没有位移」，实测表现就是硬切——踩过一次，不再踩。

  这里不做透明度：窗口动画和页内翻页可能同时发生（比如从桌面深链直接进某个
  二级页），两层都半透明会叠出「两个页面糊在一起」的重影。位移已经能说清方向。

  由 tools/gen_tokens.py 生成，时长来自 m3_tokens.json 的 appMotion，不要手改。
-->
<set xmlns:android="http://schemas.android.com/apk/res/android"
    android:interpolator="@interpolator/m3_emphasized_in">
    <translate
        android:duration="@NAVIN@"
        android:fromXDelta="14%p"
        android:toXDelta="0" />
</set>
""",
    "nav_out": """<?xml version="1.0" encoding="utf-8"?>
<!--
  被压在下面的那一页：向左退 6%。
  位移是给上面那页让出「纵深」的，不退出屏幕——退太多左侧会露出桌面
  （两层之间出现一条缝），所以只走 6%。

  由 tools/gen_tokens.py 生成，时长来自 m3_tokens.json 的 appMotion，不要手改。
-->
<set xmlns:android="http://schemas.android.com/apk/res/android"
    android:interpolator="@interpolator/m3_emphasized_in">
    <translate
        android:duration="@NAVIN@"
        android:fromXDelta="0"
        android:toXDelta="-6%p" />
</set>
""",
    "nav_back_in": """<?xml version="1.0" encoding="utf-8"?>
<!--
  返回：下面那页从 -6% 回到原位，和 nav_out 正好反向。
  时间比进入短一点，返回的心理预期是「快一点退回去」。

  由 tools/gen_tokens.py 生成，时长来自 m3_tokens.json 的 appMotion，不要手改。
-->
<set xmlns:android="http://schemas.android.com/apk/res/android"
    android:interpolator="@interpolator/m3_emphasized_in">
    <translate
        android:duration="@NAVBACK@"
        android:fromXDelta="-6%p"
        android:toXDelta="0" />
</set>
""",
    "nav_back_out": """<?xml version="1.0" encoding="utf-8"?>
<!--
  返回时当前页往右退出：只走 20%。配合后面那页的 -6% → 0，
  右侧 94%~100%% 那段始终有当前页盖着，不会漏出桌面。

  由 tools/gen_tokens.py 生成，时长来自 m3_tokens.json 的 appMotion，不要手改。
-->
<set xmlns:android="http://schemas.android.com/apk/res/android"
    android:interpolator="@interpolator/m3_emphasized_out">
    <translate
        android:duration="@NAVBACK@"
        android:fromXDelta="0"
        android:toXDelta="20%p" />
</set>
""",
}


def emit_anims(tokens):
    """appMotion -> res/anim/*.xml。窗口动画是静态 XML 读不到 Java 常量，
    干脆整个文件由生成器产出，时长照样只有一个真值。"""
    app = tokens["appMotion"]
    vals = {k.upper(): str(spec["ms"]) for k, spec in app.items()}
    written = []
    for name, tpl in ANIM_TEMPLATES.items():
        out = os.path.join(ANIM_DIR, name + ".xml")
        text = tpl
        for key, ms in vals.items():
            text = text.replace("@" + key + "@", ms)
        if re.search(r"@[A-Z][A-Z_]+@", text):
            raise SystemExit("anim %s 有未替换的占位符" % name)
        io.open(out, "w", encoding="utf-8", newline="").write(text)
        written.append(out)
    return written


INTERPOLATOR_DIR = os.path.join(ROOT, "app/src/main/res/interpolator")

# M3 官方 easing，与 UiMotion 里 Java 侧的两个 PathInterpolator 同源同值：
#   emphasized            (0.2, 0, 0, 1)     一切出现的动作
#   emphasized-accelerate (0.3, 0, 0.8, 0.15) 一切消失的动作
INTERPOLATOR_TEMPLATES = {
    "m3_emphasized_in": """<?xml version="1.0" encoding="utf-8"?>
<!--
  M3 emphasized easing：起步快、收尾长。
  由 tools/gen_tokens.py 生成，与 UiMotion.in() 同源，不要手改。
-->
<pathInterpolator xmlns:android="http://schemas.android.com/apk/res/android"
    android:pathData="M 0,0 C 0.2,0 0,1 1,1" />
""",
    "m3_emphasized_out": """<?xml version="1.0" encoding="utf-8"?>
<!--
  M3 emphasized-accelerate：越退越快。
  由 tools/gen_tokens.py 生成，与 UiMotion.out() 同源，不要手改。
-->
<pathInterpolator xmlns:android="http://schemas.android.com/apk/res/android"
    android:pathData="M 0,0 C 0.3,0 0.8,0.15 1,1" />
""",
}


def emit_interpolators(tokens):
    written = []
    for name, tpl in INTERPOLATOR_TEMPLATES.items():
        out = os.path.join(INTERPOLATOR_DIR, name + ".xml")
        io.open(out, "w", encoding="utf-8", newline="").write(tpl)
        written.append(out)
    return written


def emit_palettes(tokens):
    palettes = {}
    for name, anchors in tokens["palettes"].items():
        ramp = build_ramp(anchors)
        palettes[name] = {str(t): ramp[t] for t in range(0, 101, 5)}
    doc = {
        "meta": tokens["meta"],
        "note": "参考色调板：由 anchors 在 CIELAB 空间插值到 0..100。运行时不用，供新组件取中间色调。",
        "palettes": palettes,
    }
    out = os.path.join(ROOT, "dist/m3-palettes.json")
    io.open(out, "w", encoding="utf-8", newline="").write(
        json.dumps(doc, ensure_ascii=False, indent=2) + "\n")
    return out


def main():
    with io.open(os.path.join(ROOT, "tools/m3_tokens.json"), encoding="utf-8") as f:
        tokens = json.load(f)
    missing = [key for key, _ in ROLES
               if key not in tokens["schemes"]["light"] or key not in tokens["schemes"]["dark"]]
    if missing:
        raise SystemExit("角色缺失: %s" % missing)
    for path in (emit_colors_xml(tokens), emit_java(tokens),
                 emit_dimens(tokens), emit_palettes(tokens)):
        print("wrote", os.path.relpath(path, ROOT))
    for path in emit_anims(tokens):
        print("wrote", os.path.relpath(path, ROOT))
    for path in emit_interpolators(tokens):
        print("wrote", os.path.relpath(path, ROOT))


if __name__ == "__main__":
    main()
