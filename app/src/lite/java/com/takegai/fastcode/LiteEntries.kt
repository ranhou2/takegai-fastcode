package com.takegai.fastcode

import android.content.Context
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.collections.immutable.persistentListOf
import ui.feice.mochi.basic.MochiBarIconButton
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.basic.MochiDialogAction
import ui.feice.mochi.basic.MochiDialogActionRole
import ui.feice.mochi.basic.MochiDialogScrollContent
import ui.feice.mochi.basic.MochiEmptyState
import ui.feice.mochi.basic.MochiToastState
import ui.feice.mochi.basic.Text
import ui.feice.mochi.effect.elastic.mochiPressDeform
import ui.feice.mochi.effect.glow.mochiPressGlow
import ui.feice.mochi.effect.glow.rememberMochiGlowState
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListCard
import ui.feice.mochi.list.MochiListLeadingStyle
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListSection
import ui.feice.mochi.list.MochiListSectionHeader
import ui.feice.mochi.list.MochiListStatusChip
import ui.feice.mochi.navigation.MochiLazyCompactTitleScaffold
import ui.feice.mochi.navigation.MochiNavigator
import ui.feice.mochi.theme.MochiDefaults
import ui.feice.mochi.theme.MochiTheme
import com.takegai.fastcode.widget.ShortcutSync
import com.takegai.fastcode.widget.WidgetRefresh

/** 当前显示的入口（Entry 序号），顺序与桌面组件 / 快捷方式共用同一份偏好 */
fun liteVisibleEntries(context: Context): List<Int> {
    val total = JumpManager.entryCount()
    val hidden = ThemeManager.getHidden(context)
    val shown = ArrayList<Int>(total)
    for (i in 0 until total) {
        if (!hidden.contains(i)) {
            shown.add(i)
        }
    }
    if (shown.isEmpty()) {
        return emptyList()
    }
    val order = ThemeManager.getOrder(context, ThemeManager.KEY_ORDER_ALL, shown.size)
    val used = BooleanArray(shown.size)
    val result = ArrayList<Int>(shown.size)
    for (slot in order) {
        if (slot in shown.indices && !used[slot]) {
            used[slot] = true
            result.add(shown[slot])
        }
    }
    for (i in shown.indices) {
        if (!used[i]) {
            result.add(shown[i])
        }
    }
    return result
}

/** 保存「显示哪些、按什么顺序」：picks 是 Entry 序号，按显示顺序排列 */
fun liteApplyPicks(context: Context, picks: List<Int>) {
    val total = JumpManager.entryCount()
    val keep = picks.toSet()
    val hidden = HashSet<Int>()
    for (i in 0 until total) {
        if (i !in keep) {
            hidden.add(i)
        }
    }
    ThemeManager.setHidden(context, hidden)
    val sorted = picks.sorted()
    val order = IntArray(picks.size) { sorted.indexOf(picks[it]) }
    ThemeManager.saveOrder(context, ThemeManager.KEY_ORDER_ALL, order)
    WidgetRefresh.update(context)
    ShortcutSync.syncAsync(context)
}

/** 调试广播：把当前显示顺序整体翻转一次 */
fun liteReverseOrder(context: Context) {
    val current = liteVisibleEntries(context)
    if (current.isEmpty()) {
        return
    }
    liteApplyPicks(context, current.reversed())
}

private fun liteEntryIconRes(entry: JumpManager.Entry): Int = when (entry) {
    JumpManager.Entry.CAINIAO_CODE -> R.drawable.ic_cainiao
    JumpManager.Entry.TAOBAO_CODE,
    JumpManager.Entry.TAOBAO_PENDING,
    JumpManager.Entry.TAOBAO_CAINIAO -> R.drawable.ic_taobao
    JumpManager.Entry.PDD_CODE,
    JumpManager.Entry.PDD_PENDING,
    JumpManager.Entry.PDD_PICK -> R.drawable.ic_pinduoduo
    JumpManager.Entry.JD_CODE,
    JumpManager.Entry.JD_PENDING -> R.drawable.ic_jd
    JumpManager.Entry.DOUYIN_PENDING,
    JumpManager.Entry.DOUYIN_LITE_PENDING -> R.drawable.ic_douyin
    JumpManager.Entry.KUAISHOU_PENDING -> R.drawable.ic_kuaishou
    JumpManager.Entry.DEWU_PENDING -> R.drawable.ic_dewu
    JumpManager.Entry.ELEME_PENDING -> R.drawable.ic_shangou
    JumpManager.Entry.MEITUAN_ORDER -> R.drawable.ic_meituan
    else -> 0
}

