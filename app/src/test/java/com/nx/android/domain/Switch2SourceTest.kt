package com.nx.android.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Switch 2 的源（.nup 容器 / 主机导出目录）：认得出，且不要求 prod.keys */
class Switch2SourceTest {

    @get:Rule val tmp = TemporaryFolder()

    /** 造一个 Switch 2 导出目录：base/exefs/main.npdm 在 [dir] 自己或它的下一层 */
    private fun exportDir(dir: File): File {
        File(dir, "base/exefs").mkdirs()
        File(dir, "base/exefs/main.npdm").writeText("")
        return dir
    }

    @Test
    fun `the picker whitelist knows the nup container`() {
        assertTrue("nup" in GAME_FILE_EXTENSIONS)
    }

    @Test
    fun `an export dir has base exefs main npdm at hand`() {
        assertTrue(isSwitch2ExportDir(exportDir(tmp.newFolder("export"))))
    }

    @Test
    fun `an export dir one level down counts too`() {
        val dir = tmp.newFolder("sdmc")
        exportDir(File(dir, "任天堂导出"))
        assertTrue(isSwitch2ExportDir(dir))
    }

    @Test
    fun `an empty dir or one without main npdm is not an export dir`() {
        assertFalse(isSwitch2ExportDir(tmp.newFolder("empty")))
        val half = tmp.newFolder("half")
        File(half, "base/exefs").mkdirs()
        assertFalse(isSwitch2ExportDir(half))
    }

    @Test
    fun `a nup file is a switch 2 source whatever the case`() {
        assertTrue(isSwitch2Source(tmp.newFile("x.nup")))
        // 大写后缀单开一个文件夹：macOS 的文件系统不分大小写，同目录建 X.NUP 会撞上 x.nup
        assertTrue(isSwitch2Source(File(tmp.newFolder("upper"), "X.NUP").apply { writeText("") }))
        assertFalse(isSwitch2Source(tmp.newFile("x.nsp")))
    }

    @Test
    fun `an export dir is a source, an ordinary dir is not`() {
        assertTrue(isSwitch2Source(exportDir(tmp.newFolder("export"))))
        assertFalse(isSwitch2Source(tmp.newFolder("ordinary")))
    }

    @Test
    fun `switch 2 sources need no prod keys, the others do`() {
        assertFalse(keysRequired(tmp.newFile("x.nup")))
        assertFalse(keysRequired(exportDir(tmp.newFolder("export"))))
        assertTrue(keysRequired(tmp.newFile("x.nsp")))
        assertTrue(keysRequired(tmp.newFolder("ordinary")))
    }
}
