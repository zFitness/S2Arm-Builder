package com.nx.android.app

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Gamepad
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nx.android.R
import com.nx.android.appstate.LibraryState
import com.nx.android.appstate.EnvBuildState
import com.nx.android.appstate.OnboardingState
import com.nx.android.appstate.PageFacts
import com.nx.android.appstate.PageState
import com.nx.android.appstate.PageStateStore
import com.nx.android.appstate.PlayerState
import com.nx.android.appstate.PortState
import com.nx.android.appstate.lastBuildOf
import com.nx.android.core.ui.ProvideAppLocale
import com.nx.android.core.ui.components.CapsuleButton
import com.nx.android.core.ui.components.QuietButton
import com.nx.android.core.ui.elapsedSecs
import com.nx.android.core.ui.nav.NavKey
import com.nx.android.core.ui.nav.OnNavKey
import com.nx.android.core.ui.theme.GlassSheet
import com.nx.android.core.ui.theme.NxPalette
import com.nx.android.core.ui.theme.NxTheme
import com.nx.android.core.storage.AppPaths
import com.nx.android.data.AppLocale
import com.nx.android.data.PrefsStore
import com.nx.android.data.StorageVolumes
import com.nx.android.domain.EnvCheck
import com.nx.android.domain.GAME_FILE_EXTENSIONS
import com.nx.android.domain.GameEntry
import com.nx.android.domain.GameIdentity
import com.nx.android.domain.UniversalAppCheck
import com.nx.android.domain.environment.EnvironmentSetup
import com.nx.android.feature.builds.BuildsRoute
import com.nx.android.feature.builds.BuildsViewModel
import com.nx.android.feature.environment.EnvBuildDialog
import com.nx.android.feature.environment.EnvBuildViewModel
import com.nx.android.feature.environment.EnvChecklistDialog
import com.nx.android.feature.environment.EnvChip
import com.nx.android.feature.environment.EnvironmentCheckViewModel
import com.nx.android.feature.filepicker.FilePickerScreen
import com.nx.android.feature.filepicker.PickerMode
import com.nx.android.domain.UpdatePhase
import com.nx.android.feature.filepicker.PickerRequest
import com.nx.android.feature.gamedetail.GameDetailRoute
import com.nx.android.feature.library.HeroBackground
import com.nx.android.feature.library.LibraryRoute
import com.nx.android.feature.library.LibraryViewModel
import com.nx.android.feature.logs.LogOverlay
import com.nx.android.feature.onboarding.OnboardingScreen
import com.nx.android.feature.onboarding.OnboardingViewModel
import com.nx.android.feature.settings.SettingsScreen
import com.nx.android.feature.updates.UpdatePopup
import com.nx.android.feature.updates.UpdateViewModel
import com.nx.android.feature.updates.openIssues
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The main screen's pages：三页签落底部导航——构建页（默认落地）、游戏库页（扫描导入 + 已登记
 * 游戏，on-device-builder-source-scan 页面结构定案）与关于&设置页。启动引导页不是页签：
 * 首启覆盖一次，重跑唯一入口在关于&设置（拍板 Q5）。
 */
enum class Tab(@StringRes val label: Int, val icon: ImageVector) {
    BUILDS(R.string.app_tab_builds, Icons.Filled.Inventory2),
    LIBRARY(R.string.app_tab_library, Icons.Filled.Gamepad),
    SETTINGS(R.string.app_tab_about_settings, Icons.Filled.Settings),
}

