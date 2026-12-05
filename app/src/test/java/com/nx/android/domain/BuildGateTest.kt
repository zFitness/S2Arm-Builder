package com.nx.android.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 一键构建的门（on-device-builder-source-scan 定案 2）：前提与目标卡 canStart 同一口径——
 * 源可读 / 环境就绪 / 存储授权 / 该源需要 keys 且已导入 / 没有别的构建在跑。
 */
class BuildGateTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun file(name: String = "Game [0100000000010000].nsp"): File =
        File(tmp.root, name).apply { writeText("x") }

    @Test
    fun `all preconditions met builds directly`() {
        assertTrue(BuildGate.canStart(file(), envReady = true, storageOk = true,
            keysPresent = true, portRunning = false))
    }

    @Test
    fun `a source that needs keys is blocked without keys`() {
        assertFalse(BuildGate.canStart(file(), envReady = true, storageOk = true,
            keysPresent = false, portRunning = false))
    }

    /** Switch 2 源（NUP / 导出目录）免 keys */
    @Test
    fun `a switch2 source does not need keys`() {
        val nup = File(tmp.root, "game.nup").apply { writeText("x") }
        assertTrue(BuildGate.canStart(nup, envReady = true, storageOk = true,
            keysPresent = false, portRunning = false))
    }

    @Test
    fun `each other precondition blocks on its own`() {
        val f = file()
        assertFalse(BuildGate.canStart(f, envReady = false, storageOk = true, keysPresent = true, portRunning = false))
        assertFalse(BuildGate.canStart(f, envReady = true, storageOk = false, keysPresent = true, portRunning = false))
        assertFalse(BuildGate.canStart(f, envReady = true, storageOk = true, keysPresent = true, portRunning = true))
    }

    @Test
    fun `a missing or unreadable source is blocked`() {
        val gone = File(tmp.root, "gone.nsp")
        assertFalse(BuildGate.canStart(gone, envReady = true, storageOk = true, keysPresent = true, portRunning = false))
    }
}
