package com.nx.android.feature.library

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nx.android.R
import com.nx.android.app.AppActions
import com.nx.android.appstate.LibraryState
import com.nx.android.appstate.PortState
import com.nx.android.core.ui.LocalAppLocale
import com.nx.android.core.ui.components.CapsuleButton
import com.nx.android.core.ui.components.QuietButton
import com.nx.android.core.ui.components.Section
import com.nx.android.core.ui.theme.NxPalette
import com.nx.android.domain.BuildGate
import com.nx.android.domain.CardState
import com.nx.android.domain.GameEntry
import com.nx.android.domain.GAME_FILE_EXTENSIONS
import com.nx.android.domain.LibraryCard
import com.nx.android.domain.isDirectSourceDir
import com.nx.android.domain.isSwitch2Source
import com.nx.android.feature.builds.SourceScanDialogs
import com.nx.android.feature.filepicker.PickerMode
import com.nx.android.feature.filepicker.PickerRequest
import java.io.File

/**
 * 游戏库页（on-device-builder-source-scan 页面结构定案）：「导入 + 管理」页，**全量游戏目录**——
 * 构建过的与没构建过的都在（每款带构建状态 chip），扫描发现即入库（无勾选 gate，按 titleId
 * 去重、跨目录合并；误扫的单款移除兜底）。
 *
 * ① 「添加目录」入口（空态页面中央大按钮；非空时顶部常驻）：选目录 → 识别进度 → 发现即登记；
 * ② 每款一行：图标、名称、版本（含更新状态）、源目录、状态 chip、**主按钮「构建」就地发起**
 *    （发起后跳构建页看进度）；
 * ③ 管理操作（移除、源目录信息等现有语义）走点行开的详情抽屉（复用，不另起一套）。
 *
 * 「游戏库」这个页面名是用户拍板（推翻 portrait 轮「文案零游戏库」的旧决定，见该 change
 * tasks.md 的记录）。构建页不再有任何添加 / 扫描入口：它只构建。
 */
@Composable
fun LibraryRoute(libraryViewModel: LibraryViewModel, lib: LibraryState, port: PortState,
                 actions: AppActions, onRequest: (PickerRequest) -> Unit,
                 onGoBuilds: () -> Unit, envReady: Boolean = false, keys: String = "") {
    val locale = LocalAppLocale.current
    val scan = libraryViewModel.scan
    val games = lib.games

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (games.isEmpty()) {
            // 空态：页面中央大按钮「添加目录」（第一次用：选个目录扫扫看）
            Column(
                Modifier.fillMaxWidth().padding(vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(22.dp),
            ) {
                Spacer(Modifier.height(56.dp))
                EmptyShelf()
                Text(locale.str(R.string.lib_page_empty_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                CapsuleButton(locale.str(R.string.lib_add_dir),
                    { requestAddDir(onRequest, locale, libraryViewModel, onGoBuilds) })
            }
        } else {
            // 非空：顶部常驻「添加目录」（支持陆续添加多个目录，跨目录按 titleId 合并）
            Section(stringResource(R.string.lib_add_dir)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CapsuleButton(locale.str(R.string.builds_choose_game_folder),
                        { requestAddDir(onRequest, locale, libraryViewModel, onGoBuilds) },
                        modifier = Modifier.weight(1f))
                    QuietButton(locale.str(R.string.builds_choose_game_file), {
                        onRequest(PickerRequest(PickerMode.GAME_SOURCE, GAME_FILE_EXTENSIONS, File("/storage"),
                            locale.str(R.string.builds_choose_game_file), onPicked = { f ->
                                if (isSwitch2Source(f)) {
                                    libraryViewModel.setBuildTarget(f); onGoBuilds()
                                } else scan.start(f.parentFile ?: f)
                            }))
                    }, modifier = Modifier.weight(1f))
                }
            }
            Section(stringResource(R.string.lib_games_title)) {
                Text(locale.str(R.string.lib_games_hint), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (port.running) {
                    // 一次只能跑一个构建：构建在跑时登记照常可用，这里只是提示，不拦
                    Text(locale.str(R.string.builds_one_at_a_time, File(port.gameFile).name),
                        style = MaterialTheme.typography.bodySmall, color = NxPalette.Building)
                }
                RegisteredGameRows(games, lib, actions,
                    onBuild = { e ->
                        val src = e.source
                        if (src == null) actions.onToast(locale.str(R.string.lib_source_missing))
                        // 一键构建（定案 2）：前提满足直接起构建并切构建页看进度；不满足才落回
                        // 目标卡（写明原因与就地解法，如选 keys）
                        else if (BuildGate.canStart(src, envReady, actions.storageOk(),
                                keys.isNotBlank(), port.running)) {
                            actions.onStartPort(src); onGoBuilds()
                        } else {
                            libraryViewModel.setBuildTarget(src); onGoBuilds()
                        }
                    },
                    onOpen = { e -> libraryViewModel.selectGame(e) })
            }
            Spacer(Modifier.height(12.dp))
        }
    }

    // 扫描对话框：识别进度 / 结果页（带「去构建」）/ 错误——发现即入库，没有勾选 gate
    SourceScanDialogs(scan, actions.onToast, onGoBuilds)
}

/** 「添加目录」请求：Switch 2 源目录（导出目录 / 恰一个 .nup）不进扫描，直接当目标跳构建页。 */
private fun requestAddDir(onRequest: (PickerRequest) -> Unit, locale: com.nx.android.data.AppLocale,
                          libraryViewModel: LibraryViewModel, onGoBuilds: () -> Unit) {
    onRequest(PickerRequest(PickerMode.DIR, emptySet(), File("/storage"),
        locale.str(R.string.builds_choose_game_folder), onPicked = { d ->
            if (isDirectSourceDir(d)) {
                libraryViewModel.setBuildTarget(d); onGoBuilds()
            } else libraryViewModel.scan.start(d)
        }))
}

/**
 * 全量游戏目录的一行：图标 / 名称（单行省略）/ 版本与源目录（第二行）/ 状态 chip / 主按钮「构建」。
 * 点行 = 详情抽屉（管理语义在那里面：移除 / 忘记构建记录 / 导出…）。
 */
@Composable
private fun RegisteredGameRows(games: List<GameEntry>, lib: LibraryState, actions: AppActions,
                               onBuild: (GameEntry) -> Unit, onOpen: (GameEntry) -> Unit) {
    games.forEach { e ->
        val card = lib.cards.firstOrNull { it.titleId.equals(e.titleId, ignoreCase = true) }
        val state = card?.state ?: CardState.NOT_BUILT
        Row(
            Modifier.fillMaxWidth().clickable { onOpen(e) }.padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            CardIcon(card ?: LibraryCard(e.titleId, e.label, CardState.NOT_BUILT, entry = e),
                { c, size -> lib.cardIcon(c, size) }, lib.iconEpoch)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(e.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                val version = e.pack?.display?.takeIf { it.isNotBlank() } ?: e.sourceRef?.ver.orEmpty()
                val dir = e.sourceDir.ifEmpty { e.sourcePath?.let { File(it).parentFile?.absolutePath }.orEmpty() }
                val line = listOfNotNull(
                    version.takeIf { it.isNotEmpty() },
                    dir.takeIf { it.isNotEmpty() },
                ).joinToString(" · ")
                Text(line.ifEmpty { e.titleId }, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(cardStateLabel(state), style = MaterialTheme.typography.labelMedium,
                color = cardStateColor(state), modifier = Modifier.width(52.dp))
            QuietButton(stringResource(R.string.common_build), { onBuild(e) })
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
    }
}
