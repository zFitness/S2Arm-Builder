package com.nx.android.data.library

import android.graphics.Bitmap
import com.nx.android.core.storage.AppPaths
import com.nx.android.data.InPlacePlacement
import com.nx.android.data.PlacedGamesStore
import com.nx.android.domain.LibraryBoard
import com.nx.android.domain.LibraryCard
import com.nx.android.domain.PlacedGame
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
    private val paths: AppPaths,
    private val placedStore: PlacedGamesStore,
    private val iconStore: com.nx.android.data.GameIconStore,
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
     * 卡片图标（调用方在 IO 线程上，全异步不卡列表）。读序 = ① 图标缓存（扫描期离线取的 /
     * 就位目录自愈补的——on-device-builder-source-scan 定案 3，每款自己的图标）；② 就位目录
     * Games/<titleId>/icon.jpg——交付过的款都有，读到就顺手写进缓存，下次直接命中；
     * 都没有 → null（占位图）。不再兜底通用 App 自己的图标：那和游戏毫无关系，一律占位。
     * 图标失败不影响状态机。
     */
    fun iconFor(card: LibraryCard, maxSize: Int): Bitmap? {
        iconStore.current(card.titleId)?.let { decode(it, maxSize)?.let { bm -> return bm } }
        placedIcon(card.titleId)?.let { icon ->
            iconStore.ensureFrom(card.titleId, icon)   // 顺手写进缓存（已缓存的它自己跳过）
            decode(iconStore.current(card.titleId) ?: icon, maxSize)?.let { return it }
        }
        return null
    }

    /**
     * 缺缓存款的图标补一轮（App 启动 / 库页扫描的后台自愈轮）：扫就位目录，缓存缺的从
     * Games/<titleId>/icon.jpg 补进 GameIconStore。库扫描线程上跑（行绘制不依赖它——行
     * 自己的 iconFor 也走同一套自愈）；已缓存的零成本跳过 = 可去重、低频。返回有没有补到
     * 新款（调用方 bump 一次让行上的占位图换成实封面）。
     */
    fun backfillIcons(): Boolean {
        var added = false
        for (dir in paths.s2aGames.listFiles()?.filter { it.isDirectory }.orEmpty()) {
            val icon = File(dir, "icon.jpg")
            if (!icon.isFile || iconStore.current(dir.name) != null) continue
            if (iconStore.ensureFrom(dir.name, icon)) added = true
        }
        return added
    }

    /** 就位目录里的 icon.jpg：/sdcard/S2Arm/Games/<titleId>/（目录名大小写不较真，两种都见过） */
    private fun placedIcon(titleId: String): File? =
        paths.s2aGames.listFiles()
            ?.firstOrNull { it.isDirectory && it.name.equals(titleId, ignoreCase = true) }
            ?.let { dir -> File(dir, "icon.jpg").takeIf { it.isFile } }

    private fun decode(file: File, maxSize: Int): Bitmap? = runCatching {
        val opts = android.graphics.BitmapFactory.Options().apply {
            inJustDecodeBounds = true
            android.graphics.BitmapFactory.decodeFile(file.absolutePath, this)
            val w = outWidth.coerceAtLeast(1); val h = outHeight.coerceAtLeast(1)
            var sample = 1
            while (w / sample > maxSize * 2 || h / sample > maxSize * 2) sample *= 2
            inJustDecodeBounds = false
            inSampleSize = sample
        }
        android.graphics.BitmapFactory.decodeFile(file.absolutePath, opts)
    }.getOrNull()
}
