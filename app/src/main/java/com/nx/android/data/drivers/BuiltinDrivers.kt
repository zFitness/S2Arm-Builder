package com.nx.android.data.drivers

import com.nx.android.domain.drivers.DriverOption
import com.nx.android.domain.drivers.ProbeStatus
import java.io.File

/**
 * 内置驱动清单（gpu-driver-select 简化拍板）：builder assets 里的两个 v39 zip
 * （StevenMXZ/Adreno-Tools-Drivers），构建期由 app/build.gradle.kts 的 downloadGpuDrivers 任务
 * 按 sha256 校验下载到 gitignore 的 .cache/。安装目录名带 zip 内容短 hash——builder 升级
 * （v40 同前缀）换内容时目录名跟着变，规避运行时内部暂存同名 stale 复制坑。
 */
object BuiltinDrivers {

    const val ASSETS_DIR = "gpu-drivers"

    /** zip 在 assets 里的路径 */
    fun asset(option: DriverOption): String = when (option) {
        DriverOption.TURNIP_GEN8 -> "$ASSETS_DIR/Turnip_Gen8_V39.zip"
        DriverOption.TURNIP_R2 -> "$ASSETS_DIR/Turnip_v27.0.0-R2.zip"
        DriverOption.SYSTEM -> throw IllegalArgumentException("系统驱动没有 zip")
    }

    /** 安装目录名前缀（尾段带 -<sha256 前 8 位>） */
    fun dirPrefix(option: DriverOption): String = when (option) {
        DriverOption.TURNIP_GEN8 -> "Turnip_Gen8_V39"
        DriverOption.TURNIP_R2 -> "Turnip_v27.0.0-R2"
        DriverOption.SYSTEM -> throw IllegalArgumentException("系统驱动没有目录")
    }

    /** 覆盖代际的一句说明（资源 id，UI 翻） */
    fun noteRes(option: DriverOption): Int = when (option) {
        DriverOption.TURNIP_GEN8 -> com.nx.android.R.string.gpu_driver_note_gen8
        DriverOption.TURNIP_R2 -> com.nx.android.R.string.gpu_driver_note_r2
        DriverOption.SYSTEM -> com.nx.android.R.string.gpu_driver_system_note
    }

    /**
     * 选择匹配（开关状态机，纯 JVM）：selected.txt 尾段按**前缀**回指选项——hash 随内容变，
     * 前缀随选项走。读不到文件 / 尾段不匹配任何内置前缀（adb 手写值）→ 系统驱动（UI 层仍有
     * probe 状态行如实反映上次起局加载了什么，不因匹配不到而撒谎）。
     */
    fun optionOfSelectedValue(value: String?): DriverOption {
        val name = value?.substringAfterLast('/') ?: return DriverOption.SYSTEM
        return when {
            name.startsWith(dirPrefix(DriverOption.TURNIP_GEN8) + "-") -> DriverOption.TURNIP_GEN8
            name.startsWith(dirPrefix(DriverOption.TURNIP_R2) + "-") -> DriverOption.TURNIP_R2
            else -> DriverOption.SYSTEM
        }
    }

    /** 安装目录名：<前缀>-<zip 内容 sha256 前 8 位> */
    fun dirName(option: DriverOption, zip: File): String =
        "${dirPrefix(option)}-${sha256Short(zip)}"

    fun sha256Short(zip: File): String =
        java.security.MessageDigest.getInstance("SHA-256").digest(zip.readBytes())
            .joinToString("") { "%02x".format(it) }.take(8)
}
