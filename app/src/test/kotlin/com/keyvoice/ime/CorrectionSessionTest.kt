package com.keyvoice.ime

import com.keyvoice.ai.llm.SpeechTextPostProcessor
import com.keyvoice.converter.*
import com.keyvoice.ime.ime.*
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CorrectionSessionTest {
    private class Editor(var text: String) : ImeEditorBridge {
        var selection = ""
        var after = ""
        override fun selected() = selection
        override fun following() = after
        override fun getPrecedingContext(maxChars: Int) = text.takeLast(maxChars)
        override fun setComposingText(text: String) = Unit
        override fun commitText(text: String) {
            this.text += text
            selection = ""
        }
        override fun deleteBackward() { text = text.dropLast(1) }
        override fun sendEnterAction() = Unit
    }

    private val dict = TrieDictionary().apply {
        insert("しりょう", "資料", 500)
        insert("しりょう", "試料", 700)
        insert("かいぎ", "会議", 400)
        insert("の", "の", 200)
    }
    private val converter = KanaKanjiConverter(dict)

    @Test fun voiceReadingRespectsOriginalSegmentsAndIndependentNouns() {
        dict.insert("きょう", "橋", 100, PosTag.SUFFIX)
        dict.insert("きょう", "強", 200, PosTag.SUFFIX)
        dict.insert("はし", "橋", 500, PosTag.NOUN)
        dict.insert("はし", "箸", 700, PosTag.NOUN)
        val words = CorrectionText(dict)
        assertEquals("はし", words.speechReading("橋"))
        assertEquals(listOf("箸"), words.homophones("橋", listOf("はし" to "橋")))
    }

    @Test fun homophonesKeepSurroundingWords() {
        assertEquals(listOf("会議の資料"), CorrectionText(dict).homophones("会議の試料"))
    }

    @Test fun commandsOnlyReplaceUniqueMatch() {
        assertEquals("明日4時", CorrectionText.replaceByCommand("明日3時", "3時じゃなくて4時。"))
        assertEquals("佐藤さん", CorrectionText.replaceByCommand("田中さん", "田中を佐藤に変更"))
        assertNull(CorrectionText.replaceByCommand("AとA", "AをBに変更"))
    }

    @Test fun learnedSurface() {
        dict.recordSelection("きーぼいす", "KeyVoice")
        val words = CorrectionText(dict)
        assertEquals("KeyVoiceです", words.learned("キーボイスです"))
        dict.forget("きーぼいす", "KeyVoice")
        assertEquals("キーボイスです", words.learned("キーボイスです"))
        assertTrue(dict.exactMatch("きーぼいす").isEmpty())
        dict.recordSelection("しりょう", "資料")
        dict.forget("しりょう", "資料")
        assertTrue(dict.exactMatch("しりょう").any { it.surface == "資料" })
    }

    /** 未確定文を持つ入力欄。 */
    private class ComposingEditor : ImeEditorBridge {
        var composing = ""
        val committed = StringBuilder()
        var message = ""
        override fun setComposingText(text: String) { composing = text }
        override fun commitText(text: String) { committed.append(text); composing = "" }
        override fun deleteBackward() = Unit
        override fun sendEnterAction() = Unit
        override fun getPrecedingContext(maxChars: Int) = (committed.toString() + composing).takeLast(maxChars)
        override fun notifyUser(message: String) { this.message = message }
    }

    @Test fun voiceCommandTargetsTheWholeCompositionWhileAPhraseIsSelected() = runTest {
        val editor = ComposingEditor()
        val converter = KanaKanjiConverter(TrieDictionary.loadBundled())
        val ime = ImeController(converter, this).apply { editorBridge = editor }
        val edits = CorrectionSession(ime, converter, this, { _, _, _ -> emptyList() }, { _, _ -> null }, {})
        var recorded = 0
        edits.record = { recorded++ }
        edits.start(VoiceAction.COMMAND)
        assertEquals(0, recorded)
        assertEquals("編集する文がありません", editor.message)

        "かいしゃにいきました".forEach(ime::onFlickChar)
        ime.onTapComposing(0)
        edits.start(VoiceAction.COMMAND)
        assertEquals(1, recorded)
        assertEquals("かいしゃにいきました", edits.state?.text)
    }

    @Test fun voiceEditPreviewUndoAndStaleTarget() = runTest {
        val editor = Editor("明日3時")
        val ime = ImeController(converter, this).apply { editorBridge = editor }
        val edits = CorrectionSession(ime, converter, this, { _, _, _ -> emptyList() }, { _, _ -> null }, {})
        edits.start(VoiceAction.COMMAND)
        edits.receive("3時じゃなくて4時")
        runCurrent()
        assertEquals("明日3時", editor.text)
        edits.apply(edits.state!!.options[1])
        assertEquals("明日4時", editor.text)
        edits.apply(edits.state!!.undo!!, undo = true)
        assertEquals("明日3時", editor.text)
        edits.start(VoiceAction.REPLACE)
        editor.after = "移動"
        edits.receive("違う文")
        assertNull(edits.state)
        assertEquals("明日3時", editor.text)
    }

    @Test fun swipeFilterAndNoLearning() = runTest {
        val editor = Editor("会議の資料")
        val ime = ImeController(converter, this).apply {
            editorBridge = editor
            onStartInput(false, false, allowLearning = false)
        }
        val edits = CorrectionSession(ime, converter, this, { _, _, _ -> emptyList() }, { _, _ -> null }, { fail() })
        edits.move(0, 0)
        assertEquals("資料", edits.state!!.target)
        edits.focus(edits.state!!.parts.lastIndex, "")
        assertTrue(edits.filterInput('し'))
        assertTrue(edits.state!!.options.contains("資料"))
        assertEquals("会議の資料", editor.text)
        assertTrue(dict.exportUserHistory().isEmpty())
    }

    @Test fun undoAlsoRevertsOnlyTheLatestLearning() = runTest {
        val editor = Editor("資料")
        val ime = ImeController(converter, this).apply { editorBridge = editor }
        val edits = CorrectionSession(ime, converter, this, { _, _, _ -> emptyList() }, { _, _ -> null }, {})
        dict.recordSelection("しりょう", "試料")
        val original = dict.exportUserHistory()
        edits.move(0, 0)
        edits.focus(0)
        edits.apply("試料")
        assertNotEquals(original, dict.exportUserHistory())
        edits.apply("資料", undo = true)
        assertEquals(original, dict.exportUserHistory())
        assertEquals("資料", editor.text)
    }

    @Test fun selectedTextKeepsWhitespaceAndRefreshesContext() = runTest {
        val editor = Editor("昨日")
        val ime = ImeController(converter, this).apply { editorBridge = editor }
        editor.selection = " しりょう "
        ime.onEditorSelectionChanged(editor.selection, "昨日", "")
        ime.onEditorSelectionChanged(editor.selection, "今日", "")
        assertEquals("今日", ime.uiState.value.selectionReconvert!!.leftContext)
        ime.onSelectReconvertCandidate(ime.uiState.value.selectionReconvert!!.candidates.first())
        assertEquals("昨日 資料 ", editor.text)
        ime.undoLastSelectionReconvert()
        assertEquals("昨日 しりょう ", editor.text)
    }

    @Test fun protectedValuesAndMetrics() {
        assertFalse(SpeechTextPostProcessor.preservesFacts("15じ", "15日"))
        assertTrue(SpeechTextPostProcessor.preservesFacts("１５じ", "15時"))
        assertFalse(SpeechTextPostProcessor.preservesFacts("11時と3時", "3時と11時"))
        assertFalse(SpeechTextPostProcessor.preservesFacts("行かない", "行く"))
        assertFalse(SpeechTextPostProcessor.preservesFacts("https://a.co/x", "https://a.co/y"))
        assertEquals(1, VoiceScore.distance("資料", "試料"))
        assertEquals(2, VoiceScore.distance("資料", ""))
    }

    @Test fun internalKanaTypo() {
        val options = converter.convert(ConversionRequest("かいきのしりょう"))
        assertTrue(options.toString(), options.any { it.text == "会議の資料" })
    }
}
