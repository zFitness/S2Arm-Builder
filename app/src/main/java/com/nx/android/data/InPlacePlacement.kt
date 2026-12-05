package com.nx.android.data

import com.nx.android.domain.InPlaceLayout
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.nio.file.Files

/**
 * 产物交付（swap-delivery-to-two-piece）：把一局的两件套（buildOut/delivery/<名字>.s2arm +
 * <名字>.img，两件套组装桥 tools/two_piece.py 的产物）写进通用 App 的导入文件夹
 * Android/media/org.s2arm.android/放这里导入/——通用 App（TwoFileImport）前台扫描这个免权限
 * 监视文件夹，同基名成对才导入；「.img 先落、.s2arm 后落」让成对的瞬间才出现，拷一半的
 * 单件它自己的口径容忍（只看头判）。
 *
 * 跨挂载点：构建输出在 app 私有 ext4，导入文件夹在 /sdcard（FUSE）——拷贝，不 rename。
 * 两件各自「.<名>.part 暂存 → 长度核对 → 换名落定」，半截文件不会冒充成对。
 * 直写被拒（厂商 FUSE 限制等）→ Result.fallback=true，调用方走 ACTION_VIEW 回退
 * （FileProvider 递 .s2arm 给通用 App，它 openedFile 落进同一导入文件夹照常配对）。
 *
 * 纯 java.io：JVM 测试直接跑（importDir 给临时目录）。
 */
