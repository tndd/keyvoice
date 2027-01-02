package com.keyvoice.ime

import com.keyvoice.ai.asr.PausePunctuationMode
import com.keyvoice.ai.asr.RecognitionPlan
import com.keyvoice.ai.model.ModelId
import com.keyvoice.ime.data.KeyVoiceSettings
import com.keyvoice.ime.data.PolishMode
import com.keyvoice.ime.ui.KeyVoiceIcons
import com.keyvoice.ime.ui.calculateTotalKeyboardHeightDp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import com.keyvoice.ime.data.ToolbarItem
import org.junit.Test

class VoiceSettingsTest {
    @Test fun tinyAsrIsOptionalAndUsesItsOwnSpeechDetection() {
        val settings = KeyVoiceSettings(asr = ModelId.TINYASR, preview = true, useVad = true)
        assertEquals(RecognitionPlan(ModelId.TINYASR), settings.recognitionPlan { true })
        assertEquals(ModelId.PARAKEET, settings.recognitionPlan { it == ModelId.PARAKEET }?.model)
        assertEquals(ModelId.TINYASR, KeyVoiceSettings().recognitionPlan { it == ModelId.TINYASR }?.model)
    }

    @Test
    fun toolbarKeepsSavedOrderAndIgnoresUnknownItems() {
        assertEquals(ToolbarItem.entries, ToolbarItem.parse(null))
        assertEquals(emptyList<ToolbarItem>(), ToolbarItem.parse(""))
        assertEquals(listOf(ToolbarItem.VOICE, ToolbarItem.REDO), ToolbarItem.parse("VOICE,UNKNOWN,REDO,VOICE"))
        // 以前の版の設定は、メニューを左端に置いた並びとして引き継ぐ。
        assertEquals(ToolbarItem.entries, ToolbarItem.parseLegacy(null, showMenu = true))
        assertEquals(listOf(ToolbarItem.MENU, ToolbarItem.VOICE), ToolbarItem.parseLegacy("VOICE", showMenu = true))
        assertEquals(listOf(ToolbarItem.VOICE), ToolbarItem.parseLegacy("VOICE", showMenu = false))
    }

    @Test
    fun oldInstallKeepsMoonshineAndStartsWithRawText() {
        val settings = KeyVoiceSettings()
        assertEquals(PolishMode.RAW, settings.polish)
        assertEquals(PausePunctuationMode.STANDARD, settings.pausePunctuation)
        assertEquals(ModelId.MOONSHINE_BASE_JA, settings.recognitionPlan { true }?.model)
        assertNull(settings.recognitionPlan { it.isPolish })
    }

    @Test
    fun unlockedPreviewAndFallbackDependOnCompleteModels() {
        val settings = KeyVoiceSettings(asr = ModelId.PARAKEET, preview = true)
        assertEquals(
            RecognitionPlan(ModelId.PARAKEET, pausePunctuation = PausePunctuationMode.STANDARD),
            settings.recognitionPlan { it == ModelId.PARAKEET },
        )
        assertEquals(
            RecognitionPlan(ModelId.PARAKEET, preview = true, useVad = true, pausePunctuation = PausePunctuationMode.STANDARD),
            settings.recognitionPlan { true },
        )
        assertEquals(
            RecognitionPlan(ModelId.NEMOTRON, pausePunctuation = PausePunctuationMode.STANDARD),
            settings.recognitionPlan { it == ModelId.NEMOTRON },
        )
    }

    @Test
    fun keyboardHeightPercentClampsAndMapsToScale() {
        assertEquals(1.0f, KeyVoiceSettings().keyboardHeightScale, 0.001f)
        assertEquals(1.13f, KeyVoiceSettings(keyboardHeightPercent = 113).keyboardHeightScale, 0.001f)
        assertEquals(0.62f, KeyVoiceSettings(keyboardHeightPercent = 10).keyboardHeightScale, 0.001f)
        assertEquals(1.35f, KeyVoiceSettings(keyboardHeightPercent = 200).keyboardHeightScale, 0.001f)
    }

    @Test
    fun totalKeyboardHeightScalesOnlyKeyRowsAndKeepsFixedInsets() {
        assertEquals(331, calculateTotalKeyboardHeightDp(1.0f))
        assertEquals(409, calculateTotalKeyboardHeightDp(1.3f))
        assertEquals(266, calculateTotalKeyboardHeightDp(0.75f))
    }

    @Test
    fun heightMigrationAndFoldPanels() {
        assertEquals(100, com.keyvoice.ime.data.migrateHeight(100, false))
        assertEquals(100, com.keyvoice.ime.data.migrateHeight(120, false))
        assertEquals(75, com.keyvoice.ime.data.migrateHeight(90, false))
        assertEquals(90, com.keyvoice.ime.data.migrateHeight(90, true))
        assertEquals(20, KeyVoiceSettings().flickDistanceDp)
        // 分割ウィンドウ幅を渡さず、物理モードを回転させても判定は同じ。
        for ((w, h) in listOf(1968 to 2184, 2184 to 1968)) {
            assertEquals("inner", com.keyvoice.ime.data.panel("SM-F966Q", w, h))
        }
        assertEquals("cover", com.keyvoice.ime.data.panel("SM-F966Q", 1080, 2520))
        assertEquals("", com.keyvoice.ime.data.panel("SM-F966Q", 0, 2184))
        assertEquals("", com.keyvoice.ime.data.panel("SM-F966Q", 1200, 1920))
        assertEquals("cover", com.keyvoice.ime.data.panel("SM-F966Q", 2520, 1080))
        assertEquals("", com.keyvoice.ime.data.panel("Pixel", 1080, 2520))
    }

    @Test
    fun customVoiceIconsHaveExpectedViewport() {
        assertEquals(24f, KeyVoiceIcons.VoiceWave.viewportWidth, 0.001f)
        assertEquals(24f, KeyVoiceIcons.VoiceWave.viewportHeight, 0.001f)
        assertTrue(KeyVoiceIcons.VoiceWave.root.size > 0)
        assertEquals(24f, KeyVoiceIcons.VoiceWaveSimple.viewportWidth, 0.001f)
        assertEquals(24f, KeyVoiceIcons.VoiceWaveSimple.viewportHeight, 0.001f)
        assertTrue(KeyVoiceIcons.VoiceWaveSimple.root.size > 0)
    }

    @Test
    fun toolbarItemMovesToFingerPosition() {
        val bar = listOf(ToolbarItem.MENU, ToolbarItem.REDO, ToolbarItem.VOICE)
        fun move(item: ToolbarItem, inBar: Boolean, x: Float) = com.keyvoice.ime.ui.moveToolbarItem(bar, item, inBar, x)
        assertEquals(listOf(ToolbarItem.REDO, ToolbarItem.VOICE, ToolbarItem.MENU), move(ToolbarItem.MENU, true, 1f))
        assertEquals(listOf(ToolbarItem.VOICE, ToolbarItem.MENU, ToolbarItem.REDO), move(ToolbarItem.VOICE, true, 0f))
        assertEquals(listOf(ToolbarItem.MENU, ToolbarItem.VOICE), move(ToolbarItem.REDO, false, 0.5f))
        assertEquals(listOf(ToolbarItem.MENU, ToolbarItem.EMOJI, ToolbarItem.REDO, ToolbarItem.VOICE), move(ToolbarItem.EMOJI, true, 0.3f))
    }
}
