package com.takegai.fastcode

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.delay
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.basic.MochiDialogAction
import ui.feice.mochi.basic.MochiDialogActionRole
import ui.feice.mochi.basic.MochiDialogScrollContent
import ui.feice.mochi.basic.MochiTabItem
import ui.feice.mochi.basic.MochiToastHost
import ui.feice.mochi.basic.MochiToastState
import ui.feice.mochi.basic.Text
import ui.feice.mochi.basic.rememberMochiToastState
import ui.feice.mochi.effect.overscroll.ProvideMochiOverscroll
import ui.feice.mochi.icons.MochiIconStyle
import ui.feice.mochi.icons.MochiLucide
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.navigation.MochiNavHost
import ui.feice.mochi.navigation.MochiNavigator
import ui.feice.mochi.navigation.MochiTabScaffold
import ui.feice.mochi.navigation.rememberMochiNavigator
import ui.feice.mochi.navigation.rememberMochiTabScaffoldState
import ui.feice.mochi.theme.MochiColorScheme
import ui.feice.mochi.theme.MochiTheme
import ui.feice.mochi.theme.PaletteStyle
import ui.feice.mochi.theme.ProvideMochiIcons
import ui.feice.mochi.theme.animateMochiColorScheme
import ui.feice.mochi.theme.darkColorScheme
import ui.feice.mochi.theme.lightColorScheme
import ui.feice.mochi.utils.mochiEnableEdgeToEdge
import androidx.compose.ui.graphics.Color

/**
 * 精简版主界面。
 *
 * 整套界面直接用 mochi-compose 库的 Composable（MochiTheme / MochiTabScaffold /
 * MochiListRow / MochiDialog / MochiToast…），不再走三档共用的 View 版 MainActivity，
 * 也不再用手写 View 复刻 mochi 的动画。
 */
class LiteActivity : ComponentActivity() {

    /** 界面状态。Composable 直接读这里的 State，调试广播也从这里改。 */
    class UiState(
        darkMode: Int,
        columns: Int,
        iconStyle: Int,
        startPage: Int,
        splashVisible: Boolean,
    ) {
        var darkMode by mutableIntStateOf(darkMode)
        var columns by mutableIntStateOf(columns)
        var iconStyle by mutableIntStateOf(iconStyle)
        var startPage by mutableIntStateOf(startPage)
        /** 入口增删 / 排序后自增，触发首页按新偏好重算 */
        var entriesVersion by mutableIntStateOf(0)
        var splashVisible by mutableStateOf(splashVisible)
        /** 调试广播请求跳转的二级页路由，由根 Composable 消费一次 */
        var routeRequest by mutableStateOf<String?>(null)
    }

    lateinit var ui: UiState
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        ThemeManager.applyTheme(this)
        mochiEnableEdgeToEdge()
        super.onCreate(savedInstanceState)
        ThemeManager.reconcileIconStyle(this)
        ThemeManager.ensureSchema(this)
        ui = UiState(
            ThemeManager.getDarkMode(this),
            ThemeManager.getColumns(this),
            ThemeManager.getIconStyle(this),
            ThemeManager.getStartPage(this),
            !ThemeManager.isSplashDone(this),
        )
        alive = this
        // 桌面组件与长按快捷方式跟随同一份入口偏好，启动时同步一遍
        com.takegai.fastcode.widget.WidgetRefresh.update(this)
        com.takegai.fastcode.widget.ShortcutSync.syncAsync(this)
        setContent { LiteApp(ui) }
    }

    override fun onDestroy() {
        if (alive === this) {
            alive = null
        }
        super.onDestroy()
    }

    // ---------------- 调试广播（ProbeReceiver）用的入口，均在主线程调用 ----------------

    fun dismissSplashForProbe() {
        ui.splashVisible = false
        ThemeManager.setSplashDone(this)
    }

    fun reloadThemeForProbe() {
        ui.darkMode = ThemeManager.getDarkMode(this)
        ui.iconStyle = ThemeManager.getIconStyle(this)
    }

    fun reverseEntriesForProbe() {
        liteReverseOrder(this)
        ui.entriesVersion++
    }

    fun showPageForProbe(page: Int) {
        if (page == 0) {
            // 二级页：外观
            ui.routeRequest = ROUTE_APPEARANCE
        } else {
            ui.routeRequest = ROUTE_ABOUT
        }
    }

    fun backForProbe() {
        onBackPressedDispatcher.onBackPressed()
    }

    companion object {
        const val ROUTE_TABS = "tabs"
        const val ROUTE_APPEARANCE = "appearance"
        const val ROUTE_ABOUT = "about"
        const val ROUTE_SUPPORT = "support"

        @JvmField
        @Volatile
        var alive: LiteActivity? = null
    }
}

