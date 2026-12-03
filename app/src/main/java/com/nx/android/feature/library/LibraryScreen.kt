package com.nx.android.feature.library

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nx.android.R
import com.nx.android.agent.ui.AgentEntry
import com.nx.android.app.AppActions
import com.nx.android.appstate.BuildToPlayCoordinator
import com.nx.android.appstate.LibraryState
import com.nx.android.appstate.PortState
import com.nx.android.core.ui.LocalAppLocale
import com.nx.android.core.ui.PreviewSurface
import com.nx.android.core.ui.components.CapsuleButton
import com.nx.android.core.ui.nav.NavHint
import com.nx.android.core.ui.nav.NavHintBar
import com.nx.android.core.ui.nav.NavKey
import com.nx.android.core.ui.nav.OnNavKey
import com.nx.android.core.ui.theme.NxPalette
import com.nx.android.domain.CardState
import com.nx.android.domain.GAME_FILE_EXTENSIONS
import com.nx.android.domain.LibraryCard
import com.nx.android.domain.LibraryLogic
import com.nx.android.feature.filepicker.PickerMode
import com.nx.android.feature.filepicker.PickerRequest
import com.nx.android.input.GamepadScan
import kotlinx.coroutines.delay
import java.io.File

/**
 * 游戏库：模拟器式卡片墙（library-emulator-ui）——网格卡片（图标 / 标题 / 状态徽章 / 最近构建时间），
 * 五态由设备联合推导（Games 目录扫描 × PackageManager × 构建会话），点卡片直接玩。
 *
 * 替换的是上游的主机式行视图（横向瓦片 + 左下详情）：页面骨架保留——顶栏 / 背景 / 空态 /
 * 按键提示 / 详情面板（从卡片的 ⓘ 进，进阶操作都在那）。这一层是有状态的（它读库、读移植）；
 * 画的那部分在 [LibraryContent] 里，是无状态的，所以预览可以单独看它。
 */
