package com.example.limbuspatcher.shizuku

import com.example.limbuspatcher.IAutoPatchCallback
import com.example.limbuspatcher.IFileCopyService
import android.util.Log
import java.io.File
import java.io.IOException
import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.system.exitProcess

/**
 * 运行在 Shizuku 分配的 shell (UID 2000) 进程中的文件服务。
 *
 * 除增量覆盖外，还提供「资源校验静默窗口」监听：
 * 1. 记录目标目录的基线快照（最大 mtime + 文件数）；
 * 2. 等待 mtime/文件数发生变化，判定游戏进入资源校验/下载阶段；
 * 3. 连续 3 次（约 450ms）不再变化时，判定校验刚结束；
 * 4. 立刻执行增量覆盖并回调结果。
 */
class FileCopyService : IFileCopyService.Stub() {

    private fun log(message: String) {
        Log.i(TAG, message)
    }


    private val watchRunning = AtomicBoolean(false)

    @Volatile
    private var watchThread: Thread? = null

    override fun checkDirectoryExists(path: String?): Boolean {
        if (path.isNullOrBlank()) return false
        return try {
            val dir = File(path)
            dir.exists() && dir.isDirectory
        } catch (t: Throwable) {
            false
        }
    }

    override fun overwriteDirectory(sourceDir: String?, targetDir: String?): String {
        if (sourceDir.isNullOrBlank()) return "ERR:补丁源目录为空"
        if (targetDir.isNullOrBlank()) return "ERR:游戏目标目录为空"
        return try {
            val source = File(sourceDir)
            if (!source.exists() || !source.isDirectory) {
                return "ERR:补丁源目录不存在: " + sourceDir
            }
            val target = File(targetDir)
            if (!target.exists() && !target.mkdirs()) {
                return "ERR:无法创建游戏目标目录: " + targetDir
            }
            if (!target.isDirectory) {
                return "ERR:游戏目标路径不是目录: " + targetDir
            }
            val copied = copyRecursively(source, target)
            "OK:" + copied
        } catch (e: IOException) {
            "ERR:" + (e.message ?: e.javaClass.simpleName)
        } catch (e: SecurityException) {
            "ERR:权限不足: " + (e.message ?: e.javaClass.simpleName)
        } catch (t: Throwable) {
            "ERR:" + (t.message ?: t.javaClass.simpleName)
        }
    }

    override fun startAutoPatchWatch(
        sourceDir: String?,
        targetDir: String?,
        timeoutMs: Long,
        callback: IAutoPatchCallback?
    ) {
        if (sourceDir.isNullOrBlank() || targetDir.isNullOrBlank() || callback == null) {
            callback?.let { safeFail(it, "监听参数无效") }
            return
        }
        if (!watchRunning.compareAndSet(false, true)) {
            safeState(callback, "已存在监听任务，忽略本次请求")
            return
        }
        val thread = Thread {
            try {
                doWatch(sourceDir, targetDir, timeoutMs, callback)
            } catch (t: Throwable) {
                safeFail(callback, t.message ?: t.javaClass.simpleName)
            } finally {
                watchRunning.set(false)
            }
        }
        thread.name = "limbus-auto-patch-watch"
        thread.isDaemon = true
        watchThread = thread
        thread.start()
    }

    override fun stopAutoPatchWatch() {
        watchRunning.set(false)
        watchThread?.interrupt()
        watchThread = null
    }

    override fun destroy() {
        stopAutoPatchWatch()
        exitProcess(0)
    }

    // ------------------------------------------------------------ 监听实现

