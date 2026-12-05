package com.nx.android.appstate

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.nx.android.R
import com.nx.android.core.storage.AppPaths
import com.nx.android.data.AppLog
import com.nx.android.data.AppLocale
import com.nx.android.data.SourceInspector
import com.nx.android.domain.SourceFiles
import com.nx.android.domain.SourceRef
import com.nx.android.domain.SourceScanLogic
import com.nx.android.domain.environment.EnvironmentSetup
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 源目录扫描（on-device-builder-source-scan）：选定一个文件夹 → 按上游口径找候选 → guest
 * `nx_unpack --inspect` 逐个识别（进度「已识别 x/y · 正在识别 …」可见可取消）→ 按内容配对 →
 * **发现即入库**（无勾选 gate；按 titleId 去重，跨目录合并；误扫的单款「移除」兜底）→ 结果页
 * 带「去构建」显式跳转。
 *
 * 性能口径（真机 9e871a36 实测）：inspect 头部只读，NSP/XCI 每次 ≈0.3s 固定开销、与文件大小
 * 无关；慢的是整流模式 NSZ（GB 级首扫几十秒）。对策：**识别缓存**（path,size,mtime → 结果，
 * 未变文件不起进程、二次扫描秒出）+ **3 路并发**（I/O 型，不过量）。逐文件耗时进日志。
 */
