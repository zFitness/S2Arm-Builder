package com.nx.android.domain

import org.json.JSONObject
import java.io.File

/**
 * 源记忆（on-device-builder-source-scan）：一张卡的构建源——基文件路径（身份与展示用）、源目录
 * （SRC，构建直传）、款名与显示版本（扫描登记 / 完成回执回填）。
 *
 * tid 不在这里：源记忆按 titleId 键存（卡的身份就是它），构建时直接用键。
 *
 * 存储格式（lib.sources 每项的值）：JSON 对象 `{path, dir, name, ver}`；旧格式（纯字符串的
 * 单文件路径）读取时迁移为 `{path: 原值, dir: 父目录}`——旧卡照常可用，重构建即完成迁移
 * （dirOrParent 的回退口径与迁移结果一致）。
 */
data class SourceRef(
    val path: String,        // 基文件路径（身份 / 展示 / 重试带源；旧格式迁移后即原登记文件）
    val dir: String = "",    // 源目录（SRC）；空 = 未登记（构建回退基文件父目录）
    val name: String = "",   // 款名（扫描登记 / 完成回执回填；空 = 未识别）
    val ver: String = "",    // 显示版本（同上）
) {
    /** 构建用的源目录：登记的目录还在就用它，不在了回退基文件父目录（存量迁移同一口径） */
    fun dirOrParent(): String {
        if (dir.isNotEmpty() && File(dir).isDirectory) return dir
        val parent = File(path).absoluteFile.parentFile ?: return ""
        return if (parent.isDirectory) parent.absolutePath else ""
    }

    /** 完成回执的合并口径：只更新 path，dir/ver 留着；款名只在原来为空时补（扫描识别的款名不被覆盖丢） */
    fun withPath(path: String, name: String = ""): SourceRef =
        copy(path = path, name = if (this.name.isEmpty()) name else this.name)

    fun toJson(): JSONObject = JSONObject()
        .put("path", path).put("dir", dir).put("name", name).put("ver", ver)

    companion object {
        /** 读 lib.sources 的一项：新格式（JSON 对象文本）或旧格式（纯字符串的单文件路径） */
        fun parse(raw: String): SourceRef? {
            val v = raw.trim()
            if (v.isEmpty()) return null
            if (v.startsWith("{")) return runCatching {
                val o = JSONObject(v)
                val path = o.optString("path")
                if (path.isEmpty()) null
                else SourceRef(path, o.optString("dir"), o.optString("name"), o.optString("ver"))
            }.getOrNull()
            // 旧格式：单文件路径 → dir 记它的父目录（重构建即按目录走）
            return SourceRef(path = v, dir = File(v).absoluteFile.parentFile?.absolutePath ?: "")
        }
    }
}
