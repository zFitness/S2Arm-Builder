package com.nx.android.s2a

import java.io.File

/**
 * The rule of the environment's build: the app carries the environment in one archive with a stamp;
 * when the phone's stamp differs, the environment is built again. (Adapted from nx2android's EnvPayload;
 * the live rule behind data/Env.kt — the domain's own EnvPayload stays for its JVM test.)
 */
object EnvPayload {

    fun stale(want: String, stored: String, environmentThere: Boolean): Boolean {
        if (want.isEmpty()) return false
        if (want == stored) return false
        return environmentThere
    }

    /** The folders a rebuild replaces: the environment itself, nothing else. The engine and the
     *  rewriter live inside the tool tree (tool/s2a/Binaries/...), so tool covers them. */
    fun replaced(paths: AppPaths): List<File> =
        listOf(paths.rootfs, paths.tool, paths.fonts)

    /** Top-level folders from older payload layouts that the current layout no longer produces:
     *  the engine used to live at files/s2a-engine, now at tool/s2a/Binaries/Android/engine. A
     *  rebuild deletes them once (idempotent); replaced() must not cover them — nothing rewrites them. */
    fun legacy(paths: AppPaths): List<File> =
        listOf(File(paths.files, "s2a-engine"))

    /** Where the archive's trees land: the first segment of an entry's path says which root it belongs to. */
    fun roots(paths: AppPaths): Map<String, File> = mapOf(
        "rootfs" to paths.rootfs,
        "tool" to paths.tool,
        "s2a-fonts" to paths.fonts,
    )
}
