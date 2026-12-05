package com.nx.android.domain.drivers

/**
 * GPU 驱动的三选一（gpu-driver-select 简化拍板，2026-12-05）：系统驱动 / 内置 Turnip Gen8 v39 /
 * 内置 Turnip R2 v39。没有列表、没有导入、没有移除——三个选项就是全部。
 */
enum class DriverOption {
    SYSTEM,
    TURNIP_GEN8,
    TURNIP_R2,
}
