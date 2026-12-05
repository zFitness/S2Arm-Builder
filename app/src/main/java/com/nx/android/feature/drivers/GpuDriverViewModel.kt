package com.nx.android.feature.drivers

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nx.android.R
import com.nx.android.core.ui.failureText
import com.nx.android.data.AppLocale
import com.nx.android.domain.drivers.DriverOption
import com.nx.android.domain.drivers.DriverRepository
import com.nx.android.domain.drivers.DriverState
import com.nx.android.domain.drivers.ProbeStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** 驱动选择页的一次状态（gpu-driver-select 简化拍板）：三选一 + 通道 + probe 简态 + 回执/红字 */
data class GpuDriverUiState(
    val state: DriverState = DriverState(),
    /** 上次起局：已加载 / 未生效 / 未知（读不到就未知，不伪造） */
    val probe: ProbeStatus.Kind = ProbeStatus.Kind.UNKNOWN,
    val probeKnown: Boolean = false,
    val busy: Boolean = false,
    /** 切换成功的生效提示，失败即清 */
    val receipt: String? = null,
    /** 失败红字（通道不可用 / 回读不一致） */
    val failure: String? = null,
)

/**
 * GPU 驱动三选一（gpu-driver-select 简化拍板）：设置页环境区驱动行点进来的页面。全局一处——
 * 这里写的 selected.txt 对通用 App 后续所有起局生效。
 */
@HiltViewModel
class GpuDriverViewModel @Inject constructor(
    private val repository: DriverRepository,
    private val locale: AppLocale,
) : ViewModel() {

    private val mutable = MutableStateFlow(GpuDriverUiState())
    val uiState: StateFlow<GpuDriverUiState> = mutable

    init {
        refresh()
    }

    /** 重进页面 / 操作完成后重读：通道状态、当前选择、probe 简态 */
    fun refresh() {
        viewModelScope.launch {
            // 通道层的任何失败都不许炸出协程（2026-12-05 真机闪退教训）：失败进 failure 红字
            runCatching { repository.refresh() }
                .onSuccess { publish { copy(state = repository.state.value) } }
                .onFailure { e ->
                    if (e is CancellationException) throw e
                    publish { copy(failure = failureText(locale, e)) }
                }
            loadProbe()
        }
    }

    /** 切到某一档（点选；系统 = 删 selected.txt，内置 = 装目录 + 写 selected.txt，全部带回读） */
    fun select(option: DriverOption) {
        if (mutable.value.busy) return
        publish { copy(busy = true, failure = null, receipt = null) }
        viewModelScope.launch {
            try {
                val r = runCatching { repository.select(option) }
                r.onSuccess {
                    publish { copy(receipt = locale.str(R.string.gpu_driver_receipt, label(option))) }
                }.onFailure { e ->
                    if (e is CancellationException) throw e
                    publish { copy(failure = failureText(locale, e)) }
                }
            } finally {
                runCatching { repository.refresh() }
                publish { copy(busy = false, state = repository.state.value) }
                loadProbe()
            }
        }
    }

    private suspend fun loadProbe() {
        val r = runCatching { repository.probeStatus() }
        r.onSuccess { probe ->
            publish { copy(probe = probe.kind, probeKnown = probe.kind != ProbeStatus.Kind.UNKNOWN) }
        }.onFailure { e ->
            if (e is CancellationException) throw e
            publish { copy(probeKnown = false, failure = failureText(locale, e)) }
        }
    }

    /** 选项的显示名（回执用；界面行由 UI 层用资源拼） */
    fun label(option: DriverOption): String = when (option) {
        DriverOption.SYSTEM -> locale.str(R.string.gpu_driver_system)
        DriverOption.TURNIP_GEN8 -> locale.str(R.string.gpu_driver_option_gen8)
        DriverOption.TURNIP_R2 -> locale.str(R.string.gpu_driver_option_r2)
    }

    /** 状态只在 IO 完成点上整块放（字段由调用处的 copy 写明） */
    private fun publish(transform: GpuDriverUiState.() -> GpuDriverUiState) {
        mutable.value = mutable.value.transform()
    }
}
