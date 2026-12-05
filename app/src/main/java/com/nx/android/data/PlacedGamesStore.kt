package com.nx.android.data

import android.content.Context
import com.nx.android.domain.InPlaceLayout
import com.nx.android.domain.PlacedGame
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import org.json.JSONObject

/**
 * 已就位游戏的台账（files/build/placed.json）：就位流程写，库扫描读。
 *
 * 读的时候顺手自愈两件事，库页不说假话：
 * - 就位目录已经不在的（玩家删了 / 卡拔了）从台账里清掉，卡跟着消失；
 * - **旧契约遗留**（portrait-three-page-shell S3）：`path` 不在通用 App 导入文件夹子树内的
 *   条目是 R4 旧路（/sdcard/S2Arm/Games/<titleId>/）的残留——新契约的「已交付」= 两件套写进
 *   过导入文件夹，旧路条目不能冒充它。一并清出；那些游戏按剩余事实推导卡片（有工作区 /
 *   源记忆 → 未构建卡；什么都没有 → 不留卡）。
 *
 * 共享存储根本读不到时不做判断（没法分清「删了」和「够不着」），台账原样返回。
 */
@Singleton
class PlacedGamesStore @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val file = File(File(context.filesDir, "build"), "placed.json")
    private val gamesRoot = File(android.os.Environment.getExternalStorageDirectory(), "S2Arm/Games")

    /** 通用 App 的导入文件夹（与 s2a/AppPaths.universalImportDir 同一处；这里不再注一条依赖） */
    private val importDir = File(
        android.os.Environment.getExternalStorageDirectory(),
        "Android/media/org.s2arm.android/放这里导入")

    @Synchronized
    fun all(): Map<String, PlacedGame> {
        val stored = read()
        if (!gamesRoot.isDirectory) return stored
        val alive = stored.filterValues {
            File(it.path).isDirectory && InPlaceLayout.isNewContractPath(it.path, importDir.absolutePath)
        }
        if (alive.size != stored.size) write(alive)
        return alive
    }

    @Synchronized
    fun put(game: PlacedGame) {
        write(read() + (game.titleId to game))
    }

    @Synchronized
    fun remove(titleId: String) {
        write(read() - titleId)
    }

    private fun read(): Map<String, PlacedGame> = try {
        val o = JSONObject(file.readText())
        val out = LinkedHashMap<String, PlacedGame>()
        for (key in o.keys()) PlacedGame.fromJson(o.optJSONObject(key) ?: continue)?.let { out[it.titleId] = it }
        out
    } catch (e: Exception) {
        emptyMap()
    }

    private fun write(games: Map<String, PlacedGame>) {
        try {
            file.parentFile?.mkdirs()
            val o = JSONObject()
            games.forEach { (tid, g) -> o.put(tid, g.toJson()) }
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(o.toString())
            if (!tmp.renameTo(file)) tmp.delete()
        } catch (e: Exception) {
            // 台账写不进去不拦构建：库页少一张卡，日志在就位流程那边已经说了
        }
    }
}
