package com.nx.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 一键出包的命令行与续跑的输入键：纯函数，JVM 上核对。
 * 命令行是 `bash <oneclick.sh> <游戏源> --target android --keys … --fonts … --out … --events …`
 * （旧 BuildRunner 的口径）；上游 porter 的概念一个都不剩。
 */
class PortRunnerTest {

    private fun args(source: String = "/data/user/0/com.s2arm.builder/files/build/src/game.xci"): List<String> =
        PortRunner.oneclickArgs(
            bash = "/data/user/0/com.s2arm.builder/files/rootfs/usr/bin/bash",
            oneclick = "/data/user/0/com.s2arm.builder/files/tool/s2a/pack/oneclick/oneclick.sh",
            source = source,
            keys = "/data/user/0/com.s2arm.builder/files/build/prod.keys",
            fonts = "/data/user/0/com.s2arm.builder/files/s2a-fonts",
            out = "/storage/emulated/0/S2Arm/build",
            events = "/data/user/0/com.s2arm.builder/files/build/oneclick.events.jsonl",
        )

    @Test
    fun `the command is bash and the one-click script with the android target`() {
        assertEquals(
            listOf(
                "/data/user/0/com.s2arm.builder/files/rootfs/usr/bin/bash",
                "/data/user/0/com.s2arm.builder/files/tool/s2a/pack/oneclick/oneclick.sh",
                "/data/user/0/com.s2arm.builder/files/build/src/game.xci",
                "--target", "android",
                "--keys", "/data/user/0/com.s2arm.builder/files/build/prod.keys",
                "--fonts", "/data/user/0/com.s2arm.builder/files/s2a-fonts",
                "--out", "/storage/emulated/0/S2Arm/build",
                "--events", "/data/user/0/com.s2arm.builder/files/build/oneclick.events.jsonl",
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

    /** 构建源落点（on-device-builder-source-scan 按款 staging）：SRC 永远是小 staging 目录或显式目录 */
    @Test
    fun `the staged per-game set points the packaging at the small staging dir`() {
        assertEquals("/files/build/src",
            PortRunner.resolveSourcePath("/storage/games/ns", "0100B9C012706000", 2, "/files/build/src",
                "/storage/games/ns/game.nsp", false))
    }

    @Test
    fun `a failed per-game staging falls back to the source folder`() {
        assertEquals("/storage/games/ns",
            PortRunner.resolveSourcePath("/storage/games/ns", "0100B9C012706000", 0, "/files/build/src",
                "/storage/games/ns/game.nsp", false))
    }

    @Test
    fun `a switch2 export dir goes through as it is`() {
        assertEquals("/storage/export",
            PortRunner.resolveSourcePath("/storage/export", "", 0, "/files/build/src",
                "/storage/export", true))
    }

    @Test
    fun `a nup file keeps the legacy staging`() {
        assertEquals("/files/build/src",
            PortRunner.resolveSourcePath("", "", 0, "/files/build/src", "/storage/games/game.nup", false))
    }

    /** 指定款：--title-id 追加在命令行尾（S2A_WANT_TID 的上游通道；oneclick 内联赋值覆盖环境变量） */
    @Test
    fun `a wanted title id goes on the command line as title-id`() {
        val with = PortRunner.oneclickArgs(
            bash = "/rootfs/bash", oneclick = "/tool/oneclick.sh", source = "/games/ns",
            keys = "/build/prod.keys", fonts = "/fonts", out = "/out", events = "/ev.jsonl",
            titleId = "0100B9C012706000",
        )
        assertEquals(listOf("--title-id", "0100B9C012706000"), with.takeLast(2))
        assertTrue(with.contains("/games/ns"))
    }

    private fun tmpFile(dir: java.io.File, name: String): java.io.File =
        java.io.File(dir.apply { mkdirs() }, name).apply { writeText("x") }

    /** 构建源解析（on-device-builder-source-scan）：各形态各归各位 */
    @get:org.junit.Rule
    val tmp = org.junit.rules.TemporaryFolder()

    @Test
    fun `a dump file with a registered dir builds from that dir with the card's tid`() {
        val game = tmpFile(tmp.newFolder("ns"), "JRC [0100B9C012706000].nsp")
        val registered = tmp.newFolder("registered")
        val (src, tid) = PortRunner.buildSource(game, registered.absolutePath, "0100B9C012706000")
        assertEquals(registered.absolutePath, src)
        assertEquals("0100B9C012706000", tid)
    }

    /** 存量迁移口径：没登记目录 → 父目录；没有卡 → 解文件名里的 [标题ID] */
    @Test
    fun `a dump file without a dir memory falls back to the parent and the filename tid`() {
        val dir = tmp.newFolder("migrated")
        val game = tmpFile(dir, "JRC [0100B9C012706000].nsp")
        val (src, tid) = PortRunner.buildSource(game, null, null)
        assertEquals(dir.absolutePath, src)
        assertEquals("0100B9C012706000", tid)
    }

    @Test
    fun `a stale registered dir falls back to the parent`() {
        val dir = tmp.newFolder("fallback")
        val game = tmpFile(dir, "game.nsp")
        val (src, tid) = PortRunner.buildSource(game, "/gone/dir", null)
        assertEquals(dir.absolutePath, src)
        assertEquals("", tid)   // 文件名没有 [标题ID] → 不指定款（上游默认规则）
    }

    /** NUP 与 Switch 2 源不进目录模型：NUP 文件与导出目录都保持现状（staging / 直传由旧路径分流），不指定款 */
    @Test
    fun `nup and switch2 sources keep the legacy shape`() {
        val nup = tmpFile(tmp.newFolder("nupdir"), "game.nup")
        assertEquals("" to "", PortRunner.buildSource(nup, "/registered", "0100000000000000"))
        val export = tmp.newFolder("export").also { d ->
            java.io.File(d, "base/exefs").apply { mkdirs() }.let { java.io.File(it, "main.npdm").writeText("x") }
        }
        assertEquals("" to "", PortRunner.buildSource(export, null, null))
    }

    private fun key(game: String = "/storage/FB9A-DC19/games/ns/game.xci", gameSize: Long = 100,
                    gameMtime: Long = 1, keys: String = "/files/build/prod.keys", keysSize: Long = 10,
                    keysMtime: Long = 1, tid: String = ""): String =
        PortRunner.inputKey(game, gameSize, gameMtime, keys, keysSize, keysMtime, tid)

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

    /** 指定款进键（on-device-builder-scan）：同目录两张卡是两个工作区身份；tid 空 = 键与旧版一致 */
    @Test
    fun `a wanted title id is part of the key`() {
        assertNotEquals(key(), key(tid = "0100B9C012706000"))
        assertNotEquals(key(tid = "0100B9C012706000"), key(tid = "0100000000010000"))
        assertEquals(key(), PortRunner.inputKey(
            game = "/storage/FB9A-DC19/games/ns/game.xci", gameSize = 100, gameMtime = 1,
            keys = "/files/build/prod.keys", keysSize = 10, keysMtime = 1))
        assertTrue(key(tid = "0100B9C012706000").endsWith("|tid=0100B9C012706000"))
    }

    /** resume key 只剩 game+keys 两元（prune-porter-residue 3.2）：键里没有 opt 段 */
    @Test
    fun `the key has no options section`() {
        assertFalse(key().contains("opt="))
    }
}
