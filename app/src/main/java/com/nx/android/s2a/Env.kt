package com.nx.android.s2a

import android.content.Context
import android.os.StatFs
import android.util.Log
import java.io.File
import java.io.IOException
import java.util.zip.GZIPInputStream
import org.json.JSONObject

/**
 * The environment the S2Arm packaging runs in (adapted from nx2android's Env).
 *
 * The app is a shell: it unpacks the environment (the rootfs, the tool tree, the prebuilt engine and the
 * fonts) into its files folder, and runs the S2Arm one-click packaging inside it. The guest programs are
 * Linux binaries: Android has no /lib and the guest is not a chroot, so they are started through the
 * rootfs's dynamic loader, and the programs the packaging starts itself (python, the .NET runtime, the
 * rewriter) get their interpreter path rewritten to the app's own rootfs.
 *
 * This is the live mechanism behind the app's environment interfaces: data/Env.kt adapts it to
 * domain/environment (swap-guest-env-to-s2arm).
 */
class Env(private val ctx: Context, private val paths: AppPaths) {

    companion object {
        const val TAG = "S2aEnv"
        private const val PAYLOAD_ASSET = "payload.pkg"
        private const val PAYLOAD_STAMP_ASSET = "payload-stamp"
        private const val PAYLOAD_STAMP_FILE = ".s2a-payload"
        private const val MANIFEST_ASSET = "manifest.json"
        private const val SPACE_MARGIN = 64L * 1024 * 1024
    }

    /** The environment is ready when the rootfs, the tool tree and the engine are there */
    val ready: Boolean
        get() = paths.python.exists() && paths.bash.exists() &&
            File(paths.tool, "s2a/pack/oneclick/oneclick.sh").isFile &&
            File(paths.engine, "universal-unsigned.apk").isFile &&
            File(paths.engine, "identity.json").isFile

    var lastCheck: String = ""
        private set

    /** The environment every guest program gets */
    fun guestEnv(): MutableMap<String, String> {
        paths.home.mkdirs(); paths.tmp.mkdirs()
        return mutableMapOf(
            "PATH" to "${paths.tool}/bin:${paths.rootfs}/usr/bin:/system/bin",
            "HOME" to paths.home.absolutePath,
            "TMPDIR" to paths.tmp.absolutePath,
            "PYTHONPATH" to "${paths.tool}/pylibs",
            "LD_LIBRARY_PATH" to "${paths.rootfs}/usr/lib/aarch64-linux-gnu:${paths.rootfs}/usr/lib",
            // the rootfs perl's @INC is absolute (broken without a chroot): point it at the rootfs's
            // own module dirs, plus the Digest::SHA we ship (shasum needs it)
            "PERL5LIB" to "${paths.tool}/perl5:${paths.rootfs}/usr/lib/aarch64-linux-gnu/perl-base:${paths.rootfs}/usr/share/perl5",
            // The CA bundle the payload carries: the guest is not a chroot, so OpenSSL's built-in CA path
            // names the phone's own files, not the rootfs's.
            "SSL_CERT_FILE" to "${paths.rootfs}/etc/ssl/certs/ca-certificates.crt",
            "DOTNET_ROOT" to "${paths.tool}/toolchain/dotnet",
            "PYTHONUNBUFFERED" to "1",
            "PYTHONIOENCODING" to "utf-8",
            "DOTNET_SYSTEM_GLOBALIZATION_INVARIANT" to "1",
            "DOTNET_EnableWriteXorExecute" to "0",
            "DOTNET_CLI_TELEMETRY_OPTOUT" to "1",
            "DOTNET_SKIP_FIRST_TIME_EXPERIENCE" to "1",
            // the S2Arm packaging's inputs
            "S2A_PY" to paths.python.absolutePath,
            "S2A_PYTHON" to paths.python.absolutePath,
            "S2A_ANDROID_ENGINE" to paths.engine.absolutePath,
            "S2A_NX_UNPACK" to paths.nxUnpack.absolutePath,
            // the launcher's prebuilt tools (romfs_index, tzdata): no dotnet build / make in the guest
            "S2A_PREBUILT_TOOLS" to "${paths.tool}/s2a/Binaries/Prepare",
            // the direct-shader translation library (glibc, prebuilt in the payload; on-device-offline-shaders
            // P1): stage_direct.sh / direct_lib.py take DSX_LIB over building graphics/dsx in the guest
            "DSX_LIB" to "${paths.tool}/s2a/Binaries/Prepare/dsh_vklib/libdsx.so",
            // the guest cannot read the host's memory size the macOS way (sysctl hw.memsize);
            // /proc/meminfo works, and this is the sanctioned override (tools/cores.sh)
            "S2A_MEM_TOTAL_GB" to run {
                val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
                val mi = android.app.ActivityManager.MemoryInfo()
                am.getMemoryInfo(mi)
                (mi.totalMem / (1L shl 30)).toString()
            },
            // the guest cannot read MemAvailable the macOS way either; cores.sh takes this override
            "S2A_MEM_AVAIL_MB" to run {
                val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
                val mi = android.app.ActivityManager.MemoryInfo()
                am.getMemoryInfo(mi)
                (mi.availMem / (1L shl 20)).toString()
            },
        )
    }

