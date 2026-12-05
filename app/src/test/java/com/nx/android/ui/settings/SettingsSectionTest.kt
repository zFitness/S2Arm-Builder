package com.nx.android.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 设置页的分区清单是写死的（spec: app-settings「分区清单固定」）：日志搬去了构建页，画面分区随旧前端的
 * 画面设置一起下线。
 *
 * port-nx2a-app-shell（design D2/D3）：驱动下载区、助手区、构建包（Build packs）页随被砍子系统隐藏，
 * 清单只剩环境 / 存储 / 关于；待 S2Arm 对应物接入后恢复。构建包管理页已随构建包子系统砍除
 * （prune-porter-residue 2.2）。
 *
 * build-to-play-automation：加「构建」分区（环境之后）——「构建后自动安装」开关住在这里。
 */
class SettingsSectionTest {

    @Test
    fun theSettingsPageHasFourSections() {
        assertEquals(
            listOf("ENVIRONMENT", "BUILD", "STORAGE", "ABOUT"),
            SettingsSection.entries.map { it.name },
        )
    }
}
