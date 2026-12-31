package com.takegai.fastcode

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.collections.immutable.persistentListOf
import ui.feice.mochi.basic.MochiButton
import ui.feice.mochi.basic.MochiButtonStyle
import ui.feice.mochi.basic.MochiDialog
import ui.feice.mochi.basic.MochiDialogAction
import ui.feice.mochi.basic.MochiDialogActionRole
import ui.feice.mochi.basic.MochiDialogScrollContent
import ui.feice.mochi.basic.MochiSegmentedControl
import ui.feice.mochi.basic.MochiSegmentedDefaults
import ui.feice.mochi.basic.MochiToastState
import ui.feice.mochi.basic.Text
import ui.feice.mochi.icons.MochiLucideIcon
import ui.feice.mochi.list.MochiListLeadingStyle
import ui.feice.mochi.list.MochiListPickerRow
import ui.feice.mochi.list.MochiListRow
import ui.feice.mochi.list.MochiListSection
import ui.feice.mochi.list.MochiListSectionHeader
import ui.feice.mochi.list.MochiListStatusChip
import ui.feice.mochi.navigation.MochiBackButton
import ui.feice.mochi.navigation.MochiLazyLargeTitleScaffold
import ui.feice.mochi.navigation.MochiNavigator
import ui.feice.mochi.theme.MochiTheme
import com.takegai.fastcode.update.UpdateAgent

private const val GROUP_URL =
    "https://qun.qq.com/universal-share/share?ac=1" +
        "&authKey=mQTq2Q8mdtLuhywN3rsDvKgMRQDe1NryGw0fz5OTokkheVGvnT02HE2g3pRSwR72" +
        "&busi_data=eyJncm91cENvZGUiOiIxMDAxMzAwNzAzIiwidG9rZW4iOiJsb1pUR0E5NjIzTGlqeUdtdlk5cmFJWG1NeERleDY4NkZ0VzhlVFVJZ1gxVTJlUE8yb09GY1grMm5SRGR0YkEzIiwidWluIjoiMTM3MDE2MjMxMiJ9" +
        "&data=ciSEBNYgjszXRviel35C6HeTbJ-gM_st2YJCgwtdr-iSLB31yrrZVulY7lFWfy3lD6nOKoswSunNnCRH4vYYUQ" +
        "&svctype=4&tempid=h5_group_info"
private const val COOLAPK_URL = "https://www.coolapk.com/u/27888540"
private const val GITHUB_URL = "https://github.com/ranhou2"

internal fun liteOpenUrl(context: Context, url: String, toast: MochiToastState) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (e: ActivityNotFoundException) {
        toast.show(context.getString(R.string.link_failed))
    } catch (e: SecurityException) {
        toast.show(context.getString(R.string.link_failed))
    }
}

/** 赞赏码保存：先写系统相册，写不进去再落到应用图片目录 */
internal fun liteSaveReward(context: Context, imageRes: Int, toast: MochiToastState) {
    val bitmap = try {
        BitmapFactory.decodeResource(context.resources, imageRes)
    } catch (t: Throwable) {
        null
    }
    if (bitmap == null) {
        toast.show(context.getString(R.string.reward_save_failed))
        return
    }
    val name = "取件快码-赞赏码-" + System.currentTimeMillis() + ".png"
    try {
        val values = ContentValues()
        values.put(MediaStore.Images.Media.DISPLAY_NAME, name)
        values.put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.put(
                MediaStore.Images.Media.RELATIVE_PATH,
                Environment.DIRECTORY_PICTURES + "/取件快码"
            )
        }
        val uri = context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        if (uri != null) {
            val out = context.contentResolver.openOutputStream(uri)
            if (out != null) {
                out.use {
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                    it.flush()
                }
                toast.show(context.getString(R.string.reward_saved))
                return
            }
        }
    } catch (t: Throwable) {
        // 落到下面的私有目录兜底
    }
    try {
        val base = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)
        val dir = java.io.File(base, "取件快码")
        if (!dir.exists()) {
            dir.mkdirs()
        }
        val file = java.io.File(dir, "reward_$imageRes.png")
        java.io.FileOutputStream(file).use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            it.flush()
        }
        toast.show(context.getString(R.string.reward_saved_private), durationMillis = 3000)
    } catch (t: Throwable) {
        toast.show(context.getString(R.string.reward_save_failed))
    }
}

