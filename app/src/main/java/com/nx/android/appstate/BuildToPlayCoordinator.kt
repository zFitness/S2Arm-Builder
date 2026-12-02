package com.nx.android.appstate

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.mutableStateMapOf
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
 * 一键到底的自动链（build-to-play-automation）：就位完成 → 静默安装 → 库页可玩态。
 *
 * 链挂在 PlacementState 的 afterPlaced 上：构建完成的自动就位与完成卡上的手动就位同走一条路，
 * 链从「就位完成」往后接（就位本身仍是 R4 的实现，不动）。设置「构建后自动安装」
 * （PrefsStore.AUTO_INSTALL，默认开）关着时链不启动：就位完成即止，装机按钮等玩家（R4 手动链）。
 *
 * 状态按 titleId 记（库卡与完成卡都按它查）：安装中 / 已转系统安装器等确认 / 已装好 / 失败
 * （原因）。失败不静默吞：完成卡与库页显示原因，并给「重试 / 手动装」入口。每一步落 AppLog。
 *
 * 进程在链途中被杀：链不续跑（完成台账保证一局只触发一次），库卡的「安装 APK」就是手动入口——
 * 这是如实的状态，不假装链还在。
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
        /** 静默安装在跑（su pm install -r） */
        data object Installing : Ui

        /** 静默通道不可用，已回退系统安装器：等玩家在安装器里确认一次（后台轮询装机结果） */
        data class AwaitingUser(val reason: String) : Ui

        /** 装好了（pkg 是 APK 解出的包名，millis 是安装这一步的耗时——同版本重装也是真装） */
        data class Done(val pkg: String, val millis: Long) : Ui

        /** 机上的包比这局产物新（不降级），没动：pkg 已在机上 */
        data class Present(val pkg: String) : Ui

        /** 链断在安装这一步：原因是人话（pm 的 Failure 原文 / 回退后玩家取消或超时 / 源不在） */
        data class Failed(val reason: String) : Ui
    }

    private val states = mutableStateMapOf<String, Ui>()
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "s2a-auto-install") }

    /**
     * 每一次链跑一个代号：重试 / 新一局把旧的轮询顶掉（旧轮询看到代号变了就自己退，
     * 不再发安装器 intent、不覆盖新一局的状态）
     */
    private val generations = HashMap<String, Int>()

    init {
        // 就位完成是这条链的起点（构建完成的自动触发与完成卡的手动触发同走这一个钩子）
        placement.afterPlaced = { placed -> onPlaced(placed) }
    }

    /** 这张卡（titleId）的链状态；没跑过 / 开关关着 → null */
    fun stateFor(titleId: String): Ui? = states[titleId]

    /** 失败后的「重试」：从安装这一步重新跑（就位是上游的事；就位失败走就位自己的重试） */
    fun retry(placed: PlacedGame) = enqueue(placed)

    /** 已装包的 versionCode；未装 / 读不出 → null（按未装处理：装，pm 自会如实报） */
    private fun installedVersionCode(pkg: String): Long? = try {
        context.packageManager.getPackageInfo(pkg, 0).longVersionCode
    } catch (e: Exception) {
        null
    }

    /** 已装包的 lastUpdateTime（落包时刻，pm install -r 每装必刷新）；未装 / 读不出 → 0 */
    private fun installedLastUpdate(pkg: String): Long = try {
        context.packageManager.getPackageInfo(pkg, 0).lastUpdateTime
    } catch (e: Exception) {
        0L
    }

    /** 产物 APK 自己的 versionCode（权威源，与包名同一个解处）；解不出 → null（照样装，pm 自会判） */
    private fun apkVersionCode(apk: File): Long? = try {
        context.packageManager.getPackageArchiveInfo(apk.absolutePath, 0)?.longVersionCode
    } catch (e: Exception) {
        null
    }

    private fun onPlaced(placed: PlacedGame) {
        if (!prefs.bool(PrefsStore.AUTO_INSTALL, true)) {
            AppLog.line("构建后自动安装关着：就位完成即止（装机按钮在完成卡与库页）")
            return
        }
        enqueue(placed)
    }

    private fun enqueue(placed: PlacedGame) {
        val gen = synchronized(generations) {
            val next = (generations[placed.titleId] ?: 0) + 1
            generations[placed.titleId] = next
            next
        }
        executor.execute { chain(placed, gen) }
    }

    private fun chain(placed: PlacedGame, gen: Int) {
        val key = placed.titleId
        if (synchronized(generations) { generations[key] != gen }) return   // 起跑前已被新一局顶掉
        val pkg = gameApps.packageNameOf(placed)
        if (pkg == null) {
            states[key] = Ui.Failed("包名解析失败：就位产物的 game.apk 读不出包名")
            AppLog.line("[RED] 自动安装：${placed.titleId} 包名解析失败")
            return
        }
        // 覆盖装语义（spec）：机上的包要比这局产物新才跳过（不降级）；同版本也照装——S2Arm 出包的
        // versionCode 来自游戏版本，同游戏重建不递增，而 pm install -r 同版本实测装得上、数据保留
        // （真机：同 versionCode 重装 Success，firstInstallTime 不变），装完机上的包保证是本局产物。
        // versionCode 以 APK 自身为权威源（与包名同一处解出），不猜。已装但被停用的照样按版本比
        val apk = File(placed.path, "game.apk")
        val installedVersion = installedVersionCode(pkg)
        val apkVersion = apkVersionCode(apk)
        if (installedVersion != null && apkVersion != null && installedVersion > apkVersion) {
            states[key] = Ui.Present(pkg)
            AppLog.line("自动安装：$pkg 机上是更新版（versionCode $installedVersion > 本局 $apkVersion），不降级，跳过")
            library.rescan()
            return
        }
        // 静默通道的源：就位目录的兄弟文件（共享存储，su 后的 pm 读得到；app 私有 release 它读不到）
        if (!apk.isFile) {
            states[key] = Ui.Failed("就位目录的 game.apk 不在：${apk.absolutePath}")
            AppLog.line("[RED] 自动安装：静默源不在 ${apk.absolutePath}")
            return
        }
        states[key] = Ui.Installing
        AppLog.line("自动安装：su pm install -r ${apk.absolutePath}（包 $pkg）")
        val started = System.currentTimeMillis()
        when (val result = installer.install(apk)) {
            SilentApkInstaller.Result.Success -> {
                val millis = System.currentTimeMillis() - started
                if (gameApps.installOf(placed) == GameAppInstall.INSTALLED) {
                    states[key] = Ui.Done(pkg, millis)
                    AppLog.line("自动安装完成：$pkg（${millis}ms），库页点「玩」")
                    library.rescan()
                } else {
                    states[key] = Ui.Failed("pm 报 Success 但包未出现：$pkg")
                    AppLog.line("[RED] 自动安装：pm 报 Success 但 $pkg 未出现")
                }
            }
            is SilentApkInstaller.Result.Failed ->
                // pm 级失败（INSTALL_FAILED_VERSION_DOWNGRADE 等）：回退系统安装器也是同一个败法，
                // 如实报因，「重试 / 手动装」入口在卡上
                states[key] = Ui.Failed(result.reason)
                    .also { AppLog.line("[RED] 自动安装：pm 失败（$pkg）：${result.reason}") }
            is SilentApkInstaller.Result.Unavailable ->
                fallbackToSystemInstaller(placed, pkg, result.reason, gen, started)
        }
    }

    /**
     * 回退通道（spec「回退引导安装」）：su 不在 / 被拒 / 超时 → FileProvider 把 APK 递给系统安装器，
     * 玩家在安装器里确认一次；后台轮询装机结果，装上了链照样闭环到「可玩」。
     */
    private fun fallbackToSystemInstaller(placed: PlacedGame, pkg: String, reason: String, gen: Int, started: Long) {
        val key = placed.titleId
        // 回退的源走 R5 口径（PlacedGame.installSource：私有 release 优先，兄弟文件兜底）——
        // 系统安装器对源包有处置权（Zui 默认勾删），私有副本被删了每局重建可再生，兄弟文件始终留全
        val apk = placed.installSource()
        if (apk == null) {
            states[key] = Ui.Failed("静默安装不可用（$reason），且没有可递给安装器的 APK")
            AppLog.line("[RED] 自动安装：静默不可用（$reason），installSource 也为空")
            return
        }
        AppLog.line("自动安装：静默通道不可用（$reason）→ 回退系统安装器 ${apk.absolutePath}")
        states[key] = Ui.AwaitingUser(reason)
        // 完成判据的基准：覆盖装时旧包一直在（installOf 从第 0 毫秒就是 INSTALLED，同版本重建连
        // versionCode 都不变），只有 lastUpdateTime 刷新才证明「这一局真装上了」
        val firedAt = System.currentTimeMillis()
        try {
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apk)
            context.startActivity(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (e: Exception) {
            states[key] = Ui.Failed("静默不可用（$reason）；系统安装器也起不来：${e.message ?: e.javaClass.simpleName}")
            AppLog.line("[RED] 自动安装：系统安装器起不来：${e.message}")
            return
        }
        // 装没装上看 lastUpdateTime（系统安装器不给调用方回话）：轮询到落包的那一刻闭环；
        // 玩家取消 / 放太久就如实说（重试 / 手动装入口还在卡上）
        val deadline = System.currentTimeMillis() + 10 * 60_000
        while (System.currentTimeMillis() < deadline) {
            if (synchronized(generations) { generations[key] != gen }) return   // 被新的一局顶掉
            if (installedLastUpdate(pkg) >= firedAt) {
                val millis = System.currentTimeMillis() - started
                states[key] = Ui.Done(pkg, millis)
                AppLog.line("自动安装完成（系统安装器）：$pkg（${millis}ms）")
                library.rescan()
                return
            }
            try {
                Thread.sleep(2_000)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
        }
        if (synchronized(generations) { generations[key] == gen }) {
            states[key] = Ui.Failed("系统安装器里没装成（取消或超时）：$pkg")
            AppLog.line("[RED] 自动安装：回退后未完成（取消或超时）：$pkg")
        }
    }
}
