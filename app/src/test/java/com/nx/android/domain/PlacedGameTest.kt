package com.nx.android.domain

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 交付台账的编解码与程序号规则（纯值，JVM 上跑） */
class PlacedGameTest {

    @Test
    fun `the codec round-trips a delivered game`() {
        val game = PlacedGame(
            titleId = "0100A3D008C5C000",
            path = "/storage/emulated/0/Android/media/org.s2arm.android/放这里导入",
            name = "Pokemon Scarlet",
            s2armPath = "/storage/emulated/0/Android/media/org.s2arm.android/放这里导入/Pokemon Scarlet.s2arm",
            imgPath = "/storage/emulated/0/Android/media/org.s2arm.android/放这里导入/Pokemon Scarlet.img",
            releaseDir = "/data/user/0/com.s2arm.builder/files/build/out/delivery",
            source = "/storage/FB9A-DC19/games/ns/Pokemon Scarlet [0100A3D008C5C000].xci",
            packId = "sha256-abc",
            placedAt = 123L,
            files = 2,
            bytes = 9943837602L,
        )
        assertEquals(game, PlacedGame.fromJson(game.toJson()))
    }

    @Test
    fun `a record without a title id is no card`() {
        assertNull(PlacedGame.fromJson(PlacedGame("not-a-title", "/x", "", "", "", "").toJson()))
    }

    @Test
    fun `both present is the delivered criterion`() {
        val dir = File.createTempFile("s2a-placed", "").let { it.delete(); it.mkdirs(); it }
        val game = PlacedGame(
            titleId = "0100A3D008C5C000", path = dir.absolutePath, name = "x",
            s2armPath = File(dir, "x.s2arm").absolutePath,
            imgPath = File(dir, "x.img").absolutePath,
            releaseDir = dir.absolutePath,
        )
        assertFalse(game.bothPresent)
        File(dir, "x.img").writeBytes(ByteArray(10))
        assertFalse(game.bothPresent)   // 缺另一半不算交付（通用 App 的 missing_img 失败码同理）
        File(dir, "x.s2arm").writeBytes(ByteArray(10))
        assertTrue(game.bothPresent)
    }

    @Test
    fun `the title id rule is 16 hex digits`() {
        assertTrue(InPlaceLayout.isTitleId("0100A3D008C5C000"))
        assertTrue(InPlaceLayout.isTitleId("0100a3d008c5c000"))
        assertFalse(InPlaceLayout.isTitleId("0100A3D008C5C00"))    // 15 位
        assertFalse(InPlaceLayout.isTitleId("org.s2arm.android"))
    }

    @Test
    fun `a record counts as new-contract only inside the import folder`() {
        // portrait-three-page-shell S3：旧路（R4 /sdcard/S2Arm/Games/<tid>）的条目不能冒充新契约的「已交付」
        val root = File.createTempFile("s2a-import", "").let { it.delete(); it.mkdirs(); it }
        val inside = File(root, "games").let { it.mkdirs(); it }
        val old = File.createTempFile("s2a-games", "").let { it.delete(); it.mkdirs(); it }
        assertTrue(InPlaceLayout.isNewContractPath(inside.absolutePath, root.absolutePath))
        assertTrue(InPlaceLayout.isNewContractPath(root.absolutePath, root.absolutePath))
        assertTrue(InPlaceLayout.isNewContractPath(File(inside, "game.img").absolutePath, root.absolutePath))
        assertFalse(InPlaceLayout.isNewContractPath(old.absolutePath, root.absolutePath))
        assertFalse(InPlaceLayout.isNewContractPath("", root.absolutePath))
        assertFalse(InPlaceLayout.isNewContractPath(inside.absolutePath, ""))
        // 前缀串撞车不算子树（/import-x 不是 /import 的孩子）
        val sibling = File(root.parentFile, root.name + "-x").let { it.mkdirs(); it }
        assertFalse(InPlaceLayout.isNewContractPath(sibling.absolutePath, root.absolutePath))
        root.deleteRecursively(); old.deleteRecursively(); sibling.deleteRecursively()
    }
}
