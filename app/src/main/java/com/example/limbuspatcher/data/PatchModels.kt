package com.example.limbuspatcher.data

/** 游戏内语言对应的汉化资产文件名 */
enum class PatchLanguage(val assetName: String) {
    JP("jp.zip"),
    KR("kr.zip");

    companion object {
        fun fromTag(tag: String?): PatchLanguage? =
            PatchLanguage.values().firstOrNull { it.name.equals(tag, ignoreCase = true) }
    }
}

/** GitHub Release 中的单个资产 */
data class ReleaseAsset(
    val name: String,
    val downloadUrl: String,
    val size: Long
)

/** GitHub Release 概览 */
data class RemoteRelease(
    val tagName: String,
    val publishedAt: String,
    val assets: List<ReleaseAsset>,
    val repoSlug: String = ""
) {
    /**
     * 依次按「文件名完全相同 -> 文件名后缀 -> 文件名内含语言标记」匹配资产，
     * 以兼容 jp.zip / JP.zip / LimbusLocalize_jp.zip 等不同命名。
     */
    fun assetFor(language: PatchLanguage): ReleaseAsset? {
        assets.firstOrNull { it.name.equals(language.assetName, ignoreCase = true) }
            ?.let { return it }
        assets.firstOrNull { it.name.endsWith(language.assetName, ignoreCase = true) }
            ?.let { return it }
        val code = language.name.lowercase()
        return assets.firstOrNull { hasLanguageToken(it.name, code) }
    }

    private fun hasLanguageToken(name: String, code: String): Boolean {
        val lower = name.lowercase()
        var index = lower.indexOf(code)
        while (index >= 0) {
            val before = if (index == 0) ' ' else lower[index - 1]
            val after = if (index + code.length >= lower.length) ' ' else lower[index + code.length]
            if (!before.isLetterOrDigit() && !after.isLetterOrDigit()) return true
            index = lower.indexOf(code, index + 1)
        }
        return false
    }
}

/** 本地已就绪补丁的元信息 */
data class LocalPatchInfo(
    val tag: String,
    val language: PatchLanguage,
    val updatedAt: Long,
    val fileCount: Int,
    val ready: Boolean
)
