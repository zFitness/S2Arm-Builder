package com.nx.android.core.storage

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/** The app-private paths shared by the porter, library and storage features. */
@Singleton
class AppPaths @Inject constructor(
    @ApplicationContext context: Context,
) {
    val files = context.filesDir
    val rootfs = File(files, "rootfs")
    val tool = File(files, "tool")

    /** 构建配置：一个游戏一个文件夹（清单 + profile/ + overlay/）。在 payload 替换区之外，环境重建不动它 */
    val configs = File(files, "configs")
    val home = File(files, "home")
    val nxHome = File(files, "nx2a")
    val tmp = File(files, "tmp")
    val ports = File(files, "ports")
    val work = File(files, "work")
    val runtimes = File(files, "runtimes")   // the games' runtimes, one folder per title ID (the launch loads it in place)
    val mods = File(files, "mods")   // the games' RomFS mods, one folder per title ID (data/Mods.kt), overlaid at the launch

    /**
     * The assistant's own folder, inside the player's nx2android folder ([nxHome]): the engine, its own
     * home, the models and the conversations.
     *
     * It lives there because the environment's rebuild throws away [rootfs], [tool] and the engine's own
     * folder ([agentRuntime]) and nothing else: what the player has (the imported profiles, the build
     * products, the NuGet cache) stays, and the assistant's data belongs beside it.
     */
    val agent = AgentLayout.agentDir(nxHome)
    val agentRuntime = AgentLayout.runtimeDir(agent)   // the engine binary and the manifest that says which one it is
    val agentWorkspace = AgentLayout.workspaceDir(agent) // the rendered conversations, the memory
    val agentModels = AgentLayout.modelsFile(agent) // the model profiles (the keys are encrypted)

    // ---- the S2Arm payload's own trees (swap-guest-env-to-s2arm) ---------------------------------------------
    // The payload's archive lands rootfs/ and s2a-fonts/ beside tool/; the engine and the rewriter live
    // inside the tool tree (tool/s2a/Binaries/...). The environment's rebuild replaces them
    // (s2a/EnvPayload.replaced) and never touches build/.

    val engine = File(tool, "s2a/Binaries/Android/engine")   // the prebuilt game engine (engine.apk)
    val fonts = File(files, "s2a-fonts")     // the fonts the packaging embeds

    /** One build's workspace: the copied game source, the keys, the output. Never touched by an env rebuild. */
    val build = File(files, "build")
    val buildSrc = File(build, "src")

    /** The one keys file the app keeps: picked once, copied here, remembered for good (data/KeysStore). */
    val buildKeys = File(build, "prod.keys")

    /**
     * The build output root (the one-click packaging's --out): app-private, NOT shared storage.
     * 现象：--out 指到 /sdcard（FUSE）时出包卡在播种的提交锁上直到超时。根因：构建核心的全部互斥
     * （flock_hold.py / package.py 的出包锁）走 flock(2)，而 /sdcard 的 FUSE 不实现 flock——
     * ENOSYS(38)，持锁进程崩成退出码 1，被当成「锁被占」死等（真机实测：同一只 flock_hold.py，
     * /sdcard 上 OSError 38，私有目录秒取）。做法：--out 留在 app 私有 ext4（R0 的实际口径，
     * files/build/out）；产物（一键出包的 android-delivery、两件套交付目录 delivery/）也在这里，
     * 交付进通用 App 导入文件夹是交付层的事。
     */
    val buildOut = File(build, "out")

    /** The shared-storage S2Arm root: Games/<title id>/ is where a finished release is registered in place
     *  (R4 的事；从私有 buildOut 过去是跨挂载点，rename 不成要拷）。 */
    val extRoot = File(android.os.Environment.getExternalStorageDirectory(), "S2Arm")
    val s2aGames = File(extRoot, "Games")

    /** 通用 App（swap-delivery-to-two-piece）：固定包名，包名派生规则已删（game-launch spec） */
    val universalPkg = "org.s2arm.android"

    /** 通用 App 的导入正门（TwoFileImport 监视文件夹）：免权限直写；App 未装时先建树，装好后生效 */
    val universalImportDir = File(
        android.os.Environment.getExternalStorageDirectory(),
        "Android/media/$universalPkg/放这里导入")

    /** 两件套的交付目录（组装桥 tools/two_piece.py 的落点，交付失败的源、重试入口） */
    val deliveryDir = File(buildOut, "delivery")

    // the guest programs' entry points (the loader starts them all: Android has no /lib)
    val loader = File(rootfs, "usr/lib/aarch64-linux-gnu/ld-linux-aarch64.so.1")
    val python = File(rootfs, "usr/bin/python3.13")
    val bash = File(rootfs, "usr/bin/bash")
    val dotnet = File(tool, "toolchain/dotnet/dotnet")
    val nxUnpack = File(tool, "nx_unpack/nx_unpack")
    val interpPath = "${rootfs.absolutePath}/usr/lib/aarch64-linux-gnu/ld-linux-aarch64.so.1"
}
