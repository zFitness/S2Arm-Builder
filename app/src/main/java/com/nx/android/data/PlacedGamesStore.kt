package com.nx.android.data

import android.content.Context
import com.nx.android.domain.PlacedGame
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import org.json.JSONObject

/**
 * 已就位游戏的台账（files/build/placed.json）：就位流程写，库扫描读。
 *
 * 读的时候顺手自愈：就位目录已经不在的（玩家删了 / 卡拔了）从台账里清掉，卡跟着消失——
 * 库页不说「已就位」的假话。共享存储根本读不到时不做判断（没法分清「删了」和「够不着」），
 * 台账原样返回。
 */
@Singleton
class PlacedGamesStore @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val file = File(File(context.filesDir, "build"), "placed.json")
    private val gamesRoot = File(android.os.Environment.getExternalStorageDirectory(), "S2Arm/Games")

    @Synchronized
    fun all(): Map<String, PlacedGame> {
        val stored = read()
        if (!gamesRoot.isDirectory) return stored
        val alive = stored.filterValues { File(it.path).isDirectory }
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
