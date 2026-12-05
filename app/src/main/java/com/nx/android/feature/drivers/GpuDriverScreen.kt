package com.nx.android.feature.drivers

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nx.android.R
import com.nx.android.core.ui.LocalAppLocale
import com.nx.android.core.ui.components.NoteRow
import com.nx.android.core.ui.components.QuietButton
import com.nx.android.core.ui.theme.GlassPanel
import com.nx.android.core.ui.theme.NxPalette
import com.nx.android.domain.drivers.DriverOption
import com.nx.android.domain.drivers.ProbeStatus
import com.nx.android.domain.drivers.ShizukuStatus
import rikka.shizuku.Shizuku

/** Shizuku 授权请求码（页面内固定一个） */
private const val REQUEST_CODE = 6041

/**
 * GPU 驱动三选一（gpu-driver-select 简化拍板，2026-12-05）：系统驱动 / Turnip Gen8 v39 /
 * Turnip R2 v39，全局一处，点选即写（selected.txt，对通用 App 后续所有起局生效）。
 *
 * 通道只走 Shizuku（简化拍板；root 用户在 Shizuku app 里自己点 root 启动）：不可用时一句话
 * 提示 +「打开 Shizuku」直达 + 重启失效固定提醒，不展开。
 *
 * 状态一行三态：上次起局「已加载 / 未生效 / 未知」，读通用 App 写的 probe-result.txt 尾部，
 * 读不到就未知，不伪造。
 */
@Composable
fun GpuDriverScreen(onClose: () -> Unit) {
    val viewModel: GpuDriverViewModel = hiltViewModel()
    val ui by viewModel.uiState.collectAsStateWithLifecycle()

    // 每次进页面重读一遍：Shizuku 可能刚被启动（重启设备后再进来就是提示态）
    LaunchedEffect(Unit) { viewModel.refresh() }
    // Shizuku 授权框的结果回来刷新通道状态（拒绝后选项还在，可再次请求）
    DisposableEffect(viewModel) {
        val listener = Shizuku.OnRequestPermissionResultListener { _, _ -> viewModel.refresh() }
        Shizuku.addRequestPermissionResultListener(listener)
        onDispose { Shizuku.removeRequestPermissionResultListener(listener) }
    }

    Box(Modifier.fillMaxSize().background(NxPalette.Surface)) {
        Column(
            Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // 页头
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.gpu_driver_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onClose) { Icon(Icons.Filled.Close, stringResource(R.string.common_close)) }
            }
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (ui.busy) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(Modifier.height(16.dp), strokeWidth = 2.dp, color = NxPalette.Cream)
                        Text(stringResource(R.string.gpu_driver_switching), style = MaterialTheme.typography.bodySmall)
                    }
                }
                // 三选一
                GlassPanel(Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        OptionRow(DriverOption.SYSTEM, ui, viewModel,
                            note = stringResource(R.string.gpu_driver_system_note))
                        OptionRow(DriverOption.TURNIP_GEN8, ui, viewModel,
                            note = stringResource(com.nx.android.data.drivers.BuiltinDrivers.noteRes(DriverOption.TURNIP_GEN8)))
                        OptionRow(DriverOption.TURNIP_R2, ui, viewModel,
                            note = stringResource(com.nx.android.data.drivers.BuiltinDrivers.noteRes(DriverOption.TURNIP_R2)))
                        if (!ui.state.verified) {
                            NoteRow(stringResource(R.string.gpu_driver_unverified_note))
                        }
                    }
                }
                // Shizuku 不可用：一句话提示 + 直达（ready 时不出现）
                if (!ui.state.channel.ready) {
                    GlassPanel(Modifier.fillMaxWidth()) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                stringResource(
                                    when (ui.state.channel.shizuku) {
                                        ShizukuStatus.NOT_INSTALLED -> R.string.gpu_driver_channel_missing
                                        ShizukuStatus.NOT_RUNNING -> R.string.gpu_driver_channel_not_running
                                        else -> R.string.gpu_driver_channel_unauthorized
                                    }),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            NoteRow(stringResource(R.string.gpu_driver_restart_note))
                            val ctx = LocalContext.current
                            QuietButton(
                                stringResource(
                                    when (ui.state.channel.shizuku) {
                                        ShizukuStatus.NOT_AUTHORIZED -> R.string.gpu_driver_channel_grant
                                        else -> R.string.gpu_driver_channel_open
                                    }),
                                onClick = {
                                    when (ui.state.channel.shizuku) {
                                        // 服务在跑只差授权：弹 Shizuku 授权框；结果由页顶 listener 刷新
                                        ShizukuStatus.NOT_AUTHORIZED -> runCatching { Shizuku.requestPermission(REQUEST_CODE) }
                                        // 装了没启动：直达 Shizuku（无线调试启动一次）
                                        else -> ctx.packageManager
                                            .getLaunchIntentForPackage("moe.shizuku.privileged.api")
                                            ?.let { ctx.startActivity(it) }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
                // 上次起局一行三态
                GlassPanel(Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            stringResource(R.string.gpu_driver_status_section),
                            style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                        )
                        Text(
                            stringResource(
                                when {
                                    ui.probeKnown && ui.probe == ProbeStatus.Kind.LOADED -> R.string.gpu_driver_status_line_loaded
                                    ui.probeKnown && ui.probe == ProbeStatus.Kind.NOT_EFFECTIVE -> R.string.gpu_driver_status_line_not_effective
                                    else -> R.string.gpu_driver_status_line_unknown
                                }),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (ui.probeKnown && ui.probe == ProbeStatus.Kind.NOT_EFFECTIVE) NxPalette.Danger
                                    else MaterialTheme.colorScheme.onSurface,
                        )
                        NoteRow(stringResource(R.string.gpu_driver_status_note))
                    }
                }
                // 写完即生效提示 / 失败红字
                ui.receipt?.let { NoteRow(it) }
                ui.failure?.let {
                    Text(it, color = NxPalette.Danger, style = MaterialTheme.typography.bodySmall)
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}

/** 三选一的一行：当前项高亮勾出；点一下切过去（busy 时不动） */
@Composable
private fun OptionRow(option: DriverOption, ui: GpuDriverUiState,
                      viewModel: GpuDriverViewModel, note: String) {
    val selected = ui.state.selected == option
    val label = viewModel.label(option)
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(enabled = !ui.busy) { viewModel.select(option) }
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) NxPalette.Cream else MaterialTheme.colorScheme.onSurface,
            )
            if (note.isNotEmpty()) {
                Text(
                    note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (selected) {
            Text(
                stringResource(R.string.gpu_driver_in_use),
                style = MaterialTheme.typography.labelMedium,
                color = NxPalette.Cream,
            )
        }
    }
}