    /** Starts a guest program through the rootfs's loader: [cmd] is the program and its arguments. */
    @Synchronized
    fun guestRun(vararg cmd: String, cwd: File = paths.tool, extra: Map<String, String> = emptyMap()): Process {
        check(ready) { "The environment is not ready. Prepare it and retry." }
        val full = mutableListOf(paths.loader.absolutePath)
        full.addAll(cmd)
        return startGuest(full, cwd, extra)
    }

    /**
     * Starts a guest program directly, the way oneclick's bash starts its own children: no loader
     * prefix on argv[0]. For native ELFs whose PT_INTERP the patch chain already rewrote to this
     * rootfs's loader (nx_unpack --inspect); the loader prefix would also run them, but the direct
     * form is the guest's own canonical one — same shape, nothing to diverge. Streams stay separate
     * (a recognizer prints its JSON to stdout and its diagnostics to stderr; merging would corrupt
     * the JSON — the upstream runner reads them apart the same way).
     */
    @Synchronized
    fun guestRunDirect(vararg cmd: String, cwd: File = paths.tool, extra: Map<String, String> = emptyMap()): Process {
        check(ready) { "The environment is not ready. Prepare it and retry." }
        val pb = ProcessBuilder(cmd.toList()).directory(cwd)
        pb.environment().putAll(guestEnv())
        pb.environment().putAll(extra)
        return pb.start()
    }

    private fun startGuest(full: List<String>, cwd: File, extra: Map<String, String>): Process {
        val pb = ProcessBuilder(full).directory(cwd)
        pb.redirectErrorStream(true)
        pb.environment().putAll(guestEnv())
        pb.environment().putAll(extra)
        return pb.start()
    }

    // ---- the environment: one archive, one stamp ----------------------------------------------------------------

    /** The stamp the app's archive carries (empty when the app carries no environment): the environment
     * pages show it next to the phone's own stamp. */
    fun payloadStamp(): String = try {
        ctx.assets.open(PAYLOAD_STAMP_ASSET).use { it.readBytes().toString(Charsets.UTF_8).trim() }
    } catch (e: Exception) {
        ""
    }

    /** The stamp the environment on this phone was built with. */
    fun storedPayloadStamp(): String {
        val mark = File(paths.files, PAYLOAD_STAMP_FILE)
        return if (mark.isFile) mark.readText().trim() else ""
    }

    private fun storePayloadStamp(stamp: String) {
        runCatching { File(paths.files, PAYLOAD_STAMP_FILE).writeText(stamp) }
    }

    /** Whether the environment has to be built: the app carries one and the phone's stamp differs
     * (a missing environment on first install counts — this app has no separate setup flow). */
    fun needsRebuild(): Boolean {
        val want = payloadStamp()
        return want.isNotEmpty() && want != storedPayloadStamp()
    }

    /**
     * Builds the environment again, with the archive the app carries. The old tree goes first and the stamp
     * is written last: a build that was cut short is done again at the next start. Only the environment is
     * written: the build workspace (files/build) is never touched.
     */
    fun rebuild(onProgress: (Int) -> Unit) {
        val want = payloadStamp()
        if (want.isEmpty()) return
        checkSpace()
        Log.i(TAG, "the environment is built again: $want")
        for (dir in EnvPayload.replaced(paths)) dir.deleteRecursively()
    for (dir in EnvPayload.legacy(paths)) dir.deleteRecursively()   // 旧布局的顶层孤儿（如 s2a-engine），新布局不再产出
        val bytes = payloadBytes()
        val total = if (bytes > 0) bytes else 1L
        ctx.assets.open(PAYLOAD_ASSET).use { raw ->
            GZIPInputStream(raw).use { gz ->
                Tar.unpack(gz, EnvPayload.roots(paths)) { written ->
                    onProgress(((written * 100) / total).toInt().coerceIn(0, 99))
                }
            }
        }
        onProgress(99)
        fixGlobalization()
        patchInterpreters()
        guestFix()
        check()
        storePayloadStamp(want)
        onProgress(100)
        Log.i(TAG, "the environment is built")
    }

    /** How much space the environment needs on the phone: the archive's own size, unpacked. */
    fun payloadBytes(): Long = try {
        ctx.assets.open(MANIFEST_ASSET).use { raw ->
            JSONObject(raw.readBytes().toString(Charsets.UTF_8)).optLong("payload_bytes", 0L)
        }
    } catch (e: Exception) {
        0L
    }

