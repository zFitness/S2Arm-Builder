package com.nx.android

import android.Manifest
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.hardware.input.InputManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.nx.android.app.GameShortcuts
import com.nx.android.appstate.LibraryOperationCoordinator
import com.nx.android.appstate.UpdateState
import com.nx.android.appstate.porting.PortCompletionCoordinator
import com.nx.android.domain.environment.EnvironmentSetup
import dagger.hilt.android.AndroidEntryPoint
import com.nx.android.domain.porting.PortPhase
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.nx.android.R
import com.nx.android.appstate.LibraryState
import com.nx.android.appstate.EnvBuildState
import com.nx.android.appstate.EnvCheckState
import com.nx.android.appstate.OnboardingState
import com.nx.android.appstate.PageStateStore
import com.nx.android.appstate.PlayerState
import com.nx.android.appstate.PortState
import com.nx.android.data.AppLocale
import com.nx.android.data.AppLog
import com.nx.android.data.AppVersion
import com.nx.android.data.Gamespec
import com.nx.android.data.LogBundle
import com.nx.android.data.Player
import com.nx.android.data.PortRunner
import com.nx.android.data.PrefsStore
import com.nx.android.data.porting.BuildSessionRepository
import com.nx.android.core.storage.AppPaths
import androidx.core.content.FileProvider
import com.nx.android.data.library.LibraryFileScanner
import com.nx.android.domain.GameIdentity
import com.nx.android.domain.BuildSpaceRule
import com.nx.android.domain.LaunchDecision
import com.nx.android.domain.LibraryLogic
import com.nx.android.domain.Ported
import androidx.compose.runtime.snapshotFlow
import com.nx.android.app.AppActions
import com.nx.android.app.AppRoot
import com.nx.android.app.CrashReport
import com.nx.android.input.GamepadScan
import com.nx.android.core.ui.nav.NavEdge
import com.nx.android.core.ui.nav.NavKey
import com.nx.android.core.ui.nav.NavKeys
import com.nx.android.core.ui.nav.UiInput
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import java.io.File
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The shell: it owns what only an activity can own — the storage permission, the system pickers — and puts
 * the screen up. Hilt supplies long-lived dependencies; screens receive state holders
 * and action lambdas, never this activity.
 */
