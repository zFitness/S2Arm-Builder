package com.nx.android.domain

/**
 * 通用 App（org.s2arm.android）的安装态机（portrait-three-page-shell S2）：设置的环境分区与
 * 引导的通用 App 步共用同一个判定，两边不可能说两样话。
 *
 * 指纹 = 载荷里 universal-unsigned.apk 的 sha256（builder 自算——当前载荷的 identity.json 不带
 * apkSha256 字段，S2Arm 仓只读不改）。安装链成功的那一刻把指纹记进 prefs；之后载荷换了新
 * 引擎（指纹不同）而机上还是旧版 → 「有新版」，提示覆盖装（不丢数据）。
 *
 * 纯规则，不碰 Android：JVM 上直接测。
 */
object UniversalAppCheck {

    enum class State {
        /** 机上没有：给安装引导（一次；装完交付的两件套自动导入） */
        NOT_INSTALLED,

        /** 装了但被停用：到系统设置启用后即可交付游玩 */
        DISABLED,

        /** 就绪，且载荷指纹与上次安装的一致（或从未记录过指纹——没有可比对的历史） */
        READY,

        /** 机上是旧版：载荷里有更新的引擎（指纹不一致）→ 「运行时有新版，要更新吗」 */
        UPDATE_AVAILABLE,

        /** 设备低于通用 App 的 minSdk（34，Android 14）：说明原因跳过这一步 */
        UNSUPPORTED,

        /** 载荷里没有签好的 APK（环境没就位 / 组载荷缺件）：安装引导给不了，如实说 */
        APK_MISSING,
    }

    /** 通用 App 要求的系统版本（它的 minSdk） */
    const val MIN_SDK = 34

    /**
     * 判定。[installedSha] 是上次安装记录的指纹（空串 = 没记录过——旧版本升级上来或从未
     * 走过安装链，此时即便指纹不同也无从断言「有新版」，按就绪处理，不虚报）。
     */
    fun resolve(
        installed: Boolean,
        disabled: Boolean,
        sdkInt: Int,
        payloadSha: String?,
        installedSha: String,
    ): State = when {
        sdkInt < MIN_SDK -> State.UNSUPPORTED
        !installed -> State.NOT_INSTALLED
        disabled -> State.DISABLED
        payloadSha == null -> State.APK_MISSING
        installedSha.isNotEmpty() && !payloadSha.equals(installedSha, ignoreCase = true) -> State.UPDATE_AVAILABLE
        else -> State.READY
    }
}
