package com.nx.android.feature.library

import com.nx.android.domain.GameEntry
import com.nx.android.domain.GameIdentity
import com.nx.android.domain.GameStatus
import com.nx.android.domain.Ported
import java.io.File

/**
 * 预览用的假数据：四个游戏，三种状态。
 *
 * 这里没有 @Preview —— 预览在各自的组件文件里（IDE 的惯例：预览就写在它预览的那个组件旁边），
 * 这个文件只放它们共用的数据。
 */

/**
 * 假的宿主文件：包里没有它，那个包就「不能跑」。
 *
 * 所以它得是真的存在的文件（空的也算）——这是预览里唯一一处碰磁盘的地方。
 */
internal val previewHost: File by lazy {
    File.createTempFile("nx2a-preview", ".so").apply {
        writeBytes(ByteArray(0))
        deleteOnExit()
    }
}

/** 一个假的游戏：包、封面、档案状态都由这里给 */
internal fun previewEntry(
    titleId: String,
    name: String,
    withPack: Boolean = true,
    display: String = "",
    profileStatus: String = "playable",
): GameEntry = GameEntry(
    titleId = titleId,
    pack = if (withPack) Ported(
        pack = File("/data/ports/$name-data"),
        host = previewHost,
        icon = null,
        titleId = titleId,
        name = name,
        status = profileStatus,
        display = display,
    ) else null,
    work = null,
    sourcePath = "/sdcard/Download/$name.nsp",
)

/** 预览里的一个游戏：它的卡片与它的状态 */
internal data class PreviewGame(val entry: GameEntry, val status: GameStatus)

/** 预览里的四个游戏：能玩的、构建中的、没构建的、运行库待建的（待建的那个也是「运行」） */
internal val previewGames = listOf(
    PreviewGame(previewEntry("0100000000010000", "Hades II", display = "1.0.0"), GameStatus.DONE),
    PreviewGame(previewEntry("0100000000020000", "Super Mario Odyssey"), GameStatus.PORTING),
    PreviewGame(previewEntry("0100000000030000", "Metroid Dread", withPack = false), GameStatus.NOT_PORTED),
    PreviewGame(previewEntry("0100000000040000", "Dragon Ball Xenoverse 2"), GameStatus.DONE),
)

/** 预览里的卡片墙（library-emulator-ui）：可玩 / 构建中 / 已就位 / 已安装 / 未构建 / 失败各一张 */
internal val previewCards = listOf(
    com.nx.android.domain.LibraryCard(
        titleId = "0100000000010000", name = "Hades II",
        state = com.nx.android.domain.CardState.PLAYABLE,
        placed = com.nx.android.domain.PlacedGame(
            "0100000000010000", "/storage/emulated/0/S2Arm/Games/0100000000010000", "Hades II",
            "/data/releases/u/game.apk", "/data/releases/u", placedAt = 1735689600000L),
        installed = com.nx.android.domain.InstalledGame(
            "0100000000010000", "org.s2arm.game.t0100000000010000", "Hades II",
            lastUpdateTime = 1735689600000L),
        entry = previewGames[0].entry,
        lastBuildAt = 1735689600000L,
    ),
    com.nx.android.domain.LibraryCard(
        titleId = "0100000000020000", name = "Super Mario Odyssey",
        state = com.nx.android.domain.CardState.BUILDING,
        build = com.nx.android.domain.BuildFact(
            "0100000000020000", "/sdcard/Download/Super Mario Odyssey.nsp", "preview-build",
            com.nx.android.domain.porting.PortPhase.RUNNING, 1735690000000L),
        entry = previewGames[1].entry,
        lastBuildAt = 1735690000000L,
    ),
    com.nx.android.domain.LibraryCard(
        titleId = "0100000000030000", name = "Metroid Dread",
        state = com.nx.android.domain.CardState.PLACED,
        placed = com.nx.android.domain.PlacedGame(
            "0100000000030000", "/storage/emulated/0/S2Arm/Games/0100000000030000", "Metroid Dread",
            "/data/releases/v/game.apk", "/data/releases/v", placedAt = 1735680000000L),
        entry = previewGames[2].entry,
        lastBuildAt = 1735680000000L,
    ),
    com.nx.android.domain.LibraryCard(
        titleId = "0100000000040000", name = "Dragon Ball Xenoverse 2",
        state = com.nx.android.domain.CardState.INSTALLED,
        installed = com.nx.android.domain.InstalledGame(
            "0100000000040000", "org.s2arm.game.t0100000000040000", "Dragon Ball Xenoverse 2",
            lastUpdateTime = 1735670000000L),
        lastBuildAt = 1735670000000L,
    ),
    com.nx.android.domain.LibraryCard(
        titleId = "0100000000050000", name = "Celeste",
        state = com.nx.android.domain.CardState.NOT_BUILT,
        sourcePath = "/sdcard/Download/Celeste.nsp",
    ),
    com.nx.android.domain.LibraryCard(
        titleId = "0100000000060000", name = "Hollow Knight",
        state = com.nx.android.domain.CardState.FAILED,
        build = com.nx.android.domain.BuildFact(
            "0100000000060000", "/sdcard/Download/Hollow Knight.nsp", "preview-failed",
            com.nx.android.domain.porting.PortPhase.FAILED, 1735660000000L,
            reason = "移植被信号 9 杀死（多半是系统把内存收走了：清出内存再发起一次）"),
        sourcePath = "/sdcard/Download/Hollow Knight.nsp",
        lastBuildAt = 1735660000000L,
    ),
)

/** 预览里的动作：点了什么都不做 */
internal fun previewActions() = LibraryActions(
    onSelect = {},
    onAction = {},
    onCancelBuild = {},
    onDetails = {},
    onViewLog = {},
    onEmptyBuild = {},
)
