package com.nx.android.feature.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nx.android.R
import com.nx.android.appstate.EnvBuildState
import com.nx.android.appstate.OnboardingState
import com.nx.android.feature.storage.StorageViewModel
import com.nx.android.feature.storage.StorageSection
import com.nx.android.feature.updates.UpdateViewModel
import com.nx.android.data.AppLocale
import com.nx.android.app.AppActions
import com.nx.android.core.ui.LocalAppLocale
import com.nx.android.core.ui.components.ActionRow
import com.nx.android.core.ui.components.ChoiceRow
import com.nx.android.core.ui.components.Hint
import com.nx.android.core.ui.components.InfoRow
import com.nx.android.core.ui.components.NoteRow
import com.nx.android.feature.filepicker.PickerMode
import com.nx.android.feature.filepicker.PickerRequest
import com.nx.android.core.ui.components.QuietButton
import com.nx.android.core.ui.components.StatusDot
import com.nx.android.core.ui.components.SubtitleRow
import com.nx.android.core.ui.components.SwitchRow
import com.nx.android.core.ui.components.rememberPageScroll
import com.nx.android.core.ui.components.step
import com.nx.android.core.ui.failureText
import com.nx.android.core.ui.theme.GlassPanel
import com.nx.android.core.ui.theme.NxPalette
import com.nx.android.feature.updates.UpdateCheckRow
import com.nx.android.feature.updates.openRepo
import kotlinx.coroutines.launch
import java.io.File

/**
 * 设置页（关于&设置，portrait-three-page-shell D4 + 拍板 Q4）：竖屏单列 + 顶部横向分区条。
 *
 * 它不再是覆盖页：三页壳后它是底部导航的第二个页签（无关闭按钮，返回留给系统）。
 * 顶部分区条是几个 chip（选中奶油底 + 深色字），下面单列内容自己滚；分区换了，滚动位置
 * 回到顶上。分区顺序：环境 / 构建 / 存储 / 关于；分区是外面给的状态（[section] 与
 * [onSelectSection]），玩家上次看的那一区还在。
 *
 * 视觉打磨（拍板 Q4 的明确要求，不是功能堆砌）：分区 chip 圆角药丸 + 选中反色；内容区每
 * 个分区一个小节头（色点 + 标题 + 一句副题），行与行之间留白放大，同组行收进玻璃面板。
 *
 * FAQ 不在此页（拍板 Q3：内容想好后再挂回；FaqScreen 代码保留不挂）。
 * 设置的内容还是原来那些：环境的状态与准备/重置、prod.keys 的路径、通用 App 的状态与更新
 *（S2）、版本与检查更新、界面语言、重跑引导。存储占用是其中一个分区（见
 * `feature/storage/StorageSection.kt`）。
 *
 * port-nx2a-app-shell（design D2/D3）：驱动下载区、助手区、构建包（Build packs）页随被砍子系统
 * 隐藏——逻辑保留在 feature/drivers、agent/，待 S2Arm 对应物接入后恢复。构建包管理页
 * （BuildCoresSection）已随构建包子系统砍除（prune-porter-residue 2.2）。
 */
enum class SettingsSection(@StringRes val title: Int) {
    ENVIRONMENT(R.string.env_section),
    BUILD(R.string.set_section_build),
    STORAGE(R.string.set_section_storage),
    ABOUT(R.string.set_section_about),
}

