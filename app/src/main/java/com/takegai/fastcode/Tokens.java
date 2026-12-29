package com.takegai.fastcode;

/**
 * M3 令牌层（生成文件，勿手改）。
 *
 * <p>来源：tools/m3_tokens.json，由 tools/gen_tokens.py 生成。</p>
 * <p>三层结构：角色色（LIGHT/DARK）→ 形状 / 状态层 / 动效 / 字阶。</p>
 * <p>数组顺序与 {@link M3} 的角色常量一一对应，两边必须同时改。</p>
 */
public final class Tokens {

    /** 浅色方案：29 个角色，顺序同 M3 常量 0..28 */
    static final int[] LIGHT = {
            0xFF1E88FF,
            0xFFFFFFFF,
            0xFFE4F1FE,
            0xFF0B4292,
            0xFF4F5D78,
            0xFFFFFFFF,
            0xFFF1F3F9,
            0xFF3D4356,
            0xFFEFF1F8,
            0xFFFFFFFF,
            0xFFFFFFFF,
            0xFFE8EBF4,
            0xFFE1E5F0,
            0xFFD9DEE9,
            0xFF171A24,
            0xFF8A90A0,
            0xFF9AA0B0,
            0xFFE3E6EF,
            0xFFBA1A1A,
            0xFF2A3240,
            0xFFF2F4F8,
            0xFFAEC6FF,
            0xFFDCE1EC,
            0xFFFFFFFF,
            0xFFFFFFFF,
            0xFFFFDAD6,
            0xFF410002,
            0x66000000,
            0x1F1E88FF
    };

    /** 深色方案 */
    static final int[] DARK = {
            0xFFAEC6FF,
            0xFF0B2C63,
            0xFF2A4C7E,
            0xFFDCE7FF,
            0xFFB9C4DA,
            0xFF1E2A40,
            0xFF2A3346,
            0xFFDCE3F2,
            0xFF0E1117,
            0xFF0A0D12,
            0xFF161B23,
            0xFF1C222C,
            0xFF232A36,
            0xFF2A3240,
            0xFFE6EAF2,
            0xFFA8B0C0,
            0xFF8A93A5,
            0xFF2A3140,
            0xFFFFB4AB,
            0xFFE6EAF2,
            0xFF2A3240,
            0xFF2F6FE4,
            0xFF0E1117,
            0xFF2A3240,
            0xFF690005,
            0xFF93000A,
            0xFFFFDAD6,
            0x66000000,
            0x24FFFFFF
    };

    /**
     * 按角色取色。越界退回 on-surface，保证不会取到 0x00000000 的透明色。
     */
    static int role(boolean dark, int role) {
        int[] table = dark ? DARK : LIGHT;
        int index = role < 0 || role >= table.length ? 14 : role;
        return table[index];
    }

    /** 角色总数：供断言 / 调试用 */
    public static final int ROLE_COUNT = 29;

    /** 形状刻度（dp）：M3 shape scale */
    public static final class Shape {
        public static final float EXTRA_SMALL = 4f;
        public static final float SMALL = 8f;
        public static final float MEDIUM = 12f;
        public static final float LARGE = 16f;
        public static final float EXTRA_LARGE = 28f;
        public static final float FULL = 999f;

        // —— 应用语义档：散落在 drawable/Java 的半径值收口到这里，数值沿用现状 ——
        /** 标题/分组前的细竖条，近乎方角 */
        public static final float BAR = 2f;
        /** SeekBar 轨道：4dp 高收成半圆 */
        public static final float FIELD = 3f;
        /** 地址小标签，比 small(8) 低半档 */
        public static final float TAG = 7f;
        /** 整行选中底色，比 large(16) 略收一档 */
        public static final float ROW_TINT = 14f;
        /** 设备卡 / 玻璃卡，比标准卡片紧凑一档 */
        public static final float CARD_COMPACT = 22f;
        /** 标准卡片 / 动作软底 / 风格 chip，官方 16 与 28 之间的折中 */
        public static final float CARD = 24f;
        /** 设置胶囊 / 分段外框 / 浮层背景 */
        public static final float PILL = 24f;
        /** 搜索框 / 主操作按钮，胶囊的大号档 */
        public static final float PILL_LARGE = 26f;
        private Shape() { }
    }

