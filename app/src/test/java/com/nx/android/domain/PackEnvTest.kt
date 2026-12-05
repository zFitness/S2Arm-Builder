package com.nx.android.data.playback

import com.nx.android.domain.playback.ReplayChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The pack's run options: the languages come from the pack, and set() rewrites only the rows it owns.
 * gpu-driver-select 3.3：驱动行（drivers()/driverChoices()/ensureDriverDefault()/DM_VK_DRIVER）
 * 已 dormant——两件套世界通用 App 不读数据包 env.txt，驱动选择走全局 selected.txt；旧包里已有的
 * 驱动行原样保留（本 store 不再写、也不再裁它）。
 */
class PackEnvTest {

    private fun pack(): File = File.createTempFile("nx2a-packenv", "").let { f -> f.delete(); f.mkdirs(); f }

    @Test
    fun `the language list comes from the pack`() {
        val p = pack()
        File(p, "languages.txt").writeText("en-US\tEnglish\nja\t日本語\nzh-Hans\t简体中文\n")
        assertEquals(listOf("en-US" to "English", "ja" to "日本語", "zh-Hans" to "简体中文"), PackEnvStore.languages(p))
        p.deleteRecursively()
    }

    @Test
    fun `set writes the language row, the others keep their places`() {
        val p = pack()
        File(p, "env.txt").writeText("# Written by nx2android's porter\nDM_LANG=en-US\nDM_AOC_DIR=/sdcard/x/aoc\nDM_ROOT=/sdcard/x\n")
        PackEnvStore.set(p, "ja")
        assertEquals("ja", PackEnvStore.language(p))
        val body = File(p, "env.txt").readText()
        assertTrue(body.contains("DM_AOC_DIR=/sdcard/x/aoc"))
        assertTrue(body.contains("# Written by nx2android's porter"))
        // a removal: the language row goes with null
        PackEnvStore.set(p, "zh-Hans")
        assertEquals("zh-Hans", PackEnvStore.language(p))
        p.deleteRecursively()
    }

    @Test
    fun `a pack without env answers empty`() {
        assertNull(PackEnvStore.language(pack()))
        assertEquals(0, PackEnvStore.languages(pack()).size)
    }

    @Test
    fun `a dormant driver row in an older pack is kept untouched`() {
        val p = pack()
        File(p, "env.txt").writeText("DM_VK_DRIVER=/storage/emulated/0/driver\nDM_LANG=ja\n")
        PackEnvStore.set(p, "en")
        val body = File(p, "env.txt").readText()
        assertTrue(body.contains("DM_VK_DRIVER=/storage/emulated/0/driver"))
        assertTrue(body.contains("DM_LANG=en"))
        p.deleteRecursively()
    }

    @Test
    fun `replay reads three states and writes only its own row`() {
        val p = pack()
        File(p, "env.txt").writeText("# Written by nx2android's porter\nDM_VK_MT_REPLAY=1\nDM_ROOT=/sdcard/x\n")
        assertEquals(ReplayChoice.ON, PackEnvStore.mtReplay(p))
        // explicit off overrides the profile value and lands after it
        PackEnvStore.set(p, null, ReplayChoice.OFF)
        assertEquals(ReplayChoice.OFF, PackEnvStore.mtReplay(p))
        val off = File(p, "env.txt").readText()
        assertTrue(off.contains("DM_VK_MT_REPLAY=0"))
        assertTrue(off.contains("# Written by nx2android's porter"))
        assertTrue(off.contains("DM_ROOT=/sdcard/x"))
        assertEquals(1, off.lines().count { it.startsWith("DM_VK_MT_REPLAY=") })
        // going back to the profile removes the row the panel wrote
        PackEnvStore.set(p, null, ReplayChoice.FOLLOW)
        assertEquals(ReplayChoice.FOLLOW, PackEnvStore.mtReplay(p))
        assertTrue(!File(p, "env.txt").readText().contains("DM_VK_MT_REPLAY"))
        p.deleteRecursively()
    }