/** The screens' way back to the activity's own privileges: what they may ask for, nothing else */
data class AppActions(
    val onAskStorage: () -> Unit,
    val onAskBattery: () -> Unit,
    val storageOk: () -> Boolean,
    val onSetKeys: (String) -> Unit,
    // keys 选一次永久记住；这里清掉那份拷贝，下次构建重新问
    val onClearKeys: () -> Unit = {},
    val onStartPort: (file: File) -> Unit,
    val onCancelPort: () -> Unit,
    val onRun: (pack: File, name: String) -> Unit,
    // 攻关修好了之后「去跑一下」：按 title ID 把那一局交到游戏页（门照旧走）
    val onRunByTitleId: (String) -> Unit = {},
    // 闪退之后的「重新构建」：重建运行库再进一次游戏；config 是点名要用的构建核心（"" = 沿用包记录）
    val onRunRebuild: (pack: File, name: String, config: String) -> Unit = { _, _, _ -> },
    // 桌面快捷方式：管理下拉里的「发送到桌面」（只对已完成的游戏出现）
    val onSendToDesktop: (GameEntry) -> Unit = { },
    val onToast: (String) -> Unit,
    // 玩：拉起通用 App 到库页（swap-delivery-to-two-piece）；没装走安装引导，被停用 / 起不来说人话
    val onPlayGame: (GameEntry) -> Unit = {},
    // 玩（卡片墙）：已构建 / 已交付卡片点卡拉起通用 App（与 onPlayGame 同一条链）
    val onPlayPlaced: (com.nx.android.domain.PlacedGame) -> Unit = {},
    // 自动安装链的状态查询（titleId → 状态；null = 链没跑过）：完成卡、库页卡、详情抽屉显示失败原因
    val autoInstallOf: (String) -> com.nx.android.appstate.BuildToPlayCoordinator.Ui? = { null },
    // 本机载荷 stamp（迭代轮）：构建记录 / 卡片徽章按它比对出「管线已更新，可重新构建」
    val payloadStamp: () -> String = { "" },
    // 通用 App 的安装态（portrait-three-page-shell S2）：设置的环境分区与引导步共用这一个判定
    val universalState: () -> UniversalAppCheck.State = { UniversalAppCheck.State.APK_MISSING },
    // 通用 App 的安装 / 更新入口（既有安装通道：静默 → 系统安装器回退；覆盖装不丢数据）
    val onInstallUniversal: () -> Unit = {},
    // 通用 App 安装链的状态（安装中 / 等确认 / 完成 / 失败原因）
    val universalChain: () -> com.nx.android.appstate.BuildToPlayCoordinator.Ui? = { null },
    val version: () -> String,
    val keys: () -> String,
    val onShareBuildLog: (String) -> Unit,
    val readBuildLog: (String, Long, Int) -> String,
    val buildLogLength: (String) -> Long,
    val isBuildActive: (String) -> Boolean,
    val emptyBuildLogMessage: (String) -> String,
    val titleBuildLog: (String) -> String,
    // the file provider: the app's own folders are visible to the file managers (on by default)
    val fileProvider: () -> Boolean = { true },
    val onSetFileProvider: (Boolean) -> Unit = {},
)

/** The app's root: the guided setup until it is done, the main shell after */
/**
 * The app's root: the guided setup until it is done, the main shell after.
 *
 * The pages that cover the whole screen (the file picker, the driver page) are composed here, above
 * the pages themselves: a page's own content sits in a scrolling column, and a cover inside one never fills
 * the screen — it is laid out in the column's flow instead.
 */