/** iOS 系统配色：系统蓝 #007AFF / #0A84FF，分组底色 #F2F2F7 / #000000，卡片 #FFFFFF / #1C1C1E */
private fun iosColorScheme(dark: Boolean): MochiColorScheme {
    val base = if (dark) {
        darkColorScheme(Color(0xFF0A84FF), PaletteStyle.Fidelity)
    } else {
        lightColorScheme(Color(0xFF007AFF), PaletteStyle.Fidelity)
    }
    return if (dark) base.copy(
        primary = Color(0xFF0A84FF),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFF0F3A63),
        onPrimaryContainer = Color(0xFFA8D1FF),
        inversePrimary = Color(0xFF007AFF),
        secondary = Color(0xFF5E5CE6),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFF0F2F52),
        onSecondaryContainer = Color(0xFF6AB5FF),
        tertiary = Color(0xFF5E5CE6),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFF2A2A6E),
        onTertiaryContainer = Color(0xFFC7C5FF),
        background = Color(0xFF000000),
        onBackground = Color(0xFFFFFFFF),
        surface = Color(0xFF000000),
        onSurface = Color(0xFFFFFFFF),
        surfaceVariant = Color(0xFF1C1C1E),
        onSurfaceVariant = Color(0xFF98989F),
        surfaceTint = Color(0xFF0A84FF),
        inverseSurface = Color(0xFFF2F2F7),
        inverseOnSurface = Color(0xFF1C1C1E),
        error = Color(0xFFFF453A),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFF3E1210),
        onErrorContainer = Color(0xFFFFB4AB),
        outline = Color(0xFF38383A),
        outlineVariant = Color(0xFF38383A),
        scrim = Color(0xFF000000),
        shadow = Color(0xFF000000),
        surfaceBright = Color(0xFF2C2C2E),
        surfaceDim = Color(0xFF000000),
        surfaceContainerLowest = Color(0xFF000000),
        surfaceContainerLow = Color(0xFF1C1C1E),
        surfaceContainer = Color(0xFF1C1C1E),
        surfaceContainerHigh = Color(0xFF2C2C2E),
        surfaceContainerHighest = Color(0xFF3A3A3C),
    ) else base.copy(
        primary = Color(0xFF007AFF),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFDCEBFF),
        onPrimaryContainer = Color(0xFF00408A),
        inversePrimary = Color(0xFF64A8FF),
        secondary = Color(0xFF5856D6),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFDCEBFF),
        onSecondaryContainer = Color(0xFF007AFF),
        tertiary = Color(0xFF5856D6),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFE8E7FF),
        onTertiaryContainer = Color(0xFF3730A3),
        background = Color(0xFFF2F2F7),
        onBackground = Color(0xFF000000),
        surface = Color(0xFFF2F2F7),
        onSurface = Color(0xFF000000),
        surfaceVariant = Color(0xFFE5E5EA),
        onSurfaceVariant = Color(0xFF6C6C70),
        surfaceTint = Color(0xFF007AFF),
        inverseSurface = Color(0xFF1C1C1E),
        inverseOnSurface = Color(0xFFF2F2F7),
        error = Color(0xFFFF3B30),
        onError = Color(0xFFFFFFFF),
        errorContainer = Color(0xFFFFE5E2),
        onErrorContainer = Color(0xFFC8102E),
        outline = Color(0xFFC6C6C8),
        outlineVariant = Color(0xFFD1D1D6),
        scrim = Color(0xFF000000),
        shadow = Color(0xFF000000),
        surfaceBright = Color(0xFFFFFFFF),
        surfaceDim = Color(0xFFE5E5EA),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFFFFFFF),
        surfaceContainer = Color(0xFFF2F2F7),
        surfaceContainerHigh = Color(0xFFE5E5EA),
        surfaceContainerHighest = Color(0xFFD1D1D6),
    )
}

