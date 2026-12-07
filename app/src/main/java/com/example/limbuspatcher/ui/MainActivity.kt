package com.example.limbuspatcher.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import com.example.limbuspatcher.shizuku.ShizukuManager
import com.example.limbuspatcher.ui.theme.LimbusPatcherTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Shizuku 初始化会做 binder 探测与用户服务绑定，放到后台线程避免拖慢首帧
        lifecycleScope.launch(Dispatchers.Default) {
            ShizukuManager.init(applicationContext)
        }

        setContent {
            LimbusPatcherTheme {
                MainScreen()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        lifecycleScope.launch(Dispatchers.Default) {
            ShizukuManager.refresh()
        }
    }
}