@Composable
fun AppRoot(
    prefs: PrefsStore,
    locale: AppLocale,
    port: PortState,
    library: LibraryState,
    onboarding: OnboardingState,
    environmentSetup: EnvironmentSetup,
    actions: AppActions,
    startTab: Int,
    launchBuildId: String,
    pageState: PageStateStore,
    crash: CrashReport? = null,
    onCrashHandled: () -> Unit = {},
) {
    NxTheme {
        // 界面语言：整棵树读同一份资源，玩家在设置里换语言时这里跟着换
        ProvideAppLocale(locale) {
            var pickerReq by remember { mutableStateOf<PickerRequest?>(null) }
            var buildLogId by remember { mutableStateOf("") }
            var envCheckOpen by remember { mutableStateOf(false) }
            val ctx = LocalContext.current
            val onboardingViewModel: OnboardingViewModel = hiltViewModel()
            val onboardingUiState by onboardingViewModel.uiState.collectAsStateWithLifecycle()
            // 引导完成步的「发起首个构建」要把选中的源交给构建页：同一 Activity 作用域下
            // hiltViewModel 拿到的是 MainScreen 里那同一个实例（buildsTarget 落下去就生效）
            val buildsViewModel: BuildsViewModel = hiltViewModel()
            val environmentCheckViewModel: EnvironmentCheckViewModel = hiltViewModel()
            val envBuildViewModel: EnvBuildViewModel = hiltViewModel()
            Box(Modifier
                .fillMaxSize()
                .background(NxPalette.Background)) {
                if (onboardingUiState.active) {
                    OnboardingScreen(onboardingViewModel, actions, { pickerReq = it },
                        onStartFirstBuild = {
                            // 收起引导（主壳出现，默认落构建页），随即开选源：一句话教学 + 直达动作
                            onboardingViewModel.openLibrary()
                            pickerReq = PickerRequest(PickerMode.GAME_SOURCE, GAME_FILE_EXTENSIONS, File("/storage"),
                                locale.str(R.string.builds_choose_game_file),
                                onPicked = { f -> buildsViewModel.setTarget(f) })
                        })
                } else {
                    MainScreen(
                        prefs,
                        locale,
                        port,
                        library,
                        onboarding,
                        environmentSetup,
                        actions,
                        startTab,
                        launchBuildId,
                        pageState = pageState,
                        onRequest = { pickerReq = it },
                        onLog = { id -> buildLogId = id },
                        onEnvCheck = { envCheckOpen = true },
                        crash = crash,
                        onCrashHandled = onCrashHandled,
                    )
                }
            val volumes = remember(ctx, locale.mode) { StorageVolumes.list(ctx, locale) }
            pickerReq?.let { req ->
                Box(Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.45f))) {
                    if (!actions.storageOk()) {
                        // 内置文件管理器读不了没有全文件访问的存储：给授权入口
                        Column(
                            Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            verticalArrangement = Arrangement.spacedBy(
                                12.dp,
                                Alignment.CenterVertically
                            ),
                        ) {
                            Spacer(Modifier.weight(1f))
                            Text(
                                stringResource(R.string.app_storage_permission_needed),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                stringResource(R.string.app_storage_permission_picker),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Spacer(Modifier.weight(1f))
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Spacer(Modifier.weight(1f))
                                QuietButton(
                                    stringResource(R.string.common_cancel),
                                    onClick = { pickerReq = null })
                                CapsuleButton(
                                    stringResource(R.string.app_grant_permission),
                                    onClick = {
                                        pickerReq = null
                                        actions.onAskStorage()
                                    })
                            }
                        }
                    } else {
                        FilePickerScreen(
                            req = req,
                            volumes = volumes,
                            onPicked = { f ->
                                pickerReq = null
                                req.onPicked(f)
                            },
                            onCancel = { pickerReq = null },
                        )
                    }
                }
            }
                // 环境的重建：跳不过去的弹框，盖住所有页面（环境没好之前没什么可用的）
                val envBuild = envBuildViewModel.build
                if (envBuild.running || envBuild.error.isNotEmpty()) {
                    EnvBuildDialog(
                        progress = envBuild.progress,
                        error = envBuild.error,
                        onRetry = { envBuild.retry() },
                    )
                }
                // 环境检查清单：顶栏胶囊点开的，盖住整屏
                if (envCheckOpen) {
                    BackHandler { envCheckOpen = false }
                    EnvChecklistDialog(
                        viewModel = environmentCheckViewModel,
                        onboarding = onboardingViewModel,
                        portRunning = port.running,
                        onPrepareEnv = { onboardingViewModel.unpack() },
                        onPickKeys = {
                            envCheckOpen = false
                            pickerReq = PickerRequest(
                                PickerMode.FILE, emptySet(), null,
                                locale.str(R.string.onb_choose_prod_keys),
                                onPicked = { f -> actions.onSetKeys(f.path) })
                        },
                        onRunOnboarding = {
                            // the checklist first: it is drawn over the setup and would hide it
                            envCheckOpen = false
                            onboarding.open()
                        },
                        onDismiss = { envCheckOpen = false },
                    )
                }
                if (buildLogId.isNotEmpty()) {
                    BackHandler { buildLogId = "" }
                    data class InitialBuildLog(val text: String, val offset: Long, val length: Long)

                    val page by produceState(initialValue = InitialBuildLog("", 0, 0), buildLogId) {
                        val length =
                            withContext(Dispatchers.IO) { actions.buildLogLength(buildLogId) }
                        val offset = (length - 64 * 1024).coerceAtLeast(0)
                        val text = withContext(Dispatchers.IO) {
                            actions.readBuildLog(
                                buildLogId,
                                offset,
                                64 * 1024
                            )
                        }
                        value = InitialBuildLog(text, offset, length)
                    }
                    LogOverlay(
                        onClose = { buildLogId = "" }, text = page.text,
                        title = actions.titleBuildLog(buildLogId), buildId = buildLogId,
                        initialOffset = page.offset, initialLength = page.length,
                        active = actions.isBuildActive(buildLogId),
                        emptyText = actions.emptyBuildLogMessage(buildLogId),
                        readRange = { offset, length ->
                            actions.readBuildLog(
                                buildLogId,
                                offset,
                                length
                            )
                        },
                        latestLength = { actions.buildLogLength(buildLogId) },
                    )
                }
            }
        }
    }
}

