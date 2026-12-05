package com.nx.android.feature.builds

import com.nx.android.domain.porting.PortPhase

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nx.android.R
import com.nx.android.appstate.LibraryState
import com.nx.android.appstate.PortState
import com.nx.android.domain.GameIdentity
import com.nx.android.domain.GAME_FILE_EXTENSIONS
import com.nx.android.domain.GameStatus
import com.nx.android.domain.LibraryLogic
import com.nx.android.domain.Ported
import com.nx.android.domain.isDirectSourceDir
import com.nx.android.domain.isSwitch2Source
import com.nx.android.domain.keysRequired
import com.nx.android.app.AppActions
import com.nx.android.core.ui.LocalAppLocale
import com.nx.android.core.ui.components.CapsuleButton
import com.nx.android.core.ui.components.Hint
import com.nx.android.feature.library.EmptyCopy
import com.nx.android.feature.filepicker.PickerMode
import com.nx.android.feature.filepicker.PickerRequest
import com.nx.android.core.ui.components.QuietButton
import com.nx.android.core.ui.components.Section
import com.nx.android.core.ui.components.StatusDot
import com.nx.android.core.ui.components.sizeText
import com.nx.android.core.ui.components.rememberPageScroll
import com.nx.android.core.ui.elapsedSecs
import com.nx.android.core.ui.theme.NxPalette
import java.io.File

/** A filename that includes a title ID must agree with the card being rebuilt. Renamed files are allowed. */
private fun sourceMatchesTarget(target: File, candidate: File): Boolean {
    val expected = GameIdentity.titleIdIn(target.name) ?: return true
    return LibraryLogic.sourceMatchesTitle(candidate.name, expected)
}

/**
 * 构建页：发起与跟踪移植的工作台，按移植的顺序排卡——游戏区（portrait-three-page-shell D3：
 * 库页并入后的第一个分区）、目标（游戏与它的参数）、进度与取消、产物、日志、历史。
 * 游戏区点「构建 / 看构建」把目标带进来（buildsTarget）；开始按钮在这里，前提的检查与说明也在这里。
 *
 * 目标的身份走离线判据（prune-porter-residue 2.5 方案 A）：文件名里的 [标题ID] 与文件名本身；
 * 「认游戏」的结果以构建日志 / 事件流为准（oneclick 本来就自己认）。
 */
@Composable
fun BuildsRoute(viewModel: BuildsViewModel, port: PortState,
                keys: String, envReady: Boolean,
                actions: AppActions, onRequest: (PickerRequest) -> Unit, onLog: (String) -> Unit,
                onOpenDrivers: () -> Unit = {},
                driverLabel: String? = null,
                onGoLibrary: () -> Unit = {}) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val locale = LocalAppLocale.current
    LaunchedEffect(uiState.running) { if (uiState.running) viewModel.buildStarted() }
    BuildsScreen(viewModel.library, viewModel, port, uiState, keys, envReady, actions,
        onRequest, onLog,
        onOpenDrivers = onOpenDrivers, driverLabel = driverLabel, onGoLibrary = onGoLibrary)
}

