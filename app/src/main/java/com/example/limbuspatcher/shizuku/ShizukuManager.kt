package com.example.limbuspatcher.shizuku

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import com.example.limbuspatcher.BuildConfig
import com.example.limbuspatcher.IFileCopyService
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku
import rikka.shizuku.Shizuku.UserServiceArgs

/**
 * Shizuku 权限状态机与 UserService 生命周期管理器（进程内单例）。
 *
 * 状态流转：
 * NOT_INSTALLED -> SERVICE_STOPPED -> PERMISSION_DENIED -> CONNECTING -> READY
 */
object ShizukuManager {

    enum class State {
        NOT_INSTALLED,
        SERVICE_STOPPED,
        PERMISSION_DENIED,
        CONNECTING,
        READY
    }

    private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    private const val PERMISSION_REQUEST_CODE = 0x4C42
    private const val SHIZUKU_DOWNLOAD_PAGE = "https://shizuku.rikka.app/download/"

    private val _state = MutableStateFlow(State.SERVICE_STOPPED)
    val state: StateFlow<State> = _state.asStateFlow()

    private val _service = MutableStateFlow<IFileCopyService?>(null)
    val service: StateFlow<IFileCopyService?> = _service.asStateFlow()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var bindingStarted = false

    private var userServiceArgs: UserServiceArgs? = null
    private var listenersRegistered = false

    private val binderReceivedListener = Shizuku.OnBinderReceivedListener {
        refresh()
    }

    private val binderDeadListener = Shizuku.OnBinderDeadListener {
        bindingStarted = false
        _service.value = null
        _state.value = State.SERVICE_STOPPED
    }

    private val permissionResultListener =
        Shizuku.OnRequestPermissionResultListener { requestCode: Int, _: Int ->
            if (requestCode == PERMISSION_REQUEST_CODE) {
                refresh()
            }
        }

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            val remote = if (binder != null) IFileCopyService.Stub.asInterface(binder) else null
            if (remote == null) {
                bindingStarted = false
                _service.value = null
                _state.value = State.CONNECTING
            } else {
                _service.value = remote
                _state.value = State.READY
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            bindingStarted = false
            _service.value = null
            _state.value = State.CONNECTING
            refresh()
        }
    }

    fun init(context: Context) {
        appContext = context.applicationContext
        if (!listenersRegistered) {
            Shizuku.addBinderReceivedListenerSticky(binderReceivedListener)
            Shizuku.addBinderDeadListener(binderDeadListener)
            Shizuku.addRequestPermissionResultListener(permissionResultListener)
            listenersRegistered = true
        }
        refresh()
    }

    /**
     * 重新计算状态并（必要时）绑定 UserService。
     */
    fun refresh() {
        val ctx = appContext ?: return
        if (!isShizukuInstalled(ctx)) {
            bindingStarted = false
            _service.value = null
            _state.value = State.NOT_INSTALLED
            return
        }
        if (!Shizuku.pingBinder()) {
            bindingStarted = false
            _service.value = null
            _state.value = State.SERVICE_STOPPED
            return
        }
        val granted = try {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (t: Throwable) {
            false
        }
        if (!granted) {
            bindingStarted = false
            _service.value = null
            _state.value = State.PERMISSION_DENIED
            return
        }
        if (_service.value != null) {
            _state.value = State.READY
            return
        }
        bindUserService()
    }

    fun requestPermission() {
        if (!Shizuku.pingBinder()) {
            refresh()
            return
        }
        try {
            Shizuku.requestPermission(PERMISSION_REQUEST_CODE)
        } catch (t: Throwable) {
            refresh()
        }
    }

    fun openShizukuApp(): Boolean {
        val ctx = appContext ?: return false
        val intent = ctx.packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)
            ?: return openShizukuDownloadPage()
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            ctx.startActivity(intent)
            true
        } catch (t: Throwable) {
            false
        }
    }

    fun openShizukuDownloadPage(): Boolean {
        val ctx = appContext ?: return false
        return try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(SHIZUKU_DOWNLOAD_PAGE))
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(intent)
            true
        } catch (t: Throwable) {
            false
        }
    }

    /**
     * 强制重建 Binder 绑定（用于 Binder 意外断开后的自动重连）。
     */
    fun reconnect() {
        val args = userServiceArgs
        if (bindingStarted && args != null) {
            try {
                Shizuku.unbindUserService(args, connection, false)
            } catch (t: Throwable) {
                // 忽略解绑异常，后续重新绑定会覆盖旧连接
            }
        }
        bindingStarted = false
        _service.value = null
        refresh()
    }

    /**
     * 等待 IFileCopyService 就绪；Binder 断开时自动重连一次。
     */
    suspend fun awaitService(timeoutMs: Long = 3000L): IFileCopyService? {
        _service.value?.let { return it }
        refresh()
        _service.value?.let { return it }
        if (!bindingStarted) {
            reconnect()
            delay(150L)
        }
        _service.value?.let { return it }
        return withTimeoutOrNull(timeoutMs) {
            _state.filter { it == State.READY }.first()
            _service.value
        } ?: _service.value
    }

    private fun bindUserService() {
        val ctx = appContext ?: return
        if (bindingStarted) {
            _state.value = State.CONNECTING
            return
        }
        val args = userServiceArgs ?: buildUserServiceArgs(ctx).also { userServiceArgs = it }
        _state.value = State.CONNECTING
        bindingStarted = true
        try {
            Shizuku.bindUserService(args, connection)
        } catch (e: SecurityException) {
            bindingStarted = false
            _service.value = null
            _state.value = State.PERMISSION_DENIED
        } catch (t: Throwable) {
            bindingStarted = false
            _service.value = null
            _state.value = State.SERVICE_STOPPED
        }
    }

    private fun buildUserServiceArgs(ctx: Context): UserServiceArgs =
        UserServiceArgs(ComponentName(ctx.packageName, FileCopyService::class.java.name))
            .daemon(false)
            .processNameSuffix("file_patcher")
            .debuggable(BuildConfig.DEBUG)
            .version(BuildConfig.VERSION_CODE)

    private fun isShizukuInstalled(context: Context): Boolean = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(
                SHIZUKU_PACKAGE,
                PackageManager.PackageInfoFlags.of(0L)
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
        }
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }
}
