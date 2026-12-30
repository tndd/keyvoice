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
    val aiContainer: Color,
    val popupSurface: Color,
    val popupBorder: Color,
    val voiceActive: Color,
    val voiceReady: Color,
    val voiceSurface: Color,
    val voiceCard: Color,
    val badgeAiBg: Color,
    val badgeFuzzyBg: Color,
    val livePillBg: Color,
    val livePillTag: Color,
    val livePillText: Color,
    val textPrimary: Color,
    val textSecondary: Color,
    val hintText: Color,
    val divider: Color,
    val errorText: Color,
)

val LightKeyVoiceImePalette = KeyVoiceImePalette(
    isDark = false,
    background = Color(0xFFECEFF4),
    surfaceBar = Color(0xFFF7F9FC),
    keyBackground = Color(0xFFFFFFFF),
    keyBorder = Color(0x00000000),
    keyShadow = Color(0x00000000),
    keyPressed = Color(0xFFDFE8FC),
    actionKey = Color(0xFFD8E0EE),
    actionKeyPressed = Color(0xFFC6D2E8),
    primaryAccent = Color(0xFF2E66E6),
    primaryContainer = Color(0xFFDCE7FF),
    onPrimaryAccent = Color(0xFFFFFFFF),
    secondaryAccent = Color(0xFF6D5CE7),
    aiContainer = Color(0xFFEEEBFF),
    popupSurface = Color(0xFFFFFFFF),
    popupBorder = Color(0xFFD0DAE9),
    voiceActive = Color(0xFFE53935),
    voiceReady = Color(0xFF16A34A),
    voiceSurface = Color(0xFFF1F4FA),
    voiceCard = Color(0xFFFFFFFF),
    badgeAiBg = Color(0xFF6D5CE7),
    badgeFuzzyBg = Color(0xFF7B78F2),
    livePillBg = Color(0xFFDCE7FF),
    livePillTag = Color(0xFF2E66E6),
    livePillText = Color(0xFF111827),
    textPrimary = Color(0xFF111827),
    textSecondary = Color(0xFF5B677C),
    hintText = Color(0xFF94A3B8),
    divider = Color(0xFFDCE2EC),
    errorText = Color(0xFFDC2626),
)

val DarkKeyVoiceImePalette = KeyVoiceImePalette(
    isDark = true,
    background = Color(0xFF1F2023),
    surfaceBar = Color(0xFF25272B),
    keyBackground = Color(0xFF3A3B3F),
    keyBorder = Color(0x00000000),
    keyShadow = Color(0x00000000),
    keyPressed = Color(0xFF4B4D54),
    actionKey = Color(0xFF394256),
    actionKeyPressed = Color(0xFF46526B),
    primaryAccent = Color(0xFF4E78F5),
    primaryContainer = Color(0xFF293A62),
    onPrimaryAccent = Color(0xFFFFFFFF),
    secondaryAccent = Color(0xFF9B8AFB),
    aiContainer = Color(0xFF2D2A4A),
    popupSurface = Color(0xFF2C2E34),
    popupBorder = Color(0xFF434857),
    voiceActive = Color(0xFFEF4444),
    voiceReady = Color(0xFF22C55E),
    voiceSurface = Color(0xFF1B1D22),
    voiceCard = Color(0xFF262932),
    badgeAiBg = Color(0xFF9B8AFB),
    badgeFuzzyBg = Color(0xFF8C89F5),
    livePillBg = Color(0xFF293A62),
    livePillTag = Color(0xFF9B8AFB),
    livePillText = Color(0xFFEFEFF2),
    textPrimary = Color(0xFFEFEFF2),
    textSecondary = Color(0xFFA2A9B8),
    hintText = Color(0xFF848B99),
    divider = Color(0xFF2D2F34),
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
