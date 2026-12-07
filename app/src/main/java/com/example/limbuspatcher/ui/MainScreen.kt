package com.example.limbuspatcher.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.limbuspatcher.BuildConfig
import com.example.limbuspatcher.R
import com.example.limbuspatcher.data.GameInspector
import com.example.limbuspatcher.data.LocalPatchInfo
import com.example.limbuspatcher.data.PatchLanguage
import com.example.limbuspatcher.data.PatchPaths
import com.example.limbuspatcher.data.PatchRepository
import com.example.limbuspatcher.data.PatchStore
import com.example.limbuspatcher.service.OverlayService
import com.example.limbuspatcher.shizuku.ShizukuManager
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.BasicComponent
import top.yukonga.miuix.kmp.basic.Button
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.LazyColumn
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Surface
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.basic.TopAppBar
import top.yukonga.miuix.kmp.extra.SuperArrow
import top.yukonga.miuix.kmp.extra.SuperDialog
import top.yukonga.miuix.kmp.extra.SuperSwitch
import top.yukonga.miuix.kmp.extra.SuperDropdown
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.HorizontalDivider

private val ColorOk = Color(0xFF34C759)
private val ColorWarn = Color(0xFFFF9F0A)
private val ColorError = Color(0xFFFF453A)

private data class ProgressInfo(val downloaded: Long, val total: Long)

private fun presetIndexOf(mirror: String): Int = when (mirror.trim()) {
    "" -> 0
    PatchRepository.MIRROR_GH_PROXY -> 1
    else -> 2
}

private fun formatMegabytes(bytes: Long): String =
    String.format(Locale.US, "%.1f MB", bytes / 1048576.0)

private fun normalizeRepo(raw: String): String? {
    var value = raw.trim()
    if (value.isEmpty()) return null
    value = value.removePrefix("https://").removePrefix("http://")
    value = value.removePrefix("www.")
    value = value.removePrefix("github.com/")
    value = value.trim().trimEnd('/')
    if (value.endsWith(".git")) value = value.removeSuffix(".git")
    value = value.trim().trimEnd('/')
    val parts = value.split("/")
    if (parts.size != 2) return null
    val owner = parts[0].trim()
    val repo = parts[1].trim()
    if (owner.isEmpty() || repo.isEmpty()) return null
    val pattern = Regex("[A-Za-z0-9][A-Za-z0-9._-]*")
    if (!pattern.matches(owner) || !pattern.matches(repo)) return null
    return owner + "/" + repo
}