/** 入口品牌图标：其余是 PNG，小红书运行时画（见 UiSkin.xhsBitmap） */
@Composable
fun LiteEntryIcon(entry: JumpManager.Entry, size: Dp = 28.dp) {
    val context = LocalContext.current
    val res = liteEntryIconRes(entry)
    if (res != 0) {
        Image(
            painter = painterResource(res),
            contentDescription = null,
            modifier = Modifier.size(size),
            contentScale = ContentScale.Fit,
        )
    } else {
        val bitmap = remember { UiSkin.xhsBitmap(context).asImageBitmap() }
        Image(
            bitmap = bitmap,
            contentDescription = null,
            modifier = Modifier.size(size),
            contentScale = ContentScale.Fit,
        )
    }
}

@Composable
fun LiteEntriesPage(state: LiteActivity.UiState, nav: MochiNavigator, toast: MochiToastState) {
    val context = LocalContext.current
    var showAdd by remember { mutableStateOf(false) }
    val entries = remember(state.entriesVersion) { liteVisibleEntries(context) }
    val allEntries = remember { JumpManager.Entry.values().toList() }
    val addLabel = stringResource(R.string.lite_add_desc)

    MochiLazyCompactTitleScaffold(
        title = stringResource(R.string.identity_title),
        subtitle = stringResource(R.string.identity_subtitle),
        actions = {
            MochiBarIconButton(
                onClick = { showAdd = true },
                modifier = Modifier.semantics { contentDescription = addLabel },
                navId = "lite.entries.add",
                contentKey = "plus",
            ) {
                MochiLucideIcon("plus")
            }
        },
    ) {
        if (entries.isEmpty()) {
            item(key = "empty") {
                MochiEmptyState(
                    title = stringResource(R.string.lite_empty_title),
                    message = stringResource(R.string.lite_empty_sub),
                    icon = { MochiLucideIcon("layout-grid", size = 32.dp) },
                    action = {
                        MochiButton(
                            onClick = { showAdd = true },
                            style = MochiButtonStyle.Tonal,
                        ) {
                            Text(stringResource(R.string.lite_empty_action))
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 40.dp),
                )
            }
        } else if (state.columns <= 1) {
            item(key = "rows") {
                MochiListSection(header = stringResource(R.string.home_section_all)) {
                    entries.forEach { idx ->
                        val entry = allEntries[idx]
                        MochiListRow(
                            title = JumpManager.titleOf(context, entry),
                            leading = { LiteEntryIcon(entry) },
                            leadingStyle = MochiListLeadingStyle.Tile,
                            leadingSize = 28.dp,
                            chevron = true,
                            onClick = { JumpManager.jump(context, entry) },
                        )
                    }
                }
            }
        } else {
            item(key = "grid") {
                Column {
                    MochiListSectionHeader(stringResource(R.string.home_section_all))
                    LiteEntryGrid(
                        entries = entries.map { allEntries[it] },
                        columns = state.columns,
                        onClick = { JumpManager.jump(context, it) },
                    )
                }
            }
        }
    }

    LiteAddDialog(
        visible = showAdd,
        entries = allEntries,
        initialPicks = entries,
        onDismiss = { showAdd = false },
        onDone = { picks ->
            liteApplyPicks(context, picks)
            state.entriesVersion++
            showAdd = false
        },
        onClearAll = {
            liteApplyPicks(context, emptyList())
            state.entriesVersion++
            showAdd = false
            toast.show(context.getString(R.string.dialog_hide_all_done))
        },
    )
}

/** 「+」：点一下给编号，按点击顺序显示；再点一下取消显示 */
@Composable
private fun LiteAddDialog(
    visible: Boolean,
    entries: List<JumpManager.Entry>,
    initialPicks: List<Int>,
    onDismiss: () -> Unit,
    onDone: (List<Int>) -> Unit,
    onClearAll: () -> Unit,
) {
    val context = LocalContext.current
    var picks by remember { mutableStateOf(initialPicks) }
    var confirmClear by remember { mutableStateOf(false) }
    LaunchedEffect(visible) {
        if (visible) {
            picks = initialPicks
        } else {
            confirmClear = false
        }
    }
    MochiDialog(
        visible = visible,
        onDismissRequest = onDismiss,
        title = stringResource(R.string.add_title_all),
        actions = persistentListOf(
            MochiDialogAction(
                label = stringResource(R.string.lite_dialog_cancel),
                role = MochiDialogActionRole.Cancel,
                onClick = onDismiss,
            ),
            MochiDialogAction(
                label = stringResource(R.string.add_done),
                role = MochiDialogActionRole.Primary,
                onClick = { onDone(picks) },
            ),
        ),
    ) {
        MochiDialogScrollContent {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    MochiButton(
                        onClick = { picks = entries.indices.toList() },
                        modifier = Modifier.weight(1f),
                        style = MochiButtonStyle.Tonal,
                    ) {
                        Text(stringResource(R.string.dialog_show_all))
                    }
                    MochiButton(
                        onClick = { confirmClear = true },
                        modifier = Modifier.weight(1f),
                        style = MochiButtonStyle.Tonal,
                    ) {
                        Text(stringResource(R.string.dialog_hide_all))
                    }
                }
                MochiListCard {
                    entries.forEachIndexed { idx, entry ->
                        val pos = picks.indexOf(idx)
                        MochiListRow(
                            title = JumpManager.titleOf(context, entry),
                            leading = { LiteEntryIcon(entry) },
                            leadingStyle = MochiListLeadingStyle.Tile,
                            leadingSize = 28.dp,
                            subtitle = context.getString(
                                if (pos >= 0) R.string.order_shown else R.string.order_hidden
                            ),
                            status = if (pos >= 0) {
                                { MochiListStatusChip(text = (pos + 1).toString()) }
                            } else {
                                null
                            },
                            checked = pos >= 0,
                            onClick = {
                                picks = if (pos >= 0) picks - idx else picks + idx
                            },
                        )
                    }
                }
            }
        }
    }
    MochiDialog(
        visible = confirmClear,
        onDismissRequest = { confirmClear = false },
        title = stringResource(R.string.dialog_hide_all),
        message = stringResource(R.string.dialog_hide_all_confirm),
        actions = persistentListOf(
            MochiDialogAction(
                label = stringResource(R.string.lite_dialog_cancel),
                role = MochiDialogActionRole.Cancel,
                onClick = { confirmClear = false },
            ),
            MochiDialogAction(
                label = stringResource(R.string.dialog_hide_all),
                role = MochiDialogActionRole.Destructive,
                onClick = {
                    confirmClear = false
                    onClearAll()
                },
            ),
        ),
    )
}

