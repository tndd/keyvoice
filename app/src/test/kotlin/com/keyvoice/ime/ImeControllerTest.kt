package com.keyvoice.ime

import com.keyvoice.ime.ime.ui.candidate
import com.keyvoice.converter.CandidateSource
import com.keyvoice.converter.EnglishSwipeDecoder
import com.keyvoice.converter.Japanese12KeySwipeDecoder
import com.keyvoice.converter.JapaneseReader
import com.keyvoice.converter.KanaKanjiConverter
import com.keyvoice.converter.SwipePoint
import com.keyvoice.converter.TrieDictionary
import com.keyvoice.ime.data.KeyVoiceSettings
import com.keyvoice.ime.data.KeyboardLayoutMode
import com.keyvoice.ime.ime.ImeController
import com.keyvoice.ime.ime.Segment
import com.keyvoice.ime.ime.phrases
import com.keyvoice.ime.ime.Suspect
import com.keyvoice.ime.ime.ImeEditorBridge
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ImeControllerTest {

    private class FakeBridge : ImeEditorBridge {
        var composing: String = ""
        private val deletions = ArrayDeque<() -> Unit>()
        override fun recordDeletion(restore: () -> Unit) { deletions.addLast(restore) }
        private val redos = ArrayDeque<() -> Unit>()
        private var lastCommit = ""
        override fun undoEditor(): Boolean {
            deletions.removeLastOrNull()?.let { it(); return true }
            if (lastCommit.isEmpty() || !committed.endsWith(lastCommit)) return false
            committed.setLength(committed.length - lastCommit.length)
            lastCommit = ""
            return true
        }
        override fun recordUndoneComposition(restore: () -> Unit) { redos.addLast(restore) }
        override fun redoEditor() { redos.removeLastOrNull()?.invoke() }
        val committed = StringBuilder()
        var cursorMoves = 0
        override fun moveCursor(delta: Int) { cursorMoves += delta }

        override fun setComposingText(text: String) {
            composing = text
        }

        override fun commitText(text: String) {
            committed.append(text)
            lastCommit = text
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
    fun punctuationAloneStaysComposingExceptDirectLayouts() = runTest {
        val bridge = FakeBridge()
        val controller = ImeController(converter = KanaKanjiConverter(TrieDictionary.loadBundled()), scope = this)
        controller.editorBridge = bridge

        listOf("。", "、", "？").forEach { mark ->
            controller.onDirectText(mark)
            assertEquals(mark, bridge.composing)
            assertEquals(mark, controller.uiState.value.candidates.first().text)
            assertTrue(bridge.committed.isEmpty())
            controller.discardComposition()
        }
        controller.setLayoutMode(KeyboardLayoutMode.QWERTY_EN)
        controller.onDirectText("?")
        assertEquals("?", bridge.committed.toString())
    }

    @Test
    fun lastDictationChunkIsReplacedByChosenVariant() = runTest {
        val bridge = object : ImeEditorBridge {
            val committed = StringBuilder()
            override fun setComposingText(text: String) {}
            override fun commitText(text: String) { committed.append(text) }
            override fun deleteBackward() {}
            override fun sendEnterAction() {}
            override fun getPrecedingContext(maxChars: Int) = committed.toString().takeLast(maxChars)
            override fun replacePrecedingText(deleteLength: Int, replacement: String): Boolean {
                committed.setLength(committed.length - deleteLength)
                committed.append(replacement)
                return true
            }
            var message = ""
            override fun notifyUser(message: String) { this.message = message }
        }
        val controller = ImeController(
            converter = KanaKanjiConverter(TrieDictionary.loadBundled()), scope = this,
            dictationVariants = { listOf("意思が固い。") },
        )
        controller.editorBridge = bridge

        controller.onDictationText("はい。")
        controller.onDictationText("医師が固い。")
        controller.convertDictationChunk()
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("意思が固い。"), controller.uiState.value.dictationChunk?.variants)

        controller.chooseDictationVariant("意思が固い。")
        assertEquals("はい。意思が固い。", bridge.committed.toString())
        // 選んだ後も同じ候補から選び直せ、原文にも戻せる。
        controller.convertDictationChunk()
        assertEquals(listOf("意思が固い。"), controller.uiState.value.dictationChunk?.variants)
        controller.chooseDictationVariant("医師が固い。")
        assertEquals("はい。医師が固い。", bridge.committed.toString())
        // 入力欄の文面が変わっていたら書き換えず、理由を知らせる。
        bridge.committed.append("追記")
        controller.chooseDictationVariant("意思が固い。")
        assertEquals("はい。医師が固い。追記", bridge.committed.toString())
        assertTrue(bridge.message.isNotEmpty())
        controller.onDictationText("次。")
        controller.onFlickChar('あ')
        assertEquals(null, controller.uiState.value.dictationChunk)
    }

    @Test
    fun chosenGuessIsLearnedAndUnlearnedWhenRevoked() = runTest {
        val learned = mutableListOf<String>()
        val controller = ImeController(
            converter = KanaKanjiConverter(TrieDictionary.loadBundled()), scope = this,
            dictationVariants = { listOf("規模の設定") },
            dictationGuesses = { listOf("キーボードの設定", "規模の設定") },
            learnGuess = { raw, chosen, undo -> learned += "$raw→$chosen${if (undo) " 取消" else ""}" },
        )
        controller.editorBridge = DictationBridge()
        controller.onDictationText("きぼどの設定")
        controller.convertDictationChunk()
        testScheduler.advanceUntilIdle()
        // 変換候補にある文は、推測として重ねて出さない。
        assertEquals(listOf("キーボードの設定"), controller.uiState.value.dictationChunk?.guesses)

        controller.chooseDictationVariant("規模の設定")
        assertEquals(emptyList<String>(), learned)
        controller.chooseDictationVariant("キーボードの設定")
        controller.chooseDictationVariant("きぼどの設定")
        assertEquals(listOf("きぼどの設定→キーボードの設定", "きぼどの設定→キーボードの設定 取消"), learned)

        // 学習を禁じる入力欄では覚えない。
        learned.clear()
        controller.onStartInput(isPassword = false, isNumericOrAscii = false, allowLearning = false)
        controller.onDictationText("きぼどの設定")
        controller.convertDictationChunk()
        testScheduler.advanceUntilIdle()
        controller.chooseDictationVariant("キーボードの設定")
        assertEquals(emptyList<String>(), learned)
    }

    private class DictationBridge : ImeEditorBridge {
        val committed = StringBuilder()
        override fun setComposingText(text: String) {}
        override fun commitText(text: String) { committed.append(text) }
        override fun deleteBackward() {}
        override fun sendEnterAction() {}
        override fun getPrecedingContext(maxChars: Int) = committed.toString().takeLast(maxChars)
        override fun replacePrecedingText(deleteLength: Int, replacement: String): Boolean {
            committed.setLength(committed.length - deleteLength)
            committed.append(replacement)
            return true
        }
    }

    @Test
    fun manualRewriteWaitsForTapAndUsesCorrectedText() = runTest {
        val calls = mutableListOf<String>()
        val controller = ImeController(
            converter = KanaKanjiConverter(TrieDictionary.loadBundled()), scope = this,
            dictationVariants = { calls += "候補"; emptyList() },
            dictationSuspects = { calls += "検出"; emptyList() },
            rewriteDictation = { calls += it; "整形済み" },
        )
        controller.editorBridge = DictationBridge()
        controller.applySettings(KeyVoiceSettings(detectSuspects = false))
        controller.startDictationSession()
        controller.onDictationText("それ意外。")
        controller.finishDictationSession()
        testScheduler.advanceUntilIdle()
        assertEquals(true, controller.uiState.value.dictationChunk?.rewrite?.awaitingTap)
        controller.chooseDictationVariant("それ以外。")
        testScheduler.advanceUntilIdle()
        assertEquals(emptyList<String>(), calls)
        controller.openRewrite()
        controller.openRewrite()
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("それ以外。"), calls)
        assertEquals(true, controller.uiState.value.dictationChunk?.rewrite?.open)
    }

    @Test
    fun wholeDictationIsRewrittenOnlyWhenChosen() = runTest {
        val bridge = DictationBridge()
        val sources = mutableListOf<String>()
        val controller = ImeController(
            converter = KanaKanjiConverter(TrieDictionary.loadBundled()), scope = this,
            rewriteDictation = { sources += it; "整えた:$it" },
        )
        controller.editorBridge = bridge
        bridge.commitText("前の文。")
        controller.startDictationSession()
        controller.onDictationText("一つ目。")
        controller.onDictationText("二つ目。")
        controller.applySettings(KeyVoiceSettings(autoRewrite = true))
        controller.finishDictationSession()
        testScheduler.advanceUntilIdle()

        // 今回の音声入力だけが対象で、選ぶまでは本文を変えない。
        assertEquals(listOf("一つ目。二つ目。"), sources)
        assertEquals("前の文。一つ目。二つ目。", bridge.committed.toString())
        controller.openRewrite()
        controller.chooseRewrite("整えた:一つ目。二つ目。")
        assertEquals("前の文。整えた:一つ目。二つ目。", bridge.committed.toString())
        controller.openRewrite()
        controller.chooseRewrite("一つ目。二つ目。")
        assertEquals("前の文。一つ目。二つ目。", bridge.committed.toString())
    }

    @Test
    fun conversionCandidatesArePreparedBeforeRewriting() = runTest {
        val order = mutableListOf<String>()
        val controller = ImeController(
            converter = KanaKanjiConverter(TrieDictionary.loadBundled()), scope = this,
            dictationVariants = { order += "候補"; listOf("別の表記") },
            rewriteDictation = { order += "整形"; null },
        )
        controller.editorBridge = DictationBridge()
        controller.startDictationSession()
        controller.onDictationText("一つ目。")
        controller.applySettings(KeyVoiceSettings(autoRewrite = true))
        controller.finishDictationSession()
        controller.convertDictationChunk()
        testScheduler.advanceUntilIdle()

        // 途中で「変換」を押しても、候補を作り直さない。
        assertEquals(listOf("候補", "整形"), order)
        assertEquals(listOf("別の表記"), controller.uiState.value.dictationChunk?.variants)
    }

    @Test
    fun textTypedBetweenChunksIsNotRewritten() = runTest {
        val bridge = DictationBridge()
        val sources = mutableListOf<String>()
        val controller = ImeController(
            converter = KanaKanjiConverter(TrieDictionary.loadBundled()), scope = this,
            rewriteDictation = { sources += it; it },
        )
        controller.editorBridge = bridge
        controller.startDictationSession()
        controller.onDictationText("一つ目。")
        bridge.commitText("手入力")
        controller.onDictationText("二つ目。")
        controller.applySettings(KeyVoiceSettings(autoRewrite = true))
        controller.finishDictationSession()
        testScheduler.advanceUntilIdle()

        assertEquals(listOf("二つ目。"), sources)
        // 整えても変わらなければ、案は出さない。
        assertEquals(null, controller.uiState.value.dictationChunk?.rewrite)
    }

    @Test
    fun suspectedWordsAreRecheckedAfterReplacement() = runTest {
        val bridge = DictationBridge()
        val controller = ImeController(
            converter = KanaKanjiConverter(TrieDictionary.loadBundled()), scope = this,
            dictationSuspects = { if (it == "それ意外。") listOf(Suspect(2, 4, "以外")) else emptyList() },
        )
        controller.editorBridge = bridge
        controller.onDictationText("それ意外。")
        testScheduler.advanceUntilIdle()
        assertEquals(1, controller.uiState.value.dictationChunk?.suspects?.size)

        controller.chooseDictationVariant("それ以外。")
        testScheduler.advanceUntilIdle()
        assertEquals("それ以外。", bridge.committed.toString())
        assertEquals(emptyList<Suspect>(), controller.uiState.value.dictationChunk?.suspects)
    }

    @Test
    fun secondHearingIsMergedIntoTheSuspects() = runTest {
        val heard = mutableListOf<String>()
        val controller = ImeController(
            converter = KanaKanjiConverter(TrieDictionary.loadBundled()), scope = this,
            dictationSuspects = { listOf(Suspect(0, 2, "公演"), Suspect(3, 5, "落胎", sure = false)) },
            heardDifferently = { text, raw, _ ->
                heard += "$text/$raw"
                kotlinx.coroutines.delay(2000)
                listOf(Suspect(3, 5, "虐待"))
            },
        )
        controller.editorBridge = DictationBridge()
        controller.applySettings(KeyVoiceSettings(secondHearing = true))
        fun suspects() = controller.uiState.value.dictationChunk?.suspects?.map { it.replacement }

        controller.onDictationText("講演で落帯、", "講演で落帯")
        testScheduler.advanceTimeBy(1000)
        // 聞き直しを待たずに、文字だけで分かる分を出す。
        assertEquals(listOf("公演", "落胎"), suspects())
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("講演で落帯、/講演で落帯"), heard)
        assertEquals(listOf("公演", "虐待"), suspects())

        // 次の区切りに移ったら、前の聞き直しは反映しない。
        controller.onDictationText("一つ目の文", "一つ目の文")
        testScheduler.advanceTimeBy(1000)
        controller.onDictationText("二つ目の文", "二つ目の文")
        testScheduler.advanceTimeBy(1500)
        assertEquals(listOf("公演", "落胎"), suspects())
        testScheduler.advanceUntilIdle()

        // 誤変換の検出とは別に切り替えられる。
        heard.clear()
        controller.applySettings(KeyVoiceSettings())
        controller.onDictationText("三つ目の文")
        testScheduler.advanceUntilIdle()
        assertEquals(emptyList<String>(), heard)
        assertEquals(listOf("公演", "落胎"), suspects())
        controller.applySettings(KeyVoiceSettings(detectSuspects = false, secondHearing = true))
        controller.onDictationText("四つ目の文")
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("虐待"), suspects())
        controller.dismissDictationChunk()
        testScheduler.advanceUntilIdle()
    }

    /** 聞き直しの結果を [heard]（区切りの文 → 元の語と直し先）で返す。 */
    private fun hearing(
        scope: kotlinx.coroutines.CoroutineScope, bridge: ImeEditorBridge, converter: KanaKanjiConverter, heard: Map<String, Pair<String, String>>,
    ) = ImeController(
        converter = converter, scope = scope,
        heardDifferently = { text, raw, _ ->
            kotlinx.coroutines.delay(3000)
            heard[raw]?.takeIf { it.first in text }
                ?.let { (word, fixed) -> listOf(Suspect(text.indexOf(word), text.indexOf(word) + word.length, fixed)) }.orEmpty()
        },
    ).also {
        it.editorBridge = bridge
        it.applySettings(KeyVoiceSettings(detectSuspects = false, secondHearing = true))
        it.startDictationSession()
    }

    @Test
    fun earlierChunksAreFixedInOrderAfterSpeaking() = runTest {
        val bridge = DictationBridge()
        val converter = KanaKanjiConverter(TrieDictionary.loadBundled())
        val c = hearing(this, bridge, converter, mapOf(
            "育児放棄から落帯、" to ("落帯" to "虐待"), "主装の肖像画、" to ("主装" to "内閣総理大臣"), "航海的に使う。" to ("航海" to "効果")))
        fun phrase() = c.uiState.value.dictationChunk?.phrase
        c.onDictationText("育児放棄から落帯、")
        c.onDictationText("主装の肖像画、")
        testScheduler.advanceTimeBy(5000)
        c.onDictationText("航海的に使う。")
        testScheduler.advanceTimeBy(1000)
        // 話している間は、前の区切りの直し先が見つかっても移らない。
        assertEquals("使う", phrase()!!.options.first())

        c.finishDictationSession()
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("落帯", "虐待"), phrase()!!.options.take(2))
        // 直すと次の怪しい語へ移る。文字数が変わっても、後ろの位置はずれない。
        c.chooseDictationPhrase("虐待")
        testScheduler.advanceUntilIdle()
        assertEquals("育児放棄から虐待、主装の肖像画、航海的に使う。", bridge.committed.toString())
        val second = phrase()!!.options
        assertTrue(second.toString(), second[0].startsWith("主装") && second[1].startsWith("内閣総理大臣"))
        c.chooseDictationPhrase(second[1])
        testScheduler.advanceUntilIdle()
        assertEquals("育児放棄から虐待、内閣総理大臣の肖像画、航海的に使う。", bridge.committed.toString())
        val third = phrase()!!.options
        assertTrue(third.toString(), third[0].startsWith("航海") && third[1].startsWith("効果"))
        c.chooseDictationPhrase(third[1])
        testScheduler.advanceUntilIdle()
        assertEquals("育児放棄から虐待、内閣総理大臣の肖像画、効果的に使う。", bridge.committed.toString())
        assertEquals("効果的に使う。", c.uiState.value.dictationChunk?.text)
        // 元の語とは読みが違うので、読みの変換としては覚えない。
        assertEquals(emptyList<Any>(), converter.dictionary.exportUserHistory())
    }

    @Test
    fun reheardWordIsNeverLearnedOrDeletedUnderTheWrongReading() = runTest {
        val bridge = DictationBridge()
        val converter = KanaKanjiConverter(TrieDictionary.loadBundled())
        val c = hearing(this, bridge, converter, mapOf("会社の落帯。" to ("落帯" to "虐待")))
        fun phrase() = c.uiState.value.dictationChunk!!.phrase!!
        fun learned() = converter.dictionary.exportUserHistory().map { it.second }
        c.onDictationText("会社の落帯。")
        c.finishDictationSession()
        testScheduler.advanceUntilIdle()
        assertEquals(setOf("虐待"), phrase().heard)
        // 選ぶ、戻す、選び直す。どの順でも、元の語の読みでは覚えない。
        for (word in listOf("虐待", "落帯", "虐待")) {
            c.chooseDictationPhrase(word)
            testScheduler.advanceUntilIdle()
            assertEquals("会社の$word。", bridge.committed.toString())
            assertTrue(learned().toString(), "虐待" !in learned())
        }
        // 長押しの削除の対象にもしない。
        c.deleteCandidate(phrase().candidate("虐待"))
        assertTrue(!converter.dictionary.hasHidden)
        // 読みの合う候補は、今までどおり覚える。
        val same = phrase().options.first { it !in phrase().heard && it != "落帯" }
        c.chooseDictationPhrase(same)
        testScheduler.advanceUntilIdle()
        assertEquals(1, learned().count { it == same })
    }

    @Test
    fun deletedOptionDoesNotComeBackFromTheFixes() = runTest {
        val converter = KanaKanjiConverter(TrieDictionary.loadBundled())
        val c = ImeController(
            converter = converter, scope = this,
            dictationSuspects = { listOf(Suspect(0, 2, "以外")) },
            heardDifferently = { _, _, _ -> kotlinx.coroutines.delay(3000); listOf(Suspect(3, 5, "虐待", sure = false)) },
        )
        c.editorBridge = DictationBridge()
        c.applySettings(KeyVoiceSettings(secondHearing = true))
        c.onDictationText("意外、落帯。")
        testScheduler.advanceTimeBy(1000)
        val phrase = c.uiState.value.dictationChunk!!.phrase!!
        assertEquals(listOf("意外", "以外"), phrase.options.take(2))
        c.deleteCandidate(phrase.candidate("以外"))
        testScheduler.advanceUntilIdle()
        val chunk = c.uiState.value.dictationChunk!!
        assertTrue(chunk.phrase.toString(), "以外" !in chunk.phrase!!.options)
        assertEquals(listOf("虐待"), chunk.suspects.map { it.replacement })
    }

    @Test
    fun keepingAWordSkipsItAndDoesNotSuggestItAgain() = runTest {
        val bridge = DictationBridge()
        val c = hearing(this, bridge, KanaKanjiConverter(TrieDictionary.loadBundled()),
            mapOf("落帯の話、" to ("落帯" to "虐待"), "主装の絵。" to ("主装" to "首相")))
        fun phrase() = c.uiState.value.dictationChunk?.phrase
        c.onDictationText("落帯の話、")
        c.onDictationText("主装の絵。")
        c.finishDictationSession()
        testScheduler.advanceUntilIdle()
        val first = phrase()!!.options.first()
        assertTrue(first, first.startsWith("落帯"))
        c.chooseDictationPhrase(first)
        testScheduler.advanceUntilIdle()
        assertTrue(phrase()!!.options.first().startsWith("主装"))
        c.chooseDictationPhrase(phrase()!!.options.first())
        testScheduler.advanceUntilIdle()
        // どちらもそのままにしたので、勧める語は残らない。
        assertEquals("落帯の話、主装の絵。", bridge.committed.toString())
        assertEquals(emptyList<Suspect>(), c.uiState.value.dictationChunk?.suspects)
    }

    @Test
    fun editsWhileListeningDoNotShiftTheFix() = runTest {
        val bridge = DictationBridge()
        val c = hearing(this, bridge, KanaKanjiConverter(TrieDictionary.loadBundled()),
            mapOf("資料の落帯、" to ("落帯" to "虐待")))
        c.onDictationText("会社に行きました。")
        c.onDictationText("資料の落帯、")
        c.onDictationText("終わり。")
        testScheduler.advanceTimeBy(500)
        // 聞き直しを待つ間に、前の区切りと、聞き直している区切りの両方で文字数を変える。
        assertTrue(c.onTapDictation("会社に行きました。資料の落帯、終わり。".length))
        testScheduler.advanceTimeBy(100)
        c.chooseDictationPhrase("カンパニーに")
        assertTrue(c.onTapDictation("資料の落帯、終わり。".length))
        testScheduler.advanceTimeBy(100)
        c.chooseDictationPhrase("マテリアルの")
        c.finishDictationSession()
        testScheduler.advanceUntilIdle()
        assertEquals("カンパニーに行きました。マテリアルの落帯、終わり。", bridge.committed.toString())
        assertTrue(c.onTapDictation("落帯、終わり。".length))
        testScheduler.advanceUntilIdle()
        assertEquals(listOf("落帯", "虐待"), c.uiState.value.dictationChunk!!.phrase!!.options.take(2))
        c.chooseDictationPhrase("虐待")
        testScheduler.advanceUntilIdle()
        assertEquals("カンパニーに行きました。マテリアルの虐待、終わり。", bridge.committed.toString())
    }

    @Test
    fun typingInBetweenDropsTheOldFixes() = runTest {
        val bridge = DictationBridge()
        val c = hearing(this, bridge, KanaKanjiConverter(TrieDictionary.loadBundled()), mapOf("落帯の話、" to ("落帯" to "虐待")))
        c.onDictationText("落帯の話、")
        c.dismissDictationChunk()
        bridge.committed.append("手で打った文。")
        c.onDictationText("続きの文。")
        c.finishDictationSession()
        testScheduler.advanceUntilIdle()
        assertTrue(c.uiState.value.dictationChunk!!.phrase!!.options.none { "虐待" in it })
        assertEquals("落帯の話、手で打った文。続きの文。", bridge.committed.toString())
    }

    @Test
    fun romajiCandidateFollowsDeletedKana() = runTest {
        val controller = ImeController(converter = KanaKanjiConverter(TrieDictionary.loadBundled()), scope = this)
        controller.editorBridge = FakeBridge()
        controller.applySettings(KeyVoiceSettings())
        controller.setLayoutMode(KeyboardLayoutMode.QWERTY_JP)
        fun texts() = controller.uiState.value.candidates.map { it.text }

        "kaki".forEach(controller::onQwertyChar)
        controller.onBackspace()
        "ku".forEach(controller::onQwertyChar)
        assertEquals("かく", controller.uiState.value.composingKana)
        assertTrue("kaku" in texts())

        // 小書きだけを消すとローマ字とは対応しなくなるので、ローマ字の候補を出さない。
        controller.discardComposition()
        "sha".forEach(controller::onQwertyChar)
        controller.onBackspace()
        "ka".forEach(controller::onQwertyChar)
        assertEquals("しか", controller.uiState.value.composingKana)
        assertTrue(texts().toString(), texts().none { it.any { ch -> ch in 'a'..'z' } })
    }

    @Test
    fun committedBracketPairPutsCursorInside() = runTest {
        val bridge = FakeBridge()
        val controller = ImeController(converter = KanaKanjiConverter(TrieDictionary.loadBundled()), scope = this)
        controller.editorBridge = bridge

        "かっこ".forEach { controller.onFlickChar(it) }
        val pair = controller.uiState.value.candidates.first { it.text == "「」" }
        controller.onSelectCandidate(pair)

        assertEquals("「」", bridge.committed.toString())
        assertEquals(-1, bridge.cursorMoves)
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
    fun liveConversionReplacesComposingInRealTimeAndKeepsPunctuationEditable() = runTest {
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

        controller.onDirectText("。")
        assertEquals("にほんご。", controller.uiState.value.composingKana)
        assertTrue(bridge.composing.endsWith("。"))
        assertTrue(bridge.committed.isEmpty())
        controller.onBackspace()
        assertEquals("日本語", bridge.composing)
        controller.setLayoutMode(KeyboardLayoutMode.NUMPAD)
        "1@「」？！…".forEach { controller.onDirectText(it.toString()) }
        controller.setLayoutMode(KeyboardLayoutMode.FLICK_12KEY)
        assertEquals("にほんご1@「」？！…", controller.uiState.value.composingKana)
        assertTrue(bridge.committed.isEmpty())
        controller.onEnter()
        assertTrue(bridge.committed.endsWith("1@「」？！…"))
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
        controller.updateCapabilities(zenzReady = true)
        controller.setLayoutMode(KeyboardLayoutMode.QWERTY_JP)

        "nihongo".forEach { controller.onQwertyChar(it) }
        // zenz の結果が届いても、テキスト欄は通常の変換のまま。候補には後ろへ足す。
        advanceTimeBy(120)
        assertEquals("日本語", bridge.composing)
        assertEquals(4, controller.uiState.value.candidates.indexOfFirst { it.text == "日本語ライブAI" })

        // Space で次の候補へサイクル切替
        val beforeSpace = bridge.composing
        controller.onSpace()
        assertTrue("Expected candidate to cycle on space", bridge.composing != beforeSpace)
    }

    @Test
    fun agreedAiCandidateBecomesFirstUnlessUserIsChoosing() = runTest {
        fun controller() = ImeController(
            converter = KanaKanjiConverter(TrieDictionary.loadBundled()), scope = this,
            zenzConvert = { reading, _ -> if (reading == "いえにはやくかえる") "家に早く帰る" else null },
        ).also {
            it.editorBridge = FakeBridge()
            it.applySettings(KeyVoiceSettings())
            it.updateCapabilities(zenzReady = true)
            "いえにはやくかえる".forEach(it::onFlickChar)
        }
        val waiting = controller()
        advanceTimeBy(300)
        assertEquals("家に早く帰る", waiting.uiState.value.candidates.first().text)

        // 結果が届く前に候補を選び始めたら、並びを変えない。
        val choosing = controller()
        choosing.onSpace()
        val before = choosing.uiState.value.candidates
        advanceTimeBy(300)
        assertEquals(before, choosing.uiState.value.candidates.take(before.size))
    }

    @Test
    fun longSentenceStaysEditableUntilManualCommit() = runTest {
        val converter = KanaKanjiConverter(TrieDictionary.loadBundled())
        val bridge = FakeBridge()
        val controller = ImeController(converter = converter, scope = this)
        controller.editorBridge = bridge
        controller.applySettings(KeyVoiceSettings(enableLiveConversion = true))

        val reading = "きょうはてんきがいいので、あしたのかいぎのしりょうをかくにんしてこうえんにいきます。".repeat(2)
        reading.forEach {
            if (it in "、。") controller.onDirectText(it.toString()) else controller.onFlickChar(it)
            assertTrue(bridge.committed.isEmpty())
        }
        assertEquals(reading, controller.uiState.value.composingKana)
        repeat(reading.length - 1) { controller.onBackspace() }
        assertEquals("き", bridge.composing)
        assertTrue(bridge.committed.isEmpty())
        controller.onFlickChar('た')
        val displayed = bridge.composing
        controller.onEnter()
        assertEquals(displayed, bridge.committed.toString())
        assertTrue(bridge.composing.isEmpty())
    }

    @Test
    fun normalConversionCyclesCandidatesOnSpaceAndCancelsOnBackspace() = runTest {
        val converter = KanaKanjiConverter(TrieDictionary.loadBundled())
        val bridge = FakeBridge()
        val controller = ImeController(converter = converter, scope = this)
        controller.editorBridge = bridge
        // デフォルト（ライブ変換オフ）で通常変換が邪魔されないこと
        controller.applySettings(KeyVoiceSettings())

        "かんじ".forEach { controller.onFlickChar(it) }
        assertEquals("かんじ", bridge.composing)
        assertEquals(false, controller.uiState.value.isCandidateCycling)

        val (first, second) = controller.uiState.value.candidates.map { it.text }
        assertEquals(setOf("漢字", "感じ"), setOf(first, second))

        // 1回目の Space で1位候補をプレビュー（即確定しない）
        controller.onSpace()
        assertEquals("", bridge.committed.toString())
        assertEquals(first, bridge.composing)
        assertEquals(true, controller.uiState.value.isCandidateCycling)

        // 2回目の Space で次候補へサイクル
        controller.onSpace()
        assertEquals(second, bridge.composing)

        // Backspace で変換サイクルを解除してひらがな読みへ戻す
        controller.onBackspace()
        assertEquals("かんじ", bridge.composing)
        assertEquals(false, controller.uiState.value.isCandidateCycling)

        // もう一度 Space -> Enter で明示確定
        controller.onSpace()
        controller.onEnter()
        assertEquals(first, bridge.committed.toString())
    }

    @Test
    fun liveConversionImplicitCommitDoesNotPolluteUserHistory() = runTest {
        val converter = KanaKanjiConverter(TrieDictionary.loadBundled())
        val bridge = FakeBridge()
        val controller = ImeController(converter = converter, scope = this)
        controller.editorBridge = bridge
        controller.applySettings(KeyVoiceSettings(enableLiveConversion = true))

        "にほんご".forEach { controller.onFlickChar(it) }
        controller.onEnter()
        assertEquals("日本語", bridge.committed.toString())
        assertTrue(
            "Implicit live commit should not pollute user history",
            converter.dictionary.exportUserHistory().isEmpty(),
        )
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
        controller.updateCapabilities(zenzReady = true)
        controller.onStartInput(isPassword = true, isNumericOrAscii = false)

        "abc".forEach { controller.onQwertyChar(it) }
        advanceTimeBy(300)

        assertEquals("abc", bridge.committed.toString())
        assertTrue("LLM must not be called in password field", !llmCalled)
    }

    @Test
    fun englishSwipeCommitsWordAutoSpacesAndReplacesOnCandidateSelection() = runTest {
        val converter = KanaKanjiConverter(TrieDictionary.loadBundled())
        val bridge = FakeBridge()
        val controller = ImeController(converter = converter, scope = this)
        controller.editorBridge = bridge
        controller.applySettings(KeyVoiceSettings(enableEnglishSwipe = true))
        controller.setLayoutMode(KeyboardLayoutMode.QWERTY_EN)

        fun pathFor(word: String): List<SwipePoint> {
            val centers = EnglishSwipeDecoder.DEFAULT_KEY_CENTERS
            val out = mutableListOf<SwipePoint>()
            for (ch in word) {
                val target = centers.getValue(ch)
                if (out.isNotEmpty()) {
                    val prev = out.last()
                    for (k in 1..3) {
                        val t = k / 3f
                        out.add(SwipePoint(prev.x + (target.x - prev.x) * t, prev.y + (target.y - prev.y) * t))
                    }
                } else {
                    out.add(target)
                }
            }
            return out
        }

        // Shift オンで先頭大文字化
        controller.toggleShift()
        controller.onEnglishSwipe(pathFor("hello"))
        assertEquals("Hello", bridge.committed.toString())
        assertTrue(controller.uiState.value.candidates.isNotEmpty())

        // 2語目は自動でスペース挿入
        controller.onEnglishSwipe(pathFor("world"))
        assertEquals("Hello world", bridge.committed.toString())

        // 代替候補タップで直前のスワイプ単語を差し替え
        val alt = controller.uiState.value.candidates.getOrNull(1)
        if (alt != null) {
            controller.onSelectCandidate(alt)
            assertEquals("Hello ${alt.text}", bridge.committed.toString())
        }

        // スワイプ直後の Backspace は直前のスワイプ単語＋自動スペースをまとめて戻す
        controller.onBackspace()
        assertEquals("Hello", bridge.committed.toString())
    }

    @Test
    fun zenzReceivesCleanPrecedingContextWithoutComposingTextAndMergesMultipleCandidates() = runTest {
        val converter = KanaKanjiConverter(TrieDictionary.loadBundled())
        val bridge = object : ImeEditorBridge {
            var composing: String = ""
            val committed = StringBuilder("明日の")
            override fun setComposingText(text: String) { composing = text }
            override fun commitText(text: String) { committed.append(text); composing = "" }
            override fun deleteBackward() {}
            override fun sendEnterAction() {}
            // 実機 Android と同様に未確定テキストを末尾に含めて返す
            override fun getPrecedingContext(maxChars: Int): String = (committed.toString() + composing).takeLast(maxChars)
        }
        var receivedLeftContext: String? = null
        val controller = ImeController(
            converter = converter,
            scope = this,
            zenzConvertCandidates = { reading, leftCtx ->
                receivedLeftContext = leftCtx
                if (reading == "かいぎ") listOf("会議", "かいぎ", "懐疑", "開議") else emptyList()
            },
        )
        controller.editorBridge = bridge
        controller.applySettings(KeyVoiceSettings(enableLiveConversion = true))
        controller.updateCapabilities(zenzReady = true)

        "かいぎ".forEach { controller.onFlickChar(it) }
        advanceTimeBy(120)

        assertEquals("明日の", receivedLeftContext)
        val llmTexts = controller.uiState.value.candidates
            .filter { it.source == CandidateSource.LOCAL_LLM }
            .map { it.text }
        val texts = controller.uiState.value.candidates.map { it.text }
        assertTrue("Expected all LLM candidates, got $texts", texts.containsAll(listOf("会議", "懐疑", "開議")))
        assertEquals("会議", texts.first())
        assertEquals("duplicates must be merged", texts.distinct(), texts)
        assertTrue("Redundant raw hiragana must not be tagged as LOCAL_LLM: $llmTexts", "かいぎ" !in llmTexts)
    }

    @Test
    fun typedGuessAppearsAfterPauseAndLearnsTheFixedReading() = runTest {
        val converter = KanaKanjiConverter(TrieDictionary.loadBundled())
        val asked = mutableListOf<String>()
        val controller = ImeController(
            converter = converter,
            scope = this,
            typedGuesses = { reading, _ -> asked += reading; listOf("おんせいへんかん" to "音声変換") },
        )
        val bridge = FakeBridge()
        controller.editorBridge = bridge
        controller.applySettings(KeyVoiceSettings())
        controller.updateCapabilities(zenzReady = true)

        "おぬせいへんかぬ".forEach { controller.onFlickChar(it); advanceTimeBy(300) }
        assertTrue("打っている間は推測しない: $asked", asked.isEmpty())
        val before = controller.uiState.value.candidates.map { it.text }
        advanceTimeBy(1000)

        val candidates = controller.uiState.value.candidates
        val guess = candidates.single { it.source == CandidateSource.GUESS }
        assertEquals(listOf("おぬせいへんかぬ"), asked)
        assertEquals("先頭の候補は動かさない", before.first(), candidates.first().text)
        assertEquals(guess, candidates[1])
        assertEquals("もしかして", guess.badge)

        controller.onSelectCandidate(guess)
        assertEquals("音声変換", bridge.committed.toString())
        assertTrue(converter.dictionary.userBoost("おんせいへんかん", "音声変換") > 0)
        assertEquals(0, converter.dictionary.userBoost("おぬせいへんかぬ", "音声変換"))
    }

    @Test
    fun typedGuessIsNotAskedOutsideFlickOrWhenTurnedOff() = runTest {
        for ((layout, fuzzy) in listOf(KeyboardLayoutMode.QWERTY_JP to true, KeyboardLayoutMode.FLICK_12KEY to false)) {
            var asked = false
            val controller = ImeController(
                converter = KanaKanjiConverter(TrieDictionary.loadBundled()),
                scope = this,
                typedGuesses = { _, _ -> asked = true; emptyList() },
            )
            controller.editorBridge = FakeBridge()
            controller.applySettings(KeyVoiceSettings(enableFuzzyTyping = fuzzy))
            controller.updateCapabilities(zenzReady = true)
            controller.setLayoutMode(layout)
            "おぬせいへんかぬ".forEach { controller.onFlickChar(it) }
            advanceTimeBy(2000)
            assertTrue("$layout $fuzzy", !asked)
        }
    }

    @Test
    fun selectionReconvertGeneratesLlmCandidatesOnlyOnExplicitTriggerAndSupportsUndo() = runTest {
        val converter = KanaKanjiConverter(TrieDictionary.loadBundled())
        val bridge = FakeBridge()
        var llmCalls = 0
        val controller = ImeController(
            converter = converter,
            scope = this,
            reconvertSelectionLlm = { selected, left, right ->
                llmCalls++
                if (selected == "意外" && left.endsWith("それ") && right.startsWith("の方法")) {
                    listOf("以外", "いがい")
                } else {
                    emptyList()
                }
            },
        )
        controller.editorBridge = bridge

        // 漢字の範囲選択だけでは LFM を勝手に起動しない（コピペ時の負荷防止）
        controller.onEditorSelectionChanged(
            selectedText = "意外",
            leftContext = "それ",
            rightContext = "の方法も検討したい",
        )
        advanceTimeBy(300)
        assertEquals(0, llmCalls)

        // ユーザーが「AI再変換」を明示タップしたときのみ LLM 候補を生成
        controller.triggerSelectionLlmReconvert()
        advanceTimeBy(200)
        assertEquals(1, llmCalls)

        val reconvert = controller.uiState.value.selectionReconvert
        assertTrue("Expected LLM reconversion candidates", reconvert != null && reconvert.candidates.any { it.text == "以外" && it.source == CandidateSource.LOCAL_LLM })

        // 候補「以外」をタップして置換 -> Undo で元へ戻せる
        val cand = reconvert!!.candidates.first { it.text == "以外" }
        controller.onSelectReconvertCandidate(cand)
        assertEquals("以外", bridge.committed.toString())
        assertEquals("意外", controller.uiState.value.selectionReconvert?.undoOriginal)

        controller.undoLastSelectionReconvert()
        assertEquals("意外", bridge.committed.toString())
        assertEquals(null, controller.uiState.value.selectionReconvert)
    }

    @Test
    fun japanese12KeySwipeProducesCandidatesAndIntegratesLiveConversion() = runTest {
        val converter = KanaKanjiConverter(TrieDictionary.loadBundled())
        val bridge = FakeBridge()
        val controller = ImeController(converter = converter, scope = this)
        controller.editorBridge = bridge
        controller.applySettings(KeyVoiceSettings(enableLiveConversion = true, enableJapaneseSwipe = true))

        // ありがとう: あ(0) -> ら(8) -> か(1) -> た(3) -> あ(0)
        val centers = Japanese12KeySwipeDecoder.DEFAULT_KEY_CENTERS
        val keys = listOf(0, 8, 1, 3, 0)
        val path = mutableListOf<SwipePoint>()
        for (k in keys) {
            val target = centers.getValue(k)
            if (path.isNotEmpty()) {
                val prev = path.last()
                for (step in 1..4) {
                    val t = step / 4f
                    path.add(SwipePoint(prev.x + (target.x - prev.x) * t, prev.y + (target.y - prev.y) * t))
                }
            } else {
                path.add(target)
            }
        }

        controller.onJapaneseSwipe(path, centers)
        assertTrue("Expected composing text from 12-key swipe", bridge.composing.isNotEmpty())
        assertTrue(
            "Expected ありがとう in candidates: ${controller.uiState.value.candidates}",
            controller.uiState.value.candidates.any { it.reading == "ありがとう" || it.text == "ありがとう" },
        )
    }

    private fun kotlinx.coroutines.test.TestScope.setup(live: Boolean): Pair<ImeController, FakeBridge> {
        val bridge = FakeBridge()
        val controller = ImeController(
            converter = KanaKanjiConverter(TrieDictionary.loadBundled()),
            scope = this,
            zenzConvert = { _, _ -> "日本" },
        )
        controller.editorBridge = bridge
        controller.applySettings(KeyVoiceSettings(enableLiveConversion = live))
        controller.updateCapabilities(zenzReady = true)
        controller.setLayoutMode(KeyboardLayoutMode.QWERTY_JP)
        return controller to bridge
    }

    @Test
    fun rejectsChangedTime() {
        assertEquals(null, com.keyvoice.ai.llm.SpeechTextPostProcessor.acceptSmartEdit("明日3時に集合", "明日13時に集合"))
    }

    @Test
    fun trailingNIsRenderedOnce() = runTest {
        val (controller, bridge) = setup(true)
        "nihon".forEach(controller::onQwertyChar)
        advanceTimeBy(200)
        val shown = bridge.composing
        controller.onEnter()
        assertEquals(bridge.committed.toString(), shown)
    }

    @Test
    fun latePredictionKeepsSelection() = runTest {
        val (controller, bridge) = setup(false)
        "nihongo".forEach(controller::onQwertyChar)
        controller.onSpace()
        advanceTimeBy(200)
        val state = controller.uiState.value
        assertEquals(bridge.composing, state.candidates[state.selectedCandidateIndex].text)
    }

    @Test
    fun candidateKeepsPendingConsonant() = runTest {
        val (controller, bridge) = setup(false)
        "nihong".forEach(controller::onQwertyChar)
        val candidate = controller.uiState.value.candidates.first()
        controller.onSelectCandidate(candidate)
        assertEquals(candidate.text + "g", bridge.committed.toString() + bridge.composing)
    }

    @Test
    fun undoRemovesWholeCompositionAndRedoRestoresIt() = runTest {
        val (c,b) = setup(false)
        "かな".forEach(c::onFlickChar)
        c.onDirectText("、")
        c.onMoveCursor(-1)
        c.onFlickChar('た')
        c.undo()
        assertEquals("", b.composing)
        assertTrue(!c.uiState.value.hasComposing)
        c.redo()
        assertEquals("かなた、", b.composing)
        assertEquals(3, c.composingRegion().second)
        assertTrue(b.committed.isEmpty())
    }

    @Test
    fun undoAllDeletionRestoresPreeditBeforeEarlierCommit() = runTest {
        for (range in listOf(false, true)) {
            val (c,b) = setup(false)
            c.onFlickChar('か')
            c.onEnter()
            c.onFlickChar('な')
            if (range) {
                c.onFlickChar('た')
                c.deleteRange(c.previewDelete(2))
            } else c.onBackspace()
            assertTrue(!c.uiState.value.hasComposing)
            c.undo()
            assertEquals("か", b.committed.toString())
            assertEquals(if (range) "なた" else "な", b.composing)
            c.undo()
            assertEquals("", b.composing)
        }
    }

    @Test
    fun cursorRoundTripPreservesWholeReading() = runTest {
        val (c,b) = setup(false)
        "にほんご".forEach(c::onFlickChar)
        c.onSpace()
        assertEquals("日本語", b.composing)
        c.onMoveCursor(1)
        assertEquals("にほんご", c.uiState.value.lookupReading)
        for (delta in listOf(-1, -1, 1, 1)) c.onMoveCursor(delta)
        assertEquals("日本語" to 3, c.composingRegion())
        c.onSpace()
        assertEquals("にほんご", c.uiState.value.lookupReading)
        assertTrue(c.uiState.value.candidates.any { it.text == "日本後" })
        assertTrue(b.committed.isEmpty())
    }

    @Test
    fun rangeDeletionUsesVisibleRomajiAndRejectsStalePreview() = runTest {
        for (live in listOf(false, true)) {
            val (c,b) = setup(live)
            c.onQwertyChar('n')
            assertEquals("n", c.previewDelete(1))
            c.deleteRange("ん")
            assertEquals("n" to 1, c.composingRegion())
            c.deleteRange("n")
            assertEquals("" to 0, c.composingRegion())
            assertEquals("", b.composing)
            c.undo()
            assertEquals("n", b.composing)
            c.onQwertyChar('a')
            assertEquals("な", b.composing)
        }
    }

    @Test
    fun manualSurfaceAndInteriorEdits() = runTest {
        for (live in listOf(false, true)) {
            val (c,b) = setup(live)
            c.setLayoutMode(KeyboardLayoutMode.FLICK_12KEY)
            "かな".forEach(c::onFlickChar)
            for (j in 0..c.uiState.value.candidates.size) {
                if (b.composing == "カナ") break
                c.onSpace()
            }
            assertEquals("カナ", b.composing)
            c.onDirectText("、")
            assertEquals("カナ、", b.composing)
            c.onBackspace()
            assertEquals("カナ", b.composing)
            c.onDirectText("、")
            c.onMoveCursor(-1)
            c.onFlickChar('だ')
            assertEquals("カナだ、", b.composing)
            assertTrue(b.committed.isEmpty())
            c.onEnter()
            assertEquals("カナだ、", b.committed.toString())
        }
    }

    @Test
    fun swipeAppendsAndBackspaceRemovesOnlyWord() = runTest {
        val (c,b) = setup(false)
        c.setLayoutMode(KeyboardLayoutMode.FLICK_12KEY)
        "かな".forEach(c::onFlickChar)
        val centers = Japanese12KeySwipeDecoder.DEFAULT_KEY_CENTERS
        val path = listOf(0, 8, 1, 3, 0).map { centers.getValue(it) }
        c.onJapaneseSwipe(path, centers)
        assertTrue(b.composing.startsWith("かな") && b.composing.length > 2)
        assertTrue(b.committed.isEmpty())
        c.onBackspace()
        assertEquals("かな", b.composing)
        c.onJapaneseSwipe(path, centers)
        c.onEnter()
        c.onBackspace()
        assertEquals("かな", b.committed.toString())
    }

    @Test
    fun backspaceAfterConversionDeletesOneCharacter() = runTest {
        val (c,b) = setup(false)
        "にほんご".forEach(c::onFlickChar)
        c.onSelectCandidate(c.uiState.value.candidates.first { it.text == "日本語" })
        c.onBackspace()
        assertEquals("日本", b.committed.toString())
        assertEquals("", b.composing)
        c.onBackspace()
        assertEquals("日", b.committed.toString())
    }

    @Test
    fun undoAfterConversionReturnsToComposition() = runTest {
        val (c,b) = setup(false)
        "にほんご".forEach(c::onFlickChar)
        c.onSelectCandidate(c.uiState.value.candidates.first { it.text == "日本語" })
        c.undo()
        assertEquals("にほんご", b.composing)
        assertEquals("", b.committed.toString())
        assertTrue(c.uiState.value.candidates.any { it.text == "日本語" })
        // もう一度取り消すと、未確定文ごと消える。
        c.undo()
        assertEquals("", b.composing)
        assertEquals("", b.committed.toString())
    }

    @Test
    fun layoutKeyReturnsToChosenKanaLayout() = runTest {
        val (c,_) = setup(false)
        fun layout() = c.uiState.value.layoutMode
        c.applySettings(KeyVoiceSettings(defaultLayout = KeyboardLayoutMode.QWERTY_JP))
        c.onStartInput(isPassword = false, isNumericOrAscii = false)
        for (middle in listOf(KeyboardLayoutMode.QWERTY_EN, KeyboardLayoutMode.NUMPAD)) {
            c.setLayoutMode(middle)
            c.cycleLayoutMode()
            assertEquals(KeyboardLayoutMode.QWERTY_JP, layout())
        }
        // 英字で始まる欄からも、既定のかな配列へ移る。
        c.onStartInput(isPassword = false, isNumericOrAscii = true)
        assertEquals(KeyboardLayoutMode.QWERTY_EN, layout())
        c.cycleLayoutMode()
        assertEquals(KeyboardLayoutMode.QWERTY_JP, layout())
        // メニューで12キーを選んだら、英字との往復も12キーになる。
        c.setLayoutMode(KeyboardLayoutMode.FLICK_12KEY)
        c.cycleLayoutMode()
        c.cycleLayoutMode()
        assertEquals(KeyboardLayoutMode.FLICK_12KEY, layout())
    }

    @Test
    fun deleteRangeKeepsUncommittedSuffix() = runTest {
        val (c,b) = setup(false)
        "おはようございます。".forEach(c::onFlickChar)
        c.onMoveCursor(-1)
        assertEquals("ございます", c.previewDelete(5))
        c.deleteRange("ございます")
        assertEquals("おはよう。", b.composing)
        c.onMoveCursor(-50)
        c.onBackspace()
        assertEquals("おはよう。", b.composing)
        assertTrue(b.committed.isEmpty())
    }

    @Test
    fun punctuationKeepsReadingEditable() = runTest {
        val bridge = FakeBridge()
        val controller = ImeController(converter = KanaKanjiConverter(TrieDictionary.loadBundled()), scope = this)
        controller.editorBridge = bridge
        controller.applySettings(KeyVoiceSettings(enableLiveConversion = false))
        "きょう".forEach(controller::onFlickChar)
        controller.onDirectText("、")
        controller.onFlickChar('は')
        assertEquals("きょう、は", bridge.composing)
        controller.onBackspace()
        controller.onBackspace()
        assertEquals("きょう", bridge.composing)
        assertTrue(bridge.committed.isEmpty())
    }

    @Test
    fun deleteRangeUsesPreloadedPrecedingWithoutExtraBridgeCalls() = runTest {
        val controller = ImeController(converter = KanaKanjiConverter(TrieDictionary.loadBundled()), scope = this)
        controller.editorBridge = object : ImeEditorBridge {
            override fun setComposingText(text: String) {}
            override fun commitText(text: String) {}
            override fun deleteBackward() {}
            override fun sendEnterAction() {}
            override fun selected(): String = error("extra selected IPC")
            override fun getPrecedingContext(maxChars: Int): String = error("extra preceding IPC")
            override fun replacePrecedingText(deleteLength: Int, replacement: String): Boolean = error("extra replace IPC")
        }
        assertEquals("世界", controller.previewDelete(2, preceding = "こんにちは世界", unselected = true))
        var deleted = 0
        controller.deleteRange(
            text = "世界",
            preceding = "世界",
            unselected = true,
            replaceCommitted = { deleted = it },
        )
        assertEquals(2, deleted)
    }

    @Test
    fun backgroundConversionShowsKanaFirstAndKeepsOnlyTheLatest() = runTest {
        val bridge = object : ImeEditorBridge by FakeBridge() {
            var composing = ""
            var queries = 0
            override fun compose(text: String, cursor: Int) { composing = text }
            override fun getPrecedingContext(maxChars: Int): String { queries++; return composing }
        }
        val controller = ImeController(KanaKanjiConverter(TrieDictionary.loadBundled()), this,
            convertContext = StandardTestDispatcher(testScheduler))
        controller.editorBridge = bridge

        "きょう".forEach(controller::onFlickChar)
        assertEquals("きょう", bridge.composing)
        assertTrue(controller.uiState.value.candidates.isEmpty())
        assertEquals("入力先への問い合わせは未確定文ごとに1回", 1, bridge.queries)

        testScheduler.advanceUntilIdle()
        assertTrue(controller.uiState.value.candidates.any { it.text == "今日" && it.reading == "きょう" })
        assertEquals("きょう", bridge.composing)
    }

    @Test
    fun operationsBeforeBackgroundConversionUseTheCurrentReading() = runTest {
        val bridge = FakeBridge()
        val controller = ImeController(KanaKanjiConverter(TrieDictionary.loadBundled()), this,
            convertContext = StandardTestDispatcher(testScheduler))
        controller.editorBridge = bridge

        // 変換が終わる前に変換キーを押しても、今の読みの候補を選ぶ。
        "きょう".forEach(controller::onFlickChar)
        controller.onSpace()
        assertEquals("今日", bridge.composing)
        controller.onEnter()
        assertEquals("今日", bridge.committed.toString())

        // 前の読みの候補を選んで、後から打った文字を消さない。
        "あさ".forEach(controller::onFlickChar)
        testScheduler.advanceUntilIdle()
        val old = controller.uiState.value.candidates.first { it.text == "朝" }
        controller.onFlickChar('か')
        controller.onSelectCandidate(old)
        assertEquals("今日", bridge.committed.toString())
        assertEquals("あさか", bridge.composing)
        controller.discardComposition()
        testScheduler.advanceUntilIdle()
        assertTrue("破棄した後に候補を出さない", controller.uiState.value.candidates.isEmpty())
    }

    @Test
    fun liveConversionDoesNotFallBackToKanaWhileConverting() = runTest {
        val bridge = FakeBridge()
        val controller = ImeController(KanaKanjiConverter(TrieDictionary.loadBundled()), this,
            convertContext = StandardTestDispatcher(testScheduler))
        controller.editorBridge = bridge
        controller.applySettings(KeyVoiceSettings(enableLiveConversion = true))

        "きょう".forEach(controller::onFlickChar)
        testScheduler.advanceUntilIdle()
        assertEquals("今日", bridge.composing)
        controller.onFlickChar('は')
        assertEquals("今日は", bridge.composing)
        controller.onEnter()
        assertEquals("今日は", bridge.committed.toString())
    }

    @Test
    fun aiConversionIsSkippedForReadingsItCannotFinish() = runTest {
        var calls = 0
        val controller = ImeController(KanaKanjiConverter(TrieDictionary.loadBundled()), this,
            zenzConvertCandidates = { _, _ -> calls++; emptyList() })
        controller.editorBridge = FakeBridge()
        controller.applySettings(KeyVoiceSettings(enableZenzLlm = true))
        controller.updateCapabilities(zenzReady = true)
        repeat(80) { controller.onFlickChar('あ') }
        testScheduler.advanceUntilIdle()
        assertEquals(1, calls)
        controller.onFlickChar('あ')
        testScheduler.advanceUntilIdle()
        assertEquals(1, calls)
    }

    @Test fun `tapping inside composing text offers candidates for that segment only`() = runTest {
        var shown = ""
        val bridge = object : ImeEditorBridge {
            override fun setComposingText(text: String) { shown = text }
            override fun compose(text: String, cursor: Int, marked: IntRange) { shown = text }
            override fun commitText(text: String) {}
            override fun deleteBackward() {}
            override fun sendEnterAction() {}
            override fun getPrecedingContext(maxChars: Int) = ""
        }
        val controller = ImeController(KanaKanjiConverter(TrieDictionary.loadBundled()), this)
        controller.editorBridge = bridge
        controller.applySettings(KeyVoiceSettings())
        "かいしゃにいきました".forEach(controller::onFlickChar)
        testScheduler.advanceUntilIdle()
        val before = shown

        controller.onTapComposing(0)
        val range = controller.uiState.value.tapped!!
        assertEquals(before, shown)
        assertTrue(range.last + 1 < before.length)
        val other = controller.uiState.value.candidates[1]
        controller.onSelectCandidate(other)

        assertEquals(other.text + before.substring(range.last + 1), shown)
        assertEquals(other.text.length, controller.uiState.value.tapped!!.last + 1)
    }

    @Test fun `tapping unconverted kana splits at the words of the best conversion`() = runTest {
        val controller = ImeController(KanaKanjiConverter(TrieDictionary.loadBundled()), this)
        controller.editorBridge = object : ImeEditorBridge {
            override fun setComposingText(text: String) {}
            override fun commitText(text: String) {}
            override fun deleteBackward() {}
            override fun sendEnterAction() {}
            override fun getPrecedingContext(maxChars: Int) = ""
        }
        controller.applySettings(KeyVoiceSettings())
        "いしゃにいきました".forEach(controller::onFlickChar)
        testScheduler.advanceUntilIdle()

        controller.onTapComposing(1)

        assertEquals(0..3, controller.uiState.value.tapped)
        controller.onTapComposing(6)
        assertEquals(4..8, controller.uiState.value.tapped)
    }

    private fun segmentSetup(scope: kotlinx.coroutines.CoroutineScope, context: kotlin.coroutines.CoroutineContext? = null): Pair<ImeController, FakeBridge> {
        val bridge = FakeBridge()
        val controller = ImeController(KanaKanjiConverter(TrieDictionary.loadBundled()), scope, convertContext = context)
        controller.editorBridge = object : ImeEditorBridge by bridge {
            override fun compose(text: String, cursor: Int) = bridge.setComposingText(text)
            override fun compose(text: String, cursor: Int, marked: IntRange) = bridge.setComposingText(text)
            override fun matchesLast(text: String) = bridge.committed.endsWith(text)
        }
        controller.applySettings(KeyVoiceSettings())
        return controller to bridge
    }

    @Test fun `tapping keeps the caret where it was touched`() = runTest {
        val (c, _) = segmentSetup(this)
        "かいしゃにいきました".forEach(c::onFlickChar)
        testScheduler.advanceUntilIdle()
        c.onSpace()
        c.onTapComposing(1)
        assertEquals(0..2, c.uiState.value.tapped)
        assertEquals(1, c.composingRegion().second)
        c.onSelectCandidate(c.uiState.value.candidates[1])
        assertEquals(c.uiState.value.tapped!!.last + 1, c.composingRegion().second)
    }

    @Test fun `tapping dictated text replaces only that phrase even in an earlier chunk`() = runTest {
        var returned = 0
        val bridge = object : ImeEditorBridge {
            val committed = StringBuilder()
            override fun setComposingText(text: String) {}
            override fun commitText(text: String) { committed.append(text) }
            override fun deleteBackward() { committed.setLength(committed.length - 1) }
            override fun sendEnterAction() {}
            override fun getPrecedingContext(maxChars: Int) = committed.toString().takeLast(maxChars)
            override fun returnCursor() { returned++ }
        }
        val c = ImeController(KanaKanjiConverter(TrieDictionary.loadBundled()), this)
        c.editorBridge = bridge
        c.startDictationSession()
        c.onDictationText("会社に行きました。")
        c.onDictationText("資料を見ました。")
        val all = bridge.committed.toString()
        assertTrue(!c.onTapDictation(all.length + 1))

        assertTrue(c.onTapDictation(all.length - 1))
        testScheduler.advanceUntilIdle()
        val first = c.uiState.value.dictationChunk!!.phrase!!
        assertEquals("会社に", first.options.first())
        // 文節を選んでいるだけなら、音声の続きは待たせない。
        assertTrue(!c.uiState.value.dictationChunk!!.isPanelOpen)
        c.chooseDictationPhrase(first.options[1])
        assertEquals(first.options[1] + "行きました。資料を見ました。", bridge.committed.toString())
        assertEquals("資料を見ました。", c.uiState.value.dictationChunk!!.text)
        assertTrue(returned > 0)

        assertTrue(c.onTapDictation("見ました。".length))
        testScheduler.advanceUntilIdle()
        val last = c.uiState.value.dictationChunk!!.phrase!!
        assertEquals("見ました", last.options.first())
        c.chooseDictationPhrase(last.options[1])
        assertTrue(bridge.committed.endsWith("資料を" + last.options[1] + "。"))
        assertEquals("資料を" + last.options[1] + "。", c.uiState.value.dictationChunk!!.text)
    }

    @Test fun `dictation selects the last phrase and arrow keys move it`() = runTest {
        var back = 0
        val bridge = object : ImeEditorBridge {
            val committed = StringBuilder()
            var moved = 0
            override fun setComposingText(text: String) {}
            override fun commitText(text: String) { committed.append(text) }
            override fun deleteBackward() { committed.setLength(committed.length - 1) }
            override fun sendEnterAction() {}
            override fun getPrecedingContext(maxChars: Int) = committed.toString().takeLast(maxChars)
            override fun returnCursor() { back = 0 }
            override fun parkCursor(back: Int) { setBack(back) }
            private fun setBack(value: Int) { back = value }
            override fun moveCursor(delta: Int) { moved += delta }
        }
        val c = ImeController(KanaKanjiConverter(TrieDictionary.loadBundled()), this)
        c.editorBridge = bridge
        fun phrase() = c.uiState.value.dictationChunk?.phrase
        c.startDictationSession()
        c.onDictationText("資料を見ました。")
        testScheduler.advanceUntilIdle()
        assertEquals("見ました", phrase()!!.options.first())
        assertEquals(0, back)

        c.onMoveCursor(-1)
        testScheduler.advanceUntilIdle()
        assertEquals("資料を", phrase()!!.options.first())
        assertEquals("見ました。".length, back)

        // 自分で選んだ文節は、続きの音声が入っても選んだままにする。
        c.onDictationText("送ります。")
        assertEquals("資料を", phrase()!!.options.first())
        assertEquals("見ました。送ります。".length, back)

        c.onMoveCursor(1)
        testScheduler.advanceUntilIdle()
        c.onMoveCursor(1)
        testScheduler.advanceUntilIdle()
        assertEquals("送ります", phrase()!!.options.first())
        // 末尾の文節から右へ出ると帯を閉じ、その次からはカーソルが動く。
        c.onMoveCursor(1)
        assertNull(c.uiState.value.dictationChunk)
        assertEquals(0, bridge.moved)
        c.onMoveCursor(-1)
        assertEquals(-1, bridge.moved)
    }

    @Test fun `arrow keys move the phrase while converting and leave at the end`() = runTest {
        val (c, b) = segmentSetup(this)
        "かいしゃにいきました".forEach(c::onFlickChar)
        testScheduler.advanceUntilIdle()
        c.onSpace()
        assertEquals("会社に行きました", b.composing)

        c.onMoveCursor(-1)
        assertEquals(3..7, c.uiState.value.tapped)
        c.onMoveCursor(-1)
        assertEquals(0..2, c.uiState.value.tapped)
        c.onMoveCursor(-1)
        assertEquals(0..2, c.uiState.value.tapped)
        c.onSpace()
        val changed = c.uiState.value.candidates[1].text
        assertEquals(changed + "行きました", b.composing)
        c.onMoveCursor(1)
        c.onMoveCursor(1)
        assertEquals(null, c.uiState.value.tapped)
        c.onFlickChar('。')
        assertEquals(changed + "行きました。", b.composing)
    }

    @Test fun `arrow keys still move by character before converting`() = runTest {
        val (c, _) = segmentSetup(this)
        "かいしゃに".forEach(c::onFlickChar)
        c.onMoveCursor(-1)
        assertEquals(null, c.uiState.value.tapped)
        assertEquals("かいしゃに" to 4, c.composingRegion())
    }

    @Test fun `restoring a selected phrase does not duplicate it`() = runTest {
        for (commit in listOf(true, false)) {
            val (c, b) = segmentSetup(this)
            "かいしゃにいきました".forEach(c::onFlickChar)
            testScheduler.advanceUntilIdle()
            c.onSpace()
            val before = b.composing
            c.onTapComposing(before.length)
            assertEquals(3..7, c.uiState.value.tapped)
            if (commit) { c.onEnter(); c.undo() } else { c.undo(); c.redo() }
            assertEquals(before, b.composing)
            assertEquals(3..7, c.uiState.value.tapped)
            c.onSelectCandidate(c.uiState.value.candidates.first())
            assertEquals(before, b.composing)
            assertEquals("", b.committed.toString())
            c.discardComposition()
        }
    }

    @Test fun `phrase candidates computed in the background are dropped by typing`() = runTest {
        val (c, b) = segmentSetup(this, StandardTestDispatcher(testScheduler))
        "かいしゃにいきました".forEach(c::onFlickChar)
        testScheduler.advanceUntilIdle()
        c.onTapComposing(0)
        c.onMoveCursor(-1)
        testScheduler.advanceUntilIdle()
        assertEquals(0..4, c.uiState.value.tapped)
        assertTrue(c.uiState.value.candidates.size > 1)

        c.discardComposition()
        "かいしゃにいきました".forEach(c::onFlickChar)
        testScheduler.advanceUntilIdle()
        c.onTapComposing(0)
        c.onFlickChar('。')
        testScheduler.advanceUntilIdle()
        assertEquals(null, c.uiState.value.tapped)
        assertEquals("。かいしゃにいきました", b.composing)
    }

    @Test fun `a chosen phrase is learned on commit and forgotten on undo`() = runTest {
        val bridge = FakeBridge()
        val converter = KanaKanjiConverter(TrieDictionary.loadBundled())
        var saved = 0
        val c = ImeController(converter, this, onPersistHistory = { saved++ })
        c.editorBridge = object : ImeEditorBridge by bridge {
            override fun matchesLast(text: String) = bridge.committed.endsWith(text)
        }
        "かいしゃにいきました".forEach(c::onFlickChar)
        c.onSpace()
        c.onMoveCursor(-1)
        val picked = c.uiState.value.candidates.first { it.text != it.reading }
        c.onSelectCandidate(picked)
        c.onEnter()
        testScheduler.advanceUntilIdle()
        fun learned() = converter.dictionary.exportUserHistory().any { it.first == picked.reading && it.second == picked.text }
        assertTrue(learned())
        assertEquals(1, saved)
        c.undo()
        assertTrue(!learned())
    }

    @Test fun `a converted sentence without segments is divided into phrases`() {
        val parts = phrases(JapaneseReader(), Segment("かいしゃにいきました", "会社に行きました"))
        assertEquals(listOf("会社に", "行きました"), parts.map { it.text })
        assertEquals(listOf("かいしゃに", "いきました"), parts.map { it.reading })
    }

    @Test fun `a held candidate is deleted from learning and the dictionary`() = runTest {
        val converter = KanaKanjiConverter(TrieDictionary.loadBundled())
        converter.learnSelection("ごへんかん", "ご変換")
        var saved = 0
        val c = ImeController(converter, this, onPersistHistory = { saved++ })
        c.editorBridge = FakeBridge()
        "ごへんかん".forEach(c::onFlickChar)
        testScheduler.advanceUntilIdle()
        val wrong = c.uiState.value.candidates.first()
        assertEquals("ご変換", wrong.text)
        c.deleteCandidate(wrong)
        testScheduler.advanceUntilIdle()
        assertEquals("誤変換", c.uiState.value.candidates.first().text)
        assertTrue(c.uiState.value.candidates.none { it.text == "ご変換" })
        assertTrue(converter.dictionary.exportUserHistory().isEmpty())
        assertEquals(1, saved)
        // かなの候補は消せない。
        val kana = c.uiState.value.candidates.first { it.text == "ごへんかん" }
        c.deleteCandidate(kana)
        assertTrue(c.uiState.value.candidates.any { it.text == "ごへんかん" })
        assertEquals("ごへんかん", c.uiState.value.composingKana)
    }
}
