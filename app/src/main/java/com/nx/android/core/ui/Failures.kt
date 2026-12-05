package com.nx.android.core.ui

import com.nx.android.R
import com.nx.android.data.AppLocale
import com.nx.android.data.SaveBackup
import com.nx.android.domain.saves.SaveOperationException

/**
 * The app's own words for a failure the data layer reported.
 *
 * The data layer says what went wrong in a code - it stays free of Android, so its tests run on the JVM -
 * and this is where the code becomes a sentence the player reads, in the language the app shows.
 */
fun failureText(locale: AppLocale, e: Throwable): String = when (e) {
    is SaveOperationException -> when (e.reason) {
        SaveOperationException.Reason.TITLE_MISMATCH -> locale.str(R.string.lib_other_games_save, e.message.orEmpty())
        SaveOperationException.Reason.NO_SAVES -> locale.str(R.string.lib_no_saves)
        else -> locale.str(R.string.common_error_unknown_reason)
    }
    // gpu-driver-select 简化拍板：驱动导入（Refusal 码与其 zip 校验）整块删除，失败话术走
    // 通道层的 IOException 原文
    is SaveBackup.Refused -> when (e.refusal) {
        SaveBackup.Refusal.TOO_MANY_ENTRIES -> locale.str(R.string.save_pkg_too_many)
        SaveBackup.Refusal.BAD_PATH -> locale.str(R.string.save_pkg_bad_path, e.entry ?: "")
        SaveBackup.Refusal.PATH_ESCAPES -> locale.str(R.string.save_pkg_escapes, e.entry ?: "")
        SaveBackup.Refusal.TOO_BIG -> locale.str(R.string.save_pkg_too_big)
        SaveBackup.Refusal.NOT_A_PACKAGE -> locale.str(R.string.save_pkg_not_a_package)
    }
    else -> e.message ?: locale.str(R.string.common_error_unknown_reason)
}
