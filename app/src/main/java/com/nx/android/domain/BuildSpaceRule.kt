package com.nx.android.domain

/**
 * 构建前的空间预检规则（portrait-three-page-shell S1）：预留 = **2×镜像估算 + 1 GB**。
 *
 * 镜像估算取源文件大小：.img 与游戏本体同量级（maliao1 实测 xci 1.3 GB → img 1.29 GB），
 * 两倍是给构建中间产物（工作区解包 + 两件套在交付目录再留一份）留的余量，再带 1 GB 的
 * 系统余量。这是**提示线不是闸门**：不够就提醒（toast + 目标卡一行），构建照常发起——
 * 空间不够是构建中途才会暴露的事，提前说人话就行，不替玩家拦（玩家操作原则）。
 *
 * 纯规则，不碰 Android：JVM 上直接测。
 */
object BuildSpaceRule {

    /** 系统余量：1 GB */
    const val HEADROOM_BYTES: Long = 1L shl 30

    /** 这一次构建建议预留的字节数：2×镜像估算 + 1 GB */
    fun neededBytes(estimateBytes: Long): Long = 2L * estimateBytes.coerceAtLeast(0L) + HEADROOM_BYTES

    /** 剩余空间低于建议预留 = 偏紧（提示，不拦） */
    fun isTight(freeBytes: Long, estimateBytes: Long): Boolean =
        freeBytes < neededBytes(estimateBytes)
}
