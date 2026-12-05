package com.nx.android.data.library

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import com.nx.android.core.storage.AppPaths
import com.nx.android.data.GameAppLauncher
import com.nx.android.data.InPlacePlacement
import com.nx.android.data.PlacedGamesStore
import com.nx.android.domain.LibraryBoard
import com.nx.android.domain.LibraryCard
import com.nx.android.domain.PlacedGame
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 卡片墙的设备事实扫描（swap-delivery-to-two-piece）：单一事实源在设备——
 * 交付目录（buildOut/delivery/）的组装桥回执 = 已构建；通用 App 导入文件夹
 * （Android/media/org.s2arm.android/放这里导入/）的成对两件套 = 已交付。builder 本地只存偏好；
 * 交付台账（PlacedGamesStore）在这里只补元数据（名字 / 源文件），文件在不在以设备扫描为准。
 * 「已安装」扫描删除：装机 = 通用 App 一次（GameAppLauncher.universalReady），不再按款维护。
 *
 * 所有方法都在后台线程上调（库扫描的执行器）：文件扫描不走主线程。
 */
@Singleton
class LibraryBoardScanner @Inject constructor(
    @ApplicationContext private val context: Context,
    private val paths: AppPaths,
    private val placedStore: PlacedGamesStore,
    private val gameApps: GameAppLauncher,
) {
    /** 导入文件夹：交付目的地的真实位置（通用 App 未装时 builder 先建树） */
    private val importDir: File get() = paths.universalImportDir

    /** 交付目录：两件套组装桥的落点（已构建 = 回执在、两件套在） */
    private val deliveryDir: File get() = paths.deliveryDir

    /**
     * 已构建：交付目录里组装桥的回执（<名字>.json）+ 两件套都在。元数据从台账补
     * （名字 / 源文件）；台账没有的从回执自身合成——设备是事实源，台账不是。
     */
    fun scanBuilt(): Map<String, PlacedGame> {
        val placement = InPlacePlacement(importDir)
        val ledger = placedStore.all()
        val out = LinkedHashMap<String, PlacedGame>()
        for (dir in deliveryDir.listFiles()?.filter { it.isDirectory }.orEmpty()) {
            val sidecar = placement.readSidecar(dir) ?: continue
            val tid = sidecar.titleId.uppercase()
            val remembered = ledger[tid]
            out[tid] = PlacedGame(
                titleId = tid,
                path = dir.canonicalPath,
                name = remembered?.name?.takeIf { it.isNotBlank() } ?: sidecar.name,
                s2armPath = sidecar.s2arm.absolutePath,
                imgPath = sidecar.img.absolutePath,
                releaseDir = dir.absolutePath,
                source = remembered?.source.orEmpty(),
                packId = sidecar.packId,
                placedAt = remembered?.placedAt ?: sidecar.s2arm.lastModified(),
                bytes = sidecar.bytes,
            )
        }
        return out
    }

    /** 已交付：台账里的交付记录（交付成功即登记；通用 App 导入完成会删 .s2arm——那是它自己报的完成，
     *  导入与安装结果以通用 App 库页为准，builder 不以「两件还在」倒推交付态） */
    fun scanPlaced(): Map<String, PlacedGame> = placedStore.all()

    /**
     * 卡片图标（调用方在 IO 线程上，全异步不卡列表）：通用 App 装了用它的图标（游戏的图标在
     * 通用 App 库页，builder 不再从每款 APK 解）；没装 → null（卡片用占位图）。图标失败不影响状态机。
     */
    fun iconFor(card: LibraryCard, maxSize: Int): Bitmap? {
        if (!gameApps.universalReady()) return null
        return runCatching {
            context.packageManager.getApplicationIcon(GameAppLauncher.UNIVERSAL_PACKAGE)
        }.getOrNull()?.let { drawableToBitmap(it, maxSize) }
    }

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
