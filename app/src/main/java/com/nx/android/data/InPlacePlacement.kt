package com.nx.android.data

import com.nx.android.domain.InPlaceLayout
import java.io.File
import java.io.IOException
import java.nio.file.Files

/**
 * 产物就位：把一局 release（android-releases/<uuid>/：game.apk + resources/ + artifact.json）按
 * 「原地使用」约定摆到共享存储的 Games/<titleId>/ 下，游戏 app 从那里零复制登记。
 *
 * 跨挂载点（R3 实测）：构建输出在 app 私有 ext4，Games/ 在 /sdcard（FUSE）——rename 过不去，
 * 就位 = 拷贝。做法：先拷进同盘的 .<titleId>.part（元数据三件套 manifest.json / index.tsv /
 * game-build-artifact.json 最后落，半截的 .part 不会被游戏 app's 登记扫描认成包），逐项核长度
 * 对上再换名顶掉旧的；任何一步失败删掉 .part、源 release 一个字节不动。
 *
 * 源 release 不删：它是 package.py --reuse-from 的硬链复用源（R3 登记的事实），删了下一局
 * 出包失去复用。spec 的「同盘 rename 零复制」在跨挂载点下物理做不成，偏差登记在
 * openspec 的 inplace-result-and-install。
 *
 * 纯 java.io：JVM 测试直接跑（gamesDir 给临时目录）。
 */
