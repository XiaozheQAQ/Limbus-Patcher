package com.example.limbuspatcher.service

import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.graphics.Point
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.os.RemoteException
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.view.isVisible
import com.example.limbuspatcher.IAutoPatchCallback
import com.example.limbuspatcher.R
import com.example.limbuspatcher.data.PatchPaths
import com.example.limbuspatcher.data.PatchStore
import com.example.limbuspatcher.databinding.LayoutFloatingBallBinding
import com.example.limbuspatcher.shizuku.ShizukuManager
import com.example.limbuspatcher.ui.MainActivity
import java.io.File
import kotlin.math.hypot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import com.example.limbuspatcher.IFileCopyService
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 可拖拽悬浮球 + 一键覆盖前台服务。
 *
 * 支持两种模式：
 * - 自动监听模式（EXTRA_AUTO_WATCH=true）：交给 Shizuku shell 服务监听游戏资源校验，
 *   在静默窗口自动完成注入；
 * - 手动兜底：任意时刻点击悬浮球都会取消自动监听并立即强制覆盖。
 */
class OverlayService : Service() {

    private enum class BallState { NORMAL, LOADING, SUCCESS, ERROR }

    private sealed interface PatchOutcome {
        data class Success(val fileCount: Int) : PatchOutcome
        data class Failure(val message: String) : PatchOutcome
    }

