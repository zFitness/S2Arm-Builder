package com.nx.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * 一键出包的命令行与续跑的输入键：纯函数，JVM 上核对。
 * 命令行是 `bash <oneclick.sh> <游戏源> --target android --keys … --fonts … --out … --events …`
 * （旧 BuildRunner 的口径）；上游 porter 的概念一个都不剩。
 */
class PortRunnerTest {

    private fun args(source: String = "/data/user/0/com.s2a.builder/files/build/src/game.xci"): List<String> =
        PortRunner.oneclickArgs(
            bash = "/data/user/0/com.s2a.builder/files/rootfs/usr/bin/bash",
            oneclick = "/data/user/0/com.s2a.builder/files/tool/s2a/pack/oneclick/oneclick.sh",
            source = source,
            keys = "/data/user/0/com.s2a.builder/files/build/prod.keys",
            fonts = "/data/user/0/com.s2a.builder/files/s2a-fonts",
            out = "/storage/emulated/0/S2Arm/build",
            events = "/data/user/0/com.s2a.builder/files/build/oneclick.events.jsonl",
        )

    @Test
    fun `the command is bash and the one-click script with the android target`() {
        assertEquals(
            listOf(
                "/data/user/0/com.s2a.builder/files/rootfs/usr/bin/bash",
                "/data/user/0/com.s2a.builder/files/tool/s2a/pack/oneclick/oneclick.sh",
                "/data/user/0/com.s2a.builder/files/build/src/game.xci",
                "--target", "android",
                "--keys", "/data/user/0/com.s2a.builder/files/build/prod.keys",
                "--fonts", "/data/user/0/com.s2a.builder/files/s2a-fonts",
                "--out", "/storage/emulated/0/S2Arm/build",
                "--events", "/data/user/0/com.s2a.builder/files/build/oneclick.events.jsonl",
            ),
            args(),
        )
    }

    @Test
    fun `no porter concept is left on the command line`() {
        val a = args()
        for (gone in listOf("-m", "porter.phone_cli", "port", "--progress", "--app", "--language",
                            "--touch", "--fps60", "--experimental", "--alias-headroom", "--config",
                            "--shared-font", "--firmware", "--mt-replay", "--low-mem")) {
            assertFalse("no $gone", a.contains(gone))
        }
    }

    @Test
    fun `a folder source goes on the command line as it is`() {
        assertEquals("/storage/FB9A-DC19/games/ns/zelda",
            PortRunner.oneclickSource("/storage/FB9A-DC19/games/ns/zelda", true, "/files/build/src"))
    }

    @Test
    fun `a picked file goes as the staging folder that links it`() {
        assertEquals("/files/build/src",
            PortRunner.oneclickSource("/storage/FB9A-DC19/games/ns/game.xci", false, "/files/build/src"))
    }

    private fun key(game: String = "/storage/FB9A-DC19/games/ns/game.xci", gameSize: Long = 100,
                    gameMtime: Long = 1, keys: String = "/files/build/prod.keys", keysSize: Long = 10,
                    keysMtime: Long = 1, touch: Boolean = false, fps60: Boolean = false,
                    buildCore: String = ""): String =
        PortRunner.inputKey(game, gameSize, gameMtime, keys, keysSize, keysMtime,
            touch, fps60, false, -1, "", "", false, false, buildCore)

    @Test
    fun `the same input gives the same key`() {
        assertEquals(key(), key())
    }

    @Test
    fun `a changed game is a new key`() {
        assertNotEquals(key(), key(game = "/storage/FB9A-DC19/games/ns/other.xci"))
        assertNotEquals(key(), key(gameSize = 101))
        assertNotEquals(key(), key(gameMtime = 2))
    }

    @Test
    fun `changed keys are a new key`() {
        assertNotEquals(key(), key(keys = "/files/build/other.keys"))
        assertNotEquals(key(), key(keysMtime = 2))
    }

    @Test
    fun `changed options are a new key`() {
        assertNotEquals(key(), key(touch = true))
        assertNotEquals(key(), key(fps60 = true))
        assertNotEquals(key(), key(buildCore = "abc123"))
    }
}
