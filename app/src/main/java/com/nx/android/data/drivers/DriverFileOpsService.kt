package com.nx.android.data.drivers

import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Shizuku UserService 的实现（gpu-driver-select）：Shizuku 以 shell uid 起一个进程加载本 app 的
 * 这个类，IDriverFileOps 的每个方法都在 shell 身份下执行——shell 能写 Android/data/<包>，这正是
 * 通用 App（org.s2arm.android）的 gpu_drivers/ 所在。
 *
 * 构造必须无参（Shizuku 反射实例化；带参构造走不了它的 fallback）；Shizuku 通过 16777114 /
 * 16777115 两个事务码调 destroy，这里 System.exit 让进程随unbind 退出，不留 shell 侧孤儿进程。
 */
class DriverFileOpsService : IDriverFileOps.Stub() {

    override fun mkdirs(path: String) {
        if (!File(path).isDirectory && !File(path).mkdirs()) {
            throw IOException("mkdirs 失败：$path")
        }
    }

    override fun writeFromFd(path: String, fd: ParcelFileDescriptor) {
        val tmp = File("$path.s2a-writing")
        try {
            ParcelFileDescriptor.AutoCloseInputStream(fd).use { input ->
                FileOutputStream(tmp).use { output -> input.copyTo(output) }
            }
            if (!tmp.renameTo(File(path))) {
                // rename 失败（跨文件系统等）：退直接覆盖写
                tmp.copyTo(File(path), overwrite = true)
                tmp.delete()
            }
        } finally {
            tmp.delete()
        }
    }

    override fun deleteFile(path: String) {
        File(path).delete()
    }

    override fun deleteDirRecursively(path: String) {
        File(path).deleteRecursively()
    }

    override fun listDir(path: String): List<String> {
        val names = File(path).list() ?: throw IOException("listDir 失败（目录不存在或不可读）：$path")
        return names.sorted()
    }

    override fun readFileTail(path: String, maxBytes: Int): String {
        val f = File(path)
        if (!f.isFile) throw IOException("文件不存在：$path")
        val len = f.length()
        val start = if (len > maxBytes) len - maxBytes else 0L
        return java.io.RandomAccessFile(f, "r").use { raf ->
            raf.seek(start)
            val bytes = ByteArray((len - start).toInt())
            raf.readFully(bytes)
            String(bytes, Charsets.UTF_8)
        }
    }

    override fun fileSize(path: String): Long {
        val f = File(path)
        if (!f.isFile) throw IOException("文件不存在：$path")
        return f.length()
    }

    override fun exists(path: String): Boolean = File(path).exists()

    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
        // Shizuku 的 destroy 事务码（设计钉死 16777114/15）：收尾即退，进程不挂后台
        if (code == 16777114 || code == 16777115) {
            System.exit(0)
            return true
        }
        return try {
            super.onTransact(code, data, reply, flags)
        } catch (e: RemoteException) {
            false
        }
    }
}
