// GPU 驱动的文件操作（gpu-driver-select）：以 shell uid 跑在本 app 的 Shizuku UserService 进程里，
// 写通用 App（org.s2arm.android）的 Android/data 外部目录——shell 对 Android/data 有写权限，
// 本 app 自己没有。方法面就是「装目录 / 写 selected.txt / 读 probe-result」需要的最小集，
// 全部带回读校验由调用方（DriverWriteChannel）做，这里只做单条操作。
package com.nx.android.data.drivers;

import android.os.ParcelFileDescriptor;

interface IDriverFileOps {

    /** 逐级建目录（等价 mkdir -p） */
    void mkdirs(String path);

    /**
     * 把一个 fd 的内容写到 path（覆盖写）。驱动 .so 有 8 MB 级：过 binder 走 ParcelFileDescriptor，
     * 没有 1 MB 事务上限，builder 侧也不产生暂存副本。
     */
    void writeFromFd(String path, in ParcelFileDescriptor fd);

    void deleteFile(String path);

    /** 递归删目录（等价 rm -rf） */
    void deleteDirRecursively(String path);

    /** 目录下的条目名（不含路径）；目录不存在或读不了时抛异常 */
    List<String> listDir(String path);

    /** 读文件尾部最多 maxBytes 字节（probe-result.txt 是追加式，尾部即最近一次起局）；文件不存在抛异常 */
    String readFileTail(String path, int maxBytes);

    /** 普通文件的字节数；不存在或不是普通文件时抛异常 */
    long fileSize(String path);

    /** 文件或目录是否存在 */
    boolean exists(String path);
}
