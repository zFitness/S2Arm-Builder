package com.nx.android.domain

import org.json.JSONObject
import java.io.File

/**
 * 源目录扫描（on-device-builder-source-scan）：候选发现、内容识别的解析与按款配对。
 *
 * 规则与上游 payload（v0.7.1，61b2c85d）一致：
 * - 候选 = `find -L "$SRC" -maxdepth 4 -type f` 的 .nsp/.xci/.nsz/.xcz（大小写不敏感），按路径排序；
 * - 配对 = pack/source_pick.py：按 inspect 内容的 baseId 分组（更新 titleId = 本体 + 0x800、无
 *   控制分区，按 baseId 归属，文件名不参与），显示版本取最高版本更新的 display、没有更新用本体的，
 *   位数看最高版本更新的 guestIsa（读不出 unknown 才看本体的），非 aarch64 标记为不支持。
 * 上游对「多款同目录」的裁决在构建时由 `--title-id`（S2A_WANT_TID 通道）完成；扫描只负责把
 * 款找全、配好、交给玩家勾选。
 */
object SourceScanLogic {

    /** 一个候选文件的识别结果里的一条包（nx_unpack --inspect 的 packages[] 一项，camelCase 键） */
    data class InspectPackage(
        val type: String,        // base / update / dlc
        val baseId: String,      // 本体的程序号（更新与 DLC 按它归属）
        val name: String,
        val display: String,
        val version: Long,
        val guestIsa: String,
    )

    /** 一个候选文件：识别成功带包清单，失败（ok=false）按上游「读不出内容清单，跳过」处理 */
    data class CandidateInspect(val file: String, val ok: Boolean, val packages: List<InspectPackage>)

    /** 配对出的一款：更新 / DLC 已挂在它名下 */
    data class DiscoveredGame(
        val baseId: String,
        val name: String,
        val display: String,     // 显示版本（最高版本更新的 display，没有用本体的）
        val update: String,      // 更新版本号（无更新 = ""）
        val dlcs: Int,
        val files: List<String>, // 这一款的本体 / 更新 / DLC 所在的候选文件（去重升序）
        val baseFile: String,    // 本体所在文件（卡登记的基文件路径）
        val supported: Boolean,  // aarch64（S2Arm 只跑 AArch64，非 aarch64 的款禁勾）
    )

    /** 全部候选的识别结果 → 款列表（按款名排序，同上游按内容配对） */
    fun pair(candidates: List<CandidateInspect>): List<DiscoveredGame> {
        val mine = candidates.filter { it.ok }.flatMap { c -> c.packages.map { c.file to it } }
        val baseIds = mine.filter { (_, p) -> p.type == "base" }.map { (_, p) -> p.baseId }.distinct()
        return baseIds.map { base ->
            val group = mine.filter { (_, p) -> p.baseId == base }
            val basePkg = group.first { (_, p) -> p.type == "base" }.second
            val upd = group.filter { (_, p) -> p.type == "update" }.maxByOrNull { (_, p) -> p.version }?.second
            val ver = upd?.display?.takeIf { it.isNotEmpty() }.orEmpty()
            val isa = upd?.guestIsa?.takeUnless { it == "unknown" } ?: basePkg.guestIsa
            DiscoveredGame(
                baseId = base,
                name = basePkg.name,
                display = ver.ifEmpty { basePkg.display },
                update = ver,
                dlcs = group.count { (_, p) -> p.type == "dlc" },
                files = group.map { (f, _) -> f }.distinct().sorted(),
                baseFile = group.first { (_, p) -> p.type == "base" }.first,
                supported = isa == "aarch64",
            )
        }.sortedBy { it.name.lowercase() }
    }

    /** 解析 nx_unpack --inspect 的一段输出（JSON）；读不出 = 空清单（调用方按识别失败处理） */
    fun parseInspect(text: String): List<InspectPackage> = runCatching {
        val arr = JSONObject(text).optJSONArray("packages") ?: return emptyList()
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val baseId = o.optString("baseId")
            if (baseId.isEmpty()) return@mapNotNull null
            InspectPackage(
                type = o.optString("type"),
                baseId = baseId.uppercase(),
                name = o.optString("name"),
                display = o.optString("display"),
                version = o.optLong("version"),
                guestIsa = o.optString("guestIsa"),
            )
        }
    }.getOrDefault(emptyList())

    /** 静默路径（定案 4）：目录里只有一款（含其更新 / DLC）→ 不弹选择器直接登记 */
    fun singleGame(games: List<DiscoveredGame>): DiscoveredGame? = games.singleOrNull()
}

/** 候选文件发现：与上游 `find -L "$SRC" -maxdepth 4 … -print | LC_ALL=C sort` 同一口径 */
object SourceFiles {

    /** 上游 find 的候选后缀（不含 .nup：它在上游认包之前另有通道，不进这条扫描） */
    private val EXTENSIONS = setOf("nsp", "xci", "nsz", "xcz")

    /**
     * 源目录里的候选：跟随软链（isFile/isDirectory 按目标判）、最深 4 层（root 的直接子项是第
     * 1 层）、按路径排序。软链环靠层数上限自然截断（find -L 打一句 stderr 照走，同口径）。
     */
    fun candidates(root: File): List<File> {
        val out = ArrayList<File>()
        walk(root, 0, out)
        return out.sortedBy { it.absolutePath }
    }

    /** [dir] 在第 [depth] 层；这一层的子文件 = 第 depth+1 层，最深收 4 */
    private fun walk(dir: File, depth: Int, out: MutableList<File>) {
        if (depth >= 4) return
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return
        for (f in children) {
            when {
                f.isFile -> if (f.name.substringAfterLast('.', "").lowercase() in EXTENSIONS) out += f
                f.isDirectory -> walk(f, depth + 1, out)
            }
        }
    }
}