@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var portCompletionCoordinator: PortCompletionCoordinator

    companion object {
        const val EXTRA_TAB = "tab"   // the notification's tap lands on the builds page
        const val EXTRA_BUILD_ID = "buildId"

        /** 十字键帽推到底才算方向（帽子只有 -1/0/1，门槛比摇杆低）。 */
        const val HAT_THRESHOLD = 0.5f

        /** SIGKILL：App 收尾时自己杀的游戏进程（正常结束，不是闪退）。 */
        private const val SIGNALED_KILL = 9
        /** SIGTERM：礼貌终止请求（宿主自己优雅退出成 0，不是闪退）。 */
        private const val SIGNALED_TERM = 15
        /** 宿主给游戏自己的致命 Break 留的退出码（hle_svc.c）：屏幕上有报错，玩家需要知道。 */
        private const val EXIT_GAME_FATAL = 42
    }

    @Inject lateinit var locale: AppLocale
    @Inject lateinit var prefs: PrefsStore
    @Inject lateinit var library: LibraryState
    @Inject lateinit var player: PlayerState
    @Inject lateinit var operations: LibraryOperationCoordinator
    @Inject lateinit var port: PortState
    @Inject lateinit var buildSessions: BuildSessionRepository
    @Inject lateinit var paths: AppPaths
    @Inject lateinit var onboarding: OnboardingState
    @Inject lateinit var environmentSetup: EnvironmentSetup
    @Inject lateinit var envCheck: EnvCheckState
    @Inject lateinit var envBuild: EnvBuildState
    @Inject lateinit var keysStore: com.nx.android.data.KeysStore
    @Inject lateinit var gameApps: com.nx.android.data.GameAppLauncher
    @Inject lateinit var buildToPlay: com.nx.android.appstate.BuildToPlayCoordinator
    @Inject lateinit var placement: com.nx.android.appstate.PlacementState
    @Inject lateinit var update: UpdateState
    /** 页面状态快照：构建页/库页的事实落一份文件（原给助手读；agent 已砍，快照机制保留） */
    @Inject lateinit var pageState: PageStateStore

    /** 界面语言：toast 与分享面板的标题从这里取词 */
    /** Which tab the screen opens on (the notification's tap says the builds page) */
    var launchTab = 0
    private var launchBuildId by mutableStateOf("")

    /** 摇杆与十字键帽各自的边沿状态：推到底发一次，回中才复位。 */
    private val hatEdge = NavEdge(HAT_THRESHOLD)
    private val stickEdge = NavEdge()

    /** 上一次那个游戏闪退了：弹框把那三条路摆出来（重新构建 / 重新移植 / 反馈） */
    private var crash by mutableStateOf<CrashReport?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 全屏沉浸：内容铺满整块屏幕，系统栏隐藏（下滑临时呼出）
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        onboarding.storageOk = storageGranted()
        onboarding.batteryOk = batteryUnrestricted()
        // 直写导入文件夹被拒的回退口（swap-delivery-to-two-piece）：FileProvider 把 .s2arm 递给
        // 通用 App（ACTION_VIEW，它的 VIEW 过滤器按扩展名认，「打开」落进同一导入文件夹照常配对）
        placement.needsView = { s2arm ->
            runCatching {
                val uri = androidx.core.content.FileProvider.getUriForFile(this, "$packageName.fileprovider", s2arm)
                startActivity(Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/octet-stream")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            }.onFailure { toast(locale.str(R.string.play_failed, it.message ?: it.javaClass.simpleName)) }
        }
        // 通用 App 未装的挂起口：接首装引导（同一安装通道；装好后在完成卡点「交付」重试）
        placement.needsInstall = {
            toast(locale.str(R.string.play_universal_guide))
            buildToPlay.guideUniversal()
        }
        GamepadScan.start(this)   // 顶栏的手柄入口要知道有几只手柄接着（手柄导航已随三页壳移除，Q8：底层 dormant）
        // 落地页：通知/快捷带的显式 EXTRA_TAB 优先；没带时引导完成后落游戏库页（引导定案 3），
        // 未完成走引导（引导完成步的「完成」收起引导时也在游戏库页）
        val explicitTab = intent?.getIntExtra(EXTRA_TAB, -1) ?: -1
        launchTab = if (explicitTab >= 0) explicitTab
            else if (prefs.bool(PrefsStore.OB_COMPLETED)) com.nx.android.app.Tab.LIBRARY.ordinal
            else com.nx.android.app.Tab.BUILDS.ordinal
        launchBuildId = intent?.getStringExtra(EXTRA_BUILD_ID).orEmpty()
        // 已存 keys（含 R0 时代的拷贝）先认下：引导与顶栏读到的就是这一份，不再问
        keysStore.adopt()
        if (!prefs.bool(PrefsStore.OB_COMPLETED)) onboarding.open()
        AppLog.init(this)
        port.attach()   // a port the system killed shows up as interrupted
        port.history.filter { !it.legacy && it.phase in setOf(PortPhase.DONE, PortPhase.FAILED, PortPhase.CANCELLED, PortPhase.INTERRUPTED) }
            .forEach(portCompletionCoordinator::complete)
        if (port.phase == PortPhase.INTERRUPTED)
            port.history.firstOrNull { it.phase == PortPhase.INTERRUPTED }?.let(portCompletionCoordinator::complete)
        // 内嵌 player 已砍（port-nx2a-app-shell）：没有 :play 进程可顶回前台；待 S2Arm 游戏 app 接入后恢复
        // 桌面快捷方式的点击（冷启动这一条）：与库页卡片走同一扇门
        if (intent?.action == GameShortcuts.ACTION) {
            intent.getStringExtra(GameShortcuts.EXTRA_TITLE_ID)?.let { onShortcut(it) }
        }
        setContent {
            AppRoot(prefs, locale, port, library, onboarding, environmentSetup, actions,
                launchTab, launchBuildId, pageState,
                crash = crash, onCrashHandled = { crash = null })
        }
        // The app brought another environment: it is built again, with a progress the player can see.
        // It happens here, at the app's start, before any port: a port that is running is never interrupted.
        envBuild.startIfNeeded()
        // 有没有新版本：冷启动查一次，查不到就安静地过去（引导没走完的第一次启动不查）。
        // 它自己开线程（协程），所以不跟上面那条工具刷新挤在一起：那边出了岔子（未捕获的异常会
        // 杀掉整个进程），也不能把这一查一起带走。
        if (prefs.bool(PrefsStore.OB_COMPLETED)) update.checkQuietly()
    }

    /** The screens' way back to the activity's own privileges: the actions they may ask for, nothing else */
    private val actions = AppActions(
        onAskStorage = { askStorage() },
        onAskBattery = { askBattery() },
        storageOk = { onboarding.storageOk },
        // keys 选一次永久记住：拷进 App 私有目录（files/build/prod.keys），设置指向那份拷贝
        onSetKeys = {
            runCatching { keysStore.import(File(it)) }
                .onFailure { e -> toast(locale.str(R.string.onb_keys_unreadable, it)) }
            envCheck.refresh()
        },
        onClearKeys = { keysStore.clear(); envCheck.refresh() },
        onStartPort = { file ->
            // 没有「所有文件访问」权限就读不到游戏文件（重装 App 后会掉）：移植会死在半个 Python 栈里，先说清楚
            if (port.running) {
                toast(locale.str(R.string.runtime_busy))
            } else if (file.canRead()) {
                // 通用 App 预检（不拦构建）：没装就先弹一次安装引导（非阻塞）；玩家跳过或没装完，
                // 构建照常，交付时 PlacementState 挂起并再走这条通道
                if (!gameApps.universalReady()) {
                    toast(locale.str(R.string.play_universal_guide))
                    buildToPlay.guideUniversal()
                }
                // 空间预检（portrait-three-page-shell S1，不拦构建）：预留 = 2×镜像估算 + 1 GB，
                // 镜像估算取源文件大小（.img 与游戏本体同量级，maliao1 实测 1.3 GB → 1.29 GB）。
                // 不够给一句话（游戏装在外部存储、工作区在内部，取两者较小的那个判断），构建照发。
                val estimate = if (file.isFile) file.length() else 0L
                if (estimate > 0) {
                    val free = freeBytesForBuild()
                    if (BuildSpaceRule.isTight(free, estimate)) {
                        toast(locale.str(R.string.builds_space_tight,
                            formatGB(estimate), formatGB(BuildSpaceRule.neededBytes(estimate)), formatGB(free)))
                    }
                }
                // 落位跟着这个游戏的数据包走：交付步自己按包定位（两件套组装桥的既有口径）。
                // 构建源解析（on-device-builder-source-scan）：卡登记了源目录就直传目录 + 卡的
                // titleId（--title-id 把同目录其他款排除）；没登记目录（存量单文件 / 首次选文件）
                // 就以文件父目录 + 可解析的 titleId 走同一模型——这正是存量卡的重构建迁移。
                val entry = library.games.firstOrNull { it.sourcePath == file.absolutePath }
                val (src, tid) = PortRunner.buildSource(file, entry?.sourceDir, entry?.titleId)
                PortService.start(this, file.absolutePath, prefs.keys, src, tid)
            } else {
                toast(locale.str(R.string.builds_needs_storage)); askStorage()
            }
        },
        onCancelPort = { PortService.cancel(this) },
        onRun = { pack, name -> runGate(pack, name) },
        // 攻关修好了之后「去跑一下」：按 title ID 找到那一局，走同一扇门
        onRunByTitleId = { titleId ->
            val ported = library.games.firstOrNull { it.titleId.equals(titleId, ignoreCase = true) }?.pack
            if (ported == null) toast(locale.str(R.string.lib_artifact_missing))
            else runGate(ported.pack, ported.name)
        },
        // 闪退之后的「重新构建」：重建运行库再进一次游戏（门还是那一扇）；config 是点名要用的构建核心
        onRunRebuild = { pack, name, config -> runGate(pack, name, rebuild = true, config = config) },
        onSendToDesktop = { e ->
            val ported = e.pack
            if (ported == null) toast(locale.str(R.string.lib_artifact_missing))
            else if (GameShortcuts.request(this, ported, e.label)) {
                toast(locale.str(R.string.shortcut_added))
            } else toast(locale.str(R.string.shortcut_unsupported))
        },
        onToast = { toast(it) },
        // 玩：拉起通用 App 到库页（游戏在它里面起局）；没装由 playPlaced 走安装引导
        onPlayGame = { e -> playPlaced(e) },
        // 玩（卡片墙）：已构建 / 已交付卡片点卡——与详情页的「玩」同一条链
        onPlayPlaced = { placed -> playPlaced(placed) },
        autoInstallOf = { titleId -> buildToPlay.stateFor(titleId) },
        // 本机载荷 stamp（迭代轮）：构建记录 / 卡片徽章按它比对出「管线已更新，可重新构建」
        payloadStamp = { environmentSetup.payloadStamp },
        // 通用 App 的安装态与更新入口（portrait-three-page-shell S2）：设置的环境分区与引导步
        // 共用这一个判定；更新 = 覆盖装（不丢数据），走同一条安装链
        universalState = { gameApps.universalState() },
        onInstallUniversal = { buildToPlay.guideUniversal() },
        universalChain = { buildToPlay.stateFor(com.nx.android.data.GameAppLauncher.UNIVERSAL_PACKAGE) },
        version = { versionName() },
        keys = { prefs.keys },
        // 文件管理器能不能看见 App 的私有目录（运行时、存档、日志）。文档提供器自己读这份设置。
        fileProvider = { prefs.bool(PrefsStore.FILE_PROVIDER, true) },
        onSetFileProvider = { on -> prefs.put(PrefsStore.FILE_PROVIDER, on) },
        onShareBuildLog = { id ->
            lifecycleScope.launch {
                val session = port.history.firstOrNull { it.id == id }
                when {
                    session == null || !session.logAvailable -> toast(locale.str(R.string.builds_log_unavailable))
                    buildSessions.logLength(id) == 0L -> toast(locale.str(R.string.builds_log_empty))
                    else -> {
                        val safeName = BuildSessionRepository.safeName(session.game)
                        val log = buildSessions.logFile(id)
                        val zip = withContext(Dispatchers.IO) {
                            LogBundle.build(this@MainActivity, paths.work,
                                listOfNotNull(log?.let { "$safeName-${id.take(8)}.log" to it }),
                                bundleDir(), "$safeName-${id.take(8)}")
                        }
                        shareBundle(zip, R.string.builds_log_share, R.string.builds_log_empty)
                    }
                }
            }
        },
        readBuildLog = { id, offset, length -> buildSessions.readLog(id, offset, length) },
        buildLogLength = { id -> buildSessions.logLength(id) },
        isBuildActive = { id -> port.history.firstOrNull { it.id == id }?.phase == PortPhase.RUNNING },
        emptyBuildLogMessage = { id ->
            val session = port.history.firstOrNull { it.id == id }
            locale.str(when {
                session == null || !session.logAvailable -> R.string.builds_log_unavailable
                session.phase == PortPhase.RUNNING -> R.string.builds_log_waiting
                session.legacy -> R.string.builds_log_legacy
                else -> R.string.builds_log_empty
            })
        },
        titleBuildLog = { id -> port.history.firstOrNull { it.id == id }?.let {
            "${File(it.game).name} · ${SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(it.startedAt))}"
        } ?: locale.str(R.string.common_log) },
    )

    /**
     * 玩：拉起通用 App 到库页（swap-delivery-to-two-piece）。没装 = 引导安装（一次，装完回「玩」；
     * 二次构建不再弹）；被停用 / 起不来说人话，不静默。
     */
    private fun playPlaced(e: com.nx.android.domain.GameEntry) {
        playPlaced(e.placed ?: com.nx.android.domain.PlacedGame(
            titleId = e.titleId, path = "", name = e.label, s2armPath = "", imgPath = "", releaseDir = ""))
    }

    /** 玩（卡片墙）：已构建 / 已交付卡片点卡——与详情页的「玩」同一条链 */
    private fun playPlaced(placed: com.nx.android.domain.PlacedGame) {
        when (val r = gameApps.launch()) {
            is com.nx.android.domain.PlayResult.NotInstalled -> {
                toast(locale.str(R.string.play_universal_guide))
                buildToPlay.guideInstall(placed)   // 引导安装（装上后两件套导入即玩）
            }
            else -> reportPlay(r)
        }
    }

    /** 拉起结果的统一回话：成了不说什么（通用 App 已前台），败了说人话，不静默 */
    private fun reportPlay(r: com.nx.android.domain.PlayResult) {
        when (r) {
            is com.nx.android.domain.PlayResult.Started -> Unit   // 通用 App 前台
            is com.nx.android.domain.PlayResult.NotInstalled ->
                toast(locale.str(R.string.play_universal_guide))
            is com.nx.android.domain.PlayResult.Disabled ->
                toast(locale.str(R.string.play_disabled))
            is com.nx.android.domain.PlayResult.Unreadable ->
                toast(locale.str(R.string.play_apk_unreadable, r.detail))
            is com.nx.android.domain.PlayResult.Failed ->
                toast(locale.str(R.string.play_failed, r.detail))
        }
    }

    /**
     * 门：解析 → busy → START / RESUME / REFUSE。卡片、详情面板、桌面快捷方式都走这一条路，
     * 同一个游戏从哪个入口进来结果都一样。
     *
     * @param rebuild 重建运行库再开（闪退后的「重新构建」）：门还是那一扇，只是游戏页多了一件差事
     */
    private fun runGate(pack: File, name: String, rebuild: Boolean = false, config: String = "") {
        LibraryFileScanner.portFromPack(pack)?.let { ported ->
            when (LibraryLogic.launchDecision(player.processAlive(this), player.currentTitleId(), ported.titleId)) {
                // 内嵌 player 已砍（port-nx2a-app-shell）：:play 进程不存在，RESUME/REFUSE 不可达；
                // 待 S2Arm 游戏 app 接入后恢复「带回前台」
                LaunchDecision.RESUME -> Unit
                LaunchDecision.REFUSE -> {
                    toast(if (player.currentName().isBlank()) locale.str(R.string.runtime_busy)
                          else locale.str(R.string.lib_game_still_running, player.currentName()))
                }
                // 没有游戏在跑：全新启动
                LaunchDecision.START -> launchStart(ported, name, rebuild, config)
            }
        } ?: toast(locale.str(R.string.main_cannot_run_not_a_pack, pack.name))
    }

    /**
     * 桌面快捷方式的点击（冷启动落在 onCreate，热启动落在 onNewIntent）：与库页卡片走同一扇门。
     * 解析先按记住的包路径验证一次（库的记忆）——命中只是一次文件验证，不等全量扫描；没命中再等
     * 库首次扫描完成（仿 launchTab 的等待）。扫完还没有，这个游戏就不在了（图标已置灰的路径）。
     */
    private fun onShortcut(titleId: String) {
        if (resolveShortcutByMemory(titleId)) { if (!isTaskRoot) finish(); return }
        lifecycleScope.launch {
            val games = snapshotFlow { library.scanning to library.games }
                .filter { (scanning, games) -> scanning || games.isNotEmpty() }   // 扫描中，或已经有卡
                .map { (scanning, games) -> if (scanning) null else games }        // 扫描结束后交出结果
                .filterNotNull()
                .first()
            val hit = games.firstOrNull { it.titleId.equals(titleId, ignoreCase = true) }?.pack
            if (hit != null) runGate(hit.pack, hit.name)
            else toast(locale.str(R.string.shortcut_disabled))
            if (!isTaskRoot) finish()   // 叠在游戏页上面的那份多余实例退掉：任务里还是 游戏页 > 库页
        }
    }

    /** 按记住的包路径验证一次（不等库扫描）：命中就过门 */
    private fun resolveShortcutByMemory(titleId: String): Boolean {
        val path = try { prefs.json(PrefsStore.LIB_PACKS).optString(titleId.uppercase()) } catch (_: Exception) { "" }
        if (path.isEmpty()) return false
        val ported = LibraryFileScanner.portFromPack(File(path)) ?: return false
        if (!ported.titleId.equals(titleId, ignoreCase = true)) return false
        runGate(ported.pack, ported.name)
        return true
    }

    /**
     * 门放行的 START：占用检查（构建占用着流水线）→ 账本标记（fail-safe 断言住在这里）→ 把包交给
     * 游戏页。宿主的指纹检查与运行库重建都发生在游戏页自己的 prepare 里（旧版宿主在那儿就地重建）。
     */
    private fun launchStart(ported: Ported, name: String, rebuild: Boolean = false, config: String = "") {
        if (port.running) {
            toast(locale.str(R.string.runtime_busy))
            return
        }
        prefs.put(PrefsStore.PLAYER_LAST_START, System.currentTimeMillis().toString())
        player.markLaunched(ported.titleId, name)   // 冷启动读回的身份（进程活着时它就是答案）
        Player.run(this, ported, name, rebuild, config) { ok ->
            if (!ok) toast(locale.str(R.string.main_cannot_run_no_host, ported.pack.name) + "\n" + locale.str(R.string.runtime_play_failed))
        }
    }

    override fun onResume() {
        super.onResume()
        onboarding.storageOk = storageGranted()   // the permission may have been given in the background
        onboarding.batteryOk = batteryUnrestricted()   // so may the battery exemption
        // 回到前台：顶栏胶囊的两个事实重读一遍（玩家可能在后台改了文件）
        envCheck.refresh()
        // 回到库页：卡片重扫一遍（游戏页的 prepare 会在背后升级包）
        library.rescan()
        if (Build.VERSION.SDK_INT >= 30) {
            val started = prefs.str(PrefsStore.PLAYER_LAST_START).toLongOrNull() ?: 0L
            // 崩溃检测也问账本：processAlive() 是账本给全 app 的同步出口（账本之外没有第二处进程判断）
            if (started > 0 && !player.processAlive(this)) {
                val manager = getSystemService(ActivityManager::class.java)
                val exits = runCatching {
                    manager.getHistoricalProcessExitReasons(packageName, 0, 16).filter {
                        it.processName.endsWith(Player.PROCESS_SUFFIX) && it.timestamp >= started &&
                            isCrash(it.reason, it.status)
                    }
                }.getOrDefault(emptyList())
                if (exits.isNotEmpty()) {
                    prefs.put(PrefsStore.PLAYER_LAST_START, null)
                    // 闪退的不是 toast 能说清的：弹框把三条路摆出来——重新构建、重新移植、反馈
                    crash = CrashReport(player.currentTitleId(), player.currentName())
                    // 这局的档案记一笔：出事时只有 app 在场，玩家的「它又崩了」得有地方落
                    Gamespec.appendEvent(
                        paths.nxHome,
                        player.currentTitleId(),
                        Gamespec.EXIT,
                        "process exited abnormally (${exits.first().reason})",
                    )
                }
            }
        }
    }

    /**
     * 这是不是一次闪退：Android 记的那条退出理由说了算。
     *
     * 宿主自己接住信号后走 _exit(128+sig)（dm/host/crash.c），系统只看到「自己退出」——退出码 >= 128
     * 同样是闪退（真机上抓到的就是这种：EXIT_SELF + 139 = 128+SIGSEGV）。
     * 游戏自己撞上 SDK 的致命 Break 时宿主退的是 42（hle_svc.c）：那是游戏自己的报错，屏幕上本该有
     * 提示——这里把它算成闪退，好让玩家看到「重新构建 / 重新移植 / 反馈」那三条路。
     *
     * 不算闪退的：App 自己收尾时杀的那次是 SIGKILL（9）；SIGTERM（15）是礼貌终止（宿主装了自己的
     * 优雅退出，出来的是 EXIT_SELF 0），排除它只兜住那扇门还没装好的窗口期；系统内存不够杀的那次
     * 记的是 REASON_LOW_MEMORY，根本走不到这里。后台被杀（LOW_MEMORY）与卡死被 ANR 杀同样不算：
     * 「重新构建」救不了内存和挂死。
     */
    private fun isCrash(reason: Int, status: Int): Boolean = when (reason) {
        ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE -> true
        ApplicationExitInfo.REASON_EXIT_SELF -> status >= 128 || status == EXIT_GAME_FATAL
        ApplicationExitInfo.REASON_SIGNALED -> status != SIGNALED_KILL && status != SIGNALED_TERM
        else -> false
    }

    /**
     * 手柄的键走界面导航：库页因此能用手柄选游戏、打开与关掉配置面板。
     * Back 不在这里管：盖着的面板自己收（Compose 的 BackHandler）。
     */
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        // 手柄的键 → 界面导航：库页因此能用手柄选游戏、打开与关掉配置面板。
        val nav = navKeyOf(e)
        if (nav != null) {
            val down = e.action == KeyEvent.ACTION_DOWN
            // 按住不放时按节奏连发（首键立即），别一次跳过好几个
            if (down && NavKeys.repeatAllowed(e.repeatCount)) UiInput.emit(nav)
            return true
        }
        return super.dispatchKeyEvent(e)
    }

    /** 摇杆当方向键：十字键帽优先，左摇杆兜底。边沿触发——推到底发一次，回中才能再走一步，
     * 不然摇杆一推就一路走到底。扳机与肩键不参与导航。
     */
    override fun onGenericMotionEvent(e: MotionEvent): Boolean {
        if (isGamepad(e.deviceId)) {
            // 两边各记各的边沿：帽子的方向与摇杆的方向不是一回事
            val hat = hatEdge.onAxis(
                e.getAxisValue(MotionEvent.AXIS_HAT_X), e.getAxisValue(MotionEvent.AXIS_HAT_Y))
            val stick = stickEdge.onAxis(
                e.getAxisValue(MotionEvent.AXIS_X), e.getAxisValue(MotionEvent.AXIS_Y))
            val dir = hat ?: stick
            if (dir != null) UiInput.emit(dir)
            return true
        }
        return super.onGenericMotionEvent(e)
    }

    /**
     * 这个按键是不是给界面的导航动作。
     *
     * 真手柄：面键按**位置**认（扫描码：底下那颗 = 确认，右边那颗 = 返回）——
     * 系统给的 keyCode 是按手柄上印的字翻的，各家不一样。十字键按 keyCode（`DPAD_*` 都一样）。
     * 手柄自己上报的系统返回键也当返回：小米等 ROM 会把面键的返回再报一个 BACK，
     * 一起收掉就不会「既关掉浮层又退出 App」。导航条与手势的 Back 不是手柄设备，照旧走系统。
     *
     * 调试构建：还认虚拟设备（`adb shell input keyevent`）注进来的十字键与面键——
     * 没有手柄时也能在真机上验这条通路。只认这一小组键，软键盘的键不碰。
     */
    private fun navKeyOf(e: KeyEvent): NavKey? {
        if (isGamepad(e.deviceId)) return NavKeys.fromKeyEvent(e.scanCode, e.keyCode)
        if (BuildConfig.DEBUG && isVirtualDevice(e.deviceId)) return NavKeys.fromInjectedKeyCode(e.keyCode)
        return null
    }

    /** 这只设备是虚拟设备吗（`adb shell input` 注进来的键都算）。 */
    private fun isVirtualDevice(deviceId: Int): Boolean =
        InputDevice.getDevice(deviceId)?.isVirtual == true

    /** 这只设备是手柄吗（虚拟设备不算：小米常驻一个 uinput-xiaomi，它说是手柄却从不发输入）。 */
    private fun isGamepad(deviceId: Int): Boolean {
        val manager = getSystemService(InputManager::class.java) ?: return false
        val device = manager.getInputDevice(deviceId) ?: return false
        return GamepadScan.isGamepad(device)
    }


    /**
     * 桌面图标那条 intent 会送到任务根的**已有**那个库页实例上（栈的顺序不动，游戏页还在最上面）。
     * 有些 ROM 会把任务根拉到前台，库页就盖住了游戏——所以这里再把游戏页顶回最前。
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getStringExtra(EXTRA_BUILD_ID).orEmpty().isNotEmpty()) {
            launchTab = intent.getIntExtra(EXTRA_TAB, 0)
            launchBuildId = intent.getStringExtra(EXTRA_BUILD_ID).orEmpty()
        }
        // 内嵌 player 已砍（port-nx2a-app-shell）：没有 :play 进程可顶回前台；待 S2Arm 游戏 app 接入后恢复
        // 桌面快捷方式的点击（热启动这一条）
        if (intent.action == GameShortcuts.ACTION) {
            intent.getStringExtra(GameShortcuts.EXTRA_TITLE_ID)?.let { onShortcut(it) }
        }
    }

    /**
     * 「打开 App」的那一条：桌面图标的 intent（MAIN/LAUNCHER）。
     * 别的入口不是——通知点进来是要去构建页的，玩家明确要去那一页，游戏不该把它抢走。
     */
    private fun isLauncherEntry(i: Intent?): Boolean =
        i?.action == Intent.ACTION_MAIN && i.hasCategory(Intent.CATEGORY_LAUNCHER)

    /** The phone's language changed (configChanges holds it): the app's words are read again */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        locale.configurationChanged()
    }

    // ---- the storage (the activity's own privilege) ----------------------------------------------------------

    /** The shared storage: the game files and the ports the tool makes. From Android 11 the old permissions are
     * not enough: the app needs the all-files access, which the user gives once */
    private fun storageGranted(): Boolean {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager()
        return checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
    }

    fun askStorage() {
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
            } else {
                requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE,
                                          Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
            }
        } catch (e: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            } catch (e2: Exception) {
                toast(locale.str(R.string.main_no_permission_settings))
            }
        }
    }

    // ---- the battery (the system's own privilege) ------------------------------------------------------------

    /**
     * Whether the app is exempt from the power saving. The unpack and a port are long background jobs:
     * the power saving stops them halfway without it.
     *
     * Some ROMs never report the exemption (the setting lives in their own power manager), and a phone
     * that cannot answer must not look broken: a failure counts as exempt. The check is a hint, not a
     * gate, so nothing depends on the answer being right.
     */
    private fun batteryUnrestricted(): Boolean = try {
        val pm = getSystemService(PowerManager::class.java)
        pm == null || pm.isIgnoringBatteryOptimizations(packageName)
    } catch (e: Exception) {
        true
    }

    /**
     * Android's own prompt: the player allows the app to run in the background there. The list of the
     * exempt apps is the fallback for the ROMs that have no prompt of their own.
     */
    fun askBattery() {
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                 Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (e2: Exception) {
                toast(locale.str(R.string.main_no_battery_settings))
            }
        }
    }

    // ---- after the port (the activity's own privilege) -----------------------------------------------------------

    fun versionName(): String = AppVersion.of(this).ifEmpty { "?" }

    fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

    /**
     * 空间预检读的「剩余」：游戏源与产物在外部存储，构建工作区在内部——两头都要够，
     * 预检按较小的那个说话（portrait-three-page-shell S1）。
     */
    private fun freeBytesForBuild(): Long = try {
        val ext = android.os.StatFs(android.os.Environment.getExternalStorageDirectory().path).availableBytes
        val internal = android.os.StatFs(filesDir.path).availableBytes
        minOf(ext, internal)
    } catch (e: Exception) {
        Long.MAX_VALUE   // 读不到就当充裕：预检是提示不是闸门，不因读数失败拦构建
    }

    /** 人话的字节数：GB 一位小数，不到 1 GB 给 MB */
    private fun formatGB(bytes: Long): String {
        val gb = bytes / (1024.0 * 1024 * 1024)
        return if (gb >= 1.0) String.format(java.util.Locale.getDefault(), "%.1f GB", gb)
        else "${bytes / (1024 * 1024)} MB"
    }

    /**
     * The log bundle's folder in the cache: the FileProvider serves it (res/xml/file_paths.xml), and the
     * bundles older than a week are deleted when a new one is packed.
     */
    private fun bundleDir() = File(cacheDir, "shared-logs")

    /** Sends the log bundle (a zip) out; nothing when there was nothing to pack */
    private fun shareBundle(zip: File?, titleRes: Int, emptyRes: Int) {
        if (zip == null) {
            toast(locale.str(emptyRes))
            return
        }
        try {
            val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", zip)
            val send = Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            startActivity(Intent.createChooser(send, locale.str(titleRes)))
        } catch (e: Exception) {
            AppLog.line("[RED] the log bundle could not be shared: ${e.message}")
            toast(locale.str(R.string.main_log_bundle_failed))
        }
    }

    // ---- Activity-owned state holders injected by Hilt ------------------------------------------------------------

}
