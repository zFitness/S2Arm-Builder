package com.nx.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 图标缓存（on-device-builder-source-scan 定案 3）：显示现值 files/nx2a/icons/<tid>.jpg +
 * 版本凭据 <tid>_<版本>.jpg（键 = titleId + 版本，版本变了才重取）；交付/就位目录的 icon.jpg
 * 自愈补份（复制，不动玩家文件）。
 */
class GameIconStoreTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun store() = GameIconStore(tmp.newFolder())

    @Test
    fun `store writes both the current file and the versioned receipt`() {
        val s = store()
        s.store("0100B9C012706000", "1.2.0", byteArrayOf(1, 2, 3))
        assertTrue(s.has("0100B9C012706000", "1.2.0"))
        assertTrue(s.current("0100B9C012706000")!!.isFile)
        assertEquals(3, s.current("0100B9C012706000")!!.length())
    }

    /** 版本变了（构建了新更新）→ 旧凭据不认，要重取 */
    @Test
    fun `a new version is a cache miss`() {
        val s = store()
        s.store("0100B9C012706000", "1.2.0", byteArrayOf(1))
        assertFalse(s.has("0100B9C012706000", "1.3.0"))
    }

    /** 大小写不敏感的 titleId 命中同一份（卡的身份比较本就 ignoreCase） */
    @Test
    fun `title id lookup is case insensitive`() {
        val s = store()
        s.store("0100B9C012706000", "1.2.0", byteArrayOf(1))
        assertTrue(s.has("0100b9c012706000", "1.2.0"))
        assertEquals(1, s.current("0100B9C012706000")!!.length())
    }

    /** 交付/就位目录自愈：icon.jpg 在、缓存没有 → 复制进来；已有缓存不动 */
    @Test
    fun `ensureFrom copies a placed icon once`() {
        val s = store()
        val placed = File(tmp.newFolder(), "icon.jpg").apply { writeBytes(byteArrayOf(9)) }
        assertTrue(s.ensureFrom("0100000000010000", placed))
        assertEquals(1, s.current("0100000000010000")!!.length())
        // 已有缓存：不再覆盖（扫描取到的更准的那份不被就位目录的旧图冲掉）
        s.store("0100000000010000", "2.0.0", byteArrayOf(7, 7))
        assertFalse(s.ensureFrom("0100000000010000", placed))
        assertEquals(2, s.current("0100000000010000")!!.length())
    }

    @Test
    fun `ensureFrom without a source file is a no-op`() {
        val s = store()
        assertFalse(s.ensureFrom("0100000000010000", File(tmp.root, "nope.jpg")))
        assertTrue(s.current("0100000000010000") == null)
    }
}
