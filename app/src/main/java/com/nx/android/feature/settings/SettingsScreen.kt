package com.nx.android.feature.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nx.android.R
import com.nx.android.appstate.OnboardingState
import com.nx.android.feature.updates.UpdateViewModel
import com.nx.android.data.AppLocale
import com.nx.android.app.AppActions
import com.nx.android.core.ui.LocalAppLocale
import com.nx.android.core.ui.components.ActionRow
import com.nx.android.core.ui.components.ChoiceRow
import com.nx.android.core.ui.components.Hint
import com.nx.android.core.ui.components.InfoRow
import com.nx.android.core.ui.components.SwitchRow
import com.nx.android.core.ui.components.step
import com.nx.android.core.ui.theme.GlassPanel
import com.nx.android.core.ui.theme.NxPalette
import com.nx.android.domain.UpdateVersion
import com.nx.android.feature.updates.UpdateCheckRow

/**
 * 关于页（portrait-three-page-shell 迭代轮）：名片式单页。
 *
 * 顶部 logo（drawable-nodpi 的 mark）→ 应用名 → 作者（zFitness，点跳 GitHub）→ 仓库
 *（zFitness/S2Arm-Builder）→ 上游（jhaizhou-ops/S2Arm）→ 检查更新 → 语言切换 → GPU 驱动
 * 行（全局设备级设置归这里，状态机在驱动选择页不动）→ 文件提供器与重跑引导（安静行）。
 *
 * 旧设置的分区 tab / 选项组 / 存储统计 / 环境手动重建 / 构建后自动安装开关 / keys 行 /
 * 通用 App 行全部删（拍板记录·迭代轮）：keys 走环境胶囊清单与构建缺失引导（目标卡就地
 * 给选择器）；通用 App 安装/更新走构建交付链与引导页；环境重建由载荷 stamp 变更自动触发；
 * 空间保护由构建前预检规则承担。
 */
@Composable
fun SettingsScreen(ob: OnboardingState, update: UpdateViewModel,
                   actions: AppActions,
                   driverLabel: String? = null, onOpenDrivers: () -> Unit = {}) {
    val locale = LocalAppLocale.current
    val context = LocalContext.current

    Box(Modifier.fillMaxSize().background(NxPalette.Surface)) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 名片头：logo + 应用名 + 版本（版本行点一下去仓库）
            Image(
                painterResource(R.drawable.ic_launcher_mark), null,
                Modifier.size(72.dp).padding(6.dp),
            )
            Text(
                stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Text(
                stringResource(R.string.set_version) + " " + actions.version(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(2.dp))

            // 名片主体：作者 / 仓库 / 上游，三条都是链接（点开浏览器；起不来就安静过去）
            GlassPanel(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    InfoRow(title = stringResource(R.string.about_author_title),
                        value = stringResource(R.string.about_author_value),
                        onClick = { openUrl(context, UpdateVersion.AUTHOR_URL) })
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    InfoRow(title = stringResource(R.string.about_repo_title),
                        value = stringResource(R.string.about_repo_value),
                        onClick = { openUrl(context, UpdateVersion.REPO_URL) })
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    InfoRow(title = stringResource(R.string.about_upstream_title),
                        value = stringResource(R.string.about_upstream_value),
                        onClick = { openUrl(context, UpdateVersion.UPSTREAM_URL) })
                }
            }

            // 检查更新（UpdateVersion 已指 zFitness/S2Arm-Builder：releases 页为数据源）；
            // 网盘地址（迭代轮 i.12）：点一下整段夸克口令进剪贴板（口令不本地化，见 strings）
            GlassPanel(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    UpdateCheckRow(update)
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    InfoRow(title = stringResource(R.string.about_cloud_drive_title),
                        value = stringResource(R.string.about_cloud_drive_tap),
                        onClick = {
                            copyCloudDrive(context, locale.str(R.string.about_cloud_drive_title))
                            actions.onToast(locale.str(R.string.about_cloud_drive_copied))
                        })
                }
            }

            // 语言切换（拍板点名保留，从设置挪来）：换了立刻生效，整棵树读的资源换一份
            GlassPanel(Modifier.fillMaxWidth()) {
                val modes = AppLocale.Mode.entries.toList()
                ChoiceRow(
                    title = stringResource(R.string.set_language_title),
                    value = languageLabel(locale.mode),
                    note = stringResource(R.string.set_language_note),
                    onPrev = { locale.pick(step(modes, locale.mode, -1)) },
                    onNext = { locale.pick(step(modes, locale.mode, +1)) },
                )
            }

            // GPU 驱动（从设置环境区迁来，迭代轮拍板：全局设备级设置归关于页）：
            // 行上是当前生效的选择，状态与切换在驱动选择页（Shizuku 通道，状态机不动）
            GlassPanel(Modifier.fillMaxWidth()) {
                InfoRow(
                    title = stringResource(R.string.gpu_driver_title),
                    value = driverLabel ?: stringResource(R.string.gpu_driver_system),
                    note = stringResource(R.string.gpu_driver_row_hint),
                    onClick = onOpenDrivers,
                )
            }

            // 安静的尾部两行：文件提供器（老设置）与重跑引导（唯一重跑入口）
            GlassPanel(Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    var fileProviderOn by remember { mutableStateOf(actions.fileProvider()) }
                    SwitchRow(
                        title = stringResource(R.string.set_file_provider_title),
                        checked = fileProviderOn,
                        note = stringResource(R.string.set_file_provider_note),
                        onChange = { on ->
                            actions.onSetFileProvider(on)
                            fileProviderOn = on
                        },
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                    ActionRow(
                        title = stringResource(R.string.set_rerun_onboarding),
                        label = stringResource(R.string.set_run_onboarding),
                        note = stringResource(R.string.set_rerun_onboarding_hint),
                    ) { ob.open() }
                }
            }
            Hint(stringResource(R.string.about_footnote))
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** 语言那一行中间的值：当前是哪一档 */
@Composable
private fun languageLabel(mode: AppLocale.Mode): String = when (mode) {
    AppLocale.Mode.SYSTEM -> stringResource(R.string.set_language_system)
    AppLocale.Mode.ZH -> stringResource(R.string.set_language_zh)
    AppLocale.Mode.EN -> stringResource(R.string.set_language_en)
}

/** 名片上的链接：设备上没有能开网页的应用就什么也不做（不报错，不挡这一页） */
private fun openUrl(context: Context, url: String) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))) }
}

/** 名片上的网盘行：整段夸克口令进剪贴板（玩家去夸克网盘 App 里粘贴提取）；写不进就安静过去 */
private fun copyCloudDrive(context: Context, label: String) {
    runCatching {
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(
            ClipData.newPlainText(label, context.getString(R.string.about_cloud_drive_code)))
    }
}
