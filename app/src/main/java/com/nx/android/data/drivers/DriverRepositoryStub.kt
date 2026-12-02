package com.nx.android.data.drivers

import com.nx.android.domain.drivers.Driver
import com.nx.android.domain.drivers.DriverRelease
import com.nx.android.domain.drivers.DriverRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 空壳编译桩（port-nx2a-app-shell，design D2）：GPU 驱动下载子系统（data/drivers 的实现与
 * feature/drivers 的页面）已砍——S2Arm 直连用系统 Vulkan。这里只保住 Hilt 图的绑定签名
 * （data/playback/RunOptionsRepositoryImpl 构造注入 DriverRepository）：列表为空、操作报失败。
 * 驱动下载入口（设置页驱动区、驱动页）已隐藏。待 S2Arm 对应物接入后恢复。
 */
@Singleton
class DriverRepositoryStub @Inject constructor() : DriverRepository {

    override val drivers: StateFlow<List<Driver>> = MutableStateFlow(emptyList())
    override val releases: List<DriverRelease> = emptyList()
    override val shippedRelease: DriverRelease
        get() = throw UnsupportedOperationException("驱动下载已砍（port-nx2a-app-shell）")

    override suspend fun refresh(): List<Driver> = emptyList()

    override suspend fun ensureShipped(): Boolean = false

    override suspend fun builtIn(): Driver? = null

    override suspend fun install(file: File): Result<Driver> =
        Result.failure(UnsupportedOperationException("驱动安装已砍（port-nx2a-app-shell）"))

    override suspend fun download(release: DriverRelease, onProgress: (Float) -> Unit): Result<Driver> =
        Result.failure(UnsupportedOperationException("驱动下载已砍（port-nx2a-app-shell）"))

    override suspend fun remove(id: String): Boolean = false

    override suspend fun shippedArchivePresent(): Boolean = false
}

@Module
@InstallIn(SingletonComponent::class)
abstract class DriverDataModule {
    @Binds
    @Singleton
    abstract fun bindDriverRepository(impl: DriverRepositoryStub): DriverRepository
}
