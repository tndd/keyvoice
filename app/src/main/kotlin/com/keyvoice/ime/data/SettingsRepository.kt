package com.keyvoice.ime.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.keyvoice.ai.asr.MemoryPolicy
import com.keyvoice.ai.asr.PausePunctuationMode
import com.keyvoice.ai.llm.SpeechPolishStyle
import com.keyvoice.ai.model.ModelId
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.combine
import kotlin.math.roundToInt

internal fun migrateHeight(raw: Int, migrated: Boolean): Int =
    KeyboardHeightLevel.clampPercent(if (migrated || raw == 100) raw else (raw / 1.2f).roundToInt())

private val Context.keyVoiceDataStore by preferencesDataStore(name = "keyvoice_settings")

class SettingsRepository(
    context: Context,
    private val store: androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences> = context.keyVoiceDataStore,
    private val currentPanel: kotlinx.coroutines.flow.StateFlow<String> = kotlinx.coroutines.flow.MutableStateFlow(""),
) {

    private object Keys {
        val NEW_SCALE = booleanPreferencesKey("height_scale_v2")
        val SEPARATE = booleanPreferencesKey("separate_panels")
        val ENABLE_LIVE_CONVERSION = booleanPreferencesKey("enable_live_conversion_v2")
        val ENABLE_FUZZY = booleanPreferencesKey("enable_fuzzy")
        val ENABLE_ZENZ_LLM = booleanPreferencesKey("enable_zenz_llm")
        val ENABLE_ENGLISH_SWIPE = booleanPreferencesKey("enable_english_swipe")
        val ENABLE_JAPANESE_SWIPE = booleanPreferencesKey("enable_japanese_swipe")
        val ASR = stringPreferencesKey("asr")
        val POLISH = stringPreferencesKey("polish")
        val POLISH_STYLE = stringPreferencesKey("polish_style")
        val VAD = booleanPreferencesKey("voice_vad")
        val PREVIEW = booleanPreferencesKey("preview")
        val PAUSE_PUNCTUATION = stringPreferencesKey("pause_punctuation")
        val MEMORY_POLICY = stringPreferencesKey("memory_policy")
        val DEFAULT_LAYOUT = stringPreferencesKey("default_layout")
        val WIDE_LAYOUT = stringPreferencesKey("wide_layout")
        val LANDSCAPE_KEYS_LEFT = booleanPreferencesKey("landscape_keys_left")
        // TOOLBAR と SHOW_MENU_BUTTON は、以前の版の設定を引き継ぐ読み取りだけに使う。
        val TOOLBAR = stringPreferencesKey("toolbar_items")
        val TOOLBAR_ORDER = stringPreferencesKey("toolbar_order")
        val SHOW_MENU_BUTTON = booleanPreferencesKey("show_menu_button")
        val KEYBOARD_HEIGHT = stringPreferencesKey("keyboard_height")
        val FLICK_DISTANCE = intPreferencesKey("flick_distance_dp")
        val KEYBOARD_HEIGHT_PERCENT = intPreferencesKey("keyboard_height_percent")
        val HAPTIC_FEEDBACK = booleanPreferencesKey("haptic_feedback")
        val AUTO_REWRITE = booleanPreferencesKey("auto_rewrite")
        val DETECT_SUSPECTS = booleanPreferencesKey("detect_suspects")
        val SECOND_HEARING = booleanPreferencesKey("second_hearing")
        val AUTO_COMMA = booleanPreferencesKey("auto_comma")
        val GUIDE_DELAY_MS = intPreferencesKey("guideDelayMs")
        val REPEAT_DELAY_MS = intPreferencesKey("repeatDelayMs")
        val CLIP_MINUTES = intPreferencesKey("clipMinutes")
        val USER_HISTORY = stringPreferencesKey("user_history_tsv")
        val HIDDEN_WORDS = stringPreferencesKey("hidden_words_tsv")
    }

    val settingsFlow: Flow<KeyVoiceSettings> = store.data.combine(currentPanel) { prefs, screen -> readSettings(prefs, screen) }

    private fun readSettings(prefs: androidx.datastore.preferences.core.Preferences, screen: String): KeyVoiceSettings {
        val migrated = prefs[Keys.NEW_SCALE] == true
        val separate = prefs[Keys.SEPARATE] == true
        val prefix = if (separate && screen.isNotEmpty()) screen + "_" else ""
        fun number(key: String, fallback: Int) = prefs[intPreferencesKey(prefix + key)]
            ?: prefs[intPreferencesKey(key)] ?: fallback
        val legacyHeight = prefs[Keys.KEYBOARD_HEIGHT]
            ?.let { runCatching { KeyboardHeightLevel.valueOf(it) }.getOrNull() }
            ?: KeyboardHeightLevel.STANDARD
        val heightPercent = migrateHeight(number(Keys.KEYBOARD_HEIGHT_PERCENT.name, legacyHeight.percent), migrated)
        val distance = number(Keys.FLICK_DISTANCE.name, 20)
        return KeyVoiceSettings(
            enableLiveConversion = prefs[Keys.ENABLE_LIVE_CONVERSION] ?: false,
            enableFuzzyTyping = prefs[Keys.ENABLE_FUZZY] ?: true,
            enableZenzLlm = prefs[Keys.ENABLE_ZENZ_LLM] ?: true,
            enableEnglishSwipe = prefs[Keys.ENABLE_ENGLISH_SWIPE] ?: true,
            enableJapaneseSwipe = prefs[Keys.ENABLE_JAPANESE_SWIPE] ?: true,
            asr = ModelId.entries.find { it.isAsr && it.id == prefs[Keys.ASR] },
            polish = PolishMode.entries.find { it.name == prefs[Keys.POLISH] } ?: PolishMode.RAW,
            polishStyle = prefs[Keys.POLISH_STYLE]
                ?.let { runCatching { SpeechPolishStyle.valueOf(it) }.getOrNull() }
                ?: SpeechPolishStyle.SMART_EDIT,
            useVad = prefs[Keys.VAD] ?: true,
            preview = prefs[Keys.PREVIEW] ?: false,
            pausePunctuation = prefs[Keys.PAUSE_PUNCTUATION]
                ?.let { runCatching { PausePunctuationMode.valueOf(it) }.getOrNull() }
                ?: PausePunctuationMode.STANDARD,
            memoryPolicy = prefs[Keys.MEMORY_POLICY]
                ?.let { runCatching { MemoryPolicy.valueOf(it) }.getOrNull() }
                ?: MemoryPolicy.KEEP_WARM_FOLD,
            defaultLayout = (prefs[stringPreferencesKey(prefix + Keys.DEFAULT_LAYOUT.name)] ?: prefs[Keys.DEFAULT_LAYOUT])
                ?.let { runCatching { KeyboardLayoutMode.valueOf(it) }.getOrNull() }
                ?: KeyboardLayoutMode.FLICK_12KEY,
            landscapeKeysLeft = prefs[Keys.LANDSCAPE_KEYS_LEFT] ?: false,
            toolbar = prefs[Keys.TOOLBAR_ORDER]?.let(ToolbarItem::parse)
                ?: ToolbarItem.parseLegacy(prefs[Keys.TOOLBAR], prefs[Keys.SHOW_MENU_BUTTON] ?: true),
            wideLayout = prefs[Keys.WIDE_LAYOUT]
                ?.let { runCatching { WideLayoutMode.valueOf(it) }.getOrNull() }
                ?: WideLayoutMode.FULL_QWERTY,
            keyboardHeight = legacyHeight,
            flickDistanceDp = if (!migrated && distance == 26) 20 else distance.coerceIn(10, 42),
            dialDiameter = number("diameter", 114).coerceIn(90, 156),
            dialOpacity = number("opacity", 100).coerceIn(45, 100),
            guideDelayMs = (prefs[Keys.GUIDE_DELAY_MS] ?: 500).coerceIn(0, 1500),
            repeatDelayMs = (prefs[Keys.REPEAT_DELAY_MS] ?: 800).coerceIn(300, 2000),
            clipMinutes = (prefs[Keys.CLIP_MINUTES] ?: 60).coerceIn(-1, 60),
            dialDistance = number("distance", 100).coerceIn(50, 180),
            screen = screen,
            separateScreens = separate,
            keyboardHeightPercent = heightPercent,
            hapticFeedback = prefs[Keys.HAPTIC_FEEDBACK] ?: true,
            autoRewrite = prefs[Keys.AUTO_REWRITE] ?: false,
            detectSuspects = prefs[Keys.DETECT_SUSPECTS] ?: true,
            secondHearing = prefs[Keys.SECOND_HEARING] ?: false,
            autoComma = prefs[Keys.AUTO_COMMA] ?: true,
        )
    }

    suspend fun update(transform: (KeyVoiceSettings) -> KeyVoiceSettings) {
        val screen = currentPanel.value
        store.edit { prefs ->
            val previous = readSettings(prefs, screen)
            val updated = transform(previous)
            fun save(prefix: String, value: KeyVoiceSettings) {
                prefs[stringPreferencesKey(prefix + Keys.DEFAULT_LAYOUT.name)] = value.defaultLayout.name
                prefs[intPreferencesKey(prefix + Keys.FLICK_DISTANCE.name)] = value.flickDistanceDp
                prefs[intPreferencesKey(prefix + Keys.KEYBOARD_HEIGHT_PERCENT.name)] = KeyboardHeightLevel.clampPercent(value.keyboardHeightPercent)
                prefs[intPreferencesKey(prefix + "diameter")] = value.dialDiameter
                prefs[intPreferencesKey(prefix + "opacity")] = value.dialOpacity
                prefs[intPreferencesKey(prefix + "distance")] = value.dialDistance
            }
            if (updated.separateScreens && !previous.separateScreens) {
                save("", previous)
                for (key in listOf("inner_", "cover_")) {
                    if (prefs[intPreferencesKey(key + "diameter")] == null) save(key, previous)
                }
            } else if (updated.separateScreens == previous.separateScreens) {
                save(if (updated.separateScreens && screen.isNotEmpty()) screen + "_" else "", updated)
            }
            prefs[Keys.GUIDE_DELAY_MS] = updated.guideDelayMs
            prefs[Keys.REPEAT_DELAY_MS] = updated.repeatDelayMs
            prefs[Keys.CLIP_MINUTES] = updated.clipMinutes
            prefs[Keys.NEW_SCALE] = true
            prefs[Keys.SEPARATE] = updated.separateScreens
            prefs[Keys.ENABLE_LIVE_CONVERSION] = updated.enableLiveConversion
            prefs[Keys.ENABLE_FUZZY] = updated.enableFuzzyTyping
            prefs[Keys.ENABLE_ZENZ_LLM] = updated.enableZenzLlm
            prefs[Keys.ENABLE_ENGLISH_SWIPE] = updated.enableEnglishSwipe
            prefs[Keys.ENABLE_JAPANESE_SWIPE] = updated.enableJapaneseSwipe
            prefs[Keys.ASR] = updated.asr?.id.orEmpty()
            prefs[Keys.POLISH] = updated.polish.name
            prefs[Keys.POLISH_STYLE] = updated.polishStyle.name
            prefs[Keys.VAD] = updated.useVad
            prefs[Keys.PREVIEW] = updated.preview
            prefs[Keys.PAUSE_PUNCTUATION] = updated.pausePunctuation.name
            prefs[Keys.MEMORY_POLICY] = updated.memoryPolicy.name
            prefs[Keys.WIDE_LAYOUT] = updated.wideLayout.name
            prefs[Keys.LANDSCAPE_KEYS_LEFT] = updated.landscapeKeysLeft
            prefs[Keys.TOOLBAR_ORDER] = updated.toolbar.joinToString(",") { it.name }
            prefs[Keys.KEYBOARD_HEIGHT] = updated.keyboardHeight.name
            prefs[Keys.HAPTIC_FEEDBACK] = updated.hapticFeedback
            prefs[Keys.AUTO_REWRITE] = updated.autoRewrite
            prefs[Keys.DETECT_SUSPECTS] = updated.detectSuspects
            prefs[Keys.SECOND_HEARING] = updated.secondHearing
            prefs[Keys.AUTO_COMMA] = updated.autoComma
        }
    }

    suspend fun loadUserHistory(): List<Triple<String, String, Int>> {
        val raw = store.data.first()[Keys.USER_HISTORY].orEmpty()
        if (raw.isBlank()) return emptyList()
        return raw.lineSequence().mapNotNull { line ->
            val parts = line.split('\t')
            if (parts.size >= 3) {
                val count = parts[2].toIntOrNull() ?: return@mapNotNull null
                Triple(parts[0], parts[1], count)
            } else {
                null
            }
        }.toList()
    }

    /** 候補から消した語（読みと表記）。 */
    suspend fun loadHiddenWords(): List<Pair<String, String>> =
        store.data.first()[Keys.HIDDEN_WORDS].orEmpty().lineSequence().mapNotNull { line ->
            line.split('\t').takeIf { it.size == 2 }?.let { it[0] to it[1] }
        }.toList()

    suspend fun saveHiddenWords(items: List<Pair<String, String>>) {
        store.edit { it[Keys.HIDDEN_WORDS] = items.joinToString("\n") { (r, s) -> "$r\t$s" } }
    }

    suspend fun saveUserHistory(items: List<Triple<String, String, Int>>) {
        val serialized = items
            .sortedByDescending { it.third }
            .take(500)
            .joinToString("\n") { (r, s, c) -> "$r\t$s\t$c" }
        store.edit { prefs ->
            prefs[Keys.USER_HISTORY] = serialized
        }
    }
}
