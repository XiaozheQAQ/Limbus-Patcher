package com.example.limbuspatcher.data

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/**
 * 游戏客户端 / Shizuku 安装状态检测。
 */
object GameInspector {

    const val GAME_PACKAGE = "com.ProjectMoon.LimbusCompany"
    const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"

    data class GameInfo(val installed: Boolean, val versionName: String?)

    fun inspect(context: Context): GameInfo {
        return try {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    GAME_PACKAGE,
                    PackageManager.PackageInfoFlags.of(0L)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(GAME_PACKAGE, 0)
            }
            GameInfo(true, info.versionName)
        } catch (e: PackageManager.NameNotFoundException) {
            GameInfo(false, null)
        }
    }

    fun isInstalled(context: Context, packageName: String): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    packageName,
                    PackageManager.PackageInfoFlags.of(0L)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(packageName, 0)
            }
            true
        } catch (e: PackageManager.NameNotFoundException) {
            false
        }
    }
}
