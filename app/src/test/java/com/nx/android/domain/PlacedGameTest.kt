package com.nx.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 就位台账的编解码与 artifact.json 的程序号读取（纯值，JVM 上跑） */
class PlacedGameTest {

    @Test
    fun `the codec round-trips a placed game`() {
        val game = PlacedGame(
            titleId = "0100A3D008C5C000",
            path = "/storage/emulated/0/S2Arm/Games/0100A3D008C5C000",
            name = "Pokemon Scarlet",
            apkPath = "/data/user/0/com.s2a.builder/files/build/out/android-releases/u/game.apk",
            releaseDir = "/data/user/0/com.s2a.builder/files/build/out/android-releases/u",
            source = "/storage/FB9A-DC19/games/ns/Pokemon Scarlet [0100A3D008C5C000].xci",
            contentRoot = "sha256-abc",
            placedAt = 123L,
            files = 755,
            bytes = 9943837602L,
        )
        assertEquals(game, PlacedGame.fromJson(game.toJson()))
    }

    @Test
    fun `a record without a title id is no card`() {
        assertNull(PlacedGame.fromJson(PlacedGame("not-a-title", "/x", "", "", "").toJson()))
    }

    @Test
    fun `the title id lives in the details block of the v2 artifact`() {
        val json = """{"schema":"s2a.artifact.v2","files":[],"details":{"titleId":"0100A3D008C5C000","contentRoot":"sha256-abc"}}"""
        assertEquals("0100A3D008C5C000", InPlaceLayout.titleIdFromArtifact(json))
        assertEquals("sha256-abc", InPlaceLayout.contentRootFromArtifact(json))
    }

    @Test
    fun `a flat title id is the fallback of the older schema`() {
        assertEquals("0100A3D008C5C000", InPlaceLayout.titleIdFromArtifact("""{"titleId":"0100a3d008c5c000"}"""))
    }

    @Test
    fun `no title id anywhere means null, not a guess`() {
        assertNull(InPlaceLayout.titleIdFromArtifact("""{"schema":"s2a.artifact.v2","details":{}}"""))
        assertNull(InPlaceLayout.titleIdFromArtifact("not json"))
        assertNull(InPlaceLayout.titleIdFromArtifact("""{"details":{"titleId":"short"}}"""))
    }

    @Test
    fun `the install source is the private release apk first`() {
        val dir = kotlin.io.path.createTempDirectory("placed-test").toFile()
        try {
            val sibling = java.io.File(dir, "game.apk").apply { writeBytes(byteArrayOf(1)) }
            val release = java.io.File(dir, "release.apk").apply { writeBytes(byteArrayOf(2)) }
            val game = PlacedGame("0100A3D008C5C000", dir.absolutePath, "", release.absolutePath, "")
            assertEquals(release, game.installSource())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `the install source falls back to the placed sibling apk`() {
        val dir = kotlin.io.path.createTempDirectory("placed-test").toFile()
        try {
            val sibling = java.io.File(dir, "game.apk").apply { writeBytes(byteArrayOf(1)) }
            val game = PlacedGame("0100A3D008C5C000", dir.absolutePath, "",
                java.io.File(dir, "gone.apk").absolutePath, "")
            assertEquals(sibling, game.installSource())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `no apk anywhere means no install source`() {
        val dir = kotlin.io.path.createTempDirectory("placed-test").toFile()
        try {
            val game = PlacedGame("0100A3D008C5C000", dir.absolutePath, "", java.io.File(dir, "gone.apk").absolutePath, "")
            assertNull(game.installSource())
        } finally {
            dir.deleteRecursively()
        }
    }
}