    /**
     * 按钮按压手感：取自 mochi-compose 0.3.0（MochiButtonDefaults / MochiGlowDefaults），
     * 由 MochiPress 用原生 View 复刻。response 为弹簧响应时间（秒），damping 为阻尼比。
     */
    public static final class MochiPress {
        public static final float PRESS_SCALE = 1.08f;
        public static final float FOLLOW_DP = 4f;
        public static final float MAX_GROW_DP = 6f;
        public static final float CANCEL_SLOP_DP = 48f;
        public static final float STRETCH = 0.6f;
        public static final float HOLD_RESPONSE = 0.22f;
        public static final float HOLD_DAMPING = 0.62f;
        public static final float RELEASE_RESPONSE = 0.38f;
        public static final float RELEASE_DAMPING = 0.62f;
        public static final float GLOW_RESPONSE = 0.32f;
        public static final float GLOW_DAMPING = 0.78f;
        public static final float GLOW_ALPHA_LIGHT = 0.3f;
        public static final float GLOW_ALPHA_DARK = 0.22f;
        public static final float GLOW_MIN_DP = 40f;
        public static final float GLOW_MAX_DP = 160f;
        public static final float GLOW_SHORT = 1.2f;
        public static final float GLOW_LONG = 0.15f;
        public static final float GLOW_BODY = 0.85f;
        public static final float GLOW_DECAY = 1.6f;
        public static final float GLASS_HOLD_RESPONSE = 0.262f;
        public static final float GLASS_HOLD_DAMPING = 0.625f;
        public static final float GLASS_RELEASE_RESPONSE = 0.4f;
        public static final float GLASS_RELEASE_DAMPING = 0.375f;
        public static final float GLASS_LIFT_DP = 16f;
        public static final float GLASS_LIFT_FAR_DP = 4f;
        public static final float GLASS_LIFT_NEAR_LONG_DP = 120f;
        public static final float GLASS_LIFT_FAR_LONG_DP = 160f;
        private MochiPress() { }
    }

    /**
     * 滑块手感：取自 mochi-compose 0.3.0（MochiSliderDefaults），
     * 由 MochiSlider 用原生 View 复刻。长度单位 dp，比例单位 1。
     */
    public static final class MochiSlider {
        public static final float HEIGHT_DP = 44f;
        /** 大号「调整条」：56dp 高，40dp 玻璃轨道，38dp 圆钮 */
        public static final float GLASS_HEIGHT_DP = 56f;
        public static final float GLASS_TRACK_DP = 40f;
        public static final float GLASS_KNOB_DP = 38f;
        public static final float GLASS_RING_DP = 2.5f;
        public static final float TRACK_DP = 6f;
        public static final float TRACK_PRESS_SCALE = 1.35f;
        public static final float THUMB_WIDTH_DP = 38f;
        public static final float THUMB_HEIGHT_DP = 24f;
        public static final float THUMB_PRESS_SCALE_X = 1.2f;
        public static final float THUMB_PRESS_SCALE_Y = 1.25f;
        public static final float THUMB_INSET_DP = 2f;
        public static final float MAX_STRETCH_DP = 10f;
        public static final float DETENT_PULL = 0.025f;
        public static final float GEL = 0.6f;
        public static final float TICK_DP = 2f;
        public static final float TICK_ALPHA = 0.5f;
        private MochiSlider() { }
    }

    /**
     * 开关手感：取自 mochi-compose 0.3.0（MochiSwitch），
     * 由 M3Switch 用原生 View 复刻。长度单位 dp，比例单位 1。
     */
    public static final class MochiSwitch {
        public static final float TRACK_WIDTH_DP = 64f;
        public static final float TRACK_HEIGHT_DP = 28f;
        public static final float THUMB_WIDTH_DP = 38f;
        public static final float THUMB_HEIGHT_DP = 24f;
        public static final float THUMB_INSET_DP = 2f;
        public static final float THUMB_PRESS_SCALE_X = 1.22f;
        public static final float THUMB_PRESS_SCALE_Y = 1.34f;
        public static final float GEL = 0.6f;
        public static final float OVERDRAG_DP = 3f;
        private MochiSwitch() { }
    }

