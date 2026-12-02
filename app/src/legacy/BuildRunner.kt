package com.s2a.builder

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The one page's state and work: copy the inputs, run the S2Arm one-click packaging, show the result. */
class BuildRunner(
    private val ctx: Context,
    private val paths: AppPaths,
    private val env: Env,
) {
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main +
        kotlinx.coroutines.SupervisorJob())

    enum class Phase { IDLE, RUNNING, DONE, FAILED }

    var phase by mutableStateOf(Phase.IDLE); private set
    var stage by mutableStateOf(""); private set
    var log by mutableStateOf(""); private set
    var gameName by mutableStateOf(""); private set
    var keysName by mutableStateOf(""); private set
    var gameDirect by mutableStateOf(false); private set
    var storageGranted by mutableStateOf(android.os.Environment.isExternalStorageManager()); private set
    var apk by mutableStateOf<File?>(null); private set
    var resources by mutableStateOf<File?>(null); private set
    var error by mutableStateOf(""); private set

    private var gameUri: Uri? = null
    private var keysUri: Uri? = null
    private var gamePath: File? = null

    /** Re-read the all-files grant (the page calls it on resume: the player may have just granted it). */
    fun refreshStorage() {
        storageGranted = android.os.Environment.isExternalStorageManager()
        gamePath = gameUri?.let { if (storageGranted) directPath(it) else null }
        gameDirect = gamePath != null
    }

    /** content://…/document/primary%3ADownload%2Fx.nsp -> /storage/emulated/0/Download/x.nsp (null when not a file path) */
    private fun directPath(uri: Uri): File? = runCatching {
        val id = android.provider.DocumentsContract.getDocumentId(uri) ?: return null
        val volume = id.substringBefore(':', "")
        val rel = id.substringAfter(':', "")
        if (rel.isEmpty()) return null
        val base = if (volume == "primary") "/storage/emulated/0" else "/storage/$volume"
        File(base, rel).takeIf { it.isFile }
    }.getOrNull()

    private val prefs = ctx.getSharedPreferences("build", Context.MODE_PRIVATE)

    init {
        // the keys are the same every build: restore the last pick (the permission is persistable)
        prefs.getString("keys_uri", null)?.let { s ->
            val uri = Uri.parse(s)
            val ok = ctx.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
            if (ok) {
                keysUri = uri; keysName = displayName(uri)
            } else {
                prefs.edit().remove("keys_uri").apply()
            }
        }
    }

    /** The environment failed to build: the page shows it as a failed build. */
    fun failEnv(e: Exception) {
        error = "环境准备失败：${e.message ?: e}"
        phase = Phase.FAILED
    }

    fun pickGame(uri: Uri) {
        gameUri = uri; gameName = displayName(uri)
        gamePath = if (storageGranted) directPath(uri) else null
        gameDirect = gamePath != null
        phase = Phase.IDLE; error = ""; apk = null; resources = null
    }

    fun pickKeys(uri: Uri) {
        runCatching {
            ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        keysUri = uri; keysName = displayName(uri)
        prefs.edit().putString("keys_uri", uri.toString()).apply()
    }

    private fun displayName(uri: Uri): String = try {
        ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
            val i = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
            if (i >= 0 && c.moveToFirst()) c.getString(i) else uri.lastPathSegment ?: "?"
        } ?: (uri.lastPathSegment ?: "?")
    } catch (e: Exception) {
        uri.lastPathSegment ?: "?"
    }

    fun start() {
        val game = gameUri ?: return
        val keys = keysUri ?: return
        if (phase == Phase.RUNNING) return
        phase = Phase.RUNNING; stage = "准备输入"; log = ""; error = ""; apk = null; resources = null
        scope.launch(Dispatchers.IO) {
            try {
                runBuild(game, keys)
            } catch (e: Exception) {
                Log.e(TAG, "build failed", e)
                withContext(Dispatchers.Main) {
                    error = e.message ?: e.toString()
                    phase = Phase.FAILED
                }
            }
        }
    }

    /** Wipe the workspace and rebuild from scratch (the button for a suspected-poisoned cache). */
    fun startClean() {
        paths.buildOut.deleteRecursively()
        paths.buildSrc.deleteRecursively()
        prefs.edit().remove("input_key").apply()
        start()
    }

    /** The input's identity: same game (path+size+mtime, or name for a copied pick) means the
     * pipeline's own caches (unpack, stage stamps) are reused and a failed build resumes. */
    private fun inputKey(): String {
        val f = gamePath
        return if (f != null) "file:${f.absolutePath}:${f.length()}:${f.lastModified()}"
        else "copy:${gameUri?.let { displayName(it) }}"
    }

    private suspend fun runBuild(game: Uri, keys: Uri) {
        // 1. the inputs: oneclick wants a folder of source packages and the keys file.
        //    With the all-files grant the picked game is linked in place (no copy); otherwise copied.
        //    The workspace is kept when the input is unchanged: the pipeline's own caches make a
        //    failed build resume where it stopped (unpack key, per-stage stamps).
        val direct = gamePath
        val key = inputKey()
        val sameInput = prefs.getString("input_key", null) == key
        if (!sameInput) {
            withContext(Dispatchers.Main) { stage = "输入变了，清空工作区" }
            paths.buildOut.deleteRecursively()
            paths.buildSrc.deleteRecursively()
        }
        withContext(Dispatchers.Main) {
            stage = if (sameInput) "续跑（沿用上次进度）" else if (direct != null) "链接游戏文件（免拷贝）" else "拷贝游戏文件"
        }
        paths.buildSrc.mkdirs(); paths.buildOut.mkdirs()
        if (direct != null) {
            val link = File(paths.buildSrc, direct.name)
            if (!link.exists()) Files.createSymbolicLink(link.toPath(), direct.toPath())
        } else {
            val gameFile = File(paths.buildSrc, displayName(game).ifBlank { "game.xci" })
            val srcSize = ctx.contentResolver.openAssetFileDescriptor(game, "r")?.use { it.length } ?: -1L
            if (!gameFile.isFile || (srcSize > 0 && gameFile.length() != srcSize)) {
                ctx.contentResolver.openInputStream(game)!!.use { input -> gameFile.outputStream().use { input.copyTo(it) } }
            }
        }
        ctx.contentResolver.openInputStream(keys)!!.use { input -> paths.buildKeys.outputStream().use { input.copyTo(it) } }
        prefs.edit().putString("input_key", key).apply()

        // 2. the one-click packaging, in the guest
        withContext(Dispatchers.Main) { stage = "出包中" }
        val oneclick = File(paths.tool, "s2a/pack/oneclick/oneclick.sh")
        val p = env.guestRun(
            paths.bash.absolutePath, oneclick.absolutePath, paths.buildSrc.absolutePath,
            "--target", "android",
            "--keys", paths.buildKeys.absolutePath,
            "--fonts", paths.fonts.absolutePath,
            "--out", paths.buildOut.absolutePath,
            cwd = File(paths.tool, "s2a"),
        )
        val tail = ArrayDeque<String>()
        p.inputStream.bufferedReader().forEachLine { line ->
            tail.addLast(line)
            if (tail.size > 300) tail.removeFirst()
            // the stage lines look like "▶ <name>开始" / "<name>完成，用时 …"
            val s = when {
                line.contains("▶") -> line.substringAfter("▶").trim().removeSuffix("开始").trim()
                line.contains("完成，用时") -> line.substringBefore("完成").trim()
                else -> null
            }
            scope.launch(Dispatchers.Main) {
                log = tail.joinToString("\n")
                if (s != null) stage = s
            }
        }
        val code = p.waitFor()
        if (code != 0) throw RuntimeException("出包失败（退出码 $code）：${tail.lastOrNull { it.contains("🔴") } ?: tail.lastOrNull().orEmpty()}")

        // 3. the result: rename the release into Games/<title id>/ on the same filesystem
        //    (instant, no copy), so the game app's in-place registration reads it directly.
        val release = File(paths.buildOut, "android-releases").listFiles()?.firstOrNull { it.isDirectory }
            ?: throw RuntimeException("出包结束但没有产物目录")
        val gameApk = File(release, "game.apk")
        val res = File(release, "resources")
        if (!gameApk.isFile || !res.isDirectory) throw RuntimeException("产物不全：${release.absolutePath}")
        val titleId = Regex("\"titleId\"\\s*:\\s*\"([0-9A-Fa-f]{16})\"")
            .find(File(release, "artifact.json").readText())?.groupValues?.get(1)
            ?: throw RuntimeException("artifact.json 里读不到 titleId")
        withContext(Dispatchers.Main) { stage = "就位到 Games/$titleId" }
        val dest = File(paths.s2aGames, titleId)
        dest.deleteRecursively()
        paths.s2aGames.mkdirs()
        // resources content lands at Games/<title id>/ directly (the in-place convention);
        // the apk and the ledger ride along as siblings
        if (!res.renameTo(dest)) {
            res.copyRecursively(dest, overwrite = true)
            res.deleteRecursively()
        }
        val destApk = File(dest, "game.apk")
        gameApk.renameTo(destApk)
        File(release, "artifact.json").renameTo(File(dest, "artifact.json"))
        release.deleteRecursively()
        // the intermediate workspace (extract/roots/logs, tens of GB on shared storage) is done
        paths.buildOut.deleteRecursively()
        withContext(Dispatchers.Main) {
            apk = destApk; resources = dest
            stage = "完成"
            phase = Phase.DONE
        }
    }

    companion object {
        const val TAG = "S2aBuild"
    }
}