@Composable
private fun BuildsScreen(lib: LibraryState, viewModel: BuildsViewModel,
                         port: PortState, uiState: BuildsUiState,
                         keys: String, envReady: Boolean, actions: AppActions,
                         onRequest: (PickerRequest) -> Unit, onLog: (String) -> Unit,
                         onOpenDrivers: () -> Unit = {},
                         driverLabel: String? = null,
                         onGoLibrary: () -> Unit = {}) {
    val running = uiState.running
    val target = uiState.target?.let(::File) ?: uiState.gameFile.takeIf { running }?.let { File(it) }
    val selected = uiState.history.firstOrNull { it.id == viewModel.selectedBuildId }
    val current = uiState.history.firstOrNull { it.id == viewModel.port.buildId }

    val pageScroll = rememberPageScroll()
    // 换了目标游戏就滚回顶部：目标卡在最上面，别让玩家自己找
    LaunchedEffect(target?.absolutePath) { pageScroll.scrollTo(0) }
    Column(
        Modifier.fillMaxWidth().verticalScroll(pageScroll).padding(horizontal = 12.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        when {
            selected != null -> TaskDetail(
                lib, selected, viewModel, actions, onLog,
                active = selected.id == viewModel.port.buildId && running,
                onBack = { viewModel.closeBuild() },
            )
            target != null && viewModel.preparing && !running ->
                TargetCard(lib, uiState, viewModel, keys, envReady, target, actions, onRequest,
                    driverLabel = driverLabel, onOpenDrivers = onOpenDrivers)
            current != null ->
                // 进行中的那局直接给任务详情：阶段 / 进度 / 实时日志（用户拍板：点「开始移植」
                // 要看见移植——实时日志是移植可见性的核心，不能只给一条进度条）
                TaskDetail(
                    lib, current, viewModel, actions, onLog,
                    active = running,
                    onBack = { viewModel.closeBuild() },
                )
            else -> {
                // 构建页 = 只有构建历史（定案修正，推翻「游戏行列表」那版）：游戏列表只在游戏库页。
                if (running) ProgressCard(uiState, actions)
                History(lib, uiState, viewModel, actions, onGoLibrary = onGoLibrary)
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
private fun TaskDetail(lib: LibraryState, record: PortState.Record, viewModel: BuildsViewModel,
                       actions: AppActions, onLog: (String) -> Unit, active: Boolean,
                       onBack: () -> Unit) {
    val lines = viewModel.logTail(record.id)
    // 取消移植要先问一句：这会掐掉正在跑的构建，误点了就没了
    var confirmCancel by remember { mutableStateOf(false) }
    // 进行中的这一轮：秒表从它的起点算（record.seconds 是结束时才写下的时长，进行中永远是 0）
    val secs = if (active) elapsedSecs(record.startedAt) else record.seconds
    Section(stringResource(R.string.builds_result)) {
        Text(File(record.game).name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        // 状态与用时在同一行：名字下面就是「什么结果、多久」
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PhaseChip(if (active) PortPhase.RUNNING else record.phase)
            Text(
                stringResource(R.string.builds_history_seconds, (secs / 60).toString(), (secs % 60).toString()),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (active) {
            // 阶段名与进度条要等移植器报出阶段才有；取消按钮不能等它——开局那一段也得能中止
            if (viewModel.port.stageName.isNotEmpty()) {
                Text(viewModel.port.stageName, style = MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(progress = { viewModel.port.progress }, modifier = Modifier.fillMaxWidth().height(6.dp))
            }
            QuietButton(stringResource(R.string.builds_cancel_port), { confirmCancel = true }, modifier = Modifier.fillMaxWidth())
        }
        if (record.legacy) Text(stringResource(R.string.builds_log_legacy), style = MaterialTheme.typography.bodySmall)
        else if (!record.logAvailable) Text(stringResource(R.string.builds_log_unavailable), style = MaterialTheme.typography.bodySmall,
            color = NxPalette.Danger)
        // 构建记录带载荷 stamp（迭代轮）：与当前载荷比对，「管线已更新」给徽章（下面的
        // 再次构建 = 用新管线走一遍；构建完成自动交付，通用 App 侧 revision 升级、存档保留）
        if (record.stamp.isNotEmpty()) {
            Text(
                stringResource(R.string.builds_stamp_line, record.stamp.take(8)),
                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp,
            )
            if (record.stamp != actions.payloadStamp() && actions.payloadStamp().isNotEmpty()) {
                Text(
                    stringResource(R.string.builds_pipeline_stale),
                    style = MaterialTheme.typography.bodySmall,
                    color = NxPalette.Building, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                )
            }
        }
        // 产物（R4）：完成卡给「安装 APK」（FileProvider 装私有 release 的 game.apk）与就位状态
        // （/sdcard/S2Arm/Games/<titleId>/，游戏 app 原地使用的入口）；上游数据包语义的安装不再出现
        if (record.phase == PortPhase.DONE && record.out.isNotEmpty()) {
            PlacementSection(lib, record, viewModel, actions)
        }
        LogTail(lines)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = { onLog(record.id) }) { Text(stringResource(R.string.builds_log_view)) }
            if (record.logAvailable && lines.isNotEmpty()) TextButton(onClick = { actions.onShareBuildLog(record.id) }) {
                Text(stringResource(R.string.builds_log_share))
            }
        }
        // 这里不放「运行」：产物可能已经被删了，跑之前得重新判断。起局在通用 App（或卡片上的「玩」）
        if (record.phase != PortPhase.DONE && lib.portOf(File(record.game)) != null)
            Hint(stringResource(R.string.builds_old_pack_still_usable))
        // 底部一行：再次构建与返回并排，一样宽。还在跑的时候没有返回——这一页只剩这一件事
        if (!active) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            QuietButton(stringResource(R.string.builds_build_again), {
                viewModel.setTarget(File(record.game))
            }, modifier = Modifier.weight(1f))
            QuietButton(stringResource(R.string.common_back), onBack, modifier = Modifier.weight(1f))
        }
        // 该游戏的历次构建（定案 1：主页 History 段删了，历次记录挪进详情——点一条切到那一局）
        val tid = remember(record.game) {
            lib.entryOf(File(record.game))?.titleId ?: GameIdentity.titleIdIn(File(record.game).name)
        }
        val sameGame = viewModel.port.history.filter { r ->
            lib.entryOf(File(r.game))?.titleId.equals(tid, ignoreCase = true) ||
                GameIdentity.titleIdIn(File(r.game).name).equals(tid, ignoreCase = true)
        }.sortedByDescending { it.startedAt }
        if (sameGame.size > 1) {
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.builds_game_history),
                style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            for (r in sameGame) {
                Column(Modifier.fillMaxWidth().clickable { viewModel.openBuild(r.id) }.padding(vertical = 8.dp)) {
                    Text(File(r.game).name, style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1, fontWeight = FontWeight.Bold)
                    Row(verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            stringResource(R.string.builds_history_seconds, r.seconds / 60, r.seconds % 60),
                            style = MaterialTheme.typography.bodySmall, fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text("·", style = MaterialTheme.typography.bodySmall, fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        StatusDot(phaseColor(r.phase), 6.dp)
                        Text(
                            phaseLabel(r.phase),
                            style = MaterialTheme.typography.bodySmall, fontSize = 11.sp,
                            fontWeight = FontWeight.Medium, color = phaseColor(r.phase),
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
            }
        }
    }
    if (confirmCancel) CancelConfirmDialog(onCancel = actions.onCancelPort, onDismiss = { confirmCancel = false })
}

/**
 * 完成卡的产物区（R4）：安装按钮 + 就位状态。
 *
 * 装的是私有 release 里的 game.apk（FileProvider，覆盖装保留游戏 app 数据）；就位状态机照
 * PlacementState 画：查状态 / 未就位（给按钮）/ 就位中（字节进度）/ 已就位（路径 + 游戏 app
 * 「原地使用游戏」指引）/ 失败（人话 + 重试）。
 */
@Composable
private fun PlacementSection(lib: LibraryState, record: PortState.Record, viewModel: BuildsViewModel,
                             actions: AppActions) {
    val releaseDir = File(record.out).parentFile ?: return
    val state = viewModel.placement.stateFor(releaseDir)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // 构建完成即自动交付（迭代轮）：手动交付步骤删——按钮仅在失败 / 重试场景可见
        //（交付失败、通用 App 未装挂起、直写被拒回退）。None 与 Placed 不给按钮：前者是自动
        // 交付在路上（或旧记录的交付目录已清，无东西可交付），后者是已交付的常态。
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            when (state) {
                is com.nx.android.appstate.PlacementState.Ui.Failed ->
                    QuietButton(stringResource(R.string.placement_retry), onClick = {
                        viewModel.placement.placeAsync(releaseDir, record.game)
                    })
                is com.nx.android.appstate.PlacementState.Ui.NeedsInstall ->
                    // 通用 App 装好后的重试入口（交付挂起时两件套保留在交付目录）
                    QuietButton(stringResource(R.string.placement_retry), onClick = {
                        viewModel.placement.placeAsync(releaseDir, record.game)
                    })
                is com.nx.android.appstate.PlacementState.Ui.NeedsView ->
                    // 直写被拒的回退（ACTION_VIEW 已自动弹过一次）；没接住的话这里再试
                    QuietButton(stringResource(R.string.placement_retry), onClick = {
                        viewModel.placement.placeAsync(releaseDir, record.game)
                    })
                else -> Unit
            }
        }
        when (state) {
            is com.nx.android.appstate.PlacementState.Ui.Checking ->
                Hint(stringResource(R.string.placement_checking))
            is com.nx.android.appstate.PlacementState.Ui.Placing -> {
                val pct = if (state.total > 0) state.done.toFloat() / state.total else 0f
                LinearProgressIndicator(progress = { pct }, modifier = Modifier.fillMaxWidth().height(6.dp))
                Hint(stringResource(R.string.placement_placing, state.done / 1_000_000, state.total / 1_000_000))
            }
            is com.nx.android.appstate.PlacementState.Ui.Placed -> {
                Hint(stringResource(R.string.placement_placed, state.game.s2armPath))
                Hint(stringResource(R.string.placement_guide))
            }
            is com.nx.android.appstate.PlacementState.Ui.NeedsView ->
                Hint(stringResource(R.string.placement_fallback_view, state.reason))
            is com.nx.android.appstate.PlacementState.Ui.NeedsInstall ->
                Hint(stringResource(R.string.placement_needs_install))
            is com.nx.android.appstate.PlacementState.Ui.Failed ->
                Text(stringResource(R.string.placement_failed, state.reason),
                    style = MaterialTheme.typography.bodySmall, color = NxPalette.Danger)
            else -> Unit
        }
        // 自动安装链（build-to-play-automation）：就位完成后自动装游戏 app，每步一行状态；
        // 失败给原因 + 重试 / 手动装入口，不静默吞
        val placedGame = (state as? com.nx.android.appstate.PlacementState.Ui.Placed)?.game
        if (placedGame != null) {
            when (val chain = viewModel.autoInstall.stateFor(placedGame.titleId)) {
                is com.nx.android.appstate.BuildToPlayCoordinator.Ui.Installing ->
                    Hint(stringResource(R.string.autoinstall_installing))
                is com.nx.android.appstate.BuildToPlayCoordinator.Ui.AwaitingUser ->
                    Hint(stringResource(R.string.autoinstall_awaiting, chain.reason))
                is com.nx.android.appstate.BuildToPlayCoordinator.Ui.Done ->
                    Hint(stringResource(R.string.autoinstall_done, chain.millis / 1000f))
                is com.nx.android.appstate.BuildToPlayCoordinator.Ui.Present ->
                    Hint(stringResource(R.string.autoinstall_present, chain.pkg))
                is com.nx.android.appstate.BuildToPlayCoordinator.Ui.Failed -> {
                    Text(
                        stringResource(R.string.autoinstall_failed, chain.reason),
                        style = MaterialTheme.typography.bodySmall, color = NxPalette.Danger,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        QuietButton(stringResource(R.string.autoinstall_retry), onClick = {
                            viewModel.autoInstall.retry(placedGame)
                        })
                    }
                }
                null -> Unit
            }
        }
    }
}

/**
 * 取消移植的确认框：结果卡与进度卡上是同一个动作，就用同一个问法。
 * The confirmation for cancelling a port: the result card and the progress card ask the same way.
 */
@Composable
private fun CancelConfirmDialog(onCancel: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.builds_cancel_confirm_title)) },
        text = { Text(stringResource(R.string.builds_cancel_confirm_text)) },
        confirmButton = {
            TextButton(onClick = { onDismiss(); onCancel() }) {
                Text(stringResource(R.string.builds_cancel_port), color = NxPalette.Danger)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

// ---- 目标卡（未运行时）：游戏与源文件，开始按钮 ------------------------------------------------------------------

@Composable
private fun TargetCard(lib: LibraryState, port: BuildsUiState, viewModel: BuildsViewModel, keys: String, envReady: Boolean,
                       f: File, actions: AppActions, onRequest: (PickerRequest) -> Unit,
                       driverLabel: String? = null, onOpenDrivers: () -> Unit = {}) {
    val locale = LocalAppLocale.current
    val context = LocalContext.current
    val status = lib.statusOf(f)
    val storageOk = actions.storageOk()
    // 源可以是文件，也可以是 Switch 2 导出目录；keys 只在这类源需要时才拦（Switch 2 的源免 keys）
    val canStart = (f.isFile || f.isDirectory) && f.canRead() && envReady && storageOk && !port.running &&
        (!keysRequired(f) || keys.isNotBlank()) && status != GameStatus.PORTING
    // 空间预检的提示行（portrait-three-page-shell S1）：预留 = 2×镜像估算 + 1 GB，不够提醒不拦
    val spaceTight = remember(f.absolutePath) {
        val estimate = if (f.isFile) f.length() else 0L
        if (estimate <= 0L) null else {
            val free = try {
                val ext = android.os.StatFs(android.os.Environment.getExternalStorageDirectory().path).availableBytes
                val internal = android.os.StatFs(context.filesDir.path).availableBytes
                minOf(ext, internal)
            } catch (e: Exception) {
                Long.MAX_VALUE
            }
            if (com.nx.android.domain.BuildSpaceRule.isTight(free, estimate)) estimate to free else null
        }
    }

    // 一张卡一件事：目标（是哪个游戏、文件在哪）与开始按钮。构建包 / 识别面板 / 构建选项
    // 已随 porter 契约砍除（prune-porter-residue 2.2 / 2.3 / 2.5）
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Section(stringResource(R.string.builds_target)) {
            // 身份块：游戏名（文件名）、title ID（文件名里的 [标题ID]）、库的状态——离线判据
            TargetIdentity(f, status, lib.portOf(f))
            // 空间偏紧的一行（S1：提醒不拦构建；发起时还会再 toast 一句）
            spaceTight?.let { (estimate, free) ->
                Text(
                    stringResource(R.string.builds_space_tight,
                        sizeText(estimate),
                        sizeText(com.nx.android.domain.BuildSpaceRule.neededBytes(estimate)),
                        sizeText(free)),
                    style = MaterialTheme.typography.bodySmall,
                    color = NxPalette.Building, fontSize = 11.sp,
                )
            }

            // 来源行：文件在哪（路径只给到文件夹——名字就是文件名，上面已经写着；按一下看全的）＋ 更换 / 清除
            val source = f.parentFile?.path ?: f.absolutePath
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(R.string.builds_source, shortPath(source)),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).clickable { actions.onToast(f.absolutePath) },
                )
                QuietButton(stringResource(R.string.builds_change), onClick = {
                    onRequest(PickerRequest(PickerMode.GAME_SOURCE, GAME_FILE_EXTENSIONS,
                        File("/storage"), locale.str(R.string.builds_choose_game_file),
                        onPicked = { nf ->
                            if (sourceMatchesTarget(f, nf)) viewModel.setTarget(nf)
                            else actions.onToast(locale.str(R.string.lib_source_mismatch))
                        }))
                })
                QuietButton(stringResource(R.string.builds_clear), onClick = { viewModel.setTarget(null) })
            }

            // 驱动的只读指示（gpu-driver-select 3.5 / D7）：驱动是设备级播放期资源，不进构建输入
            //（不触发重建、不进 resume key）；这里只显示当前全局选择，点击跳设置页的驱动选择页
            Text(
                stringResource(R.string.builds_driver_indicator,
                    driverLabel ?: stringResource(R.string.gpu_driver_system)),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().clickable { onOpenDrivers() },
            )

            // 缺 keys 就地引导（迭代轮 spec：目标卡提示并就地给选择器，选完可直接构建）
            if (keysRequired(f) && keys.isBlank()) {
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(R.string.builds_need_keys),
                        color = NxPalette.Building, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f),
                    )
                    QuietButton(stringResource(R.string.onb_choose_prod_keys), onClick = {
                        onRequest(PickerRequest(PickerMode.FILE, setOf("keys"), null,
                            locale.str(R.string.onb_choose_prod_keys),
                            onPicked = { kf -> actions.onSetKeys(kf.path) }))
                    })
                }
            }
            if (!canStart) {
                Text(
                    when {
                        !envReady -> stringResource(R.string.builds_need_env)
                        !storageOk -> stringResource(R.string.builds_need_storage)
                        keysRequired(f) && keys.isBlank() -> stringResource(R.string.builds_need_keys)
                        !f.isFile && !f.isDirectory -> stringResource(R.string.builds_source_missing)
                        !f.canRead() -> stringResource(R.string.builds_needs_storage)
                        port.running -> stringResource(R.string.builds_one_at_a_time, File(port.gameFile).name)
                        else -> ""
                    },
                    color = NxPalette.Building, style = MaterialTheme.typography.bodySmall,
                )
            }
            if (status != GameStatus.PORTING) {
                CapsuleButton(stringResource(R.string.builds_start_action), {
                    actions.onStartPort(f)
                }, enabled = canStart, modifier = Modifier.fillMaxWidth())
            } else {
                Hint(stringResource(R.string.builds_porting))
            }
        }
    }
}