@Composable
fun MainScreen(
    prefs: PrefsStore, locale: AppLocale, port: PortState, library: LibraryState,
    onboarding: OnboardingState,
    environmentSetup: EnvironmentSetup, actions: AppActions, startTab: Int,
    launchBuildId: String,
    pageState: PageStateStore,
    outerOverlayOpen: Boolean = false,
    onRequest: (PickerRequest) -> Unit,
    onLog: (String) -> Unit,
    onEnvCheck: () -> Unit,
    crash: CrashReport? = null,
    onCrashHandled: () -> Unit = {},
) {
    // 页签状态（portrait-three-page-shell D2）：构建页默认落地（startTab 语义不变，通知点进来
    // 的 EXTRA_TAB 也是构建页）；关于&设置是第二个页签。设置不再是一整页覆盖：它就在页签里。
    var tab by rememberSaveable { mutableIntStateOf(startTab) }
    val padCtx = LocalContext.current
    val lib = library

    val libraryViewModel: LibraryViewModel = hiltViewModel()
    val buildsViewModel: BuildsViewModel = hiltViewModel()
    LaunchedEffect(launchBuildId) {
        if (launchBuildId.isNotBlank()) {
            tab = Tab.BUILDS.ordinal
            buildsViewModel.openBuild(launchBuildId)
        }
    }
    val updateViewModel: UpdateViewModel = hiltViewModel()
    val environmentCheckViewModel: EnvironmentCheckViewModel = hiltViewModel()
    val environmentCheckUiState by environmentCheckViewModel.uiState.collectAsStateWithLifecycle()
    // GPU 驱动（gpu-driver-select）：全局驱动的只读指示（构建卡 / 详情面板）与选择页共用一个 VM
    val driverViewModel: com.nx.android.feature.drivers.GpuDriverViewModel = hiltViewModel()
    val driverUi by driverViewModel.uiState.collectAsStateWithLifecycle()
    val driverLabel = driverViewModel.label(driverUi.state.selected)
    // 驱动选择页：设置环境区驱动行 / 构建卡指示 / 详情面板指示都跳这里
    var driverPage by rememberSaveable { mutableStateOf(false) }

    // 选中卡片的背景铺满整块屏幕：顶栏透明画在图上，两个页签共用这层背景
    //（背景跟游戏区选中卡走——库页并进构建页后，选中态还在 LibraryState 上）
    Box(Modifier.fillMaxSize()) {
        HeroBackground(
            lib.selectedCard?.name,
            lib.selectedCard?.placed?.let { File(it.path, "icon.jpg").absolutePath },
            Modifier,
        )
        Column(Modifier.fillMaxSize()) {
            TopBar(
                onRefresh = { lib.rescan() },
                chip = environmentCheckUiState.chip,
                onChip = onEnvCheck,
            )
            // 有新版本时的弹框：冷启动查到了新版本才出现
            UpdatePopup(updateViewModel)
            Box(Modifier.weight(1f)) {
                when (Tab.entries[tab]) {
                    Tab.BUILDS -> BuildsRoute(
                        buildsViewModel,
                        libraryViewModel,
                        port,
                        prefs.keys,
                        environmentSetup.ready,
                        actions,
                        onRequest,
                        onLog,
                        // 构建卡的驱动只读指示跳驱动选择页（gpu-driver-select 3.5）
                        onOpenDrivers = { driverPage = true },
                        driverLabel = driverLabel,
                        // 构建页库区为空的引导：显式跳游戏库页扫描导入（页面结构定案）
                        onGoLibrary = { tab = Tab.LIBRARY.ordinal },
                    )

                    Tab.LIBRARY -> LibraryRoute(
                        libraryViewModel,
                        library,
                        port,
                        actions,
                        onRequest,
                        // 库页登记结果页的「去构建」：显式跳转，不自动跳
                        onGoBuilds = { tab = Tab.BUILDS.ordinal },
                        envReady = environmentSetup.ready,
                        keys = prefs.keys,
                    )

                    Tab.SETTINGS -> SettingsScreen(
                        onboarding, updateViewModel,
                        actions,
                        driverLabel = driverLabel,
                        onOpenDrivers = { driverPage = true },
                    )
                }
            }
            if (port.running) {
                ActivityBar(port, openBuilds = { tab = Tab.BUILDS.ordinal })
            }
            // 底部导航（拍板 Q5）：两页签，竖屏拇指区。肩键切页签的接线随 Q8 移除（底层 dormant）
            BottomNav(tab) { tab = it.ordinal }
        }
        // 配置面板画在最上层：它的遮罩要盖住顶栏与整块页面
        val panelFile = remember { mutableStateOf<GameEntry?>(null) }
        LaunchedEffect(lib.selected) { if (lib.selected != null) panelFile.value = lib.selected }
        AnimatedVisibility(
            visible = lib.selected != null,
            enter = slideInHorizontally { it } + fadeIn(),
            exit = slideOutHorizontally { it } + fadeOut(),
        ) {
            panelFile.value?.let { f ->
                GameDetailRoute(
                    lib, port, f, actions,
                    onGoBuilds = {
                        buildsViewModel.setTarget(lib.buildsTarget); tab = Tab.BUILDS.ordinal
                    }, onRequest = onRequest,
                    // agent 已砍（port-nx2a-app-shell）：助手入口不可见；待 S2Arm 对应物接入后恢复
                    onOpenAgent = { },
                    agentVisible = false,
                    onClose = { lib.selected = null },
                    // 详情面板的构建入口走一键（定案 2：前提满足直接起构建）
                    envReady = environmentSetup.ready, keys = prefs.keys,
                    // 详情面板的驱动只读指示跳驱动选择页（gpu-driver-select 3.6）
                    onOpenDrivers = {
                        lib.selected = null
                        driverPage = true
                    },
                    navActive = false,
                )
            }
        }
        // GPU 驱动选择页（gpu-driver-select 简化拍板）：盖在页签上，整屏画——它在详情面板的
        // AnimatedVisibility 之外（面板开着时跳驱动的动作会先收面板），自己独立成层
        if (driverPage) {
            BackHandler { driverPage = false }
            com.nx.android.feature.drivers.GpuDriverScreen(
                onClose = { driverPage = false },
            )
        }
        // 助手看得见的页面状态：写进一份快照文件（原给助手读；agent 已砍，快照机制保留——
        // 它记的是「玩家此刻在哪一页哪一局」，后续的构建核心接入还用得上）
        val hero = lib.selectedCard
        // 构建目标的身份走离线判据（prune-porter-residue 2.5）：文件名里的 [标题ID] 与清洗后的文件名
        val buildTarget = lib.buildsTarget
        val buildTitleId = buildTarget?.let { GameIdentity.titleIdIn(it.name) }.orEmpty()
        val buildName = buildTarget?.let { GameIdentity.displayName(it) }.orEmpty()
        val lastRecord = port.history.firstOrNull()
        LaunchedEffect(
            tab, hero?.titleId, buildTarget?.absolutePath,
            port.phase, port.stageOf, port.stages, port.stageName,
            lastRecord?.id, lastRecord?.phase,
        ) {
            val facts = PageFacts.builds(
                stage = if (port.running) "${port.stageOf}/${port.stages} ${port.stageName}".trim() else null,
                last = lastBuildOf(port, lastRecord, lib, AppPaths(padCtx).nxHome),
            )
            val state = when (Tab.entries[tab]) {
                Tab.BUILDS -> PageState("builds", buildTitleId, buildName, facts)
                Tab.LIBRARY -> PageState("library")
                Tab.SETTINGS -> PageState("settings")
            }
            pageState.setMain(state)
        }
        // 闪退的弹框：盖在最上面。三条路，从轻到重——重新构建、重新移植、反馈。
        crash?.let { report ->
            val entry = lib.games.firstOrNull { it.titleId.equals(report.titleId, ignoreCase = true) }
            val pack = entry?.pack
            CrashDialog(
                crash = report,
                canRebuild = pack != null,
                onRebuild = {
                    val p = pack ?: return@CrashDialog
                    onCrashHandled()
                    actions.onRunRebuild(p.pack, report.name, "")
                },
                onPortAgain = {
                    onCrashHandled()
                    val src = entry?.source
                    if (src != null) {
                        buildsViewModel.setTarget(src)
                        tab = Tab.BUILDS.ordinal
                    } else {
                        // 源文件不在了：请玩家重新选一个（和详情抽屉里的「构建」一样）
                        onRequest(PickerRequest(PickerMode.GAME_SOURCE, GAME_FILE_EXTENSIONS, File("/storage"),
                            locale.str(R.string.builds_choose_game_file),
                            onPicked = { f ->
                                buildsViewModel.setTarget(f)
                                tab = Tab.BUILDS.ordinal
                            }))
                    }
                },
                onReport = {
                    onCrashHandled()
                    openIssues(padCtx)
                },
                onClose = onCrashHandled,
            )
        }
    }
}

