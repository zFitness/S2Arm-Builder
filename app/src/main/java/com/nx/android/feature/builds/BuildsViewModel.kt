package com.nx.android.feature.builds

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.compose.runtime.snapshotFlow
import com.nx.android.appstate.LibraryState
import com.nx.android.appstate.PortState
import dagger.hilt.android.lifecycle.HiltViewModel
import java.io.File
import javax.inject.Inject
import com.nx.android.domain.porting.PortPhase
import com.nx.android.data.porting.BuildSessionRepository
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class BuildsUiState(
    val target: String? = null,
    val phase: PortPhase = PortPhase.IDLE,
    val progress: Float = 0f,
    val gameFile: String = "",
    val startedAt: Long = 0L,
    val stageOf: Int = 0,
    val stages: Int = 0,
    val stageName: String = "",
    val stageStep: String = "",
    val log: List<String> = emptyList(),
    val history: List<PortState.Record> = emptyList(),
    val running: Boolean = false,
)

/**
 * 构建页的状态。目标的身份走离线判据（prune-porter-residue 2.5 方案 A）：这里不再起 porter
 * inspect 去读游戏文件——payload 里本就没有 porter.phone_cli，读注定失败；「认游戏」以
 * 构建日志 / 事件流为准（oneclick 本来就自己认）。构建包与构建选项随 porter 契约砍除
 * （prune-porter-residue 2.2 / 2.3）。
 */
@HiltViewModel
class BuildsViewModel @Inject constructor(
    val library: LibraryState,
    val port: PortState,
    val placement: com.nx.android.appstate.PlacementState,
    val autoInstall: com.nx.android.appstate.BuildToPlayCoordinator,
    val scan: com.nx.android.appstate.SourceScanState,
    private val sessions: BuildSessionRepository,
) : ViewModel() {
    var selectedBuildId by mutableStateOf("")
        private set
    var preparing by mutableStateOf(false)
        private set

    // Eagerly：这一页不在眼前时也跟着一份状态（切回来时第一帧就是选中的那个游戏，不是空的那一页）
    val uiState: StateFlow<BuildsUiState> = snapshotFlow {
        BuildsUiState(
            target = library.buildsTarget?.absolutePath,
            phase = port.phase,
            progress = port.progress,
            gameFile = port.gameFile,
            startedAt = port.startedAt,
            stageOf = port.stageOf,
            stages = port.stages,
            stageName = port.stageName,
            stageStep = port.stageStep,
            log = port.log,
            history = port.history,
            running = port.running,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, BuildsUiState())

    fun setTarget(file: File?) {
        selectedBuildId = ""
        preparing = file != null
        library.buildsTarget = file
    }

    fun buildStarted() { preparing = false }

    fun openBuild(id: String) { selectedBuildId = id }
    fun closeBuild() { selectedBuildId = "" }
    fun logTail(id: String): List<String> = if (id == port.buildId) port.log else sessions.tail(id)
    fun fullLog(id: String): String = runCatching {
        val file = sessions.logFile(id) ?: return ""
        file.readText(Charsets.UTF_8)
    }.getOrDefault("")

    fun clearLog() = port.clearLog()
}
