package com.example.limbuspatcher.ui

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import com.example.limbuspatcher.R
import com.example.limbuspatcher.data.GameInspector
import com.example.limbuspatcher.data.PatchPaths
import com.example.limbuspatcher.data.PatchStore
import com.example.limbuspatcher.service.OverlayService
import com.example.limbuspatcher.shizuku.ShizukuManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 无界面中转 Activity：从桌面快捷方式启动时，
 * 校验环境 -> 开启自动监听悬浮窗 -> 拉起游戏 -> 立即 finish，全程无主界面闪烁。
 */
class LaunchGameActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            finish()
            return
        }
        val store = PatchStore(this)
        Log.i("LimbusAutoWatch", "LaunchGameActivity start")
        if (!PatchPaths.hasReadyPatch(this)) {
            fail(R.string.launch_need_patch)
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            fail(R.string.launch_need_overlay)
            return
        }
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                ShizukuManager.init(applicationContext)
            }
            val ready = withTimeoutOrNull(2500L) {
                ShizukuManager.state.filter { it == ShizukuManager.State.READY }.first()
            } != null
            Log.i("LimbusAutoWatch", "shizuku ready=" + ready)
            if (!ready) {
                fail(R.string.launch_need_shizuku)
                return@launch
            }
            try {
                OverlayService.start(this@LaunchGameActivity, autoWatch = store.autoWatchEnabled)
            } catch (t: Throwable) {
                fail(R.string.launch_need_overlay)
                return@launch
            }
            launchGame()
        }
    }

    private fun launchGame() {
        val intent = packageManager.getLaunchIntentForPackage(GameInspector.GAME_PACKAGE)
        if (intent == null) {
            fail(R.string.launch_game_missing)
            return
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        try {
            startActivity(intent)
            finish()
        } catch (t: Throwable) {
            fail(R.string.launch_game_missing)
        }
    }

    private fun fail(messageRes: Int) {
        Toast.makeText(this, messageRes, Toast.LENGTH_LONG).show()
        try {
            startActivity(
                Intent(this, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            )
        } catch (t: Throwable) {
            // 忽略
        }
        finish()
    }
}
