package com.nx.android.data.drivers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * 写入通道（gpu-driver-select 简化拍板：只走 Shizuku，单通道）：假通道注入，验回读校验 /
 * 全不可用 / 目录契约。目录契约 = gpu_drivers/<前缀-hash>/ 平铺 + selected.txt 绝对路径。
 */
class DriverWriteChannelTest {

    /** 内存里的一块「通用 App 外部目录」：路径记录 + 内容存真，探测可拨（open：注入用例覆写它） */
    private open class FakeOps(override val channel: String, var up: Boolean) : DriverFileOps {
        val files = HashMap<String, ByteArray>()
        val calls = mutableListOf<String>()

        override fun probe() = up
        override fun mkdirs(path: String) { calls += "mkdirs:$path" }
        override fun writeFileFrom(path: String, source: File) {
            calls += "write:$path"
            files[path] = source.readBytes()
        }
        override fun deleteFile(path: String) { calls += "rm:$path"; files.remove(path) }
        override fun deleteDirRecursively(path: String) {
            calls += "rm-rf:$path"
            files.keys.filter { it.startsWith("$path/") || it == path }.forEach { files.remove(it) }
        }
        override fun listDir(path: String): List<String> {
            calls += "ls:$path"
            return files.keys.filter { it.startsWith("$path/") }
                .map { it.removePrefix("$path/").substringBefore('/') }
                .distinct().sorted()
        }
        override fun readFileTail(path: String, maxBytes: Int): String {
            val b = files[path] ?: throw java.io.IOException("文件不存在：$path")
            return String(b, Charsets.UTF_8).takeLast(maxBytes)
        }
        override fun fileSize(path: String): Long =
            files[path]?.size?.toLong() ?: throw java.io.IOException("文件不存在：$path")
        override fun exists(path: String): Boolean =
            files.containsKey(path) || files.keys.any { it.startsWith("$path/") }

        /** 驱动目录契约（S2Arm 运行时认的样子）：gpu_drivers/<名>/ 下平铺 */
        fun driverFiles(dirName: String) =
            files.keys.filter { it.startsWith("/ufs/gpu_drivers/$dirName/") }
                .map { it.removePrefix("/ufs/gpu_drivers/$dirName/") }
    }

    private val ops = FakeOps("Shizuku", up = true)
    private val write = DriverWriteChannel(listOf(ops))

    private fun stage() = Files.createTempDirectory("nx2a-channel").toFile().apply {
        resolve("meta.json").writeText("""{"libraryName":"libvulkan_freedreno.so"}""")
        resolve("libvulkan_freedreno.so").writeBytes(ByteArray(1024) { (it % 251).toByte() })
    }

    @Test
    fun `all channels down reports the reason`() {
        ops.up = false
        try {
            write.selectDriver("/ufs/gpu_drivers", "Turnip_Gen8_V39-572e415c")
            fail("expected ChannelUnavailable")
        } catch (e: ChannelUnavailable) {
            assertEquals(listOf("Shizuku不可用"), e.reasons)
        }
    }

    @Test
    fun `a read-back mismatch is an error, not a silent pass`() {
        // .so 写入后字节数对不上（模拟 FUSE 差异 / 中途被改）
        val stage = stage()
        val lying = object : FakeOps("Shizuku", up = true) {
            override fun fileSize(path: String): Long =
                if (path.endsWith(".so")) 1L else super.fileSize(path)
        }
        try {
            DriverWriteChannel(listOf(lying)).installDir(stage, "/ufs/gpu_drivers", "Turnip_Gen8_V39-572e415c")
            fail("expected VerifyFailed")
        } catch (e: VerifyFailed) {
            assertTrue(e.message!!.contains("回读不一致"))
        }
    }

    @Test
    fun `a selected txt that reads back differently is an error`() {
        val lying = object : FakeOps("Shizuku", up = true) {
            override fun readFileTail(path: String, maxBytes: Int): String =
                if (path.endsWith("selected.txt")) "/somewhere/else\n" else super.readFileTail(path, maxBytes)
        }
        try {
            DriverWriteChannel(listOf(lying)).selectDriver("/ufs/gpu_drivers", "Turnip_Gen8_V39-572e415c")
            fail("expected VerifyFailed")
        } catch (e: VerifyFailed) {
            assertTrue(e.message!!.contains("selected.txt"))
        }
    }

    @Test
    fun `install lays the directory flat and selection points at it absolutely`() {
        val stage = stage()
        write.installDir(stage, "/ufs/gpu_drivers", "Turnip_Gen8_V39-572e415c")
        write.selectDriver("/ufs/gpu_drivers", "Turnip_Gen8_V39-572e415c")

        // 平铺的 meta.json + .so（目录契约校验）
        assertEquals(setOf("meta.json", "libvulkan_freedreno.so"),
            ops.driverFiles("Turnip_Gen8_V39-572e415c").toSet())
        // selected.txt 的值是绝对路径（运行时按 /storage/ 前缀触发复制进内部）
        val value = ops.files["/ufs/gpu_drivers/selected.txt"]!!.decodeToString().trim()
        assertEquals("/ufs/gpu_drivers/Turnip_Gen8_V39-572e415c", value)
        assertEquals(value, write.selectedValue("/ufs/gpu_drivers"))
        // 重装同一目录先清旧的（fresh install，不与旧内容混）
        ops.files["/ufs/gpu_drivers/Turnip_Gen8_V39-572e415c/stale.so"] = ByteArray(1)
        write.installDir(stage, "/ufs/gpu_drivers", "Turnip_Gen8_V39-572e415c")
        assertEquals(setOf("meta.json", "libvulkan_freedreno.so"),
            ops.driverFiles("Turnip_Gen8_V39-572e415c").toSet())
    }

    @Test
    fun `selecting the system driver removes selected txt`() {
        write.selectDriver("/ufs/gpu_drivers", "Turnip_Gen8_V39-572e415c")
        ops.files["/ufs/gpu_drivers/probe-result.txt"] = "选择：未设置\n".toByteArray()

        write.selectSystem("/ufs/gpu_drivers")
        assertNull(write.selectedValue("/ufs/gpu_drivers"))
        assertTrue(!ops.exists("/ufs/gpu_drivers/selected.txt"))
    }

    @Test
    fun `the probe tail is null when there has been no session`() {
        assertNull(write.probeTail("/ufs/gpu_drivers", 16384))
        ops.files["/ufs/gpu_drivers/probe-result.txt"] = "adrenotools_open_libvulkan=ok\n".toByteArray()
        assertEquals("adrenotools_open_libvulkan=ok\n", write.probeTail("/ufs/gpu_drivers", 16384))
    }
}
