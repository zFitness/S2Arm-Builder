package com.nx.android.data

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 交付（swap-delivery-to-two-piece）：交付目录的两件套 → 通用 App 导入文件夹的拷贝、校验、
 * 换名，以及工作区中间产物的清理。全在临时目录里跑（JVM），不碰真机路径。
 */
class InPlacePlacementTest {

    private fun tmp(): File = File.createTempFile("s2a-place", "").let { it.delete(); it.mkdirs(); it }

    /** 一局假交付目录：两件套（<名字>.s2arm + <名字>.img）+ 组装桥的回执 <名字>.json */
    private fun fakeDelivery(root: File, name: String = "Pokemon Scarlet",
                             titleId: String = "0100A3D008C5C000"): File {
        val delivery = File(root, "delivery").apply { mkdirs() }
        val s2arm = File(delivery, "$name.s2arm").apply { writeBytes(ByteArray(1000) { 1 }) }
        val img = File(delivery, "$name.img").apply { writeBytes(ByteArray(4000) { 2 }) }
        File(delivery, "$name.json").writeText(
            """{"ev":"result","ok":true,"target":"android","titleId":"$titleId","name":"$name",
               "s2arm":"${s2arm.absolutePath}","img":"${img.absolutePath}",
               "folder":"${delivery.absolutePath}","outputBytes":${s2arm.length() + img.length()},
               "packId":"sha256-x"}""")
        return delivery
    }

    @Test
    fun `the sidecar reads the pair and the ids, and a broken folder is no delivery`() {
        val root = tmp()
        val delivery = fakeDelivery(root)
        val sidecar = InPlacePlacement(File(root, "import")).readSidecar(delivery)
        assertEquals("0100A3D008C5C000", sidecar?.titleId)
        assertEquals("Pokemon Scarlet", sidecar?.name)
        assertEquals("sha256-x", sidecar?.packId)
        assertEquals(5000L, sidecar?.bytes)
        // 缺 .img：不成对，不交付
        sidecar!!.img.delete()
        assertNull(InPlacePlacement(File(root, "import")).readSidecar(delivery))
    }

    @Test
    fun `the pair lands in the import folder, img first and verified by size`() {
        val root = tmp()
        val delivery = fakeDelivery(root)
        val import = File(root, "import")
        val placement = InPlacePlacement(import)
        val sidecar = placement.readSidecar(delivery)!!
        val result = placement.place(sidecar)
        assertTrue(result.error, result.ok)
        assertEquals("0100A3D008C5C000", result.titleId)
        assertEquals("sha256-x", result.packId)
        val s2arm = File(import, "Pokemon Scarlet.s2arm")
        val img = File(import, "Pokemon Scarlet.img")
        assertEquals(1000L, s2arm.length())
        assertEquals(4000L, img.length())
        // 暂存不残留；.part 的名字不以两件套本名出现（通用 App 只认同基名成对）
        assertTrue(import.listFiles()!!.none { it.name.endsWith(".part") })
        assertEquals(2, import.listFiles()!!.size)
    }

    @Test
    fun `placing over an older delivery replaces it`() {
        val root = tmp()
        val delivery = fakeDelivery(root)
        val import = File(root, "import")
        val placement = InPlacePlacement(import)
        assertTrue(placement.place(placement.readSidecar(delivery)!!).ok)
        File(delivery, "Pokemon Scarlet.img").writeBytes(ByteArray(8000) { 4 })
        assertTrue(placement.place(placement.readSidecar(delivery)!!).ok)
        assertEquals(8000L, File(import, "Pokemon Scarlet.img").length())
    }

    @Test
    fun `no sidecar or missing title id fails without touching the import folder`() {
        val root = tmp()
        val delivery = fakeDelivery(root, titleId = "short")
        val import = File(root, "import")
        val placement = InPlacePlacement(import)
        assertNull(placement.readSidecar(delivery))
        // 回执读不出就没有交付输入；两件套缺件（路径指空）也如实失败
        val missing = placement.place(
            InPlacePlacement.Sidecar("0100A3D008C5C000", "x",
                File(delivery, "gone.s2arm"),
                File(delivery, "gone.img"), "sha256-x", 5000))
        assertFalse(missing.ok)
        assertTrue(missing.error.contains("gone") || missing.error.contains("拷贝"))
        assertFalse(import.exists() && import.listFiles()!!.isNotEmpty())
    }

    @Test
    fun `the cleanup clears the intermediates and keeps the delivery folder`() {
        val root = tmp()
        val buildOut = File(root, "out").apply {
            File(this, "roots").mkdirs(); File(this, "roots/x").writeBytes(ByteArray(10))
            File(this, "extract").mkdirs(); File(this, "extract/y").writeBytes(ByteArray(10))
            File(this, "android-delivery").mkdirs(); File(this, "android-delivery/z").writeBytes(ByteArray(10))
            File(this, "delivery").mkdirs(); File(this, "delivery/keep").writeBytes(ByteArray(10))
        }
        val buildSrc = File(root, "src").apply {
            mkdirs(); File(this, "link.nsp").writeBytes(ByteArray(5))
        }
        InPlacePlacement.cleanIntermediates(buildOut, buildSrc)
        // 中间产物清了；交付目录（交付失败的重试源）与输入暂存外的东西不动
        assertFalse(File(buildOut, "roots").exists())
        assertFalse(File(buildOut, "extract").exists())
        assertFalse(File(buildOut, "android-delivery").exists())
        assertTrue(File(buildOut, "delivery/keep").isFile)
    }
}
