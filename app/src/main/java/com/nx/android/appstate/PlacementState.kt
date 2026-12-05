package com.nx.android.appstate

import androidx.compose.runtime.mutableStateMapOf
import com.nx.android.core.storage.AppPaths
import com.nx.android.data.AppLog
import com.nx.android.data.GameAppLauncher
import com.nx.android.data.InPlacePlacement
import com.nx.android.data.PlacedGamesStore
import com.nx.android.domain.GameIdentity
import com.nx.android.domain.PlacedGame
import java.io.File
import java.util.concurrent.Executors
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 交付（swap-delivery-to-two-piece）：构建成功后把两件套写进通用 App 的导入文件夹
 *（Android/media/org.s2arm.android/放这里导入/，免权限直写；直写被拒走 ACTION_VIEW 回退）。
 *
 * 触发有两条路，同走一个后台执行器：
 *  - 构建完成（PortCompletionCoordinator 的 DONE 分支，恰好一次）；
 *  - 完成卡上的「交付」按钮（老会话、失败重试）。
 *
 * 状态按交付目录（buildOut/delivery/）认，完成卡照着画：交付中（字节进度）/ 已交付（两件套
 * 在导入文件夹）/ 失败（人话原因 + 重试）/ 待打开（直写被拒，走「用 S2Arm 打开」回退）。
 * 同一局重复触发按导入文件夹里两件套在不在幂等跳过；交付成功后清交付目录的源件（字节已在
 * 导入文件夹），并叫库重扫。「已安装」态删除：导入与安装结果以通用 App 库页为准。
 */
