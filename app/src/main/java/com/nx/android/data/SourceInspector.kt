package com.nx.android.data

import com.nx.android.core.storage.AppPaths
import com.nx.android.data.AppLog
import com.nx.android.domain.SourceFiles
import com.nx.android.domain.SourceScanLogic
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 识别执行器（on-device-builder-source-scan 扫描性能轮）：一个候选文件跑一次 guest
 * `nx_unpack --inspect`，命中 [cache] 的文件不起进程。扫描（SourceScanState）与构建期按款
 * staging（PortRunner）共用这一份实现与缓存——识别结果全 App 一份，谁先扫谁写入。
 */
@Singleton
class SourceInspector internal constructor(
    private val guestLauncher: com.nx.android.domain.environment.GuestProcessLauncher,
    private val nxUnpack: File,
    private val cache: SourceScanCache,
) {

    @Inject
    constructor(guestLauncher: com.nx.android.domain.environment.GuestProcessLauncher,
                paths: AppPaths, cache: SourceScanCache) : this(guestLauncher, paths.nxUnpack, cache)

    /** 单文件超时兜底（NSZ 整流解压可达几十秒，给它宽限；到点杀掉按「读不出」处理） */
    var timeoutSeconds: Long = 300

    private val live = java.util.concurrent.ConcurrentHashMap.newKeySet<Process>()

    /** 停掉在跑的那几个（并发识别的取消口；构建期不用它） */
    fun cancelCurrent() {
        for (p in live) runCatching { p.destroyForcibly() }
    }

    /**
     * 识别一个候选：缓存命中直接回；未命中起 guest（与构建管线同一份工具与环境），成功写缓存。
     * 返回包清单，读不出 = 空（调用方按上游「读不出，跳过」口径处理）。可并发调用（扫描 3 路）。
     */
    fun inspect(file: File, keys: File, log: (String) -> Unit = {}): List<SourceScanLogic.InspectPackage> {
        cache.get(file.absolutePath, file.length(), file.lastModified())?.let { return it }
        val stderr = StringBuilder()
        var watcher: Thread? = null
        var proc: Process? = null
        return try {
            val started = guestLauncher.guestDirect(listOf(
                nxUnpack.absolutePath, keys.absolutePath, "--inspect", file.absolutePath))
            proc = started; live.add(started)
            watcher = Thread {
                runCatching { if (!started.waitFor(timeoutSeconds, java.util.concurrent.TimeUnit.SECONDS)) started.destroyForcibly() }
            }.apply { start() }
            // stderr 要排走（管道满会卡住识别进程）；一段就够，不是错误文案的正源
            Thread {
                runCatching {
                    started.errorStream.bufferedReader().forEachLine { if (stderr.length < 2000) stderr.appendLine(it) }
                }
            }.apply { isDaemon = true; start() }
            val out = started.inputStream.bufferedReader().readText()
            val code = started.waitFor()
            if (code != 0) emptyList() else {
                val packages = SourceScanLogic.parseInspect(out)
                if (packages.isNotEmpty()) cache.put(file.absolutePath, file.length(), file.lastModified(), packages)
                packages
            }
        } catch (e: Exception) {
            emptyList()
        } finally {
            proc?.let { live.remove(it) }
            watcher?.join(1000)
            if (stderr.isNotBlank()) log("  · ${file.name} stderr: ${stderr.toString().trim().take(300)}")
        }
    }

    /**
     * 一个源目录里某一款的文件清单（构建期按款 staging 的清点）：候选发现 → 识别（吃缓存）→
     * 配对 → 取该款的本体 / 更新 / DLC 所在文件。目录里认不出该款 = 空清单（调用方如实回退）。
     */
    fun gameFiles(dir: File, titleId: String, keys: File, log: (String) -> Unit = {}): List<File> {
        val found = ArrayList<SourceScanLogic.CandidateInspect>()
        for (f in SourceFiles.candidates(dir)) {
            val packages = inspect(f, keys, log)
            found += SourceScanLogic.CandidateInspect(f.absolutePath, packages.isNotEmpty(), packages)
        }
        val games = SourceScanLogic.pair(found)
        val files = games.firstOrNull { it.baseId.equals(titleId, ignoreCase = true) }
            ?.files?.map(::File).orEmpty()
        return files.filter { it.isFile }
    }

    /**
     * 离线取一款的图标（on-device-builder-source-scan 定案 3）：上游 `--nacp-only` 只写控制分区
     * 与 icon.jpg，不重解资源。给[文件]（该款最新更新所在文件，没有更新就本体文件）跑一次，
     * 读产物目录的 icon.jpg；读不出（没 keys / 无控制分区）= null，调用方用占位图。调用方自备
     * [outDir]（用完自删）。
     */
    fun fetchIcon(file: File, keys: File, outDir: File): ByteArray? {
        return try {
            outDir.mkdirs()
            val proc = guestLauncher.guestDirect(listOf(
                nxUnpack.absolutePath, keys.absolutePath, outDir.absolutePath,
                "--nacp-only", file.absolutePath))
            val out = proc.inputStream.bufferedReader().readText()
            val code = proc.waitFor()
            if (code != 0) {
                AppLog.line("图标取不出（--nacp-only 退 $code）：${file.name}")
                null
            } else File(outDir, "icon.jpg").takeIf { it.isFile }?.readBytes()
        } catch (e: Exception) {
            null
        } finally {
            outDir.deleteRecursively()
        }
    }
}