    /**
     * 液态玻璃材质：mochi 的 MochiGlass 材质层原生复刻。
     * AGSL 着色器不可用时，折射用「放大背景切片」近似。
     */
    public static final class Glass {
        public static final float BLUR_DP = 16f;
        public static final float CAPTURE_SCALE = 0.3f;
        public static final float SCALE = 1.02f;
        public static final float TINT_LIGHT = 0.72f;
        public static final float TINT_DARK = 0.66f;
        public static final float SPECULAR_LIGHT = 0.26f;
        public static final float SPECULAR_DARK = 0.18f;
        public static final float RIM_LIGHT = 0.55f;
        public static final float RIM_DARK = 0.32f;
        public static final float RIM_WIDTH_DP = 1.2f;
        public static final float SHADOW_ALPHA = 0.18f;
        public static final float SHADOW_SPREAD_DP = 20f;
        private Glass() { }
    }

    /**
     * 倒角光学：贴边高度剖面（圆弧截面）驱动的双瓣法线高光 + 三通道色散。
     * 参数取自 QWEA0/Liquid-Glass-Android 的逆幂剖面与 styropyr0/Prismal 的
     * circular-arc height field；角度单位度，其余为 px / 比例。
     */
    public static final class Bezel {
        public static final float WIDTH_DP = 9f;
        public static final float FALLOFF = 2f;
        public static final float SPECULAR_GAIN = 0.55f;
        public static final float SPECULAR_SHARP = 220f;
        public static final float SPECULAR_SOFT = 10f;
        public static final float DISPERSION_PX = 0.35f;
        public static final float LIGHT_ANGLE_DEG = 232f;
        public static final float THICKNESS = 0.05f;
        public static final float RIM_LIFT = 0.95f;
        public static final float WALL_MAX_TILT = 14f;
        private Bezel() { }
    }

    /**
     * 背景折射：移植 Kyant0/AndroidLiquidGlass 的圆角矩形折射着色器。
     * 玻璃主体就是被折射的背景，只在上面叠一层极淡的染色与法线高光。
     */
    public static final class Lens {
        public static final float HEIGHT_DP = 8f;
        public static final float AMOUNT_DP = 7f;
        public static final float DISPERSION = 0.5f;
        public static final float RIM_ALPHA = 0.9f;
        public static final float RIM_FALLOFF = 1.6f;
        public static final float RIM_UP_ALPHA = 0.3f;
        public static final float RIM_DOWN_ALPHA = 0.05f;
        public static final float RIM_WIDTH_PX = 0.6f;
        public static final float SPEC_ALPHA = 0.0f;
        public static final float SPEC_CENTER_X = 0.16f;
        public static final float SPEC_CENTER_Y = -0.14f;
        public static final float SPEC_RADIUS = 0.56f;
        public static final float SATURATE = 1.7f;
        public static final float TINT_LIGHT = 0.08f;
        public static final float TINT_DARK = 0.045f;
        public static final float MARGIN_DP = 26f;
        private Lens() { }
    }