@Composable
fun MainScreen() {
    val context = LocalContext.current
    val store = remember { PatchStore(context) }
    val repository = remember { PatchRepository(context) }
    val scope = rememberCoroutineScope()

    val shizukuState by ShizukuManager.state.collectAsStateWithLifecycle()

    // 首帧只做一次 SharedPreferences 读取，避免组合期间反复访问
    val overlayGranted = remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    val gameInfo = remember { mutableStateOf<GameInspector.GameInfo?>(null) }

    val language = remember { mutableStateOf(store.uiLanguage) }
    val mirrorPreset = remember { mutableIntStateOf(presetIndexOf(store.lastMirror)) }
    val mirror = remember { mutableStateOf(store.lastMirror) }
    val repo = remember { mutableStateOf(store.repoSlug) }
    val autoWatch = remember { mutableStateOf(store.autoWatchEnabled) }
    val autoHide = remember { mutableStateOf(store.autoHideOverlayAfterSuccess) }

    val localInfo = remember { mutableStateOf(store.load()) }
    val remoteTag = remember { mutableStateOf(store.remoteTag) }
    val remoteRepo = remember { mutableStateOf(store.remoteRepo) }

    val busy = remember { mutableStateOf(false) }
    val progress = remember { mutableStateOf<ProgressInfo?>(null) }
    val busyLabel = remember { mutableStateOf("") }

    val dialogShow = remember { mutableStateOf(false) }
    val dialogMessage = remember { mutableStateOf("") }
    val pendingImport = remember { mutableStateOf<Uri?>(null) }

    fun toast(message: String) {
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }

    fun showError(message: String) {
        dialogMessage.value = message
        dialogShow.value = true
    }

    val overlayPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        overlayGranted.value = Settings.canDrawOverlays(context)
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri -> pendingImport.value = uri }

    fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    fun requestOverlayPermission() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:" + context.packageName)
        )
        try {
            overlayPermissionLauncher.launch(intent)
        } catch (t: Throwable) {
            try {
                overlayPermissionLauncher.launch(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
            } catch (t2: Throwable) {
                toast(context.getString(R.string.toast_overlay_settings_failed))
            }
        }
    }

    fun launchGame() {
        val intent = context.packageManager.getLaunchIntentForPackage(GameInspector.GAME_PACKAGE)
        if (intent == null) {
            toast(context.getString(R.string.toast_game_missing_launch))
            return
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        try {
            context.startActivity(intent)
        } catch (t: Throwable) {
            toast(context.getString(R.string.toast_game_missing_launch))
        }
    }

    fun startOverlay(launchGame: Boolean, autoWatch: Boolean) {
        if (!Settings.canDrawOverlays(context)) {
            toast(context.getString(R.string.toast_need_overlay))
            requestOverlayPermission()
            return
        }
        if (OverlayService.isRunning) {
            if (launchGame) launchGame() else toast(context.getString(R.string.toast_overlay_running))
            return
        }
        if (launchGame) {
            if (!PatchPaths.hasReadyPatch(context)) {
                toast(context.getString(R.string.toast_patch_not_ready))
                return
            }
            if (ShizukuManager.state.value != ShizukuManager.State.READY) {
                toast(context.getString(R.string.toast_shizuku_not_ready))
                return
            }
        }
        ensureNotificationPermission()
        try {
            OverlayService.start(context, autoWatch)
        } catch (t: Throwable) {
            showError(context.getString(R.string.toast_overlay_start_failed, t.message ?: ""))
            return
        }
        toast(context.getString(R.string.toast_overlay_started))
        if (launchGame) {
            Handler(Looper.getMainLooper()).postDelayed({ launchGame() }, 700L)
        }
    }

    fun shizukuAction() {
        when (ShizukuManager.state.value) {
            ShizukuManager.State.NOT_INSTALLED -> {
                if (!ShizukuManager.openShizukuDownloadPage()) {
                    toast(context.getString(R.string.toast_browser_failed))
                }
            }

            ShizukuManager.State.SERVICE_STOPPED -> {
                if (!ShizukuManager.openShizukuApp()) {
                    toast(context.getString(R.string.toast_shizuku_launch_failed))
                }
            }

            ShizukuManager.State.PERMISSION_DENIED -> ShizukuManager.requestPermission()
            ShizukuManager.State.CONNECTING, ShizukuManager.State.READY -> ShizukuManager.refresh()
        }
    }

    fun downloadPatch() {
        if (busy.value) return
        val rawRepo = repo.value.trim()
        val normalized = if (rawRepo.isEmpty()) {
            PatchRepository.DEFAULT_REPO
        } else {
            normalizeRepo(rawRepo)
        }
        if (normalized == null) {
            showError(context.getString(R.string.toast_repo_invalid))
            return
        }
        if (normalized != rawRepo) repo.value = normalized
        store.repoSlug = normalized

        val lang = language.value
        val effectiveMirror = when (mirrorPreset.intValue) {
            0 -> ""
            1 -> PatchRepository.MIRROR_GH_PROXY
            else -> mirror.value.trim()
        }

        busy.value = true
        busyLabel.value = context.getString(R.string.progress_preparing)
        progress.value = ProgressInfo(0L, -1L)

        scope.launch {
            try {
                val release = withContext(Dispatchers.IO) {
                    repository.fetchLatestRelease(normalized, lang)
                }
                remoteTag.value = release.tagName
                remoteRepo.value = release.repoSlug
                store.remoteTag = release.tagName
                store.remoteRepo = release.repoSlug
                if (normalized == PatchRepository.DEFAULT_REPO &&
                    release.repoSlug.isNotBlank() &&
                    release.repoSlug != PatchRepository.DEFAULT_REPO
                ) {
                    repo.value = release.repoSlug
                    store.repoSlug = release.repoSlug
                }

                val info = withContext(Dispatchers.IO) {
                    repository.installFromRemote(release, lang, effectiveMirror) { done, total ->
                        progress.value = ProgressInfo(done, total)
                    }
                }
                localInfo.value = info
                toast(context.getString(R.string.toast_download_success, info.tag, info.fileCount))
            } catch (t: Throwable) {
                showError(t.message ?: t.javaClass.simpleName)
            } finally {
                busy.value = false
                progress.value = null
                busyLabel.value = ""
            }
        }
    }

    LaunchedEffect(Unit) {
        ensureNotificationPermission()
        gameInfo.value = withContext(Dispatchers.IO) { GameInspector.inspect(context) }
    }

    LaunchedEffect(pendingImport.value) {
        val uri = pendingImport.value ?: return@LaunchedEffect
        pendingImport.value = null
        if (busy.value) return@LaunchedEffect
        busy.value = true
        busyLabel.value = context.getString(R.string.progress_importing)
        progress.value = null
        try {
            val info = withContext(Dispatchers.IO) {
                repository.installFromLocalZip(uri, language.value)
            }
            localInfo.value = info
            toast(context.getString(R.string.toast_import_success, info.tag, info.fileCount))
        } catch (t: Throwable) {
            showError(t.message ?: t.javaClass.simpleName)
        } finally {
            busy.value = false
            busyLabel.value = ""
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        overlayGranted.value = Settings.canDrawOverlays(context)
        localInfo.value = store.load()
        scope.launch(Dispatchers.IO) {
            gameInfo.value = GameInspector.inspect(context)
        }
    }

    val scrollBehavior = MiuixScrollBehavior()

    Scaffold(
        topBar = {
            TopAppBar(
                title = stringResource(R.string.app_name),
                scrollBehavior = scrollBehavior
            )
        },
        bottomBar = {
            BottomActionBar(
                busy = busy.value,
                onOverlayOnly = { startOverlay(false, false) },
                onStartAll = { startOverlay(true, autoWatch.value) }
            )
        }
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize()) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp,
                    top = innerPadding.calculateTopPadding() + 8.dp,
                    end = 16.dp,
                    bottom = innerPadding.calculateBottomPadding() + 16.dp
                ),
                topAppBarScrollBehavior = scrollBehavior
            ) {
                item {
                    StatusCard(
                        shizukuState = shizukuState,
                        overlayGranted = overlayGranted.value,
                        gameInfo = gameInfo.value,
                        onShizukuClick = { shizukuAction() },
                        onOverlayClick = {
                            if (overlayGranted.value) {
                                toast(context.getString(R.string.status_overlay_on))
                            } else {
                                requestOverlayPermission()
                            }
                        }
                    )
                }
                item { Spacer(Modifier.height(12.dp)) }
                item {
                    PatchCard(
                        language = language,
                        mirrorPreset = mirrorPreset,
                        mirror = mirror,
                        repo = repo,
                        localInfo = localInfo.value,
                        remoteTag = remoteTag.value,
                        remoteRepo = remoteRepo.value,
                        busy = busy,
                        progress = progress,
                        busyLabel = busyLabel,
                        onLanguageSelected = { lang ->
                            language.value = lang
                            store.uiLanguage = lang
                        },
                        onMirrorPresetSelected = { index ->
                            mirrorPreset.intValue = index
                            when (index) {
                                0 -> mirror.value = ""
                                1 -> mirror.value = PatchRepository.MIRROR_GH_PROXY
                                else -> if (mirror.value == PatchRepository.MIRROR_GH_PROXY) {
                                    mirror.value = ""
                                }
                            }
                            store.lastMirror = mirror.value
                        },
                        onMirrorChanged = {
                            mirror.value = it
                            store.lastMirror = it
                        },
                        onRepoChanged = {
                            repo.value = it
                            store.repoSlug = it.trim()
                        },
                        onDownload = { downloadPatch() },
                        onImport = {
                            importLauncher.launch(
                                arrayOf(
                                    "application/zip",
                                    "application/x-zip-compressed",
                                    "application/octet-stream",
                                    "*/*"
                                )
                            )
                        }
                    )
                }
                item { Spacer(Modifier.height(12.dp)) }
                item {
                    AutomationCard(
                        autoWatch = autoWatch.value,
                        autoHide = autoHide.value,
                        onAutoWatchChange = {
                            autoWatch.value = it
                            store.autoWatchEnabled = it
                        },
                        onAutoHideChange = {
                            autoHide.value = it
                            store.autoHideOverlayAfterSuccess = it
                        },
                        onAddShortcut = {
                            val created = store.createPinnedShortcut(context)
                            toast(
                                context.getString(
                                    if (created) R.string.toast_shortcut_added
                                    else R.string.toast_shortcut_unsupported
                                )
                            )
                        }
                    )
                }
                item { Spacer(Modifier.height(12.dp)) }
                item { GuideCard() }
                item { FooterText() }
            }

            ErrorDialog(show = dialogShow, message = dialogMessage)
        }
    }
}

