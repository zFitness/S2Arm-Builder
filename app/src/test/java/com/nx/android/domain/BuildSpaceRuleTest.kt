package com.nx.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 构建前的空间预检规则（portrait-three-page-shell S1）：预留 = 2×镜像估算 + 1 GB，提示不拦 */
class BuildSpaceRuleTest {

    private val gb = 1024L * 1024 * 1024

    @Test
    fun `the reservation is twice the estimate plus a gigabyte`() {
        // maliao1 实测口径：xci 1.3 GB → 建议 ≈3.6 GB
        assertEquals(2 * gb + BuildSpaceRule.HEADROOM_BYTES, BuildSpaceRule.neededBytes(gb))
        assertEquals(BuildSpaceRule.HEADROOM_BYTES, BuildSpaceRule.neededBytes(0))
    }

    @Test
    fun `a negative estimate is clamped, not doubled`() {
        assertEquals(BuildSpaceRule.HEADROOM_BYTES, BuildSpaceRule.neededBytes(-5))
    }

    @Test
    fun `free below the reservation is tight`() {
        assertTrue(BuildSpaceRule.isTight(freeBytes = 3 * gb, estimateBytes = 2 * gb))     // 3G < 5G
        assertFalse(BuildSpaceRule.isTight(freeBytes = 6 * gb, estimateBytes = 2 * gb))    // 6G >= 5G
        // 空间读不到（Long.MAX_VALUE 兜底）永远不算紧
        assertFalse(BuildSpaceRule.isTight(freeBytes = Long.MAX_VALUE, estimateBytes = 100 * gb))
    }
}