    private fun doWatch(
        sourceDir: String,
        targetDir: String,
        timeoutMs: Long,
        callback: IAutoPatchCallback
    ) {
        val source = File(sourceDir)
        val target = File(targetDir)
        val budget = if (timeoutMs > 0L) timeoutMs else DEFAULT_TIMEOUT_MS
        val deadline = System.currentTimeMillis() + budget

        log("watch start: source=" + sourceDir + " target=" + targetDir + " budget=" + budget)
        safeState(callback, "等待游戏启动并开始资源校验…")

        // 目标目录可能尚未创建（首次安装/清理数据），等待出现
        while (watchRunning.get() && !target.isDirectory) {
            if (System.currentTimeMillis() > deadline) {
                safeFail(callback, "未检测到游戏数据目录：" + targetDir)
                return
            }
            sleepQuietly(100L)
        }
        if (!watchRunning.get()) return

        // 只监听真正会被资源校验改写的子树（优先补丁对应的语言目录），避免每 150ms 全盘遍历上万文件
        val watchRoot = resolveWatchRoot(target, source)
        log("watch root: " + watchRoot.absolutePath)
        val baseline = scan(watchRoot)
        var lastMax = baseline.first
        var lastCount = baseline.second

        // 阶段一：等待游戏进入资源校验/写入阶段
        safeState(callback, "已开始监听资源校验…")
        var writing = false
        while (watchRunning.get()) {
            if (System.currentTimeMillis() > deadline) {
                safeFail(callback, "监听超时：未检测到游戏资源校验")
                return
            }
            val current = scan(watchRoot)
            if (current.first > lastMax || current.second != lastCount) {
                writing = true
                log("write phase detected: mtime=" + current.first + " files=" + current.second)
                lastMax = current.first
                lastCount = current.second
                break
            }
            sleepQuietly(POLL_INTERVAL_MS)
        }
        if (!writing || !watchRunning.get()) return

        safeState(callback, "检测到游戏资源校验，等待完成…")

        // 阶段二：捕捉写入停止后的静默窗口
        var stable = 0
        while (watchRunning.get()) {
            if (System.currentTimeMillis() > deadline) {
                safeFail(callback, "等待资源校验完成超时")
                return
            }
            val current = scan(watchRoot)
            if (current.first == lastMax && current.second == lastCount) {
                stable++
                if (stable >= STABLE_THRESHOLD) break
            } else {
                stable = 0
                lastMax = current.first
                lastCount = current.second
            }
            sleepQuietly(POLL_INTERVAL_MS)
        }
        if (!watchRunning.get()) return

        log("sync settled, injecting patch")
        // 阶段三：静默注入
        safeState(callback, "资源校验完成，正在静默注入汉化…")
        val result: String? = overwriteDirectory(source.absolutePath, target.absolutePath)
        when {
            result == null -> safeFail(callback, "注入失败：服务返回空结果")
            result.startsWith("OK:") -> {
                log("auto patch success: " + result)
                val count = result.removePrefix("OK:").trim().toIntOrNull() ?: 0
                try {
                    callback.onAutoPatchSuccess(count)
                } catch (t: Throwable) {
                    // 客户端已断开，忽略
                }
            }

            else -> {
                log("auto patch failed: " + result)
                safeFail(callback, result.removePrefix("ERR:").ifBlank { result })
            }
        }
        watchRunning.set(false)
    }

    /**
     * 选择监听根目录：
     * 1. 若补丁包含 Localize/<lang>/，优先监听游戏同语言目录（通常约 2~3k 文件，扫描 ~40ms）；
     * 2. 否则监听 Localize 整个子树；
     * 3. 再否则回退到游戏 files 根目录。
     */
    private fun resolveWatchRoot(targetDir: File, sourceDir: File): File {
        val sourceLocalize = File(sourceDir, "Assets/Resources_moved/Localize")
        val languageDir = sourceLocalize.listFiles()?.firstOrNull { it.isDirectory }
        if (languageDir != null) {
            val targetLanguageDir = File(
                targetDir,
                "Assets/Resources_moved/Localize/" + languageDir.name
            )
            if (targetLanguageDir.isDirectory) return targetLanguageDir
        }
        val localize = File(targetDir, "Assets/Resources_moved/Localize")
        if (localize.isDirectory) return localize
        return targetDir
    }

    /** 递归统计：最大文件 mtime 与文件总数 */
    private fun scan(root: File): Pair<Long, Int> {
        var maxMtime = 0L
        var count = 0
        val stack = ArrayDeque<File>()
        stack.addLast(root)
        while (stack.isNotEmpty()) {
            val dir = stack.removeLast()
            val children = dir.listFiles() ?: continue
            for (child in children) {
                if (child.isDirectory) {
                    stack.addLast(child)
                } else {
                    count++
                    val mtime = child.lastModified()
                    if (mtime > maxMtime) maxMtime = mtime
                }
            }
        }
        return maxMtime to count
    }

    private fun safeState(callback: IAutoPatchCallback, message: String) {
        try {
            callback.onWatchStateChanged(message)
        } catch (t: Throwable) {
            // 客户端已断开
        }
    }

    private fun safeFail(callback: IAutoPatchCallback, message: String) {
        watchRunning.set(false)
        try {
            callback.onAutoPatchFailed(message)
        } catch (t: Throwable) {
            // 客户端已断开
        }
    }

    private fun sleepQuietly(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    // ------------------------------------------------------------ 文件覆盖

    /**
     * 递归增量覆盖：只覆盖补丁包内存在的文件与子目录，绝不删除目标目录中游戏原有的资源。
     */
    private fun copyRecursively(source: File, target: File): Int {
        var count = 0
        val children = source.listFiles() ?: throw IOException("无法读取目录: " + source.absolutePath)
        for (child in children) {
            val destination = File(target, child.name)
            if (child.isDirectory) {
                if (!destination.exists() && !destination.mkdirs()) {
                    throw IOException("无法创建目录: " + destination.absolutePath)
                }
                count += copyRecursively(child, destination)
            } else if (child.isFile) {
                val parent = destination.parentFile
                if (parent != null && !parent.exists() && !parent.mkdirs()) {
                    throw IOException("无法创建父目录: " + parent.absolutePath)
                }
                child.copyTo(destination, overwrite = true)
                count++
            }
        }
        return count
    }

    private companion object {
        private const val TAG = "LimbusAutoWatch"
        private const val POLL_INTERVAL_MS = 150L
        private const val STABLE_THRESHOLD = 3
        private const val DEFAULT_TIMEOUT_MS = 60_000L
    }
}