@Composable
private fun StatusCard(
    shizukuState: ShizukuManager.State,
    overlayGranted: Boolean,
    gameInfo: GameInspector.GameInfo?,
    onShizukuClick: () -> Unit,
    onOverlayClick: () -> Unit
) {
    val shizukuLabel = when (shizukuState) {
        ShizukuManager.State.NOT_INSTALLED -> stringResource(R.string.status_shizuku_not_installed)
        ShizukuManager.State.SERVICE_STOPPED -> stringResource(R.string.status_shizuku_stopped)
        ShizukuManager.State.PERMISSION_DENIED -> stringResource(R.string.status_shizuku_denied)
        ShizukuManager.State.CONNECTING -> stringResource(R.string.status_shizuku_connecting)
        ShizukuManager.State.READY -> stringResource(R.string.status_shizuku_ready)
    }
    val shizukuColor = when (shizukuState) {
        ShizukuManager.State.READY -> ColorOk
        ShizukuManager.State.PERMISSION_DENIED, ShizukuManager.State.SERVICE_STOPPED -> ColorWarn
        else -> ColorError
    }
    val shizukuHint = when (shizukuState) {
        ShizukuManager.State.NOT_INSTALLED -> stringResource(R.string.status_hint_install_shizuku)
        ShizukuManager.State.SERVICE_STOPPED -> stringResource(R.string.action_open_shizuku)
        ShizukuManager.State.PERMISSION_DENIED -> stringResource(R.string.action_request_permission)
        ShizukuManager.State.CONNECTING -> stringResource(R.string.status_shizuku_connecting)
        ShizukuManager.State.READY -> null
    }

    val overlayLabel = stringResource(
        if (overlayGranted) R.string.status_overlay_on else R.string.status_overlay_off
    )
    val overlayHint = stringResource(
        if (overlayGranted) R.string.status_overlay_hint_on else R.string.status_overlay_hint_off
    )

    val gameLabel = if (gameInfo == null) {
        stringResource(R.string.status_checking)
    } else if (gameInfo.installed) {
        stringResource(R.string.status_game_installed)
    } else {
        stringResource(R.string.status_game_not_installed)
    }
    val gameHint = if (gameInfo == null) {
        null
    } else if (gameInfo.installed) {
        stringResource(R.string.game_installed_format, gameInfo.versionName ?: "?")
    } else {
        null
    }
    val gameColor = when {
        gameInfo == null -> ColorWarn
        gameInfo.installed -> ColorOk
        else -> ColorError
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        BasicComponent(
            title = stringResource(R.string.status_shizuku_label),
            summary = shizukuHint,
            rightActions = {
                Text(text = shizukuLabel, color = shizukuColor, fontSize = 14.sp)
            },
            onClick = onShizukuClick
        )
        CardDivider()
        BasicComponent(
            title = stringResource(R.string.status_overlay_label),
            summary = overlayHint,
            rightActions = {
                Text(
                    text = overlayLabel,
                    color = if (overlayGranted) ColorOk else ColorWarn,
                    fontSize = 14.sp
                )
            },
            onClick = onOverlayClick
        )
        CardDivider()
        BasicComponent(
            title = stringResource(R.string.status_game_label),
            summary = gameHint,
            rightActions = {
                Text(text = gameLabel, color = gameColor, fontSize = 14.sp)
            }
        )
    }
}

