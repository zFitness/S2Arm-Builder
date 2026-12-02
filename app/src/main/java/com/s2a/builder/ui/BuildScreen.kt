package com.s2a.builder.ui

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.s2a.builder.BuildRunner
import com.s2a.builder.Env

private val Bg = Color(0xFF101418)
private val Card = Color(0xFF1B222B)
private val Accent = Color(0xFFFF8A00)
private val Dim = Color(0xFF8A949E)

/** The one page: pick the game and the keys, build, install. */
@Composable
fun BuildScreen(env: Env, envProgress: Int, runner: BuildRunner) {
    val ctx = LocalContext.current
    val pickGame = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(runner::pickGame) }
    val pickKeys = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(runner::pickKeys) }
    // the player may come back from the system settings with the grant just given
    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) runner.refreshStorage()
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Bg)
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("S2A 构建", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text("在手机上把 Switch 游戏出成安卓包（S2Arm 引擎路线）", color = Dim, fontSize = 13.sp)

        if (envProgress in 0..99) {
            Card {
                Text("正在准备构建环境… $envProgress%", color = Color.White, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(progress = { envProgress / 100f }, modifier = Modifier.fillMaxWidth())
            }
            return@Column
        }

        Card {
            Text("输入", color = Color.White, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            if (!runner.storageGranted) {
                Text(
                    "授予「所有文件访问」后选中的游戏直接原地读取，不再拷贝（6 GB 游戏省几分钟和双份空间）。",
                    color = Dim, fontSize = 12.sp,
                )
                Spacer(Modifier.height(6.dp))
                OutlinedButton(onClick = {
                    ctx.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        android.net.Uri.parse("package:${ctx.packageName}")))
                }) { Text("去授予（免拷贝）") }
                Spacer(Modifier.height(6.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { pickGame.launch(arrayOf("*/*")) }) { Text("选游戏（xci/nsp）") }
                Spacer(Modifier.width(10.dp))
                Text(runner.gameName.ifBlank { "未选" }, color = if (runner.gameName.isBlank()) Dim else Color.White,
                    fontSize = 13.sp, maxLines = 1)
                if (runner.gameDirect) Text("（免拷贝）", color = Color(0xFF7BD88F), fontSize = 12.sp)
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { pickKeys.launch(arrayOf("*/*")) }) { Text("选 prod.keys") }
                Spacer(Modifier.width(10.dp))
                Text(runner.keysName.ifBlank { "未选" }, color = if (runner.keysName.isBlank()) Dim else Color.White,
                    fontSize = 13.sp, maxLines = 1)
            }
        }

        Button(
            onClick = { runner.start() },
            enabled = runner.gameName.isNotBlank() && runner.keysName.isNotBlank() &&
                runner.phase != BuildRunner.Phase.RUNNING && env.ready,
            shape = RoundedCornerShape(50),
            colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color.Black),
            modifier = Modifier.fillMaxWidth().height(48.dp),
        ) {
            Text(
                when (runner.phase) {
                    BuildRunner.Phase.RUNNING -> "构建中…"
                    BuildRunner.Phase.FAILED -> "继续构建（续跑）"
                    else -> "开始构建"
                },
                fontWeight = FontWeight.Bold, fontSize = 16.sp,
            )
        }
        if (runner.phase == BuildRunner.Phase.FAILED || runner.phase == BuildRunner.Phase.DONE) {
            OutlinedButton(
                onClick = { runner.startClean() },
                enabled = runner.phase != BuildRunner.Phase.RUNNING,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("清空缓存，从头构建", fontSize = 13.sp) }
        }

        if (runner.phase != BuildRunner.Phase.IDLE) {
            Card {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("状态", color = Color.White, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        when (runner.phase) {
                            BuildRunner.Phase.RUNNING -> runner.stage
                            BuildRunner.Phase.DONE -> "✅ 完成"
                            BuildRunner.Phase.FAILED -> "🔴 失败"
                            else -> ""
                        },
                        color = when (runner.phase) {
                            BuildRunner.Phase.DONE -> Color(0xFF7BD88F)
                            BuildRunner.Phase.FAILED -> Color(0xFFFF6B6B)
                            else -> Accent
                        },
                        fontWeight = FontWeight.Bold,
                    )
                }
                if (runner.phase == BuildRunner.Phase.FAILED && runner.error.isNotEmpty()) {
                    Spacer(Modifier.height(6.dp))
                    Text(runner.error, color = Color(0xFFFF6B6B), fontSize = 13.sp)
                }
                if (runner.log.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    // a terminal: always scrolled to the newest line
                    val termScroll = rememberScrollState()
                    LaunchedEffect(runner.log.length) { termScroll.scrollTo(termScroll.maxValue) }
                    Text(
                        runner.log.takeLast(12000),
                        color = Color(0xFFB9C4CE), fontSize = 11.sp, fontFamily = FontFamily.Monospace,
                        lineHeight = 15.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(340.dp)
                            .background(Color(0xFF0A0D10), RoundedCornerShape(8.dp))
                            .padding(8.dp)
                            .verticalScroll(termScroll),
                    )
                }
            }
        }

        if (runner.phase == BuildRunner.Phase.DONE) {
            Card {
                Text("产物", color = Color.White, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(6.dp))
                Text("APK：${runner.apk?.name}（${(runner.apk?.length() ?: 0) / 1048576} MB）", color = Dim, fontSize = 12.sp)
                Text("资源包：${runner.resources?.absolutePath}", color = Dim, fontSize = 12.sp)
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = {
                        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", runner.apk!!)
                        ctx.startActivity(Intent(Intent.ACTION_VIEW).apply {
                            setDataAndType(uri, "application/vnd.android.package-archive")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                        })
                    },
                    shape = RoundedCornerShape(50),
                    colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Color.Black),
                    modifier = Modifier.fillMaxWidth().height(46.dp),
                ) { Text("安装游戏 APK", fontWeight = FontWeight.Bold) }
                Spacer(Modifier.height(6.dp))
                Text(
                    "装好后打开游戏 app，用「导入游戏包」选上面的资源目录（files/build/out/.../resources）。",
                    color = Dim, fontSize = 12.sp,
                )
            }
        }
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(Card, RoundedCornerShape(14.dp))
            .padding(14.dp),
    ) { content() }
}
