package com.nx.android.domain

import org.json.JSONObject

/**
 * 一款已就位的游戏：构建产物按「原地使用」约定摆到了共享存储（/sdcard/S2Arm/Games/<titleId>/，
 * 游戏 app 的 LibraryActivity.IN_PLACE_DIR 契约），游戏 app 从那里零复制登记。
 *
 * 身份是 titleId（目录名就是它）；[path] 是就位目录（canonical，/storage/emulated/0/...），
 * [apkPath] 是私有 release 里的 game.apk（装机按钮装的是它），[releaseDir] 是这局产物的
 * android-releases/<uuid>/（同一款重出包后，旧卡按它区分「就位的是不是这一局」）。
 */
data class PlacedGame(
    val titleId: String,
    val path: String,        // /storage/emulated/0/S2Arm/Games/<titleId>
    val name: String,        // 卡片上的名字（取自构建源文件名）
    val apkPath: String,     // 私有 release 里的 game.apk（FileProvider 装机）
    val releaseDir: String,  // 这局产物的 android-releases/<uuid>/
    val source: String = "", // 这局构建用的源文件（库卡的「构建」按钮直接带它）
    val contentRoot: String = "",  // artifact.json 的 contentRoot：同一局重复就位按它幂等
    val placedAt: Long = 0,
    val files: Int = 0,
    val bytes: Long = 0,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("titleId", titleId).put("path", path).put("name", name)
        .put("apk", apkPath).put("release", releaseDir).put("source", source)
        .put("contentRoot", contentRoot)
        .put("placedAt", placedAt).put("files", files).put("bytes", bytes)

    /**
     * 装机用的 APK：私有 release 里的 game.apk 优先（R4 踩通的装机通道；真机上把就位目录的兄弟
     * 文件递给系统安装器后它被删掉过一次——安装器对源包有处置权，私有副本它碰不到），就位目录
     * 的兄弟文件兜底。两份字节相同（就位时逐文件核过长度，游戏 app 登记时还按 index.tsv 核
     * SHA-256）。都不在 → null（调用方说人话）。
     */
    fun installSource(): java.io.File? =
        java.io.File(apkPath).takeIf { it.isFile } ?: java.io.File(path, "game.apk").takeIf { it.isFile }

    companion object {
        fun fromJson(o: JSONObject): PlacedGame? {
            val titleId = o.optString("titleId")
            val path = o.optString("path")
            if (!InPlaceLayout.isTitleId(titleId) || path.isEmpty()) return null
            return PlacedGame(
                titleId, path, o.optString("name"), o.optString("apk"), o.optString("release"),
                o.optString("source"), o.optString("contentRoot"),
                o.optLong("placedAt"), o.optInt("files"), o.optLong("bytes"),
            )
        }
    }
}

/**
 * 「原地使用」目录约定的纯规则（对的是 S2Arm 游戏 app 的契约：LibraryActivity.IN_PLACE_DIR =
 * "S2Arm/Games"，GameInstall.installInPlace 认 <目录>/manifest.json + index.tsv +
 * game-build-artifact.json，resources 内容直接摊在 <titleId>/ 下，不套一层）。
 */
object InPlaceLayout {

    /** 程序号：16 位十六进制、0 开头（GameIdentity.titleIdIn 的同一条规则，这里要整串匹配） */
    fun isTitleId(s: String): Boolean = s.length == 16 && s.all { it in "0123456789ABCDEFabcdef" }

    /**
     * 从 release 的 artifact.json 读程序号：真值在 details.titleId（s2a.artifact.v2 的安卓细节块）；
     * 顶层的 titleId 是旧 schema 的写法，认作回退。读不出 / 不是程序号 → null（调用方判失败，
     * 不产生残缺的 Games 目录）。
     */
    fun titleIdFromArtifact(json: String): String? = try {
        val o = JSONObject(json)
        val nested = o.optJSONObject("details")?.optString("titleId").orEmpty()
        val flat = o.optString("titleId")
        (nested.ifEmpty { flat }).uppercase().takeIf { isTitleId(it) }
    } catch (e: Exception) {
        null
    }

    /** artifact.json 的 contentRoot（同一局重复就位的幂等键）；读不出 → "" */
    fun contentRootFromArtifact(json: String): String = try {
        val o = JSONObject(json)
        o.optJSONObject("details")?.optString("contentRoot").orEmpty().ifEmpty { o.optString("contentRoot") }
    } catch (e: Exception) {
        ""
    }
}
