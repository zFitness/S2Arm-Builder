package com.nx.android.data.drivers

import java.io.File
import java.io.IOException

/**
 * 一条写通道能做的底层文件操作（gpu-driver-select）：shell uid 的 Shizuku UserService。
 * 方法面就是 [IDriverFileOps] 的 JVM 可测投影——错误抛 IOException，调用方拿通道名说人话。
 * 探测（[probe]）只做无副作用的检查。
 */
interface DriverFileOps {
    /** 通道名（失败话术里说清是哪条） */
    val channel: String

    /** 此刻可用（不落盘、不提权） */
    fun probe(): Boolean

    fun mkdirs(path: String)
    fun writeFileFrom(path: String, source: File)
    fun deleteFile(path: String)
    fun deleteDirRecursively(path: String)
    fun listDir(path: String): List<String>
    fun readFileTail(path: String, maxBytes: Int): String
    fun fileSize(path: String): Long
    fun exists(path: String): Boolean
}

/** 通道不可用：原因带出去（三态引导从这出） */
class ChannelUnavailable(val reasons: List<String>) :
    IOException(reasons.joinToString("；").ifEmpty { "没有可用的写入通道" })

/** 写成功但回读对不上（路径模板错 / FUSE 差异 / 中途被改）：报错不假装成功 */
class VerifyFailed(channel: String, what: String) : IOException("$channel：$what 回读不一致")

/**
 * 写入通道（gpu-driver-select 简化拍板：只走 Shizuku，root 用户在 Shizuku app 里自己点 root
 * 启动，builder 不做 su 兜底）。高层语义全部带回读校验——selected.txt cat 回比对、驱动 .so
 * 字节数比对——失败上抛 [VerifyFailed]，不静默。
 *
 * 目录契约（与 S2Arm 运行时 direct_session.c 对齐）：gpu_drivers/<目录名>/{meta.json, *.so} 平铺；
 * 目录名带 zip 内容短 hash（规避运行时内部暂存同名 stale 复制坑）；selected.txt 首行 = 驱动目录的
 * 绝对路径（externalFilesDir 以 /storage/ 开头，运行时读到绝对路径会自己复制进内部私有目录再加载
 * ——shell 只需写外部目录）。
 */
class DriverWriteChannel(private val candidates: List<DriverFileOps>) {

    /** 当前可用的一条通道；全不可用抛 [ChannelUnavailable] */
    fun ops(): DriverFileOps {
        val reasons = mutableListOf<String>()
        for (c in candidates) {
            if (c.probe()) return c
            reasons.add("${c.channel}不可用")
        }
        throw ChannelUnavailable(reasons)
    }

    /** 通道可用就返回它，不可用返回 null（读状态的路径用，读不到就明说） */
    fun opsOrNull(): DriverFileOps? = try {
        ops()
    } catch (e: ChannelUnavailable) {
        null
    }

    /**
     * 装一个驱动目录：先清掉同名旧目录（fresh install），逐文件写入并比对字节数，最后比对文件数。
     * 点文件跳过（与运行时 stage_driver_dir 同口径）。
     */
    fun installDir(localDir: File, gpuDriversDir: String, dirName: String) {
        val ops = ops()
        val remote = "$gpuDriversDir/$dirName"
        ops.deleteDirRecursively(remote)
        ops.mkdirs(remote)
        val files = localDir.listFiles()?.filter { it.isFile && !it.name.startsWith(".") }.orEmpty()
        for (f in files.sortedBy { it.name }) {
            val target = "$remote/${f.name}"
            ops.writeFileFrom(target, f)
            val actual = ops.fileSize(target)
            if (actual != f.length()) {
                throw VerifyFailed(ops.channel, "${f.name} 写入后 ${actual} 字节 ≠ 源 ${f.length()} 字节")
            }
        }
        val written = ops.listDir(remote).filter { !it.startsWith(".") }
        if (written.size != files.size) {
            throw VerifyFailed(ops.channel, "目录写入后 ${written.size} 个文件 ≠ 源 ${files.size} 个")
        }
    }

    /** 选用驱动：selected.txt 写驱动目录的绝对路径，cat 回比对 */
    fun selectDriver(gpuDriversDir: String, dirName: String) {
        val ops = ops()
        val value = "$gpuDriversDir/$dirName"
        ops.mkdirs(gpuDriversDir)
        writeSelected(ops, gpuDriversDir, value)
    }

    /** 切系统驱动：删 selected.txt，确认不在了 */
    fun selectSystem(gpuDriversDir: String) {
        val ops = ops()
        ops.deleteFile("$gpuDriversDir/selected.txt")
        if (ops.exists("$gpuDriversDir/selected.txt")) {
            throw VerifyFailed(ops.channel, "selected.txt 删除后仍在")
        }
    }

    /** selected.txt 的值（首行裁空白）；无文件 = null（系统驱动） */
    fun selectedValue(gpuDriversDir: String): String? {
        val ops = ops()
        if (!ops.exists("$gpuDriversDir/selected.txt")) return null
        return ops.readFileTail("$gpuDriversDir/selected.txt", 4096)
            .lineSequence().firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }
    }

    /** probe-result.txt 尾部（最近一次起局在文件末尾）；无文件 = null */
    fun probeTail(gpuDriversDir: String, maxBytes: Int): String? {
        val ops = ops()
        if (!ops.exists("$gpuDriversDir/probe-result.txt")) return null
        return ops.readFileTail("$gpuDriversDir/probe-result.txt", maxBytes)
    }

    private fun writeSelected(ops: DriverFileOps, gpuDriversDir: String, value: String) {
        val tmp = File.createTempFile("selected", ".txt")
        try {
            tmp.writeText("$value\n")
            ops.writeFileFrom("$gpuDriversDir/selected.txt", tmp)
        } finally {
            tmp.delete()
        }
        val back = ops.readFileTail("$gpuDriversDir/selected.txt", 4096).trim()
        if (back != value) {
            throw VerifyFailed(ops.channel, "selected.txt 写入后读到「$back」≠ 写入的「$value」")
        }
    }
}