@Composable
fun SettingsScreen(ob: OnboardingState, build: EnvBuildState, update: UpdateViewModel,
                   storageViewModel: StorageViewModel,
                   actions: AppActions, onRequest: (PickerRequest) -> Unit,
                   section: SettingsSection, onSelectSection: (SettingsSection) -> Unit) {
    val scroll = rememberPageScroll()
    LaunchedEffect(section) { scroll.scrollTo(0) }

    // 它是页签里的一页：铺满页签区，不留边框圆角
    Box(Modifier.fillMaxSize().background(NxPalette.Surface)) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 页头：这一页的名字
            Text(
                stringResource(R.string.app_tab_about_settings),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            // 分区条：横向滚动的 chip（选中奶油底 + 深色字，与 App 里的选择药丸同一套）
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SettingsSection.entries.forEach { s ->
                    SectionChip(stringResource(s.title), s == section) { onSelectSection(s) }
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            Column(
                Modifier.weight(1f).verticalScroll(scroll),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                // 小节头：色点 + 标题 + 一句副题（拍板 Q4：层级要立起来）
                SectionHeader(section)
                when (section) {
                    SettingsSection.ENVIRONMENT -> EnvironmentSection(ob, build, actions, onRequest)
                    SettingsSection.BUILD -> BuildSection(actions)
                    SettingsSection.STORAGE -> StorageSection(storageViewModel)
                    SettingsSection.ABOUT -> AboutSection(ob, update, actions)
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

/** 分区条上的一个 chip */
@Composable
private fun SectionChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Text(
        label,
        style = MaterialTheme.typography.labelLarge,
        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        color = if (selected) NxPalette.Background else MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) NxPalette.Cream else Color.Transparent)
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

/** 小节头：色点 + 标题 + 一句副题，把「下面这些行是一件事」立起来 */
@Composable
private fun SectionHeader(section: SettingsSection) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusDot(
                when (section) {
                    SettingsSection.ENVIRONMENT -> NxPalette.Ready
                    SettingsSection.BUILD -> NxPalette.Building
                    SettingsSection.STORAGE -> NxPalette.Cream
                    SettingsSection.ABOUT -> NxPalette.Brand
                },
                8.dp,
            )
            Text(
                stringResource(section.title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
        }
        Hint(stringResource(sectionHint(section)))
    }
}

@Composable
private fun sectionHint(section: SettingsSection): Int = when (section) {
    SettingsSection.ENVIRONMENT -> R.string.set_hint_environment
    SettingsSection.BUILD -> R.string.set_hint_build
    SettingsSection.STORAGE -> R.string.set_hint_storage
    SettingsSection.ABOUT -> R.string.set_hint_about
}

/**
 * 环境：移植环境的状态、准备与重置、prod.keys 的路径、通用 App 的状态与更新（S2）。
 *
 * 环境检查的入口是顶栏的胶囊（另有一处），这一行是设置页里改路径的地方。
 */
@Composable
private fun EnvironmentSection(ob: OnboardingState, build: EnvBuildState, actions: AppActions, onRequest: (PickerRequest) -> Unit) {
    val locale = LocalAppLocale.current

    GlassPanel(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            InfoRow(
                title = stringResource(R.string.env_check_env),
                note = when {
                    build.running -> stringResource(R.string.onb_building, build.progress)
                    ob.envReady -> if (ob.lastCheck.isEmpty()) stringResource(R.string.env_ready)
                                   else stringResource(R.string.env_ready_detail, ob.lastCheck)
                    else -> stringResource(R.string.env_not_ready)
                },
                leading = {
                    if (build.running) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = NxPalette.Cream)
                    } else {
                        StatusDot(if (ob.envReady) NxPalette.Ready else NxPalette.Danger)
                    }
                },
            )
            ActionRow(
                title = stringResource(R.string.onb_prepare_env),
                label = stringResource(R.string.common_prepare),
                enabled = !build.running,
            ) { ob.unpack() }
        }
    }
    GlassPanel(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            KeysRow(actions, onRequest)
        }
    }
    // 通用 App（S2）：装机 = 通用 App 一次 + 两件套每款。状态与更新在这里（与引导步同一判定）
    UniversalRows(actions)
}

/**
 * 构建：构建成功后做什么（build-to-play-automation）。
 *
 * 「构建后自动安装」默认开：交付后自动引导安装通用 App（默认开）；关 = 交付完成即止。
 * 链的失败原因与重试在构建完成卡与游戏区卡上，不在这里。
 */
