package com.nx.android.feature.library

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nx.android.R
import com.nx.android.app.AppActions
import com.nx.android.appstate.BuildToPlayCoordinator
import com.nx.android.appstate.LibraryState
import com.nx.android.appstate.PortState
import com.nx.android.core.ui.LocalAppLocale
import com.nx.android.core.ui.PreviewSurface
import com.nx.android.core.ui.components.CapsuleButton
import com.nx.android.core.ui.theme.NxPalette
import com.nx.android.domain.CardState
import com.nx.android.domain.GameIdentity
import com.nx.android.domain.GAME_FILE_EXTENSIONS
import com.nx.android.domain.LibraryCard
import com.nx.android.domain.LibraryLogic
import com.nx.android.domain.isDirectSourceDir
import com.nx.android.feature.filepicker.PickerMode
import com.nx.android.feature.filepicker.PickerRequest
import kotlinx.coroutines.delay
import java.io.File

/**
 * 构建页的游戏区（portrait-three-page-shell D3）：库页并入构建页后的形态。
 *
 * 原库页的一切都在：卡片墙（含五态徽章与构建中实时进度）、空态（发起首个构建）、
 * 卡片主操作（玩 / 看构建 / 重试 / 构建）、详情面板入口（ⓘ，面板仍由 MainScreen 画在
 * 最上层——改动最小，形态维持抽屉）。变的只是落点：它现在是构建页滚动列的第一个分区，
 * 点「构建 / 看构建」不再跳页签，而是页内把目标交给构建工作流（[onGoBuild]）。
 *
 * 手柄导航与按键提示随三页壳移除（拍板 Q8：底层 NavKey / UiInput 留 dormant）。
 * 这一版是有状态的（它读库、读移植、管卡片动作）；画的那部分在 [LibraryContent]，
 * 是无状态的，预览可以单独看它。
 */
