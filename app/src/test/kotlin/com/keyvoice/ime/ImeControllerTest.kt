package com.keyvoice.ime

import com.keyvoice.converter.CandidateSource
import com.keyvoice.converter.KanaKanjiConverter
import com.keyvoice.converter.TrieDictionary
import com.keyvoice.ime.data.KeyVoiceSettings
import com.keyvoice.ime.data.KeyboardLayoutMode
import com.keyvoice.ime.ime.ImeController
import com.keyvoice.ime.ime.ImeEditorBridge
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ImeControllerTest {

    private class FakeBridge : ImeEditorBridge {
        var composing: String = ""
        val committed = StringBuilder()

        override fun setComposingText(text: String) {
            composing = text
        }

        override fun commitText(text: String) {
            committed.append(text)
            composing = ""
        }

        override fun deleteBackward() {
            if (committed.isNotEmpty()) {
                committed.deleteCharAt(committed.length - 1)
            }
        }

        override fun sendEnterAction() {
            committed.append("\n")
        }

        override fun getPrecedingContext(maxChars: Int): String = committed.toString().takeLast(maxChars)
    }

    @Test
    fun flickInputAndModifierCycleProducesCandidates() = runTest {
        val converter = KanaKanjiConverter(TrieDictionary.loadBundled())
        val bridge = FakeBridge()
        val controller = ImeController(converter = converter, scope = this)
        controller.editorBridge = bridge
        controller.applySettings(KeyVoiceSettings())

        // "にほんこ" -> 濁点サイクルで "にほんご"
        "にほんこ".forEach { controller.onFlickChar(it) }
        controller.onCycleModifier()

        val state = controller.uiState.value
        assertEquals("にほんご", state.composingKana)
        assertTrue(state.candidates.any { it.text == "日本語" })

        val target = state.candidates.first { it.text == "日本語" }
        controller.onSelectCandidate(target)
        assertEquals("日本語", bridge.committed.toString())
        assertEquals("", controller.uiState.value.composingKana)
    }

    @Test
    fun mergesAsyncLocalLlmCandidateAfterDebounce() = runTest {
        val converter = KanaKanjiConverter(TrieDictionary.loadBundled())
        val bridge = FakeBridge()
        val controller = ImeController(
            converter = converter,
            scope = this,
            zenzConvert = { reading, _ ->
                if (reading == "にほんご") "日本語AI変換" else null
            },
        )
        controller.editorBridge = bridge
        controller.updateCapabilities(asrReady = true, zenzReady = true, polishLlmReady = true)
        controller.setLayoutMode(KeyboardLayoutMode.QWERTY_JP)

        "nihongo".forEach { controller.onQwertyChar(it) }
        advanceTimeBy(250)

        val candidates = controller.uiState.value.candidates
        assertTrue(
            "Expected LOCAL_LLM candidate in ${candidates.map { "${it.text}(${it.source})" }}",
            candidates.any { it.text == "日本語AI変換" && it.source == CandidateSource.LOCAL_LLM },
        )
    }

    @Test
    fun disablesLlmAndComposingInPasswordField() = runTest {
        var llmCalled = false
        val converter = KanaKanjiConverter(TrieDictionary.loadBundled())
        val bridge = FakeBridge()
        val controller = ImeController(
            converter = converter,
            scope = this,
            zenzConvert = { _, _ ->
                llmCalled = true
                "SECRET"
            },
        )
        controller.editorBridge = bridge
        controller.updateCapabilities(asrReady = true, zenzReady = true, polishLlmReady = true)
        controller.onStartInput(isPassword = true, isNumericOrAscii = false)

        "abc".forEach { controller.onQwertyChar(it) }
        advanceTimeBy(300)

        assertEquals("abc", bridge.committed.toString())
        assertTrue("LLM must not be called in password field", !llmCalled)
    }
}