@Composable
private fun BuildSection(actions: AppActions) {
    var autoInstall by remember { mutableStateOf(actions.autoInstall()) }
    GlassPanel(Modifier.fillMaxWidth()) {
        SwitchRow(
            title = stringResource(R.string.set_auto_install_title),
            checked = autoInstall,
            note = stringResource(R.string.set_auto_install_note),
            onChange = { on ->
                actions.onSetAutoInstall(on)
                autoInstall = on
            },
        )
    }
}

/** prod.keys 的路径行：状态点 + 路径 + 修改 / 清除（keys 选一次永久记住，清除后下次构建重新问） */
@Composable
private fun KeysRow(actions: AppActions, onRequest: (PickerRequest) -> Unit) {
    val locale = LocalAppLocale.current
    val keys = actions.keys()
    InfoRow(
        title = "prod.keys",
        value = keys.ifEmpty { stringResource(R.string.set_keys_not_set) },
        leading = { StatusDot(if (keys.isNotBlank() && File(keys).isFile()) NxPalette.Ready else NxPalette.Danger, 8.dp) },
        trailing = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QuietButton(stringResource(R.string.common_modify), onClick = {
                    onRequest(PickerRequest(PickerMode.FILE, emptySet(), null, locale.str(R.string.onb_choose_prod_keys),
                        onPicked = { f -> actions.onSetKeys(f.path) }))
                })
                if (keys.isNotBlank()) {
                    QuietButton(stringResource(R.string.common_clear), onClick = { actions.onClearKeys() })
                }
            }
        },
    )
}

/**
 * 关于：版本号（点一下去 GitHub 仓库）、检查更新、界面的语言、重跑引导。
 *
 * 语言是 App 自己的语言，跟游戏自己的语言是两件事：游戏的语言在详情面板里，一个游戏一个。
 */
@Composable
private fun AboutSection(ob: OnboardingState, update: UpdateViewModel, actions: AppActions) {
    val ctx = LocalContext.current
    val locale = LocalAppLocale.current
    // 文件管理器能不能看见 App 的私有目录（运行时、存档、日志）。这一份跟着设置走。
    var fileProviderOn by remember { mutableStateOf(actions.fileProvider()) }

    GlassPanel(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // 版本号点一下去 GitHub 仓库
            InfoRow(title = stringResource(R.string.set_version), value = actions.version(), onClick = { openRepo(ctx) })
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            // 有没有新版本：玩家自己查一次，结果当场摆出来
            UpdateCheckRow(update)
        }
    }
    GlassPanel(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            // 界面语言：玩家选的那个，没选就是跟随系统。换了立刻生效（整棵树读的资源换一份）
            val modes = AppLocale.Mode.entries.toList()
            ChoiceRow(
                title = stringResource(R.string.set_language_title),
                value = languageLabel(locale.mode),
                note = stringResource(R.string.set_language_note),
                onPrev = { locale.pick(step(modes, locale.mode, -1)) },
                onNext = { locale.pick(step(modes, locale.mode, +1)) },
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            // 私有目录交给文件管理器：系统文档提供器把 App 的目录挂成一个根，玩家能在文件管理器里
            // 看见运行时、存档、日志，也能自己改。关掉它，那一个根就消失。
            SwitchRow(
                title = stringResource(R.string.set_file_provider_title),
                checked = fileProviderOn,
                note = stringResource(R.string.set_file_provider_note),
                onChange = { on ->
                    actions.onSetFileProvider(on)
                    fileProviderOn = on
                },
            )
        }
    }
    GlassPanel(Modifier.fillMaxWidth()) {
        // 重跑引导：三页壳后它是唯一重跑入口（引导不是页签，首启自动出现一次）
        ActionRow(
            title = stringResource(R.string.set_rerun_onboarding),
            label = stringResource(R.string.set_run_onboarding),
            note = stringResource(R.string.set_rerun_onboarding_hint),
        ) { ob.open() }
    }
}