/**
 * 目标卡的身份块：这是哪个游戏（名字）、它的 title ID、库的状态。
 *
 * 离线判据（prune-porter-residue 2.5 方案 A）：名字与 title ID 都从文件名来——文件名里的
 * [标题ID] 与清洗后的文件名（已构建过的用包清单记下的游戏名）。「认游戏」的最终结果以
 * 构建日志 / 事件流为准（oneclick 本来就自己认）。
 */
@Composable
private fun TargetIdentity(f: File, status: GameStatus, ported: Ported?) {
    val name = GameIdentity.labelFor(f, ported)
    val titleId = GameIdentity.titleIdIn(f.name)
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        }
        if (titleId != null || status != GameStatus.NOT_PORTED) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (titleId != null) {
                    Text(titleId, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
                }
                // 库的状态：只有非常态才出现（"未移植" 是默认态，不占位）
                if (status != GameStatus.NOT_PORTED) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        StatusDot(statusColor(status), 8.dp)
                        Text(statusLabel(status), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
                    }
                }
            }
        }
    }
}

/** 路径省略中间：头一段与最后两段留着，中间用省略号（文件在哪，一眼看得出；全路径按一下就看全了） */
internal fun shortPath(path: String): String {
    val parts = path.split('/').filter { it.isNotEmpty() }
    if (parts.size <= 4) return path
    return "/" + parts[0] + "/…/" + parts.takeLast(2).joinToString("/")
}