@Singleton
class SourceScanState @Inject constructor(
    private val environmentSetup: EnvironmentSetup,
    private val paths: AppPaths,
    private val repository: com.nx.android.domain.library.GameLibraryRepository,
    private val library: LibraryState,
    private val locale: AppLocale,
    private val inspector: SourceInspector,
    private val iconStore: com.nx.android.data.GameIconStore,
) {

    enum class Phase { IDLE, SCANNING, ADDED, ERROR }

    var phase by mutableStateOf(Phase.IDLE); private set
    var dir by mutableStateOf(""); private set          // 正在扫描 / 建卡的源目录
    var done by mutableStateOf(0); private set          // 已识别 x
    var total by mutableStateOf(0); private set         // / y
    var current by mutableStateOf(""); private set      // 正在识别的文件名
    var currentAt by mutableStateOf(0L); private set    // 它开始的时间（进度上的秒数用）
    var added by mutableStateOf(0); private set         // 新登记了几款（ADDED 态）
    var updated by mutableStateOf(0); private set       // 已在库、源记忆被刷新的款
    var message by mutableStateOf(""); private set      // 错误文案 / 取消说明
    var games by mutableStateOf(listOf<SourceScanLogic.DiscoveredGame>()); private set

    @Volatile private var cancelled = false
    private var worker: Thread? = null

    /**
     * 扫描一个源目录并登记发现的全部款。库页主入口与「添加文件」（取父目录）共用这里——
     * 没有 gate：扫到什么登记什么，误扫的单款移除兜底。
     */
    fun start(dir: File) {
        if (phase == Phase.SCANNING) return   // 一次一个扫描
        cancelled = false
        this.dir = dir.absolutePath
        done = 0; total = 0; added = 0; updated = 0
        current = ""; currentAt = 0; message = ""
        games = emptyList()
        worker = Thread { runScan(dir) }.apply { start() }
    }

    /** 取消：识别循环停下、在跑的 guest 进程杀掉，不登记任何款 */
    fun cancel() {
        cancelled = true
        inspector.cancelCurrent()
    }

    /** 关掉对话框（错误 / 结果页）：回到空闲 */
    fun dismiss() {
        if (phase != Phase.SCANNING) { phase = Phase.IDLE; message = "" }
    }

    // ---- 扫描线程 ---------------------------------------------------------------------------------------------------

    private fun runScan(dir: File) {
        // 前置只挡物理上做不下去的（玩家操作原则）：环境没就绪起不了 guest、没 keys 读不出内容——
        // 都说人话并给下一步，不静默
        if (!environmentSetup.ready) { fail(locale.str(R.string.scan_err_env)); return }
        val keys = paths.buildKeys
        if (!keys.isFile) { fail(locale.str(R.string.scan_err_keys)); return }
        val candidates = SourceFiles.candidates(dir)
        if (candidates.isEmpty()) { fail(locale.str(R.string.scan_err_no_candidates)); return }
        phase = Phase.SCANNING
        total = candidates.size
        val found = java.util.Collections.synchronizedList(
            ArrayList<SourceScanLogic.CandidateInspect>(candidates.size))
        // 3 路并发（inspect 是 I/O + 单文件固定开销型；不过量，别把手机 flash 打满影响前台）
        val next = AtomicInteger(0)
        val done0 = AtomicInteger(0)
        val pool = (0 until 3).map {
            Thread {
                while (!cancelled) {
                    val i = next.getAndIncrement()
                    if (i >= candidates.size) return@Thread
                    val f = candidates[i]
                    val t0 = System.currentTimeMillis()
                    current = f.name; currentAt = t0
                    val packages = inspector.inspect(f, keys) { line -> AppLog.line(line) }
                    val secs = (System.currentTimeMillis() - t0) / 1000.0
                    done = done0.incrementAndGet()
                    // 逐文件耗时进日志（真机耗时口径的数据来源；读不出的同上游打一行跳过，不静默）
                    if (packages.isEmpty()) AppLog.line(
                        String.format("识别 %d/%d 读不出，跳过：%s（%.1fs）", done, total, f.name, secs))
                    else AppLog.line(
                        String.format("识别 %d/%d：%s（%.1fs，%d 个包）", done, total, f.name, secs, packages.size))
                    found += SourceScanLogic.CandidateInspect(f.absolutePath, packages.isNotEmpty(), packages)
                }
            }
        }
        pool.forEach { it.start() }
        pool.forEach { t -> runCatching { t.join() } }
        if (cancelled) { reset(locale.str(R.string.scan_cancelled)); return }
        val paired = SourceScanLogic.pair(found)
        if (paired.isEmpty()) { fail(locale.str(R.string.scan_err_all_failed)); return }
        games = paired
        register(paired, dir)
    }

    /** 发现即入库（无勾选 gate）：按 titleId 去重（源记忆按键覆盖 = 同款跨目录以最新扫描为准） */
    private fun register(list: List<SourceScanLogic.DiscoveredGame>, dir: File) {
        val known = repository.sourceRefs()
        var newCount = 0
        var updCount = 0
        for (g in list) {
            if (known.containsKey(g.baseId)) updCount++ else newCount++
            repository.rememberSourceRef(g.baseId, SourceRef(
                path = g.baseFile, dir = dir.absolutePath, name = g.name, ver = g.display))
        }
        library.rescan()
        // 结果页：带「去构建」显式跳转，不自动跳（页面定案）
        added = newCount
        updated = updCount
        phase = Phase.ADDED
        fetchIconsInBackground(list)
    }

    /**
     * 图标后台补齐（on-device-builder-source-scan 定案 3）：列表已经出了，不阻塞——逐款离线取
     * （上游 --nacp-only，只读控制分区），取到一款就 bump 一次让那一行刷新。取最新更新的控制
     * 分区图标（没有更新用本体的）；没 keys / 取不出 → 占位图，不报错。已缓存（同版本）零成本。
     */
    private fun fetchIconsInBackground(list: List<SourceScanLogic.DiscoveredGame>) {
        val keys = paths.buildKeys
        if (!keys.isFile) return
        Thread {
            for (g in list) {
                if (iconStore.has(g.baseId, g.display)) continue
                // 图标取最新更新的控制分区；没有更新用本体
                val file = if (g.update.isNotEmpty())
                    g.files.map(::File).lastOrNull { it.isFile } ?: File(g.baseFile)
                else File(g.baseFile)
                val bytes = inspector.fetchIcon(file, keys, File(paths.tmp, "icon-${g.baseId}")) ?: continue
                iconStore.store(g.baseId, g.display, bytes)
                library.bumpIcons()
            }
        }.apply {
            name = "icon-fetch"
            isDaemon = true
            start()
        }
    }

    private fun fail(text: String) {
        message = text
        phase = Phase.ERROR
    }

    private fun reset(text: String) {
        message = text
        phase = Phase.IDLE
    }
}
