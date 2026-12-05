package com.nx.android.appstate.porting

import com.nx.android.appstate.PortState
import com.nx.android.domain.porting.PortPhase
import org.junit.Assert.assertEquals
import org.junit.Test

/** 构建页历史行（定案修正：构建页 = 只有构建历史）：一条 = 一次记录，最新在上；名字走识别口径 */
class BuildHistoryLogicTest {

    private fun rec(id: String, game: String, startedAt: Long, seconds: Long = 60) =
        PortState.Record(game, PortPhase.DONE, "", startedAt, seconds, id)

    @Test
    fun `rows are newest first`() {
        val rows = BuildHistoryLogic.rows(listOf(
            rec("a", "/ns/Old.nsp", 1000),
            rec("b", "/ns/New.nsp", 2000),
            rec("c", "/ns/Mid.nsp", 1500),
        )) { "n-${it.id}" }
        assertEquals(listOf("b", "c", "a"), rows.map { it.id })
        assertEquals(listOf(2000L, 1500L, 1000L), rows.map { it.startedAt })
    }

    /** 名字走识别口径（调用方给的款名），不落原始文件名 */
    @Test
    fun `the name comes from the recognizer not the file name`() {
        val rows = BuildHistoryLogic.rows(listOf(rec("a", "/ns/JRC [0100B9C012706000][US][v0].nsp", 1))) {
            "Jump Rope Challenge"
        }
        assertEquals("Jump Rope Challenge", rows[0].name)
    }

    @Test
    fun `empty history renders no rows`() {
        assertEquals(0, BuildHistoryLogic.rows(emptyList()) { "x" }.size)
    }
}