class InPlacePlacement(
    private val gamesDir: File,
    private val onLine: (String) -> Unit = {},
) {

    data class Result(
        val ok: Boolean,
        val titleId: String = "",
        val target: File? = null,
        val contentRoot: String = "",
        val files: Int = 0,
        val bytes: Long = 0,
        val error: String = "",
    )

    /** 就位一局 release。onProgress(已拷字节, 总字节) 在拷贝途中回报。 */
    fun place(releaseDir: File, onProgress: (Long, Long) -> Unit = { _, _ -> }): Result {
        val artifactFile = File(releaseDir, "artifact.json")
        val artifact = try { artifactFile.readText() } catch (e: Exception) {
            return fail("读不出 artifact.json：${e.message}")
        }
        val titleId = InPlaceLayout.titleIdFromArtifact(artifact)
            ?: return fail("artifact.json 读不出 titleId（${artifactFile.absolutePath}）")
        val contentRoot = InPlaceLayout.contentRootFromArtifact(artifact)
        val resources = File(releaseDir, "resources")
        val apk = File(releaseDir, "game.apk")
        if (!resources.isDirectory) return fail("release 里没有 resources/：${resources.absolutePath}")
        if (!apk.isFile) return fail("release 里没有 game.apk：${apk.absolutePath}")

        // 待拷清单：resources 的全部内容（摊平到 <titleId>/，元数据三件套最后落）+ 兄弟文件 game.apk / artifact.json
        val meta = listOf("manifest.json", "index.tsv", "game-build-artifact.json")
        val content = resources.walkTopDown().filter { it.isFile && it.name !in meta }.toList()
        val metadata = meta.map { File(resources, it) }.filter { it.isFile }
        val siblings = listOf(apk, artifactFile)
        val all = content + metadata + siblings
        val total = all.sumOf { it.length() }

        // 空间是物理前提：不够就停，说人话（不替玩家拒绝，是真的做不下去）
        val avail = gamesDir.usableSpace
        if (avail in 1 until total) {
            return fail("空间不足：就位需要 ${gb(total)}，/sdcard 只剩 ${gb(avail)}；清出空间后再试")
        }

        gamesDir.mkdirs()
        val target = File(gamesDir, titleId)
        val part = File(gamesDir, ".$titleId.part")
        if (part.exists()) part.deleteRecursively()
        fun relOf(src: File): String = when {
            src in siblings -> src.name
            src.parentFile == resources && src.name in meta -> src.name
            else -> src.relativeTo(resources).path
        }
        var done = 0L
        try {
            if (!part.mkdirs()) throw IOException("建不了就位暂存目录：${part.absolutePath}")
            for (src in all) {
                val dst = File(part, relOf(src))
                dst.parentFile?.mkdirs()
                src.inputStream().use { input ->
                    dst.outputStream().use { output -> input.copyTo(output, 256 * 1024) }
                }
                if (dst.length() != src.length()) throw IOException("拷贝后长度对不上：${relOf(src)}")
                done += src.length()
                onProgress(done, total)
            }
            // 逐项校验：源有的每一个文件，暂存里都在且长度相等（游戏 app 登记时还会按 index.tsv 核 SHA-256）
            val missing = all.filter { !File(part, relOf(it)).let { dst -> dst.isFile && dst.length() == it.length() } }
            if (missing.isNotEmpty()) throw IOException("就位校验缺 ${missing.size} 个文件（如 ${missing.first().name}）")
        } catch (e: Exception) {
            part.deleteRecursively()
            return fail("拷贝中断：${e.message}；源 release 原样保留，可重试")
        }

        // 换名顶掉旧的（同盘 rename；个别 FUSE 不认就回退成复制 + 删暂存，结果一样）
        if (target.exists() && !target.deleteRecursively()) {
            part.deleteRecursively()
            return fail("旧的就位目录删不掉：${target.absolutePath}；源 release 原样保留")
        }
        if (!part.renameTo(target)) {
            onLine("rename 不认，回退为复制 + 删暂存：$part → $target")
            try {
                part.copyRecursively(target, overwrite = true)
                part.deleteRecursively()
            } catch (e: Exception) {
                part.deleteRecursively()
                return fail("回退复制也失败：${e.message}；源 release 原样保留")
            }
        }
        return Result(true, titleId, target, contentRoot, all.size, total)
    }

    private fun fail(error: String): Result {
        onLine("[RED] 就位失败：$error")
        return Result(false, error = error)
    }

    private fun gb(bytes: Long): String = "%.1f GB".format(bytes / 1e9)

    companion object {
        /**
         * 就位成功后的工作区清理：清中间产物（解包 / 改写根 / 日志 / 出包暂存），保留已出 release
         * （android-releases/ 是 --reuse-from 的硬链复用源，R3 登记）。返回清掉的字节数；清不动
         * 只记日志，不影响已就位的产物。
         */
        fun cleanIntermediates(buildOut: File, buildSrc: File, onLine: (String) -> Unit = {}): Long {
            var freed = 0L
            val targets = buildOut.listFiles()?.filter {
                it.name in setOf("extract", "roots", "logs", "ns2_dump") || it.name.startsWith(".android-release-")
            }.orEmpty()
            for (t in targets) freed += deleteCounting(t, onLine)
            // 输入暂存（装着源文件链接的目录）：链接本身删掉，绝不跟进它指向的源文件
            buildSrc.listFiles()?.forEach { freed += deleteCounting(it, onLine) }
            if (freed > 0) onLine("中间产物已清：${"%.1f".format(freed / 1e9)} GB（extract/roots/logs/staging；android-releases 保留）")
            return freed
        }

        /** 删一棵树并量出它的字节数；符号链接只删链接本身（它指向的是玩家的源文件，不碰） */
        private fun deleteCounting(f: File, onLine: (String) -> Unit): Long {
            return try {
                if (Files.isSymbolicLink(f.toPath())) { f.delete(); return 0L }
                val size = if (f.isDirectory) f.walkTopDown().filter { it.isFile && !Files.isSymbolicLink(it.toPath()) }.sumOf { it.length() }
                    else f.length()
                if (f.deleteRecursively()) size else { onLine("清理没删干净：${f.absolutePath}"); 0L }
            } catch (e: Exception) {
                onLine("清理失败（不影响已就位产物）：${f.absolutePath}：${e.message}")
                0L
            }
        }
    }
}
