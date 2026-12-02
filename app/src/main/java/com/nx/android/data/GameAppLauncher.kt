package com.nx.android.data

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.nx.android.domain.GameAppInstall
import com.nx.android.domain.GameEntry
import com.nx.android.domain.PlayResult
import com.nx.android.domain.PlacedGame
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 游玩入口（R5）：拉起已就位游戏对应的游戏 app（org.s2arm.game.*），直接起局。
 *
 * 包名派生规则只在这一处实现（spec「包名派生规则」）：权威源是就位目录里的 game.apk 本身——
 * PackageManager.getPackageArchiveInfo 解出它的 packageName。titleId 小写派生
 * （org.s2arm.game.t<titleId>）只是显示 / 目录约定，不作检测与拉起的依据：同 titleId 可能有
 * .w2 变体包名（S2Arm BootContract.APK_PACKAGE 认 org.s2arm.game.t<titleId>(.w2)?），
 * 按规则拼会拼错，解 APK 永远拿到真值。安装检测（[installOf]）与拉起（[launch]）共用
 * [packageNameOf] 的派生结果，不存在「检测说没装、拉起却能起」的不一致。
 *
 * 拉起入口（读 S2Arm 代码定的，android/app/src/main/java/org/s2arm/android/）：
 * 游戏 app 的 MainActivity（exported）对单游戏包从自己的包名解出 titleId
 * （BootContract.packageTitle），直接转 GameActivity 起局——直达游戏，不传任何启动参数
 * （图形模式等由游戏 app 自己的默认决定）。MAIN/LAUNCHER 挂在无界面跳板 IconEntryActivity
 * 上（#1474），它只回库页或恢复在跑的一局，不是直达入口，不用它。
 */
@Singleton
class GameAppLauncher @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val pm: PackageManager get() = context.packageManager

    /** APK 包名缓存：path → (mtime, packageName)。解 APK 清单要开 zip，按修改时间缓存避免重复解 */
    private val packageCache = HashMap<String, Pair<Long, String?>>()

    /**
     * 包名权威源：就位产物的 game.apk——就位目录的兄弟文件优先，私有 release 里的同字节副本兜底
     *（就位时逐文件核过长度，两份是同一份产物；真机上兄弟文件被装机流程删掉过一次，单靠它会
     * 把「玩」卡死）。两处都读不出（缺失 / 损坏）→ null。
     */
    fun packageNameOf(placed: PlacedGame): String? =
        parsePackage(File(placed.path, "game.apk")) ?: parsePackage(File(placed.apkPath))

    private fun parsePackage(apk: File): String? {
        if (!apk.isFile) return null
        val key = apk.absolutePath
        val mtime = apk.lastModified()
        synchronized(packageCache) {
            packageCache[key]?.let { (cachedMtime, name) -> if (cachedMtime == mtime) return name }
            val name = pm.getPackageArchiveInfo(apk.absolutePath, 0)?.packageName
            packageCache[key] = mtime to name
            return name
        }
    }

    /** 安装检测：与拉起共用 [packageNameOf] 的派生结果（spec：检测与拉起一致） */
    fun installOf(placed: PlacedGame): GameAppInstall {
        val pkg = packageNameOf(placed) ?: return GameAppInstall.UNKNOWN
        return try {
            val info = pm.getPackageInfo(pkg, 0)
            if (info.applicationInfo?.enabled == false) GameAppInstall.DISABLED else GameAppInstall.INSTALLED
        } catch (e: PackageManager.NameNotFoundException) {
            GameAppInstall.NOT_INSTALLED
        }
    }

    /** 库扫描顺带算一遍：有就位产物的卡才有游戏 app 可查（后台线程上调，PackageManager 是 binder 调用） */
    fun installsFor(games: List<GameEntry>): Map<String, GameAppInstall> =
        games.mapNotNull { e -> e.placed?.let { e.titleId to installOf(it) } }.toMap()

    /**
     * 拉起游戏 app 直接起局：显式 intent 到它的 MainActivity（包名即身份，游戏 app 自己从包名
     * 解 titleId），不传任何启动参数。失败不静默：每种败法都有对应的人话（调用方翻成文案）。
     */
    fun launch(placed: PlacedGame): PlayResult {
        val apk = File(placed.path, "game.apk")
        val pkg = packageNameOf(placed) ?: return PlayResult.Unreadable(apk.absolutePath)
        when (installOf(placed)) {
            GameAppInstall.NOT_INSTALLED -> return PlayResult.NotInstalled
            GameAppInstall.DISABLED -> return PlayResult.Disabled
            GameAppInstall.UNKNOWN -> return PlayResult.Unreadable(apk.absolutePath)
            GameAppInstall.INSTALLED -> {}
        }
        return try {
            context.startActivity(
                Intent().setComponent(ComponentName(pkg, GAME_MAIN_ACTIVITY))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            PlayResult.Started
        } catch (e: ActivityNotFoundException) {
            PlayResult.Failed(e.message ?: e.javaClass.simpleName)
        } catch (e: SecurityException) {
            PlayResult.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    /**
     * 已安装态卡片的拉起（library-emulator-ui）：包名来自 PackageManager 扫描（设备事实），
     * 不经过就位产物。入口与 [launch] 同一个（游戏 app 的 MainActivity 从自己的包名解 titleId
     * 直达起局，不传任何启动参数）；失败同样不静默。
     */
    fun launchPackage(pkg: String): PlayResult = try {
        context.startActivity(
            Intent().setComponent(ComponentName(pkg, GAME_MAIN_ACTIVITY))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        PlayResult.Started
    } catch (e: ActivityNotFoundException) {
        PlayResult.Failed(e.message ?: e.javaClass.simpleName)
    } catch (e: SecurityException) {
        PlayResult.Failed(e.message ?: e.javaClass.simpleName)
    }

    companion object {
        /** 游戏 app 的直达入口（S2Arm android/app 的 MainActivity：单游戏包从包名解 titleId 直接起局） */
        const val GAME_MAIN_ACTIVITY = "org.s2arm.android.MainActivity"
    }
}
