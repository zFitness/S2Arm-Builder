package com.nx.android.data.playback

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * gpu-driver-select 3.3 后的口径：数据包 env.txt 不再有驱动行（DM_VK_DRIVER dormant），驱动选择
 * 全局走 selected.txt（domain/drivers）。这里只保语言行与开关行的读写行为。
 */
class RunOptionsRepositoryImplTest {
    @Test
    fun `the external display switch round-trips and survives other edits`() = runBlocking {
        val root = Files.createTempDirectory("nx2a-run-options-ext").toFile()
        try {
            val pack = File(root, "pack").apply { mkdirs() }
            File(pack, "env.txt").writeText("# profile row\nDM_ROOT=/sdcard/x\n")
            val repository = RunOptionsRepositoryImpl(Dispatchers.Unconfined)

            assertEquals(false, repository.read(pack).externalDisplay)
            repository.update(pack, null, externalDisplay = true)
            assertEquals(true, repository.read(pack).externalDisplay)
            // an edit that names the switch keeps it on
            repository.update(pack, "ja", externalDisplay = true)
            assertEquals(true, repository.read(pack).externalDisplay)
            val env = File(pack, "env.txt").readText()
            assertTrue(env.contains("NX2A_EXTERNAL_DISPLAY=1"))
            assertTrue(env.contains("DM_LANG=ja"))
            assertTrue(env.contains("DM_ROOT=/sdcard/x"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `updates retain unrelated env rows and become visible on the next read`() = runBlocking {
        val root = Files.createTempDirectory("nx2a-run-options").toFile()
        try {
            val pack = File(root, "pack").apply { mkdirs() }
            File(pack, "languages.txt").writeText("en-US\tEnglish\nja\tJapanese\n")
            File(pack, "env.txt").writeText("# profile row\nDM_CUSTOM=kept\nDM_LANG=en-US\n")
            val repository = RunOptionsRepositoryImpl(Dispatchers.Unconfined)

            val loaded = repository.read(pack)
            val updated = repository.update(pack, "ja")
            val after = repository.read(pack)

            assertEquals(listOf("en-US" to "English", "ja" to "Japanese"), loaded.languages)
            assertEquals("ja", updated.language)
            assertEquals(updated, after)
            val env = File(pack, "env.txt").readText()
            assertTrue(env.contains("# profile row"))
            assertTrue(env.contains("DM_CUSTOM=kept"))
            assertTrue(env.contains("DM_LANG=ja"))
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `a dormant driver row in an older pack is kept untouched`() = runBlocking {
        val root = Files.createTempDirectory("nx2a-run-options-drv").toFile()
        try {
            val pack = File(root, "pack").apply { mkdirs() }
            // 旧包里已写下的驱动行：不再由本 store 写，也原样保留（导出 APK 的旧链路还认它）
            File(pack, "env.txt").writeText("DM_VK_DRIVER=/storage/emulated/0/driver\nDM_LANG=ja\n")
            val repository = RunOptionsRepositoryImpl(Dispatchers.Unconfined)

            val snapshot = repository.read(pack)
            repository.update(pack, "en")

            val env = File(pack, "env.txt").readText()
            assertTrue(env.contains("DM_VK_DRIVER=/storage/emulated/0/driver"))
            assertTrue(env.contains("DM_LANG=en"))
        } finally {
            root.deleteRecursively()
        }
    }
}
