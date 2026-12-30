package com.keyvoice.ime

import com.keyvoice.ai.asr.PausePunctuationMode
import com.keyvoice.ai.asr.RecognitionPlan
import com.keyvoice.ai.model.ModelId
import com.keyvoice.ime.data.KeyVoiceSettings
import com.keyvoice.ime.data.PolishMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceSettingsTest {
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
        assertEquals(0.75f, KeyVoiceSettings(keyboardHeightPercent = 10).keyboardHeightScale, 0.001f)
        assertEquals(1.35f, KeyVoiceSettings(keyboardHeightPercent = 200).keyboardHeightScale, 0.001f)
    }
}
