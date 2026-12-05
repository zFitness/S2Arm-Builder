package com.nx.android.domain

import java.io.File

/**
 * 一键构建的门（on-device-builder-source-scan 定案 2）：前提全满足 → 库页「构建」直接起构建
 * （不再跳目标卡二次确认）；任一不满足 → 落回目标卡，由它写明原因与就地解法（如选 keys）。
 * 判据与 TargetCard 的 canStart 同一口径，一处纯函数两处用（JVM 可测）。
 */
object BuildGate {

    fun canStart(file: File, envReady: Boolean, storageOk: Boolean, keysPresent: Boolean,
                 portRunning: Boolean): Boolean =
        (file.isFile || file.isDirectory) && file.canRead() && envReady && storageOk &&
            !portRunning && (!keysRequired(file) || keysPresent)
}