    /**
     * 编排档位：mochi-compose 0.3.0 MochiMotionTokens，库里所有开关/位移/显影从这几档挑。
     * 同一次变化的参与者用同一档，才会同时起步同时停。透明度不跟弹簧。
     */
    public static final class MochiMotion {
        public static final float FAST_SPATIAL_RESPONSE = 0.222f;
        public static final float FAST_SPATIAL_DAMPING = 0.6f;
        public static final float DEFAULT_SPATIAL_RESPONSE = 0.322f;
        public static final float DEFAULT_SPATIAL_DAMPING = 0.8f;
        public static final float SLOW_SPATIAL_RESPONSE = 0.444f;
        public static final float SLOW_SPATIAL_DAMPING = 0.8f;
        public static final float FAST_EFFECTS_RESPONSE = 0.102f;
        public static final float FAST_EFFECTS_DAMPING = 1.0f;
        public static final float DEFAULT_EFFECTS_RESPONSE = 0.157f;
        public static final float DEFAULT_EFFECTS_DAMPING = 1.0f;
        public static final float SLOW_EFFECTS_RESPONSE = 0.222f;
        public static final float SLOW_EFFECTS_DAMPING = 1.0f;
        public static final float MENU_OPEN_RESPONSE = 0.4f;
        public static final float MENU_OPEN_DAMPING = 0.8f;
        public static final float MENU_CLOSE_RESPONSE = 0.3f;
        public static final float MENU_CLOSE_DAMPING = 1.0f;
        public static final float JELLY_RESPONSE = 0.363f;
        public static final float JELLY_DAMPING = 0.45f;
        public static final float PAGE_RESPONSE = 0.444f;
        public static final float PAGE_DAMPING = 0.8f;
        public static final float PRESENT_RESPONSE = 0.444f;
        public static final float PRESENT_DAMPING = 0.8f;
        public static final float POP_RESPONSE = 0.4f;
        public static final float POP_DAMPING = 0.8f;
        public static final float CONTROL_RESPONSE = 0.322f;
        public static final float CONTROL_DAMPING = 0.8f;
        public static final float SETTLE_RESPONSE = 0.3f;
        public static final float SETTLE_DAMPING = 1.0f;
        public static final float BOUNCE_RESPONSE = 0.363f;
        public static final float BOUNCE_DAMPING = 0.45f;
        public static final float PRESS_DOWN_RESPONSE = 0.222f;
        public static final float PRESS_DOWN_DAMPING = 0.6f;
        public static final float PRESS_RELEASE_RESPONSE = 0.38f;
        public static final float PRESS_RELEASE_DAMPING = 0.62f;
        public static final float SEGMENT_STRETCH_RESPONSE = 0.222f;
        public static final float SEGMENT_STRETCH_DAMPING = 0.6f;
        public static final float SLIDER_OVERSHOOT_RESPONSE = 0.322f;
        public static final float SLIDER_OVERSHOOT_DAMPING = 0.8f;
        public static final float FADE_MS = 157f;
        public static final float FADE_OUT_MS = 102f;
        private MochiMotion() { }
    }

    /**
     * 选项行的药丸：移植 fl_clash 的 navigation_dock.dart（iOS 26 tab bar）。
     * 按下抬起并长大、移动时拉长刹车时压扁、药丸下的内容染色放大、
     * 松手按速度飞向下一项。时间单位秒，长度单位 dp。
     */
    public static final class Dock {
        public static final float ROW_HEIGHT_DP = 46f;
        public static final float PAD_H_DP = 8f;
        public static final float PAD_V_DP = 6f;
        public static final float OVERHANG_DP = 4f;
        public static final float LENS_GROWTH_DP = 4f;
        public static final float LENS_MAGNIFY = 0.16f;
        public static final float JELLY_STRETCH = 0.2f;
        public static final float JELLY_SQUASH = 0.15f;
        public static final float JELLY_ASPECT = 1.4f;
        public static final float JELLY_SPEED = 3f;
        public static final float JELLY_BRAKE = 25f;
        public static final float OVERDRAG = 0.35f;
        public static final float PULL_LIMIT = 0.21875f;
        public static final float PULL_STRETCH = 0.5f;
        public static final float FLING_MS = 100f;
        public static final float PRESS_GROWTH = 0.25f;
        public static final float MAX_PRESS_GROWTH_DP = 16f;
        public static final float LIFT_SNAP = 0.975f;
        public static final float LIFT_RELEASE = 0.04f;
        public static final float TRACK_RESPONSE = 0.12f;
        public static final float TRACK_DAMPING = 1f;
        public static final float PRESS_RESPONSE = 0.262f;
        public static final float PRESS_DAMPING = 0.625f;
        public static final float FOLLOW_RESPONSE = 0.196f;
        public static final float FOLLOW_DAMPING = 0.9f;
        public static final float LIFT_RESPONSE = 0.262f;
        public static final float LIFT_DAMPING = 0.625f;
        public static final float TRAVEL_RESPONSE = 0.4f;
        public static final float TRAVEL_DAMPING = 0.85f;
        public static final float JELLY_RESPONSE = 0.628f;
        public static final float JELLY_DAMPING = 0.4f;
        public static final float SETTLE_RESPONSE = 0.5f;
        public static final float SETTLE_DAMPING = 0.55f;
        public static final float PLATTER_ALPHA = 0.85f;
        public static final float PLATTER_FADE = 0.25f;
        public static final float RELEASE_RESPONSE = 0.4f;
        public static final float RELEASE_DAMPING = 0.375f;
        public static final float LIFT_RELEASE_RESPONSE = 0.4f;
        public static final float LIFT_RELEASE_DAMPING = 0.375f;
        public static final float ENTRY_JELLY_STRETCH = 0.14f;
        public static final float ENTRY_JELLY_SPEED = 600f;
        private Dock() { }
    }

