package com.keyvoice.ime.ime

import com.keyvoice.ai.asr.VoiceSessionState
import com.keyvoice.converter.Candidate
import com.keyvoice.converter.CandidateSource
import com.keyvoice.converter.ConversionRequest
import com.keyvoice.converter.EnglishSwipeDecoder
import com.keyvoice.converter.Japanese12KeySwipeDecoder
import com.keyvoice.converter.JapaneseReader
import com.keyvoice.converter.KanaKanjiConverter
import com.keyvoice.converter.KanaUtils
import com.keyvoice.converter.SymbolCandidates
import com.keyvoice.converter.RomajiConverter
import com.keyvoice.converter.SwipePoint
import com.keyvoice.ime.data.KeyVoiceSettings
import com.keyvoice.ime.data.KeyboardLayoutMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/**
 * InputConnection とのやり取りを抽象化し、単体テストしやすくするためのコールバック群。
 */
interface ImeEditorBridge {
    fun setComposingText(text: String)
    fun compose(text: String, cursor: Int) = setComposingText(text)
    /** [marked] の範囲を目立たせて未確定文を表示する。 */
    fun compose(text: String, cursor: Int, marked: IntRange) = compose(text, cursor)
    fun visualOffset(text: String, offset: Int, direction: Int): Int? = null
    fun moveLine(direction: Int) {}
    fun matchesLast(text: String) = getPrecedingContext(text.length) == text
    fun forgetLast() {}
    /** タップで動いたカーソルを、最後に入力した位置へ戻す。 */
    fun returnCursor() {}
    /** カーソルを、最後に入力した位置から [back] 文字戻す。 */
    fun parkCursor(back: Int) {}
    fun recordDeletion(restore: () -> Unit) {}
    /** 直前の変更を取り消せたら true。 */
    fun undoEditor(): Boolean = false
    fun redoEditor() {}
    fun recordUndoneComposition(restore: () -> Unit) {}
    fun commitText(text: String)
    fun deleteBackward()
    fun sendEnterAction()
    fun getPrecedingContext(maxChars: Int = 32): String
    fun selectionMatches(expected: String): Boolean = true
    fun selected(): String = ""
    fun following(): String = ""
    fun moveCursor(delta: Int) {}
    /** カーソルの直前を置き換える。入力欄が受け付けなければ false。 */
    fun replacePrecedingText(deleteLength: Int, replacement: String): Boolean {
        repeat(deleteLength) { deleteBackward() }
        commitText(replacement)
        return true
    }
    fun notifyUser(message: String) {}
}

/**
 * KeyVoice の入力状態・通常変換（Space候補サイクル）・曖昧変換・任意ライブ変換・
 * 非同期ローカルLLM（zenz / LFM）候補マージを統括するコントローラ。
 */
