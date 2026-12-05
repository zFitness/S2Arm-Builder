package com.nx.android.data

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.nx.android.domain.GameAppInstall
import com.nx.android.domain.UniversalAppCheck
import com.nx.android.domain.PlayResult
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 起局入口（swap-delivery-to-two-piece）：拉起通用 App（org.s2arm.android）到库页，游戏在它
 * 里面起局。每款 APK 路上游已删（4b0f4c42），包名派生规则随之删除——通用 App 包名固定，
 * titleId 只用于显示与目录约定（game-launch spec）。
 *
 * 通用 App 的 MainActivity（exported）是它的库页入口（getLaunchIntentForPackage 即到），builder
 * 不再持有每款游戏的包名，也不猜直达某款的深链（Manifest 没有这个口，不猜）。
 */
@Singleton
class GameAppLauncher @Inject constructor(
    @ApplicationContext private val context: Context,
    private val prefs: PrefsStore,
) {
    private val pm: PackageManager get() = context.packageManager

    /** 通用 App 的安装态：装了且启用 / 没装 / 装了但被停用（拉起与引导共用这一个判据） */
    fun universalInstallOf(): GameAppInstall = try {
        val info = pm.getPackageInfo(UNIVERSAL_PACKAGE, 0)
        if (info.applicationInfo?.enabled == false) GameAppInstall.DISABLED else GameAppInstall.INSTALLED
    } catch (e: PackageManager.NameNotFoundException) {
        GameAppInstall.NOT_INSTALLED
    }

    /** 通用 App 在不在（boolean 形态，库页 / 构建页的状态行用） */
    fun universalReady(): Boolean = universalInstallOf() == GameAppInstall.INSTALLED

    /** 通用 App 的落包时刻（覆盖装每次刷新；装机引导的完成判据用它，与包在不在区分开） */
    fun universalLastUpdate(): Long = try {
        context.packageManager.getPackageInfo(UNIVERSAL_PACKAGE, 0).lastUpdateTime
    } catch (e: Exception) {
        0L
    }

    /** 载荷里签好的通用 App（组载荷期用固定 debug keystore 签的）；不在 → null，调用方说人话 */
    fun universalApk(): File? =
        File(com.nx.android.s2a.AppPaths(context).engine, "universal-unsigned.apk").takeIf { it.isFile }

    /**
     * 载荷 APK 的 sha256（portrait-three-page-shell S2 的安装指纹）：装好的通用 App 与载荷比，
     * 不一致 = 运行时有新版。算一次缓存（68 MB 的文件，哈希几十毫秒，不值得反复读）；
     * APK 不在 → null（环境没就位，调用方按「给不了安装引导」说话）。
     */
    @Volatile
    private var shaCache: Pair<String, String?>? = null

    fun payloadApkSha256(): String? {
        val apk = universalApk() ?: return null
        shaCache?.let { (path, sha) -> if (path == apk.absolutePath && apk.lastModified() == shaCacheStamp) return sha }
        val sha = runCatching {
            val dig = java.security.MessageDigest.getInstance("SHA-256")
            apk.inputStream().use { input ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    dig.update(buf, 0, n)
                }
                dig.digest().joinToString("") { "%02x".format(it) }
            }
        }.getOrNull()
        shaCache = apk.absolutePath to sha
        shaCacheStamp = apk.lastModified()
        return sha
    }

    @Volatile
    private var shaCacheStamp: Long = 0L

    /**
     * 通用 App 的完整安装态（设置的环境分区与引导的通用 App 步共用；portrait-three-page-shell
     * S2）：UniversalAppCheck 纯规则 + 这里的设备事实（装没装 / 被停用 / 系统版本 / 两份指纹）。
     */
    fun universalState(): UniversalAppCheck.State = UniversalAppCheck.resolve(
        installed = universalInstallOf() == GameAppInstall.INSTALLED,
        disabled = universalInstallOf() == GameAppInstall.DISABLED,
        sdkInt = android.os.Build.VERSION.SDK_INT,
        payloadSha = payloadApkSha256(),
        installedSha = prefs.str(PrefsStore.UNIVERSAL_SHA),
    )

    /**
     * 拉：通用 App 库页（或它恢复的入口）。失败不静默：没装 / 被停用 / 起不来各有对应的人话
     * （调用方翻成文案；没装时调用方接着走安装引导）。
     */
    fun launch(): PlayResult = when (universalInstallOf()) {
        GameAppInstall.NOT_INSTALLED -> PlayResult.NotInstalled
        GameAppInstall.DISABLED -> PlayResult.Disabled
        GameAppInstall.INSTALLED -> try {
            context.startActivity(pm.getLaunchIntentForPackage(UNIVERSAL_PACKAGE)
                ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            PlayResult.Started
        } catch (e: ActivityNotFoundException) {
            PlayResult.Failed(e.message ?: e.javaClass.simpleName)
        } catch (e: SecurityException) {
            PlayResult.Failed(e.message ?: e.javaClass.simpleName)
        }
        GameAppInstall.UNKNOWN -> PlayResult.Failed("package manager query failed")
    }

    /**
     * 安装引导：FileProvider 把载荷里签好的通用 App 递给系统安装器（玩家确认一次，MIUI 的
     * adb 安装校验已关、系统安装器不受影响）。APK 不在（环境没就位）→ null，调用方说人话。
     */
    fun universalInstallIntent(universalApk: File): Intent? {
        if (!universalApk.isFile) return null
        val uri = androidx.core.content.FileProvider.getUriForFile(
            context, "${context.packageName}.fileprovider", universalApk)
        return Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    companion object {
        /** 通用 App 的固定包名（上游 android/app 的 applicationId；不再从 game.apk 派生） */
        const val UNIVERSAL_PACKAGE = "org.s2arm.android"
    }
}
