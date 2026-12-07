package com.example.limbuspatcher.data

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray

/**
 * 汉化包获取 / 镜像加速 / 原子化安全解压 / 目录结构自适应。
 *
 * 全部方法均为阻塞式，调用方需放在 IO 线程（协程 Dispatchers.IO）。
 */
class PatchRepository(private val context: Context) {

    companion object {
        private const val MAX_ZIP_ENTRIES = 20_000
        private const val MAX_ZIP_FILE_BYTES = 32L * 1024 * 1024
        private const val MAX_ZIP_TOTAL_BYTES = 256L * 1024 * 1024
        private const val DISK_RESERVE_BYTES = 16L * 1024 * 1024
        /** 默认仓库：Android 专用发布仓库（不存在或 404 时自动回退到主仓库） */
        const val DEFAULT_REPO = "LocalizeLimbusCompany/LocalizeLimbusCompanyForAndroid"

        /** 主仓库：默认仓库 404 时的回退目标之一 */
        const val FALLBACK_REPO = "LocalizeLimbusCompany/LocalizeLimbusCompany"

        /**
         * 实际仍在维护、发布 jp.zip / kr.zip 的安卓汉化仓库。
         * 默认仓库（owner 为 LocalizeLimbusCompany 的那个）目前返回 404，
         * 因此自动回退链会依次尝试它，保证开箱可用；仓库迁移时可在界面直接改。
         */
        const val ANDROID_REPO = "pzwboy/LocalizeLimbusCompanyForAndroid"

        /** 每次拉取的 Release 数量（含 Pre-release） */
        const val RELEASES_PER_PAGE = 5

        const val MIRROR_GH_PROXY = "https://gh-proxy.com/"

        private const val USER_AGENT = "LimbusPatcher-Android"
        private const val ACCEPT_GITHUB_JSON = "application/vnd.github+json"
        private const val BUFFER_SIZE = 64 * 1024
        private const val HTTP_NOT_FOUND = 404
        private const val MAX_SCAN_DEPTH = 8

        /**
         * GitHub API 地址：必须直连，镜像前缀只允许拼接在资产 browser_download_url 之前。
         * 使用 releases 列表（而非 /releases/latest）：仓库只发 Pre-release 时 latest 会 404。
         */
        fun releasesApiUrl(repoSlug: String): String =
            "https://api.github.com/repos/" + repoSlug + "/releases?per_page=" + RELEASES_PER_PAGE
    }

