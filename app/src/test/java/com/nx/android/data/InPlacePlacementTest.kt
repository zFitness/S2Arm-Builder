package com.nx.android.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 就位（R4）：release → Games/<titleId>/ 的拷贝、校验、换名与失败回退，以及工作区中间产物的清理。
 * 全在临时目录里跑（JVM），不碰真机路径。
 */
class InPlacePlacementTest {

    private fun tmp(): File = File.createTempFile("s2a-place", "").let { it.delete(); it.mkdirs(); it }

    /** 一局假 release：resources 三个内容文件 + 元数据三件套 + game.apk + artifact.json */
    private fun fakeRelease(root: File, titleId: String = "0100A3D008C5C000"): File {
        val release = File(root, "android-releases/u1").apply { mkdirs() }
        val resources = File(release, "resources").apply { mkdirs() }
        File(resources, "romfs.std").writeBytes(ByteArray(1000) { 1 })
        File(resources, "ctl").mkdirs()
        File(resources, "ctl/control.nacp").writeBytes(ByteArray(200) { 2 })
        File(resources, "manifest.json").writeText("""{"version":2}""")
        File(resources, "index.tsv").writeText("romfs.std\t1000\n")
        File(resources, "game-build-artifact.json").writeText("""{"titleId":"$titleId"}""")
        File(release, "game.apk").writeBytes(ByteArray(500) { 3 })
        File(release, "artifact.json").writeText(
            """{"schema":"s2a.artifact.v2","details":{"titleId":"$titleId","contentRoot":"sha256-x"}}""")
        return release
    }

    @Test
    fun `a release is placed with the resources spread in the title folder`() {
        val root = tmp()
        val release = fakeRelease(root)
        val games = File(root, "Games")
        val result = InPlacePlacement(games).place(release)
        assertTrue(result.error, result.ok)
        assertEquals("0100A3D008C5C000", result.titleId)
        val target = File(games, "0100A3D008C5C000")
        // 游戏 app 的契约：manifest.json / index.tsv / game-build-artifact.json 摊在 <titleId>/ 下，不套一层
        assertTrue(File(target, "manifest.json").isFile)
        assertTrue(File(target, "index.tsv").isFile)
        assertTrue(File(target, "game-build-artifact.json").isFile)
        assertTrue(File(target, "ctl/control.nacp").isFile)
        assertEquals(1000, File(target, "romfs.std").length())
        // 兄弟文件随行：game.apk + artifact.json 也放 <titleId>/ 下
        assertEquals(500, File(target, "game.apk").length())
        assertTrue(File(target, "artifact.json").isFile)
        // 暂存不残留；源 release 一个字节不动（--reuse-from 的硬链复用源）
        assertFalse(File(games, ".0100A3D008C5C000.part").exists())
        assertTrue(File(release, "resources/romfs.std").isFile)
        assertEquals(7, result.files)
    }

    @Test
    fun `placing over an older placement replaces it`() {
        val root = tmp()
        val release = fakeRelease(root)
        val games = File(root, "Games")
        assertTrue(InPlacePlacement(games).place(release).ok)
        File(File(release, "resources"), "romfs.std").writeBytes(ByteArray(2000) { 4 })
        assertTrue(InPlacePlacement(games).place(release).ok)
        assertEquals(2000, File(games, "0100A3D008C5C000/romfs.std").length())
    }

    @Test
    fun `no title id fails without leaving a Games entry`() {
        val root = tmp()
        val release = fakeRelease(root)
        File(release, "artifact.json").writeText("""{"schema":"s2a.artifact.v2","details":{}}""")
        val games = File(root, "Games")
        val result = InPlacePlacement(games).place(release)
        assertFalse(result.ok)
        assertTrue(result.error.contains("titleId"))
        assertFalse(File(games, "0100A3D008C5C000").exists())
        assertFalse(File(games, ".0100A3D008C5C000.part").exists())
    }

    @Test
    fun `a missing resources tree fails and the source stays`() {
        val root = tmp()
        val release = fakeRelease(root)
        File(release, "resources").deleteRecursively()
        val games = File(root, "Games")
        val result = InPlacePlacement(games).place(release)
        assertFalse(result.ok)
        assertTrue(File(release, "artifact.json").isFile)
        assertFalse(File(games, "0100A3D008C5C000").exists())
    }

    @Test
    fun `the cleanup clears the intermediates and keeps the releases`() {
        val root = tmp()
        val out = File(root, "out").apply { mkdirs() }
        File(out, "extract").mkdirs(); File(out, "extract/romfs.std").writeBytes(ByteArray(100))
        File(out, "roots").mkdirs(); File(out, "roots/r").writeBytes(ByteArray(200))
        File(out, "logs").mkdirs(); File(out, "logs/t.tsv").writeText("x")
        File(out, ".android-release-staging").mkdirs()
        val release = File(out, "android-releases/u1").apply { mkdirs() }
        File(release, "game.apk").writeBytes(ByteArray(300))
        val src = File(root, "src").apply { mkdirs() }
        val real = File(root, "game.xci").writeBytes(ByteArray(400)).let { File(root, "game.xci") }
        java.nio.file.Files.createSymbolicLink(File(src, "game.xci").toPath(), real.toPath())
        val freed = InPlacePlacement.cleanIntermediates(out, src)
        assertFalse(File(out, "extract").exists())
        assertFalse(File(out, "roots").exists())
        assertFalse(File(out, "logs").exists())
        assertFalse(File(out, ".android-release-staging").exists())
        // release 保留（复用源），源文件链接只删链接、不碰真身
        assertEquals(300, File(release, "game.apk").length())
        assertTrue(real.isFile)
        assertEquals(400, real.length())
        assertEquals(301, freed)
    }
}
