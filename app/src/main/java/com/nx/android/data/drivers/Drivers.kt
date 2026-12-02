package com.nx.android.data.drivers

import java.io.IOException

/**
 * 空壳编译桩（port-nx2a-app-shell，design D2）：GPU 驱动下载子系统已砍，只保留共享错误渲染
 * （core/ui/Failures.kt）引用的异常类型。驱动下载入口已隐藏，正常路径抛不出这个异常。
 * 待 S2Arm 对应物接入后恢复。
 */
object Drivers {

    /**
     * Why a driver was refused. A code, not a sentence: the words for it live in the app's own resources
     * (see `ui/Failures.kt`).
     */
    enum class Refusal { NO_DRIVER, NO_LIBRARY, NOT_A_DRIVER }

    /** A driver that was refused: the reason. */
    class Refused(val refusal: Refusal) : IOException(refusal.name)
}
