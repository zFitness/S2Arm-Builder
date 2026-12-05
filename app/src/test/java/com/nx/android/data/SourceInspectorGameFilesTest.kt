package com.nx.android.data

import com.nx.android.domain.SourceScanLogic
import com.nx.android.domain.environment.GuestProcessLauncher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * gameFiles 缓存命中口径（ANR 修复的验收之一）：扫描期已配好缓存的文件，构建期清点**不起任何
 * 进程**——guest 启动器一旦被碰就抛错，测试能过 = 全程缓存命中。
 */
class SourceInspectorGameFilesTest {

    @get:Rule
    val tmp = TemporaryFolder()

    /** 缓存命中口径的守卫：guest 一被调用就抛（说明起了进程 = 缓存没命中） */
    private class NoSpawnLauncher : GuestProcessLauncher {
        override fun guestEnv() = mutableMapOf<String, String>()
        override fun guest(args: List<String>, extra: Map<String, String>): Process =
            throw IllegalStateException("缓存命中不该起进程：" + args.joinToString(" "))
    }

    private fun pkg(baseId: String) = SourceScanLogic.InspectPackage(
        type = "base", baseId = baseId, name = "Game", display = "1.0", version = 0, guestIsa = "aarch64")

    @Test
    fun `gameFiles resolves from cache without spawning any process`() {
        val dir = tmp.newFolder("ns")
        val base = File(dir, "0100B9C012706000_base.nsp").apply { writeText("x") }
        val upd = File(dir, "0100B9C012706800_upd.nsp").apply { writeText("x") }
        File(dir, "notes.txt").writeText("x")   // 非候选：不进清点

        val cacheFile = tmp.newFile("scan-cache.json")
        val cache = SourceScanCache(cacheFile)
        cache.put(base.absolutePath, base.length(), base.lastModified(), listOf(pkg("0100B9C012706000")))
        cache.put(upd.absolutePath, upd.length(), upd.lastModified(), listOf(pkg("0100B9C012706000")))

        val inspector = SourceInspector(NoSpawnLauncher(), File("/nonexistent/nx_unpack"), cache)
        val files = inspector.gameFiles(dir, "0100B9C012706000", File(tmp.root, "keys"))
        assertEquals(listOf(base.absolutePath, upd.absolutePath), files.map { it.absolutePath })
    }

    /** 缓存失配（文件变了）→ 起进程重识别；识别进程不可用（launcher 抛）→ 按读不出跳过 = 空清单 */
    @Test
    fun `a cache miss falls back to inspect and a failing launcher yields no files`() {
        val dir = tmp.newFolder("ns2")
        val f = File(dir, "game.nsp").apply { writeText("x") }
        val cache = SourceScanCache(tmp.newFile("c.json"))
        val inspector = SourceInspector(NoSpawnLauncher(), File("/nonexistent/nx_unpack"), cache)
        assertTrue(inspector.gameFiles(dir, "0100000000010000", File(tmp.root, "keys")).isEmpty())
    }
}