@Composable
private fun PatchCard(
    language: MutableState<PatchLanguage>,
    mirrorPreset: MutableIntState,
    mirror: MutableState<String>,
    repo: MutableState<String>,
    localInfo: LocalPatchInfo?,
    remoteTag: String,
    remoteRepo: String,
    busy: MutableState<Boolean>,
    progress: MutableState<ProgressInfo?>,
    busyLabel: MutableState<String>,
    onLanguageSelected: (PatchLanguage) -> Unit,
    onMirrorPresetSelected: (Int) -> Unit,
    onMirrorChanged: (String) -> Unit,
    onRepoChanged: (String) -> Unit,
    onDownload: () -> Unit,
    onImport: () -> Unit
) {
    val languageItems = listOf(
        stringResource(R.string.chip_jp),
        stringResource(R.string.chip_kr)
    )
    val mirrorItems = listOf(
        stringResource(R.string.chip_mirror_direct),
        stringResource(R.string.chip_mirror_gh),
        stringResource(R.string.chip_mirror_custom)
    )
    val localSummary = localInfo?.let {
        stringResource(R.string.local_version_value, it.tag, it.fileCount)
    } ?: stringResource(R.string.local_version_empty)
    val remoteSummary = when {
        remoteTag.isBlank() -> stringResource(R.string.remote_version_empty)
        remoteRepo.isBlank() -> remoteTag
        else -> stringResource(R.string.remote_version_value, remoteTag, remoteRepo)
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        SuperDropdown(
            title = stringResource(R.string.patch_language_label),
            items = languageItems,
            selectedIndex = if (language.value == PatchLanguage.KR) 1 else 0,
            onSelectedIndexChange = { index ->
                onLanguageSelected(if (index == 1) PatchLanguage.KR else PatchLanguage.JP)
            }
        )
        CardDivider()
        SuperDropdown(
            title = stringResource(R.string.patch_mirror_label),
            items = mirrorItems,
            selectedIndex = mirrorPreset.intValue,
            onSelectedIndexChange = onMirrorPresetSelected
        )
        if (mirrorPreset.intValue == 2) {
            MirrorField(value = mirror, onValueChange = onMirrorChanged)
        }
        RepoField(value = repo, onValueChange = onRepoChanged)
        CardDivider()
        BasicComponent(
            title = stringResource(R.string.label_local_version),
            summary = localSummary
        )
        CardDivider()
        BasicComponent(
            title = stringResource(R.string.label_remote_version),
            summary = remoteSummary
        )
        if (busy.value) {
            ProgressSection(progress = progress, busyLabel = busyLabel)
        }
        CardDivider()
        SuperArrow(
            title = stringResource(R.string.btn_download),
            summary = if (busy.value) busyLabel.value else null,
            leftAction = {
                Image(
                    painter = painterResource(R.drawable.ic_download),
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    colorFilter = ColorFilter.tint(MiuixTheme.colorScheme.primary)
                )
            },
            enabled = !busy.value,
            onClick = onDownload
        )
        CardDivider()
        SuperArrow(
            title = stringResource(R.string.btn_import),
            leftAction = {
                Image(
                    painter = painterResource(R.drawable.ic_import),
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    colorFilter = ColorFilter.tint(MiuixTheme.colorScheme.primary)
                )
            },
            enabled = !busy.value,
            onClick = onImport
        )
    }
}

