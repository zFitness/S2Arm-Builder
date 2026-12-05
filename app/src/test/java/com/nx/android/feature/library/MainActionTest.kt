package com.nx.android.feature.library

import com.nx.android.domain.GameStatus
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 库页的主动作：触屏的主按钮、手柄的确认键、提示条上的文案都走它，
 * 所以这里定死了，三处就不会走样。
 *
 * 有包「运行」（运行库过期也一样——游戏页的 Loading 自己重建），正在构建「查看构建」，
 * 没有包「构建」。已交付的卡：通用 App 装了「玩」（一键拉起通用 App 库页），没装「装」
 * （安装引导，一次；装完两件套导入即玩，回到「玩」）。没有「更新运行库」这个动作了。
 */
class MainActionTest {

    @Test
    fun `a finished port runs`() {
        assertEquals(MainAction.RUN, mainActionOf(GameStatus.DONE, universalReady = true))
    }

    @Test
    fun `a game that is being ported shows its build`() {
        assertEquals(MainAction.VIEW_BUILD, mainActionOf(GameStatus.PORTING, universalReady = true))
    }

    @Test
    fun `a game that was never ported is built`() {
        assertEquals(MainAction.BUILD, mainActionOf(GameStatus.NOT_PORTED, universalReady = true))
    }

    @Test
    fun `a delivered game with the universal app installed plays`() {
        assertEquals(MainAction.PLAY, mainActionOf(GameStatus.PLACED, universalReady = true))
    }

    @Test
    fun `a delivered game without the universal app is the install guide`() {
        assertEquals(MainAction.INSTALL, mainActionOf(GameStatus.PLACED, universalReady = false))
    }
}