    /**
     * 分段控件：轨道 4dp 留白 + 玻璃药丸指示器，可点可按可拖。
     * 药丸的弹簧手感与 mochi 的滑块/开关同源（二阶弹簧）。
     */
    public static final class Segmented {
        public static final float TRACK_INSET_DP = 4f;
        public static final float PILL_INSET_DP = 1f;
        public static final float MOVE_RESPONSE = 0.34f;
        public static final float MOVE_DAMPING = 0.86f;
        public static final float DRAG_RESPONSE = 0.262f;
        public static final float DRAG_DAMPING = 0.625f;
        /** 药丸果冻强度，对齐麻薯底栏默认 gel 0.6 */
        public static final float GEL = 0.6f;
        public static final float PILL_TINT_LIGHT = 0.58f;
        public static final float PILL_TINT_DARK = 0.74f;
        public static final float PILL_SPECULAR_LIGHT = 0.55f;
        public static final float PILL_SPECULAR_DARK = 0.24f;
        public static final float PILL_RIM_LIGHT = 0.9f;
        public static final float PILL_RIM_DARK = 0.42f;
        public static final float PILL_EDGE_LIGHT = 0.1f;
        public static final float PILL_EDGE_DARK = 0.28f;
        public static final float PILL_SHADOW_ALPHA = 0.2f;
        public static final float PILL_SHADOW_SPREAD_DP = 10f;
        public static final float TONE_CHIP_LIGHT = 0.4f;
        public static final float TONE_CHIP_DARK = 0.66f;
        public static final float TONE_FIELD_LIGHT = 0.46f;
        public static final float TONE_FIELD_DARK = 0.62f;
        public static final float TONE_SPECULAR_LIGHT = 0.22f;
        public static final float TONE_SPECULAR_DARK = 0.16f;
        public static final float TONE_FILLED_LIGHT = 0.9f;
        public static final float TONE_FILLED_DARK = 0.88f;
        public static final float TONE_FLOAT_LIGHT = 0.62f;
        public static final float TONE_FLOAT_DARK = 0.5f;
        private Segmented() { }
    }

    /**
     * 毛玻璃（参考 chrisbanes/haze）：背景真实模糊 + surface 染色 + 细噪点。
     * 磨砂态用它；液态态用 lens / bezel。
     */
    public static final class Frost {
        public static final float BLUR_DP = 9f;
        public static final float NOISE = 0.055f;
        public static final float SATURATE = 1.08f;
        public static final float TINT_LIGHT = 0.62f;
        public static final float TINT_DARK = 0.52f;
        public static final float LIFT_LIGHT = 0.06f;
        public static final float LIFT_DARK = 0.1f;
        public static final float MARGIN_DP = 24f;
        private Frost() { }
    }

