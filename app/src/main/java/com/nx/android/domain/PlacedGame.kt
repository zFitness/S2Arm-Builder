package com.nx.android.domain

import org.json.JSONObject

/**
 * 一款交付的游戏（swap-delivery-to-two-piece）：构建产物两件套（<名字>.s2arm + <名字>.img）
 * 已写到通用 App 的导入文件夹（Android/media/org.s2arm.android/放这里导入/，TwoFileImport
 * 的监视目录），通用 App 前台自动导入，builder 不再维护「已安装」态。
 *
 * 身份是 titleId；[path] 是导入文件夹（canonical，/storage/emulated/0/...），[s2armPath] /
 * [imgPath] 是两件套在导入文件夹里的落点（成对存在 = 已交付），[releaseDir] 是这局产物在
 * app 私有构建输出里的交付目录（同一款重出包后，旧卡按它区分「交付的是不是这一局」）。
 */
data class PlacedGame(
    val titleId: String,
    val path: String,        // 导入文件夹（Android/media/org.s2arm.android/放这里导入）
    val name: String,        // 卡片上的名字（取自构建源文件名）
    val s2armPath: String,   // 导入文件夹里的 .s2arm（成对核对的半边）
    val imgPath: String,     // 导入文件夹里的 .img（成对核对的另一半）
    val releaseDir: String,  // 这局产物的交付目录（app 私有 buildOut/delivery）
    val source: String = "", // 这局构建用的源文件（库卡的「构建」按钮直接带它）
    val packId: String = "", // 资源包号（manifest index_sha256：同一局重复交付按它幂等）
    val placedAt: Long = 0,
    val files: Int = 0,
    val bytes: Long = 0,
 ) {
    fun toJson(): JSONObject = JSONObject()
        .put("titleId", titleId).put("path", path).put("name", name)
        .put("s2arm", s2armPath).put("img", imgPath).put("release", releaseDir).put("source", source)
        .put("packId", packId)
        .put("placedAt", placedAt).put("files", files).put("bytes", bytes)

    /** 两件套都还在导入文件夹里（通用 App 导入成功会删 .s2arm、清文件夹——那是它自己报的完成） */
    val bothPresent: Boolean
        get() = java.io.File(s2armPath).isFile && java.io.File(imgPath).isFile

    companion object {
        fun fromJson(o: JSONObject): PlacedGame? {
            val titleId = o.optString("titleId")
            val path = o.optString("path")
            if (!InPlaceLayout.isTitleId(titleId) || path.isEmpty()) return null
            return PlacedGame(
                titleId, path, o.optString("name"), o.optString("s2arm"), o.optString("img"),
                o.optString("release"), o.optString("source"), o.optString("packId"),
                o.optLong("placedAt"), o.optInt("files"), o.optLong("bytes"),
            )
        }
    }
}

/**
 * 交付的判据是两件套同基名成对落在导入文件夹里（通用 App
 * TwoFileImport 的配对口径：同基名、不分大小写），不再写 artifact.json / game.apk。
 */
object InPlaceLayout {

    /** 程序号：16 位十六进制、0 开头（GameIdentity.titleIdIn 的同一条规则，这里要整串匹配） */
    fun isTitleId(s: String): Boolean = s.length == 16 && s.all { it in "0123456789ABCDEFabcdef" }

    /**
     * 这条交付记录是**新契约**的吗（portrait-three-page-shell S3）：`path` 在导入文件夹的子树
     * 内才是——通用 App 导入完成会清空文件夹，但记录的落点不变（canonical 路径判）。
     * 旧路（R4）的记录写在 `/sdcard/S2Arm/Games/<titleId>/`，不在子树内 = 旧契约遗留：
     * 「已交付」的徽章不能由它冒充（新契约的已交付 = 两件套写进过通用 App 的导入文件夹）。
     *
     * 纯 java.io：JVM 上拿临时目录直接测。
     */
    fun isNewContractPath(path: String, importDir: String): Boolean {
        if (path.isEmpty() || importDir.isEmpty()) return false
        val root = try { java.io.File(importDir).canonicalPath } catch (_: Exception) { return false }
        val p = try { java.io.File(path).canonicalPath } catch (_: Exception) { return false }
        return p == root || p.startsWith(root + java.io.File.separator)
    }
}
