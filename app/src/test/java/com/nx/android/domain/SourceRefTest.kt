package com.nx.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 源记忆（on-device-builder-source-scan）：旧格式（纯字符串单文件路径）读入迁移为新格式
 * （path + dir = 父目录）；新格式 roundtrip；完成回执的合并口径（只更新 path 与缺省款名）。
 */
class SourceRefTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `a legacy plain path migrates to a ref whose dir is the parent`() {
        val ref = SourceRef.parse("/storage/emulated/0/games/ns/Game [0100B9C012706000].nsp")!!
        assertEquals("/storage/emulated/0/games/ns/Game [0100B9C012706000].nsp", ref.path)
        assertEquals("/storage/emulated/0/games/ns", ref.dir)
        assertEquals("", ref.name)
        assertEquals("", ref.ver)
    }

    @Test
    fun `the new json format roundtrips`() {
        val ref = SourceRef(path = "/sdcard/ns/JRC/base.nsp", dir = "/sdcard/ns/JRC",
            name = "Jump Rope Challenge", ver = "1.2.0")
        val parsed = SourceRef.parse(ref.toJson().toString())!!
        assertEquals(ref, parsed)
    }

    @Test
    fun `an empty or unreadable value parses to null`() {
        assertNull(SourceRef.parse(""))
        assertNull(SourceRef.parse("{}"))   // 没有 path 的对象
        assertNull(SourceRef.parse("{broken json"))   // 以 { 开头但解析不出
    }

    /** dirOrParent：登记的目录还在就用它；目录没了回退基文件父目录（存量迁移同一口径） */
    @Test
    fun `dirOrParent prefers the registered dir and falls back to the file's parent`() {
        val dir = tmp.newFolder("ns")
        val file = File(dir, "Game.nsp").apply { writeText("x") }
        assertEquals(dir.absolutePath, SourceRef(path = file.absolutePath, dir = dir.absolutePath).dirOrParent())
        // 登记的目录不在了 → 回退父目录
        assertEquals(dir.absolutePath, SourceRef(path = file.absolutePath, dir = "/nonexistent/dir").dirOrParent())
        // 没登记过 dir → 也是父目录
        assertEquals(dir.absolutePath, SourceRef(path = file.absolutePath).dirOrParent())
    }

    /** 完成回执合并：只更新 path；款名只在原来为空时补（扫描识别的款名不被覆盖丢） */
    @Test
    fun `withPath updates the path and fills an empty name only`() {
        val ref = SourceRef(path = "/old/Game.nsp", dir = "/old", name = "JRC", ver = "1.2.0")
        val moved = ref.withPath("/new/Game.nsp", "别的名字")
        assertEquals("/new/Game.nsp", moved.path)
        assertEquals("/old", moved.dir)
        assertEquals("JRC", moved.name)
        assertEquals("1.2.0", moved.ver)
        val unnamed = SourceRef(path = "/old/Game.nsp", dir = "/old").withPath("/new/Game.nsp", "JRC")
        assertEquals("JRC", unnamed.name)
    }
    /** 目录源的记忆：dir 即目录本身（构建直传） */
    @Test
    fun `a directory-registered ref keeps the scanned dir for the build`() {
        val root = tmp.newFolder("library")
        val game = File(File(root, "JRC"), "base.nsp").apply { parentFile.mkdirs(); writeText("x") }
        val ref = SourceRef(path = game.absolutePath, dir = File(root, "JRC").absolutePath,
            name = "Jump Rope Challenge", ver = "1.2.0")
        assertTrue(ref.dirOrParent().endsWith("/JRC"))
    }
}
