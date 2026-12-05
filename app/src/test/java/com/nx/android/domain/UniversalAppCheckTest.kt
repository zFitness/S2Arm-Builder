package com.nx.android.domain

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 通用 App 的安装态机（portrait-three-page-shell S2）：设置的环境分区与引导步共用这一个判定。
 * 指纹 = 载荷 APK 的 sha256；上次安装记录为空时不虚报「有新版」。
 */
class UniversalAppCheckTest {

    private fun resolve(
        installed: Boolean = true,
        disabled: Boolean = false,
        sdkInt: Int = 34,
        payloadSha: String? = "aa11",
        installedSha: String = "aa11",
    ) = UniversalAppCheck.resolve(installed, disabled, sdkInt, payloadSha, installedSha)

    @Test
    fun `a device below the minSdk is unsupported regardless of installs`() {
        assertEquals(UniversalAppCheck.State.UNSUPPORTED, resolve(sdkInt = 33, installed = false))
        assertEquals(UniversalAppCheck.State.UNSUPPORTED, resolve(sdkInt = 33))
    }

    @Test
    fun `not installed is not installed`() {
        assertEquals(UniversalAppCheck.State.NOT_INSTALLED, resolve(installed = false))
    }

    @Test
    fun `disabled says so even when the fingerprints agree`() {
        assertEquals(UniversalAppCheck.State.DISABLED, resolve(disabled = true))
    }

    @Test
    fun `a missing payload apk is missing, not ready`() {
        assertEquals(UniversalAppCheck.State.APK_MISSING, resolve(payloadSha = null))
    }

    @Test
    fun `matching fingerprints are ready`() {
        assertEquals(UniversalAppCheck.State.READY, resolve(payloadSha = "bb22", installedSha = "bb22"))
    }

    @Test
    fun `a payload newer than the install is an update available`() {
        assertEquals(UniversalAppCheck.State.UPDATE_AVAILABLE, resolve(payloadSha = "cc33", installedSha = "aa11"))
    }

    @Test
    fun `no recorded fingerprint never claims an update`() {
        // 旧版本升级上来（从没走过安装链）：就算指纹不同也无从断言「有新版」，按就绪处理
        assertEquals(UniversalAppCheck.State.READY, resolve(installedSha = ""))
    }

    @Test
    fun `the fingerprint comparison ignores case`() {
        assertEquals(UniversalAppCheck.State.READY, resolve(payloadSha = "AA11", installedSha = "aa11"))
    }
}
