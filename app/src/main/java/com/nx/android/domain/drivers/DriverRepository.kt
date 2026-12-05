package com.nx.android.domain.drivers

import kotlinx.coroutines.flow.StateFlow

/**
 * GPU 驱动三选一（gpu-driver-select 简化拍板）：全局一处，选择写通用 App 级的 selected.txt，
 * 对后续所有起局生效。构建卡与详情面板只读指示，不提供第二处写入口。
 *
 * 与上游（nx2androidX）的差异：上游 DriverRepository 带 release 下载语义与已装列表，本仓简化成
 * 三选一开关（系统 / Turnip Gen8 / Turnip R2），无列表、无导入、无移除。
 */
interface DriverRepository {

    /** 当前选择 + 通道现状 */
    val state: StateFlow<DriverState>

    /** 通道不可用时选择按本地记忆显示；重进页面重读一遍 */
    suspend fun refresh()

    /** 切到某一档：非系统项 = 解包内置 zip → 写通用 App gpu_drivers/ → 写 selected.txt（回读校验）；系统项 = 删 selected.txt */
    suspend fun select(option: DriverOption): Result<Unit>

    /** 上次起局的加载结果（一行三态；读不到 → UNKNOWN，不伪造） */
    suspend fun probeStatus(): ProbeStatus
}
