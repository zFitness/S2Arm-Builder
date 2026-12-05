package com.nx.android.data.drivers

import com.nx.android.domain.drivers.DriverOption
import com.nx.android.domain.drivers.ProbeStatus
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 简化后的开关状态机（gpu-driver-select 简化拍板）：selected.txt 尾段 → 三选一回指；probe
 * 尾部 → 三态。两件都是纯函数。
 */
class DriverSwitchTest {

    // ---- 三选一回指 ----

    @Test
    fun `no selected txt means the system driver`() {
        assertEquals(DriverOption.SYSTEM, BuiltinDrivers.optionOfSelectedValue(null))
        assertEquals(DriverOption.SYSTEM, BuiltinDrivers.optionOfSelectedValue(""))
    }

    @Test
    fun `a built-in dir name resolves by prefix, hash included`() {
        assertEquals(DriverOption.TURNIP_GEN8,
            BuiltinDrivers.optionOfSelectedValue("/storage/emulated/0/Android/data/org.s2arm.android/files/gpu_drivers/Turnip_Gen8_V39-572e415c"))
        assertEquals(DriverOption.TURNIP_R2,
            BuiltinDrivers.optionOfSelectedValue("/storage/emulated/0/Android/data/org.s2arm.android/files/gpu_drivers/Turnip_v27.0.0-R2-8d30be02"))
    }

    @Test
    fun `the prefix outlives a content change - a newer build keeps the same option`() {
        // builder 升级换 zip（hash 变）：前缀不变，回指仍是同一档
        assertEquals(DriverOption.TURNIP_GEN8,
            BuiltinDrivers.optionOfSelectedValue("/ufs/gpu_drivers/Turnip_Gen8_V39-deadbeef"))
    }

    @Test
    fun `a hand-written value pointing elsewhere reads as the system driver`() {
        // adb 手写 selected.txt 指到别的目录：不冒充任何一档（probe 状态行仍如实反映上次起局）
        assertEquals(DriverOption.SYSTEM,
            BuiltinDrivers.optionOfSelectedValue("/ufs/gpu_drivers/custom_driver"))
    }

    @Test
    fun `dir names carry the zip content hash`() {
        // 目录名 = <前缀>-<sha256 前 8 位>：内容换（builder 升级）目录名跟着变，规避运行时
        // 内部暂存同名 stale 复制坑
        val zip = java.io.File.createTempFile("drv", ".zip").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        try {
            val name = BuiltinDrivers.dirName(DriverOption.TURNIP_GEN8, zip)
            junit.framework.Assert.assertTrue("dirName=$name", name.matches(Regex("Turnip_Gen8_V39-[0-9a-f]{8}")))
            // 同内容同名：hash 稳定
            assertEquals(name, BuiltinDrivers.dirName(DriverOption.TURNIP_GEN8, zip))
        } finally {
            zip.delete()
        }
    }

    // ---- probe 三态 ----

    @Test
    fun `probe loaded`() {
        val raw = """
            选择=/ufs/gpu_drivers/Turnip_Gen8_V39-572e415c（来源 外部目录 selected.txt）
            libadrenotools=ok
            adrenotools_open_libvulkan=ok
            探针设备 1/1：Adreno (TM) 830v1 | driver=turnip Mesa driver（Mesa 27.0.0-devel）| api=1.4.367 vendor=0x5143 device=0x1
        """.trimIndent()
        assertEquals(ProbeStatus.Kind.LOADED, ProbeResult.parse(raw).kind)
    }

    @Test
    fun `probe not effective`() {
        val raw = """
            选择=/ufs/gpu_drivers/Broken-deadbeef（来源 外部目录 selected.txt）
            【红】驱动加载失败：adrenotools 加载 …/Broken/libvulkan_freedreno.so 失败（来源 外部目录 selected.txt）；回落系统驱动
        """.trimIndent()
        assertEquals(ProbeStatus.Kind.NOT_EFFECTIVE, ProbeResult.parse(raw).kind)
    }

    @Test
    fun `probe unknown when unreadable, absent or inconclusive`() {
        // 读不到 / 没起过局
        assertEquals(ProbeStatus.Kind.UNKNOWN, ProbeResult.parse(null).kind)
        assertEquals(ProbeStatus.Kind.UNKNOWN, ProbeResult.parse("").kind)
        // 最近一段没给结论（装载中途读到）——不猜
        assertEquals(ProbeStatus.Kind.UNKNOWN,
            ProbeResult.parse("选择=/ufs/gpu_drivers/Turnip_Gen8_V39-1（来源 外部目录 selected.txt）\n加载目录=/data/…\n").kind)
        // 尾部最近一段赢：旧段成功、新段切回系统驱动 → 未知（系统驱动在跑不算未生效）
        assertEquals(ProbeStatus.Kind.UNKNOWN, ProbeResult.parse("adrenotools_open_libvulkan=ok\n选择：未设置\n").kind)
    }
}
