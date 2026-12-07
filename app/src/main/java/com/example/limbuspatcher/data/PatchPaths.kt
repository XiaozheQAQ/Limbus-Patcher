package com.example.limbuspatcher.data

import android.content.Context
import android.os.Environment
import java.io.File

/**
 * 全应用统一的路径常量与目录解析。
 */
object PatchPaths {

    val GAME_FILES_DIR: String
        get() = File(Environment.getExternalStorageDirectory(),
            "Android/data/com.ProjectMoon.LimbusCompany/files").absolutePath

    /** 远端下载临时 ZIP */
    fun downloadZip(context: Context): File = File(context.cacheDir, "download_tmp.zip")

    /** 本地导入临时 ZIP */
    fun importZip(context: Context): File = File(context.cacheDir, "import_tmp.zip")

    /** 解压临时目录 */
    fun extractTmp(context: Context): File = File(context.cacheDir, "patch_extract_tmp")

    /**
     * 正式补丁目录。
     *
     * 重要：Shizuku UserService 以 shell (UID 2000) 身份运行，无法读取应用私有目录
     * /data/data/<pkg>/cache（SELinux + 0700 权限双重限制）。因此正式补丁目录放在
     * 外部私有目录 /storage/emulated/0/Android/data/<pkg>/files/patch_ready，
     * shell 对该路径有读权限；外部存储不可用时回退到 cacheDir。
     */
    fun readyDir(context: Context): File {
        val external = context.getExternalFilesDir("patch_ready")
        return external ?: File(context.cacheDir, "patch_ready")
    }

    /** 本地是否存在可用的正式补丁目录 */
    fun hasReadyPatch(context: Context): Boolean {
        val info = PatchStore(context).load() ?: return false
        if (!info.ready) return false
        val dir = readyDir(context)
        return dir.isDirectory && (dir.listFiles()?.isNotEmpty() == true)
    }
}
