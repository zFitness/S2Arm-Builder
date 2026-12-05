package com.nx.android.appstate

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.nx.android.data.AppLog
import com.nx.android.data.GameAppLauncher
import com.nx.android.data.PrefsStore
import com.nx.android.data.SilentApkInstaller
import com.nx.android.domain.GameAppInstall
import com.nx.android.domain.PlacedGame
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.concurrent.Executors
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 交付后的自动链（build-to-play-automation 的两件套版）：两件套交付完成 → 通用 App 未装就引导
 * 安装（一次）→ 已装则无事可做（导入即装，库页以通用 App 为准）。
 *
 * 链挂在 PlacementState 的 afterPlaced 上：构建完成的自动交付与完成卡上的手动交付同走一条路。
 * 「构建后自动装通用 App」（PrefsStore.AUTO_INSTALL，默认开）关着时链不启动：交付完成即止。
 * 另有全局入口 [guideUniversal]：构建发起前的一次性预检（不拦构建——用户跳过或没装完，
 * 交付时 PlacementState 挂起并再走到安装通道）。
 *
 * 通用 App 的安装源是载荷里签好的 universal-unsigned.apk（Binaries/Android/engine/，发版口径
 * v2 签名，覆盖装稳）。静默通道（su pm install）先试——app 进程里通常没有 su（KernelSU 只
 * 授权 adb shell），那就回退系统安装器（FileProvider + ACTION_VIEW，玩家确认一次）；后台轮询
 * 装机结果（lastUpdateTime 在弹出之后刷新 = 真装上了）。「一次」的语义（spec）：装上后引导
 * 不再弹——第二次构建完成时检测到已装，直接到「已交付可玩」。
 */