    /**
     * The space the environment needs: it is checked before the old tree goes, so the player is told what is
     * missing instead of getting a half-built environment. The failure is a [SpaceShortage]: the UI says it
     * in the player's words (how much is needed, how much is free, what to clear).
     */
    private fun checkSpace() {
        val bytes = payloadBytes()
        if (bytes <= 0) return
        val free = try {
            StatFs(paths.files.absolutePath).availableBytes
        } catch (e: Exception) {
            return
        }
        if (free < bytes + SPACE_MARGIN) {
            throw SpaceShortage(bytes / 1024 / 1024, free / 1024 / 1024)
        }
    }

    /** Runs a guest program to see that the environment works. */
    private fun check() {
        val p = guestRun(paths.python.absolutePath, "-c",
            "import sys, lz4.block, capstone, numpy, PIL, zstandard; " +
                "print('guest ok', sys.version.split()[0])")
        val out = p.inputStream.bufferedReader().readText()
        p.waitFor()
        if (p.exitValue() != 0 || !out.contains("guest ok")) {
            throw IOException("the guest does not run (exit ${p.exitValue()}): ${out.trim().take(400)}")
        }
        lastCheck = out.trim()
        Log.i(TAG, "check: ${out.trim()}")
    }

    /**
     * Rewrites the interpreter of the programs that are started directly (python, the .NET runtime, the
     * rewriter, nx_unpack): Android has no /lib, and the rootfs the payload carries was built for another
     * app's path. Idempotent (patch_interp.py leaves an already-patched file alone), so the doctor runs it
     * before its own check. Binaries/Prepare is walked recursively, so the rewriter under it
     * (Binaries/Prepare/rewriter/s2a-rewrite) is covered by the directory target.
     */
    fun patchInterpreters() {
        val script = File(paths.tool, "tools/patch_interp.py")
        if (!script.exists()) throw IOException("The interpreter patch tool is missing")
        val targets = listOf(
            File(paths.tool, "toolchain"), File(paths.rootfs, "usr/bin"), File(paths.rootfs, "usr/sbin"),
            File(paths.tool, "nx_unpack"),
            File(paths.tool, "s2a/Binaries/Prepare"),   // the launcher's prebuilt tools (romfs_index, the rewriter)
        ).filter { it.exists() }
        for (t in targets) {
            val pb = ProcessBuilder(paths.loader.absolutePath, paths.python.absolutePath,
                script.absolutePath, t.absolutePath, paths.interpPath)
            pb.directory(paths.tool)
            pb.redirectErrorStream(true)
            pb.environment().putAll(guestEnv())
            val p = pb.start()
            val out = p.inputStream.bufferedReader().readText()
            val code = p.waitFor()
            if (code != 0) throw IOException("Interpreter patch failed for ${t.name}: exit $code ${out.take(200)}")
            Log.i(TAG, "patch ${t.name}: exit $code")
        }
    }

    /** Absolute symlinks and shebangs in the rootfs point at paths that only exist in a chroot;
     * rewrite them to the rootfs's own files (guest_fix.py, after the interpreters are patched).
     * A fix that fails fails the whole build: the environment must not pass sick. */
    private fun guestFix() {
        val script = File(paths.tool, "tools/guest_fix.py")
        if (!script.exists()) throw IOException("The guest fix tool is missing")
        val p = guestRun(paths.python.absolutePath, script.absolutePath,
            paths.rootfs.absolutePath, paths.tool.absolutePath)
        val out = p.inputStream.bufferedReader().readText()
        val code = p.waitFor()
        if (code != 0) throw IOException("Guest fix failed: exit $code ${out.trim().take(200)}")
        Log.i(TAG, "guest fix: ${out.trim()}")
    }

    /** The .NET runtime stops itself without ICU (the rootfs has none): declare the invariant mode. */
    private fun fixGlobalization() {
        val script = File(paths.tool, "tools/fix_globalization.py")
        val sdk = File(paths.tool, "toolchain/dotnet")
        if (!script.exists() || !sdk.isDirectory) return
        try {
            val p = guestRun(paths.python.absolutePath, script.absolutePath, sdk.absolutePath)
            p.inputStream.bufferedReader().readText()
            p.waitFor()
        } catch (e: Exception) {
            Log.e(TAG, "globalization: ${e.message}")
        }
    }
}

/**
 * The space check's failure: how much the environment needs and how much is free. A type of its own (not a
 * bare message) so the UI can say it in the player's words — how much is needed, how much is free, what to
 * clear — instead of showing a developer string.
 */
class SpaceShortage(val needMB: Long, val freeMB: Long) :
    IOException("Not enough space: the environment needs $needMB MB, $freeMB MB are free")
