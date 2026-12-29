package com.keyvoice.ime.data

import com.keyvoice.ai.asr.MemoryPolicy

enum class KeyboardLayoutMode(val label: String) {
    FLICK_12KEY("かな12"),
    QWERTY_JP("ローマ字"),
    QWERTY_EN("ABC"),
    SYMBOLS("記号"),
}

enum class WideLayoutMode(val label: String, val description: String) {
    FLICK_WITH_VOICE_DOCK(
        label = "12キー ＋ 音声ドック（推奨）",
        description = "左にフリックキーボード、右にローカル音声コントロールを同時表示",
    ),
    SPLIT_QWERTY(
        label = "分割 QWERTY",
        description = "Z Fold メイン画面で両手親指が届くエルゴノミクス分割配列",
    ),
    FULL_QWERTY(
        label = "フル幅 QWERTY",
        description = "画面いっぱいに広がる標準キーボード",
    ),
}

data class KeyVoiceSettings(
    val enableLiveConversion: Boolean = true,
    val enableFuzzyTyping: Boolean = true,
    val enableZenzLlm: Boolean = true,
    val enableVoiceLlmPolish: Boolean = true,
    val memoryPolicy: MemoryPolicy = MemoryPolicy.KEEP_WARM_FOLD,
    val defaultLayout: KeyboardLayoutMode = KeyboardLayoutMode.FLICK_12KEY,
    val wideLayout: WideLayoutMode = WideLayoutMode.FLICK_WITH_VOICE_DOCK,
    val startInVoiceMode: Boolean = false,
    val hapticFeedback: Boolean = true,
)
