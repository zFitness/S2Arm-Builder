package com.nx.android.data

import com.nx.android.core.storage.AppPaths
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The one keys file the app keeps (swap-guest-env-to-s2arm): prod.keys is picked once and remembered for
 * good — the pick is copied into the app's own folder ([AppPaths.buildKeys]) and the app's setting points at
 * that copy, so the source file going away (a download cleaned up, an SD card pulled) breaks nothing and no
 * later build asks again. The settings page can clear the copy; the next build then asks once more.
 *
 * The copy is also what the R0-era app left behind: [adopt] recognizes an existing copy at the canonical
 * path and makes it the setting, so an update keeps the keys the player already picked.
 */
@Singleton
class KeysStore @Inject constructor(
    private val paths: AppPaths,
    private val prefs: PrefsStore,
) {
    /** Where the app's own copy lives */
    val canonical: File
        get() = paths.buildKeys

    /**
     * The stored copy becomes the setting when the setting is empty or points at a file that is gone.
     * Called at the app's start and whenever the environment's facts are read: it is cheap and idempotent.
     */
    fun adopt() {
        val current = prefs.keys
        if (current.isNotBlank() && File(current).isFile) return
        if (canonical.isFile) prefs.writeKeys(canonical.absolutePath)
    }

    /**
     * A new pick: copied into the app's own folder, and the setting points at the copy. A pick of the copy
     * itself (the player browsed into the app's folder) is not copied over itself.
     */
    fun import(source: File) {
        if (source.canonicalPath != canonical.canonicalPath) {
            canonical.parentFile?.mkdirs()
            // write beside it and rename: a copy cut short never poses as the keys file
            val tmp = File(canonical.parentFile, canonical.name + ".tmp")
            source.inputStream().use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
            if (!tmp.renameTo(canonical)) {
                tmp.copyTo(canonical, overwrite = true)
                tmp.delete()
            }
        }
        prefs.writeKeys(canonical.absolutePath)
    }

    /** The player clears the stored keys: the setting goes and the copy goes; the next build asks again. */
    fun clear() {
        canonical.delete()
        prefs.writeKeys("")
    }
}
