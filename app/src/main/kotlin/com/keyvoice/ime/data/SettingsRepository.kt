package com.keyvoice.ime.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.keyvoice.ai.asr.MemoryPolicy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.keyVoiceDataStore by preferencesDataStore(name = "keyvoice_settings")

class SettingsRepository(private val context: Context) {

    private object Keys {
        val ENABLE_LIVE_CONVERSION = booleanPreferencesKey("enable_live_conversion")
        val ENABLE_FUZZY = booleanPreferencesKey("enable_fuzzy")
        val ENABLE_ZENZ_LLM = booleanPreferencesKey("enable_zenz_llm")
        val ENABLE_VOICE_LLM_POLISH = booleanPreferencesKey("enable_voice_llm_polish")
        val MEMORY_POLICY = stringPreferencesKey("memory_policy")
        val DEFAULT_LAYOUT = stringPreferencesKey("default_layout")
        val WIDE_LAYOUT = stringPreferencesKey("wide_layout")
        val START_IN_VOICE_MODE = booleanPreferencesKey("start_in_voice_mode")
        val HAPTIC_FEEDBACK = booleanPreferencesKey("haptic_feedback")
        val USER_HISTORY = stringPreferencesKey("user_history_tsv")
    }

    val settingsFlow: Flow<KeyVoiceSettings> = context.keyVoiceDataStore.data.map { prefs ->
        KeyVoiceSettings(
            enableLiveConversion = prefs[Keys.ENABLE_LIVE_CONVERSION] ?: true,
            enableFuzzyTyping = prefs[Keys.ENABLE_FUZZY] ?: true,
            enableZenzLlm = prefs[Keys.ENABLE_ZENZ_LLM] ?: true,
            enableVoiceLlmPolish = prefs[Keys.ENABLE_VOICE_LLM_POLISH] ?: true,
            memoryPolicy = prefs[Keys.MEMORY_POLICY]
                ?.let { runCatching { MemoryPolicy.valueOf(it) }.getOrNull() }
                ?: MemoryPolicy.KEEP_WARM_FOLD,
            defaultLayout = prefs[Keys.DEFAULT_LAYOUT]
                ?.let { runCatching { KeyboardLayoutMode.valueOf(it) }.getOrNull() }
                ?: KeyboardLayoutMode.FLICK_12KEY,
            wideLayout = prefs[Keys.WIDE_LAYOUT]
                ?.let { runCatching { WideLayoutMode.valueOf(it) }.getOrNull() }
                ?: WideLayoutMode.FLICK_WITH_VOICE_DOCK,
            startInVoiceMode = prefs[Keys.START_IN_VOICE_MODE] ?: false,
            hapticFeedback = prefs[Keys.HAPTIC_FEEDBACK] ?: true,
        )
    }

    suspend fun update(transform: (KeyVoiceSettings) -> KeyVoiceSettings) {
        val current = settingsFlow.first()
        val updated = transform(current)
        context.keyVoiceDataStore.edit { prefs ->
            prefs[Keys.ENABLE_LIVE_CONVERSION] = updated.enableLiveConversion
            prefs[Keys.ENABLE_FUZZY] = updated.enableFuzzyTyping
            prefs[Keys.ENABLE_ZENZ_LLM] = updated.enableZenzLlm
            prefs[Keys.ENABLE_VOICE_LLM_POLISH] = updated.enableVoiceLlmPolish
            prefs[Keys.MEMORY_POLICY] = updated.memoryPolicy.name
            prefs[Keys.DEFAULT_LAYOUT] = updated.defaultLayout.name
            prefs[Keys.WIDE_LAYOUT] = updated.wideLayout.name
            prefs[Keys.START_IN_VOICE_MODE] = updated.startInVoiceMode
            prefs[Keys.HAPTIC_FEEDBACK] = updated.hapticFeedback
        }
    }

    suspend fun loadUserHistory(): List<Triple<String, String, Int>> {
        val raw = context.keyVoiceDataStore.data.first()[Keys.USER_HISTORY].orEmpty()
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

    suspend fun saveUserHistory(items: List<Triple<String, String, Int>>) {
        val serialized = items
            .sortedByDescending { it.third }
            .take(500)
            .joinToString("\n") { (r, s, c) -> "$r\t$s\t$c" }
        context.keyVoiceDataStore.edit { prefs ->
            prefs[Keys.USER_HISTORY] = serialized
        }
    }
}
