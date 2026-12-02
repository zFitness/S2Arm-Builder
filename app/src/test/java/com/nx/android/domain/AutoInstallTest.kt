package com.nx.android.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** `pm install` 输出判读（自动安装链的通道选择依据）：真机抓到的几种长相都得判对 */
class AutoInstallTest {

    @Test
    fun successPlain() {
        assertEquals(PmInstall.Success, parsePmInstall("Success", 0))
    }

    @Test
    fun successGluedToAvcLine() {
        // 真机（Y700，KernelSU）输出：SELinux 审计行不带换行，Success 粘在行尾
        val out = "avc: denied { read } for scontext=u:r:system_server:s0 " +
            "tcontext=u:object_r:fuse:s0 tclass=file permissive=1Success"
        assertEquals(PmInstall.Success, parsePmInstall(out, 0))
    }

    @Test
    fun downgradeFailureCarriesReason() {
        // 覆盖装 versionCode 不递增时的真实败因：如实带出来给卡上显示
        assertEquals(
            PmInstall.Failed("INSTALL_FAILED_VERSION_DOWNGRADE"),
            parsePmInstall("Failure [INSTALL_FAILED_VERSION_DOWNGRADE]", 1),
        )
    }

    @Test
    fun failureWithoutBracket() {
        val r = parsePmInstall("Failure INSTALL_FAILED_INVALID_URI", 1)
        assertTrue(r is PmInstall.Failed)
        assertEquals("INSTALL_FAILED_INVALID_URI", (r as PmInstall.Failed).reason)
    }

    @Test
    fun failureWinsOverSuccess() {
        // 输出里混进历史行时，失败必须被看见
        assertTrue(parsePmInstall("Success\nFailure [INSTALL_FAILED_OLDER_SDK]", 1) is PmInstall.Failed)
    }

    @Test
    fun suDeniedHasNoVerdict() {
        // su 被拒：pm 根本没跑，输出没有 Success/Failure —— 这是回退系统安装器的信号
        assertTrue(parsePmInstall("", 1) is PmInstall.NoVerdict)
    }

    @Test
    fun suMissingHasNoVerdict() {
        assertTrue(parsePmInstall("su: not found", 127) is PmInstall.NoVerdict)
    }
}
