package com.nx.android.domain

import org.json.JSONObject

/**
 * 构建进度事件：一行一个 JSON 对象。解析不碰 Android，JVM 测试直接跑。
 *
 * result 事件（swap-delivery-to-two-piece）：一键出包自己的 result（program / pack 键）只是
 * 中间态——真正的终态事件由载荷里的两件套组装桥（tools/two_piece.py）发出，键是上游启动器
 * 作业层的回报口径：{target, s2arm, img, folder, outputBytes}，外加 app 侧要用的
 * titleId / name / packId。s2arm 为空（一键出包自己的中间事件）不算终态，PortState 会把它
 * 当日志行说出来。
 */
data class PortEvent(
    val kind: String,        // say / stage / progress / result
    val message: String,     // say's text
    val stage: Int,          // stage: which of the stages
    val stages: Int,         // stage: how many there are
    val name: String,        // progress: the stage's name
    val step: String,        // progress: what within the stage
    val note: String,        // progress: a line of the stage's own work (the rewriter's progress)
    val frac: Float,         // progress: 0..1, or -1 when absent
    val target: String,      // result: 'android'
    val s2arm: String,       // result: the .s2arm side (install pack); '' on the one-click's own intermediate event
    val img: String,         // result: the .img side (game data image)
    val folder: String,      // result: the delivery directory both sides sit in
    val outputBytes: Long,   // result: the two sides' combined size
    val titleId: String,     // result: the game's title ID (app-side ledger key)
    val gameName: String,    // result: the card name (the build's source file name)
    val packId: String,      // result: the resource pack id (index_sha256; same-rebuild idempotency key)
) {
    /** The terminal result event (the two-piece bridge's): the one-click's own result is not one */
    val isTerminalResult: Boolean get() = s2arm.isNotEmpty()
}

object PortEvents {

    /** The line as an event; null for plain log text (not a JSON object) */
    fun parse(line: String): PortEvent? {
        val t = line.trim()
        if (!t.startsWith("{")) return null
        return try {
            val o = JSONObject(t)
            PortEvent(
                kind = o.optString("ev"),
                message = o.optString("msg"),
                stage = o.optInt("k", 0),
                stages = o.optInt("n", 0),
                name = o.optString("name"),
                step = o.optString("step"),
                note = o.optString("note"),
                frac = if (o.has("frac")) o.optDouble("frac", -1.0).toFloat() else -1f,
                target = o.optString("target"),
                s2arm = o.optString("s2arm"),
                img = o.optString("img"),
                folder = o.optString("folder"),
                outputBytes = o.optLong("outputBytes", 0L),
                titleId = o.optString("titleId"),
                gameName = o.optString("name"),
                packId = o.optString("packId"),
            )
        } catch (e: Exception) {
            null
        }
    }
}
