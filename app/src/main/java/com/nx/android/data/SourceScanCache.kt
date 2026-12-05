package com.nx.android.data

import com.nx.android.domain.SourceScanLogic
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 识别缓存（on-device-builder-source-scan 扫描性能轮）：(path, size, mtime) → nx_unpack --inspect
 * 的包清单。同一文件不重复起 guest 进程——二次扫描秒出；构建期按款 staging 的目录清点同样吃它。
 *
 * 读量账（真机 9e871a36 实测 + v0.7.1 源码 61b2c85d）：inspect 是头部只读（PFS0/HFS0 表 + 每内容
 * 1 字节截断探测 + CNMT/控制/NPDM 各 ≤1MB），NSP/XCI 与文件大小无关（17GB TotK 实测 0.3s），
 * 每次调用的固定开销 ≈ 0.3s（进程拉起 + 密钥载入）；慢的是**整流模式 NSZ**（无 NCZBLOCK 块表时
 * 读深处的 CNMT 要顺序解压到该偏移并写临时文件——Z-A 6.4GB 首扫 39.3s），nx_unpack 侧行为，
 * 缓存让它只付一次。文件（size/mtime）变了自动失配重扫。
 */
@Singleton
class SourceScanCache internal constructor(private val file: File) {

    @Inject
    constructor(paths: com.nx.android.core.storage.AppPaths) : this(File(paths.files, "nx2a/scan-cache.json"))

    private val lock = Any()
    private var loaded = false
    private val entries = HashMap<String, Entry>()

    private data class Entry(val size: Long, val mtime: Long, val packages: List<SourceScanLogic.InspectPackage>)
    private fun file() = file

    /** 命中 = 文件未变（size 与 mtime 都对上）且包清单在；未变文件不再起 guest 进程 */
    fun get(path: String, size: Long, mtime: Long): List<SourceScanLogic.InspectPackage>? = synchronized(lock) {
        load()
        val e = entries[path] ?: return null
        if (e.size != size || e.mtime != mtime) return null
        e.packages
    }

    fun put(path: String, size: Long, mtime: Long, packages: List<SourceScanLogic.InspectPackage>) {
        synchronized(lock) {
            load()
            entries[path] = Entry(size, mtime, packages)
            save()
        }
    }

    private fun load() {
        if (loaded) return
        loaded = true
        val f = file()
        if (!f.isFile) return
        runCatching {
            val o = JSONObject(f.readText())
            for (path in o.keys()) {
                val e = o.optJSONObject(path) ?: continue
                val arr = e.optJSONArray("p") ?: continue
                val packages = (0 until arr.length()).mapNotNull { i ->
                    val p = arr.optJSONObject(i) ?: return@mapNotNull null
                    val baseId = p.optString("baseId")
                    if (baseId.isEmpty()) return@mapNotNull null
                    SourceScanLogic.InspectPackage(
                        type = p.optString("type"), baseId = baseId.uppercase(), name = p.optString("name"),
                        display = p.optString("display"), version = p.optLong("version"),
                        guestIsa = p.optString("guestIsa"))
                }
                entries[path] = Entry(e.optLong("s"), e.optLong("m"), packages)
            }
        }
    }

    private fun save() {
        val f = file()
        runCatching {
            f.parentFile?.mkdirs()
            val o = JSONObject()
            for ((path, e) in entries) {
                val arr = JSONArray()
                for (p in e.packages) arr.put(
                    JSONObject().put("type", p.type).put("baseId", p.baseId).put("name", p.name)
                        .put("display", p.display).put("version", p.version).put("guestIsa", p.guestIsa))
                o.put(path, JSONObject().put("s", e.size).put("m", e.mtime).put("p", arr))
            }
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(o.toString())
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        }
    }
}
