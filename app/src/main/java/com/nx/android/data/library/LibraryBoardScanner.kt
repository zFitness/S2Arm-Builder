package com.nx.android.data.library

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import com.nx.android.core.storage.AppPaths
import com.nx.android.data.GameIcon
import com.nx.android.data.PlacedGamesStore
import com.nx.android.domain.InPlaceLayout
import com.nx.android.domain.InstalledGame
import com.nx.android.domain.LibraryBoard
import com.nx.android.domain.LibraryCard
import com.nx.android.domain.PlacedGame
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 卡片墙的设备事实扫描（library-emulator-ui）：单一事实源在设备——
 * 扫 /sdcard/S2Arm/Games/<titleId>（三件套齐 = 已就位）× PackageManager 的 org.s2arm.game.* 包列表
 *（= 已安装）。builder 本地只存偏好；就位台账（PlacedGamesStore）在这里只补元数据
 *（名字 / release 路径 / 源文件），目录在不在以设备扫描为准。
 *
 * 所有方法都在后台线程上调（库扫描的执行器）：PackageManager 是 binder 调用，解 APK 要开 zip。
 */
@Singleton
class LibraryBoardScanner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val paths: AppPaths,
    private val placedStore: PlacedGamesStore,
) {
    private val pm: PackageManager get() = context.packageManager

    /**
     * 扫 Games 目录：三件套（manifest.json / index.tsv / game-build-artifact.json）齐 = 已就位
     *（与游戏 app 的登记扫描同一份契约，半截暂存 .part 不认）。元数据从台账补；台账没有的
     *（台账丢了 / 手工摆进来的）从目录自身合成——设备是事实源，台账不是。
     */
    fun scanPlaced(): Map<String, PlacedGame> {
        val root = paths.s2aGames
        val dirs = root.listFiles()?.filter { it.isDirectory && InPlaceLayout.isTitleId(it.name) }
            ?: return emptyMap()
        if (dirs.isEmpty()) return emptyMap()
        val ledger = placedStore.all()
        val out = LinkedHashMap<String, PlacedGame>()
        for (dir in dirs) {
            val tid = dir.name.uppercase()
            if (!placedComplete(dir)) continue
            out[tid] = ledger[tid]?.takeIf { runCatching { File(it.path).canonicalPath == dir.canonicalPath }.getOrDefault(false) }
                ?: synthesize(dir, tid)
        }
        return out
    }

    /** 三件套齐（游戏 app 的 GameInstall.installInPlace 认的同一份契约） */
    private fun placedComplete(dir: File): Boolean =
        File(dir, "manifest.json").isFile && File(dir, "index.tsv").isFile &&
            File(dir, "game-build-artifact.json").isFile

    /** 台账没有的就位目录：从目录自身合成一条（名字留空，卡片推导时用已装包的 label 补） */
    private fun synthesize(dir: File, titleId: String): PlacedGame {
        val artifact = runCatching { File(dir, "game-build-artifact.json").readText() }.getOrDefault("")
        return PlacedGame(
            titleId = titleId,
            path = dir.canonicalPath,
            name = "",
            apkPath = File(dir, "game.apk").absolutePath,
            releaseDir = "",
            contentRoot = InPlaceLayout.contentRootFromArtifact(artifact),
            placedAt = dir.lastModified(),
        )
    }

    /** PackageManager 的 org.s2arm.game.* 包列表 = 已安装（label / 版本 / 装机时间都来自系统） */
    fun scanInstalled(): List<InstalledGame> {
        val packages = try {
            pm.getInstalledPackages(PackageManager.GET_META_DATA)
        } catch (e: Exception) {
            return emptyList()
        }
        return packages.mapNotNull { info ->
            val tid = LibraryBoard.titleIdOfPackage(info.packageName) ?: return@mapNotNull null
            val app = info.applicationInfo ?: return@mapNotNull null
            InstalledGame(
                titleId = tid,
                packageName = info.packageName,
                label = runCatching { pm.getApplicationLabel(app).toString() }.getOrDefault(""),
                versionName = info.versionName.orEmpty(),
                lastUpdateTime = info.lastUpdateTime,
            )
        }
    }

    /**
     * 卡片图标（调用方在 IO 线程上，全异步不卡列表）：已装走 PackageManager.getApplicationIcon；
     * 未装（已就位）从产物 game.apk 解（archive 形态 loadIcon），兜底就位目录的 icon.jpg；
     * 都拿不到 → null（卡片用占位图）。图标失败不影响状态机。
     */
    fun iconFor(card: LibraryCard, maxSize: Int): Bitmap? {
        card.installed?.let { installed ->
            runCatching { drawableToBitmap(pm.getApplicationIcon(installed.packageName), maxSize) }
                .getOrNull()?.let { return it }
        }
        card.placed?.let { placed ->
            archiveIcon(File(placed.path, "game.apk"), maxSize)?.let { return it }
            GameIcon.decode(File(placed.path, "icon.jpg").absolutePath, maxSize)?.let { return it }
        }
        return null
    }

    /** 未装 APK 的图标：archive 形态解出 ApplicationInfo 再 loadIcon（launcher 显示 APK 图标的同款路子） */
    private fun archiveIcon(apk: File, maxSize: Int): Bitmap? = runCatching {
        if (!apk.isFile) return null
        val info = pm.getPackageArchiveInfo(apk.absolutePath, 0) ?: return null
        val app = info.applicationInfo ?: return null
        // archive 形态下 PM 不给全 sourceDir，loadIcon 解资源要它指回 APK 自身
        app.sourceDir = apk.absolutePath
        app.publicSourceDir = apk.absolutePath
        drawableToBitmap(app.loadIcon(pm), maxSize)
    }.getOrNull()

    private fun drawableToBitmap(drawable: Drawable, maxSize: Int): Bitmap {
        val width = drawable.intrinsicWidth.coerceIn(1, maxSize)
        val height = drawable.intrinsicHeight.coerceIn(1, maxSize)
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        drawable.setBounds(0, 0, width, height)
        drawable.draw(canvas)
        return bitmap
    }
}