    /** 状态层不透明度：官方 spec 的 hover/focus/pressed/dragged 比例 */
    public static final class State {
        public static final float HOVER = 0.08f;
        public static final float FOCUS = 0.1f;
        public static final float PRESSED = 0.1f;
        public static final float DRAGGED = 0.16f;
        public static final float DISABLED_CONTAINER = 0.12f;
        public static final float DISABLED_CONTENT = 0.38f;
        private State() { }
    }

    /** 动效时长（ms）：M3 duration tokens */
    public static final class Motion {
        public static final int SHORT1 = 50;
        public static final int SHORT2 = 100;
        public static final int SHORT3 = 150;
        public static final int SHORT4 = 200;
        public static final int MEDIUM1 = 250;
        public static final int MEDIUM2 = 300;
        public static final int MEDIUM3 = 350;
        public static final int MEDIUM4 = 400;
        public static final int LONG1 = 450;
        public static final int LONG2 = 500;

        // —— 应用语义档：每个值都吸附在上面的官方刻度上 ——
        /** 页内翻页位移与标题跟随 */
        public static final int PAGE_MOVE = 220;
        /** 列表项依次浮起 */
        public static final int ITEM_RISE = 220;
        /** 二级页整页滑入 */
        public static final int PANEL_IN = 440;
        /** 二级页退场（返回要干脆） */
        public static final int PANEL_OUT = 300;
        /** 小元素淡入淡出：返回钮、开关滑块、拖拽落位、弹窗淡入 */
        public static final int FADE_SMALL = 160;
        /** 首启说明层淡出移除 */
        public static final int FADE_OVERLAY = 150;
        /** 首启说明层淡入 */
        public static final int SPLASH_IN = 250;
        /** 首启卡片从 96% 放大 */
        public static final int SPLASH_CARD = 300;
        /** 已取行滑出收起 */
        public static final int TAKE_ROW = 250;
        /** 弹窗进场缩放 0.94→1 */
        public static final int DIALOG_IN = 200;
        /** 弹窗退场（比进场快） */
        public static final int DIALOG_OUT = 150;
        /** 窗口级页面进入（普通 Activity 兜底） */
        public static final int NAV_IN = 300;
        /** 窗口级页面返回（比进入短） */
        public static final int NAV_BACK = 250;
        /** 列表浮起的相邻行间隔 */
        public static final int STAGGER = 28;
        private Motion() { }
    }

    /** 字阶（sp）：M3 type scale，只收本应用会用到的档位 */
    public static final class Type {
        public static final float DISPLAY_LARGE = 57f;
        public static final float DISPLAY_MEDIUM = 45f;
        public static final float DISPLAY_SMALL = 36f;
        public static final float HEADLINE_LARGE = 32f;
        public static final float HEADLINE_MEDIUM = 28f;
        public static final float HEADLINE_SMALL = 24f;
        public static final float TITLE_LARGE = 22f;
        public static final float TITLE_MEDIUM = 16f;
        public static final float TITLE_SMALL = 14f;
        public static final float BODY_LARGE = 16f;
        public static final float BODY_MEDIUM = 14f;
        public static final float BODY_SMALL = 12f;
        public static final float LABEL_LARGE = 14f;
        public static final float LABEL_MEDIUM = 12f;
        public static final float LABEL_SMALL = 11f;
        private Type() { }
    }

    /**
     * 应用字阶（sp）：布局用 @dimen/ts_xxx，代码用 Tokens.TypeScale.XXX。
     * 比官方 15 档少一半，但每一档都对应真实语义；改字号只改 json。
     */
    public static final class TypeScale {
        public static final float MICRO = 10f;
        public static final float LABEL = 11f;
        public static final float CAPTION = 12f;
        public static final float FOOTNOTE = 13f;
        public static final float BODY = 14f;
        public static final float TITLE = 17f;
        public static final float SECTION = 18f;
        public static final float HEADLINE = 22f;
        public static final float DISPLAY = 28f;
        public static final float LARGETITLE = 34f;
        private TypeScale() { }
    }


    private Tokens() { }
}
