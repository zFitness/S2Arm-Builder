package com.nx.android.domain

/**
 * 自动安装链（build-to-play-automation）的纯词汇与纯规则：`pm install` 输出的判读。
 * Android 侧的执行在 data/SilentApkInstaller，编排在 appstate/BuildToPlayCoordinator；
 * 这里只放不碰 Android 的部分，JVM 测试直接跑。
 */

/** `pm install` 的结论：成功 / pm 报了失败（带原因）/ 没有 pm 结论（su 层就没把 pm 跑起来） */
sealed interface PmInstall {
    data object Success : PmInstall

    /** pm 打了 Failure [...]：如实带上原因（INSTALL_FAILED_VERSION_DOWNGRADE 等） */
    data class Failed(val reason: String) : PmInstall

    /** 输出里既没有 Success 也没有 Failure：su 不在 / 被拒 / 超时——pm 根本没跑成 */
    data class NoVerdict(val detail: String) : PmInstall
}

/**
 * 判读 `pm install` 的输出与退出码。
 *
 * 真机输出里 Success 可能粘在内核审计行的行尾（「avc: denied ... permissive=1Success」——
 * SELinux 的审计行不带换行），所以按包含关系判，不按整行判。Failure 优先：两个词正常不会
 * 同时出现，但万一输出里混进了别的行，失败比成功更该被看见。原因取 Failure 后第一个 [...]
 * 块，没有块就取同行剩余部分。
 */
fun parsePmInstall(output: String, exitCode: Int): PmInstall {
    val failureAt = output.indexOf("Failure")
    if (failureAt >= 0) {
        val rest = output.substring(failureAt + "Failure".length)
        val bracket = Regex("\\[(.+?)]").find(rest)?.groupValues?.get(1)
        val inline = rest.lineSequence().firstOrNull()?.trim()?.trim('[', ']')?.takeIf { it.isNotEmpty() }
        return PmInstall.Failed(bracket ?: inline ?: "exit=$exitCode")
    }
    if (output.contains("Success")) return PmInstall.Success
    val tail = output.trim().replace(Regex("\\s+"), " ").takeLast(160)
    return PmInstall.NoVerdict(if (tail.isEmpty()) "exit=$exitCode，无输出" else "exit=$exitCode：$tail")
}