    @Test
    fun `a fresh port puts the replay value back to the port's own value`() {
        val p = pack()
        File(p, "env.txt").writeText("DM_VK_MT_REPLAY=0\n")
        PackEnvStore.set(p, null, ReplayChoice.ON)
        assertEquals(ReplayChoice.ON, PackEnvStore.mtReplay(p))
        // re-porting regenerates env.txt; the old panel choice is gone and the new port's value applies
        File(p, "env.txt").writeText("# Written by nx2android's porter\nDM_VK_MT_REPLAY=1\n")
        assertEquals(ReplayChoice.ON, PackEnvStore.mtReplay(p))
        p.deleteRecursively()
    }

    @Test
    fun `the menu button and movie fast switches keep their own three states`() {
        val p = pack()
        File(p, "env.txt").writeText("DM_MENU_BUTTON=0\nDM_MOVIE_FAST=1\nDM_ROOT=/sdcard/x\n")
        assertEquals(ReplayChoice.OFF, PackEnvStore.menuButton(p))
        assertEquals(ReplayChoice.ON, PackEnvStore.movieFast(p))
        // changing one leaves the other and the unrelated rows alone
        PackEnvStore.set(p, null, ReplayChoice.FOLLOW, ReplayChoice.ON, ReplayChoice.ON)
        assertEquals(ReplayChoice.ON, PackEnvStore.menuButton(p))
        assertEquals(ReplayChoice.ON, PackEnvStore.movieFast(p))
        val body = File(p, "env.txt").readText()
        assertTrue(body.contains("DM_MENU_BUTTON=1"))
        assertTrue(body.contains("DM_MOVIE_FAST=1"))
        assertTrue(body.contains("DM_ROOT=/sdcard/x"))
        // going back to follow removes only that row
        PackEnvStore.set(p, null, ReplayChoice.FOLLOW, ReplayChoice.FOLLOW, ReplayChoice.ON)
        assertTrue(!File(p, "env.txt").readText().contains("DM_MENU_BUTTON"))
        assertEquals(ReplayChoice.ON, PackEnvStore.movieFast(p))
        p.deleteRecursively()
    }

    @Test
    fun `the external display is a plain boolean row, off by absence`() {
        val p = pack()
        File(p, "env.txt").writeText("# Written by nx2android's porter\nDM_ROOT=/sdcard/x\n")
        assertEquals(false, PackEnvStore.externalDisplay(p))
        // on writes its own row; the other rows keep their places
        PackEnvStore.set(p, null, ReplayChoice.FOLLOW, ReplayChoice.FOLLOW, ReplayChoice.FOLLOW, true)
        assertEquals(true, PackEnvStore.externalDisplay(p))
        val body = File(p, "env.txt").readText()
        assertTrue(body.contains("NX2A_EXTERNAL_DISPLAY=1"))
        assertTrue(body.contains("DM_ROOT=/sdcard/x"))
        assertTrue(body.contains("# Written by nx2android's porter"))
        // another switch's edit keeps the boolean (the shorter overloads preserve it; only an explicit off drops the row)
        PackEnvStore.set(p, null, ReplayChoice.ON, ReplayChoice.FOLLOW, ReplayChoice.FOLLOW)
        assertEquals(true, PackEnvStore.externalDisplay(p))
        assertEquals(ReplayChoice.ON, PackEnvStore.mtReplay(p))
        // an explicit off drops the row: absence is off
        PackEnvStore.set(p, null, ReplayChoice.FOLLOW, ReplayChoice.FOLLOW, ReplayChoice.FOLLOW, false)
        assertEquals(false, PackEnvStore.externalDisplay(p))
        assertTrue(!File(p, "env.txt").readText().contains("NX2A_EXTERNAL_DISPLAY"))
        // a stray value reads as off
        File(p, "env.txt").writeText("NX2A_EXTERNAL_DISPLAY=yes\n")
        assertEquals(false, PackEnvStore.externalDisplay(p))
        p.deleteRecursively()
    }

}
