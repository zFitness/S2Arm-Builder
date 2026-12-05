package com.nx.android.domain.environment

/** Starts a Linux guest process with the app's private rootfs and toolchain environment. */
interface GuestProcessLauncher {
    fun guestEnv(): MutableMap<String, String>
    fun guest(args: List<String>, extra: Map<String, String> = emptyMap()): Process

    /**
     * Starts a guest program the way oneclick's bash starts its own children: directly, no loader
     * prefix on argv[0] — for native ELFs whose PT_INTERP the patch chain already rewrote to this
     * rootfs's loader (nx_unpack --inspect, the source scan's recognizer).
     */
    fun guestDirect(args: List<String>, extra: Map<String, String> = emptyMap()): Process = guest(args, extra)
}
