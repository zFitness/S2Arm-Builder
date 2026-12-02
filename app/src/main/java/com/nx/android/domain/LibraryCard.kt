package com.nx.android.domain

import com.nx.android.domain.porting.PortPhase

/**
 * 卡片墙（library-emulator-ui）的五态模型：每张卡处于五态之一，失败态挂在最近一局失败的构建上。
 *
 * 状态由设备事实联合推导（/sdcard/S2Arm/Games 扫描 × PackageManager 包列表 × 构建会话），
 * 不从 builder 本地记录猜——本地台账（PlacedGamesStore）只补元数据（名字 / release 路径 / 源文件），
 * 目录在不在、包在不在，都以设备扫描为准。
 */
enum class CardState {
    /** 未构建：可发起构建（有工作区 / 源文件记忆，或最近一局被取消 / 打断） */
    NOT_BUILT,

    /** 构建中：一局构建正在跑（阶段 / 进度 / 取消上卡片，数据流是 R3 的 --events） */
    BUILDING,

    /** 已就位：产物三件套在 Games/<titleId>/，游戏 app 未装（点卡 = 安装引导） */
    PLACED,

    /** 已安装：游戏 app 在机上，产物未就位（包在理论上就能玩——点卡用包名直接拉起） */
    INSTALLED,

    /** 可玩：产物就位 + 游戏 app 已装（点卡直接起局，R5 的拉起链路） */
    PLAYABLE,

    /** 失败：最近一局构建失败（原因与重试入口上卡片） */
    FAILED,
}

/** PackageManager 侧的事实：一个已装的 org.s2arm.game.* 包（标题 / 版本 / 装机时间都来自系统） */
data class InstalledGame(
    val titleId: String,
    val packageName: String,
    val label: String,
    val versionName: String = "",
    val lastUpdateTime: Long = 0,
)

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
)

/** 卡片墙的一张卡：一个游戏（titleId）+ 它的五态与各来源的事实 */
data class LibraryCard(
    val titleId: String,
    val name: String,
    val state: CardState,
    val placed: PlacedGame? = null,       // 已就位事实（PLACED / PLAYABLE 有）
    val installed: InstalledGame? = null, // 已安装事实（INSTALLED / PLAYABLE 有）
    val build: BuildFact? = null,         // BUILDING = 在跑的那局；FAILED = 失败的那局
    val entry: GameEntry? = null,         // 上游库卡（详情页 / 构建入口用；仅装机而来的卡没有）
    val sourcePath: String? = null,       // 再构建带的源文件（entry 的记忆，或失败那局的源）
    val lastBuildAt: Long = 0,            // 最近构建时间（卡片上的时间行）
) {
    /** 卡片的稳定标识：一个 titleId 一张卡 */
    val key: String get() = titleId
}

/** 五态推导：纯规则（不碰 Android，JVM 上跑测试） */
object LibraryBoard {

    /** 游戏 app 包名 → titleId（S2Arm BootContract.packageTitle 同款口径：org.s2arm.game.t<titleId>(.w2)?） */
    private val GAME_PACKAGE = Regex("^org\\.s2arm\\.game\\.t([0-9a-fA-F]{16})(\\.w2)?$")

    fun titleIdOfPackage(packageName: String): String? =
        GAME_PACKAGE.matchEntire(packageName)?.groupValues?.get(1)?.uppercase()

    /**
     * 联合推导：上游库卡（工作区 / 源文件记忆）× 设备扫描（Games 目录三件套）× PackageManager
     * 包列表 × 构建会话。一个 titleId 一张卡。
     *
     * 状态优先级：构建中（活的）> 可玩（就位 + 已装）> 已安装 > 已就位 > 失败（最近一局 FAILED）>
     * 未构建。最近一局是 DONE 而设备上什么都没有的（装完又卸、就位又删）不留卡——库页不说假话；
     * 取消 / 打断留「未构建」卡（玩家刚动过它，源文件记忆还在，重试一键可达）。
     */
    fun derive(
        entries: List<GameEntry>,
        placed: Map<String, PlacedGame>,
        installed: List<InstalledGame>,
        builds: List<BuildFact>,
    ): List<LibraryCard> {
        val titleIds = LinkedHashSet<String>()
        entries.forEach { titleIds += it.titleId }
        titleIds += placed.keys
        installed.forEach { titleIds += it.titleId }
        builds.forEach { titleIds += it.titleId }

        val installedByTitle = installed.groupBy { it.titleId }
        val cards = ArrayList<LibraryCard>()
        for (tid in titleIds) {
            val entry = entries.firstOrNull { it.titleId == tid }
            val p = placed[tid]
            val inst = installedByTitle[tid]?.maxByOrNull { it.lastUpdateTime }
            val tidBuilds = builds.filter { it.titleId == tid }
            val running = tidBuilds.firstOrNull { it.phase == PortPhase.RUNNING }
            val latest = tidBuilds.maxByOrNull { it.startedAt }
            val state = when {
                running != null -> CardState.BUILDING
                p != null && inst != null -> CardState.PLAYABLE
                inst != null -> CardState.INSTALLED
                p != null -> CardState.PLACED
                latest?.phase == PortPhase.FAILED -> CardState.FAILED
                else -> CardState.NOT_BUILT
            }
            // 没卡的情形：设备上什么都没有，最近一局也不是失败 / 取消（DONE 的成功局去了装机 / 就位，
            // 或已经不在——构建历史是构建页的事，库页不留空壳卡）
            if (state == CardState.NOT_BUILT && entry == null &&
                (latest == null || latest.phase == PortPhase.DONE)) continue
            val name = inst?.label?.takeIf { it.isNotBlank() }
                ?: p?.name?.takeIf { it.isNotBlank() }
                ?: entry?.label
                ?: tid
            cards += LibraryCard(
                titleId = tid,
                name = name,
                state = state,
                placed = p,
                installed = inst,
                build = running ?: latest?.takeIf { state == CardState.FAILED },
                entry = entry,
                sourcePath = entry?.sourcePath ?: latest?.game,
                lastBuildAt = maxOf(latest?.startedAt ?: 0, p?.placedAt ?: 0),
            )
        }
        return cards.sortedBy { it.name.lowercase() }
    }
}
