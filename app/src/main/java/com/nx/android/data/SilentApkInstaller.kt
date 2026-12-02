package com.nx.android.data

import com.nx.android.domain.PmInstall
import com.nx.android.domain.parsePmInstall
import java.io.File
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 静默安装通道（build-to-play-automation）：root 设备上经 su 跑 `pm install -r`，没有系统安装器弹窗。
 *
 * 安装源必须是 su 后的 pm 读得到的路径——共享存储上的就位副本（/sdcard/S2Arm/Games/<titleId>/game.apk）；
 * app 私有目录（/data/data/...）对 pm 不可读，私有 release 不能当静默源。pm 以 root 读 /sdcard 的 FUSE
 * 过得去（真机实测：审计行 avc denied + permissive=1 放行，结果 Success）。
 *
 * 三种结局（调用方据此决定回退还是报因）：
 *  - [Result.Success]：pm 打了 Success；
 *  - [Result.Failed]：pm 打了 Failure [...]（VERSION_DOWNGRADE 等）——pm 级失败回退系统安装器也是
 *    同一个败法，如实报因，不往回退送；
 *  - [Result.Unavailable]：su 不在 / 被拒 / 超时——pm 没跑成，回退系统安装器（FileProvider）有意义。
 */
@Singleton
class SilentApkInstaller @Inject constructor() {

    sealed interface Result {
        data object Success : Result
        data class Failed(val reason: String) : Result
        data class Unavailable(val reason: String) : Result
    }

    /** 同步跑一局静默装（调用方在后台线程）：超时按 Unavailable 报——pm 卡死不该拖住整条链 */
    fun install(apk: File, timeoutMs: Long = 120_000): Result {
        val process = try {
            ProcessBuilder("su", "-c", "pm install -r '${apk.absolutePath}'")
                .redirectErrorStream(true)
                .start()
        } catch (e: Exception) {
            // su 二进制不在（error=2）或 exec 被拒：这台机器没有静默通道
            return Result.Unavailable("su 起不来：${e.message ?: e.javaClass.simpleName}")
        }
        // 输出边跑边收（pm 的话很短，但管道满了会把 pm 堵死）；16 KB 封顶，够装下结论
        val output = StringBuilder()
        val reader = Thread {
            runCatching {
                process.inputStream.bufferedReader().forEachLine { line ->
                    if (output.length < 16 * 1024) output.appendLine(line)
                }
            }
        }.apply { isDaemon = true; start() }
        val exited = try {
            process.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            process.destroy()
            return Result.Unavailable("等待 pm 时被中断")
        }
        if (!exited) {
            process.destroy()
            reader.join(2_000)
            return Result.Unavailable("pm install 超时（${timeoutMs / 1000} 秒）")
        }
        reader.join(2_000)
        return when (val verdict = parsePmInstall(output.toString(), process.exitValue())) {
            PmInstall.Success -> Result.Success
            is PmInstall.Failed -> Result.Failed(verdict.reason)
            is PmInstall.NoVerdict -> Result.Unavailable(verdict.detail)
        }
    }
}