@Composable
fun GameAreaSection(lib: LibraryState, port: PortState, actions: AppActions,
                    onRequest: (PickerRequest) -> Unit, onGoBuild: () -> Unit,
                    onOpenRecord: (String) -> Unit = {},
                    currentStamp: String = "",
                    uiState: LibraryUiState? = null, viewModel: LibraryViewModel? = null,
                    onGoLibrary: () -> Unit = {}) {

    // a port ends: the cards' statuses are re-read
    LaunchedEffect(port.phase) { viewModel?.refresh() ?: lib.rescan() }

    // 构建中：工作区是构建开始之后才有的，过一会儿再看一次，那张「构建中」的卡才会出现
    LaunchedEffect(port.running) {
        while (port.running) {
            viewModel?.refresh() ?: lib.rescan()
            delay(3000)
        }
    }

    val cards = uiState?.cards ?: lib.cards
    val heroIndex = uiState?.heroIndex ?: lib.heroIndex
    LaunchedEffect(cards.size) { viewModel?.selectHero(heroIndex, cards.size) ?: lib.selectHero(heroIndex, cards.size) }

    val locale = LocalAppLocale.current

    /**
     * 构建 / 重试：源文件在就直接带过去；不在了（玩家把它挪走腾空间去了）就请他重新选一个。
     */
    fun buildCard(card: LibraryCard) {
        val src = card.sourcePath?.let { File(it) }?.takeIf { it.isFile }
        if (src != null) {
            viewModel?.setBuildTarget(src) ?: run { lib.buildsTarget = src }
            onGoBuild()
        } else {
            onRequest(PickerRequest(PickerMode.GAME_SOURCE, GAME_FILE_EXTENSIONS, File("/storage"),
                locale.str(R.string.builds_choose_game_file),
                onPicked = { f ->
                    if (LibraryLogic.sourceMatchesTitle(f.name, card.titleId)) {
                        viewModel?.setBuildTarget(f) ?: run { lib.buildsTarget = f }; onGoBuild()
                    } else {
                        actions.onToast(locale.str(R.string.lib_source_mismatch))
                    }
                }))
        }
    }

    /**
     * 点卡片本体（迭代轮交互修正：与「玩」分离）：已构建 / 已交付 → 详情抽屉（不跳转、
     * 不起局）；构建中 → 进度与日志（工作流视图）；失败 → 错误详情（那一局的构建记录）；
     * 未构建 → 构建（目标带同一源）。「玩」在卡上的明确按钮上（仅已交付态）。
     */
    fun bodyAction(card: LibraryCard) {
        when (card.state) {
            CardState.BUILT, CardState.DELIVERED ->
                card.entry?.let { e -> viewModel?.selectGame(e) ?: run { lib.selected = e } }
                    ?: actions.onToast(locale.str(R.string.lib_details_unavailable))
            CardState.BUILDING -> {
                // 去看进度：目标带上在跑的那个（与上游「查看构建」同一条路）
                val target = port.gameFile.takeIf { port.running }?.let { File(it) }
                viewModel?.setBuildTarget(target) ?: run { lib.buildsTarget = target }
                onGoBuild()
            }
            CardState.FAILED ->
                // 错误详情：那一局的构建记录（任务详情里有失败原因与日志）
                if (card.build?.sessionId?.isNotEmpty() == true) onOpenRecord(card.build.sessionId)
                else buildCard(card)
            CardState.NOT_BUILT -> buildCard(card)
        }
    }

    /** 卡上的明确动作：失败的重试（带同一源去构建） */
    fun primaryAction(card: LibraryCard) {
        when (card.state) {
            CardState.FAILED, CardState.NOT_BUILT -> buildCard(card)
            // 已构建 / 已交付 / 构建中的本体点击各归其位；按钮只对失败生效，其余不达
            else -> bodyAction(card)
        }
    }

    /**
     * 点行（定案 1：构建任务列表，一行一款）：打开该游戏最近一局的构建详情（历次记录在详情里）。
     * 会话记录找不到（很久以前的交付）回既有行为——详情抽屉。
     */
    fun openGameTasks(card: LibraryCard) {
        val rec = port.history.filter { r ->
            lib.entryOf(File(r.game))?.titleId.equals(card.titleId, ignoreCase = true) ||
                GameIdentity.titleIdIn(File(r.game).name).equals(card.titleId, ignoreCase = true)
        }.maxByOrNull { it.startedAt }
        if (rec != null) onOpenRecord(rec.id) else bodyAction(card)
    }

    // 取消构建要先问一句（与构建页同一个问法）：这会掐掉正在跑的构建，误点了就没了
    var confirmCancel by remember { mutableStateOf(false) }

    val libraryActions = LibraryActions(
        onSelect = { i -> viewModel?.selectHero(i, cards.size) ?: lib.selectHero(i, cards.size) },
        onBody = { card -> openGameTasks(card) },   // 点行 = 构建任务详情（历次记录在里面，定案 1）
        onAction = { card -> primaryAction(card) },
        onPlay = { card -> card.placed?.let { actions.onPlayPlaced(it) } },
        onUpdate = { card -> buildCard(card) },
        onCancelBuild = { confirmCancel = true },
        onDetails = { card ->
            card.entry?.let { e -> viewModel?.selectGame(e) ?: run { lib.selected = e } }
        },
        onViewLog = {
            // 日志在构建页（历史里有那一局）：目标带上失败那局的源
            onGoBuild()
        },
        onGoLibrary = onGoLibrary,   // 库区为空的引导：显式跳游戏库页（页面结构定案，见下）
    )

    LibraryContent(
        cards = cards,
        // 构建中卡片的实时阶段 / 进度：PortState 直读，与构建页日志同源（R3 的 --events 流）
        liveStage = port.stageName,
        liveProgress = port.progress,
        iconLoader = { card, size -> lib.cardIcon(card, size) },
        iconEpoch = lib.iconEpoch,
        // 自动安装链（build-to-play-automation）：已就位卡的链状态（安装中 / 失败原因）
        chainOf = { card -> actions.autoInstallOf(card.titleId) },
        actions = libraryActions,
        currentStamp = currentStamp,
    )

    // 取消构建的确认框：与构建页同一个问法（结果卡与进度卡上是同一个动作）
    if (confirmCancel) {
        AlertDialog(
            onDismissRequest = { confirmCancel = false },
            title = { Text(stringResource(R.string.builds_cancel_confirm_title)) },
            text = { Text(stringResource(R.string.builds_cancel_confirm_text)) },
            confirmButton = {
                TextButton(onClick = { confirmCancel = false; actions.onCancelPort() }) {
                    Text(stringResource(R.string.builds_cancel_port), color = NxPalette.Danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmCancel = false }) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }

    // 配置面板不在这里画：它要盖住顶栏，所以由页面的根（MainScreen）在最上层画（见 ui/App.kt）
}

/**
 * 构建页的游戏区（只放**有构建状态**的款——on-device-builder-source-scan 定案 1）：一张
 * 「构建任务」列表，一行一款，排序 = 构建中 → 失败 → 已构建/已交付（按最近构建时间倒序）；
 * 未构建的款只住游戏库页。行完全统一（[GameRow]：固定高度 / 进度槽常驻 / 至多一个主按钮）。
 * 主页不再有 History 段——历次构建在点行进去的构建详情里。
 */
@Composable
internal fun LibraryContent(
    cards: List<LibraryCard>,
    liveStage: String,
    liveProgress: Float,
    iconLoader: (LibraryCard, Int) -> Bitmap?,
    iconEpoch: Int = 0,
    chainOf: (LibraryCard) -> BuildToPlayCoordinator.Ui?,
    actions: LibraryActions,
    currentStamp: String = "",
) {
    Column(Modifier.fillMaxWidth()) {
        // 构建页只放有构建状态的款（未构建的住游戏库页）；排序定案 1：构建中 → 失败 → 已构建/已交付
        val buildable = cards.filter { it.state != CardState.NOT_BUILT }
            .sortedWith(compareBy<LibraryCard> { when (it.state) {
                CardState.BUILDING -> 0; CardState.FAILED -> 1; else -> 2
            } }.thenByDescending { it.lastBuildAt })
        if (buildable.isEmpty()) {
            // 空态：一句提示 + 去游戏库（显式跳转）
            Column(
                Modifier.fillMaxWidth().padding(vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(22.dp),
            ) {
                EmptyShelf()
                EmptyCopy(Alignment.CenterHorizontally, TextAlign.Center)
                CapsuleButton(stringResource(R.string.lib_empty_go_library), actions.onGoLibrary)
            }
            return@Column
        }
        buildable.forEach { card ->
            GameRow(
                card = card,
                liveStage = if (card.state == CardState.BUILDING) liveStage else "",
                liveProgress = if (card.state == CardState.BUILDING) liveProgress else 0f,
                iconLoader = iconLoader,
                iconEpoch = iconEpoch,
                chain = chainOf(card),
                stale = card.pipelineStale(currentStamp),
                onClick = { actions.onBody(card) },
                onAction = { actions.onAction(card) },
                onPlay = { actions.onPlay(card) },
                onCancelBuild = { actions.onCancelBuild(card) },
            )
        }
    }
}

/**
 * 页面上的动作：选一张卡、点卡片（主操作）、取消构建、开详情、看日志、库区空态跳游戏库。
 */
internal data class LibraryActions(
    val onSelect: (Int) -> Unit,
    /** 点卡片本体：已构建/已交付 → 详情抽屉，构建中 → 进度，失败 → 错误详情，未构建 → 构建 */
    val onBody: (LibraryCard) -> Unit,
    /** 卡上的明确动作（失败的重试） */
    val onAction: (LibraryCard) -> Unit,
    /** 「玩」（仅已交付态的明确按钮）：拉起通用 App */
    val onPlay: (LibraryCard) -> Unit,
    /** 「更新」（已交付且管线已更新）：用同一源重新构建（完成后自动交付） */
    val onUpdate: (LibraryCard) -> Unit,
    val onCancelBuild: (LibraryCard) -> Unit,
    val onDetails: (LibraryCard) -> Unit,
    val onViewLog: (LibraryCard) -> Unit,
    /** 库区为空的引导：显式跳游戏库页（页面结构定案——添加 / 扫描入口全在那边） */
    val onGoLibrary: () -> Unit,
)

/** 预览：有游戏的卡片墙（六态各一张，选中第二个：构建中的那个） */
@Preview(name = "Game area card wall", widthDp = 420, heightDp = 900, showBackground = true)
@Composable
private fun LibraryContentPreview() {
    PreviewSurface {
        LibraryContent(
            cards = previewCards,
            liveStage = "安卓出包",
            liveProgress = 0.42f,
            iconLoader = { _, _ -> null },
            chainOf = { null },
            actions = previewActions(),
            currentStamp = "",
        )
    }
}

/** 预览：空的游戏区（架子上几个空位 + 发起首个构建的入口） */
@Preview(name = "Game area empty", widthDp = 420, heightDp = 700, showBackground = true)
@Composable
private fun LibraryEmptyPreview() {
    PreviewSurface {
        LibraryContent(
            cards = emptyList(),
            liveStage = "",
            liveProgress = 0f,
            iconLoader = { _, _ -> null },
            chainOf = { null },
            actions = previewActions(),
        )
    }
}