class InPlacePlacement(
    private val importDir: File,
    private val onLine: (String) -> Unit = {},
) {

    /** 交付目录的回执（组装桥写的 <名字>.json）：titleId / 两件套路径 / 资源包号 */
    data class Sidecar(
        val titleId: String,
        val name: String,
        val s2arm: File,
        val img: File,
        val packId: String,
        val bytes: Long,
    )

    data class Result(
        val ok: Boolean,
        val titleId: String = "",
        val target: File? = null,
        val s2arm: File? = null,
        val img: File? = null,
        val packId: String = "",
        val files: Int = 0,
        val bytes: Long = 0,
        val error: String = "",
        /** 直写被拒：产物不丢，调用方走 ACTION_VIEW 回退（「用 S2Arm 打开」） */
        val fallback: Boolean = false,
    )

    /** 读交付目录的回执（恰好一个 .json；两件套都得在，半截目录不交付） */
    fun readSidecar(releaseDir: File): Sidecar? {
        val jsons = releaseDir.listFiles { f -> f.isFile && f.name.endsWith(".json") }.orEmpty()
        val o = jsons.sortedByDescending { it.lastModified() }.firstOrNull()?.let {
            try { JSONObject(it.readText()) } catch (e: Exception) { null }
        } ?: return null
        val titleId = o.optString("titleId")
        val s2arm = File(o.optString("s2arm"))
        val img = File(o.optString("img"))
        if (!InPlaceLayout.isTitleId(titleId) || !s2arm.isFile || !img.isFile) return null
        return Sidecar(titleId, o.optString("name"), s2arm, img,
            o.optString("packId"), s2arm.length() + img.length())
    }

    /** 交付两件套进导入文件夹。onProgress(已拷字节, 总字节) 在拷贝途中回报。 */
    fun place(sidecar: Sidecar, onProgress: (Long, Long) -> Unit = { _, _ -> }): Result {
        val total = sidecar.s2arm.length() + sidecar.img.length()
        val avail = importDir.parentFile?.usableSpace ?: importDir.usableSpace
        if (avail in 1 until total) {
            return fail("空间不足：交付需要 ${gb(total)}，共享存储只剩 ${gb(avail)}；清出空间后再试")
        }
        try {
            importDir.mkdirs()
        } catch (e: Exception) {
            return Result(false, error = "导入文件夹建不了（${e.message}）；走「用 S2Arm 打开」回退", fallback = true)
        }
        if (!importDir.isDirectory) {
            return Result(false, error = "导入文件夹不可写：${importDir.absolutePath}；走「用 S2Arm 打开」回退", fallback = true)
        }

        // .img 先落、.s2arm 后落（.s2arm 到位 = 成对出现的瞬间；配对判据是通用 App 的：同基名）
        val imgTarget = File(importDir, sidecar.img.name)
        val s2armTarget = File(importDir, sidecar.s2arm.name)
        var done = 0L
        try {
            copyIn(sidecar.img, imgTarget) { done = it; onProgress(done, total) }
            copyIn(sidecar.s2arm, s2armTarget) { done + it; onProgress(done + it, total) }
        } catch (e: IOException) {
            if (e is AccessDenied || e.message?.contains("EACCES", ignoreCase = true) == true ||
                e.message?.contains("EPERM", ignoreCase = true) == true) {
                return Result(false, sidecar.titleId, error = "导入文件夹直写被拒（${e.message}）；走「用 S2Arm 打开」回退",
                    fallback = true)
            }
            return fail("拷贝中断：${e.message}；交付目录原样保留，可重试")
        }
        return Result(true, sidecar.titleId, importDir, s2armTarget, imgTarget,
            sidecar.packId, 2, total)
    }

    private class AccessDenied(message: String) : IOException(message)

    /** 单件交付：.<名>.part 暂存 → 长度核对 → 换名落定；半截文件留在导入文件夹会冒充不成对的件，换名前不叫本名 */
    private fun copyIn(src: File, dst: File, onProgress: (Long) -> Unit) {
        val part = File(dst.parentFile, ".${dst.name}.${System.currentTimeMillis()}.part")
        try {
            src.inputStream().use { input ->
                part.outputStream().use { output -> input.copyTo(output, 256 * 1024) }
            }
            if (part.length() != src.length()) throw IOException("拷贝后长度对不上：${dst.name}")
            onProgress(src.length())
            if (!part.renameTo(dst)) throw AccessDenied("换名被拒：$part → $dst")
        } catch (e: Exception) {
            part.delete()
            throw e
        }
    }

    /** 交付成功后的源清理：交付目录里的两件套与回执删掉（字节已在导入文件夹），目录本身留着 */
    fun deleteDelivered(releaseDir: File) {
        val n = releaseDir.listFiles()?.count { it.delete() } ?: 0
        if (n > 0) onLine("交付目录已清（$n 件；字节已进导入文件夹）")
    }

    private fun fail(error: String): Result {
        onLine("[RED] 交付失败：$error")
        return Result(false, error = error)
    }

    private fun gb(bytes: Long): String = "%.1f GB".format(bytes / 1e9)

    companion object {
        /**
         * 构建终态后的工作区清理：清中间产物（解包 / 改写根 / 日志 / 出包暂存 / 一键出包的
         * android-delivery——组装成功后它已被 adapter.deliver 删掉，失败残留这里兜底）。
         * 保留交付目录（buildOut/delivery，交付失败的重试源）。返回清掉的字节数；清不动
         * 只记日志，不影响已交付的两件套。
         */
        fun cleanIntermediates(buildOut: File, buildSrc: File, onLine: (String) -> Unit = {}): Long {
            var freed = 0L
            val targets = buildOut.listFiles()?.filter {
                it.name in setOf("extract", "roots", "logs", "ns2_dump", "android-delivery") || it.name.startsWith(".android-release-")
            }.orEmpty()
            for (t in targets) freed += deleteCounting(t, onLine)
            // 输入暂存（装着源文件链接的目录）：链接本身删掉，绝不跟进它指向的源文件
            buildSrc.listFiles()?.forEach { freed += deleteCounting(it, onLine) }
            if (freed > 0) onLine("中间产物已清：${"%.1f".format(freed / 1e9)} GB（extract/roots/logs/staging；交付目录保留）")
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
                onLine("清理失败（不影响已交付产物）：${f.absolutePath}：${e.message}")
                0L
            }
        }
    }
}