@Composable
fun LibraryScreen(lib: LibraryState, port: PortState, actions: AppActions,
                  onGoBuilds: () -> Unit, onRequest: (PickerRequest) -> Unit, uiState: LibraryUiState? = null,
                  viewModel: LibraryViewModel? = null, navActive: Boolean = false,
                  onOpenAgent: () -> Unit = {}, agentVisible: Boolean = true) {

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

    // 手柄接着吗：接上了才在页面底部给按键提示（插上就淡入，拔掉就淡出）
    val padDevices by GamepadScan.devices.collectAsStateWithLifecycle()
    val padConnected = padDevices.isNotEmpty()

    // 网格列数：手柄上下导航按它跨行（与 CardWall 的 GridCells.Fixed 同一个数）
    val columns = maxOf(2, (LocalConfiguration.current.screenWidthDp - 48) / 190)

    /**
     * 构建 / 重试：源文件在就直接带过去；不在了（玩家把它挪走腾空间去了）就请他重新选一个。
     */
    fun buildCard(card: LibraryCard) {
        val src = card.sourcePath?.let { File(it) }?.takeIf { it.isFile }
        if (src != null) {
            viewModel?.setBuildTarget(src) ?: run { lib.buildsTarget = src }
            onGoBuilds()
        } else {
            onRequest(PickerRequest(PickerMode.GAME_SOURCE, GAME_FILE_EXTENSIONS, File("/storage"),
                locale.str(R.string.builds_choose_game_file),
                onPicked = { f ->
                    if (LibraryLogic.sourceMatchesTitle(f.name, card.titleId)) {
                        viewModel?.setBuildTarget(f) ?: run { lib.buildsTarget = f }; onGoBuilds()
                    } else {
                        actions.onToast(locale.str(R.string.lib_source_mismatch))
                    }
                }))
        }
    }

    // 取消构建要先问一句（与构建页同一个问法）：这会掐掉正在跑的构建，误点了就没了
    var confirmCancel by remember { mutableStateOf(false) }

    /**
     * 点卡片 = 主操作：可玩 / 已安装直接起局（无中间确认页），已就位走安装引导，
     * 构建中去看进度，失败 / 未构建去构建（重试带同一源）。
     */
    fun cardAction(card: LibraryCard) {
        when (card.state) {
            // 玩（R5）：拉起游戏 app 直接起局；没装 / 被停用 / 起不来由 MainActivity 说人话
            CardState.PLAYABLE -> card.placed?.let { actions.onPlayPlaced(it) }
            // 已安装未就位：包在就能玩——用包名直接拉起（游戏 app 自己解 titleId）
            CardState.INSTALLED -> card.installed?.let { actions.onPlayPackage(it.packageName) }
            // 装机引导：装已就位的 game.apk（就位目录的兄弟文件优先，私有 release 兜底）
            CardState.PLACED -> card.placed?.let { actions.onInstallApk(it.installSource() ?: File(it.apkPath)) }
            CardState.BUILDING -> {
                // 去看进度：目标带上在跑的那个（与上游「查看构建」同一条路）
                val target = port.gameFile.takeIf { port.running }?.let { File(it) }
                viewModel?.setBuildTarget(target) ?: run { lib.buildsTarget = target }
                onGoBuilds()
            }
            CardState.FAILED, CardState.NOT_BUILT -> buildCard(card)
        }
    }

    val libraryActions = LibraryActions(
        onSelect = { i -> viewModel?.selectHero(i, cards.size) ?: lib.selectHero(i, cards.size) },
        onAction = { card -> cardAction(card) },
        onCancelBuild = { confirmCancel = true },
        onDetails = { card ->
            card.entry?.let { e -> viewModel?.selectGame(e) ?: run { lib.selected = e } }
        },
        onViewLog = {
            // 日志在构建页（历史里有那一局）：目标带上失败那局的源
            onGoBuilds()
        },
        onEmptyBuild = {
            // 空态引导（spec：发起首个构建）：选游戏源 → 构建页
            onRequest(PickerRequest(PickerMode.GAME_SOURCE, GAME_FILE_EXTENSIONS, File("/storage"),
                locale.str(R.string.builds_choose_game_file),
                onPicked = { f ->
                    viewModel?.setBuildTarget(f) ?: run { lib.buildsTarget = f }
                    onGoBuilds()
                }))
        },
    )

    /**
     * 移动选中的卡片：库里没有卡片时不动（不越界，也不崩）。
     */
    fun moveHero(delta: Int) {
        if (cards.isEmpty()) return
        val next = (heroIndex + delta).coerceIn(0, cards.size - 1)
        viewModel?.selectHero(next, cards.size) ?: lib.selectHero(next, cards.size)
    }

    /**
     * 手柄导航：四向移动选中的卡片（上下按网格列数跨行），确认键 = 点卡片（主操作），
     * Start 开详情面板。手柄与手指走同一条路。
     */
    OnNavKey(enabled = navActive) { key ->
        when (key) {
            NavKey.Left -> moveHero(-1)
            NavKey.Right -> moveHero(+1)
            NavKey.Up -> moveHero(-columns)
            NavKey.Down -> moveHero(+columns)
            NavKey.Confirm -> cards.getOrNull(heroIndex)?.let { cardAction(it) }
            NavKey.Menu -> cards.getOrNull(heroIndex)?.entry?.let { e ->
                viewModel?.selectGame(e) ?: run { lib.selected = e }
            }
            else -> {}
        }
    }

    LibraryContent(
        cards = cards,
        heroIndex = heroIndex,
        columns = columns,
        // 构建中卡片的实时阶段 / 进度：PortState 直读，与构建页日志同源（R3 的 --events 流）
        liveStage = port.stageName,
        liveProgress = port.progress,
        iconLoader = { card, size -> lib.cardIcon(card, size) },
        // 自动安装链（build-to-play-automation）：已就位卡的链状态（安装中 / 失败原因）
        chainOf = { card -> actions.autoInstallOf(card.titleId) },
        actions = libraryActions,
        navActive = navActive,
        padConnected = padConnected,
        onOpenAgent = onOpenAgent,
        agentVisible = agentVisible,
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

@Composable
fun LibraryRoute(viewModel: LibraryViewModel, port: PortState,
                 actions: AppActions,
                 onGoBuilds: () -> Unit, onRequest: (PickerRequest) -> Unit,
                 navActive: Boolean = false, onOpenAgent: () -> Unit = {},
                 agentVisible: Boolean = true) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    LibraryScreen(viewModel.library, port, actions, onGoBuilds, onRequest, uiState, viewModel,
        navActive = navActive, onOpenAgent = onOpenAgent, agentVisible = agentVisible)
}

/**
 * 页面上的动作：选一张卡、点卡片（主操作）、取消构建、开详情、看日志、空态发起首个构建。
 */
internal data class LibraryActions(
    val onSelect: (Int) -> Unit,
    val onAction: (LibraryCard) -> Unit,
    val onCancelBuild: (LibraryCard) -> Unit,
    val onDetails: (LibraryCard) -> Unit,
    val onViewLog: (LibraryCard) -> Unit,
    val onEmptyBuild: () -> Unit,
)

/**
 * 库页画的那一层：空态、卡片墙、右下角的按键提示。
 *
 * 无状态——只有卡片列表、选中项与动作；状态从哪来（设备联合推导、还是在构建）与动作要做什么
 *（拉起游戏 app、跳构建页），都由外面给。所以预览可以拿假数据单独看它。
 */
@Composable
internal fun LibraryContent(
    cards: List<LibraryCard>,
    heroIndex: Int,
    columns: Int,
    liveStage: String,
    liveProgress: Float,
    iconLoader: (LibraryCard, Int) -> Bitmap?,
    chainOf: (LibraryCard) -> BuildToPlayCoordinator.Ui?,
    actions: LibraryActions,
    navActive: Boolean = false,
    padConnected: Boolean = false,
    onOpenAgent: () -> Unit = {},
    agentVisible: Boolean = true,
) {
    val sel = cards.getOrNull(heroIndex)
    // 提示条上确认键那一项写的文案：与点卡片的动作完全一样（同一个 cardActionLabel）
    val mainLabel = sel?.let { cardActionLabel(it) }

    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
        if (cards.isEmpty()) {
            // 空态：架子上的几个空位、一句提示、支持的格式、发起首个构建的入口。
            // （与上游的差异：上游空态没有按钮——加游戏只有构建页一条路；卡片墙按 spec 把
            // 「发起首个构建」的入口补在引导里。）
            // 插画在左、文案在右（这 app 只横屏）。竖排的话中间那一小坨浮在一大片黑里，
            // 两边全是空的；并排之后整块内容占住画面的一半，架子也看得清。
            // 窗口窄到并排放不下（分屏）时，退回竖排居中。
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val wide = maxWidth > maxHeight * 1.25f
                Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
                    if (wide) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            EmptyShelf()
                            Spacer(Modifier.width(36.dp))
                            Column {
                                EmptyCopy(Alignment.Start, TextAlign.Start)
                                Spacer(Modifier.height(18.dp))
                                CapsuleButton(stringResource(R.string.lib_empty_build), actions.onEmptyBuild)
                            }
                        }
                    } else {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            EmptyShelf()
                            Spacer(Modifier.height(26.dp))
                            EmptyCopy(Alignment.CenterHorizontally, TextAlign.Center)
                            Spacer(Modifier.height(18.dp))
                            CapsuleButton(stringResource(R.string.lib_empty_build), actions.onEmptyBuild)
                        }
                    }
                }
            }
            return@Column
        }
        Spacer(Modifier.height(10.dp))
        CardWall(
            cards = cards,
            selectedIndex = heroIndex,
            columns = columns,
            liveStage = liveStage,
            liveProgress = liveProgress,
            iconLoader = iconLoader,
            chainOf = chainOf,
            onSelect = actions.onSelect,
            onAction = actions.onAction,
            onCancelBuild = actions.onCancelBuild,
            onDetails = actions.onDetails,
            onViewLog = actions.onViewLog,
            modifier = Modifier.weight(1f),
        )
    }
    // 右下角这一摞：助手的入口在最下面，贴着角；按键提示在它上面一行。
    // 提示条比入口宽，所以入口靠右对齐（Column 宽的是提示条），右边缘始终在角上。
    // 按键提示：接了手柄才浮出来，靠右下角（不占地方：插上手柄时页面别的东西也不挪）
    Box(Modifier.align(Alignment.BottomEnd).padding(24.dp)) {
        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AnimatedVisibility(
                visible = navActive && padConnected && cards.isNotEmpty(),
                enter = fadeIn(), exit = fadeOut(),
            ) {
                NavHintBar(
                    listOfNotNull(
                        NavHint("←→↑↓", stringResource(R.string.ui_nav_move)),
                        // 确认键那一项写的与点卡片一样：玩 / 安装 APK / 查看构建 / 重试 / 构建
                        mainLabel?.let { NavHint("A", it) },
                        NavHint("Start", stringResource(R.string.ui_nav_details)),
                        NavHint("L/R", stringResource(R.string.ui_nav_tabs)),
                    )
                )
            }
            if (agentVisible) {
                AgentEntry(onClick = onOpenAgent)
            }
        }
    }
    }
}

