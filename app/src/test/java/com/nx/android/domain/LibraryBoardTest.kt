package com.nx.android.domain

import com.nx.android.domain.porting.PortPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 卡片墙的态推导（swap-delivery-to-two-piece）：设备事实联合推导——交付目录扫描（已构建）×
 * 导入文件夹核对（已交付）× 构建会话。纯规则，JVM 上跑。「已安装」态删除（inplace-install
 * spec），包名派生规则随之删除（game-launch spec REMOVED）。
 */
class LibraryBoardTest {

    private val tid = "0100A3D008C5C000"

    private fun placed(
        titleId: String = tid, name: String = "Pokemon Scarlet", placedAt: Long = 100L,
        inImport: Boolean = true,
    ): PlacedGame {
        val path = if (inImport) "/storage/emulated/0/Android/media/org.s2arm.android/放这里导入"
        else "/data/data/com.s2arm.builder/files/build/out/delivery"
        return PlacedGame(titleId, path, name,
            "$path/$name.s2arm", "$path/$name.img", path, placedAt = placedAt)
    }

    private fun build(titleId: String = tid, phase: PortPhase, at: Long = 300L, reason: String = "") =
        BuildFact(titleId, "/storage/games/Pokemon Scarlet [$titleId].xci", "session-1", phase, at, reason)

    private fun entry(titleId: String = tid, source: String? = null) =
        GameEntry(titleId, null, null, source)

    @Test
    fun `a built pair in the delivery folder is the built state`() {
        val cards = LibraryBoard.derive(emptyList(), mapOf(tid to placed(inImport = false)), emptyMap(), emptyList())
        assertEquals(1, cards.size)
        assertEquals(CardState.BUILT, cards[0].state)
        assertEquals(tid, cards[0].placed?.titleId)
    }

    @Test
    fun `a delivered pair in the import folder is the delivered state`() {
        val cards = LibraryBoard.derive(emptyList(), emptyMap(), mapOf(tid to placed()), emptyList())
        assertEquals(CardState.DELIVERED, cards[0].state)
    }

    @Test
    fun `delivered wins over built`() {
        val cards = LibraryBoard.derive(
            emptyList(), mapOf(tid to placed(inImport = false)), mapOf(tid to placed()), emptyList())
        assertEquals(CardState.DELIVERED, cards[0].state)
    }

    @Test
    fun `a running build paints the card building even when the game is delivered`() {
        val cards = LibraryBoard.derive(
            emptyList(), emptyMap(), mapOf(tid to placed()),
            listOf(build(phase = PortPhase.RUNNING)))
        assertEquals(CardState.BUILDING, cards[0].state)
        assertEquals(PortPhase.RUNNING, cards[0].build?.phase)
    }

    @Test
    fun `the latest failed build makes the card failed with the reason attached`() {
        val cards = LibraryBoard.derive(
            emptyList(), emptyMap(), emptyMap(),
            listOf(build(phase = PortPhase.FAILED, reason = "移植被信号 9 杀死")))
        assertEquals(CardState.FAILED, cards[0].state)
        assertEquals("移植被信号 9 杀死", cards[0].build?.reason)
        assertEquals("/storage/games/Pokemon Scarlet [$tid].xci", cards[0].sourcePath)
    }

    @Test
    fun `a failed rebuild does not mask a delivered game`() {
        val cards = LibraryBoard.derive(
            emptyList(), emptyMap(), mapOf(tid to placed()),
            listOf(build(phase = PortPhase.FAILED)))
        assertEquals(CardState.DELIVERED, cards[0].state)
    }

    @Test
    fun `a cancelled build leaves a not-built card with the source remembered`() {
        val cards = LibraryBoard.derive(
            emptyList(), emptyMap(), emptyMap(),
            listOf(build(phase = PortPhase.CANCELLED)))
        assertEquals(CardState.NOT_BUILT, cards[0].state)
        assertEquals("/storage/games/Pokemon Scarlet [$tid].xci", cards[0].sourcePath)
    }

    @Test
    fun `a done build with nothing on the device leaves no card`() {
        val cards = LibraryBoard.derive(
            emptyList(), emptyMap(), emptyMap(),
            listOf(build(phase = PortPhase.DONE)))
        assertTrue(cards.isEmpty())
    }

    @Test
    fun `a done build with a library entry keeps the card not-built`() {
        val cards = LibraryBoard.derive(
            listOf(entry(source = "/storage/games/x.xci")), emptyMap(), emptyMap(),
            listOf(build(phase = PortPhase.DONE)))
        assertEquals(CardState.NOT_BUILT, cards[0].state)
    }

    @Test
    fun `the name comes from the delivery fact first, then the entry, then the id`() {
        assertEquals("Pokemon Scarlet",
            LibraryBoard.derive(emptyList(), emptyMap(), mapOf(tid to placed()), emptyList())[0].name)
        assertEquals("Pokemon Scarlet",
            LibraryBoard.derive(
                listOf(GameEntry(tid, null, null, "/x/Pokemon Scarlet [0100A3D008C5C000].xci")),
                emptyMap(), mapOf(tid to placed(name = "")), emptyList())[0].name)
        assertEquals(tid,
            LibraryBoard.derive(emptyList(), emptyMap(), mapOf(tid to placed(name = "")), emptyList())[0].name)
    }

    @Test
    fun `the last build time is the newer of the session and the delivery`() {
        val cards = LibraryBoard.derive(
            emptyList(), emptyMap(), mapOf(tid to placed(placedAt = 500L)),
            listOf(build(phase = PortPhase.FAILED, at = 300L)))
        assertEquals(500L, cards[0].lastBuildAt)
    }

    @Test
    fun `cards are sorted by name`() {
        val cards = LibraryBoard.derive(
            emptyList(), emptyMap(),
            mapOf("0100000000000002" to placed("0100000000000002", name = "Zelda"),
                  "0100000000000001" to placed("0100000000000001", name = "Mario")),
            emptyList())
        assertEquals(listOf("Mario", "Zelda"), cards.map { it.name })
    }
}