@Composable
private fun MirrorField(value: MutableState<String>, onValueChange: (String) -> Unit) {
    TextField(
        value = value.value,
        onValueChange = onValueChange,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
        label = stringResource(R.string.hint_mirror),
        singleLine = true
    )
}

@Composable
private fun RepoField(value: MutableState<String>, onValueChange: (String) -> Unit) {
    TextField(
        value = value.value,
        onValueChange = onValueChange,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 10.dp),
        label = stringResource(R.string.hint_repo),
        singleLine = true
    )
}

@Composable
private fun ProgressSection(
    progress: MutableState<ProgressInfo?>,
    busyLabel: MutableState<String>
) {
    val p = progress.value
    val ratio = if (p != null && p.total > 0L) {
        (p.downloaded.toDouble() / p.total.toDouble()).toFloat()
    } else {
        null
    }
    val text = when {
        p != null && p.total > 0L -> {
            val percent = ((p.downloaded * 100L) / p.total).toInt().coerceIn(0, 100)
            stringResource(
                R.string.progress_format,
                percent,
                formatMegabytes(p.downloaded),
                formatMegabytes(p.total)
            )
        }

        p != null -> stringResource(R.string.progress_downloaded_format, formatMegabytes(p.downloaded))
        else -> busyLabel.value
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp)
    ) {
        Text(
            text = text,
            fontSize = 12.sp,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary
        )
        Spacer(Modifier.height(8.dp))
        PatchProgressBar(progress = ratio)
    }
}

