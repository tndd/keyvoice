package com.keyvoice.ime.ime.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * アイコン（白基調＋ロイヤルブルー＋ラベンダーブルー）に統一された IME カラーパレット。
 * 端末のライト／ダークテーマに応じて背景とサーフェスを自動転換し、差し色は一貫して保つ。
 */
@Immutable
data class KeyVoiceImePalette(
    val isDark: Boolean,
    val background: Color,
    val surfaceBar: Color,
    val keyBackground: Color,
    val keyBorder: Color,
    val keyShadow: Color,
    val keyPressed: Color,
    val actionKey: Color,
    val actionKeyPressed: Color,
    val primaryAccent: Color,
    val primaryContainer: Color,
    val onPrimaryAccent: Color,
    val secondaryAccent: Color,
    val popupSurface: Color,
    val popupBorder: Color,
    val voiceActive: Color,
    val voiceReady: Color,
    val badgeAiBg: Color,
    val badgeFuzzyBg: Color,
    val livePillBg: Color,
    val livePillTag: Color,
    val livePillText: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val divider: Color,
    val errorText: Color,
)

val LightKeyVoiceImePalette = KeyVoiceImePalette(
    isDark = false,
    background = Color(0xFFEDF1F8),
    surfaceBar = Color(0xFFF8FAFF),
    keyBackground = Color(0xFFFFFFFF),
    keyBorder = Color(0xFFD6DFEE),
    keyShadow = Color(0xFFBAC6DC),
    keyPressed = Color(0xFFE1EAFF),
    actionKey = Color(0xFFDDE5F4),
    actionKeyPressed = Color(0xFFC9D7F0),
    primaryAccent = Color(0xFF2E66E6),
    primaryContainer = Color(0xFFE5EEFF),
    onPrimaryAccent = Color(0xFFFFFFFF),
    secondaryAccent = Color(0xFF7B78F2),
    popupSurface = Color(0xFFFFFFFF),
    popupBorder = Color(0xFFC7D5EE),
    voiceActive = Color(0xFFE53935),
    voiceReady = Color(0xFF16A34A),
    badgeAiBg = Color(0xFF2E66E6),
    badgeFuzzyBg = Color(0xFF7B78F2),
    livePillBg = Color(0xFFE5EEFF),
    livePillTag = Color(0xFF2E66E6),
    livePillText = Color(0xFF0F172A),
    textPrimary = Color(0xFF0F172A),
    textSecondary = Color(0xFF5A6982),
    divider = Color(0xFFDCE4F2),
    errorText = Color(0xFFDC2626),
)

val DarkKeyVoiceImePalette = KeyVoiceImePalette(
    isDark = true,
    background = Color(0xFF181A1F),
    surfaceBar = Color(0xFF1E2127),
    keyBackground = Color(0xFF2C3038),
    keyBorder = Color(0xFF383D47),
    keyShadow = Color(0xFF101216),
    keyPressed = Color(0xFF384255),
    actionKey = Color(0xFF23272F),
    actionKeyPressed = Color(0xFF303642),
    primaryAccent = Color(0xFF527EF9),
    primaryContainer = Color(0xFF223254),
    onPrimaryAccent = Color(0xFFFFFFFF),
    secondaryAccent = Color(0xFFA8A5F8),
    popupSurface = Color(0xFF303540),
    popupBorder = Color(0xFF454D5E),
    voiceActive = Color(0xFFEF4444),
    voiceReady = Color(0xFF22C55E),
    badgeAiBg = Color(0xFF527EF9),
    badgeFuzzyBg = Color(0xFF8C89F5),
    livePillBg = Color(0xFF223254),
    livePillTag = Color(0xFFA8A5F8),
    livePillText = Color(0xFFF1F3F7),
    textPrimary = Color(0xFFF1F3F7),
    textSecondary = Color(0xFFA0A7B4),
    divider = Color(0xFF2B2F38),
    errorText = Color(0xFFFCA5A5),
)

val LocalKeyVoiceColors = staticCompositionLocalOf { LightKeyVoiceImePalette }

val KeyVoiceColors: KeyVoiceImePalette
    @Composable
    @ReadOnlyComposable
    get() = LocalKeyVoiceColors.current

@Composable
fun KeyVoiceImeTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val palette = if (darkTheme) DarkKeyVoiceImePalette else LightKeyVoiceImePalette
    CompositionLocalProvider(LocalKeyVoiceColors provides palette, content = content)
}
