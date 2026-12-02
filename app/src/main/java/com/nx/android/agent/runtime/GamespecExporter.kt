package com.nx.android.agent.runtime

import android.content.Context
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 空壳编译桩（port-nx2a-app-shell，design D2）：agent 子系统已砍，本类只为保住引用点的编译
 * （feature/settings/BuildCoresViewModel 的导出构建包）。逻辑体不可用——设置里的构建包页
 * （Build packs）入口已隐藏，正常路径到不了这里。待 S2Arm 对应物接入后恢复。
 */
@Singleton
class GamespecExporter @Inject constructor() {

    suspend fun exportBuildCore(context: Context, titleId: String, configFolder: String): Result<File> =
        throw UnsupportedOperationException("agent 子系统已砍（port-nx2a-app-shell）：导出构建包待 S2Arm 对应物接入后恢复")
}
