package com.nx.android

import com.nx.android.data.Tar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.zip.GZIPInputStream

/**
 * The real payload (app/src/main/assets/payload.pkg): every entry lands — the ustar-prefix entries the
 * upstream reader dropped included (37 of them in this archive, all regular files).
 *
 * Opt-in (S2A_PAYLOAD_TEST=1): it unpacks 600+ MB and takes about a minute, so the normal loop is guarded by
 * the synthetic regressions in TarTest instead. The counts below are the archive's own census (a raw header
 * scan): 9926 regular files, 4 hardlinks (they land as copies), 792 symlinks.
 */
class PayloadUnpackTest {

    @Test
    fun theRealPayloadLandsWhole() {
        if (System.getenv("S2A_PAYLOAD_TEST").isNullOrEmpty()) return
        val pkg = File("src/main/assets/payload.pkg")
        if (!pkg.isFile) return
        val dir = Files.createTempDirectory("nx2a-payload").toFile()
        try {
            val rootfs = File(dir, "rootfs"); val tool = File(dir, "tool")
            val fonts = File(dir, "s2a-fonts")
            GZIPInputStream(pkg.inputStream()).use { gz ->
                Tar.unpack(gz, mapOf("rootfs" to rootfs, "tool" to tool, "s2a-fonts" to fonts))
            }
            // counted without following links: the rootfs merges /bin into /usr/bin with a symlink, and a
            // walk that follows it counts the tree twice
            var files = 0; var links = 0
            Files.walk(dir.toPath()).use { stream ->
                stream.forEach { p ->
                    if (Files.isSymbolicLink(p)) links++
                    else if (Files.isRegularFile(p, java.nio.file.LinkOption.NOFOLLOW_LINKS)) files++
                }
            }
            println("payload: $files files, $links symlinks")
            assertEquals("every file and hardlink landed", 9926 + 4, files)
            assertEquals("every symlink landed", 792, links)
            // a >100-char path (ustar prefix) landed whole, and the hardlinked perl kept its execute bit
            assertTrue("the mozilla CA certs are there",
                File(rootfs, "usr/share/ca-certificates/mozilla").listFiles()!!.size > 100)
            val perl = File(rootfs, "usr/bin/perl")
            assertTrue("perl is there", perl.isFile)
            assertTrue("perl keeps its execute bit", perl.canExecute())
            assertTrue(File(tool, "s2a/pack/oneclick/oneclick.sh").isFile)
            assertTrue(File(tool, "s2a/Binaries/Android/engine/engine.apk").isFile)
        } finally {
            dir.deleteRecursively()
        }
    }
}
