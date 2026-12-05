package com.nx.android.data

import com.nx.android.R
import com.nx.android.core.storage.AppPaths
import com.nx.android.domain.GameIdentity
import com.nx.android.domain.GameSource
import com.nx.android.domain.PortEvents
import com.nx.android.domain.environment.EnvironmentSetup
import com.nx.android.domain.environment.GuestProcessLauncher
import com.nx.android.domain.isSwitch2Source
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Runs the build and the doctor: the process handling that used to live in the activity, unchanged in its
 * behavior (one stream for stdout and stderr, the build's events by line, cancel stops the build and the
 * tools it started). Every run is one thread; the output goes to [onLine] from that thread.
 *
 * The build is the S2Arm one-click packaging (swap-port-runner-to-oneclick): `bash <tool>/s2a/pack/oneclick/
 * oneclick.sh <游戏源> --target android …`, started through the guest launcher (the loader + the guest
 * environment are the environment layer's own). The packaging's human output flows into the log as it is;
 * its machine-readable events (`--events`, the same JSON-per-line form the porter's `--progress json`
 * spoke) are tailed from their file into the same parser, so the stage, the progress and the result move
 * the port's state exactly as the porter's did.
 */
class PortRunner(
    private val environmentSetup: EnvironmentSetup,
    private val guestLauncher: GuestProcessLauncher,
    private val str: (Int, Array<out Any?>) -> String,
    private val statusFile: File? = null,
    private val paths: AppPaths? = null,
    private val inspector: com.nx.android.data.SourceInspector? = null,
    private val onLine: (String) -> Unit,
) {

    @Volatile private var cancelled = false
    @Volatile private var proc: Process? = null

    fun port(
        gameFile: String, keys: String,
        src: String = "", tid: String = "",
        onEnd: () -> Unit,
    ): Thread {
        // A file in a netdisk's folder is not there yet in its middle: the port would read it as a broken dump
        GameSource.cloudFolder(gameFile)?.let { onLine(s(R.string.runner_cloud_folder, it)) }
        val p = paths ?: return Thread {
            onLine("[RED] the one-click packaging needs the app's paths; this runner was built without them")
            onEnd()
        }.apply { start() }
        val source = File(gameFile)
        // 构建源（on-device-builder-source-scan）：src = 卡登记的源目录（空 = 单文件源照旧 staging）。
        // 指定了款（tid）时构建期**按款 staging**：只把该款的本体 / 更新 / DLC 软链进 build/src，
        // SRC 指向这个小目录——上游 oneclick 会对 SRC 里每个候选跑 find + inspect，目录直传会让
        // 每次构建付出整个库的识别成本（库越大建得越慢）；按款 staging 让构建耗时与库大小解耦
        // （清点吃识别缓存，未变文件不起进程）。tid 照旧传 --title-id 作双保险。
        //
        // ANR 修复（真机三条 data_app_anr 实证）：清点（gameFiles → inspect → readText 阻塞等
        // 进程输出）**不得在主线程跑**——onStartCommand 在主线程，原来在这里同步清点直接把主线程
        // 堵死。全部挪进下面的工作线程：主线程只做便宜的字符串/文件 stat 与起线程。
        val staged = src.isEmpty() && !source.isDirectory
        val insp = inspector
        val stagingDir = src.isNotEmpty() && tid.isNotEmpty() && insp != null
        val events = File(p.build, "oneclick.events.jsonl")
        // 一键出包自己的 result 事件（program / pack 键）从日志行里接走：它是两件套组装桥的输入
        var oneClickProgram = ""
        var oneClickPack = ""
        val sink: (String) -> Unit = { line ->
            if (line.trim().startsWith("{")) runCatching {
                val o = org.json.JSONObject(line.trim())
                if (o.optString("ev") == "result" && o.optString("program").isNotEmpty()) {
                    oneClickProgram = o.optString("program")
                    oneClickPack = o.optString("pack")
                }
            }.let {}
            onLine(line)
        }
        // 工作线程：按款清点（吃识别缓存，未变文件不起进程）→ 组命令行 → 交 start()（它自己再
        // 起执行线程跑进程与流）。onEnd 只报一次的语义由 start() 的 finally 保证。
        return Thread {
            val stagedFiles = if (stagingDir && !cancelled)
                insp!!.gameFiles(File(src), tid, File(keys)) { onLine(it) } else emptyList()
            val sourcePath = resolveSourcePath(src, tid, stagedFiles.size, p.buildSrc.absolutePath,
                gameFile, source.isDirectory)
            when {
                stagedFiles.isNotEmpty() -> onLine(s(R.string.runner_staged_files, stagedFiles.size))
                src.isNotEmpty() && tid.isNotEmpty() -> onLine(s(R.string.runner_staged_fallback))
            }
            val args = oneclickArgs(
                bash = p.bash.absolutePath,
                oneclick = File(p.tool, "s2a/pack/oneclick/oneclick.sh").absolutePath,
                source = sourcePath,
                keys = keys,
                fonts = p.fonts.absolutePath,
                out = p.buildOut.absolutePath,
                events = events.absolutePath,
                titleId = tid,
            )
            // 指定款时追加 tid 段：同目录两张卡是两个工作区身份（tid 空 = 键与旧版逐字节一致）
            val key = inputKey(
                game = gameFile, gameSize = source.length(), gameMtime = source.lastModified(),
                keys = keys, keysSize = File(keys).length(), keysMtime = File(keys).lastModified(),
                tid = tid,
            )
            start(args, { code -> afterOneClick(p, code, oneClickProgram, oneClickPack, gameFile, sink, onEnd) },
                events = events,
                prepare = { prepareInput(p, source, staged, stagedFiles, key, events) }, onLine = sink)
        }.apply {
            name = "port-prepare"
            start()
        }
    }

    /**
     * 一键出包结束后的第二棒（swap-delivery-to-two-piece）：跑载荷里的两件套组装桥
     * （tools/two_piece.py → 上游 adapter.deliver），把 program/pack 打成 .s2arm + .img。
     * 桥的终态 result 事件（{target, s2arm, img, …}）原样进状态机；桥失败不伪造成功——
     * 终态产物缺失，finish() 如实报 FAILED，原因在日志（人话，不静默）。
     */
    private fun afterOneClick(p: AppPaths, code: Int, program: String, pack: String,
                              gameFile: String, sink: (String) -> Unit, onEnd: () -> Unit) {
        if (cancelled || code != 0) { onEnd(); return }
        if (program.isEmpty() || pack.isEmpty()) {
            sink("[RED] 一键出包没报 program/pack 交付（两件套组装没有输入）")
            onEnd(); return
        }
        val args = listOf(p.python.absolutePath, File(p.tool, "tools/two_piece.py").absolutePath,
            "--tool", File(p.tool, "s2a").absolutePath,
            "--program", program, "--pack", pack,
            "--engine", File(p.tool, "s2a/Binaries/Android/engine").absolutePath,
            "--out", p.deliveryDir.absolutePath,
            "--name", File(gameFile).nameWithoutExtension)
        var lastLine = ""
        try {
            val driver = guestLauncher.guest(args)
            proc = driver
            driver.inputStream.bufferedReader().forEachLine { line ->
                lastLine = line
                if (PortEvents.parse(line)?.isTerminalResult == true) sink(line)
                else if (line.isNotBlank()) sink("  · $line")
            }
            val rc = runCatching { driver.waitFor() }.getOrDefault(-1)
            if (!cancelled && rc != 0) sink("[RED] 两件套组装失败（退出码 $rc）：${lastLine.take(300)}")
            if (!cancelled && rc == 0 && PortEvents.parse(lastLine)?.isTerminalResult != true) {
                sink("[RED] 两件套组装没报终态（退出码 0 但没有 result 行）：${lastLine.take(300)}")
            }
        } catch (e: Exception) {
            sink("[RED] 两件套组装起不来：${e.message}")
        } finally {
            proc = null
        }
        onEnd()
    }

    companion object {

        /**
         * The S2Arm guest self-check, run by the rootfs's own python (the doctor above). It prints one JSON
         * array of rows — the form the porter's doctor printed, so DoctorOutput/EnvCheck.rows read it
         * unchanged: python itself (3.13.x), the modules the packaging needs, the disk space where the
         * environment lives, the keys file (counted, never printed), the engine. The exit code says whether
         * the required rows passed. The keys path is argv[1]; argv[2] may override the disk need (GB).
         */
        private const val GUEST_DOCTOR = """
import json, os, shutil, sys

rows = []
def row(name, ok, detail, required=True):
    rows.append({"name": name, "ok": bool(ok), "detail": detail, "required": bool(required)})

v = sys.version.split()[0]
row("Python", v.startswith("3.13"), v)

missing = []
for m in ("lz4.block", "capstone", "numpy", "PIL", "zstandard"):
    try:
        __import__(m)
    except Exception:
        missing.append(m)
row("Python modules", not missing, "ok" if not missing else "missing: " + ", ".join(missing))

need = float(sys.argv[2]) if len(sys.argv) > 2 and sys.argv[2] else 2.0
free = shutil.disk_usage(os.environ.get("HOME", "/")).free / 1000 ** 3
row("Disk space", free >= need, "%.1f GB free, %.1f GB needed" % (free, need), required=False)

kp = sys.argv[1] if len(sys.argv) > 1 else ""
ok = False
detail = "not set"
if kp:
    try:
        with open(kp, "rb") as f:
            n = sum(1 for line in f if b"=" in line)
        ok = n > 0
        detail = "%d entries" % n if ok else "no keys in the file"
    except Exception as e:
        detail = "unreadable: %s" % e
row("prod.keys", ok, detail, required=False)

eng = os.environ.get("S2A_ANDROID_ENGINE", "")
apk = os.path.join(eng, "universal-unsigned.apk") if eng else ""
identity = os.path.join(eng, "identity.json") if eng else ""
ok = bool(apk) and os.path.isfile(apk) and os.path.isfile(identity)
row("S2Arm engine", ok, eng if eng else "not set")

print(json.dumps(rows))
sys.exit(0 if all(r["ok"] or not r["required"] for r in rows) else 1)
"""

        /**
         * The one-click packaging's command line: pure, so the test can check it on the JVM.
         *
         * `bash <oneclick.sh> <游戏源> --target android --keys … --fonts … --out … --events …`（旧
         * BuildRunner 的口径）：游戏源是装着本体 / 更新 / DLC 的文件夹，keys 是 App 自己留存的那份，
         * 输出根在共享存储上（产物落在 android-releases/<uuid>/），事件文件由 runner 尾随读回。
         * 内存预算不在命令行上：S2A_MEM_TOTAL_GB / S2A_MEM_AVAIL_MB 由 guest 启动器的环境注入
         * （guestEnv 的既有口径）。
         *
         * 指定款（on-device-builder-source-scan）：目录里有不止一个本体时追加
         * `--title-id <程序号>`——上游 source_pick 的 S2A_WANT_TID 通道就在这个参数上
         * （oneclick.sh 用 `S2A_WANT_TID=$WANT_TID` 内联赋值调 source_pick.py，进程环境被它
         * 覆盖，命令行是唯一有效通道；上游注释：「启动器按游戏号总会给」）。不带 = 旧格式
         * 逐字节一致（存量调用与测试不漂移）。
         */
        fun oneclickArgs(bash: String, oneclick: String, source: String, keys: String, fonts: String,
                         out: String, events: String, titleId: String = ""): List<String> {
            val args = listOf(bash, oneclick, source, "--target", "android",
                "--keys", keys, "--fonts", fonts, "--out", out, "--events", events)
            return if (titleId.isEmpty()) args else args + listOf("--title-id", titleId)
        }

        /**
         * The source folder the packaging gets: it wants a folder of source packages (the base game and
         * its updates / DLC together), so a picked game FILE goes as the app's staging folder — the file
         * itself is linked into it (no copy; the guest reads the card through the link) — and a picked
         * folder goes as it is.
         */
        fun oneclickSource(gameFile: String, isDirectory: Boolean, buildSrc: String): String =
            if (isDirectory) gameFile else buildSrc

        /**
         * 构建源落点（纯函数，on-device-builder-source-scan 按款 staging）：按款清点成了 → SRC =
         * staging 小目录（构建耗时与库大小解耦）；清点没成（目录挪走 / 该款不在）→ 回退源目录 +
         * tid，上游报红说真话；无目录 = Switch 2 导出目录直传 / 旧单文件 staging（NUP）。
         */
        fun resolveSourcePath(dir: String, tid: String, stagedCount: Int, buildSrc: String,
                              gameFile: String, isDirectory: Boolean): String = when {
            stagedCount > 0 -> buildSrc
            dir.isNotEmpty() -> dir
            else -> oneclickSource(gameFile, isDirectory, buildSrc)
        }

        /**
         * 构建源解析（on-device-builder-source-scan）：目标 + 卡的源目录记忆 →
         * (SRC 传 oneclick 的第一参，空 = 单文件 staging；--title-id，空 = 不指定款)。
         *
         * - Switch 2 源（NUP 文件 / 导出目录）：上游在认包之前另有通道（ns2_nup / ns2_dump），
         *   维持现状——NUP 文件走 staging，导出目录直传；不指定款。
         * - 目录：直传（防御分支；现流程的卡登记的是基文件，目标不会是目录）。
         * - NUP 文件：staging（上游 SRC 目录「恰有一个 .nup」的路由要经它）。
         * - 其余（.nsp/.xci/.nsz/.xcz 文件）：卡登记过源目录就用登记的（不在了回退父目录，
         *   与存量迁移同一口径），否则父目录；款 = 卡的 title ID，没有就解文件名里的
         *   [标题ID]（无 [标题ID] 不指定 → 上游按默认规则挑，多款目录报红列候选）。
         */
        fun buildSource(target: File, refDir: String?, titleId: String?): Pair<String, String> {
            if (isSwitch2Source(target)) return "" to ""
            if (target.isDirectory) return target.absolutePath to titleId.orEmpty()
            if (target.isFile && target.name.endsWith(".nup", ignoreCase = true)) return "" to ""
            val src = refDir?.takeIf { File(it).isDirectory }
                ?: target.absoluteFile.parentFile?.takeIf { it.isDirectory }?.absolutePath.orEmpty()
            val tid = titleId ?: GameIdentity.titleIdIn(target.name) ?: ""
            return src to tid
        }

        /**
         * The input's identity for the keyed resume: the same game (path + size + mtime) and the same
         * keys mean the workspace stays and the pipeline's own caches (the unpack key, the per-stage
         * stamps) resume the build where it stopped; anything changed is a new key — the workspace is
         * wiped and the build starts from scratch. Two elements only (prune-porter-residue 3.2): the
         * game source and the keys content — the one-click command line takes nothing else.
         * 指定款时追加 tid 段（on-device-builder-source-scan）：tid 空 = 键格式与旧版一致。
         */
        fun inputKey(game: String, gameSize: Long, gameMtime: Long,
                     keys: String, keysSize: Long, keysMtime: Long, tid: String = ""): String {
            val base = "game=$game:$gameSize:$gameMtime|keys=$keys:$keysSize:$keysMtime"
            return if (tid.isEmpty()) base else "$base|tid=$tid"
        }
    }

    /**
     * The workspace ready for the one-click packaging: the source files linked into the staging folder
     * (the guest reads the card through the links, nothing is copied) — a single file for the legacy
     * single-file source ([stage]), or the per-game file list for the per-game staging ([stagedFiles];
     * on-device-builder-source-scan: SRC is the small staging dir, so the build never re-inspects the
     * whole library) — and — when the input key is not the last build's — the workspace wiped so the
     * new input starts from scratch. Delivered two-piece sets (delivery/) are never wiped: they are the
     * artifacts a failed delivery retries from. The key is written last: a build cut short before the
     * packaging started is wiped again, not resumed on a half-staged input.
     */
    private fun prepareInput(p: AppPaths, source: File, stage: Boolean, stagedFiles: List<File>,
                             key: String, events: File) {
        val keyFile = File(p.build, "input.key")
        val same = keyFile.isFile && keyFile.readText().trim() == key
        if (same) {
            onLine(s(R.string.runner_resume))
        } else {
            onLine(s(R.string.runner_fresh_workspace))
            p.buildOut.listFiles()?.forEach { if (it.name != "delivery") deleteTree(it) }
            p.buildSrc.listFiles()?.forEach { deleteTree(it) }
        }
        p.buildSrc.mkdirs(); p.buildOut.mkdirs()
        when {
            stagedFiles.isNotEmpty() -> for (f in stagedFiles) link(p, f)
            stage -> link(p, source)
            else -> Unit   // 目录源直传，不进 staging
        }
        events.delete()   // the packaging truncates it at start; a stale one must never pose as this run's
        keyFile.writeText(key)
    }

    /** Links one source file into the staging folder under its own name (collisions get a numeric prefix). */
    private fun link(p: AppPaths, f: File) {
        var name = f.name
        var link = File(p.buildSrc, name)
        var i = 2
        while (link.exists() && runCatching { Files.readSymbolicLink(link.toPath()) }.getOrNull() != f.toPath()) {
            name = "$i-${f.name}"
            link = File(p.buildSrc, name)
            i++
        }
        if (runCatching { Files.readSymbolicLink(link.toPath()) }.getOrNull() != f.toPath()) {
            link.delete()   // File.delete removes the link itself, never the target
            Files.createSymbolicLink(link.toPath(), f.toPath())
        }
    }

    /** Deletes a workspace entry without ever following a symlink (a source link points at the player's card). */
    private fun deleteTree(f: File) {
        if (Files.isSymbolicLink(f.toPath())) f.delete() else f.deleteRecursively()
    }

    /**
     * The tools check: the interpreter paths first (the packaging would otherwise report its tools missing from
     * the saved setting), then the S2Arm guest self-check (swap-guest-env-to-s2arm): the rootfs's own python
     * reports the rows — its version, the modules the packaging needs, the disk space, the keys file, the
     * engine — as one JSON array, the form DoctorOutput reads ([json] is kept from the porter's doctor; the
     * S2Arm check always answers in that one form, the only one the readers parse).
     */
    fun doctor(keys: String, json: Boolean, onEnd: () -> Unit): Thread {
        val py = guestLauncher.guestEnv()["S2A_PY"]
        val t = Thread {
            try {
                onLine(s(R.string.runner_checking_tools))
                environmentSetup.patchInterpreters()
                onLine(s(R.string.runner_interpreter_patched))
            } catch (e: Exception) {
                onLine(s(R.string.runner_interpreter_patch_failed, e.message))
            }
            if (py == null) {
                onLine("[RED] the environment has no guest python (S2A_PY is not set)")
                onEnd()
                return@Thread
            }
            start(listOf(py, "-c", GUEST_DOCTOR, keys.trim()), { onEnd() })
        }
        t.start()
        return t
    }

    /**
     * One run of a guest program.
     *
     * The caller hears about the end exactly once: [onEnd] is called with the exit code (the program's own
     * code; -1 when the run did not get that far - it failed, or it never started). The end is told in the
     * finally, so it is told on every path: a run that failed is told as a failure, not as a success.
     *
     * [prepare] runs on this thread before the program starts (the workspace staging: file IO that must not
     * sit on the caller's thread). [events] is the one-click packaging's event file: it is tailed into
     * [onLine] while the program runs and drained once more before the end is told, so the result event is
     * always in before the state settles.
     */
    private fun start(args: List<String>, onEnd: (Int) -> Unit, extra: Map<String, String> = emptyMap(),
                      events: File? = null, prepare: (() -> Unit)? = null,
                      onLine: (String) -> Unit = this.onLine): Thread {
        val t = Thread {
            var code = -1
            val sink = onLine
            var tailer: Thread? = null
            val tailStop = AtomicBoolean(false)
            try {
                if (cancelled) return@Thread
                prepare?.invoke()
                if (cancelled) return@Thread
                val p = guestLauncher.guest(args, extra = extra)
                proc = p
                if (cancelled) {
                    p.destroyForcibly()
                    return@Thread
                }
                if (events != null) tailer = tailEvents(events, tailStop, sink)
                var lastError = ""
                p.inputStream.bufferedReader().forEachLine { line ->
                    if (line.contains("🔴")) lastError = line   // the packaging's die() marker
                    sink(line)
                }
                code = runCatching { p.waitFor() }.getOrDefault(-1)
                // The failure is not silent: the packaging's own error line is repeated as the last word,
                // so the build page's log tail says why it stopped, not only that it stopped.
                if (code != 0) sink(if (lastError.isNotEmpty()) "[RED] $lastError" else exitLine(code))
                statusFile?.let { writeStatus(it, code) }
            } catch (e: Exception) {
                sink("[RED] ${e.message}")
            } finally {
                tailStop.set(true)
                try { tailer?.join(3000) } catch (e: InterruptedException) { }
                proc = null
                onEnd(code)
            }
        }
        t.start()
        return t
    }

    /**
     * The one-click packaging's event file (`--events`): one JSON object per line, the form the porter's
     * `--progress json` spoke (stage / stage_end / progress / say / result), so the lines feed the parser
     * the porter's events did. The `say` lines are left out: the packaging's human output already carries
     * every one of them, and the log would show each line twice.
     */
    private fun tailEvents(file: File, stop: AtomicBoolean, onLine: (String) -> Unit): Thread {
        val t = Thread {
            var offset = 0L
            val pending = StringBuilder()
            while (true) {
                try {
                    if (file.isFile) {
                        val len = file.length()
                        if (len < offset) { offset = 0; pending.setLength(0) }   // truncated: a fresh run's file
                        if (len > offset) {
                            RandomAccessFile(file, "r").use { raf ->
                                raf.seek(offset)
                                val bytes = ByteArray((len - offset).toInt())
                                raf.readFully(bytes)
                                offset = len
                                pending.append(String(bytes, Charsets.UTF_8))
                            }
                            var nl = pending.indexOf("\n")
                            while (nl >= 0) {
                                val line = pending.substring(0, nl).trim()
                                pending.delete(0, nl + 1)
                                if (line.isNotEmpty() && PortEvents.parse(line)?.kind != "say") onLine(line)
                                nl = pending.indexOf("\n")
                            }
                        }
                    }
                } catch (e: Exception) {
                    // the file is mid-write; the next poll reads it whole
                }
                if (stop.get()) break
                try { Thread.sleep(300) } catch (e: InterruptedException) { break }
            }
        }
        t.start()
        return t
    }

    /**
     * How the run ended: the exit code, or the signal that killed it (the system takes the memory when a port
     * grows too big; the JDK reports such a process as 128 + the signal).
     */
    private fun exitLine(code: Int): String {
        val sig = signal(code)
        return if (sig != 0) s(R.string.runner_killed, sig) else s(R.string.runner_exit_code, code)
    }

    /** One of the app's own strings: its id and the arguments it takes */
    private fun s(id: Int, vararg args: Any?): String = str(id, args)

    /** The signal that killed the process, 0 when it ended on its own */
    private fun signal(code: Int): Int = if (code in 129..255) code - 128 else 0

    /**
     * The run's end, in a file: the log bundle takes it, so a port the system killed says so (the porter itself
     * had no chance to write anything).
     */
    private fun writeStatus(file: File, code: Int) {
        try {
            file.parentFile?.mkdirs()
            val sig = signal(code)
            val what = if (sig != 0) "killed by signal $sig" else "exit code $code"
            file.writeText("port: $what\ntime: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())}\n")
        } catch (e: Exception) {
        }
    }

    /**
     * Stops the build and the tools it started (they are the app's own processes, stopped one by one).
     *
     * The one-click packaging's tree is bash (the script) → the stage's python → the unpacker / the engine's
     * tools: every one of them lives under the app's own folder (the rootfs, the tool tree), so the folder's
     * path in a command line is the surest mark of the tree — a script started by name still carries its
     * arguments' paths. The older per-program marks stay for the runs that have no paths (the doctor).
     */
    fun cancel() {
        cancelled = true
        try { proc?.destroyForcibly() } catch (e: Exception) {
        }
        proc = null
        val me = android.os.Process.myPid()
        val home = paths?.files?.absolutePath
        for (d in File("/proc").listFiles() ?: return) {
            if (!d.name.all { it.isDigit() }) continue
            val pid = d.name.toLong()
            if (pid == me.toLong()) continue
            try {
                val cmd = File(d, "cmdline").readText()
                if (cmd.contains("python3.13") || cmd.contains("dotnet") || cmd.contains("ld-linux") ||
                    cmd.contains("clang") || cmd.contains("nx_extract") || cmd.contains("nx_unpack") ||
                    cmd.contains("oneclick") || (home != null && cmd.contains(home))
                ) {
                    android.os.Process.killProcess(pid.toInt())
                }
            } catch (e: Exception) {
            }
        }
    }
}