/** 两列 / 三列时的入口格子：mochi 的按压形变 + 按压高光，与目录卡片同一套动效 */
@Composable
private fun LiteEntryGrid(
    entries: List<JumpManager.Entry>,
    columns: Int,
    onClick: (JumpManager.Entry) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        entries.chunked(columns).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                row.forEach { entry ->
                    LiteEntryTile(entry, Modifier.weight(1f), onClick)
                }
                repeat(columns - row.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun LiteEntryTile(
    entry: JumpManager.Entry,
    modifier: Modifier = Modifier,
    onClick: (JumpManager.Entry) -> Unit,
) {
    val context = LocalContext.current
    val bg = MochiDefaults.groupedContainer()
    val shape = MochiTheme.shapes.extraLarge
    val glow = rememberMochiGlowState()
    val footnote = MochiTheme.textStyles.footnote
    val labelStyle = remember(footnote) { footnote.copy(textAlign = TextAlign.Center) }
    Column(
        modifier = modifier
            .height(94.dp)
            .mochiPressDeform()
            .background(bg, shape)
            .mochiPressGlow(glow, shape)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
            ) { onClick(entry) }
            .padding(horizontal = 8.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        LiteEntryIcon(entry, 34.dp)
        Spacer(Modifier.height(6.dp))
        Text(
            text = JumpManager.titleOf(context, entry),
            style = labelStyle,
            color = MochiTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