/** 设置首页：精简版只有 外观与主题 / 启动页 / 关于 / 支持 */
@Composable
fun LiteSettingsHubPage(state: LiteActivity.UiState, nav: MochiNavigator, toast: MochiToastState) {
    val context = LocalContext.current
    val startLabels = persistentListOf(
        context.getString(R.string.start_page_identity),
        context.getString(R.string.start_page_settings),
    )
    MochiLazyLargeTitleScaffold(
        title = stringResource(R.string.settings_title),
        subtitle = stringResource(R.string.settings_subtitle),
    ) {
        item(key = "appearance") {
            MochiListSection(header = stringResource(R.string.settings_hub_appearance)) {
                MochiListRow(
                    title = stringResource(R.string.settings_look_title),
                    subtitle = stringResource(R.string.settings_look_sub),
                    leading = { MochiLucideIcon("palette") },
                    chevron = true,
                    onClick = { nav.push(LiteActivity.ROUTE_APPEARANCE) },
                )
                MochiListPickerRow(
                    title = stringResource(R.string.settings_start_page),
                    options = startLabels,
                    selectedIndex = if (state.startPage == ThemeManager.START_SETTINGS) 1 else 0,
                    onSelect = { index ->
                        val page = if (index == 1) ThemeManager.START_SETTINGS else ThemeManager.START_IDENTITY
                        ThemeManager.setStartPage(context, page)
                        state.startPage = page
                        toast.show(context.getString(R.string.start_page_saved, startLabels[index]))
                    },
                    leading = { MochiLucideIcon("rocket") },
                )
            }
        }
        item(key = "other") {
            MochiListSection(header = stringResource(R.string.settings_section_other)) {
                MochiListRow(
                    title = stringResource(R.string.settings_about_title),
                    subtitle = stringResource(R.string.settings_about_sub),
                    leading = { MochiLucideIcon("info") },
                    chevron = true,
                    onClick = { nav.push(LiteActivity.ROUTE_ABOUT) },
                )
                MochiListRow(
                    title = stringResource(R.string.settings_support_title),
                    subtitle = stringResource(R.string.settings_support_sub),
                    leading = { MochiLucideIcon("heart") },
                    chevron = true,
                    onClick = { nav.push(LiteActivity.ROUTE_SUPPORT) },
                )
            }
        }
        item(key = "version") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalArrangement = Arrangement.Center,
            ) {
                val tier = FlavorConfig.tierName(context)
                val version = FlavorConfig.versionName(context)
                Text(
                    text = if (tier.isEmpty()) "v$version" else "$tier v$version",
                    style = MochiTheme.textStyles.footnote,
                    color = MochiTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** 外观与主题：深色模式 / 每行个数 / 桌面图标 */
@Composable
fun LiteAppearancePage(state: LiteActivity.UiState, nav: MochiNavigator, toast: MochiToastState) {
    val context = LocalContext.current
    val darkLabels = persistentListOf(
        context.getString(R.string.dark_follow),
        context.getString(R.string.dark_light),
        context.getString(R.string.dark_dark),
    )
    val columnLabels = persistentListOf(
        context.getString(R.string.col_1),
        context.getString(R.string.col_2),
        context.getString(R.string.col_3),
    )
    val iconRows = listOf(
        R.mipmap.ic_launcher to R.string.icon_default,
        R.mipmap.ic_launcher_blue to R.string.icon_blue,
        R.mipmap.ic_launcher_dark to R.string.icon_dark,
    )
    MochiLazyLargeTitleScaffold(
        title = stringResource(R.string.settings_look_title),
        navigationIcon = { MochiBackButton() },
    ) {
        item(key = "dark") {
            MochiListSection(header = stringResource(R.string.lite_dark_section)) {
                MochiListPickerRow(
                    title = stringResource(R.string.setting_dark_mode),
                    options = darkLabels,
                    selectedIndex = state.darkMode.coerceIn(0, 2),
                    onSelect = { mode ->
                        ThemeManager.setDarkMode(context, mode)
                        state.darkMode = mode
                    },
                    leading = { MochiLucideIcon("moon") },
                )
            }
        }
        item(key = "columns") {
            Column {
                MochiListSectionHeader(stringResource(R.string.lite_columns_section))
                MochiSegmentedControl(
                    selectedIndex = (state.columns - 1).coerceIn(0, 2),
                    onSelect = { index ->
                        val columns = index + 1
                        ThemeManager.setColumns(context, columns)
                        state.columns = columns
                    },
                    items = columnLabels,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp),
                    behavior = MochiSegmentedDefaults.behavior(),
                )
                Text(
                    text = stringResource(R.string.columns_desc),
                    style = MochiTheme.textStyles.footnote,
                    color = MochiTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .padding(top = 8.dp),
                )
            }
        }
        item(key = "icons") {
            MochiListSection(header = stringResource(R.string.lite_icon_section)) {
                iconRows.forEachIndexed { index, pair ->
                    MochiListRow(
                        title = stringResource(pair.second),
                        leading = {
                            Image(
                                painter = painterResource(pair.first),
                                contentDescription = null,
                                modifier = Modifier.size(28.dp),
                            )
                        },
                        leadingStyle = MochiListLeadingStyle.Tile,
                        leadingSize = 28.dp,
                        checked = state.iconStyle == index,
                        onClick = {
                            if (state.iconStyle != index) {
                                ThemeManager.setIconStyle(context, index)
                                state.iconStyle = index
                                toast.show(context.getString(R.string.icon_changed))
                            }
                        },
                    )
                }
            }
        }
    }
}

/** 关于：版本 / 检查更新 / 作者 / 链接 / 更新日志 / 免责声明 */
@Composable
fun LiteAboutPage(state: LiteActivity.UiState, nav: MochiNavigator, toast: MochiToastState) {
    val context = LocalContext.current
    val activity = context as? Activity
    var showChangelog by remember { mutableStateOf(false) }
    var showDisclaimer by remember { mutableStateOf(false) }
    MochiLazyLargeTitleScaffold(
        title = stringResource(R.string.settings_about_title),
        navigationIcon = { MochiBackButton() },
    ) {
        item(key = "app") {
            MochiListSection {
                MochiListRow(
                    title = stringResource(R.string.app_name),
                    subtitle = stringResource(R.string.about_summary),
                    value = stringResource(R.string.about_version, FlavorConfig.versionName(context)),
                    leading = {
                        Image(
                            painter = painterResource(R.mipmap.ic_launcher),
                            contentDescription = null,
                            modifier = Modifier.size(28.dp),
                        )
                    },
                    leadingStyle = MochiListLeadingStyle.Tile,
                    leadingSize = 28.dp,
                )
            }
        }
        item(key = "info") {
            MochiListSection {
                MochiListRow(
                    title = stringResource(R.string.about_update_label),
                    subtitle = stringResource(R.string.about_update_desc),
                    leading = { MochiLucideIcon("refresh-cw") },
                    chevron = true,
                    onClick = { if (activity != null) UpdateAgent.check(activity, false) },
                )
                MochiListRow(
                    title = stringResource(R.string.about_author_label),
                    value = stringResource(R.string.about_author_value),
                    leading = { MochiLucideIcon("user") },
                )
            }
        }
        item(key = "links") {
            MochiListSection {
                MochiListRow(
                    title = stringResource(R.string.about_coolapk_label),
                    subtitle = stringResource(R.string.about_coolapk_desc),
                    leading = { MochiLucideIcon("smartphone") },
                    chevron = true,
                    onClick = { liteOpenUrl(context, COOLAPK_URL, toast) },
                )
                MochiListRow(
                    title = stringResource(R.string.about_github_label),
                    subtitle = stringResource(R.string.about_github_desc),
                    leading = { MochiLucideIcon("github") },
                    chevron = true,
                    onClick = { liteOpenUrl(context, GITHUB_URL, toast) },
                )
                MochiListRow(
                    title = stringResource(R.string.about_changelog_label),
                    subtitle = stringResource(R.string.about_changelog_desc),
                    leading = { MochiLucideIcon("scroll-text") },
                    chevron = true,
                    onClick = { showChangelog = true },
                )
                MochiListRow(
                    title = stringResource(R.string.about_disclaimer_label),
                    subtitle = stringResource(R.string.about_disclaimer_desc),
                    leading = { MochiLucideIcon("shield") },
                    chevron = true,
                    onClick = { showDisclaimer = true },
                )
            }
        }
    }

    LiteChangelogDialog(visible = showChangelog, onDismiss = { showChangelog = false })
    LiteTextDialog(
        visible = showDisclaimer,
        title = stringResource(R.string.disclaimer_title),
        body = stringResource(R.string.disclaimer_body),
        onDismiss = { showDisclaimer = false },
    )
}

@Composable
private fun LiteChangelogDialog(visible: Boolean, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val colorScheme = MochiTheme.colorScheme
    val subhead = MochiTheme.textStyles.subhead
    MochiDialog(
        visible = visible,
        onDismissRequest = onDismiss,
        title = stringResource(R.string.changelog_title),
        actions = persistentListOf(
            MochiDialogAction(
                label = context.getString(android.R.string.ok),
                role = MochiDialogActionRole.Primary,
                onClick = onDismiss,
            ),
        ),
    ) {
        MochiDialogScrollContent {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "v" + FlavorConfig.versionName(context),
                    style = MochiTheme.textStyles.titleMedium,
                    color = colorScheme.onSurface,
                )
                SettingsPanel.CHANGELOG_375.forEach { row ->
                    val tag = row[0]
                    val container = when (tag) {
                        context.getString(R.string.changelog_fix) -> colorScheme.errorContainer
                        context.getString(R.string.changelog_optimize) -> colorScheme.secondaryContainer
                        else -> colorScheme.primaryContainer
                    }
                    val content = when (tag) {
                        context.getString(R.string.changelog_fix) -> colorScheme.onErrorContainer
                        context.getString(R.string.changelog_optimize) -> colorScheme.onSecondaryContainer
                        else -> colorScheme.onPrimaryContainer
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        MochiListStatusChip(
                            text = tag,
                            containerColor = container,
                            contentColor = content,
                        )
                        Text(
                            text = row[1],
                            style = subhead,
                            color = colorScheme.onSurface,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                        .height(1.dp)
                        .background(colorScheme.outlineVariant),
                )
                Text(
                    text = stringResource(R.string.changelog_history),
                    style = MochiTheme.textStyles.footnote,
                    color = colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(R.string.changelog_body),
                    style = MochiTheme.textStyles.footnote,
                    color = colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun LiteTextDialog(visible: Boolean, title: String, body: String, onDismiss: () -> Unit) {
    val context = LocalContext.current
    MochiDialog(
        visible = visible,
        onDismissRequest = onDismiss,
        title = title,
        actions = persistentListOf(
            MochiDialogAction(
                label = context.getString(android.R.string.ok),
                role = MochiDialogActionRole.Primary,
                onClick = onDismiss,
            ),
        ),
    ) {
        MochiDialogScrollContent {
            Text(
                text = body,
                style = MochiTheme.textStyles.subhead,
                color = MochiTheme.colorScheme.onSurface,
            )
        }
    }
}

/** 支持：交流群 / 赞赏码 / 支付宝赞赏码 */
@Composable
fun LiteSupportPage(state: LiteActivity.UiState, nav: MochiNavigator, toast: MochiToastState) {
    val context = LocalContext.current
    var rewardImage by remember { mutableIntStateOf(0) }
    MochiLazyLargeTitleScaffold(
        title = stringResource(R.string.settings_support_title),
        navigationIcon = { MochiBackButton() },
    ) {
        item(key = "support") {
            MochiListSection {
                MochiListRow(
                    title = stringResource(R.string.join_group_title),
                    subtitle = stringResource(R.string.join_group_desc),
                    leading = { MochiLucideIcon("users") },
                    chevron = true,
                    onClick = { liteOpenUrl(context, GROUP_URL, toast) },
                )
                MochiListRow(
                    title = stringResource(R.string.reward_row_title),
                    subtitle = stringResource(R.string.reward_row_desc),
                    leading = { MochiLucideIcon("qr-code") },
                    chevron = true,
                    onClick = { rewardImage = R.drawable.reward_qr },
                )
                MochiListRow(
                    title = stringResource(R.string.reward_alipay_title),
                    subtitle = stringResource(R.string.reward_alipay_desc),
                    leading = { MochiLucideIcon("wallet") },
                    chevron = true,
                    onClick = { rewardImage = R.drawable.reward_alipay },
                )
            }
        }
    }
    val rewardVisible = rewardImage != 0
    val rewardTitleRes = if (rewardImage == R.drawable.reward_qr) {
        R.string.reward_dialog_title
    } else {
        R.string.reward_alipay_dialog_title
    }
    val rewardHintRes = if (rewardImage == R.drawable.reward_qr) {
        R.string.reward_dialog_hint
    } else {
        R.string.reward_alipay_dialog_hint
    }
    MochiDialog(
        visible = rewardVisible,
        onDismissRequest = { rewardImage = 0 },
        title = stringResource(rewardTitleRes),
        actions = persistentListOf(
            MochiDialogAction(
                label = context.getString(android.R.string.ok),
                role = MochiDialogActionRole.Primary,
                onClick = { rewardImage = 0 },
            ),
        ),
        dismissOnOutsideTap = true,
    ) {
        if (rewardVisible) {
            MochiDialogScrollContent {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Image(
                        painter = painterResource(rewardImage),
                        contentDescription = stringResource(rewardTitleRes),
                        modifier = Modifier
                            .size(240.dp)
                            .clickable { liteSaveReward(context, rewardImage, toast) },
                    )
                    MochiButton(
                        onClick = { liteSaveReward(context, rewardImage, toast) },
                        style = MochiButtonStyle.Tonal,
                    ) {
                        Text(stringResource(R.string.reward_save))
                    }
                    Text(
                        text = stringResource(rewardHintRes),
                        style = MochiTheme.textStyles.footnote,
                        color = MochiTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
