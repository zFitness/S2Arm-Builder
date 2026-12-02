package com.nx.android.appstate

import androidx.compose.runtime.mutableStateMapOf
import com.nx.android.core.storage.AppPaths
import com.nx.android.data.AppLog
import com.nx.android.data.InPlacePlacement
import com.nx.android.data.PlacedGamesStore
import com.nx.android.domain.GameIdentity
import com.nx.android.domain.InPlaceLayout
import com.nx.android.domain.PlacedGame
import java.io.File
import java.util.concurrent.Executors
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 就位（R4）：构建成功后把 release 按「原地使用」约定摆到 /sdcard/S2Arm/Games/<titleId>/。
 *
 * 触发有两条路，同走一个后台执行器：
 *  - 构建完成（PortCompletionCoordinator 的 DONE 分支，恰好一次）；
 *  - 完成卡上的「就位」按钮（老会话、失败重试）。
 *
 * 状态按 release 目录（android-releases/<uuid>/）认，完成卡照着画：就位中（字节进度）/
 * 已就位（路径 + 指引）/ 失败（人话原因 + 重试）。同一局重复触发按 contentRoot 幂等跳过；
 * 就位成功后清工作区中间产物（extract/roots/logs/staging，android-releases 保留），并叫库
 * 重扫——库页的「已出包，待装机 / 原地使用」卡从台账（PlacedGamesStore）来。
 */
@Singleton
class PlacementState @Inject constructor(
    private val paths: AppPaths,
    private val store: PlacedGamesStore,
    private val library: LibraryState,
    private val port: PortState,
) {

    sealed interface Ui {
        /** 还没查过这一局的就位状态（后台在查） */
        data object Checking : Ui
        /** 查过了：这一局还没就位（给「就位」按钮） */
        data object None : Ui
        data class Placing(val done: Long, val total: Long) : Ui
        data class Placed(val game: PlacedGame) : Ui
        data class Failed(val reason: String) : Ui
    }

    /**
     * 就位完成后的下一棒（build-to-play-automation 的自动安装链挂在 BuildToPlayCoordinator；
     * 构建完成的自动就位与卡上的手动就位都经过它）。钩子的异常不回头咬就位（就位这时已经落成）。
     */
    var afterPlaced: ((PlacedGame) -> Unit)? = null

    private val states = mutableStateMapOf<String, Ui>()
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "s2a-placement") }
    // 已派去查的 key（普通集合，不是快照状态：stateFor 在组合期间被调，写快照状态会和
    // 执行器线程的写撞成「concurrent change during composition」——真机实测崩过）
    private val requested = HashSet<String>()

    /** 这张完成卡的就位状态；第一次问先在后台查（artifact.json + 台账），查到前是 Checking */
    fun stateFor(releaseDir: File): Ui {
        val key = releaseDir.absolutePath
        states[key]?.let { return it }
        val first = synchronized(requested) { requested.add(key) }
        if (first) executor.execute { detect(releaseDir) }
        return Ui.Checking
    }

    /**
     * 就位一局（构建完成的自动触发与卡上的手动触发同一条路）。同一局已就位过（contentRoot
     * 相同、目录还在）就跳过——重复完成事件 / 重复点按不多拷一遍。
     */
    fun placeAsync(releaseDir: File, game: String) {
        executor.execute { place(releaseDir, game) }
    }

    private fun detect(releaseDir: File) {
        val key = releaseDir.absolutePath
        val placed = try {
            val artifact = File(releaseDir, "artifact.json").readText()
            val titleId = InPlaceLayout.titleIdFromArtifact(artifact)
            val contentRoot = InPlaceLayout.contentRootFromArtifact(artifact)
            // 就位的是同一局（releaseDir 相同）或同一份内容（contentRoot 相同：同输入重出的局）都算已就位
            titleId?.let { store.all()[it] }?.takeIf {
                it.releaseDir == key || (it.contentRoot.isNotEmpty() && it.contentRoot == contentRoot)
            }
        } catch (e: Exception) {
            null
        }
        states[key] = if (placed != null && File(placed.path).isDirectory) Ui.Placed(placed) else Ui.None
    }

    private fun place(releaseDir: File, game: String) {
        val key = releaseDir.absolutePath
        if (states[key] is Ui.Placing) return   // 正在就位这一局：重复触发不多拷
        val artifact = try { File(releaseDir, "artifact.json").readText() } catch (e: Exception) {
            states[key] = Ui.Failed("读不出 artifact.json：${e.message}")
            return
        }
        val titleId = InPlaceLayout.titleIdFromArtifact(artifact)
        if (titleId == null) {
            // titleId 缺失判失败（spec）：不产生残缺的 Games 目录
            states[key] = Ui.Failed("artifact.json 读不出 titleId")
            AppLog.line("[RED] 就位失败：artifact.json 读不出 titleId（$key）")
            return
        }
        val contentRoot = InPlaceLayout.contentRootFromArtifact(artifact)
        val existing = store.all()[titleId]
        if (existing != null && existing.contentRoot.isNotEmpty() && existing.contentRoot == contentRoot
            && File(existing.path).isDirectory) {
            AppLog.line("已就位过（同一份内容 ${existing.path}），不再重复拷贝")
            cleanIntermediates()
            states[key] = Ui.Placed(existing)
            library.rescan()
            runCatching { afterPlaced?.invoke(existing) }
                .onFailure { AppLog.line("[RED] 就位后的自动链触发失败：${it.message}") }
            return
        }

        states[key] = Ui.Placing(0, 1)
        val started = System.currentTimeMillis()
        val result = InPlacePlacement(paths.s2aGames) { AppLog.line(it) }
            .place(releaseDir) { done, total -> states[key] = Ui.Placing(done, total) }
        if (!result.ok || result.target == null) {
            states[key] = Ui.Failed(result.error)
            return
        }
        val placed = PlacedGame(
            titleId = titleId,
            path = result.target.canonicalPath,
            name = GameIdentity.displayName(File(game)),
            apkPath = File(releaseDir, "game.apk").absolutePath,
            releaseDir = key,
            source = game,
            contentRoot = result.contentRoot,
            placedAt = System.currentTimeMillis(),
            files = result.files,
            bytes = result.bytes,
        )
        store.put(placed)
        AppLog.line("已就位：${placed.path}（${result.files} 个文件 / ${"%.1f".format(result.bytes / 1e9)} GB，" +
            "拷了 ${(System.currentTimeMillis() - started) / 1000} 秒；游戏 app「更多 → 原地使用游戏」选这个文件夹）")
        cleanIntermediates()
        states[key] = Ui.Placed(placed)
        library.rescan()
        runCatching { afterPlaced?.invoke(placed) }
            .onFailure { AppLog.line("[RED] 就位后的自动链触发失败：${it.message}") }
    }

    /**
     * 就位后的工作区清理（extract/roots/logs/staging，android-releases 保留）。有构建在跑就跳过：
     * 工作区是它的（续跑的解包缓存、改写根），清了就把它掐死在半路——真机实测过幂等跳过把
     * 清理一起跳掉、37 GB 中间产物留在盘上的情形，所以清理跟就位走，但只在没有构建在跑时走。
     */
    private fun cleanIntermediates() {
        if (port.running) {
            AppLog.line("有构建在跑，中间产物留给它（就位后不清工作区）")
            return
        }
        InPlacePlacement.cleanIntermediates(paths.buildOut, paths.buildSrc) { AppLog.line(it) }
    }
}
