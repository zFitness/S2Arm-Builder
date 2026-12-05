package com.nx.android.domain.drivers

/**
 * 上次起局的驱动加载结果（gpu-driver-select 简化拍板）：一行三态，读不到就「未知」，不伪造。
 * 依据是通用 App 写的 gpu_drivers/probe-result.txt 尾部最近一段。
 */
data class ProbeStatus(
    val kind: Kind,
) {
    enum class Kind {
        /** 尾部最近一段有 adrenotools_open_libvulkan=ok——外挂驱动已加载 */
        LOADED,
        /** 尾部最近一段有【红】驱动加载失败——回落了系统驱动 */
        NOT_EFFECTIVE,
        /** 没起过局 / 无新结论 / 通道读不到——如实未知 */
        UNKNOWN,
    }
}
