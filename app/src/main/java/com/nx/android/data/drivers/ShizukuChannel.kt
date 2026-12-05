package com.nx.android.data.drivers

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import com.nx.android.domain.drivers.ShizukuStatus
import rikka.shizuku.Shizuku
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Shizuku 写通道（gpu-driver-select 2.4 / D3 主通道）：bindUserService 把 [DriverFileOpsService]
 * 挂到 shell uid 进程上，每个操作现连现用（5 秒连不上按失败上抛，不静默换通道）。状态三态
 * （未装 / 未启动 / 未授权）从这里出——UI 的引导链按 [status] 分支；Sui（root 玩家的 Magisk
 * 模块）算 READY（provider 自动初始化，装了即免启动）。
 */
class ShizukuChannel(private val context: Context) : DriverFileOps {

    override val channel = "Shizuku"

    private fun shizukuInstalled(): Boolean =
        context.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE) != null

    /**
     * 三态判据（D4）。Sui（root 玩家的 Magisk 模块）装了即免启动：NxApp 里 Sui.init 过后
     * binder 就在，pingBinder 为真时 Sui 与 Shizuku 走同一条授权流；binder 不在且 Shizuku
     * app 也没装才报「未装」。
     */
    fun status(): ShizukuStatus = when {
        Shizuku.pingBinder() -> when {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> ShizukuStatus.READY
            else -> ShizukuStatus.NOT_AUTHORIZED
        }
        shizukuInstalled() -> ShizukuStatus.NOT_RUNNING
        else -> ShizukuStatus.NOT_INSTALLED
    }

    override fun probe(): Boolean = status() == ShizukuStatus.READY

    /** 现连现用一个 shell 侧的 IDriverFileOps */
    private fun ops(): IDriverFileOps {
        val binderRef = AtomicReference<android.os.IBinder?>(null)
        val latch = CountDownLatch(1)
        val args = Shizuku.UserServiceArgs(
            ComponentName(context, DriverFileOpsService::class.java))
            .tag("driver-file-ops")
            // UserService 进程名后缀：UserServiceArgs.forAdd() 对它是强制的（缺了直接 NPE，
            // 2026-12-05 真机闪退的根因之一），Shizuku 用它拼 UserService 的进程名
            .processNameSuffix("driver_ops")
            .version(1)
        val connection = object : android.content.ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: android.os.IBinder?) {
                binderRef.set(service)
                latch.countDown()
            }
            override fun onServiceDisconnected(name: ComponentName?) {
                binderRef.set(null)
            }
            override fun onBindingDied(name: ComponentName?) {
                binderRef.set(null)
                latch.countDown()
            }
        }
        try {
            Shizuku.bindUserService(args, connection)
        } catch (e: Throwable) {
            throw IOException("Shizuku：绑定 UserService 失败（${e.message}）", e)
        }
        try {
            if (!latch.await(5, TimeUnit.SECONDS)) {
                throw IOException("Shizuku：UserService 5 秒没连上（重试或重启一次 Shizuku）")
            }
            val binder = binderRef.get()
                ?: throw IOException("Shizuku：UserService 没给出 binder")
            return IDriverFileOps.Stub.asInterface(binder)
                ?: throw IOException("Shizuku：UserService binder 类型不对")
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IOException("Shizuku：等待 UserService 被打断", e)
        }
    }

    // ---- IDriverFileOps 的投影：每次操作现开现用，RemoteException 翻成带通道名的 IOException ----

    override fun mkdirs(path: String) = withOps { it.mkdirs(path) }

    override fun writeFileFrom(path: String, source: File) = withOps { svc ->
        // 8 MB 级的 .so 走 fd 过 binder：无 1 MB 事务上限，builder 不产生暂存副本
        ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            svc.writeFromFd(path, pfd)
        }
    }

    override fun deleteFile(path: String) = withOps { it.deleteFile(path) }
    override fun deleteDirRecursively(path: String) = withOps { it.deleteDirRecursively(path) }
    override fun listDir(path: String): List<String> = withOps { it.listDir(path) }
    override fun readFileTail(path: String, maxBytes: Int): String =
        withOps { it.readFileTail(path, maxBytes) }
    override fun fileSize(path: String): Long = withOps { it.fileSize(path) }
    override fun exists(path: String): Boolean = withOps { it.exists(path) }

    private inline fun <T> withOps(block: (IDriverFileOps) -> T): T {
        val svc = ops()
        return try {
            block(svc)
        } catch (e: RemoteException) {
            throw IOException("Shizuku：远程操作失败（${e.message}）", e)
        }
    }

    companion object {
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    }
}