/** 语言那一行中间的值：当前是哪一档 */
@Composable
private fun languageLabel(mode: AppLocale.Mode): String = when (mode) {
    AppLocale.Mode.SYSTEM -> stringResource(R.string.set_language_system)
    AppLocale.Mode.ZH -> stringResource(R.string.set_language_zh)
    AppLocale.Mode.EN -> stringResource(R.string.set_language_en)
}

/**
 * 通用 App 的两行（portrait-three-page-shell S2）：状态行 + （有动作时）安装 / 更新行。
 *
 * 状态判定与引导的通用 App 步同源（AppActions.universalState）；更新 = 覆盖装（不丢数据），
 * 走同一条安装链，链的状态（安装中 / 等确认 / 完成 / 失败原因）就地显示。
 */
@Composable
private fun UniversalRows(actions: AppActions) {
    val state = actions.universalState()
    GlassPanel(Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            InfoRow(
                title = stringResource(R.string.onb_universal),
                note = stringResource(R.string.universal_section_note),
                leading = {
                    if (actions.universalChain() is com.nx.android.appstate.BuildToPlayCoordinator.Ui.Installing ||
                        actions.universalChain() is com.nx.android.appstate.BuildToPlayCoordinator.Ui.AwaitingUser
                    ) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = NxPalette.Cream)
                    } else {
                        StatusDot(
                            when (state) {
                                com.nx.android.domain.UniversalAppCheck.State.READY,
                                com.nx.android.domain.UniversalAppCheck.State.UPDATE_AVAILABLE -> NxPalette.Ready
                                else -> NxPalette.Building
                            }
                        )
                    }
                },
                value = when (state) {
                    com.nx.android.domain.UniversalAppCheck.State.READY -> stringResource(R.string.universal_ready_short)
                    com.nx.android.domain.UniversalAppCheck.State.UPDATE_AVAILABLE -> stringResource(R.string.universal_update_short)
                    com.nx.android.domain.UniversalAppCheck.State.NOT_INSTALLED -> stringResource(R.string.universal_missing)
                    com.nx.android.domain.UniversalAppCheck.State.DISABLED -> stringResource(R.string.universal_disabled)
                    com.nx.android.domain.UniversalAppCheck.State.UNSUPPORTED -> stringResource(R.string.universal_unsupported_short)
                    com.nx.android.domain.UniversalAppCheck.State.APK_MISSING -> stringResource(R.string.universal_apk_missing)
                },
            )
            when (state) {
                com.nx.android.domain.UniversalAppCheck.State.NOT_INSTALLED ->
                    ActionRow(
                        title = stringResource(R.string.onb_universal_missing),
                        label = stringResource(R.string.universal_install_action),
                    ) { actions.onInstallUniversal() }
                com.nx.android.domain.UniversalAppCheck.State.UPDATE_AVAILABLE ->
                    ActionRow(
                        title = stringResource(R.string.universal_update_prompt),
                        label = stringResource(R.string.universal_update),
                    ) { actions.onInstallUniversal() }
                else -> Unit
            }
            when (val chain = actions.universalChain()) {
                is com.nx.android.appstate.BuildToPlayCoordinator.Ui.Installing ->
                    Hint(stringResource(R.string.universal_installing))
                is com.nx.android.appstate.BuildToPlayCoordinator.Ui.AwaitingUser ->
                    Hint(stringResource(R.string.universal_awaiting, chain.reason))
                is com.nx.android.appstate.BuildToPlayCoordinator.Ui.Done ->
                    Hint(stringResource(R.string.autoinstall_done, chain.millis / 1000f))
                is com.nx.android.appstate.BuildToPlayCoordinator.Ui.Failed ->
                    Hint(stringResource(R.string.universal_install_failed, chain.reason))
                else -> Unit
            }
        }
    }
}
