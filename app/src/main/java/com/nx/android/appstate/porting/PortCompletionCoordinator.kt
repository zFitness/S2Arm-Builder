package com.nx.android.appstate.porting

import com.nx.android.appstate.LibraryState
import com.nx.android.appstate.PlacementState
import com.nx.android.appstate.PortState
import com.nx.android.core.storage.AppPaths
import com.nx.android.data.AppLog
import com.nx.android.data.PrefsStore
import com.nx.android.domain.porting.PortCompletionLedger
import com.nx.android.domain.porting.PortPhase
import com.nx.android.domain.porting.PortCompletion
import com.nx.android.domain.porting.PortCompletionProcessor
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.concurrent.thread
import org.json.JSONObject

/** Applies a terminal build result exactly once, independent of whether any screen is observing it. */
@Singleton
class PortCompletionCoordinator @Inject constructor(
    private val library: LibraryState,
    private val prefs: PrefsStore,
    private val placement: PlacementState,
    private val paths: AppPaths,
) {
    private val completed = run {
        val values = ArrayList<String>()
        val stored = prefs.json(PrefsStore.PORT_COMPLETED)
        for (key in stored.keys()) stored.optString(key).takeIf(String::isNotEmpty)?.let(values::add)
        PortCompletionLedger(values)
    }
    private val processor = PortCompletionProcessor(completed)

    @Synchronized
    fun complete(record: PortState.Record) {
        processor.complete(PortCompletion(record.game, record.phase, record.out, record.startedAt,
            record.id.takeUnless { record.legacy }.orEmpty())) {
            when (record.phase) {
                // 构建完即交付（swap-delivery-to-two-piece）：两件套写进通用 App 的导入文件夹。
                // 台账（PORT_COMPLETED）保证一局只触发一次；进程在交付途中被杀，完成卡上的
                // 「交付」按钮走同一个 placeAsync 补齐。源文件记忆按 titleId 记（交付回执里有，
                // 旧的 noteDone 读数据包目录，新契约没有它）
                PortPhase.DONE -> {
                    val deliveryDir = File(record.out).parentFile
                    // 回执（<名字>.json）里的 titleId 与款名：titleId 归卡，款名回填源记忆
                    // （存量单文件卡的迁移回填，on-device-builder-source-scan）
                    val receipt = deliveryDir?.let { dir ->
                        dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty()
                            .firstNotNullOfOrNull { f ->
                                runCatching {
                                    val o = org.json.JSONObject(f.readText())
                                    val tid = o.optString("titleId").takeIf { it.length == 16 } ?: return@runCatching null
                                    tid to o.optString("name")
                                }.getOrNull()
                            }
                    }
                    receipt?.let { (titleId, name) -> library.noteSourceOf(titleId, record.game, name) }
                    deliveryDir?.let { placement.placeAsync(it, record.game) }
                        ?: AppLog.line("[RED] 交付没有输入：record.out 的父目录读不出（${record.out}）")
                }
                PortPhase.FAILED,
                PortPhase.CANCELLED,
                PortPhase.INTERRUPTED -> library.noteFailed(record.game)
                else -> Unit
            }
        }
        if (!record.legacy) reclaimWorkspace()
        val json = JSONObject()
        completed.snapshot().forEachIndexed { index, value -> json.put(index.toString(), value) }
        prefs.putJson(PrefsStore.PORT_COMPLETED, json)
    }

    /** 构建终态后回收构建工作区（阶段根 + 解包缓存）。手机的文件系统没有块克隆（FICLONE 不可用，
     *  filecopy 静默退化为全拷），每个阶段根都是整份实拷，一款大游戏能积累 100+ GB；续跑缓存的
     *  价值远低于存储代价，终态一律回收——android-releases 硬链源与就位目录不动。代价：重跑同款
     *  从头开始，多花首次链路的几分钟。 */
    private fun reclaimWorkspace() {
        thread(start = true, name = "build-reclaim") {
            var freed = 0L
            for (name in listOf("roots", "extract")) {
                val dir = File(paths.buildOut, name)
                if (!dir.isDirectory) continue
                freed += dir.walkBottomUp().filter { it.isFile }.sumOf { it.length() }
                dir.deleteRecursively()
            }
            if (freed > 0) {
                AppLog.line("[清理] 构建工作区已回收 ${freed / (1L shl 20)} MB（阶段根 + 解包缓存）")
            }
        }
    }
}
