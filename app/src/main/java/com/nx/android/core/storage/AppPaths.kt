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
    // The payload's archive lands these beside rootfs/ and tool/; the environment's rebuild replaces them
    // (s2a/EnvPayload.replaced) and never touches build/.

    val engine = File(files, "s2a-engine")   // the prebuilt game engine (engine.apk)
    val fonts = File(files, "s2a-fonts")     // the fonts the packaging embeds

    /** One build's workspace: the copied game source, the keys, the output. Never touched by an env rebuild. */
    val build = File(files, "build")
    val buildSrc = File(build, "src")

    /** The one keys file the app keeps: picked once, copied here, remembered for good (data/KeysStore). */
    val buildKeys = File(build, "prod.keys")

    /** The build output goes straight to shared storage (the app holds the all-files grant): the release is
     *  renamed (same filesystem, no copy) into Games/<title id>/ for the game app's in-place registration. */
    val extRoot = File(android.os.Environment.getExternalStorageDirectory(), "S2Arm")
    val buildOut = File(extRoot, "build")
    val s2aGames = File(extRoot, "Games")

    // the guest programs' entry points (the loader starts them all: Android has no /lib)
    val loader = File(rootfs, "usr/lib/aarch64-linux-gnu/ld-linux-aarch64.so.1")
    val python = File(rootfs, "usr/bin/python3.13")
    val bash = File(rootfs, "usr/bin/bash")
    val dotnet = File(tool, "toolchain/dotnet/dotnet")
    val rewriter = File(tool, "s2a-rewrite")
    val nxUnpack = File(tool, "nx_unpack/nx_unpack")
    val interpPath = "${rootfs.absolutePath}/usr/lib/aarch64-linux-gnu/ld-linux-aarch64.so.1"
}