@Composable
private fun AutomationCard(
    autoWatch: Boolean,
    autoHide: Boolean,
    onAutoWatchChange: (Boolean) -> Unit,
    onAutoHideChange: (Boolean) -> Unit,
    onAddShortcut: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.card_automation_title),
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp),
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = MiuixTheme.colorScheme.onSurfaceVariantSummary
        )
        SuperSwitch(
            title = stringResource(R.string.switch_auto_watch_title),
            summary = stringResource(R.string.switch_auto_watch_summary),
            checked = autoWatch,
            onCheckedChange = onAutoWatchChange
        )
        CardDivider()
        SuperSwitch(
            title = stringResource(R.string.switch_auto_hide_title),
            summary = stringResource(R.string.switch_auto_hide_summary),
            checked = autoHide,
            onCheckedChange = onAutoHideChange
        )
        CardDivider()
        SuperArrow(
            title = stringResource(R.string.shortcut_add_title),
            leftAction = {
                Image(
                    painter = painterResource(R.drawable.ic_launcher_foreground),
                    contentDescription = null,
                    modifier = Modifier.size(22.dp)
                )
            },
            onClick = onAddShortcut
        )
    }
}

@Composable
private fun GuideCard() {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = stringResource(R.string.guide_title),
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.guide_step_1),
                fontSize = 13.sp,
                lineHeight = 20.sp,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.guide_step_2),
                fontSize = 13.sp,
                lineHeight = 20.sp,
                color = MiuixTheme.colorScheme.onSurfaceVariantSummary
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = stringResource(R.string.guide_step_3),
                fontSize = 13.sp,
                lineHeight = 20.sp,
                color = MiuixTheme.colorScheme.primary
            )
        }
    }
}

@Composable
private fun FooterText() {
    Text(
        text = stringResource(R.string.footer_version, BuildConfig.VERSION_NAME),
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 14.dp),
        fontSize = 11.sp,
        textAlign = TextAlign.Center,
        color = MiuixTheme.colorScheme.onBackgroundVariant
    )
}

@Composable
private fun ErrorDialog(show: MutableState<Boolean>, message: MutableState<String>) {
    SuperDialog(
        show = show,
        title = stringResource(R.string.dialog_title),
        summary = message.value,
        onDismissRequest = { show.value = false }
    ) {
        Button(
            onClick = { show.value = false },
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColorsPrimary()
        ) {
            Text(
                text = stringResource(R.string.dialog_ok),
                color = MiuixTheme.colorScheme.onPrimary,
                fontSize = 15.sp
            )
        }
    }
}

@Composable
private fun CardDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(horizontal = 16.dp),
        thickness = 0.5.dp,
        color = MiuixTheme.colorScheme.dividerLine
    )
}

@Composable
private fun BottomActionBar(
    busy: Boolean,
    onOverlayOnly: () -> Unit,
    onStartAll: () -> Unit
) {
    Surface(color = MiuixTheme.colorScheme.background) {
        Column {
            HorizontalDivider(
                thickness = 0.5.dp,
                color = MiuixTheme.colorScheme.dividerLine
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = onOverlayOnly,
                    modifier = Modifier.weight(0.36f),
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColors()
                ) {
                    Text(
                        text = stringResource(R.string.btn_overlay_only),
                        color = MiuixTheme.colorScheme.onSecondaryVariant,
                        fontSize = 13.sp,
                        maxLines = 1
                    )
                }
                Button(
                    onClick = onStartAll,
                    modifier = Modifier.weight(0.64f),
                    enabled = !busy,
                    colors = ButtonDefaults.buttonColorsPrimary()
                ) {
                    Text(
                        text = stringResource(R.string.btn_start_all),
                        color = MiuixTheme.colorScheme.onPrimary,
                        fontSize = 13.sp,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun PatchProgressBar(progress: Float?) {
    val trackColor = MiuixTheme.colorScheme.secondaryContainer
    val indicatorColor = MiuixTheme.colorScheme.primary
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(trackColor)
    ) {
        if (progress == null) {
            val transition = rememberInfiniteTransition(label = "patch-progress")
            val fraction by transition.animateFloat(
                initialValue = 0.12f,
                targetValue = 0.72f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 900, easing = LinearEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "fraction"
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .fillMaxHeight()
                    .background(indicatorColor)
            )
        } else {
            val animated by animateFloatAsState(
                targetValue = progress.coerceIn(0f, 1f),
                animationSpec = tween(durationMillis = 220),
                label = "progress"
            )
            if (animated > 0.001f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(animated)
                        .fillMaxHeight()
                        .background(indicatorColor)
                )
            }
        }
    }
}
