package com.nx.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * 源目录扫描（on-device-builder-source-scan）：候选发现与按款配对，规则与上游
 * `find -L maxdepth 4` + pack/source_pick.py 一致（按内容 baseId，更新 / DLC 挂本体，
 * 文件名不参与）。
 */
class SourceScanLogicTest {

    // ---- 候选发现：find -L maxdepth 4 同口径 -----------------------------------------------------------------------

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `candidates come from up to four levels deep sorted by path`() {
        val root = tmp.newFolder("ns")
        val deep = File(root, "a/b/c").apply { mkdirs() }
        File(deep, "game.nsp").writeText("x")          // 第 4 层：收
        File(File(root, "a"), "game.XCI").writeText("x")   // 大小写不敏感：收
        File(root, "top.nsz").writeText("x")           // 第 1 层：收
        File(root, "notes.txt").writeText("x")         // 后缀不符：不收
        File(File(deep, "d").apply { mkdirs() }, "too-deep.nsp").writeText("x")   // 第 5 层：不收
        File(File(root, "a"), "inner.xcz").writeText("x")

        // 按整条路径字节序排（find 的 LC_ALL=C sort 口径）：a/b/… 排在 a/ 下的文件前
        val found = SourceFiles.candidates(root).map { it.name }
        assertEquals(listOf("game.nsp", "game.XCI", "inner.xcz", "top.nsz"), found)
    }

    @Test
    fun `a symlinked file counts and a symlinked dir is followed`() {
        val root = tmp.newFolder("root")
        val real = tmp.newFolder("real")
        File(real, "linked.nsp").writeText("x")
        val link = File(root, "linked.nsp")
        java.nio.file.Files.createSymbolicLink(link.toPath(), File(real, "linked.nsp").toPath())
        java.nio.file.Files.createSymbolicLink(File(root, "dir-link").toPath(), real.toPath())

        val names = SourceFiles.candidates(root).map { it.name }
        assertTrue(names.contains("linked.nsp"))          // 软链文件本身
        assertTrue(names.containsAll(listOf("linked.nsp", "linked.nsp")))   // 目录软链里的同一文件（去重前出现两次）
        assertEquals(2, names.size)
    }

    /** 软链环：层数上限自然截断，不抛异常（find -L 打一句 stderr 照走，同口径） */
    @Test
    fun `a symlink loop terminates`() {
        val root = tmp.newFolder("loop")
        java.nio.file.Files.createSymbolicLink(File(root, "self").toPath(), root.toPath())
        assertEquals(0, SourceFiles.candidates(root).size)
    }

    // ---- 配对：source_pick.py 同一规则 -----------------------------------------------------------------------------

    private fun pkg(type: String, baseId: String, name: String = "Game", display: String = "1.0",
                    version: Long = 0, isa: String = "aarch64") = SourceScanLogic.InspectPackage(
        type = type, baseId = baseId, name = name, display = display, version = version, guestIsa = isa)

    @Test
    fun `base update and dlc of one game pair into one entry`() {
        val games = SourceScanLogic.pair(listOf(
            SourceScanLogic.CandidateInspect("/ns/base.nsp", true,
                listOf(pkg("base", "0100B9C012706000", name = "JRC", display = "1.0"))),
            SourceScanLogic.CandidateInspect("/ns/upd.nsp", true,
                listOf(pkg("update", "0100B9C012706000", display = "1.2.0", version = 65536 + 8192))),
            SourceScanLogic.CandidateInspect("/ns/dlc.nsp", true,
                listOf(pkg("dlc", "0100B9C012706000", name = "DLC1"))),
        ))
        assertEquals(1, games.size)
        val g = games[0]
        assertEquals("0100B9C012706000", g.baseId)
        assertEquals("JRC", g.name)
        assertEquals("1.2.0", g.display)     // 显示版本取最高版本更新的 display
        assertEquals("1.2.0", g.update)
        assertEquals(1, g.dlcs)
        assertEquals(listOf("/ns/base.nsp", "/ns/dlc.nsp", "/ns/upd.nsp"), g.files)
        assertEquals("/ns/base.nsp", g.baseFile)
        assertTrue(g.supported)
    }

