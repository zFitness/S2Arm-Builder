package com.nx.android.domain

import com.nx.android.domain.porting.PortPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 卡片墙的五态推导（library-emulator-ui）：设备事实联合推导——Games 目录扫描 × PackageManager
 * 包列表 × 构建会话。纯规则，JVM 上跑。
 */
class LibraryBoardTest {

    private val tid = "0100A3D008C5C000"

    private fun placed(titleId: String = tid, name: String = "Pokemon Scarlet", placedAt: Long = 100L) =
        PlacedGame(titleId, "/storage/emulated/0/S2Arm/Games/$titleId", name,
            "/data/releases/u/game.apk", "/data/releases/u", placedAt = placedAt)

    private fun installed(titleId: String = tid, label: String = "宝可梦 朱 S2Arm",
                          pkg: String = "org.s2arm.game.t${titleId.lowercase()}", at: Long = 200L) =
        InstalledGame(titleId, pkg, label, lastUpdateTime = at)

    private fun build(titleId: String = tid, phase: PortPhase, at: Long = 300L, reason: String = "") =
        BuildFact(titleId, "/storage/games/Pokemon Scarlet [$titleId].xci", "session-1", phase, at, reason)

    private fun entry(titleId: String = tid, source: String? = null) =
        GameEntry(titleId, null, null, source)

    @Test
    fun `placed and installed together make the card playable`() {
        val cards = LibraryBoard.derive(emptyList(), mapOf(tid to placed()), listOf(installed()), emptyList())
        assertEquals(1, cards.size)
        assertEquals(CardState.PLAYABLE, cards[0].state)
        assertEquals(tid, cards[0].placed?.titleId)
        assertEquals("org.s2arm.game.t0100a3d008c5c000", cards[0].installed?.packageName)
    }

    @Test
    fun `installed without placed is installed, and the card plays by package name`() {
        val cards = LibraryBoard.derive(emptyList(), emptyMap(), listOf(installed()), emptyList())
        assertEquals(CardState.INSTALLED, cards[0].state)
        assertNull(cards[0].placed)
        assertEquals("org.s2arm.game.t0100a3d008c5c000", cards[0].installed?.packageName)
    }

    @Test
    fun `placed without installed is placed`() {
        val cards = LibraryBoard.derive(emptyList(), mapOf(tid to placed()), emptyList(), emptyList())
        assertEquals(CardState.PLACED, cards[0].state)
    }

    @Test
    fun `a running build paints the card building even when the game is playable`() {
        val cards = LibraryBoard.derive(
            emptyList(), mapOf(tid to placed()), listOf(installed()),
            listOf(build(phase = PortPhase.RUNNING)))
        assertEquals(CardState.BUILDING, cards[0].state)
        assertEquals(PortPhase.RUNNING, cards[0].build?.phase)
    }

    @Test
    fun `the latest failed build makes the card failed with the reason attached`() {
        val cards = LibraryBoard.derive(
            emptyList(), emptyMap(), emptyList(),
            listOf(build(phase = PortPhase.FAILED, reason = "移植被信号 9 杀死")))
        assertEquals(CardState.FAILED, cards[0].state)
        assertEquals("移植被信号 9 杀死", cards[0].build?.reason)
        assertEquals("/storage/games/Pokemon Scarlet [$tid].xci", cards[0].sourcePath)
    }

    @Test
    fun `a failed rebuild does not mask a playable game`() {
        val cards = LibraryBoard.derive(
            emptyList(), mapOf(tid to placed()), listOf(installed()),
            listOf(build(phase = PortPhase.FAILED)))
        assertEquals(CardState.PLAYABLE, cards[0].state)
    }

    @Test
    fun `a cancelled build leaves a not-built card with the source remembered`() {
        val cards = LibraryBoard.derive(
            emptyList(), emptyMap(), emptyList(),
            listOf(build(phase = PortPhase.CANCELLED)))
        assertEquals(CardState.NOT_BUILT, cards[0].state)
        assertEquals("/storage/games/Pokemon Scarlet [$tid].xci", cards[0].sourcePath)
    }

    @Test
    fun `a done build with nothing on the device leaves no card`() {
        val cards = LibraryBoard.derive(
            emptyList(), emptyMap(), emptyList(),
            listOf(build(phase = PortPhase.DONE)))
        assertTrue(cards.isEmpty())
    }

    @Test
    fun `a done build with a library entry keeps the card not-built`() {
        val cards = LibraryBoard.derive(
            listOf(entry(source = "/storage/games/x.xci")), emptyMap(), emptyList(),
            listOf(build(phase = PortPhase.DONE)))
        assertEquals(CardState.NOT_BUILT, cards[0].state)
    }

    @Test
    fun `the name comes from the installed label first, then the ledger, then the entry`() {
        // 已装包的 label 是设备上的真值（玩家在执行器上看到的就是它）
        assertEquals("宝可梦 朱 S2Arm",
            LibraryBoard.derive(emptyList(), mapOf(tid to placed()), listOf(installed()), emptyList())[0].name)
        // 没装：台账记的名字
        assertEquals("Pokemon Scarlet",
            LibraryBoard.derive(emptyList(), mapOf(tid to placed()), emptyList(), emptyList())[0].name)
        // 台账也没名字（目录是手工摆进来的）：上游卡的名字（源文件名去掉 [titleId] 标记）
        assertEquals("Pokemon Scarlet",
            LibraryBoard.derive(listOf(GameEntry(tid, null, null, "/x/Pokemon Scarlet [0100A3D008C5C000].xci")),
                mapOf(tid to placed(name = "")), emptyList(), emptyList())[0].name)
        // 都没有：titleId 自己
        assertEquals(tid,
            LibraryBoard.derive(emptyList(), mapOf(tid to placed(name = "")), emptyList(), emptyList())[0].name)
    }

    @Test
    fun `the last build time is the newer of the session and the placement`() {
        val cards = LibraryBoard.derive(
            emptyList(), mapOf(tid to placed(placedAt = 500L)), emptyList(),
            listOf(build(phase = PortPhase.FAILED, at = 300L)))
        assertEquals(500L, cards[0].lastBuildAt)
    }

    @Test
    fun `cards are sorted by name`() {
        val cards = LibraryBoard.derive(
            emptyList(),
            mapOf("0100000000000002" to placed("0100000000000002", name = "Zelda"),
                  "0100000000000001" to placed("0100000000000001", name = "Mario")),
            emptyList(), emptyList())
        assertEquals(listOf("Mario", "Zelda"), cards.map { it.name })
    }

    @Test
    fun `the package name gives the title id, w2 variant included`() {
        assertEquals("0100A3D008C5C000", LibraryBoard.titleIdOfPackage("org.s2arm.game.t0100a3d008c5c000"))
        assertEquals("0100A3D008C5C000", LibraryBoard.titleIdOfPackage("org.s2arm.game.t0100a3d008c5c000.w2"))
        assertNull(LibraryBoard.titleIdOfPackage("org.s2arm.game.t0100a3d008c5c00"))   // 15 位：不是程序号
        assertNull(LibraryBoard.titleIdOfPackage("com.s2a.builder"))
        assertNull(LibraryBoard.titleIdOfPackage("org.s2arm.android"))
    }
}
