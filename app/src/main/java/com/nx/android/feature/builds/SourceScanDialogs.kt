package com.nx.android.feature.builds

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nx.android.R
import com.nx.android.appstate.SourceScanState
import com.nx.android.core.ui.LocalAppLocale
import com.nx.android.core.ui.theme.NxPalette
import kotlinx.coroutines.delay

/**
 * 源目录扫描的对话框（on-device-builder-source-scan，入口在游戏库页）：识别中的进度（逐文件、
 * 可取消）、登记结果页（发现即入库，无勾选 gate；带「去构建」显式跳转）、错误与「已取消」。
 */
@Composable
fun SourceScanDialogs(scan: SourceScanState, onToast: (String) -> Unit, onGoBuilds: () -> Unit = {}) {
    val locale = LocalAppLocale.current
    when (scan.phase) {
        SourceScanState.Phase.SCANNING -> {
            // 当前文件已跑秒数每秒跳一次（识别单个大 NSZ 可达几十秒，得让玩家看出它在干活）
            var tick by remember { mutableLongStateOf(0L) }
            LaunchedEffect(scan.current, scan.currentAt) {
                while (scan.phase == SourceScanState.Phase.SCANNING) { tick = System.currentTimeMillis(); delay(1000) }
            }
            val elapsed = if (scan.currentAt > 0) (tick - scan.currentAt) / 1000.0 else 0.0
            AlertDialog(
                onDismissRequest = { },
                title = { Text(locale.str(R.string.scan_progress, scan.done, scan.total)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        LinearProgressIndicator(
                            progress = { if (scan.total > 0) scan.done.toFloat() / scan.total else 0f },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(locale.str(R.string.scan_progress_current, scan.current,
                                String.format("%.1f", elapsed)),
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(scan.dir, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                },
                confirmButton = {
                    TextButton(onClick = { scan.cancel(); onToast(locale.str(R.string.scan_cancelled)) }) {
                        Text(locale.str(R.string.common_cancel))
                    }
                },
            )
        }
        // 登记结果页：发现即入库（无 gate），提示带「去构建」（显式跳转，不自动跳——页面定案）
        SourceScanState.Phase.ADDED -> AlertDialog(
            onDismissRequest = { scan.dismiss() },
            title = { Text(locale.str(R.string.scan_found_games, scan.games.size)) },
            text = { Text(locale.str(R.string.scan_added_counts, scan.added, scan.updated)) },
            confirmButton = {
                TextButton(onClick = { scan.dismiss(); onGoBuilds() }) {
                    Text(locale.str(R.string.lib_go_builds), color = NxPalette.Building,
                        fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { scan.dismiss() }) { Text(locale.str(R.string.common_ok)) }
            },
        )
        SourceScanState.Phase.ERROR -> AlertDialog(
            onDismissRequest = { scan.dismiss() },
            title = { Text(stringResource(R.string.lib_scan_import)) },
            text = { Text(scan.message) },
            confirmButton = {
                TextButton(onClick = { scan.dismiss() }) { Text(locale.str(R.string.common_ok)) }
            },
        )
        SourceScanState.Phase.IDLE -> Unit
    }
}
