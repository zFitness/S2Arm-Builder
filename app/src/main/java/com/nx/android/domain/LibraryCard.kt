package com.nx.android.domain

import com.nx.android.domain.porting.PortPhase

/**
 * 卡片墙的态模型（swap-delivery-to-two-piece）：每张卡处于其中之一，失败态挂在最近一局失败的构建上。
 *
 * 「已安装」态删除：装机 = 通用 App（一次）+ 两件套交付（每款），导入与安装结果以通用 App 库页
 * 为准，builder 不再维护每款游戏的已安装态（inplace-install spec）。包名派生规则随之删除
 *（game-launch spec REMOVED）：起局统一拉固定包名 org.s2arm.android。
 *
 * 状态由设备事实联合推导（交付目录扫描 × 导入文件夹核对 × 构建会话），不从 builder 本地记录
 * 猜——本地台账（PlacedGamesStore）只补元数据（名字 / 源文件），文件在不在以设备扫描为准。
 */
enum class CardState {
    /** 未构建：可发起构建（有工作区 / 源文件记忆，或最近一局被取消 / 打断） */
    NOT_BUILT,

    /** 构建中：一局构建正在跑（阶段 / 进度 / 取消上卡片，数据流是 R3 的 --events） */
    BUILDING,

    /** 已构建：两件套产出在交付目录，还没写进通用 App 的导入文件夹（点卡 = 交付） */
    BUILT,

    /** 已交付：两件套成对写进导入文件夹（导入结果以通用 App 库页为准，builder 不再跟） */
    DELIVERED,

    /** 失败：最近一局构建失败（原因与重试入口上卡片） */
    FAILED,
}

/**
 * 构建会话侧的事实（内存态，作显示增强不作事实源）：在跑的那局，或最近一局的终态。
 * [reason] 是失败原因（日志尾部最近的 [RED] 行），只在 FAILED 时填。
 */
data class BuildFact(
    val titleId: String,
    val game: String,          // 源文件路径（重试 / 再构建带它）
    val sessionId: String,
    val phase: PortPhase,      // RUNNING = 构建中；FAILED = 失败态；CANCELLED/INTERRUPTED = 回到未构建
    val startedAt: Long,
    val reason: String = "",
    val stamp: String = "",    // 这局构建用的载荷 stamp（迭代轮：与当前载荷比对出「管线已更新」）
)

/** 卡片墙的一张卡：一个游戏（titleId）+ 它的态与各来源的事实 */
data class LibraryCard(
    val titleId: String,
    val name: String,
    val state: CardState,
    val placed: PlacedGame? = null,       // 已构建 / 已交付的事实（BUILT / DELIVERED 有；DELIVERED 的两件套在导入文件夹）
    val build: BuildFact? = null,         // BUILDING = 在跑的那局；FAILED = 失败的那局
    val entry: GameEntry? = null,         // 上游库卡（详情页 / 构建入口用；仅装机而来的卡没有）
    val sourcePath: String? = null,       // 再构建带的源文件（entry 的记忆，或失败那局的源）
    val lastBuildAt: Long = 0,            // 最近构建时间（卡片上的时间行）
    val stamp: String = "",               // 最近一局构建的载荷 stamp（空 = 无记录 / 构建中）
) {
    /** 卡片的稳定标识：一个 titleId 一张卡 */
    val key: String get() = titleId

    /**
     * 管线徽章（portrait-three-page-shell 迭代轮）：最近一局用的载荷 stamp 与当前载荷不同
     * = 载荷升级过，可以重新构建走新管线（单款「更新」）。空 stamp（无记录 / 构建中 / 旧
     * 记录没存过）不算旧——没有可比对的历史就不虚报。
     */
    fun pipelineStale(currentStamp: String): Boolean =
        stamp.isNotEmpty() && currentStamp.isNotEmpty() &&
            !stamp.equals(currentStamp, ignoreCase = true)
}

/** 态推导：纯规则（不碰 Android，JVM 上跑测试） */
object LibraryBoard {

    /**
     * 联合推导：上游库卡（工作区 / 源文件记忆）× 交付目录扫描（两件套产出）× 导入文件夹核对
     * （成对落定）× 构建会话。一个 titleId 一张卡。
     *
     * 状态优先级：构建中（活的）> 已交付（两件套在导入文件夹）> 已构建（两件套在交付目录）>
     * 失败（最近一局 FAILED）> 未构建。最近一局是 DONE 而设备上什么都没有的（交付目录被清、
     * 导入文件夹的件被通用 App 导入后删净）不留卡——库页不说假话；取消 / 打断留「未构建」卡
     * （玩家刚动过它，源文件记忆还在，重试一键可达）。
     */
    fun derive(
        entries: List<GameEntry>,
        built: Map<String, PlacedGame>,
        delivered: Map<String, PlacedGame>,
        builds: List<BuildFact>,
    ): List<LibraryCard> {
        val titleIds = LinkedHashSet<String>()
        entries.forEach { titleIds += it.titleId }
        titleIds += built.keys
        titleIds += delivered.keys
        builds.forEach { titleIds += it.titleId }

        val cards = ArrayList<LibraryCard>()
        for (tid in titleIds) {
            val entry = entries.firstOrNull { it.titleId == tid }
            val builtEntry = built[tid]
            val deliveredEntry = delivered[tid]
            val tidBuilds = builds.filter { it.titleId == tid }
            val running = tidBuilds.firstOrNull { it.phase == PortPhase.RUNNING }
            val latest = tidBuilds.maxByOrNull { it.startedAt }
            val state = when {
                running != null -> CardState.BUILDING
                deliveredEntry != null -> CardState.DELIVERED
                builtEntry != null -> CardState.BUILT
                latest?.phase == PortPhase.FAILED -> CardState.FAILED
                else -> CardState.NOT_BUILT
            }
            // 没卡的情形：设备上什么都没有，最近一局也不是失败 / 取消（DONE 的成功局已交付，
            // 通用 App 导入完把源也清了——构建历史是构建页的事，库页不留空壳卡）
            if (state == CardState.NOT_BUILT && entry == null &&
                (latest == null || latest.phase == PortPhase.DONE)) continue
            val name = (deliveredEntry ?: builtEntry)?.name?.takeIf { it.isNotBlank() && it != tid }
                ?: entry?.label
                ?: tid
            val placed = deliveredEntry ?: builtEntry
            cards += LibraryCard(
                titleId = tid,
                name = name,
                state = state,
                placed = placed,
                build = running ?: latest?.takeIf { state == CardState.FAILED },
                entry = entry,
                sourcePath = entry?.sourcePath ?: latest?.game,
                lastBuildAt = maxOf(latest?.startedAt ?: 0, placed?.placedAt ?: 0),
                stamp = latest?.stamp.orEmpty(),
            )
        }
        return cards.sortedBy { it.name.lowercase() }
    }
}
