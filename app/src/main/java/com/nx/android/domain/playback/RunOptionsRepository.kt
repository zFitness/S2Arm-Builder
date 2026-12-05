package com.nx.android.domain.playback

import java.io.File

/** 启动前开关的三态：跟随档案/移植时的值、显式开、显式关。 */
enum class EnvSwitchChoice { FOLLOW, ON, OFF }

/** 旧名字留个别名，免得内外的调用点都要跟着改名。 */
typealias ReplayChoice = EnvSwitchChoice

/**
 * 数据包 env.txt 的运行前选项（gpu-driver-select 3.3：驱动行随旧契约下线——数据包 env.txt 在
 * 两件套世界无消费方，驱动选择收敛到全局的 selected.txt，见 domain/drivers）。
 */
data class RunOptionsSnapshot(
    val languages: List<Pair<String, String>> = emptyList(),
    val language: String? = null,
    val replay: EnvSwitchChoice = EnvSwitchChoice.FOLLOW,
    val menuButton: EnvSwitchChoice = EnvSwitchChoice.FOLLOW,
    val movieFast: EnvSwitchChoice = EnvSwitchChoice.FOLLOW,
    val externalDisplay: Boolean = false,
)

interface RunOptionsRepository {
    suspend fun read(pack: File): RunOptionsSnapshot
    suspend fun update(
        pack: File, language: String?,
        replay: EnvSwitchChoice = EnvSwitchChoice.FOLLOW,
        menuButton: EnvSwitchChoice = EnvSwitchChoice.FOLLOW,
        movieFast: EnvSwitchChoice = EnvSwitchChoice.FOLLOW,
        externalDisplay: Boolean = false,
    ): RunOptionsSnapshot
}
