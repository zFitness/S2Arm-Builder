package com.nx.android.data

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import com.nx.android.domain.Ported

/**
 * The player's launcher: a game runs in the app's own ":play" process (the host is loaded there from the
 * app's private runtimes folder — sdcard is noexec, the shared storage's files cannot be loaded in place).
 * Running a game hands the pack to the GameActivity, whose own prepare brings the runtime in. One game at
 * a time; the process ends with the game, and the ledger watches the process to know whether one is playing.
 */
object Player {

    /** The ":play" process's name suffix (the manifest's android:process) */
    const val PROCESS_SUFFIX = ":play"

    /** the ":play" process's presence: a game is playing (or hanging in the background) while it is there */
    fun playProcessAlive(context: Context): Boolean {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        return am.runningAppProcesses?.any { it.processName.endsWith(PROCESS_SUFFIX) } == true
    }

    /**
     * Runs a finished port: the GameActivity comes up and its own prepare brings the host in (the
     * fingerprint is checked there, a stale runtime is rebuilt there, the promotion copy of an old pack
     * happens there — this side only hands the pack over, whatever state its runtime is in).
     *
     * 内嵌 player 已砍（port-nx2a-app-shell，design D2）：game/ 包与 GameActivity 不进这个 App，
     * S2Arm 的游戏在 org.s2arm.game.* 独立 app 里跑。入口（库页玩按钮、桌面快捷方式、重建运行库）
     * 已隐藏，正常路径到不了这里；真到了就如实报失败，不假装起来了。
     * 待 S2Arm 游戏 app 接入后恢复（拉起游戏 app 的那扇门）。
     *
     * @param rebuild 重建运行库再开（游戏闪退后玩家点的「重新构建」）：目录里那份对不上也不将就
     * @param config 这次重建用哪份构建核心（configs/ 下的文件夹名；"" = 沿用包记录的那一份）
     */
    fun run(activity: Activity, port: Ported, name: String, rebuild: Boolean = false,
            config: String = "", onReady: (Boolean) -> Unit) {
        AppLog.line("[RED] 内嵌 player 已砍（port-nx2a-app-shell）：无法启动 ${port.titleId}（$name）——待 S2Arm 游戏 app 接入后恢复")
        onReady(false)
    }

}
