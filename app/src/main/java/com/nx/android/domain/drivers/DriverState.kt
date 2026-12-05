package com.nx.android.domain.drivers

/**
 * 驱动选择的整体状态（gpu-driver-select 简化拍板）：当前三选一落在哪、通道现状。
 */
data class DriverState(
    /** 当前生效的选择；通道不可用时按本地记忆显示（[verified] = false，如实标注） */
    val selected: DriverOption = DriverOption.SYSTEM,
    /** 选择是否经通道核对过（读了 selected.txt） */
    val verified: Boolean = false,
    val channel: ChannelState = ChannelState(),
)

/**
 * 写入通道现状（简化拍板：只走 Shizuku；root 用户在 Shizuku app 里自己点 root 启动，builder
 * 不做 su 兜底）。UI 用它出一句话提示 + 直达启动。
 */
data class ChannelState(
    val shizuku: ShizukuStatus = ShizukuStatus.NOT_INSTALLED,
) {
    val ready: Boolean get() = shizuku == ShizukuStatus.READY
}

/** Shizuku 通道的三态判据（未装 / 未启动 / 未授权）+ 可用 */
enum class ShizukuStatus {
    /** 没装 Shizuku 也没装 Sui */
    NOT_INSTALLED,
    /** 装了但服务没在跑（重启设备后就是这样） */
    NOT_RUNNING,
    /** 服务在跑但没给本 app 授权 */
    NOT_AUTHORIZED,
    /** 可用（Shizuku/Sui 已授权） */
    READY,
}