class ImeController(
    private val converter: KanaKanjiConverter,
    private val scope: CoroutineScope,
    private val englishSwipeDecoder: EnglishSwipeDecoder = EnglishSwipeDecoder.loadBundled(),
    private val japaneseSwipeDecoder: Japanese12KeySwipeDecoder = Japanese12KeySwipeDecoder.fromDictionary(converter.dictionary),
    private val zenzConvert: suspend (reading: String, leftContext: String) -> String? = { _, _ -> null },
    private val zenzConvertCandidates: suspend (reading: String, leftContext: String) -> List<String> = { reading, leftCtx ->
        listOfNotNull(zenzConvert(reading, leftCtx))
    },
    private val typedGuesses: suspend (reading: String, leftContext: String) -> List<Pair<String, String>> = { _, _ -> emptyList() },
    private val reconvertSelectionLlm: suspend (selected: String, left: String, right: String) -> List<String> = { _, _, _ -> emptyList() },
    dictationVariants: suspend (String) -> List<String> = { emptyList() },
    dictationGuesses: suspend (String) -> List<String> = { emptyList() },
    learnGuess: (raw: String, chosen: String, undo: Boolean) -> Unit = { _, _, _ -> },
    dictationSuspects: suspend (String) -> List<Suspect> = { emptyList() },
    heardDifferently: suspend (text: String, raw: String, before: String) -> List<Suspect> = { _, _, _ -> emptyList() },
    rewriteDictation: suspend (String) -> String? = { null },
    private val onPersistHistory: suspend () -> Unit = {},
    /** かな漢字変換を実行する場所。null なら打鍵の処理の中で変換し終える。 */
    private val convertContext: CoroutineContext? = null,
    reader: () -> JapaneseReader = ::JapaneseReader,
) {
    private val _uiState = MutableStateFlow(ImeUiState())
    val uiState: StateFlow<ImeUiState> = _uiState.asStateFlow()

    var editorBridge: ImeEditorBridge? = null
    private val japaneseReader by lazy(reader)
    private var session = CompositionSession()
    private var beforeDeletion: Pair<CompositionSession, ImeUiState>? = null

    /** 続けて削除する前の未確定文を覚え、全部消えた後に1回で戻せるようにする。 */
    private fun rememberDeletion() {
        if (beforeDeletion == null && !_uiState.value.isPasswordField) beforeDeletion = savedComposition()
    }

    private fun savedComposition(): Pair<CompositionSession, ImeUiState> {
        settleConversion()
        return session.snapshot() to _uiState.value.copy(selectionReconvert = null)
    }

    internal fun composingRegion(): Pair<String, Int> {
        return session.region(_uiState.value.displayComposing)
    }

    /** 未確定中は塊ごと、確定後は直近の変更を取り消す。 */
    fun undo() {
        if (_uiState.value.isPasswordField) return
        val commit = lastCommit?.takeIf {
            !_uiState.value.hasComposing && restore?.swipe == false && editorBridge?.matchesLast(it.text) == true
        }
        val wasLearned = learned
        invalidateRecent()
        beforeDeletion = null
        if (!_uiState.value.hasComposing) {
            if (editorBridge?.undoEditor() != true || commit == null) return
            // 変換を確定した直後は、確定する前の未確定文へ戻す。
            if (wasLearned.isNotEmpty()) {
                wasLearned.forEach { converter.dictionary.undoLearning(it.reading, it.text) }
                scope.launch { onPersistHistory() }
            }
            restoreComposition(commit.before)
            return
        }
        val saved = savedComposition()
        clearComposingInternal()
        render("")
        editorBridge?.recordUndoneComposition { restoreComposition(saved) }
    }

    fun redo() {
        if (_uiState.value.isPasswordField || _uiState.value.hasComposing) return
        invalidateRecent()
        editorBridge?.redoEditor()
    }

    private fun finishDeletion() {
        if (_uiState.value.hasComposing) return
        val saved = beforeDeletion ?: return
        beforeDeletion = null
        editorBridge?.recordDeletion { restoreComposition(saved) }
    }

    private fun restoreComposition(saved: Pair<CompositionSession, ImeUiState>) {
        val (before, old) = saved
        dropTap()
        dropConversion()
        contextBefore = null
        llmJob?.cancel()
        beforeDeletion = null
        session = before.snapshot()
        _uiState.update {
            it.copy(composingKana = old.composingKana, pendingRomaji = old.pendingRomaji,
                rawRomajiBuffer = old.rawRomajiBuffer, candidates = old.candidates,
                liveConvertedText = old.liveConvertedText, isCandidateCycling = old.isCandidateCycling,
                userCycledCandidate = old.userCycledCandidate, selectedCandidateIndex = old.selectedCandidateIndex,
                hasSegments = before.hasContext, tapped = old.tapped, isLlmThinking = false)
        }
        // 文節の候補は、その文節を選んだ状態と組で戻す。
        old.tapped?.let(::renderMarked) ?: render(_uiState.value.displayComposing)
    }
    private var restore: Segment? = null
    /** 直前に変換を確定した本文 [text] と、確定する前の未確定文。 */
    private class LastCommit(val text: String, val before: Pair<CompositionSession, ImeUiState>)
    private var lastCommit: LastCommit? = null
    /** 直前の確定で覚えた語。 */
    private var learned = emptyList<Segment>()
    private var englishWord = ""
    private fun render(active: String) {
        val (text, offset) = session.region(active)
        editorBridge?.compose(text, offset)
    }

    /** 未確定文の [offset] 文字目がタップされた。その文節の候補を出す。 */
    fun onTapComposing(offset: Int) = selectComposing(offset, caret = offset)

    private fun selectComposing(offset: Int, caret: Int?) {
        if (_uiState.value.isPasswordField || !_uiState.value.hasComposing) return
        invalidateRecent()
        beforeDeletion = null
        settleConversion()
        // かなのままの文には、かな表記の候補の区切りを使わない。下で辞書の1位の区切りに分ける。
        _uiState.value.let { state ->
            if (state.displayComposing == state.composingKana + state.pendingRomaji) {
                _uiState.update { it.copy(candidates = emptyList()) }
            }
        }
        freeze(_uiState.value.displayComposing)
        selectSegment(offset, caret)
    }

    /** 変換中は、左右のキーで直す文節を移す。移したか、移す先がなければ true。 */
    private fun moveSegment(delta: Int): Boolean {
        val state = _uiState.value
        // 前の移動の計算中に押した分は捨てる。文字単位の移動に化けさせない。
        if (state.tapped == null && tapJob?.isActive == true) return true
        val range = state.tapped
        if (range == null) {
            if (!state.isCandidateCycling) return false
            val (text, cursor) = composingRegion()
            val offset = if (delta < 0) cursor - 1 else cursor
            if (offset !in text.indices) return true
            selectComposing(offset, caret = null)
            return true
        }
        beforeDeletion = null
        val offset = if (delta < 0) range.first - 1 else range.last + 1
        if (offset < 0) return true
        dropTap()
        if (offset < composingRegion().first.length) selectSegment(offset)
        // 最後の文節から右へ出たら、文節選びを終えて続きを打てるようにする。
        else {
            session.move(composingRegion().first.length)
            render("")
        }
        return true
    }

    /**
     * [offset] の文字を含む文節を選び、候補を出す。文末より後ろなら最後の文節にする。
     * タップしたときは、カーソルを触れた位置 [caret] に残す。
     */
    private fun selectSegment(offset: Int, caret: Int? = null) {
        val at = offset.coerceAtMost(composingRegion().first.length - 1)
        val part = session.partAt(at) ?: return
        if (part.divided) return showSegment(at, emptyList(), caret)
        caret?.let(session::move)
        render("")
        segmentWork({ divide(part) }) { showSegment(at, it, caret) }
    }

    private fun divide(part: Segment): List<Segment> {
        // 変換前のかなは、辞書の1位の区切りで分け、かなのまま残す。
        val kana = part.text == part.reading
        return converter.convert(ConversionRequest(part.reading, enableFuzzy = false))
            .firstOrNull { it.reading == part.reading && (if (kana) it.segments.size > 1 else it.text == part.text) }
            ?.segments.orEmpty().map { (reading, value) -> Segment(reading, if (kana) reading else value, divided = true) }
            .ifEmpty { if (kana) emptyList() else phrases(japaneseReader, part) }
    }

    private fun showSegment(offset: Int, smaller: List<Segment>, caret: Int?) {
        val (range, segment) = session.segmentAt(offset, smaller) ?: return
        session.substitute(range, segment)
        caret?.let(session::move)
        val current = Candidate(segment.text, segment.reading, 0, CandidateSource.CONVENTIONAL)
        _uiState.update { it.copy(tapped = range, candidates = listOf(current), selectedCandidateIndex = 0) }
        renderMarked(range)
        segmentWork({ converter.convert(ConversionRequest(segment.reading, enableFuzzy = false)) }) { found ->
            val texts = found.filter { it.reading == segment.reading }
            _uiState.update { it.copy(candidates = (listOf(current) + texts).distinctBy { c -> c.text }) }
        }
    }

    private fun renderMarked(range: IntRange) {
        val (text, cursor) = session.region("")
        editorBridge?.compose(text, cursor, range)
    }

    private fun chooseForTapped(range: IntRange, candidate: Candidate) {
        val segment = Segment(candidate.reading, candidate.text, divided = true, chosen = true)
        session.substitute(range, segment)
        val next = range.first until range.first + candidate.text.length
        val index = _uiState.value.candidates.indexOfFirst { it.text == candidate.text }.coerceAtLeast(0)
        _uiState.update { it.copy(tapped = next, selectedCandidateIndex = index) }
        renderMarked(next)
    }

    /** 文節選びの重い計算を [convertContext] で行う。途中で別の操作をしたら [dropTap] でやめる。 */
    private fun <T> segmentWork(work: () -> T, then: (T) -> Unit) {
        val context = convertContext ?: return then(work())
        tapJob = scope.launch { then(withContext(context) { work() }) }
    }

    private fun dropTap() {
        tapJob?.cancel()
        if (_uiState.value.tapped != null) _uiState.update { it.copy(tapped = null, candidates = emptyList()) }
    }

    private fun freeze(chosen: String? = null) {
        dropTap()
        settleConversion()
        val surface = chosen ?: _uiState.value.committedText
        llmJob?.cancel()
        val state = _uiState.value
        val parts = state.candidates.firstOrNull { it.text == surface }?.segments.orEmpty()
        session.freeze(state.lookupReading + state.trailing, surface, parts)
        if (SymbolCandidates.isBracketPair(surface)) session.move(session.prefix.length - 1)
        _uiState.update {
            it.copy(hasSegments = session.hasContext, composingKana = "", pendingRomaji = "",
                rawRomajiBuffer = "", liveConvertedText = "", candidates = emptyList(),
                isCandidateCycling = false, userCycledCandidate = false,
                isLlmThinking = false, selectedCandidateIndex = 0)
        }
    }

    fun invalidateRecent() {
        dismissDictationChunk()
        restore = null
        lastCommit = null
        learned = emptyList()
        englishWord = ""
        session.immediateSwipe = false
        clearSwipeState()
    }

    private var currentSettings: KeyVoiceSettings = KeyVoiceSettings()
    private var llmJob: Job? = null
    private var tapJob: Job? = null
    private val voice = VoiceInserts(_uiState, scope, dictationVariants, dictationSuspects, heardDifferently, { currentSettings },
        rewriteDictation, ::precedes, ::replacePrecedingExact, { editorBridge?.notifyUser(it) },
        dictationGuesses, learnGuess, ::dictationPhrase, { editorBridge?.returnCursor() },
        { editorBridge?.parkCursor(it) }) { reading, text ->
        if (_uiState.value.allowLearning && reading.length >= 2 && text != reading) {
            converter.learnSelection(reading, text)
            scope.launch { onPersistHistory() }
        }
    }
    private val selection = SelectionReconverter(
        _uiState, scope, converter, { editorBridge }, { currentSettings },
        zenzConvertCandidates, reconvertSelectionLlm, ::replacePrecedingExact, onPersistHistory,
    )
    private var lastSwipeInsertedLength: Int = 0
    private var lastSwipePrependedSpace: Boolean = false

    fun applySettings(settings: KeyVoiceSettings) {
        val panelChanged = currentSettings.screen != settings.screen
        val kanaLayout = settings.defaultLayout.takeIf { it.isKana && it != currentSettings.defaultLayout }
        currentSettings = settings
        _uiState.update { state ->
            state.copy(
                layoutMode = if (panelChanged && settings.separateScreens && !state.hasComposing &&
                    !state.isPasswordField && state.layoutMode != KeyboardLayoutMode.NUMPAD
                ) settings.defaultLayout else state.layoutMode,
                kanaLayout = kanaLayout ?: state.kanaLayout,
                wideLayoutMode = settings.wideLayout,
                landscapeKeysLeft = settings.landscapeKeysLeft,
                toolbar = settings.toolbar,
                flickDistanceDp = settings.flickDistanceDp,
                dialDiameter = settings.dialDiameter,
                dialOpacity = settings.dialOpacity,
                guideDelayMs = settings.guideDelayMs,
                repeatDelayMs = settings.repeatDelayMs,
                clipHistoryEnabled = settings.clipMinutes >= 0,
                dialDistance = settings.dialDistance,
                haptics = settings.hapticFeedback,
                keyboardHeightScale = settings.keyboardHeightScale,
                isLiveConversionEnabled = settings.enableLiveConversion && !state.isPasswordField,
                isEnglishSwipeEnabled = settings.enableEnglishSwipe && !state.isPasswordField,
                isJapaneseSwipeEnabled = settings.enableJapaneseSwipe && !state.isPasswordField,
            )
        }
    }

    fun updateCapabilities(zenzReady: Boolean) {
        _uiState.update { it.copy(zenzReady = zenzReady) }
    }

    fun updateScreenWidth(isWide: Boolean) {
        _uiState.update { it.copy(isWideScreen = isWide) }
    }

    fun setDictating(active: Boolean) {
        _uiState.update { it.copy(isDictating = active) }
    }

    fun updateVoiceState(voiceState: VoiceSessionState) {
        _uiState.update { it.copy(voiceState = voiceState) }
    }

    fun onStartInput(
        isPassword: Boolean,
        isNumericOrAscii: Boolean,
        isNumericOnly: Boolean = false,
        allowLearning: Boolean = true,
    ) {
        invalidateRecent()
        clearComposingInternal()
        dismissDictationChunk()
        clearSelectionReconvert()
        clearSwipeState()
        val initialLayout = when {
            isNumericOnly && !isPassword -> KeyboardLayoutMode.NUMPAD
            isPassword || isNumericOrAscii -> KeyboardLayoutMode.QWERTY_EN
            else -> currentSettings.defaultLayout
        }
        _uiState.update {
            it.copy(
                layoutMode = initialLayout,
                kanaLayout = currentSettings.defaultLayout.takeIf(KeyboardLayoutMode::isKana) ?: it.kanaLayout,
                inputSession = it.inputSession + 1,
                allowLearning = allowLearning && !isPassword,
                isPasswordField = isPassword,
                isLiveConversionEnabled = currentSettings.enableLiveConversion && !isPassword,
                isEnglishSwipeEnabled = currentSettings.enableEnglishSwipe && !isPassword,
                isJapaneseSwipeEnabled = currentSettings.enableJapaneseSwipe && !isPassword,
                shiftActive = false,
            )
        }
    }

    fun setLayoutMode(layout: KeyboardLayoutMode) {
        invalidateRecent()
        val state = _uiState.value
        if (state.hasComposing && layout == KeyboardLayoutMode.QWERTY_EN) {
            commitCurrentComposing(explicitCommit = false)
        }
        _uiState.update {
            it.copy(layoutMode = layout,
                kanaLayout = if (layout.isKana) layout else it.kanaLayout)
        }
    }

    fun cycleLayoutMode() {
        val state = _uiState.value
        setLayoutMode(if (state.layoutMode.isKana) KeyboardLayoutMode.QWERTY_EN else state.kanaLayout)
    }

    /** 未確定文を確定し、確定した文全体を返す。 */
    fun finishCompositionForEdit(): String {
        if (!_uiState.value.hasComposing) return ""
        settleConversion()
        val text = session.text(_uiState.value.committedText)
        commitCurrentComposing(explicitCommit = false)
        return text
    }

    fun onMoveCursor(delta: Int, vertical: Boolean = false) {
        if (delta == 0) return
        // 音声で入れた文は、変換中と同じように左右キーで文節を移る。
        if (!vertical && !_uiState.value.hasComposing && voice.movePhrase(delta)) return
        invalidateRecent()
        if (!_uiState.value.hasComposing) {
            if (vertical) editorBridge?.moveLine(delta) else editorBridge?.moveCursor(delta)
            return
        }
        if (!vertical && moveSegment(delta)) return
        val (text, current) = composingRegion()
        var offset = current
        if (vertical) offset = editorBridge?.visualOffset(text, current, delta) ?: lineTarget(text, current, delta)
        else repeat(kotlin.math.abs(delta)) { offset = text.step(offset, delta) }
        if (offset == current) return
        freeze(_uiState.value.displayComposing)
        session.move(offset)
        render("")
    }

    fun setEnterKey(key: EnterKey) {
        _uiState.update { it.copy(enterKey = key) }
    }

    fun toggleShift() {
        _uiState.update { it.copy(shiftActive = !it.shiftActive) }
    }

    /**
     * 12キーフリックからのかな文字入力。
     * 手動選択した表記を未確定文に残して次の文節を開始する。
     */
    fun onFlickChar(ch: Char) {
        beforeDeletion = null
        dismissDictationChunk()
        clearSelectionReconvert()
        var state = _uiState.value
        if (state.isPasswordField) {
            editorBridge?.commitText(ch.toString())
            return
        }
        restore = null
        if (state.isCandidateCycling || state.userCycledCandidate || session.swipe) {
            freeze()
            state = _uiState.value
        }
        val nextKana = state.lookupReading + state.trailing + ch
        updateComposingAndConvert(
            composingKana = nextKana,
            pendingRomaji = "",
            rawRomajiBuffer = "",
        )
    }

    /**
     * 「゛゜小」キーによる直前文字の濁点/半濁点/小書きトグル。
     */
    fun onCycleModifier() {
        invalidateRecent()
        val state = _uiState.value
        if (state.composingKana.isEmpty()) return
        val last = state.composingKana.last()
        val toggled = KanaUtils.cycleModifier(last) ?: return
        beforeDeletion = null
        val nextKana = state.composingKana.dropLast(1) + toggled
        updateComposingAndConvert(
            composingKana = nextKana,
            pendingRomaji = state.pendingRomaji,
            rawRomajiBuffer = state.rawRomajiBuffer,
        )
    }

    /**
     * QWERTY（ローマ字日本語 / 英数）からの文字入力。
     */
    fun onQwertyChar(ch: Char) {
        restore = null
        dismissDictationChunk()
        clearSelectionReconvert()
        clearSwipeState()
        var state = _uiState.value
        if (state.isPasswordField || state.layoutMode == KeyboardLayoutMode.QWERTY_EN || state.layoutMode == KeyboardLayoutMode.SYMBOLS) {
            val out = if (state.shiftActive && ch.isLetter()) ch.uppercaseChar() else ch
            editorBridge?.commitText(out.toString())
            if (state.shiftActive) {
                _uiState.update { it.copy(shiftActive = false) }
            }
            return
        }

        if (ch == ',' || ch == '.') {
            val punct = if (ch == ',') "、" else "。"
            onDirectText(punct)
            return
        }

        beforeDeletion = null
        if (state.isCandidateCycling || state.userCycledCandidate || session.swipe) {
            freeze()
            state = _uiState.value
        }

        val newRaw = state.rawRomajiBuffer + ch.lowercaseChar()
        val combinedPending = state.pendingRomaji + ch.lowercaseChar()
        val converted = RomajiConverter.convert(combinedPending, flushTrailingN = false)
        val nextKana = state.composingKana + converted.confirmedKana
        updateComposingAndConvert(
            composingKana = nextKana,
            pendingRomaji = converted.pendingRomaji,
            rawRomajiBuffer = newRaw,
        )
    }

    /**
     * 12キー日本語グライド（3キー以上を連続でなぞるスワイプ入力）をデコードし、
     * 変換候補バー（および非同期 zenz 変換）へ統合する。
     */
    fun onJapaneseSwipe(
        path: List<SwipePoint>,
        keyCenters: Map<Int, SwipePoint> = Japanese12KeySwipeDecoder.DEFAULT_KEY_CENTERS,
    ) {
        dismissDictationChunk()
        clearSelectionReconvert()
        val state = _uiState.value
        if (state.isPasswordField || !currentSettings.enableJapaneseSwipe || state.layoutMode != KeyboardLayoutMode.FLICK_12KEY) {
            return
        }
        val decoded = japaneseSwipeDecoder.decode(path, keyCenters, maxCandidates = 8)
            .filterNot { converter.dictionary.isHidden(it.reading, it.text) }
        if (decoded.isEmpty()) return

        beforeDeletion = null
        restore = null
        freeze()
        session.swipe = true
        session.immediateSwipe = true

        val top = decoded.first()
        val reading = top.reading
        val liveEnabled = isLiveModeActive(_uiState.value)
        val display = if (liveEnabled) top.text else reading
        render(display)

        val convCandidates = converter.convert(
            ConversionRequest(
                reading = reading,
                enableFuzzy = false,
                maxCandidates = 10,
            )
        )
        val merged = LinkedHashMap<String, Candidate>()
        for (c in decoded) merged.putIfAbsent(c.text, c)
        for (c in convCandidates) merged.putIfAbsent(c.text, c)
        val finalCandidates = merged.values.take(14)

        val selectedIdx = if (liveEnabled) {
            finalCandidates.indexOfFirst { it.text == display }.coerceAtLeast(0)
        } else {
            0
        }

        _uiState.update {
            it.copy(
                composingKana = reading,
                liveConvertedText = if (liveEnabled) display else "",
                selectedCandidateIndex = selectedIdx,
                isCandidateCycling = false,
                userCycledCandidate = false,
                pendingRomaji = "",
                rawRomajiBuffer = "",
                candidates = finalCandidates,
                isLlmThinking = false,
            )
        }

        scheduleLocalLlmConversion(reading)
    }

    /**
     * QWERTY 英字モードでのスワイプ（グライド）入力を確定し、代替候補を候補バーへ表示する。
     */
    fun onEnglishSwipe(
        path: List<SwipePoint>,
        keyCenters: Map<Char, SwipePoint> = EnglishSwipeDecoder.DEFAULT_KEY_CENTERS,
    ) {
        val state = _uiState.value
        if (state.isPasswordField || !currentSettings.enableEnglishSwipe || state.layoutMode != KeyboardLayoutMode.QWERTY_EN) {
            return
        }
        val decoded = englishSwipeDecoder.decode(path, keyCenters, maxCandidates = 6)
        if (decoded.isEmpty()) return

        val capitalize = state.shiftActive
        val formattedCandidates = decoded.map { cand ->
            val word = if (capitalize) cand.text.replaceFirstChar { it.uppercaseChar() } else cand.text
            cand.copy(text = word)
        }
        val topWord = formattedCandidates.first().text
        val preceding = editorBridge?.getPrecedingContext(1).orEmpty()
        val needSpace = preceding.isNotEmpty() && !preceding.last().isWhitespace() && preceding.last() !in "([{\"'"
        val commitStr = if (needSpace) " $topWord" else topWord
        editorBridge?.commitText(commitStr)
        restore = null
        englishWord = commitStr
        lastSwipeInsertedLength = topWord.length
        lastSwipePrependedSpace = needSpace

        _uiState.update {
            it.copy(
                shiftActive = false,
                candidates = formattedCandidates,
                selectedCandidateIndex = 0,
            )
        }
    }

    private fun clearSwipeState() {
        englishWord = ""
        if (lastSwipeInsertedLength > 0 || _uiState.value.candidates.any { it.reading == EnglishSwipeDecoder.SWIPE_READING_TAG }) {
            lastSwipeInsertedLength = 0
            lastSwipePrependedSpace = false
            if (!_uiState.value.hasComposing) {
                _uiState.update { it.copy(candidates = emptyList(), selectedCandidateIndex = 0) }
            }
        }
    }

    /**
     * 記号や数字は未確定の読みがあればその末尾に加える。
     */
    fun onDirectText(text: String) {
        if (text.isEmpty()) return
        dismissDictationChunk()
        clearSelectionReconvert()
        clearSwipeState()
        restore = null
        val current = _uiState.value
        beforeDeletion = null
        if (current.isCandidateCycling || current.userCycledCandidate || session.swipe) freeze()
        val state = _uiState.value
        // かな入力中の句読点は、単独でも未確定にして変換を通す。
        val composes = SymbolCandidates.isPunctuation(text) && !state.isPasswordField &&
            (state.layoutMode == KeyboardLayoutMode.FLICK_12KEY || state.layoutMode == KeyboardLayoutMode.QWERTY_JP)
        if ((state.hasComposing && !state.isPasswordField) || composes) {
            val tail = if (state.pendingRomaji == "n") "ん" else state.pendingRomaji
            updateComposingAndConvert(state.composingKana + tail + text, "", "")
            return
        }
        if (state.hasComposing) {
            commitCurrentComposing(explicitCommit = state.isCandidateCycling || state.userCycledCandidate)
        }
        editorBridge?.commitText(text)
    }

    private fun deletionSource(preceding: String? = null, unselected: Boolean = false): String {
        val state = _uiState.value
        if (state.isPasswordField) return ""
        if (preceding != null) {
            return if (state.hasComposing) session.prefix + state.displayComposing else preceding
        }
        if (!unselected && editorBridge?.selected()?.isNotEmpty() == true) return ""
        return if (state.hasComposing) session.prefix + state.displayComposing
            else editorBridge?.getPrecedingContext(1024).orEmpty()
    }

    fun previewDelete(count: Int, preceding: String? = null, unselected: Boolean = false): String {
        val source = deletionSource(preceding, unselected)
        var start = source.length
        repeat(count) { start = source.step(start, -1) }
        return source.substring(start)
    }

    fun deleteRange(
        text: String,
        preceding: String? = null,
        unselected: Boolean = false,
        replaceCommitted: ((Int) -> Unit)? = null,
    ) {
        if (text.isEmpty() || !deletionSource(preceding, unselected).endsWith(text)) return
        invalidateRecent()
        if (!_uiState.value.hasComposing) {
            if (replaceCommitted != null) replaceCommitted(text.length)
            else editorBridge?.replacePrecedingText(text.length, "")
            return
        }
        rememberDeletion()
        freeze(_uiState.value.displayComposing)
        session.eraseText(text.length)
        _uiState.update { it.copy(hasSegments = session.hasContext) }
        render("")
        finishDeletion()
    }

    fun onBackspace(ordinary: Boolean = false) {
        dropTap()
        if (ordinary) invalidateRecent()
        // 変換した語の確定後は1文字だけ消す。確定前へは「元に戻す」で戻れる。
        val recent = restore?.takeIf { it.swipe }
        restore = null
        if (recent != null && editorBridge?.matchesLast(recent.text) == true) {
            if (recent in learned) {
                converter.dictionary.undoLearning(recent.reading, recent.text)
                scope.launch { onPersistHistory() }
            }
            learned = emptyList()
            editorBridge?.forgetLast()
            editorBridge?.replacePrecedingText(recent.text.length, "")
            return
        }
        val state = _uiState.value
        if (!state.hasComposing) {
            if (lastSwipeInsertedLength > 0) {
                if (editorBridge?.matchesLast(englishWord) != true) {
                    clearSwipeState()
                    editorBridge?.deleteBackward()
                    return
                }
                val deleteCount = lastSwipeInsertedLength + if (lastSwipePrependedSpace) 1 else 0
                editorBridge?.replacePrecedingText(deleteCount, "")
                clearSwipeState()
                return
            }
            editorBridge?.deleteBackward()
            return
        }

        rememberDeletion()
        deleteFromComposition(state)
        finishDeletion()
    }

    private fun deleteFromComposition(state: ImeUiState) {
        if (session.immediateSwipe) {
            session.swipe = false
            session.immediateSwipe = false
            updateComposingAndConvert("", "", "")
            return
        }
        if (state.displayComposing.isEmpty() && session.hasContext) {
            session.erase(1)
            _uiState.update { it.copy(hasSegments = session.hasContext) }
            render("")
            return
        }
        // 通常変換で候補サイクル中なら、まず変換を解除してひらがな読み編集へ戻す
        if (state.isCandidateCycling && !isLiveModeActive(state)) {
            val rawKana = state.composingKana + state.pendingRomaji
            render(rawKana)
            _uiState.update {
                it.copy(
                    liveConvertedText = "",
                    selectedCandidateIndex = 0,
                    isCandidateCycling = false,
                    userCycledCandidate = false,
                )
            }
            return
        }

        // 内部の読み（composingKana / pendingRomaji）を1文字削って再変換
        when {
            state.pendingRomaji.isNotEmpty() -> {
                updateComposingAndConvert(
                    composingKana = state.composingKana,
                    pendingRomaji = state.pendingRomaji.dropLast(1),
                    rawRomajiBuffer = state.rawRomajiBuffer.dropLast(1),
                )
            }
            state.composingKana.isNotEmpty() -> {
                val nextKana = state.composingKana.take(state.composingKana.step(state.composingKana.length, -1))
                val nextRaw = RomajiConverter.prefixFor(state.rawRomajiBuffer, nextKana)
                updateComposingAndConvert(nextKana, "", nextRaw)
            }
        }
    }

    /**
     * 変換／スペースキー。
     * 通常変換・ライブ変換のいずれでも未確定中は候補を順番にサイクル表示し、
     * Enter または候補タップで確定する（1位即確定による誤確定を防止）。
     */
    fun onSpace() {
        beforeDeletion = null
        restore = null
        _uiState.value.let { state ->
            val range = state.tapped
            if (range != null && state.candidates.isNotEmpty()) {
                return chooseForTapped(range, state.candidates[(state.selectedCandidateIndex + 1) % state.candidates.size])
            }
        }
        if (_uiState.value.displayComposing.isEmpty() && session.hasContext) {
            val previous = session.pop() ?: return
            session.swipe = previous.swipe
            _uiState.update { it.copy(hasSegments = session.hasContext) }
            updateComposingAndConvert(previous.reading, "", "")
        }
        settleConversion()
        val state = _uiState.value
        if (state.hasComposing) {
            if (state.candidates.isEmpty()) return
            val nextIndex = if (!isLiveModeActive(state) && !state.isCandidateCycling) {
                0
            } else {
                (state.selectedCandidateIndex + 1) % state.candidates.size
            }
            val nextCand = state.candidates[nextIndex]
            val trailing = if (state.pendingRomaji == "n") "" else state.pendingRomaji
            render(nextCand.text + trailing)
            _uiState.update {
                it.copy(
                    liveConvertedText = nextCand.text,
                    selectedCandidateIndex = nextIndex,
                    isCandidateCycling = true,
                    userCycledCandidate = true,
                )
            }
        } else {
            clearSwipeState()
            val spaceChar = if (state.layoutMode == KeyboardLayoutMode.QWERTY_EN) " " else "　"
            editorBridge?.commitText(spaceChar)
        }
    }

    fun onEnter() {
        invalidateRecent()
        val state = _uiState.value
        if (state.hasComposing) {
            commitCurrentComposing(explicitCommit = state.isCandidateCycling || state.userCycledCandidate)
        } else {
            editorBridge?.sendEnterAction()
        }
    }

    /**
     * ライブ変換または変換サイクル中にワンタップで元のひらがな読みへ戻す。
     */
    fun revertLiveToHiragana() {
        _uiState.value.tapped?.let { range ->
            _uiState.value.candidates.firstOrNull { it.text == it.reading }?.let { chooseForTapped(range, it) }
            return
        }
        settleConversion()
        val state = _uiState.value
        if (!state.hasComposing) return
        llmJob?.cancel()
        val rawKana = state.composingKana + state.pendingRomaji
        render(rawKana)
        val hiraIdx = state.candidates.indexOfFirst { it.text == state.composingKana }.coerceAtLeast(0)
        _uiState.update {
            it.copy(
                liveConvertedText = state.composingKana,
                selectedCandidateIndex = hiraIdx,
                isCandidateCycling = false,
                userCycledCandidate = true,
                isLlmThinking = false,
            )
        }
    }

    /** 長押しした候補を、学習と辞書から消す。 */
    fun deleteCandidate(candidate: Candidate) {
        if (!candidate.isDeletable) return
        dropConversion()
        llmJob?.cancel()
        val state = _uiState.value
        // 打ち間違いの推測は、打った読みでだけ出さないようにする。正しい読みでは使う語のため。
        val reading = if (candidate.source == CandidateSource.GUESS) state.lookupReading else candidate.reading
        converter.dictionary.hide(reading, candidate.text)
        scope.launch { onPersistHistory() }
        editorBridge?.notifyUser("「${candidate.text}」を候補から消しました")
        fun List<Candidate>.rest() = filterNot { it.text == candidate.text }
        _uiState.update {
            val phrase = it.dictationChunk?.phrase
            it.copy(
                selectionReconvert = it.selectionReconvert?.let { s -> s.copy(candidates = s.candidates.rest()) },
                // 先頭は入力欄にある今の表記なので残す。
                dictationChunk = if (phrase == null) it.dictationChunk else it.dictationChunk.copy(
                    phrase = phrase.copy(options = phrase.options.take(1) + phrase.options.drop(1).filter { o -> o != candidate.text })),
            )
        }
        when {
            state.tapped != null ->
                _uiState.update { it.copy(candidates = it.candidates.take(1) + it.candidates.drop(1).rest(), selectedCandidateIndex = 0) }
            !state.hasComposing -> Unit
            session.swipe -> {
                val rest = state.candidates.rest()
                val live = if (state.liveConvertedText == candidate.text) rest.firstOrNull()?.text.orEmpty() else state.liveConvertedText
                _uiState.update {
                    it.copy(candidates = rest, liveConvertedText = live,
                        selectedCandidateIndex = rest.indexOfFirst { c -> c.text == live }.coerceAtLeast(0))
                }
                render(_uiState.value.displayComposing)
            }
            // 学習が消えると文全体の並びも変わるので、変換し直す。
            else -> updateComposingAndConvert(state.composingKana, state.pendingRomaji, state.rawRomajiBuffer)
        }
    }

    fun onSelectCandidate(candidate: Candidate) {
        _uiState.value.tapped?.let { return chooseForTapped(it, candidate) }
        if (conversion != null) {
            // 打った直後は前の読みの候補が見えている。今の読みの候補にもあるときだけ選ぶ。
            settleConversion()
            if (_uiState.value.candidates.none { it.text == candidate.text }) return
        }
        val state = _uiState.value
        if (candidate.reading == EnglishSwipeDecoder.SWIPE_READING_TAG) {
            if (lastSwipeInsertedLength > 0 && editorBridge?.matchesLast(englishWord) == true) {
                englishWord = (if (lastSwipePrependedSpace) " " else "") + candidate.text
                editorBridge?.replacePrecedingText(lastSwipeInsertedLength, candidate.text)
                lastSwipeInsertedLength = candidate.text.length
            }
            val selectedIdx = state.candidates.indexOfFirst { it.text == candidate.text }.coerceAtLeast(0)
            _uiState.update { it.copy(selectedCandidateIndex = selectedIdx) }
            return
        }
        llmJob?.cancel()
        val pending = state.trailing.takeUnless { candidate.text == state.rawRomajiBuffer }.orEmpty()
        // 推測を選んだら、打ち間違えた読みではなく直した読みで覚える。
        val ownReading = session.swipe || candidate.source == CandidateSource.GUESS
        commitSegment(Segment(if (ownReading) candidate.reading else state.lookupReading, candidate.text, session.swipe),
            state.allowLearning && candidate.source != CandidateSource.LITERAL)
        if (pending.isNotEmpty()) updateComposingAndConvert("", pending, pending)
    }

    /** 連続音声入力の区切りを入力し、後から変換できるように覚える。 */
    fun onDictationText(text: String, raw: String = text) {
        val kept = voice.suspendPhrase()
        paste(text)
        if (_uiState.value.isPasswordField || text.isEmpty()) return
        voice.rememberDictation(text, raw, kept)
    }

    fun startDictationSession() = voice.startDictationSession()
    fun finishDictationSession() = voice.finishDictationSession()
    fun openRewrite() = voice.openRewrite()
    fun chooseRewrite(text: String) = voice.chooseRewrite(text)

    fun convertDictationChunk() = voice.convertDictationChunk()
    fun chooseDictationVariant(text: String) = voice.chooseDictationVariant(text)
    fun closeDictationVariants() = voice.closeDictationVariants()
    /** 音声で入れた文の、末尾から [back] 文字戻った所がタップされた。その文でなければ false。 */
    fun onTapDictation(back: Int) = voice.selectPhrase(back)
    fun chooseDictationPhrase(text: String) = voice.choosePhrase(text)
    fun releaseDictationPhrase() = voice.releasePhrase()

    /** [text] の [offset] の文字を含む文節と候補。 */
    private suspend fun dictationPhrase(text: String, offset: Int): DictationPhrase? =
        withContext(convertContext ?: kotlin.coroutines.coroutineContext) {
            val tokens = japaneseReader.tokens(text)
            val whole = Segment(tokens.joinToString("") { it.reading }, text)
            var start = 0
            for (part in phrases(japaneseReader, whole).ifEmpty { listOf(whole) }) {
                val next = start + part.text.length
                if (offset < next) {
                    // 句読点は文節の候補に含めない。
                    val word = part.text.trimEnd { !it.isLetterOrDigit() }
                    val reading = part.reading.trimEnd { !it.isLetterOrDigit() }
                    if (word.isEmpty()) return@withContext null
                    val found = converter.convert(ConversionRequest(reading, enableFuzzy = false))
                        .filter { it.reading == reading }.map { it.text }
                    return@withContext DictationPhrase(start, start + word.length, reading, (listOf(word) + found).distinct())
                }
                start = next
            }
            null
        }
    fun dismissDictationChunk() = voice.dismissDictationChunk()
    /** 未確定文があれば確定してから、本文をそのまま貼り付ける。 */
    fun paste(text: String) {
        if (_uiState.value.isPasswordField || text.isEmpty()) return
        dismissDictationChunk()
        clearSelectionReconvert()
        invalidateRecent()
        if (_uiState.value.hasComposing) commitCurrentComposing(explicitCommit = false)
        editorBridge?.commitText(text)
    }

    fun discardComposition() {
        invalidateRecent()
        clearComposingInternal()
    }

    fun onEditorSelectionChanged(selectedText: String, leftContext: String = "", rightContext: String = "") =
        selection.onEditorSelectionChanged(selectedText, leftContext, rightContext)

    fun triggerSelectionLlmReconvert() = selection.triggerSelectionLlmReconvert()
    fun onSelectReconvertCandidate(candidate: Candidate) = selection.onSelectReconvertCandidate(candidate)
    fun undoLastSelectionReconvert() = selection.undoLastSelectionReconvert()
    fun clearSelectionReconvert() = selection.clearSelectionReconvert()

    private fun precedes(text: String) = editorBridge?.getPrecedingContext(text.length) == text

    private fun replacePrecedingExact(expectedSuffix: String, replacement: String): Boolean {
        val bridge = editorBridge ?: return false
        if (bridge.selected().isNotEmpty()) return false
        val preceding = bridge.getPrecedingContext(expectedSuffix.length)
        if (preceding != expectedSuffix) return false
        return bridge.replacePrecedingText(expectedSuffix.length, replacement)
    }

    /**
     * 未確定文字列を確定する。
     * ライブ変換の暗黙確定による誤学習汚染を防ぐため、explicitCommit=true（Spaceサイクル等で
     * ユーザーが明示選択した確定）のときのみ学習辞書へ登録する。
     */
    private fun commitCurrentComposing(explicitCommit: Boolean) {
        settleConversion()
        val state = _uiState.value
        val reading = state.lookupReading
        commitSegment(Segment(reading + state.trailing, state.committedText, session.swipe),
            explicitCommit && state.allowLearning && state.trailing.isEmpty())
    }

    private fun commitSegment(active: Segment, learn: Boolean) {
        val before = savedComposition()
        val full = session.text(active.text)
        val afterCursor = session.suffix.length
        if (full.isNotEmpty()) {
            editorBridge?.commitText(full)
            // 括弧の組を確定したら、続きを内側に打てるようカーソルを戻す。
            if (SymbolCandidates.isBracketPair(active.text)) editorBridge?.moveCursor(-(afterCursor + 1))
            val tail = if (active.text.isEmpty()) session.previous else active
            restore = tail?.takeIf { session.suffix.isEmpty() && !_uiState.value.isPasswordField &&
                (it.swipe || it.reading.isNotEmpty() && it.text != it.reading) }
            lastCommit = if (restore != null) LastCommit(full, before) else null
            val chosen = if (_uiState.value.allowLearning) session.chosen else emptyList()
            learned = (chosen + listOfNotNull(active.takeIf { learn }))
                .filter { it.reading.length >= 2 && it.text != it.reading }
            if (learned.isNotEmpty()) {
                learned.forEach { converter.learnSelection(it.reading, it.text) }
                scope.launch { onPersistHistory() }
            }
        }
        clearComposingInternal()
    }

    private fun clearComposingInternal() {
        dropTap()
        dropConversion()
        contextBefore = null
        llmJob?.cancel()
        session.reset()
        beforeDeletion = null
        lastSwipeInsertedLength = 0
        lastSwipePrependedSpace = false
        _uiState.update {
            it.copy(
                hasSegments = false,
                composingKana = "",
                liveConvertedText = "",
                selectedCandidateIndex = 0,
                isCandidateCycling = false,
                userCycledCandidate = false,
                pendingRomaji = "",
                rawRomajiBuffer = "",
                candidates = emptyList(),
                isLlmThinking = false,
            )
        }
    }

    /** 候補がまだ出ていない、今の読みの変換。 */
    private var conversion: ConversionRequest? = null
    private var convertJob: Job? = null

    private fun dropConversion() {
        conversion = null
        convertJob?.cancel()
    }

    /** 変換の途中なら、その場で終わらせる。候補や変換後の文字を使う操作の前に呼ぶ。 */
    private fun settleConversion() {
        val request = conversion ?: return
        dropConversion()
        showConversion(request, converter.convert(request))
    }

    /** 打った文字を先に表示し、変換は [convertContext] で行う。次を打ったら前の変換はやめる。 */
    private fun updateComposingAndConvert(
        composingKana: String,
        pendingRomaji: String,
        rawRomajiBuffer: String,
    ) {
        dropTap()
        dropConversion()
        llmJob?.cancel()
        val state = _uiState.value
        val reading = if (pendingRomaji == "n") composingKana + "ん" else composingKana
        val request = ConversionRequest(
            reading = reading,
            precedingContext = if (state.isPasswordField) "" else precedingContext(state),
            // フリックや濁点キーと混ぜて打つと読みと合わなくなる。合わないローマ字は候補に使わない。
            rawRomaji = rawRomajiBuffer.takeIf { RomajiConverter.matches(it, composingKana, pendingRomaji) }.orEmpty(),
            enableFuzzy = currentSettings.enableFuzzyTyping,
        )
        _uiState.update {
            it.copy(
                composingKana = composingKana,
                liveConvertedText = interimLiveText(state, composingKana),
                isCandidateCycling = false,
                userCycledCandidate = false,
                pendingRomaji = pendingRomaji,
                rawRomajiBuffer = rawRomajiBuffer,
                isLlmThinking = false,
            )
        }
        val context = convertContext
        if (context == null || reading.isEmpty()) {
            showConversion(request, converter.convert(request))
            return
        }
        render(_uiState.value.displayComposing)
        conversion = request
        convertJob = scope.launch {
            val candidates = withContext(context) { converter.convert(request) { ensureActive() } }
            if (conversion !== request) return@launch
            conversion = null
            showConversion(request, candidates)
        }
    }

    /** ライブ変換の結果が出るまで見せる文字。全体がかなに戻ってちらつかないよう、前の変換に足した分だけをかなで続ける。 */
    private fun interimLiveText(state: ImeUiState, composingKana: String): String {
        val shown = state.liveConvertedText
        return when {
            !isLiveModeActive(state) || shown.isEmpty() || composingKana.length < 2 -> ""
            composingKana.startsWith(state.composingKana) -> shown + composingKana.removePrefix(state.composingKana)
            else -> shown
        }
    }

    private fun showConversion(request: ConversionRequest, candidates: List<Candidate>) {
        val liveText = if (isLiveModeActive(_uiState.value) && _uiState.value.composingKana.length >= 2) {
            selectBestLiveText(request.reading, candidates)
        } else {
            ""
        }
        _uiState.update {
            it.copy(
                liveConvertedText = liveText,
                selectedCandidateIndex = if (liveText.isEmpty()) 0
                    else candidates.indexOfFirst { c -> c.text == liveText }.coerceAtLeast(0),
                candidates = candidates,
            )
        }
        // 裏で変換した場合、ライブ変換でなければ表示は打った時点のまま変わらない。
        if (convertContext == null || request.reading.isEmpty() || liveText.isNotEmpty()) render(_uiState.value.displayComposing)
        scheduleLocalLlmConversion(request.reading)
    }

    /** 未確定文の手前の文。未確定文が続く間は変わらないので、入力先への問い合わせは最初の1回だけにする。 */
    private var contextBefore: String? = null

    private fun precedingContext(state: ImeUiState): String {
        contextBefore?.takeIf { state.hasComposing }?.let { return it }
        val composing = session.prefix + state.displayComposing
        return editorBridge?.getPrecedingContext(32 + composing.length).orEmpty()
            .removeSuffix(composing).takeLast(32).also { contextBefore = it }
    }

    private fun scheduleLocalLlmConversion(reading: String) {
        llmJob?.cancel()
        val state = _uiState.value
        if (state.isPasswordField || !currentSettings.enableZenzLlm || !state.zenzReady || reading.length !in 2..MAX_AI_READING) {
            return
        }

        val liveEnabled = isLiveModeActive(state)
        val debounceMs = if (liveEnabled) 90L else 160L

        llmJob = scope.launch {
            delay(debounceMs)
            _uiState.update { it.copy(isLlmThinking = true) }
            val leftContext = precedingContext(_uiState.value)
            val generatedList = runCatching { zenzConvertCandidates(reading, leftContext) }
                .getOrDefault(emptyList())
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .distinct()

            kotlin.coroutines.coroutineContext.ensureActive()
            val current = _uiState.value
            val next = CandidateCoordinator.merge(converter, current, reading, generatedList)
            if (next.displayComposing != current.displayComposing) {
                render(next.displayComposing)
            }
            _uiState.value = next

            if (next.layoutMode != KeyboardLayoutMode.FLICK_12KEY || !currentSettings.enableFuzzyTyping || session.swipe) return@launch
            // 推測は重いので、打つ手が止まってから始める。
            delay(GUESS_PAUSE_MS)
            val guesses = runCatching { typedGuesses(reading, leftContext) }.getOrDefault(emptyList())
                .filterNot { (_, text) -> converter.dictionary.isHidden(reading, text) }
            kotlin.coroutines.coroutineContext.ensureActive()
            _uiState.update { CandidateCoordinator.addGuesses(it, reading, guesses) }
        }
    }

    private fun isLiveModeActive(state: ImeUiState): Boolean {
        return currentSettings.enableLiveConversion && !state.isPasswordField
    }

    /**
     * ライブ変換でテキスト欄に表示する最適な候補を選ぶ。
     * 曖昧Typo候補で勝手に文字列が大きく化けるのを防ぐため、通常変換/履歴/LLMのみを採用する。
     */
    private fun selectBestLiveText(reading: String, candidates: List<Candidate>): String {
        val preferred = candidates.firstOrNull { cand ->
            cand.source == CandidateSource.LOCAL_LLM ||
                cand.source == CandidateSource.USER_HISTORY ||
                (cand.source == CandidateSource.CONVENTIONAL && cand.reading == reading)
        }
        return preferred?.text ?: reading
    }

    private companion object {
        /** 通常の候補を出してから、打ち間違いの推測を始めるまでの待ち時間。 */
        const val GUESS_PAUSE_MS = 400L
        /** これより長い読みは、AI変換が出力の上限で打ち切られて候補にならない。 */
        const val MAX_AI_READING = 80
    }
}