    companion object {
        private const val CHANNEL_ID = "limbus_patcher_overlay"
        private const val NOTIFICATION_ID = 1001
        private const val ACTION_STOP = "com.example.limbuspatcher.action.STOP_OVERLAY"
        private const val LONG_PRESS_MS = 600L
        private const val SNAP_DURATION_MS = 220L
        private const val FEEDBACK_DURATION_MS = 2500L
        private const val EDGE_MARGIN_DP = 8f
        private const val BALL_SIZE_DP = 68f
        private const val AUTO_WATCH_TIMEOUT_MS = 60_000L
        private const val HIDE_DELAY_MS = 2500L
        private const val BREATH_DURATION_MS = 900L

        const val EXTRA_AUTO_WATCH = "extra_auto_watch"

        @Volatile
        var isRunning: Boolean = false
            private set

        fun start(context: Context, autoWatch: Boolean = true) {
            val intent = Intent(context, OverlayService::class.java)
                .putExtra(EXTRA_AUTO_WATCH, autoWatch)
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, OverlayService::class.java))
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())

    private lateinit var store: PatchStore
    private lateinit var windowManager: WindowManager
    private lateinit var binding: LayoutFloatingBallBinding
    private lateinit var params: WindowManager.LayoutParams

    private var downRawX = 0f
    private var downRawY = 0f
    private var startX = 0
    private var startY = 0
    private var dragging = false
    private var busy = false
    private var viewAttached = false

    private var autoWatchRequested = false
    private var watchActive = false
    private var autoSucceeded = false
    private var breathing: ValueAnimator? = null

    private val touchSlop: Int by lazy { ViewConfiguration.get(this).scaledTouchSlop }
    private val ballSizePx: Int by lazy { (BALL_SIZE_DP * resources.displayMetrics.density).toInt() }
    private val edgeMarginPx: Int by lazy { (EDGE_MARGIN_DP * resources.displayMetrics.density).toInt() }

    /** 自动监听回调（来自 shell 进程，切换到主线程处理） */
    private var watchJob: Job? = null
    private var watchGeneration = 0
    private var watchService: IFileCopyService? = null
    private val watchdog = Runnable {
        cancelAutoWatchInternal()
        handleAutoFailed("监听超时，请等游戏资源检查结束后点击悬浮球")
    }

    private fun autoPatchCallback(generation: Int) = object : IAutoPatchCallback.Stub() {
        override fun onWatchStateChanged(stateMessage: String?) {
            handler.post { if (generation == watchGeneration) handleWatchState(stateMessage.orEmpty()) }
        }

        override fun onAutoPatchSuccess(copiedCount: Int) {
            handler.post { if (generation == watchGeneration) handleAutoSuccess(copiedCount) }
        }

        override fun onAutoPatchFailed(errorMessage: String?) {
            handler.post { if (generation == watchGeneration) handleAutoFailed(errorMessage.orEmpty()) }
        }
    }

    private val longPressRunnable = Runnable {
        if (!busy) {
            if (::binding.isInitialized) {
                binding.ballCircle.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            }
            toast(getString(R.string.toast_overlay_stopped))
            stopSelf()
        }
    }

    private val ballTouchListener = View.OnTouchListener { view, event ->
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                startX = params.x
                startY = params.y
                dragging = false
                view.isPressed = true
                animateBallPress(true)
                handler.postDelayed(longPressRunnable, LONG_PRESS_MS)
                true
            }

            MotionEvent.ACTION_MOVE -> {
                val deltaX = event.rawX - downRawX
                val deltaY = event.rawY - downRawY
                if (!dragging && hypot(deltaX, deltaY) > touchSlop) {
                    dragging = true
                    handler.removeCallbacks(longPressRunnable)
                }
                if (dragging) {
                    val screen = screenSize()
                    val maxX = (screen.x - ballSizePx).coerceAtLeast(0)
                    val maxY = (screen.y - ballSizePx).coerceAtLeast(0)
                    params.x = (startX + deltaX.toInt()).coerceIn(0, maxX)
                    params.y = (startY + deltaY.toInt()).coerceIn(0, maxY)
                    updateBallLayout()
                }
                true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(longPressRunnable)
                view.isPressed = false
                animateBallPress(false)
                if (dragging) {
                    snapToEdge()
                    dragging = false
                } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                    onBallClicked()
                }
                true
            }

            else -> false
        }
    }

    override fun onCreate() {
        super.onCreate()
        store = PatchStore(this)
        createNotificationChannel()
        if (!startAsForeground()) {
            stopSelf()
            return
        }
        if (!showFloatingBall()) {
            stopSelf()
            return
        }
        isRunning = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return Service.START_NOT_STICKY
        }
        autoWatchRequested = intent?.getBooleanExtra(EXTRA_AUTO_WATCH, false) ?: false
        if (autoWatchRequested) {
            startAutoWatch()
        }
        return Service.START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        isRunning = false
        handler.removeCallbacksAndMessages(null)
        stopBreathing()
        clearWatchUi()
        cancelAutoWatchInternal()
        scope.cancel()
        if (viewAttached && ::windowManager.isInitialized && ::binding.isInitialized) {
            try {
                windowManager.removeView(binding.root)
            } catch (t: Throwable) {
                // 视图可能已被系统移除
            }
            viewAttached = false
        }
        try {
            stopForeground(Service.STOP_FOREGROUND_REMOVE)
        } catch (t: Throwable) {
            // 已处于非前台状态
        }
        super.onDestroy()
    }

    // ------------------------------------------------------------ 自动监听

    private fun startAutoWatch() {
        if (watchActive || autoSucceeded || busy) return
        if (!PatchPaths.hasReadyPatch(this)) {
            toast(getString(R.string.toast_patch_not_ready))
            return
        }
        watchActive = true
        startBreathing()
        updateNotification(getString(R.string.overlay_notification_watch))
        handler.postDelayed(watchdog, AUTO_WATCH_TIMEOUT_MS + 5_000L)
        watchJob = scope.launch {
            repeat(2) {
                val service = ShizukuManager.awaitService(3000L)
                if (service == null) {
                    handleAutoFailed(getString(R.string.toast_auto_unavailable))
                    return@launch
                }
                watchService = service
                val callback = autoPatchCallback(++watchGeneration)
                try {
                    withContext(Dispatchers.IO) {
                        service.startAutoPatchWatch(
                            PatchPaths.readyDir(this@OverlayService).absolutePath,
                            PatchPaths.GAME_FILES_DIR,
                            AUTO_WATCH_TIMEOUT_MS,
                            callback
                        )
                    }
                    ShizukuManager.service.first { it != service }
                } catch (e: RemoteException) {
                    if (service.asBinder().isBinderAlive) {
                        handleAutoFailed(getString(R.string.toast_auto_unavailable))
                        return@launch
                    }
                }
                watchGeneration++
            }
            handleAutoFailed(getString(R.string.toast_auto_unavailable))
        }
    }

    private fun clearWatchUi() {
        watchActive = false
        watchGeneration++
        watchJob?.cancel()
        watchJob = null
        handler.removeCallbacks(watchdog)
        stopBreathing()
    }

    private fun cancelAutoWatchInternal() {
        val service = watchService ?: return
        watchService = null
        CoroutineScope(Dispatchers.IO).launch {
            try {
                service.stopAutoPatchWatch()
            } catch (_: RemoteException) {
                // Binder 已断开。
            }
        }
    }
    private fun handleWatchState(message: String) {
        Log.i("LimbusAutoWatch", "state: " + message)
        if (!watchActive) return
        updateNotification(message.ifBlank { getString(R.string.overlay_notification_watch) })
    }

    private fun handleAutoSuccess(copiedCount: Int) {
        Log.i("LimbusAutoWatch", "overlay success: " + copiedCount)
        if (!watchActive) return
        clearWatchUi()
        watchService = null
        autoSucceeded = true
        updateNotification(getString(R.string.overlay_notification_done))
        setBallState(BallState.SUCCESS)
        vibrateShort()
        toast(getString(R.string.toast_auto_injected, copiedCount))
        handler.postDelayed({
            if (store.autoHideOverlayAfterSuccess) {
                stopSelf()
            } else {
                // 保留悬浮球时恢复可手动兜底
                autoSucceeded = false
                setBallState(BallState.NORMAL)
            }
        }, HIDE_DELAY_MS)
    }

    private fun handleAutoFailed(message: String) {
        Log.w("LimbusAutoWatch", "overlay failed: " + message)
        if (!watchActive) return
        clearWatchUi()
        watchService = null
        updateNotification(getString(R.string.overlay_notification_text))
        setBallState(BallState.ERROR)
        toast(getString(R.string.toast_auto_failed, message))
        handler.postDelayed({
            if (!busy && !watchActive && !autoSucceeded && ::binding.isInitialized) {
                setBallState(BallState.NORMAL)
            }
        }, HIDE_DELAY_MS)
    }

    private fun startBreathing() {
        stopBreathing()
        if (!::binding.isInitialized) return
        breathing = ValueAnimator.ofFloat(1f, 0.45f).apply {
            duration = BREATH_DURATION_MS
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { animation ->
                val value = animation.animatedValue
                if (value is Float && ::binding.isInitialized) {
                    binding.ballCircle.alpha = value
                }
            }
            start()
        }
    }

    private fun stopBreathing() {
        breathing?.cancel()
        breathing = null
        if (::binding.isInitialized) {
            binding.ballCircle.alpha = 1f
        }
    }

    private fun vibrateShort() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val manager = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                manager.defaultVibrator.vibrate(
                    VibrationEffect.createOneShot(60L, VibrationEffect.DEFAULT_AMPLITUDE)
                )
            } else {
                @Suppress("DEPRECATION")
                val vibrator = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                vibrator.vibrate(
                    VibrationEffect.createOneShot(60L, VibrationEffect.DEFAULT_AMPLITUDE)
                )
            }
        } catch (t: Throwable) {
            // 无马达或权限不足时忽略
        }
    }

    // ------------------------------------------------------------ 前台通知

    private fun createNotificationChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        )
        channel.description = getString(R.string.notification_channel_description)
        channel.setShowBadge(false)
        manager.createNotificationChannel(channel)
    }

    private fun startAsForeground(): Boolean {
        return try {
            val notification = buildNotification(getString(R.string.overlay_notification_text))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (t: Throwable) {
            toast(getString(R.string.toast_overlay_start_failed, t.message ?: ""))
            false
        }
    }

    private fun buildNotification(text: String): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, OverlayService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_ball)
            .setContentTitle(getString(R.string.overlay_notification_title))
            .setContentText(text)
            .setOngoing(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(contentIntent)
            .addAction(0, getString(R.string.overlay_notification_stop), stopIntent)
            .build()
    }

    private fun updateNotification(text: String) {
        try {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(NOTIFICATION_ID, buildNotification(text))
        } catch (t: Throwable) {
            // 通知更新失败不影响主流程
        }
    }

    // ------------------------------------------------------------ 悬浮球

    private fun showFloatingBall(): Boolean {
        if (!Settings.canDrawOverlays(this)) {
            toast(getString(R.string.toast_need_overlay))
            return false
        }
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        binding = LayoutFloatingBallBinding.inflate(LayoutInflater.from(this))

        val screen = screenSize()
        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (screen.x - ballSizePx - edgeMarginPx).coerceAtLeast(edgeMarginPx)
            y = (screen.y * 0.55f).toInt()
                .coerceIn(edgeMarginPx, (screen.y - ballSizePx).coerceAtLeast(edgeMarginPx))
        }

        binding.ballRoot.setOnTouchListener(ballTouchListener)
        setBallState(BallState.NORMAL)

        return try {
            windowManager.addView(binding.root, params)
            viewAttached = true
            true
        } catch (t: Throwable) {
            toast(getString(R.string.toast_overlay_start_failed, t.message ?: ""))
            false
        }
    }

    private fun updateBallLayout() {
        if (!viewAttached) return
        try {
            windowManager.updateViewLayout(binding.root, params)
        } catch (t: Throwable) {
            // 视图已被移除时忽略
        }
    }

    private fun snapToEdge() {
        val screenWidth = screenSize().x
        val targetX = if (params.x + ballSizePx / 2 < screenWidth / 2) {
            edgeMarginPx
        } else {
            (screenWidth - ballSizePx - edgeMarginPx).coerceAtLeast(edgeMarginPx)
        }
        val animator = ValueAnimator.ofInt(params.x, targetX)
        animator.duration = SNAP_DURATION_MS
        animator.interpolator = DecelerateInterpolator()
        animator.addUpdateListener { animation ->
            val value = animation.animatedValue
            if (value is Int) {
                params.x = value
                updateBallLayout()
            }
        }
        animator.start()
    }

    private fun screenSize(): Point {
        val manager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = manager.currentWindowMetrics.bounds
            Point(bounds.width(), bounds.height())
        } else {
            val point = Point()
            @Suppress("DEPRECATION")
            manager.defaultDisplay.getRealSize(point)
            point
        }
    }

    private fun animateBallPress(pressed: Boolean) {
        if (!::binding.isInitialized) return
        val target = if (pressed) 0.9f else 1f
        val duration = if (pressed) 90L else 220L
        val interpolator = if (pressed) DecelerateInterpolator() else OvershootInterpolator(2.2f)
        binding.ballCircle.animate()
            .scaleX(target)
            .scaleY(target)
            .setDuration(duration)
            .setInterpolator(interpolator)
            .start()
    }

    private fun setBallState(state: BallState) {
        if (!::binding.isInitialized) return
        when (state) {
            BallState.NORMAL -> {
                binding.ballProgress.isVisible = false
                binding.ballText.isVisible = true
                binding.ballText.text = getString(R.string.ball_text)
                binding.ballCircle.setBackgroundResource(R.drawable.bg_ball_circle_idle)
            }

            BallState.LOADING -> {
                binding.ballProgress.isVisible = true
                binding.ballText.isVisible = false
                binding.ballCircle.setBackgroundResource(R.drawable.bg_ball_circle_idle)
            }

            BallState.SUCCESS -> {
                binding.ballProgress.isVisible = false
                binding.ballText.isVisible = true
                binding.ballText.text = getString(R.string.ball_text_success)
                binding.ballCircle.setBackgroundResource(R.drawable.bg_ball_circle_success)
            }

            BallState.ERROR -> {
                binding.ballProgress.isVisible = false
                binding.ballText.isVisible = true
                binding.ballText.text = getString(R.string.ball_text_error)
                binding.ballCircle.setBackgroundResource(R.drawable.bg_ball_circle_error)
            }
        }
    }

    // ------------------------------------------------------------ 一键覆盖（手动兜底）

    private fun onBallClicked() {
        if (busy) return
        if (autoSucceeded) return
        if (!PatchPaths.hasReadyPatch(this)) {
            toast(getString(R.string.toast_patch_not_ready))
            return
        }
        val readyDir = PatchPaths.readyDir(this)
        val pendingWatch = watchJob
        clearWatchUi()
        watchService = null
        updateNotification(getString(R.string.overlay_notification_text))
        busy = true
        setBallState(BallState.LOADING)

        scope.launch {
            pendingWatch?.join()
            val outcome = withContext(Dispatchers.IO) { performOverwrite(readyDir) }
            when (outcome) {
                is PatchOutcome.Success -> {
                    setBallState(BallState.SUCCESS)
                    updateNotification(getString(R.string.overlay_notification_done))
                    toast(getString(R.string.toast_overwrite_success, outcome.fileCount))
                }

                is PatchOutcome.Failure -> {
                    setBallState(BallState.ERROR)
                    toast(getString(R.string.toast_overwrite_failed, outcome.message))
                }
            }
            delay(FEEDBACK_DURATION_MS)
            setBallState(BallState.NORMAL)
            busy = false
        }
    }

    private suspend fun performOverwrite(readyDir: File): PatchOutcome {
        val service = ShizukuManager.awaitService(3000L)
            ?: return PatchOutcome.Failure(getString(R.string.toast_shizuku_not_ready))
        if (!readyDir.isDirectory) {
            return PatchOutcome.Failure(getString(R.string.toast_patch_not_ready))
        }
        return try {
            if (!service.checkDirectoryExists(PatchPaths.GAME_FILES_DIR)) {
                return PatchOutcome.Failure(getString(R.string.toast_game_dir_missing))
            }
            val raw: String? = service.overwriteDirectory(readyDir.absolutePath, PatchPaths.GAME_FILES_DIR)
            when {
                raw == null -> PatchOutcome.Failure(getString(R.string.toast_overwrite_unknown))
                raw.startsWith("OK:") -> {
                    val count = raw.removePrefix("OK:").trim().toIntOrNull() ?: 0
                    PatchOutcome.Success(count)
                }

                raw.startsWith("ERR:") -> {
                    val detail = raw.removePrefix("ERR:").trim()
                    PatchOutcome.Failure(detail.ifBlank { raw })
                }

                else -> PatchOutcome.Failure(raw)
            }
        } catch (e: RemoteException) {
            PatchOutcome.Failure(getString(R.string.toast_binder_died, e.message ?: ""))
        } catch (t: Throwable) {
            PatchOutcome.Failure(t.message ?: t.javaClass.simpleName)
        }
    }

    private fun toast(message: String) {
        try {
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        } catch (t: Throwable) {
            // 服务上下文异常时静默失败，避免崩溃
        }
    }
}