@Singleton
class BuildToPlayCoordinator @Inject constructor(
    @ApplicationContext private val context: Context,
    private val installer: SilentApkInstaller,
    private val gameApps: GameAppLauncher,
    private val library: LibraryState,
    private val prefs: PrefsStore,
    placement: PlacementState,
) {

    sealed interface Ui {
        /** 安装在跑（su pm install，或系统安装器回退已弹出等确认） */
        data object Installing : Ui

        /** 静默通道不可用，已回退系统安装器：等玩家在安装器里确认一次（后台轮询装机结果） */
        data class AwaitingUser(val reason: String) : Ui

        /** 装好了（millis 是安装这一步的耗时——同版本重装也是真装） */
        data class Done(val millis: Long) : Ui

        /** 通用 App 已在机上（比这局引导早，不动）：交付的两件套导入即玩 */
        data class Present(val pkg: String) : Ui

        /** 链断在安装这一步：原因是人话（pm 的 Failure 原文 / 回退后玩家取消或超时 / 源不在） */
        data class Failed(val reason: String) : Ui
    }

    private val states = HashMap<String, Ui>()
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "s2a-auto-install") }
    private val lock = Any()

    /** 这张卡（titleId）的链状态；没跑过 / 开关关着 → null。锁包一层：写线程唯一，读来自 UI 线程 */
    fun stateFor(titleId: String): Ui? = synchronized(lock) { states[titleId] }

    private fun set(key: String, ui: Ui) = synchronized(lock) { states[key] = ui }

    /** 失败后的「重试」：从安装这一步重新跑（交付是上游的事；交付失败走交付自己的重试） */
    fun retry(placed: PlacedGame) = enqueue(placed)

    /** 未装引导的手动入口（「玩」点在没装的通用 App 上）：同一条件，再试一次 */
    fun guideInstall(placed: PlacedGame) = enqueue(placed)

    /** 全局首装引导（构建前预检用，不挂卡）：同一安装通道，状态按通用 App 包名记 */
    fun guideUniversal() {
        executor.execute {
            when (gameApps.universalInstallOf()) {
                GameAppInstall.INSTALLED -> {
                    set(GameAppLauncher.UNIVERSAL_PACKAGE, Ui.Present(GameAppLauncher.UNIVERSAL_PACKAGE))
                    return@execute
                }
                GameAppInstall.DISABLED -> {
                    set(GameAppLauncher.UNIVERSAL_PACKAGE,
                        Ui.Failed("通用 App 已装但被停用：到系统设置启用后即可交付"))
                    return@execute
                }
                GameAppInstall.NOT_INSTALLED, GameAppInstall.UNKNOWN -> {}
            }
            installOnce(GameAppLauncher.UNIVERSAL_PACKAGE,
                onDone = { millis ->
                    set(GameAppLauncher.UNIVERSAL_PACKAGE, Ui.Done(millis))
                    AppLog.line("自动链完成：通用 App 已装（${millis}ms）——交付的包自动导入")
                })
        }
    }

    init {
        // 交付完成是这条链的起点（构建完成的自动触发与完成卡的手动触发同走这一个钩子）
        placement.afterPlaced = { placed -> onPlaced(placed) }
    }

    private fun onPlaced(placed: PlacedGame) {
        if (!prefs.bool(PrefsStore.AUTO_INSTALL, true)) {
            AppLog.line("构建后自动装通用 App 关着：交付完成即止（「玩」入口自带安装引导）")
            return
        }
        enqueue(placed)
    }

    private fun enqueue(placed: PlacedGame) {
        executor.execute { chain(placed) }
    }

    private fun chain(placed: PlacedGame) {
        val key = placed.titleId
        when (gameApps.universalInstallOf()) {
            GameAppInstall.INSTALLED -> {
                set(key, Ui.Present(GameAppLauncher.UNIVERSAL_PACKAGE))
                AppLog.line("自动链：通用 App 已在机上，两件套导入即玩（${placed.titleId}）")
                library.rescan()
                return
            }
            GameAppInstall.DISABLED -> {
                set(key, Ui.Failed("通用 App 已装但被停用：到系统设置启用后即可导入游玩"))
                AppLog.line("[RED] 自动链：通用 App 被停用（${placed.titleId}）")
                return
            }
            GameAppInstall.NOT_INSTALLED, GameAppInstall.UNKNOWN -> {}
        }
        installOnce(key, onDone = { millis ->
            set(key, Ui.Done(millis))
            AppLog.line("自动链完成：通用 App 已装（${millis}ms），交付的两件套直接可玩")
            library.rescan()
        })
    }

    /**
     * 安装通道（静默 → 系统安装器回退）：装成了调 [onDone]（毫秒）；两条路都断（或玩家取消 /
     * 超时）挂 Failed。返回 false = 链没走到装机完成。装成的瞬间把载荷 APK 的 sha256 记进
     * prefs（portrait-three-page-shell S2 的安装指纹）：之后载荷换了新引擎，设置页与引导步
     * 按它比对出「运行时有新版」。
     */
    private fun installOnce(key: String, onDone: (Long) -> Unit): Boolean {
        val apk = gameApps.universalApk()
        if (apk == null) {
            set(key, Ui.Failed("载荷里没有签好的通用 App（universal-unsigned.apk 不在）：重装 builder 后再试"))
            AppLog.line("[RED] 自动链：通用 App APK 不在（$key）")
            return false
        }
        set(key, Ui.Installing)
        AppLog.line("自动链：装通用 App（$key 的安装引导）")
        val started = System.currentTimeMillis()
        val firedAt = System.currentTimeMillis()
        val rememberSha: () -> Unit = {
            val sha = gameApps.payloadApkSha256()
            if (sha != null) prefs.put(PrefsStore.UNIVERSAL_SHA, sha)
        }
        when (val result = installer.install(apk)) {
            is SilentApkInstaller.Result.Success -> {
                rememberSha()
                onDone(System.currentTimeMillis() - started)
                library.rescan()
                return true
            }
            is SilentApkInstaller.Result.Failed ->
                set(key, Ui.Failed(result.reason))
                    .also { AppLog.line("[RED] 自动链：pm 失败（${result.reason}）") }
                    .let { return false }
            is SilentApkInstaller.Result.Unavailable ->
                return fallbackToSystemInstaller(key, apk, result.reason, started, firedAt, onDone, rememberSha)
        }
    }

    /**
     * 回退通道：su 不在 / 被拒 / 超时 → FileProvider 把通用 App 递给系统安装器，玩家确认一次；
     * 后台轮询装机结果（lastUpdateTime 在弹出之后刷新 = 真装上了；取消 / 放太久就如实说）。
     */
    private fun fallbackToSystemInstaller(
        key: String, apk: File, reason: String, started: Long, firedAt: Long,
        onDone: (Long) -> Unit, rememberSha: () -> Unit,
    ): Boolean {
        AppLog.line("自动链：静默通道不可用（$reason）→ 回退系统安装器 ${apk.absolutePath}")
        set(key, Ui.AwaitingUser(reason))
        try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
            context.startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            set(key, Ui.Failed("静默不可用（$reason）；系统安装器也起不来：${e.message ?: e.javaClass.simpleName}"))
            AppLog.line("[RED] 自动链：系统安装器起不来：${e.message}")
            return false
        }
        val deadline = System.currentTimeMillis() + 10 * 60_000
        while (System.currentTimeMillis() < deadline) {
            if (gameApps.universalLastUpdate() >= firedAt) {
                rememberSha()
                onDone(System.currentTimeMillis() - started)
                library.rescan()
                return true
            }
            try {
                Thread.sleep(2_000)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                return false
            }
        }
        set(key, Ui.Failed("系统安装器里没装成（取消或超时）：${GameAppLauncher.UNIVERSAL_PACKAGE}"))
        AppLog.line("[RED] 自动链：回退后未完成（取消或超时）")
        return false
    }
}
