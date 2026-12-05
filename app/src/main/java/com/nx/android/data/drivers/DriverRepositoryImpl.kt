package com.nx.android.data.drivers

import android.content.Context
import com.nx.android.core.di.IoDispatcher
import com.nx.android.data.PrefsStore
import com.nx.android.domain.drivers.ChannelState
import com.nx.android.domain.drivers.DriverOption
import com.nx.android.domain.drivers.DriverRepository
import com.nx.android.domain.drivers.DriverState
import com.nx.android.domain.drivers.ProbeStatus
import com.nx.android.domain.drivers.ShizukuStatus
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * GPU 驱动三选一（gpu-driver-select 简化拍板，2026-12-05）：
 *  - 写入只走 Shizuku（UserService 以 shell uid 跑本 app 的 AIDL 文件操作；root 用户在 Shizuku
 *    app 里自己点 root 启动，builder 不做 su 兜底），目标 = 通用 App（org.s2arm.android）外部
 *    目录的 gpu_drivers/。路径不硬编码——从 builder 自己的 externalFilesDir 学出模板再换包名。
 *  - 目录契约：gpu_drivers/<前缀>-<zip sha256 前 8>/{meta.json, *.so} 平铺；selected.txt 值 =
 *    驱动目录绝对路径（运行时读到 /storage/ 开头会自己复制进内部私有目录再加载——shell 只需写
 *    外部目录）；写后回读校验。
 *  - 通道不可用时选择按本地记忆显示（verified = false），UI 如实标注。
 */
@Singleton
class DriverRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val prefs: PrefsStore,
    private val write: DriverWriteChannel,
    private val shizuku: ShizukuChannel,
    @IoDispatcher private val io: CoroutineDispatcher,
) : DriverRepository {

    /**
     * 通用 App 的外部 files 目录：/storage/emulated/<user>/Android/data/org.s2arm.android/files。
     * 从 builder 自己的 getExternalFilesDir(null) 学出模板再换包名，不硬编码 /storage/emulated/0。
     */
    private val universalFiles: String by lazy {
        val mine = context.getExternalFilesDir(null)
            ?: throw IOException("外部存储不可用，写不了驱动目录")
        // mine = .../Android/data/com.s2arm.builder/files → 两级上去是 .../Android/data
        val dataDir = mine.parentFile?.parentFile
            ?: throw IOException("外部存储路径异常（${mine.path}），写不了驱动目录")
        File(dataDir, "org.s2arm.android/files").path
    }

    private val gpuDriversDir: String get() = "$universalFiles/gpu_drivers"

    private val mutableState = MutableStateFlow(DriverState())
    override val state: StateFlow<DriverState> = mutableState
    private val lock = Mutex()

    override suspend fun refresh() = withContext(io) {
        lock.withLock { refreshLocked() }
    }

    override suspend fun select(option: DriverOption): Result<Unit> = withContext(io) {
        lock.withLock {
            runCatching {
                if (option == DriverOption.SYSTEM) {
                    write.selectSystem(gpuDriversDir)
                } else {
                    installAndSelect(option)
                }
                prefs.put(PrefsStore.DRIVER_SELECTED, option.name)
                refreshLocked()
            }.onFailure { refreshLocked() }
        }
    }

    override suspend fun probeStatus(): ProbeStatus = withContext(io) {
        try {
            // 尾部 16 KB（追加式文件，最近一次起局在末尾）；无文件 = null = 还没起过局
            ProbeResult.parse(write.probeTail(gpuDriversDir, ProbeResult.TAIL_BYTES))
        } catch (e: ChannelUnavailable) {
            // 读不到就明说（未知），不伪造
            ProbeStatus(ProbeStatus.Kind.UNKNOWN)
        } catch (e: IOException) {
            // 通道层的其余失败（绑定失败 / 远程异常等）同样不许炸出去：2026-12-05 真机闪退的
            // 教训——授权回调刚把通道点活，绑定的锅不许从 probeStatus 一路漏到主线程
            ProbeStatus(ProbeStatus.Kind.UNKNOWN)
        }
    }

    // ---- 内部（持锁调用） ----

    /** 解包内置 zip → 写驱动目录（回读校验）→ 写 selected.txt（回读校验） */
    private fun installAndSelect(option: DriverOption) {
        val zip = assetZip(BuiltinDrivers.asset(option))
        val dirName = BuiltinDrivers.dirName(option, zip)
        val stage = File(context.cacheDir, "gpu-stage/$dirName").apply {
            deleteRecursively(); mkdirs()
        }
        try {
            unpackTo(zip, stage)
            write.installDir(stage, gpuDriversDir, dirName)
            write.selectDriver(gpuDriversDir, dirName)
        } finally {
            stage.deleteRecursively()
        }
    }

    /** 内置 zip 是自己构建期 sha256 钉过的，解包不做导入式校验：条目平铺落盘，点文件跳过 */
    private fun unpackTo(zip: File, dir: File) {
        java.util.zip.ZipFile(zip).use { zf ->
            for (entry in zf.entries().asSequence()) {
                if (entry.isDirectory) continue
                val name = entry.name.substringAfterLast('/')
                if (name.isEmpty() || name.startsWith(".")) continue
                val out = File(dir, name)
                if (out.exists()) out.delete()
                zf.getInputStream(entry).use { input ->
                    out.outputStream().use { input.copyTo(it) }
                }
            }
        }
    }

    private fun refreshLocked() {
        val channel = ChannelState(
            // status() 里的包可见性 / binder 查询理论上也能抛（ROM 差异）：兜成 NOT_INSTALLED，
            // 不让通道探测把整个刷新带崩
            shizuku = runCatching { shizuku.status() }.getOrDefault(ShizukuStatus.NOT_INSTALLED),
        )
        val ops = write.opsOrNull()
        var selected = runCatching {
            DriverOption.valueOf(prefs.str(PrefsStore.DRIVER_SELECTED, DriverOption.SYSTEM.name))
        }.getOrDefault(DriverOption.SYSTEM)
        var verified = false
        if (ops != null) {
            runCatching {
                selected = BuiltinDrivers.optionOfSelectedValue(write.selectedValue(gpuDriversDir))
                verified = true
                prefs.put(PrefsStore.DRIVER_SELECTED, selected.name)
            }
        }
        mutableState.value = DriverState(selected = selected, verified = verified, channel = channel)
    }

    /** assets 里的内置 zip 拷到缓存再解（ZipFile 要真实文件路径；hash 也按这份字节算） */
    private fun assetZip(asset: String): File {
        val name = asset.substringAfterLast('/')
        val out = File(File(context.cacheDir, "gpu-assets").apply { mkdirs() }, name)
        if (!out.isFile || out.length() == 0L) {
            context.assets.open(asset).use { input ->
                out.outputStream().use { input.copyTo(it) }
            }
        }
        return out
    }
}

@Module
@InstallIn(SingletonComponent::class)
object DriverChannelModule {

    @Provides
    @Singleton
    fun provideShizukuChannel(@ApplicationContext context: Context): ShizukuChannel =
        ShizukuChannel(context)

    /** 简化拍板：只走 Shizuku（candidates 保留列表形，便于测试注入假通道） */
    @Provides
    @Singleton
    fun provideDriverWriteChannel(shizuku: ShizukuChannel): DriverWriteChannel =
        DriverWriteChannel(listOf(shizuku))
}

@Module
@InstallIn(SingletonComponent::class)
abstract class DriverDataModule {
    @Binds
    @Singleton
    abstract fun bindDriverRepository(impl: DriverRepositoryImpl): DriverRepository
}
