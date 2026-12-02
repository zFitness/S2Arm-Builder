package com.nx.android.s2a

import android.content.Context
import java.io.File

/** The app-private paths the builder uses. The live environment mechanism (s2a/Env.kt) reads these;
 *  the app's own features read core/storage/AppPaths.kt — both derive from context.filesDir. */
class AppPaths(context: Context) {
    val files = context.filesDir
    val rootfs = File(files, "rootfs")
    val tool = File(files, "tool")
    val engine = File(files, "s2a-engine")
    val fonts = File(files, "s2a-fonts")
    val home = File(files, "home")
    val tmp = File(files, "tmp")

    /** One build's workspace: the copied game source, the keys, the output. */
    val build = File(files, "build")
    val buildSrc = File(build, "src")
    val buildKeys = File(build, "prod.keys")

    /** The build output goes straight to shared storage (the app holds the all-files grant):
     *  the release is renamed (same filesystem, no copy) into Games/<title id>/ for the game
     *  app's in-place registration — no private copy, no import. */
    val extRoot = File(android.os.Environment.getExternalStorageDirectory(), "S2Arm")
    val buildOut = File(extRoot, "build")
    val s2aGames = File(extRoot, "Games")

    val loader = File(rootfs, "usr/lib/aarch64-linux-gnu/ld-linux-aarch64.so.1")
    val python = File(rootfs, "usr/bin/python3.13")
    val bash = File(rootfs, "usr/bin/bash")
    val dotnet = File(tool, "toolchain/dotnet/dotnet")
    val rewriter = File(tool, "s2a-rewrite")
    val nxUnpack = File(tool, "nx_unpack/nx_unpack")
    val interpPath = "${rootfs.absolutePath}/usr/lib/aarch64-linux-gnu/ld-linux-aarch64.so.1"
}
