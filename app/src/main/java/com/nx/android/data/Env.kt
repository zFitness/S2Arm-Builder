package com.nx.android.data

import android.content.Context
import com.nx.android.domain.environment.EnvironmentSetup
import com.nx.android.domain.environment.GuestProcessLauncher
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The environment the S2Arm packaging runs in.
 *
 * The app is a shell: it unpacks the environment (the rootfs, the tool tree, the prebuilt engine and the
 * fonts, in one archive) into its files folder, and runs the S2Arm one-click packaging inside it. The guest
 * programs are Linux binaries: Android has no /lib and the guest is not a chroot, so they are started through
 * the rootfs's dynamic loader, and the programs the packaging starts itself (python, the .NET runtime, the
 * rewriter) get their interpreter path rewritten to the app's own rootfs.
 *
 * The mechanism is the S2Arm one (com.nx.android.s2a.Env): this class only puts it behind the app's
 * environment interfaces — the domain's contracts are unchanged, the data behind them is S2Arm's
 * (swap-guest-env-to-s2arm; the member-by-member mapping is the change's notes-env-mapping.md).
 */
@Singleton
class Env @Inject constructor(@ApplicationContext ctx: Context) : EnvironmentSetup, GuestProcessLauncher {

    private val s2a = com.nx.android.s2a.Env(ctx, com.nx.android.s2a.AppPaths(ctx))

    /** The environment is ready when the rootfs, the tool tree and the engine are there (the S2Arm 口径:
     *  python + bash + oneclick.sh + engine.apk — not the upstream porter/clang one) */
    override val ready: Boolean
        get() = s2a.ready

    /** What the guest self-check said (the screen shows it) */
    override val lastCheck: String
        get() = s2a.lastCheck

    /**
     * Whether the environment has to be built again: the app brought another one (the payload's stamp is not
     * the one the phone's environment was built with). A phone whose stamp matches keeps its tree — the
     * seconds-long path, no unpacking.
     */
    override fun needsRebuild(): Boolean = s2a.needsRebuild()

    /**
     * Builds the environment again, with the archive the app carries. The old tree goes first and the stamp
     * is written last: a build that was cut short is done again at the next start. Only the environment is
     * written: the build workspace (files/build — the game sources, the keys) is never touched.
     */
    override fun rebuild(onProgress: (Int) -> Unit) = s2a.rebuild(onProgress)

    /**
     * Rewrites the interpreter of the programs that are started in the guest (python, the .NET runtime, the
     * rewriter): Android has no /lib, so their own path is pointed at this phone's loader. Idempotent.
     */
    override fun patchInterpreters() = s2a.patchInterpreters()

    /** The environment every guest program gets: the S2Arm set (S2A_PY / S2A_ANDROID_ENGINE /
     *  S2A_PREBUILT_TOOLS / S2A_MEM_TOTAL_GB / S2A_MEM_AVAIL_MB / PERL5LIB / LD_LIBRARY_PATH, and
     *  PATH / HOME / TMPDIR beside them) */
    override fun guestEnv(): MutableMap<String, String> = s2a.guestEnv()

    /**
     * Starts a guest program through the rootfs's loader: [args]' first element is the program's own path
     * (the S2Arm way — the packaging's one-click runs as `loader bash oneclick.sh …`), [extra] rides on top
     * of [guestEnv].
     */
    override fun guest(args: List<String>, extra: Map<String, String>): Process =
        s2a.guestRun(*args.toTypedArray(), extra = extra)

    /** Direct (no loader prefix): the guest's own form for native ELFs with a patched PT_INTERP. */
    override fun guestDirect(args: List<String>, extra: Map<String, String>): Process =
        s2a.guestRunDirect(*args.toTypedArray(), extra = extra)

    // ---- the facts the environment pages show (the S2Arm 口径) ------------------------------------------------

    /** The stamp the app's payload carries (empty when the app carries none) */
    override val payloadStamp: String
        get() = s2a.payloadStamp()

    /** The stamp the phone's environment was built with (empty when it was never built) */
    val storedStamp: String
        get() = s2a.storedPayloadStamp()

    /** How much space the environment needs unpacked (the payload manifest's payload_bytes) */
    val payloadBytes: Long
        get() = s2a.payloadBytes()
}

@Module
@InstallIn(SingletonComponent::class)
abstract class EnvironmentDataModule {
    @Binds
    @Singleton
    abstract fun bindEnvironmentSetup(impl: Env): EnvironmentSetup

    @Binds
    @Singleton
    abstract fun bindGuestProcessLauncher(impl: Env): GuestProcessLauncher
}
