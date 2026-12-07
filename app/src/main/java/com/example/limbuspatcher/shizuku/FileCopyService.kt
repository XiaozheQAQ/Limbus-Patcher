package com.example.limbuspatcher.shizuku

import com.example.limbuspatcher.IAutoPatchCallback
import com.example.limbuspatcher.IFileCopyService
import android.util.Log
import java.io.File
import java.io.IOException
import java.util.ArrayDeque
import android.os.SystemClock
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.BasicFileAttributes
import android.system.Os
import kotlin.system.exitProcess

/** 文件覆盖和资源写入监听，运行在 Shizuku 用户服务进程。 */
class FileCopyService : IFileCopyService.Stub() {
    private val copyLock = Any()
    private val watchLock = Any()
    private var watchThread: Thread? = null
    private data class CompletedCopy(val paths: Pair<String, String>, val result: String, val time: Long)
    private var completedAutoCopy: CompletedCopy? = null

    private fun log(message: String) = Log.i(TAG, message)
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
        stopAutoPatchWatch()
        return synchronized(copyLock) {
            val previous = completedAutoCopy
            completedAutoCopy = null
            if (previous != null && previous.paths == (sourceDir to targetDir) &&
                SystemClock.elapsedRealtime() - previous.time < AUTO_COPY_HANDOFF_MS
            ) previous.result
            else overwrite(sourceDir, targetDir)
        }
    }

    private fun overwrite(sourceDir: String?, targetDir: String?): String {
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
            val copied = copyRecursively(source, target, DEFAULT_BUFFER_SIZE)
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
        synchronized(watchLock) {
            if (watchThread?.isAlive == true) {
                safeFail(callback, "已有监听任务，请稍后重试")
                return
            }
            watchThread = Thread({
                try {
                    doWatch(sourceDir, targetDir, timeoutMs, callback)
                } catch (_: InterruptedException) {
                    // 手动覆盖或悬浮窗关闭。
                } catch (e: Exception) {
                    if (!Thread.currentThread().isInterrupted) {
                        safeFail(callback, e.message ?: e.javaClass.simpleName)
                    }
                }
            }, "limbus-auto-patch-watch").apply {
                isDaemon = true
                start()
            }
        }
    }

    override fun stopAutoPatchWatch() {
        val thread = synchronized(watchLock) {
            watchThread?.also { it.interrupt() }
        }
        thread?.join(500L)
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
        val start = SystemClock.elapsedRealtime()
        val deadline = start + budget
        log("watch start: budget=$budget")
        safeState(callback, "等待游戏启动并开始资源校验…")
        while (!target.isDirectory && SystemClock.elapsedRealtime() < deadline) {
            Thread.sleep(POLL_INTERVAL_MS)
        }
        if (!target.isDirectory) {
            safeFail(callback, "未检测到游戏数据目录，请进入游戏后点击悬浮球")
            return
        }

        var root = resolveWatchRoot(target, source)
        var previous = scan(root)
        var lastWrite: Long? = null
        var stable = 0
        safeState(callback, "已开始监听资源校验…")
        while (!Thread.currentThread().isInterrupted) {
            Thread.sleep(if (lastWrite == null) POLL_INTERVAL_MS else WRITE_POLL_INTERVAL_MS)
            val currentRoot = resolveWatchRoot(target, source)
            val current = scan(currentRoot)
            val now = SystemClock.elapsedRealtime()
            if (currentRoot != root || current != previous) {
                if (lastWrite == null) {
                    log("write phase detected: files=" + current.size)
                    safeState(callback, "检测到游戏资源校验，等待完成…")
                }
                root = currentRoot
                previous = current
                lastWrite = now
                stable = 0
            } else if (lastWrite != null) {
                stable++
            }
            if (now >= deadline) {
                safeFail(callback, if (lastWrite == null)
                    "未检测到资源写入。请等游戏资源检查结束后点击悬浮球手动注入"
                else "资源写入尚未稳定，请等游戏下载结束后点击悬浮球")
                return
            }
            if (lastWrite == null || stable < STABLE_THRESHOLD || now - lastWrite < QUIET_WINDOW_MS) continue

            val result = synchronized(copyLock) {
                if (Thread.currentThread().isInterrupted) return
                // The latest full scan is the final confirmation before committing the copy.
                log("sync settled, injecting patch")
                safeState(callback, "资源校验完成，正在注入汉化…")
                overwrite(sourceDir, targetDir).also {
                    if (it.startsWith("OK:")) {
                        completedAutoCopy = CompletedCopy(sourceDir to targetDir, it, SystemClock.elapsedRealtime())
                    }
                }
            }
            if (Thread.currentThread().isInterrupted) return
            if (result.startsWith("OK:")) {
                log("auto patch success: $result")
                callback.onAutoPatchSuccess(result.removePrefix("OK:").toInt())
            } else {
                safeFail(callback, result.removePrefix("ERR:"))
            }
            return
        }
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

    private data class FileStamp(val modified: Long, val size: Long)

    private fun scan(root: File): Map<File, FileStamp> = buildMap {
        val pending = ArrayDeque<File>()
        pending.add(root)
        while (pending.isNotEmpty()) {
            for (child in pending.removeLast().listFiles().orEmpty()) {
                val attributes = try {
                    Files.readAttributes(child.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
                } catch (_: NoSuchFileException) {
                    continue
                }
                if (attributes.isDirectory) pending.add(child)
                else if (attributes.isRegularFile) {
                    put(child, FileStamp(attributes.lastModifiedTime().toMillis(), attributes.size()))
                }
            }
        }
    }
    private fun safeState(callback: IAutoPatchCallback, message: String) {
        try {
            callback.onWatchStateChanged(message)
        } catch (t: Throwable) {
            // 客户端已断开
        }
    }

    private fun safeFail(callback: IAutoPatchCallback, message: String) {
        try {
            callback.onAutoPatchFailed(message)
        } catch (t: Throwable) {
            // 客户端已断开
        }
    }

    // ------------------------------------------------------------ 文件覆盖

    /**
     * 递归增量覆盖：只覆盖补丁包内存在的文件与子目录，绝不删除目标目录中游戏原有的资源。
     */
    private fun copyRecursively(source: File, target: File, bufferSize: Int): Int {
        var count = 0
        val children = source.listFiles() ?: throw IOException("无法读取目录: " + source.absolutePath)
        for (child in children) {
            val destination = File(target, child.name)
            if (child.isDirectory) {
                if (!destination.exists() && !destination.mkdirs()) {
                    throw IOException("无法创建目录: " + destination.absolutePath)
                }
                count += copyRecursively(child, destination, bufferSize)
            } else if (child.isFile) {
                val parent = destination.parentFile
                if (parent != null && !parent.exists() && !parent.mkdirs()) {
                    throw IOException("无法创建父目录: " + parent.absolutePath)
                }
                val temporary = File.createTempFile(".limbus-", ".tmp", destination.parentFile)
                try {
                    val size = child.length()
                    val copiedBytes = child.inputStream().use { input ->
                        temporary.outputStream().use { output -> input.copyTo(output, bufferSize) }
                    }
                    if (copiedBytes != size) {
                        throw IOException("补丁文件大小校验失败: " + child.name)
                    }
                    Os.rename(temporary.absolutePath, destination.absolutePath)
                } finally {
                    temporary.delete()
                }
                count++
            }
        }
        return count
    }

    private companion object {
        private const val TAG = "LimbusAutoWatch"
        private const val POLL_INTERVAL_MS = 300L
        private const val STABLE_THRESHOLD = 2
        private const val QUIET_WINDOW_MS = 850L
        private const val WRITE_POLL_INTERVAL_MS = 150L
        private const val AUTO_COPY_HANDOFF_MS = 2_000L
        private const val DEFAULT_TIMEOUT_MS = 60_000L
    }
}
