package com.nx.android.data.playback

import com.nx.android.core.di.IoDispatcher
import com.nx.android.domain.playback.EnvSwitchChoice
import com.nx.android.domain.playback.RunOptionsRepository
import com.nx.android.domain.playback.RunOptionsSnapshot
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@Singleton
class RunOptionsRepositoryImpl @Inject constructor(
    @IoDispatcher private val io: CoroutineDispatcher,
) : RunOptionsRepository {
    private val locks = ConcurrentHashMap<String, Mutex>()

    override suspend fun read(pack: File): RunOptionsSnapshot = withContext(io) {
        lock(pack).withLock { snapshot(pack) }
    }

    override suspend fun update(
        pack: File, language: String?,
        replay: EnvSwitchChoice, menuButton: EnvSwitchChoice, movieFast: EnvSwitchChoice,
        externalDisplay: Boolean,
    ): RunOptionsSnapshot = withContext(io) {
        lock(pack).withLock {
            PackEnvStore.set(pack, language, replay, menuButton, movieFast, externalDisplay)
            snapshot(pack)
        }
    }

    private fun lock(pack: File): Mutex = locks.computeIfAbsent(pack.canonicalPath) { Mutex() }

    // 数据包 env.txt 的默认驱动（applyDefaultDriver / DM_VK_DRIVER 行）已随 gpu-driver-select 3.3
    // 下线：两件套世界里通用 App 不读数据包 env.txt，驱动选择收敛到全局 selected.txt。

    private fun snapshot(pack: File): RunOptionsSnapshot = RunOptionsSnapshot(
        languages = PackEnvStore.languages(pack),
        language = PackEnvStore.language(pack),
        replay = PackEnvStore.mtReplay(pack),
        menuButton = PackEnvStore.menuButton(pack),
        movieFast = PackEnvStore.movieFast(pack),
        externalDisplay = PackEnvStore.externalDisplay(pack),
    )
}

@Module
@InstallIn(SingletonComponent::class)
abstract class RunOptionsDataModule {
    @Binds
    @Singleton
    abstract fun bindRunOptionsRepository(impl: RunOptionsRepositoryImpl): RunOptionsRepository
}
