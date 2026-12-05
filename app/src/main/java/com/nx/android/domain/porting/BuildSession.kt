package com.nx.android.domain.porting

/** One accepted build attempt. Paths are private app paths; the ID is stable for late callbacks and navigation. */
data class BuildSession(
    val id: String,
    val game: String,
    val phase: PortPhase,
    val output: String,
    val startedAt: Long,
    val seconds: Long = 0,
    val stage: String = "",
    val progress: Float = 0f,
    val legacy: Boolean = false,
    val logAvailable: Boolean = true,
    /** 这局构建用的载荷 stamp（portrait-three-page-shell 迭代轮）：与当前载荷比对出「管线已更新」 */
    val stamp: String = "",
) {
    val terminal: Boolean get() = phase in setOf(PortPhase.DONE, PortPhase.FAILED, PortPhase.CANCELLED, PortPhase.INTERRUPTED)
}
