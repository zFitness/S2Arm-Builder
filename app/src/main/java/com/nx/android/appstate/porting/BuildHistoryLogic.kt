package com.nx.android.appstate.porting

import com.nx.android.appstate.PortState
import com.nx.android.domain.porting.PortPhase

/**
 * 构建页历史行模型与排序（on-device-builder-source-scan 定案修正：构建页 = 只有构建历史）。
 * 一条 = 一次构建记录，**最新在上**；名字优先识别出的款名 / 包清单名（不是原始文件名——
 * [PortState.Record.game] 是源路径，识别名由调用方给）。
 */
object BuildHistoryLogic {

    data class Row(
        val id: String,
        val game: String,
        val name: String,
        val seconds: Long,
        val phase: PortPhase,
        val startedAt: Long,
    )

    /** 历史行：按开始时间倒序（最新在上），名字走调用方的识别口径 */
    fun rows(records: List<PortState.Record>, nameOf: (PortState.Record) -> String): List<Row> =
        records.sortedByDescending { it.startedAt }.map { r ->
            Row(r.id, r.game, nameOf(r), r.seconds, r.phase, r.startedAt)
        }
}
