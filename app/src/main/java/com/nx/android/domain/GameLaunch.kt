package com.nx.android.domain

/**
 * 游玩入口（R5）的纯词汇：游戏 app 的安装态与拉起结果。Android 侧的实现在 data/GameAppLauncher，
 * 这里只放不碰 Android 的值，JVM 测试直接跑。
 */

/** 游戏 app 的安装态：装机检测（PackageManager）的结果，库页 / 详情页的「玩」按它分流 */
enum class GameAppInstall {
    /** 装了且启用：「玩」直接拉起 */
    INSTALLED,
    /** 没装：「玩」变成装机引导（装已就位的 game.apk） */
    NOT_INSTALLED,
    /** 装了但被停用：「玩」点了说原因（到系统设置启用），不静默 */
    DISABLED,
    /** 包名读不出（就位目录的 game.apk 缺失 / 损坏）：「玩」点了说原因 */
    UNKNOWN,
}

/** 拉起游戏 app 的结果：成了不说什么（游戏 app 已前台），败了给人话原因 */
sealed interface PlayResult {
    data object Started : PlayResult
    /** 没装：引导装机（按钮在 NOT_INSTALLED 时本就是「安装 APK」，这里是竞态兜底） */
    data object NotInstalled : PlayResult
    /** 被停用：建议到系统设置启用 */
    data object Disabled : PlayResult
    /** 就位目录里的 game.apk 读不出包名（detail 是 APK 路径） */
    data class Unreadable(val detail: String) : PlayResult
    /** startActivity 抛错（入口不存在 / 权限被拒等，detail 是系统给的原因） */
    data class Failed(val detail: String) : PlayResult
}
