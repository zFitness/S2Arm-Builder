package com.nx.android.data

/**
 * The tar reader is the S2Arm one (swap-guest-env-to-s2arm): the upstream reader dropped the ustar prefix
 * field — paths over 100 chars resolved to a bare file name and were silently skipped, 7307 entries in the
 * S2Arm payload (3279 regular files) — and copied hardlinks without their permissions, so a hardlinked
 * program (perl, getconf) lost its execute bit and PATH fell through to the host's toybox.
 *
 * The fixed implementation lives with the S2Arm mechanism (com.nx.android.s2a.Tar); this alias keeps the
 * app's own package the one place the features and the tests read it from.
 */
typealias Tar = com.nx.android.s2a.Tar