    /** 更新挂本体：更新 titleId = 本体 + 0x800，baseId 归属，内容配对不看文件名 */
    @Test
    fun `the update pairs with its base whatever the filenames say`() {
        val games = SourceScanLogic.pair(listOf(
            SourceScanLogic.CandidateInspect("/ns/名字随便起的.nsp", true,
                listOf(pkg("base", "0100B9C012706000", name = "JRC"))),
            SourceScanLogic.CandidateInspect("/ns/UPD v137.nsp", true,
                listOf(pkg("update", "0100B9C012706800" + "", name = "x"))),   // 错的 baseId：不属于这一款
        ))
        assertEquals(1, games.size)
        assertEquals(listOf("/ns/名字随便起的.nsp"), games[0].files)
        assertEquals("", games[0].update)
    }

    @Test
    fun `two games in one dir come out as two entries sorted by name`() {
        val games = SourceScanLogic.pair(listOf(
            SourceScanLogic.CandidateInspect("/ns/b.nsp", true, listOf(pkg("base", "B000000000000000", name = "Beta"))),
            SourceScanLogic.CandidateInspect("/ns/a.nsp", true, listOf(pkg("base", "A000000000000000", name = "Alpha"))),
        ))
        assertEquals(listOf("Alpha", "Beta"), games.map { it.name })
    }

    /** 位数判据与上游一致：优先最高版本更新的 guestIsa（unknown 才看本体）；非 aarch64 标记不支持 */
    @Test
    fun `a 32-bit game is marked unsupported via its update`() {
        val games = SourceScanLogic.pair(listOf(
            SourceScanLogic.CandidateInspect("/ns/g.nsp", true, listOf(
                pkg("base", "0100000000000001", isa = "aarch64"),
                pkg("update", "0100000000000001", version = 2, isa = "armv7", display = "4.0"))),
        ))
        assertTrue(!games[0].supported)
    }

    /** 读不出的候选不参与配对（上游「读不出内容清单，跳过」） */
    @Test
    fun `unreadable candidates are skipped`() {
        val games = SourceScanLogic.pair(listOf(
            SourceScanLogic.CandidateInspect("/ns/broken.nsp", false, emptyList()),
            SourceScanLogic.CandidateInspect("/ns/ok.nsp", true, listOf(pkg("base", "A000000000000000", name = "Alpha"))),
        ))
        assertEquals(1, games.size)
        assertEquals(listOf("/ns/ok.nsp"), games[0].files)
    }

    /** 不打扰路径：只有一款（含其更新 / DLC）→ 不弹选择器直接登记 */
    @Test
    fun `a single game takes the silent path`() {
        val one = listOf(SourceScanLogic.CandidateInspect("/ns/a.nsp", true,
            listOf(pkg("base", "A000000000000000", name = "Alpha"))))
        assertNotNull(SourceScanLogic.singleGame(SourceScanLogic.pair(one)))
        val two = one + SourceScanLogic.CandidateInspect("/ns/b.nsp", true,
            listOf(pkg("base", "B000000000000000", name = "Beta")))
        assertNull(SourceScanLogic.singleGame(SourceScanLogic.pair(two)))
    }

    // ---- inspect JSON 解析 -----------------------------------------------------------------------------------------

    @Test
    fun `inspect json parses camelCase packages`() {
        val json = """
            {"schema":1,"packages":[
              {"titleId":"0100B9C012706000","baseId":"0100B9C012706000","version":0,"type":"base",
               "name":"Jump Rope Challenge","englishName":"Jump Rope Challenge","display":"1.0.0",
               "builds":{},"guestIsa":"aarch64","icon":"","controls":1,"contentBytes":123,"contentIds":[]},
              {"titleId":"0100B9C012706800","baseId":"0100B9C012706000","version":65536,"type":"update",
               "name":"JRC","englishName":"JRC","display":"1.2.0",
               "builds":{},"guestIsa":"aarch64","icon":"","controls":-1,"contentBytes":456,"contentIds":[]}
            ]}
        """.trimIndent()
        val packages = SourceScanLogic.parseInspect(json)
        assertEquals(2, packages.size)
        assertEquals("0100B9C012706000", packages[0].baseId)
        assertEquals("update", packages[1].type)
    }

    @Test
    fun `garbage parses to an empty list`() {
        assertTrue(SourceScanLogic.parseInspect("not json").isEmpty())
        assertTrue(SourceScanLogic.parseInspect("""{"schema":1}""").isEmpty())
    }
}