    private val store = PatchStore(context)

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(120, TimeUnit.SECONDS)
            .writeTimeout(120, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    // ---------------------------------------------------------------- GitHub

    fun fetchLatestRelease(repoSlug: String, language: PatchLanguage): RemoteRelease {
        val repos = candidateRepos(repoSlug)
        val failures = mutableListOf<String>()

        for (repo in repos) {
            val url = releasesApiUrl(repo)
            val releases = try {
                fetchReleases(url, repo)
            } catch (e: HttpStatusException) {
                failures += e.message.orEmpty()
                if (e.statusCode == HTTP_NOT_FOUND) continue
                throw IOException(failures.joinToString("；"), e)
            } catch (e: IOException) {
                failures += (e.message ?: e.javaClass.simpleName) + " (URL: " + url + ")"
                throw IOException(failures.joinToString("；"), e)
            }

            if (releases.isEmpty()) {
                failures += "仓库暂无 Release (URL: " + url + ")"
                continue
            }

            val matched = releases.firstOrNull { it.assetFor(language) != null }
            if (matched != null) return matched

            val sampleAssets = releases.first().assets.joinToString(", ") { it.name }
            failures += "最近 " + releases.size + " 个 Release 均不包含 " + language.assetName +
                "（现有资产：" + sampleAssets.ifBlank { "无" } + "）(URL: " + url + ")"
        }

        if (failures.isEmpty()) {
            failures += "未找到可用的 Release（仓库：" + repos.joinToString(", ") + "）"
        }
        throw IOException(failures.joinToString("；"))
    }

    private fun candidateRepos(repoSlug: String): List<String> {
        val normalized = repoSlug.trim()
        val primary = if (normalized.isEmpty()) DEFAULT_REPO else normalized
        val candidates = mutableListOf(primary)
        if (primary.equals(DEFAULT_REPO, ignoreCase = true)) {
            candidates += FALLBACK_REPO
            candidates += ANDROID_REPO
        }
        return candidates.distinct()
    }

    private fun fetchReleases(url: String, repoSlug: String): List<RemoteRelease> {
        val request = Request.Builder()
            .url(url)
            .header("Accept", ACCEPT_GITHUB_JSON)
            .header("User-Agent", USER_AGENT)
            .get()
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw HttpStatusException(response.code, url)
            }
            val body = response.body ?: throw IOException("GitHub API 返回空响应体 (URL: " + url + ")")
            val array = try {
                JSONArray(body.string())
            } catch (e: Exception) {
                throw IOException("GitHub API 响应解析失败 (URL: " + url + ")", e)
            }

            val releases = mutableListOf<RemoteRelease>()
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val tag = item.optString("tag_name")
                if (tag.isBlank()) continue
                val publishedAt = item.optString("published_at")
                val assetsArray = item.optJSONArray("assets")
                val assets = mutableListOf<ReleaseAsset>()
                if (assetsArray != null) {
                    for (assetIndex in 0 until assetsArray.length()) {
                        val assetItem = assetsArray.optJSONObject(assetIndex) ?: continue
                        val name = assetItem.optString("name")
                        val downloadUrl = assetItem.optString("browser_download_url")
                        if (name.isBlank() || downloadUrl.isBlank()) continue
                        assets += ReleaseAsset(
                            name = name,
                            downloadUrl = downloadUrl,
                            size = assetItem.optLong("size", 0L)
                        )
                    }
                }
                releases += RemoteRelease(
                    tagName = tag,
                    publishedAt = publishedAt,
                    assets = assets,
                    repoSlug = repoSlug
                )
            }
            return releases
        }
    }

    /** GitHub API 返回非 2xx（错误信息自带真实请求 URL，便于定位） */
    private class HttpStatusException(val statusCode: Int, url: String) :
        IOException("GitHub API 请求失败：HTTP " + statusCode + " (URL: " + url + ")")

    // ---------------------------------------------------------------- 远端安装

    fun installFromRemote(
        release: RemoteRelease,
        language: PatchLanguage,
        mirrorPrefix: String,
        onProgress: (downloaded: Long, total: Long) -> Unit
    ): LocalPatchInfo {
        val asset = release.assetFor(language)
            ?: throw IOException("版本 " + release.tagName + " 中未找到 " + language.assetName + " 资源")

        val tmpZip = PatchPaths.downloadZip(context)
        if (tmpZip.exists() && !tmpZip.delete()) {
            throw IOException("无法清理旧的临时下载文件")
        }

        download(buildDownloadUrl(asset.downloadUrl, mirrorPrefix), tmpZip, onProgress)

        if (!tmpZip.exists() || tmpZip.length() <= 0L) {
            throw IOException("补丁下载失败：文件为空")
        }

        val info = publishFromZip(tmpZip, language, release.tagName)
        tmpZip.delete()
        return info
    }

    // ---------------------------------------------------------------- 本地导入

    fun installFromLocalZip(uri: Uri, language: PatchLanguage): LocalPatchInfo {
        val displayName = queryDisplayName(uri) ?: "patch.zip"
        val tmpZip = PatchPaths.importZip(context)
        if (tmpZip.exists() && !tmpZip.delete()) {
            throw IOException("无法清理旧的临时导入文件")
        }
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IOException("无法读取所选文件，请重新选择")
        input.use { stream ->
            FileOutputStream(tmpZip).use { output ->
                stream.copyTo(output, BUFFER_SIZE)
            }
        }
        if (!tmpZip.exists() || tmpZip.length() <= 0L) {
            throw IOException("所选文件为空")
        }
        try {
            return publishFromZip(tmpZip, language, "本地导入 (" + displayName + ")")
        } finally {
            tmpZip.delete()
        }
    }

    // ---------------------------------------------------------------- 内部实现

    private fun buildDownloadUrl(rawUrl: String, mirrorPrefix: String): String {
        val mirror = mirrorPrefix.trim()
        if (mirror.isEmpty() || mirror.equals("direct", ignoreCase = true)) return rawUrl
        val normalized = if (mirror.endsWith("/")) mirror else mirror + "/"
        return normalized + rawUrl.trimStart('/')
    }

    private fun download(
        url: String,
        target: File,
        onProgress: (downloaded: Long, total: Long) -> Unit
    ) {
        target.parentFile?.mkdirs()
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/octet-stream")
            .get()
            .build()

        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("补丁下载失败：HTTP " + response.code)
            }
            val body = response.body ?: throw IOException("补丁下载失败：响应体为空")
            val total = body.contentLength()
            body.byteStream().use { input ->
                FileOutputStream(target).use { output ->
                    val buffer = ByteArray(BUFFER_SIZE)
                    var downloaded = 0L
                    var read = input.read(buffer)
                    while (read != -1) {
                        output.write(buffer, 0, read)
                        downloaded += read
                        onProgress(downloaded, total)
                        read = input.read(buffer)
                    }
                    output.flush()
                }
            }
        }
    }

    /**
     * 解压 -> 目录自适应 -> 发布到正式目录 -> 写入元信息。
     */
    private fun publishFromZip(zipFile: File, language: PatchLanguage, tag: String): LocalPatchInfo {
        val extractDir = PatchPaths.extractTmp(context)
        try {
            extractZipSafely(zipFile, extractDir)
        } catch (e: Exception) {
            extractDir.deleteRecursively()
            throw e
        }

        val effectiveSource = resolveEffectiveSource(extractDir)
        if (!containsAnyFile(effectiveSource)) {
            extractDir.deleteRecursively()
            throw IOException("补丁包内没有可用的资源文件")
        }

        val readyDir = PatchPaths.readyDir(context)
        if (readyDir.exists() && !readyDir.deleteRecursively()) {
            extractDir.deleteRecursively()
            throw IOException("无法清理旧的补丁目录：" + readyDir.absolutePath)
        }
        if (!readyDir.mkdirs() && !readyDir.isDirectory) {
            extractDir.deleteRecursively()
            throw IOException("无法创建补丁目录：" + readyDir.absolutePath)
        }

        val copied = copyDirectory(effectiveSource, readyDir)
        extractDir.deleteRecursively()
        if (copied <= 0) throw IOException("补丁包内没有可用的资源文件")

        val info = LocalPatchInfo(
            tag = tag,
            language = language,
            updatedAt = System.currentTimeMillis(),
            fileCount = copied,
            ready = true
        )
        store.save(info)
        return info
    }

    /**
     * 原子化安全解压，包含 Zip Slip 校验。
     */
    private fun extractZipSafely(zipFile: File, destDir: File) {
        if (destDir.exists() && !destDir.deleteRecursively()) {
            throw IOException("无法清理临时解压目录")
        }
        if (!destDir.mkdirs() && !destDir.isDirectory) {
            throw IOException("无法创建临时解压目录")
        }
        val destRoot = destDir.canonicalFile
        val destPrefix = destRoot.path + File.separator

        ZipFile(zipFile).use { zip ->
            if (zip.size() > MAX_ZIP_ENTRIES) throw IOException("压缩包条目过多")
            val seen = HashSet<String>()
            val buffer = ByteArray(BUFFER_SIZE)
            var totalBytes = 0L
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                val entryName = entry.name
                if (entryName.isBlank()) continue
                if (entryName.contains("__MACOSX")) continue

                val target = File(destRoot, entryName)
                val canonical = target.canonicalPath
                if (!canonical.startsWith(destPrefix)) {
                    throw SecurityException("检测到非法压缩包路径（Zip Slip）：" + entryName)
                }

                if (!seen.add(canonical)) throw IOException("压缩包路径重复：" + entryName)
                if (entryName.count { it == '/' } > 32) throw IOException("压缩包目录层级过深")
                if (entry.isDirectory) {
                    if (!target.exists() && !target.mkdirs()) {
                        throw IOException("无法创建目录：" + target.absolutePath)
                    }
                    continue
                }

                val parent = target.parentFile
                if (parent != null && !parent.exists() && !parent.mkdirs()) {
                    throw IOException("无法创建目录：" + parent.absolutePath)
                }
                val space = destRoot.usableSpace
                if (entry.size > MAX_ZIP_FILE_BYTES || entry.size > MAX_ZIP_TOTAL_BYTES - totalBytes ||
                    space < DISK_RESERVE_BYTES || entry.size > space - DISK_RESERVE_BYTES
                ) throw IOException("压缩包超出解压限制或剩余空间不足：" + entryName)

                val zipInput = zip.getInputStream(entry)
                    ?: throw IOException("无法读取压缩条目：" + entryName)
                zipInput.use { input ->
                    FileOutputStream(target).use { output ->
                        var fileBytes = 0L
                        val crc = java.util.zip.CRC32()
                        while (true) {
                            val read = input.read(buffer)
                            if (read < 0) break
                            fileBytes += read
                            totalBytes += read
                            if (fileBytes > entry.size || fileBytes > MAX_ZIP_FILE_BYTES ||
                                totalBytes > MAX_ZIP_TOTAL_BYTES
                            ) throw IOException("压缩条目超出大小限制：" + entryName)
                            output.write(buffer, 0, read)
                            crc.update(buffer, 0, read)
                        }
                        if (fileBytes != entry.size || crc.value != entry.crc) {
                            throw IOException("压缩条目校验失败：" + entryName)
                        }
                    }
                }
            }
        }
    }

    /**
     * 目录结构自适应（按优先级）：
     * 1. 根目录直接包含 files/                      -> 根/files
     * 2. 安卓整包路径 Android/data/<pkg>/files/...  -> 该 files 目录
     * 3. 单层包裹目录内包含 files/                  -> 包裹目录/files
     * 4. 单层包裹目录内包含 Lang/                   -> 包裹目录
     * 5. 其余情况（根目录直接含 Assets/ 等）        -> 根
     *
     * 说明：jp.zip / kr.zip 实际结构为
     * Android/data/com.ProjectMoon.LimbusCompany/files/Assets/Resources_moved/Localize/jp/...
     * 必须剥离到 files 这一层，否则会把文件复制到游戏的 files/Android/data/... 错误位置。
     */
    private fun resolveEffectiveSource(root: File): File {
        findChild(root, "files")?.takeIf { it.isDirectory }?.let { return it }

        findGameFilesDir(root)?.let { return it }

        val topDirs = root.listFiles()?.filter { it.isDirectory }.orEmpty()
        if (topDirs.size == 1) {
            val only = topDirs.first()
            findChild(only, "files")?.takeIf { it.isDirectory }?.let { return it }
            if (findChild(only, "lang")?.isDirectory == true) return only
        }
        return root
    }

    /**
     * 在解压结果中查找游戏的数据根目录（名为 files，且包含 Assets 或 Localize）。
     * 取层级最深的一个，避免误命中外层同名目录。
     */
    private fun findGameFilesDir(root: File): File? {
        var best: File? = null
        var bestDepth = -1
        walkDirectories(root, 0, MAX_SCAN_DEPTH) { dir, depth ->
            if (dir.name.equals("files", ignoreCase = true) &&
                (findChild(dir, "Assets") != null || findChild(dir, "Localize") != null)
            ) {
                if (depth > bestDepth) {
                    best = dir
                    bestDepth = depth
                }
            }
        }
        return best
    }

    private fun walkDirectories(dir: File, depth: Int, maxDepth: Int, visit: (File, Int) -> Unit) {
        if (depth > maxDepth) return
        visit(dir, depth)
        val children = dir.listFiles() ?: return
        for (child in children) {
            if (child.isDirectory) walkDirectories(child, depth + 1, maxDepth, visit)
        }
    }

    private fun findChild(dir: File, name: String): File? =
        dir.listFiles()?.firstOrNull { it.name.equals(name, ignoreCase = true) }

    private fun containsAnyFile(dir: File): Boolean {
        if (!dir.isDirectory) return false
        return dir.walkTopDown().any { it.isFile }
    }

    private fun copyDirectory(source: File, target: File): Int {
        var count = 0
        val children = source.listFiles() ?: return 0
        for (child in children) {
            val destination = File(target, child.name)
            if (child.isDirectory) {
                if (!destination.exists() && !destination.mkdirs()) {
                    throw IOException("无法创建目录：" + destination.absolutePath)
                }
                count += copyDirectory(child, destination)
            } else if (child.isFile) {
                val parent = destination.parentFile
                if (parent != null && !parent.exists() && !parent.mkdirs()) {
                    throw IOException("无法创建目录：" + parent.absolutePath)
                }
                child.copyTo(destination, overwrite = true)
                count++
            }
        }
        return count
    }

    private fun queryDisplayName(uri: Uri): String? {
        return try {
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (index >= 0) cursor.getString(index) else null
                } else {
                    null
                }
            }
        } catch (t: Throwable) {
            null
        }
    }
}
