package com.nx.android.appstate.porting

import com.nx.android.appstate.LibraryState
import com.nx.android.appstate.PlacementState
import com.nx.android.appstate.PortState
import com.nx.android.data.PrefsStore
import com.nx.android.domain.porting.PortCompletionLedger
import com.nx.android.domain.porting.PortPhase
import com.nx.android.domain.porting.PortCompletion
import com.nx.android.domain.porting.PortCompletionProcessor
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import org.json.JSONObject

/** Applies a terminal build result exactly once, independent of whether any screen is observing it. */
@Singleton
class PortCompletionCoordinator @Inject constructor(
    private val library: LibraryState,
    private val prefs: PrefsStore,
    private val placement: PlacementState,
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
                // 构建完即就位（R4）：产物按「原地使用」约定摆到 /sdcard/S2Arm/Games/<titleId>/。
                // 台账（PORT_COMPLETED）保证一局只触发一次；进程在就位途中被杀，完成卡上的
                // 「就位」按钮走同一个 placeAsync 补齐
                PortPhase.DONE -> {
                    library.noteDone(record.game, record.out)
                    File(record.out).parentFile?.let { placement.placeAsync(it, record.game) }
                }
                PortPhase.FAILED,
                PortPhase.CANCELLED,
                PortPhase.INTERRUPTED -> library.noteFailed(record.game)
                else -> Unit
            }
        }
        val json = JSONObject()
        completed.snapshot().forEachIndexed { index, value -> json.put(index.toString(), value) }
        prefs.putJson(PrefsStore.PORT_COMPLETED, json)
    }
}