@Composable
private fun BottomNav(selected: Int, onSelect: (Tab) -> Unit) {
    NavigationBar(
        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f),
        tonalElevation = 0.dp,
        modifier = Modifier.navigationBarsPadding().fillMaxWidth(),
    ) {
        Tab.entries.forEach { t ->
            val isSel = t.ordinal == selected
            NavigationBarItem(
                selected = isSel,
                onClick = { onSelect(t) },
                icon = { Icon(t.icon, stringResource(t.label)) },
                label = { Text(stringResource(t.label), fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium) },
                colors = NavigationBarItemDefaults.colors(
                    selectedIconColor = NxPalette.Cream,
                    selectedTextColor = NxPalette.Cream,
                    unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    indicatorColor = NxPalette.Cream.copy(alpha = 0.16f),
                ),
            )
        }
    }
}

@Composable
private fun TopBar(
    onRefresh: () -> Unit,
    chip: EnvCheck.Chip, onChip: () -> Unit
) {
    val time by produceState(initialValue = "") {
        val format = SimpleDateFormat("HH:mm", Locale.getDefault())
        while (true) {
            value = format.format(Date())
            delay(10_000)
        }
    }
    // 三页壳（portrait-three-page-shell D2）：顶栏只剩品牌 + 刷新 + 环境胶囊 + 时钟——页签落
    // 底部导航，设置/FAQ/导入的顶栏图标删（拍板 Q1/Q3/Q5/Q8）
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 14.dp),
    ) {
        Image(painterResource(R.drawable.ic_launcher_mark), null, Modifier.size(32.dp))
        // 品牌：名字只有 app_name 一处，末位的标记（X）单独用品牌色
        val brand = stringResource(R.string.app_name)
        Text(
            buildAnnotatedString {
                withStyle(SpanStyle(color = MaterialTheme.colorScheme.onBackground)) {
                    append(
                        brand.dropLast(
                            1
                        )
                    )
                }
                withStyle(SpanStyle(color = NxPalette.Brand)) { append(brand.takeLast(1)) }
            },
            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold),
            modifier = Modifier.padding(start = 8.dp, end = 30.dp),
        )
        Spacer(Modifier.weight(1f))
        // 重新扫描游戏区（库页并进构建页后，语义不变：重读卡片墙）
        TopIcon(Icons.Filled.Refresh, stringResource(R.string.app_refresh_library), onRefresh)
        // 环境状态胶囊是状态不是按钮，隔开一点
        Spacer(Modifier.width(6.dp))
        EnvChip(chip, onChip)
        Text(
            time,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 6.dp)
        )
    }
}

/** 手柄的入口：接着手柄时图标是亮的，右下角的小数字是接了几只。 */
@Composable
private fun TopIcon(icon: ImageVector, description: String, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onBackground)
    }
}

/** The port's progress, always in sight at the bottom while it runs; tapping opens the builds page */
@Composable
private fun ActivityBar(port: PortState, openBuilds: () -> Unit) {
    val secs = elapsedSecs(port.startedAt)
    GlassSheet(modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 12.dp, vertical = 8.dp)) {
        Column(
            Modifier
                .fillMaxWidth()
                .clickable { openBuilds() }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = NxPalette.Building,
                )
                if (port.running) {
                    Text(
                        GameIdentity.displayName(File(port.gameFile)),
                        style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f), maxLines = 1,
                    )
                    Text(
                        stringResource(
                            R.string.app_stage_and_time,
                            port.stageOf, port.stages, secs / 60, secs % 60
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (port.running && port.stageStep.isNotEmpty()) {
                Text(
                    "${port.stageName} · ${port.stageStep}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                )
            }
            if (port.running) {
                LinearProgressIndicator(
                    progress = { port.progress },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp),
                    color = NxPalette.Building,
                )
            }
        }
    }
}