@Singleton
class PlacementState @Inject constructor(
    private val paths: AppPaths,
    private val store: PlacedGamesStore,
    private val library: LibraryState,
    private val port: PortState,
    private val gameApps: GameAppLauncher,
) {

    sealed interface Ui {
        /** 还没查过这一局的交付状态（后台在查） */
        data object Checking : Ui
        /** 查过了：这一局还没交付（给「交付」按钮） */
        data object None : Ui
        data class Placing(val done: Long, val total: Long) : Ui
        data class Placed(val game: PlacedGame) : Ui
        /** 直写被拒：产物不丢，调用方走「用 S2Arm 打开」（ACTION_VIEW 递 .s2arm 给通用 App） */
        data class NeedsView(val s2arm: File, val reason: String) : Ui
        /** 通用 App 未装：交付挂起（系统不让建它的包目录）。产物保留，装好后「交付」即重试 */
        data object NeedsInstall : Ui
        data class Failed(val reason: String) : Ui
    }

    /**
     * 交付完成后的下一棒（build-to-play-automation 的通用 App 首装引导挂在 BuildToPlayCoordinator；
     * 构建完成的自动交付与卡上的手动交付都经过它）。钩子的异常不回头咬交付（交付这时已经落成）。
     */
    var afterPlaced: ((PlacedGame) -> Unit)? = null

    /** 直写被拒的回退口：调用方（Activity）拿 .s2arm 发 ACTION_VIEW（「用 S2Arm 打开」） */
    var needsView: ((File) -> Unit)? = null

    /** 通用 App 未装的挂起口：调用方接首装引导（BuildToPlayCoordinator.guideUniversal） */
    var needsInstall: (() -> Unit)? = null

    private val states = mutableStateMapOf<String, Ui>()
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "s2a-placement") }
    // 已派去查的 key（普通集合，不是快照状态：stateFor 在组合期间被调，写快照状态会和
    // 执行器线程的写撞成「concurrent change during composition」——真机实测崩过）
    private val requested = HashSet<String>()

    private val placement = lazy { InPlacePlacement(paths.universalImportDir) { AppLog.line(it) } }

    /** 这张交付卡的交付状态；第一次问先在后台查（回执 + 台账），查到前是 Checking */
    fun stateFor(releaseDir: File): Ui {
        val key = releaseDir.absolutePath
        states[key]?.let { return it }
        val first = synchronized(requested) { requested.add(key) }
        if (first) executor.execute { detect(releaseDir) }
        return Ui.Checking
    }

    /**
     * 交付一局（构建完成的自动触发与卡上的手动触发同一条路）。同一局已交付过（台账里两件套
     * 还在导入文件夹）就跳过——重复完成事件 / 重复点按不多拷一遍。
     */
    fun placeAsync(releaseDir: File, game: String) {
        executor.execute { place(releaseDir, game) }
    }

    private fun detect(releaseDir: File) {
        val key = releaseDir.absolutePath
        val sidecar = placement.value.readSidecar(releaseDir)
        val placed = sidecar?.let { store.all()[it.titleId] }?.takeIf { it.bothPresent }
        states[key] = if (placed != null) Ui.Placed(placed) else Ui.None
    }

    private fun place(releaseDir: File, game: String) {
        val key = releaseDir.absolutePath
        if (states[key] is Ui.Placing) return   // 正在交付这一局：重复触发不多拷
        // 交付第一步先核通用 App 在位：它没装，系统不让建它的包目录
        //（Android/media/<pkg>/ 建树实证被拒，FUSE 按包名隔离）——先引导装（一次），
        // 交付挂起：两件套保留在交付目录，装好后「交付」按钮即重试，不需要重跑构建
        if (!gameApps.universalReady()) {
            AppLog.line("通用 App 未装：交付挂起（两件套保留在交付目录）——先安装 S2Arm，装好点「交付」重试")
            states[key] = Ui.NeedsInstall
            runCatching { needsInstall?.invoke() }
                .onFailure { AppLog.line("[RED] 首装引导起不来：${it.message}") }
            return
        }
        val sidecar = placement.value.readSidecar(releaseDir) ?: run {
            states[key] = Ui.Failed("交付目录读不出回执或两件套不全：${releaseDir.absolutePath}")
            return
        }
        val existing = store.all()[sidecar.titleId]
        if (existing != null && existing.bothPresent) {
            AppLog.line("已交付过（两件套在导入文件夹），不再重复拷贝")
            states[key] = Ui.Placed(existing)
            library.rescan()
            runCatching { afterPlaced?.invoke(existing) }
                .onFailure { AppLog.line("[RED] 交付后的自动链触发失败：${it.message}") }
            return
        }

        states[key] = Ui.Placing(0, 1)
        val started = System.currentTimeMillis()
        val result = placement.value.place(sidecar) { done, total -> states[key] = Ui.Placing(done, total) }
        if (result.fallback) {
            // 直写被拒：产物在交付目录原样保留，走「用 S2Arm 打开」回退（通用 App 落进同一文件夹照常配对）
            AppLog.line("[RED] 交付失败：${result.error}；走 ACTION_VIEW 回退")
            states[key] = Ui.NeedsView(result.s2arm ?: sidecar.s2arm, result.error)
            runCatching { needsView?.invoke(result.s2arm ?: sidecar.s2arm) }
                .onFailure { AppLog.line("[RED] ACTION_VIEW 回退起不来：${it.message}") }
            return
        }
        if (!result.ok || result.s2arm == null) {
            states[key] = Ui.Failed(result.error)
            return
        }
        val placed = PlacedGame(
            titleId = sidecar.titleId,
            path = result.target?.canonicalPath ?: paths.universalImportDir.canonicalPath,
            name = sidecar.name.ifEmpty { GameIdentity.displayName(File(game)) },
            s2armPath = result.s2arm!!.canonicalPath,
            imgPath = result.img?.canonicalPath ?: "",
            releaseDir = key,
            source = game,
            packId = result.packId,
            placedAt = System.currentTimeMillis(),
            files = result.files,
            bytes = result.bytes,
        )
        store.put(placed)
        AppLog.line("已交付：${placed.s2armPath} + ${placed.imgPath}（${"%.1f".format(result.bytes / 1e9)} GB，" +
            "拷了 ${(System.currentTimeMillis() - started) / 1000} 秒；通用 App 前台自动导入，库页以它为准）")
        placement.value.deleteDelivered(releaseDir)
        states[key] = Ui.Placed(placed)
        library.rescan()
        runCatching { afterPlaced?.invoke(placed) }
            .onFailure { AppLog.line("[RED] 交付后的自动链触发失败：${it.message}") }
    }

    /**
     * 交付后的工作区清理（extract/roots/logs/staging/android-delivery）。有构建在跑就跳过：
     * 工作区是它的（续跑的解包缓存、改写根），清了就把它掐死在半路——真机实测过幂等跳过把
     * 清理一起跳掉、37 GB 中间产物留在盘上的情形，所以清理跟交付走，但只在没有构建在跑时走。
     */
    private fun cleanIntermediates() {
        if (port.running) {
            AppLog.line("有构建在跑，中间产物留给它（交付后不清工作区）")
            return
        }
        InPlacePlacement.cleanIntermediates(paths.buildOut, paths.buildSrc) { AppLog.line(it) }
    }
}
