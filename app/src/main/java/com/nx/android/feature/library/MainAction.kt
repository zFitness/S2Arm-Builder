package com.nx.android.feature.library

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.nx.android.R
import com.nx.android.domain.GameStatus

/**
 * 库页的主动作：把游戏跑起来 / 去构建 / 看构建的进度 / 装 / 玩（拉起通用 App）。
 *
 * 只有这一份实现——触屏的主按钮、手柄的确认键、底部提示条上的文案都走它，
 * 手柄与手指不可能走样。
 */
internal enum class MainAction { RUN, BUILD, VIEW_BUILD, INSTALL, PLAY }

/**
 * 这个游戏的主动作是什么。
 *
 * @param status 游戏现在的状态（跑着的那个游戏在状态里也算 PORTING）
 * @param universalReady 通用 App（org.s2arm.android）装没装（全局一态；两件套契约里没有每款安装态）
 *
 * 运行库过期或缺失的包也是「运行」：门放行后游戏页的 Loading 自己把运行库补齐（那一步对玩家是透明的）。
 * 没有包的卡是「构建」：它还没有可玩的东西，构建就是让它变成有的那一步。
 * 已交付的卡：通用 App 装了是「玩」——一键拉起通用 App 库页；没装是「装」——引导装通用 App（一次），
 * 装完回到「玩」（两件套已在导入文件夹，导入即玩）。
 */
internal fun mainActionOf(status: GameStatus, universalReady: Boolean): MainAction = when (status) {
    GameStatus.PORTING -> MainAction.VIEW_BUILD
    GameStatus.DONE -> MainAction.RUN
    GameStatus.PLACED -> if (!universalReady) MainAction.INSTALL else MainAction.PLAY
    GameStatus.NOT_PORTED -> MainAction.BUILD
}

/** 主动作的文案：与左下角主按钮上写的完全一样。 */
@Composable
internal fun mainActionLabel(action: MainAction): String = when (action) {
    MainAction.VIEW_BUILD -> stringResource(R.string.lib_view_builds)
    MainAction.RUN -> stringResource(R.string.set_run_onboarding)
    MainAction.BUILD -> stringResource(R.string.common_build)
    MainAction.INSTALL -> stringResource(R.string.lib_install_universal)
    MainAction.PLAY -> stringResource(R.string.lib_play)
}
