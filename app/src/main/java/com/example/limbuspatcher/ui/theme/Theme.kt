package com.example.limbuspatcher.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

/** 品牌主色（与悬浮球、图标保持一致的靛蓝） */
private val AccentLight = Color(0xFF4F6BED)
private val AccentDark = Color(0xFF7C93FF)

/**
 * LimbusPatcher 主题：基于 Miuix（HyperOS / KernelSU 设计语言），
 * 跟随系统深浅色自动切换色板。
 */
@Composable
fun LimbusPatcherTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val colors = if (darkTheme) {
        darkColorScheme(
            primary = AccentDark,
            primaryVariant = AccentDark,
            primaryContainer = AccentDark,
            tertiaryContainer = Color(0xFF1B2540),
            onTertiaryContainer = AccentDark
        )
    } else {
        lightColorScheme(
            primary = AccentLight,
            primaryVariant = AccentLight,
            primaryContainer = AccentLight,
            tertiaryContainer = Color(0xFFEAF0FF),
            onTertiaryContainer = AccentLight
        )
    }
    MiuixTheme(colors = colors, content = content)
}