@Composable
private fun LiteApp(state: LiteActivity.UiState) {
    val context = LocalContext.current
    val dark = when (state.darkMode) {
        ThemeManager.DARK_LIGHT -> false
        ThemeManager.DARK_DARK -> true
        else -> isSystemInDarkTheme()
    }
    val targetScheme = remember(dark) { iosColorScheme(dark) }

    val nav = rememberMochiNavigator(LiteActivity.ROUTE_TABS)
    val toast = rememberMochiToastState()

    LaunchedEffect(state.routeRequest) {
        val route = state.routeRequest
        if (route != null) {
            state.routeRequest = null
            if (nav.current != route) {
                nav.push(route)
            }
        }
    }

    MochiTheme(colors = animateMochiColorScheme(targetScheme)) {
        ProvideMochiIcons(MochiLucide.Provider) {
            ProvideMochiOverscroll {
                MochiNavHost(nav, Modifier.fillMaxSize()) { route ->
                    when (route) {
                        LiteActivity.ROUTE_TABS -> LiteTabs(state, nav, toast)
                        LiteActivity.ROUTE_APPEARANCE -> LiteAppearancePage(state, nav, toast)
                        LiteActivity.ROUTE_ABOUT -> LiteAboutPage(state, nav, toast)
                        LiteActivity.ROUTE_SUPPORT -> LiteSupportPage(state, nav, toast)
                    }
                }
                // 放在 NavHost 外，翻页时提示不中断
                MochiToastHost(toast)
            }
            LiteSplashDialog(
                visible = state.splashVisible,
                onDismiss = {
                    state.splashVisible = false
                    ThemeManager.setSplashDone(context)
                },
            )
        }
    }
}

@Composable
private fun LiteTabs(state: LiteActivity.UiState, nav: MochiNavigator, toast: MochiToastState) {
    val labelIdentity = stringResource(R.string.tab_identity)
    val labelSettings = stringResource(R.string.tab_settings)
    val tabs = remember(labelIdentity, labelSettings) {
        persistentListOf(
            MochiTabItem(
                label = labelIdentity,
                selectedIcon = { tint -> MochiLucideIcon("layout-grid", tint = tint, style = MochiIconStyle.Filled) },
                icon = { tint -> MochiLucideIcon("layout-grid", tint = tint) },
            ),
            MochiTabItem(
                label = labelSettings,
                selectedIcon = { tint -> MochiLucideIcon("settings", tint = tint, style = MochiIconStyle.Filled) },
                icon = { tint -> MochiLucideIcon("settings", tint = tint) },
            ),
        )
    }
    val initialIndex = remember { if (state.startPage == ThemeManager.START_SETTINGS) 1 else 0 }
    val tabState = rememberMochiTabScaffoldState(initialIndex = initialIndex)
    MochiTabScaffold(items = tabs, state = tabState) { index ->
        when (index) {
            0 -> LiteEntriesPage(state, nav, toast)
            else -> LiteSettingsHubPage(state, nav, toast)
        }
    }
}

/** 首次打开的声明层：必须读满 5 秒才能点「收到，支持正版」 */
@Composable
private fun LiteSplashDialog(visible: Boolean, onDismiss: () -> Unit) {
    var left by remember { mutableIntStateOf(5) }
    var ready by remember { mutableStateOf(false) }
    LaunchedEffect(visible) {
        if (!visible) {
            return@LaunchedEffect
        }
        left = 5
        ready = false
        while (left > 0) {
            delay(1000)
            left--
        }
        ready = true
    }
    val body = MochiTheme.textStyles.subhead
    val noteStyle = MochiTheme.textStyles.footnote
    val noteColor = MochiTheme.colorScheme.onSurfaceVariant
    val accent = MochiTheme.colorScheme.primary
    MochiDialog(
        visible = visible,
        onDismissRequest = { if (ready) onDismiss() },
        title = stringResource(R.string.splash_title),
        actions = persistentListOf(
            MochiDialogAction(
                label = stringResource(R.string.splash_ok),
                role = MochiDialogActionRole.Primary,
                enabled = ready,
                onClick = onDismiss,
            ),
        ),
        dismissOnOutsideTap = ready,
        dismissOnBack = false,
    ) {
        MochiDialogScrollContent {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.splash_body), style = body)
                Text(stringResource(R.string.splash_kucan), style = body, color = accent)
                Text(stringResource(R.string.splash_author), style = body)
                Text(stringResource(R.string.splash_tip), style = body, color = accent)
                Text(stringResource(R.string.splash_disclaimer), style = noteStyle, color = noteColor)
                Text(
                    text = when {
                        ready -> stringResource(R.string.splash_tap_anywhere)
                        left == 5 -> stringResource(R.string.splash_wait_first)
                        else -> stringResource(R.string.splash_wait, left)
                    },
                    style = noteStyle,
                    color = noteColor,
                )
            }
        }
    }
}
