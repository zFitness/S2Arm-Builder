package com.nx.android.feature.library

import com.nx.android.domain.GameAppInstall
import com.nx.android.domain.GameStatus
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 库页的主动作：触屏的主按钮、手柄的确认键、提示条上的文案都走它，
 * 所以这里定死了，三处就不会走样。
 *
 * 有包「运行」（运行库过期也一样——游戏页的 Loading 自己重建），正在构建「查看构建」，
 * 没有包「构建」。已就位的卡（R5）：游戏 app 装了「玩」（一键拉起游戏 app 直接起局），
 * 没装「安装 APK」（装机引导，装完回到「玩」）。没有「更新运行库」这个动作了。
 */
class MainActionTest {

    @Test
    fun `a finished port runs`() {
        assertEquals(MainAction.RUN, mainActionOf(GameStatus.DONE, null))
    }

    @Test
    fun `a game that is being ported shows its build`() {
        assertEquals(MainAction.VIEW_BUILD, mainActionOf(GameStatus.PORTING, null))
    }

    @Test
    fun `a game that was never ported is built`() {
        assertEquals(MainAction.BUILD, mainActionOf(GameStatus.NOT_PORTED, null))
    }

    @Test
    fun `a placed game with the game app installed plays`() {
        assertEquals(MainAction.PLAY, mainActionOf(GameStatus.PLACED, GameAppInstall.INSTALLED))
    }

    @Test
    fun `a placed game with the game app disabled still offers play`() {
        // 点了说原因（到系统设置启用），不静默；装机引导救不了「被停用」
        assertEquals(MainAction.PLAY, mainActionOf(GameStatus.PLACED, GameAppInstall.DISABLED))
    }

    @Test
    fun `a placed game without the game app is the install guide`() {
        assertEquals(MainAction.INSTALL, mainActionOf(GameStatus.PLACED, GameAppInstall.NOT_INSTALLED))
    }

    @Test
    fun `a placed game whose apk is unreadable offers play and says why`() {
        assertEquals(MainAction.PLAY, mainActionOf(GameStatus.PLACED, GameAppInstall.UNKNOWN))
    }

    @Test
    fun `a placed game before the install check lands offers play`() {
        // 安装态还没查出来的短暂窗口：拉起那侧会再查一次，没装就如实说
        assertEquals(MainAction.PLAY, mainActionOf(GameStatus.PLACED, null))
    }
}
