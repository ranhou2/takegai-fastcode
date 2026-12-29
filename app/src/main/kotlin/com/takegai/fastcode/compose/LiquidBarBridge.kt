package com.takegai.fastcode.compose

import android.graphics.Bitmap
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.kyant.backdrop.backdrops.rememberCanvasBackdrop

/**
 * Java 侧（MainActivity）与液态底栏 Composable 之间的桥。
 *
 * 页面是 View 体系，而 backdrop 库折射的是 Compose 内容——这里用
 * rememberCanvasBackdrop 做桥：底栏绘制特效时把页面容器的可见子 View
 * 直接画进 backdrop 画布，折射到的就是真实页面内容（不含底栏自己）。
 */
object LiquidBarBridge {

    /** 页面容器（root FrameLayout），backdrop 每帧画它的可见子 View */
    @JvmStatic
    var host: ViewGroup? = null

    /** 抓 backdrop 时要跳过的 View（底栏自己，防止递归绘制） */
    @JvmStatic
    var excluded: View? = null

    /** 底栏左上角的屏幕坐标，View 侧在 layout 变化时更新 */
    @JvmStatic
    var barLeft: Float = 0f

    @JvmStatic
    var barTop: Float = 0f

    /** 各 tab 的图标（26dp，已按内容色染好）与标签 */
    @JvmStatic
    var icons: List<Bitmap> = emptyList()

    @JvmStatic
    var labels: List<String> = emptyList()

    /** 深色模式（Java 侧 M3.dark） */
    @JvmStatic
    var dark: Boolean = false

    /** 选中项，Java 侧通过 .value 读写 */
    @JvmStatic
    val selected = mutableStateOf(0)

    /** 选中回调（Java 侧负责切页） */
    @JvmStatic
    var onSelect: (Int) -> Unit = {}
}

/**
 * 液态底栏的 ComposeView。
 *
 * 我们的 Activity 是纯 android.app.Activity，没有 ViewTreeLifecycleOwner，
 * ComposeView 默认的 LifecycleAware Recomposer 会崩——attach 时给 View 树
 * 挂一个常驻 RESUMED 的极简 LifecycleOwner / SavedStateRegistryOwner。
 */
class LiquidBarView(context: android.content.Context) : androidx.compose.ui.platform.AbstractComposeView(context) {

    private val lifecycleOwner = SimpleLifecycleOwner()

    override fun onAttachedToWindow() {
        val root = rootView
        root.setViewTreeLifecycleOwner(lifecycleOwner)
        root.setViewTreeSavedStateRegistryOwner(lifecycleOwner)
        super.onAttachedToWindow()
    }

    @androidx.compose.runtime.Composable
    override fun Content() {
        LiquidBar()
    }
}

/** 纯 View 工程没有 LifecycleOwner：给 Compose 一个常驻 RESUMED 的极简 owner */
private class SimpleLifecycleOwner : androidx.lifecycle.LifecycleOwner,
        androidx.savedstate.SavedStateRegistryOwner {

    private val registry = androidx.lifecycle.LifecycleRegistry(this)
    private val controller = androidx.savedstate.SavedStateRegistryController.create(this)

    init {
        controller.performRestore(null)
        registry.currentState = androidx.lifecycle.Lifecycle.State.RESUMED
    }

    override val lifecycle: androidx.lifecycle.Lifecycle
        get() = registry

    override val savedStateRegistry: androidx.savedstate.SavedStateRegistry
        get() = controller.savedStateRegistry
}

/** 液态玻璃底栏：LiquidBottomTabs（琉璃匣同款组件）+ View 页面 backdrop 桥 */
@androidx.compose.runtime.Composable
fun LiquidBar(modifier: Modifier = Modifier) {
    val contentColor = if (LiquidBarBridge.dark) Color.White else Color.Black
    // 尺寸/位置对齐 View 版底栏（MochiTabBar）：左右各 4dp 内边距 + 每格 92dp，
    // 即总宽 8 + 92×格数 dp（3 格 284dp），居中、胶囊高 64dp
    val tabsCount = LiquidBarBridge.icons.size.coerceAtLeast(1)
    val barWidth = (8 + 92 * tabsCount).dp
    val backdrop = rememberCanvasBackdrop {
        val host = LiquidBarBridge.host
        val excluded = LiquidBarBridge.excluded
        if (host != null && excluded != null) {
            drawIntoCanvas { canvas ->
                val nc = canvas.nativeCanvas
                val loc = IntArray(2)
                host.getLocationOnScreen(loc)
                val hostX = loc[0].toFloat()
                val hostY = loc[1].toFloat()
                for (i in 0 until host.childCount) {
                    val child = host.getChildAt(i)
                    if (child === excluded || child.visibility != View.VISIBLE) {
                        continue
                    }
                    nc.save()
                    nc.translate(hostX + child.left - LiquidBarBridge.barLeft,
                            hostY + child.top - LiquidBarBridge.barTop)
                    child.draw(nc)
                    nc.restore()
                }
            }
        }
    }
    LiquidBottomTabs(
        selectedTabIndex = { LiquidBarBridge.selected.value },
        onTabSelected = { LiquidBarBridge.onSelect(it) },
        backdrop = backdrop,
        tabsCount = tabsCount,
        modifier = modifier.width(barWidth)
    ) {
        val icons = LiquidBarBridge.icons
        val labels = LiquidBarBridge.labels
        for (i in icons.indices) {
            LiquidBottomTab({ LiquidBarBridge.onSelect(i) }) {
                Image(icons[i].asImageBitmap(), null, Modifier.size(22.dp))
                BasicText(labels.getOrElse(i) { "" },
                        style = TextStyle(color = contentColor, fontSize = 10.sp))
            }
        }
    }
}
