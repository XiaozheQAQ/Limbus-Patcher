package com.example.limbuspatcher.data

import android.content.Context
import android.content.Intent
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import com.example.limbuspatcher.R
import com.example.limbuspatcher.ui.LaunchGameActivity

/**
 * 补丁元信息持久化（SharedPreferences）。
 */
class PatchStore(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun save(info: LocalPatchInfo) {
        prefs.edit()
            .putString(KEY_TAG, info.tag)
            .putString(KEY_PATCH_LANGUAGE, info.language.name)
            .putLong(KEY_UPDATED_AT, info.updatedAt)
            .putInt(KEY_FILE_COUNT, info.fileCount)
            .putBoolean(KEY_READY, info.ready)
            .apply()
    }

    fun load(): LocalPatchInfo? {
        if (!prefs.getBoolean(KEY_READY, false)) return null
        val tag = prefs.getString(KEY_TAG, null) ?: return null
        val language = PatchLanguage.fromTag(prefs.getString(KEY_PATCH_LANGUAGE, null))
            ?: PatchLanguage.JP
        return LocalPatchInfo(
            tag = tag,
            language = language,
            updatedAt = prefs.getLong(KEY_UPDATED_AT, 0L),
            fileCount = prefs.getInt(KEY_FILE_COUNT, 0),
            ready = true
        )
    }

    var uiLanguage: PatchLanguage
        get() = PatchLanguage.fromTag(prefs.getString(KEY_UI_LANGUAGE, null)) ?: PatchLanguage.JP
        set(value) {
            prefs.edit().putString(KEY_UI_LANGUAGE, value.name).apply()
        }

    var lastMirror: String
        get() = prefs.getString(KEY_MIRROR, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_MIRROR, value).apply()
        }

    var remoteTag: String
        get() = prefs.getString(KEY_REMOTE_TAG, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_REMOTE_TAG, value).apply()
        }

    /** 上一次成功拉取 Release 时实际命中的仓库（可能因 404 回退到主仓库） */
    /** 启动游戏时自动监听资源校验并在静默窗口注入 */
    var autoWatchEnabled: Boolean
        get() = prefs.getBoolean(KEY_AUTO_WATCH, true)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTO_WATCH, value).apply()
        }

    /** 自动注入成功后自动关闭悬浮窗 */
    var autoHideOverlayAfterSuccess: Boolean
        get() = prefs.getBoolean(KEY_AUTO_HIDE, true)
        set(value) {
            prefs.edit().putBoolean(KEY_AUTO_HIDE, value).apply()
        }

    /**
     * 请求创建桌面「一键汉化启动」快捷方式。
     * @return 是否成功发起创建请求（桌面不支持时返回 false）
     */
    fun createPinnedShortcut(context: Context): Boolean {
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) return false
        val intent = Intent(context, LaunchGameActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val shortcut = ShortcutInfoCompat.Builder(context, SHORTCUT_ID)
            .setShortLabel(context.getString(R.string.shortcut_short_label))
            .setLongLabel(context.getString(R.string.shortcut_long_label))
            .setIcon(IconCompat.createWithResource(context, R.drawable.ic_launcher_foreground))
            .setIntent(intent)
            .build()
        return try {
            ShortcutManagerCompat.requestPinShortcut(context, shortcut, null)
        } catch (t: Throwable) {
            false
        }
    }

    var remoteRepo: String
        get() = prefs.getString(KEY_REMOTE_REPO, "") ?: ""
        set(value) {
            prefs.edit().putString(KEY_REMOTE_REPO, value).apply()
        }

    /** 用户配置的 GitHub 仓库（owner/repo），仓库迁移时无需重新编译 */
    var repoSlug: String
        get() = prefs.getString(KEY_REPO, PatchRepository.DEFAULT_REPO)
            ?: PatchRepository.DEFAULT_REPO
        set(value) {
            prefs.edit().putString(KEY_REPO, value).apply()
        }

    companion object {
        private const val PREF_NAME = "limbus_patcher"
        private const val KEY_TAG = "patch_tag"
        private const val KEY_PATCH_LANGUAGE = "patch_language"
        private const val KEY_UI_LANGUAGE = "ui_language"
        private const val KEY_UPDATED_AT = "patch_updated_at"
        private const val KEY_FILE_COUNT = "patch_file_count"
        private const val KEY_READY = "patch_ready"
        private const val KEY_MIRROR = "mirror_prefix"
        private const val KEY_REMOTE_TAG = "remote_tag"
        private const val KEY_REMOTE_REPO = "remote_repo"
        private const val KEY_AUTO_WATCH = "auto_watch_enabled"
        private const val KEY_AUTO_HIDE = "auto_hide_overlay"
        private const val SHORTCUT_ID = "limbus_quick_launch"
        private const val KEY_REPO = "repo_slug"
    }
}
