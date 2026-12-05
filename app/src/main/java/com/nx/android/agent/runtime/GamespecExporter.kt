package com.nx.android.agent.runtime

import android.content.Context
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 空壳编译桩（port-nx2a-app-shell，design D2）：agent 子系统已砍。逻辑体不可用；最后一个调用方
 * （设置 → 构建核心 管理页）已随构建包子系统砍除（prune-porter-residue 2.2），本类暂无引用点，
 * 保留作桩——待 S2Arm 对应物接入后恢复。
 */
@Singleton
class GamespecExporter @Inject constructor() {

    suspend fun exportBuildCore(context: Context, titleId: String, configFolder: String): Result<File> =
        throw UnsupportedOperationException("agent 子系统已砍（port-nx2a-app-shell）：导出构建包待 S2Arm 对应物接入后恢复")
}
