package com.nx.android.data.drivers

import com.nx.android.domain.drivers.ProbeStatus

/**
 * probe-result.txt 尾部最近一段的三态映射（gpu-driver-select 简化拍板）：已加载 / 未生效 / 未知。
 * 文件是运行时追加写的（每次起局一段），尾部即最近一次起局。读不到、没起过局、段落没结论——
 * 一律「未知」，不伪造。纯 JVM，三态各有单测。
 */
object ProbeResult {

    /** 尾部读取的字节数：文件越滚越大，最近一段足够（一段约 1 KB） */
    const val TAIL_BYTES = 16 * 1024

    private const val OK_MARKER = "adrenotools_open_libvulkan=ok"
    private const val RED_MARKER = "【红】"
    private val SEGMENT_STARTS = listOf("选择=", "选择：未设置")

    fun parse(raw: String?): ProbeStatus {
        if (raw.isNullOrBlank()) return ProbeStatus(ProbeStatus.Kind.UNKNOWN)
        val lines = raw.split('\n').map { it.trimEnd('\r') }
        // 最近一段的起点（两种段首：有选择 / 未设置；没有段落标记的旧文件就整篇看尾部）
        var start = lines.indexOfLast { line -> SEGMENT_STARTS.any { line.startsWith(it) } }
        if (start < 0) start = 0
        val segment = lines.subList(start, lines.size)
        return when {
            segment.any { it.contains(OK_MARKER) } -> ProbeStatus(ProbeStatus.Kind.LOADED)
            segment.any { it.contains(RED_MARKER) } -> ProbeStatus(ProbeStatus.Kind.NOT_EFFECTIVE)
            else -> ProbeStatus(ProbeStatus.Kind.UNKNOWN)
        }
    }
}
