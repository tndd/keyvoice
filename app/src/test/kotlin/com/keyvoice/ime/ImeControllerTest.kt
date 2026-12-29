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
        controller.applySettings(KeyVoiceSettings(enableLiveConversion = false))

        // "にほんこ" -> 濁点サイクルで "にほんご"
        "にほんこ".forEach { controller.onFlickChar(it) }
        controller.onCycleModifier()

        val state = controller.uiState.value
        assertEquals("にほんご", state.composingKana)
        assertEquals("にほんご", bridge.composing)
        assertTrue(state.candidates.any { it.text == "日本語" })

        val target = state.candidates.first { it.text == "日本語" }
        controller.onSelectCandidate(target)
        assertEquals("日本語", bridge.committed.toString())
        assertEquals("", controller.uiState.value.composingKana)
    }

    @Test
    fun liveConversionReplacesComposingInRealTimeAndCommitsOnPunctuation() = runTest {
        val converter = KanaKanjiConverter(TrieDictionary.loadBundled())
        val bridge = FakeBridge()
        val controller = ImeController(converter = converter, scope = this)
        controller.editorBridge = bridge
        controller.applySettings(KeyVoiceSettings(enableLiveConversion = true))

        // 1文字目はひらがなのまま（過剰変換を防ぐ）
        controller.onFlickChar('に')
        assertEquals("に", bridge.composing)

        // "にほんご" と打つだけでテキスト欄がリアルタイムに "日本語" へ変換される
        "ほんご".forEach { controller.onFlickChar(it) }
        assertEquals("にほんご", controller.uiState.value.composingKana)
        assertEquals("日本語", bridge.composing)

        // 句点入力でライブ変換結果が自動確定され、句点も続く
        controller.onDirectText("。")
        assertEquals("日本語。", bridge.committed.toString())
        assertEquals("", bridge.composing)
    }

    @Test
    fun liveConversionBackspaceEditsUnderlyingReadingAndSupportsHiraganaRevert() = runTest {
        val converter = KanaKanjiConverter(TrieDictionary.loadBundled())
        val bridge = FakeBridge()
        val controller = ImeController(converter = converter, scope = this)
        controller.editorBridge = bridge
        controller.applySettings(KeyVoiceSettings(enableLiveConversion = true))

        "にほんご".forEach { controller.onFlickChar(it) }
        assertEquals("日本語", bridge.composing)

        // Backspace は表示漢字ではなく読みを1文字削り "にほん" -> "日本" へ再変換
        controller.onBackspace()
        assertEquals("にほん", controller.uiState.value.composingKana)
        assertEquals("日本", bridge.composing)

        // ワンタップひらがな戻し
        controller.revertLiveToHiragana()
        assertEquals("にほん", bridge.composing)
    }

    @Test
    fun liveConversionCyclesCandidatesOnSpaceAndUpdatesWithZenzLlm() = runTest {
        val converter = KanaKanjiConverter(TrieDictionary.loadBundled())
        val bridge = FakeBridge()
        val controller = ImeController(
            converter = converter,
            scope = this,
            zenzConvert = { reading, _ ->
                if (reading == "にほんご") "日本語ライブAI" else null
            },
        )
        controller.editorBridge = bridge
        controller.applySettings(KeyVoiceSettings(enableLiveConversion = true))
        controller.updateCapabilities(asrReady = true, zenzReady = true, polishLlmReady = true)
        controller.setLayoutMode(KeyboardLayoutMode.QWERTY_JP)

        "nihongo".forEach { controller.onQwertyChar(it) }
        // ライブ変換デバウンス（90ms）後に zenz 結果が自動でテキスト欄にも反映される
        advanceTimeBy(120)
        assertEquals("日本語ライブAI", bridge.composing)
        assertTrue(controller.uiState.value.candidates.any { it.source == CandidateSource.LOCAL_LLM })

        // Space で次の候補へサイクル切替
        val beforeSpace = bridge.composing
        controller.onSpace()
        assertTrue("Expected candidate to cycle on space", bridge.composing != beforeSpace)
    }

    @Test
    fun liveConversionAutoCommitsHeadOnLongSentence() = runTest {
        val converter = KanaKanjiConverter(TrieDictionary.loadBundled())
        val bridge = FakeBridge()
        val controller = ImeController(converter = converter, scope = this)
        controller.editorBridge = bridge
        controller.applySettings(KeyVoiceSettings(enableLiveConversion = true))

        // 18文字以上の長文を連続入力すると前半文節が自動確定される
        "きょうはいいいてんきなのでこうえんにいく".forEach { controller.onFlickChar(it) }
        assertTrue("Expected head segment to auto-commit, committed='${bridge.committed}'", bridge.committed.isNotEmpty())
        assertTrue("Expected remaining composing tail", controller.uiState.value.composingKana.length < 18)
    }

    @Test
    fun disablesLlmAndLiveConversionInPasswordField() = runTest {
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
        controller.applySettings(KeyVoiceSettings(enableLiveConversion = true))
        controller.updateCapabilities(asrReady = true, zenzReady = true, polishLlmReady = true)
        controller.onStartInput(isPassword = true, isNumericOrAscii = false)

        "abc".forEach { controller.onQwertyChar(it) }
        advanceTimeBy(300)

        assertEquals("abc", bridge.committed.toString())
        assertTrue("LLM must not be called in password field", !llmCalled)
    }
}
