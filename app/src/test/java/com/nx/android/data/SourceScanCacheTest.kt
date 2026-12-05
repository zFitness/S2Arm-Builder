package com.nx.android.data

import com.nx.android.domain.SourceScanLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 识别缓存（on-device-builder-source-scan 扫描性能轮）：(path, size, mtime) → 包清单。
 * 未变文件命中（二次扫描秒出的依据）；size / mtime 变了失配重扫；缓存文件损坏不炸、当空。
 */
class SourceScanCacheTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun pkg(baseId: String = "0100B9C012706000") = SourceScanLogic.InspectPackage(
        type = "base", baseId = baseId, name = "JRC", display = "1.2.0", version = 0, guestIsa = "aarch64")

    @Test
    fun `an unchanged file hits the cache`() {
        val cache = SourceScanCache(tmp.newFolder())
        val f = File(tmp.root, "game.nsp").apply { writeText("x") }
        assertNull(cache.get(f.absolutePath, 1, 100))
        cache.put(f.absolutePath, 1, 100, listOf(pkg()))
        assertEquals(listOf(pkg()), cache.get(f.absolutePath, 1, 100))
    }

    /** size 或 mtime 变了 = 文件变了（比如目录里补了更新包后的重转）→ 失配重扫 */
    @Test
    fun `a changed file misses the cache`() {
        val cache = SourceScanCache(tmp.newFolder())
        val f = File(tmp.root, "game.nsp").apply { writeText("x") }
        cache.put(f.absolutePath, 1, 100, listOf(pkg()))
        assertNull(cache.get(f.absolutePath, 2, 100))
        assertNull(cache.get(f.absolutePath, 1, 101))
    }

    /** 缓存落盘：同一个缓存文件再开一份（进程重启 / 构建期与扫描期各一份实例）读得到 */
    @Test
    fun `entries survive a reload from disk`() {
        val dir = tmp.newFolder()
        val cacheFile = File(dir, "scan-cache.json")
        val f = File(dir, "game.nsp").apply { writeText("x") }
        SourceScanCache(cacheFile).put(f.absolutePath, 7, 8, listOf(pkg()))
        val again = SourceScanCache(cacheFile).get(f.absolutePath, 7, 8)
        assertNotNull(again)
        assertEquals("JRC", again!![0].name)
    }

    @Test
    fun `a corrupt cache file reads as empty`() {
        val dir = tmp.newFolder()
        File(dir, "scan-cache.json").writeText("not json at all")
        assertNull(SourceScanCache(File(dir, "scan-cache.json")).get("/any", 1, 1))
    }
}
