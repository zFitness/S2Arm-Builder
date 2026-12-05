package com.nx.android.domain

import com.nx.android.domain.porting.PortPhase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 管线徽章（portrait-three-page-shell 迭代轮）：构建记录带载荷 stamp；记录的 stamp 与当前
 * 载荷不同 = 载荷升级过，「管线已更新，可重新构建」+ 单款「更新」（再次构建 + 自动交付）。
 * 空 stamp（无记录 / 构建中 / 旧记录没存过）不算旧——没有可比对的历史就不虚报。
 */
class PipelineStampTest {

    private val tid = "0100A3D008C5C000"

    private fun card(stamp: String) = LibraryCard(
        titleId = tid, name = "Pokemon Scarlet",
        state = CardState.DELIVERED, stamp = stamp,
    )

    private fun fact(stamp: String) = BuildFact(
        tid, "/storage/games/Pokemon Scarlet.xci", "session-1",
        PortPhase.DONE, 300L, stamp = stamp,
    )

    @Test
    fun `a different stamp is stale`() {
        assertTrue(card("aaaa").pipelineStale(currentStamp = "bbbb"))
    }

    @Test
    fun `the same stamp is not stale`() {
        assertFalse(card("aaaa").pipelineStale(currentStamp = "aaaa"))
    }

    @Test
    fun `an empty record stamp is never stale`() {
        // 旧记录没存过 stamp（升级上来）或构建中没有历史：没有可比对的历史就不虚报
        assertFalse(card("").pipelineStale(currentStamp = "bbbb"))
        assertFalse(card("aaaa").pipelineStale(currentStamp = ""))
        assertFalse(card("").pipelineStale(currentStamp = ""))
    }

    @Test
    fun `the comparison ignores case`() {
        assertFalse(card("AAAA").pipelineStale(currentStamp = "aaaa"))
    }

    @Test
    fun `derive carries the latest build's stamp onto the card`() {
        val older = fact("old-1").copy(startedAt = 100L)
        val newer = fact("new-2").copy(startedAt = 900L)
        // 纯 DONE 事实、设备上什么都没有的卡会被 derive 丢掉（不留空壳卡，照旧）；
        // 这里挂一份已交付事实让卡成立，断言 stamp 取自最近一局
        val cards = LibraryBoard.derive(
            entries = emptyList(),
            built = emptyMap(),
            delivered = mapOf(tid to PlacedGame(tid, "/storage/emulated/0/Android/media/org.s2arm.android/放这里导入",
                "Pokemon Scarlet",
                "/storage/emulated/0/Android/media/org.s2arm.android/放这里导入/Pokemon Scarlet.s2arm",
                "/storage/emulated/0/Android/media/org.s2arm.android/放这里导入/Pokemon Scarlet.img",
                "/data/data/com.s2arm.builder/files/build/out/delivery", placedAt = 100L)),
            builds = listOf(older, newer),
        )
        assertEquals(1, cards.size)
        assertEquals("new-2", cards[0].stamp)
        assertTrue(cards[0].pipelineStale("other"))
        assertFalse(cards[0].pipelineStale("new-2"))
    }
}
