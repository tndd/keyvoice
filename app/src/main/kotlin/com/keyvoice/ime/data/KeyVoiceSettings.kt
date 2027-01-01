package com.keyvoice.ime.data

import com.keyvoice.ai.asr.MemoryPolicy
import com.keyvoice.ai.asr.PausePunctuationMode
import com.keyvoice.ai.asr.RecognitionPlan
import com.keyvoice.ai.llm.SpeechPolishStyle
import com.keyvoice.ai.model.ModelId

enum class PolishMode(val label: String, val model: ModelId? = null) {
    RAW("整形なし"),
    RULES("ルールのみ"),
    LFM("LFM 2.5 JP", ModelId.LFM_JP),
    QWEN("Qwen 2.5", ModelId.QWEN25_05B_INSTRUCT),
}

enum class KeyboardLayoutMode(val label: String) {
    FLICK_12KEY("かな"),
    QWERTY_JP("ローマ字"),
    QWERTY_EN("ABC"),
    NUMPAD("123"),
    SYMBOLS("記号"),
    ;

    val isKana get() = this == FLICK_12KEY || this == QWERTY_JP
}

enum class KeyboardHeightLevel(val percent: Int, val label: String) {
    COMPACT(80, "コンパクト"),
    SHORT(90, "やや低め"),
    STANDARD(100, "標準"),
    TALL(110, "やや高め"),
    EXTRA_TALL(125, "大きめ");

    val scale: Float get() = percent / 100f

    companion object {
        const val MIN_PERCENT = 62
        const val MAX_PERCENT = 135
        const val DEFAULT_PERCENT = 100
        fun clampPercent(percent: Int): Int = percent.coerceIn(MIN_PERCENT, MAX_PERCENT)
    }
}

/** ツールバーに並べる機能。 */
enum class ToolbarItem(val label: String) {
    MENU("メニュー"),
    UNDO("元に戻す"),
    REDO("やり直す"),
    CLIPBOARD("クリップボード"),
    EMOJI("絵文字"),
    SETTINGS("設定"),
    VOICE("音声入力"),
    ;

    companion object {
        /** 保存値を読み取る。空文字はすべて非表示、未保存は既定の並び。 */
        fun parse(value: String?): List<ToolbarItem> = value?.split(',')
            ?.mapNotNull { name -> entries.find { it.name == name } }?.distinct() ?: entries

        /** メニューが左端に固定で、別の設定で出し入れしていた頃の保存値を読み取る。 */
        fun parseLegacy(value: String?, showMenu: Boolean): List<ToolbarItem> =
            (if (showMenu) listOf(MENU) else emptyList()) + (parse(value) - MENU)
    }
}

enum class WideLayoutMode(val label: String, val description: String) {
    FLICK_WITH_VOICE_DOCK(
        label = "12キー ＋ 音声ドック（推奨）",
        description = "左にフリックキーボード、右にローカル音声コントロールを同時表示",
    ),
    SPLIT_QWERTY(
        label = "分割 QWERTY",
        description = "広い画面で両手親指が届くエルゴノミクス分割配列",
    ),
    FULL_QWERTY(
        label = "フル幅 QWERTY",
        description = "画面いっぱいに広がる標準キーボード",
    ),
}

data class KeyVoiceSettings(
    val enableLiveConversion: Boolean = false,
    val enableFuzzyTyping: Boolean = true,
    val enableZenzLlm: Boolean = true,
    val enableEnglishSwipe: Boolean = true,
    val enableJapaneseSwipe: Boolean = true,
    val asr: ModelId? = null,
    val preview: Boolean = false,
    val useVad: Boolean = true,
    val pausePunctuation: PausePunctuationMode = PausePunctuationMode.STANDARD,
    val polish: PolishMode = PolishMode.RAW,
    val polishStyle: SpeechPolishStyle = SpeechPolishStyle.SMART_EDIT,
    val memoryPolicy: MemoryPolicy = MemoryPolicy.KEEP_WARM_FOLD,
    val defaultLayout: KeyboardLayoutMode = KeyboardLayoutMode.FLICK_12KEY,
    val wideLayout: WideLayoutMode = WideLayoutMode.FLICK_WITH_VOICE_DOCK,
    val landscapeKeysLeft: Boolean = false,
    val toolbar: List<ToolbarItem> = ToolbarItem.entries,
    val keyboardHeight: KeyboardHeightLevel = KeyboardHeightLevel.STANDARD,
    val flickDistanceDp: Int = 20,
    val dialDiameter: Int = 114,
    val dialOpacity: Int = 100,
    val clipMinutes: Int = 60,
    val guideDelayMs: Int = 500,
    val repeatDelayMs: Int = 800,
    val dialDistance: Int = 100,
    val separateScreens: Boolean = false,
    val screen: String = "",
    val keyboardHeightPercent: Int = KeyboardHeightLevel.DEFAULT_PERCENT,
    val startInVoiceMode: Boolean = false,
    val hapticFeedback: Boolean = true,
    /** 音声認識の結果に、自信がある読点を足してから入力する。 */
    val autoComma: Boolean = true,
    val autoRewrite: Boolean = false,
    val detectSuspects: Boolean = true,
) {
    val keyboardHeightScale: Float
        get() = KeyboardHeightLevel.clampPercent(keyboardHeightPercent) / 100f

    fun recognitionPlan(installed: (ModelId) -> Boolean): RecognitionPlan? {
        val selected = asr?.takeIf { it.isAsr && installed(it) }
            ?: listOf(ModelId.MOONSHINE_BASE_JA, ModelId.PARAKEET, ModelId.NEMOTRON, ModelId.TINYASR).firstOrNull(installed)
            ?: return null
        if (selected == ModelId.TINYASR) return RecognitionPlan(selected)
        return RecognitionPlan(
            selected,
            preview = preview && selected != ModelId.NEMOTRON && installed(ModelId.NEMOTRON),
            useVad = useVad && selected != ModelId.NEMOTRON && installed(ModelId.SILERO_VAD),
            pausePunctuation = pausePunctuation,
        )
    }
}
