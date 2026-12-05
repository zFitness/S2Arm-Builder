package com.nx.android.data

import com.nx.android.core.storage.AppPaths
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 游戏图标缓存（on-device-builder-source-scan 定案 3）：files/nx2a/icons/<titleId>.jpg 是显示用
 * 的现值；<titleId>_<版本>.jpg 是取过一次的凭据——版本变了才重新取，已缓存的重复扫描零成本。
 * 取不到（没 keys / 控制分区读不出）就用占位图，不报错。
 */
@Singleton
class GameIconStore internal constructor(private val dir: File) {

    @Inject
    constructor(paths: AppPaths) : this(File(paths.files, "nx2a/icons"))

    /** 显示用现值（库页行 / 构建页行共用） */
    fun current(tid: String): File? = iconFile(dir, tid).takeIf { it.isFile }

    /** 取过没取过：键 = titleId + 版本（同版本不重取） */
    fun has(tid: String, version: String): Boolean = versionedFile(dir, tid, version).isFile

    /** 存：版本凭据 + 显示现值一起写 */
    fun store(tid: String, version: String, bytes: ByteArray) {
        runCatching {
            dir.mkdirs()
            val tmp = File(dir, "${tid.last()}.tmp")
            tmp.writeBytes(bytes)
            versionedFile(dir, tid, version).let { v -> if (v.isFile) v.delete(); tmp.copyTo(v, overwrite = true) }
            iconFile(dir, tid).let { c -> if (c.isFile) c.delete(); tmp.copyTo(c, overwrite = true) }
            tmp.delete()
        }
    }

    /** 已构建款的兜底：交付/就位目录里本来有 icon.jpg，缓存没有就补一份（复制，不动玩家文件） */
    fun ensureFrom(tid: String, iconJpg: File): Boolean {
        if (!iconJpg.isFile || current(tid)?.isFile == true) return false
        return runCatching {
            dir.mkdirs()
            iconJpg.copyTo(iconFile(dir, tid), overwrite = true)
            true
        }.getOrDefault(false)
    }

    private fun iconFile(dir: File, tid: String) = File(dir, tid.lowercase() + ".jpg")
    private fun versionedFile(dir: File, tid: String, version: String): File {
        val safe = version.ifEmpty { "0" }.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return File(dir, "${tid.lowercase()}_$safe.jpg")
    }
}