/** 预览：有游戏的卡片墙（六态各一张，选中第二个：构建中的那个） */
@Preview(name = "Library card wall", widthDp = 1280, heightDp = 800, showBackground = true)
@Composable
private fun LibraryContentPreview() {
    PreviewSurface {
        LibraryContent(
            cards = previewCards,
            heroIndex = 1,
            columns = 4,
            liveStage = "安卓出包",
            liveProgress = 0.42f,
            iconLoader = { _, _ -> null },
            chainOf = { null },
            actions = previewActions(),
        )
    }
}

/** 预览：空库（架子上几个空位 + 发起首个构建的入口）——平板横放，并排 */
@Preview(name = "Library empty", widthDp = 1280, heightDp = 800, showBackground = true)
@Composable
private fun LibraryEmptyPreview() {
    PreviewSurface {
        LibraryContent(
            cards = emptyList(),
            heroIndex = 0,
            columns = 4,
            liveStage = "",
            liveProgress = 0f,
            iconLoader = { _, _ -> null },
            chainOf = { null },
            actions = previewActions(),
        )
    }
}

/** 预览：手机竖屏上的空库——竖排 */
@Preview(name = "Library empty portrait", widthDp = 420, heightDp = 860, showBackground = true)
@Composable
private fun LibraryEmptyPortraitPreview() {
    PreviewSurface {
        LibraryContent(
            cards = emptyList(),
            heroIndex = 0,
            columns = 2,
            liveStage = "",
            liveProgress = 0f,
            iconLoader = { _, _ -> null },
            chainOf = { null },
            actions = previewActions(),
        )
    }
}