// ---- 进度卡（运行时） -------------------------------------------------------------------------------------------

@Composable
private fun ProgressCard(port: BuildsUiState, actions: AppActions) {
    val secs = elapsedSecs(port.startedAt)
    // 取消也要问一句：这一下就把正在跑的构建掐掉了
    var confirmCancel by remember { mutableStateOf(false) }
    Section(stringResource(R.string.builds_port_action)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PhaseChip(port.phase)
            Text(
                File(port.gameFile).name,
                style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f), maxLines = 2,
            )
            if (port.startedAt > 0) {
                Text(stringResource(R.string.builds_minutes_seconds, secs / 60, secs % 60),
                     style = MaterialTheme.typography.bodySmall,
                     color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (port.progress > 0f || port.stageName.isNotEmpty()) {
            LinearProgressIndicator(
                progress = { port.progress },
                modifier = Modifier.fillMaxWidth().height(6.dp),
                color = NxPalette.Building,
            )
            if (port.stageName.isNotEmpty()) {
                Text(
                    stringResource(R.string.port_stage_of, port.stageOf, port.stages, port.stageName) +
                        (if (port.stageStep.isEmpty()) "" else " · ${port.stageStep}"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (port.phase == PortPhase.RUNNING) {
            QuietButton(stringResource(R.string.builds_cancel_port), { confirmCancel = true }, modifier = Modifier.fillMaxWidth())
        }
    }
    if (confirmCancel) CancelConfirmDialog(onCancel = actions.onCancelPort, onDismiss = { confirmCancel = false })
}

/** The log's last lines (mono, the failures red) */
@Composable
fun LogTail(log: List<String>, height: Dp = 160.dp, lines: Int = 30) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = Color.Black.copy(alpha = 0.35f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        val scroll = rememberScrollState()
        LaunchedEffect(log.size) { scroll.scrollTo(log.size * 1000) }
        Box(
            Modifier.fillMaxWidth().heightIn(min = 60.dp, max = height)
                .verticalScroll(scroll).padding(10.dp)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val shown = log.takeLast(lines)
                if (shown.isEmpty()) {
                    Text(stringResource(R.string.builds_no_output), style = MaterialTheme.typography.bodySmall,
                         color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    for (line in shown) {
                        Text(
                            line,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            color = if (line.startsWith("[RED]")) NxPalette.Danger else MaterialTheme.colorScheme.onSurface,
                            fontSize = 11.sp,
                        )
                    }
                }
            }
        }
    }
}

/** One color per outcome, the same the library's cards and the settings wear */
@Composable
fun PhaseChip(p: PortPhase) {
    val color = phaseColor(p)
    Surface(shape = RoundedCornerShape(50), color = color.copy(alpha = 0.18f)) {
        Row(Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StatusDot(color, 8.dp)
            Text(phaseLabel(p), fontSize = 12.sp, color = color, fontWeight = FontWeight.Bold)
        }
    }
}

/**
 * 一种结局一个颜色，一个词。状态卡与历史行共用这一套，写两次就会写歪。
 * One color and one word per outcome: the status card and the history rows share this map.
 *
 * 失败是红（构建本身没成），中断是橙（进程被杀，不是构建的错），取消是灰（玩家自己叫停的）。
 * Failed is red, interrupted is orange (the process died, not the build), cancelled is grey (the player stopped it).
 */
private fun phaseColor(p: PortPhase) = when (p) {
    PortPhase.RUNNING -> NxPalette.Building
    PortPhase.DONE -> NxPalette.Ready
    PortPhase.FAILED -> NxPalette.Danger
    PortPhase.INTERRUPTED -> NxPalette.Brand
    PortPhase.CANCELLED, PortPhase.IDLE -> NxPalette.Unbuilt
}

@Composable
private fun phaseLabel(p: PortPhase) = when (p) {
    PortPhase.RUNNING -> stringResource(R.string.common_porting)
    PortPhase.DONE -> stringResource(R.string.common_done)
    PortPhase.FAILED -> stringResource(R.string.common_failed)
    PortPhase.CANCELLED -> stringResource(R.string.common_cancelled)
    PortPhase.INTERRUPTED -> stringResource(R.string.common_interrupted)
    PortPhase.IDLE -> stringResource(R.string.common_idle)
}

private fun statusColor(s: GameStatus) = when (s) {
    GameStatus.NOT_PORTED -> NxPalette.Unbuilt
    GameStatus.PORTING -> NxPalette.Building
    GameStatus.DONE -> NxPalette.Ready
    GameStatus.PLACED -> NxPalette.Ready
}

@Composable
private fun statusLabel(s: GameStatus): String = when (s) {
    GameStatus.NOT_PORTED -> stringResource(R.string.common_not_ported)
    GameStatus.PORTING -> stringResource(R.string.common_porting)
    GameStatus.DONE -> stringResource(R.string.common_done)
    GameStatus.PLACED -> stringResource(R.string.lib_placed_status)
}

/** Recent attempts: one row opens the result and log belonging to that attempt. */
@Composable
/**
 * 构建历史（定案修正：构建页 = 只有构建历史，推翻「游戏行列表」那版）。一条 = 一次构建记录，
 * 最新在上；行 = 游戏名（优先识别出的款名 / 包清单名，不是原始文件名）+ 结果（颜色词）+ 用时，
 * 等高口径。点行 → TaskDetail（结果 / 日志 / 安装 / 玩 / 再次构建）。空态一句提示 + 去游戏库。
 */
private fun History(lib: LibraryState, port: BuildsUiState, viewModel: BuildsViewModel,
                    actions: AppActions, onGoLibrary: () -> Unit = {}) {
    if (port.history.isEmpty() && !port.running) {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            EmptyCopy(Alignment.CenterHorizontally, TextAlign.Center)
            Text(stringResource(R.string.builds_empty_history),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            CapsuleButton(stringResource(R.string.lib_empty_go_library), onGoLibrary)
        }
        return
    }
    Section(stringResource(R.string.builds_history)) {
        // 行模型与排序（最新在上；名字优先识别出的款名）走 BuildHistoryLogic（可测）
        for (row in com.nx.android.appstate.porting.BuildHistoryLogic.rows(port.history) { r ->
                lib.entryOf(File(r.game))?.label?.takeIf { it.isNotBlank() } ?: File(r.game).name
            }) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { viewModel.openBuild(row.id) }
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(row.name, style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        stringResource(R.string.builds_history_seconds, row.seconds / 60, row.seconds % 60),
                        style = MaterialTheme.typography.bodySmall, fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                StatusDot(phaseColor(row.phase), 6.dp)
                Text(
                    phaseLabel(row.phase),
                    style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium,
                    color = phaseColor(row.phase),
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
        }
        Hint(stringResource(R.string.builds_history_retention))
    }
}

