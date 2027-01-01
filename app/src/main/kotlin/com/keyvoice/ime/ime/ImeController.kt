package com.keyvoice.ime.ime

import com.keyvoice.ai.asr.VoiceSessionState
import com.keyvoice.ai.llm.PolishResult
import com.keyvoice.converter.Candidate
import com.keyvoice.converter.CandidateSource
import com.keyvoice.converter.ConversionRequest
import com.keyvoice.converter.EnglishSwipeDecoder
import com.keyvoice.converter.Japanese12KeySwipeDecoder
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

/**
 * InputConnection とのやり取りを抽象化し、単体テストしやすくするためのコールバック群。
 */
interface ImeEditorBridge {
    fun setComposingText(text: String)
    fun compose(text: String, cursor: Int) = setComposingText(text)
    fun visualOffset(text: String, offset: Int, direction: Int): Int? = null
    fun moveLine(direction: Int) {}
    fun matchesLast(text: String) = getPrecedingContext(text.length) == text
    fun forgetLast() {}
    fun recordDeletion(restore: () -> Unit) {}
    fun undoEditor() {}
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
    fun replacePrecedingText(deleteLength: Int, replacement: String) {
        repeat(deleteLength) { deleteBackward() }
        commitText(replacement)
    }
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
    private val polishVoice: suspend (rawText: String) -> PolishResult? = { null },
    private val reconvertSelectionLlm: suspend (selected: String, left: String, right: String) -> List<String> = { _, _, _ -> emptyList() },
    private val dictationVariants: suspend (String) -> List<String> = { emptyList() },
    private val onPersistHistory: suspend () -> Unit = {},
) {
    private val _uiState = MutableStateFlow(ImeUiState())
    val uiState: StateFlow<ImeUiState> = _uiState.asStateFlow()

    var editorBridge: ImeEditorBridge? = null
    private var session = CompositionSession()
    private var beforeDeletion: Pair<CompositionSession, ImeUiState>? = null

    /** 続けて削除する前の未確定文を覚え、全部消えた後に1回で戻せるようにする。 */
    private fun rememberDeletion() {
        if (beforeDeletion == null && !_uiState.value.isPasswordField) beforeDeletion = savedComposition()
    }

    private fun savedComposition() =
        session.snapshot() to _uiState.value.copy(lastVoiceInsert = null, selectionReconvert = null)

    internal fun composingRegion(): Pair<String, Int> {
        return session.region(_uiState.value.displayComposing)
    }

    /** 未確定中は塊ごと、確定後は直近の変更を取り消す。 */
    fun undo() {
        if (_uiState.value.isPasswordField) return
        invalidateRecent()
        beforeDeletion = null
        if (!_uiState.value.hasComposing) {
            editorBridge?.undoEditor()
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
        llmJob?.cancel()
        beforeDeletion = null
        session = before.snapshot()
        _uiState.update {
            it.copy(composingKana = old.composingKana, pendingRomaji = old.pendingRomaji,
                rawRomajiBuffer = old.rawRomajiBuffer, candidates = old.candidates,
                liveConvertedText = old.liveConvertedText, isCandidateCycling = old.isCandidateCycling,
                userCycledCandidate = old.userCycledCandidate, selectedCandidateIndex = old.selectedCandidateIndex,
                hasSegments = before.hasContext, isLlmThinking = false)
        }
        render(_uiState.value.displayComposing)
    }
    private var restore: Segment? = null
    private var learned: Segment? = null
    private var englishWord = ""
    private fun render(active: String) {
        val (text, offset) = session.region(active)
        editorBridge?.compose(text, offset)
    }

    private fun freeze(surface: String = _uiState.value.committedText) {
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
        learned = null
        englishWord = ""
        session.immediateSwipe = false
        clearSwipeState()
    }

    private var currentSettings: KeyVoiceSettings = KeyVoiceSettings()
    private var llmJob: Job? = null
    private var voicePolishJob: Job? = null
    private var chunkJob: Job? = null
    private val selection = SelectionReconverter(
        _uiState, scope, converter, { editorBridge }, { currentSettings },
        zenzConvertCandidates, reconvertSelectionLlm, ::replacePrecedingExact, onPersistHistory,
    )
    private var lastSwipeInsertedLength: Int = 0
    private var lastSwipePrependedSpace: Boolean = false

    fun applySettings(settings: KeyVoiceSettings) {
        val panelChanged = currentSettings.screen != settings.screen
        currentSettings = settings
        _uiState.update { state ->
            state.copy(
                layoutMode = if (panelChanged && settings.separateScreens && !state.hasComposing &&
                    !state.isPasswordField && state.layoutMode != KeyboardLayoutMode.NUMPAD
                ) settings.defaultLayout else state.layoutMode,
                wideLayoutMode = settings.wideLayout,
                landscapeKeysLeft = settings.landscapeKeysLeft,
                toolbar = settings.toolbar,
                showMenuButton = settings.showMenuButton,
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

    fun updateCapabilities(
        asrReady: Boolean,
        zenzReady: Boolean,
        asrModelName: String = "",
    ) {
        _uiState.update {
            it.copy(
                asrReady = asrReady,
                zenzReady = zenzReady,
                activeAsrModelName = asrModelName,
            )
        }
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
        dismissLastVoiceInsert()
        clearSelectionReconvert()
        clearSwipeState()
        val initialLayout = when {
            isNumericOnly && !isPassword -> KeyboardLayoutMode.NUMPAD
            isPassword || isNumericOrAscii -> KeyboardLayoutMode.QWERTY_EN
            else -> currentSettings.defaultLayout
        }
        val initialMode = if (!isPassword && currentSettings.startInVoiceMode) {
            InputMode.VOICE
        } else {
            InputMode.KEYBOARD
        }
        _uiState.update {
            it.copy(
                inputMode = initialMode,
                layoutMode = initialLayout,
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

    fun setInputMode(mode: InputMode) {
        if (mode == InputMode.VOICE && _uiState.value.hasComposing) {
            commitCurrentComposing(explicitCommit = false)
        }
        _uiState.update { it.copy(inputMode = mode) }
    }

    fun setLayoutMode(layout: KeyboardLayoutMode) {
        invalidateRecent()
        val state = _uiState.value
        if (state.hasComposing && layout == KeyboardLayoutMode.QWERTY_EN) {
            commitCurrentComposing(explicitCommit = false)
        }
        _uiState.update { it.copy(layoutMode = layout, inputMode = InputMode.KEYBOARD) }
    }

    fun cycleLayoutMode() {
        val next = when (_uiState.value.layoutMode) {
            KeyboardLayoutMode.FLICK_12KEY -> KeyboardLayoutMode.QWERTY_EN
            KeyboardLayoutMode.QWERTY_EN -> KeyboardLayoutMode.FLICK_12KEY
            KeyboardLayoutMode.QWERTY_JP -> KeyboardLayoutMode.QWERTY_EN
            KeyboardLayoutMode.NUMPAD,
            KeyboardLayoutMode.SYMBOLS,
            -> KeyboardLayoutMode.FLICK_12KEY
        }
        setLayoutMode(next)
    }

    fun finishCompositionForEdit() {
        val current = _uiState.value
        if (!current.hasComposing) return
        commitCurrentComposing(explicitCommit = false)
    }

    fun onMoveCursor(delta: Int, vertical: Boolean = false) {
        if (delta == 0) return
        invalidateRecent()
        if (!_uiState.value.hasComposing) {
            if (vertical) editorBridge?.moveLine(delta) else editorBridge?.moveCursor(delta)
            return
        }
        val (text, current) = composingRegion()
        var offset = current
        if (vertical) offset = editorBridge?.visualOffset(text, current, delta) ?: lineTarget(text, current, delta)
        else repeat(kotlin.math.abs(delta)) { offset = text.step(offset, delta) }
        if (offset == current) return
        freeze(_uiState.value.displayComposing)
        session.move(offset)
        render("")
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
        dismissLastVoiceInsert()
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
        dismissLastVoiceInsert()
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
        dismissLastVoiceInsert()
        clearSelectionReconvert()
        val state = _uiState.value
        if (state.isPasswordField || !currentSettings.enableJapaneseSwipe || state.layoutMode != KeyboardLayoutMode.FLICK_12KEY) {
            return
        }
        val decoded = japaneseSwipeDecoder.decode(path, keyCenters, maxCandidates = 8)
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
        dismissLastVoiceInsert()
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
        if (ordinary) invalidateRecent()
        val recent = restore
        restore = null
        if (recent != null && editorBridge?.matchesLast(recent.text) == true) {
            if (learned == recent) {
                converter.dictionary.undoLearning(recent.reading, recent.text)
                scope.launch { onPersistHistory() }
            }
            learned = null
            editorBridge?.forgetLast()
            editorBridge?.replacePrecedingText(recent.text.length, "")
            if (!recent.swipe) {
                updateComposingAndConvert(recent.reading, "", "")
                revertLiveToHiragana()
            }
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
        if (_uiState.value.displayComposing.isEmpty() && session.hasContext) {
            val previous = session.pop() ?: return
            session.swipe = previous.swipe
            _uiState.update { it.copy(hasSegments = session.hasContext) }
            updateComposingAndConvert(previous.reading, "", "")
        }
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

    fun onSelectCandidate(candidate: Candidate) {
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
        commitSegment(Segment(if (session.swipe) candidate.reading else state.lookupReading, candidate.text, session.swipe),
            state.allowLearning && candidate.source != CandidateSource.LITERAL)
        if (pending.isNotEmpty()) updateComposingAndConvert("", pending, pending)
    }

    /** 連続音声入力の区切りを入力し、後から変換できるように覚える。 */
    fun onDictationText(text: String) {
        paste(text)
        if (_uiState.value.isPasswordField || text.isEmpty()) return
        _uiState.update { it.copy(dictationChunk = DictationChunk(text)) }
    }

    /** 直前の区切りの全文候補を作って一覧を開く。 */
    fun convertDictationChunk() {
        val chunk = _uiState.value.dictationChunk ?: return
        if (chunk.open) return
        _uiState.update { it.copy(dictationChunk = chunk.copy(open = true)) }
        chunkJob = scope.launch {
            val variants = try {
                dictationVariants(chunk.text)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            _uiState.update { state ->
                if (state.dictationChunk?.text != chunk.text) state
                else state.copy(dictationChunk = state.dictationChunk.copy(variants = variants))
            }
        }
    }

    fun chooseDictationVariant(text: String) {
        val chunk = _uiState.value.dictationChunk ?: return
        dismissDictationChunk()
        // 区切りの後ろが変わっていたら、別の場所を書き換えないように何もしない。
        if (replacePrecedingExact(chunk.text, text)) {
            _uiState.update { it.copy(dictationChunk = DictationChunk(text)) }
        }
    }

    fun dismissDictationChunk() {
        chunkJob?.cancel()
        _uiState.update { it.copy(dictationChunk = null) }
    }

    /** 未確定文があれば確定してから、本文をそのまま貼り付ける。 */
    fun paste(text: String) {
        if (_uiState.value.isPasswordField || text.isEmpty()) return
        dismissLastVoiceInsert()
        clearSelectionReconvert()
        invalidateRecent()
        if (_uiState.value.hasComposing) commitCurrentComposing(explicitCommit = false)
        editorBridge?.commitText(text)
    }

    fun commitVoiceResult(text: String) {
        clearSwipeState()
        if (text.isBlank()) return
        if (_uiState.value.hasComposing) {
            commitCurrentComposing(explicitCommit = false)
        }
        editorBridge?.commitText(text)
    }

    /**
     * 音声認識完了と同時にテキスト欄へ即入力し、後から任意で「整形／戻す」できるよう履歴を保持する。
     */
    fun onVoiceInstantCommitted(
        rawText: String,
        polishedText: String? = null,
        alreadyPolished: Boolean = false,
        statusMessage: String = "",
    ) {
        voicePolishJob?.cancel()
        clearSwipeState()
        if (rawText.isBlank()) return
        if (_uiState.value.hasComposing) {
            commitCurrentComposing(explicitCommit = false)
        }
        val effectivePolished = polishedText?.takeIf { it.isNotBlank() && it != rawText }
        val usePolished = alreadyPolished && effectivePolished != null
        val textToInsert = if (usePolished) effectivePolished!! else rawText
        editorBridge?.commitText(textToInsert)
        _uiState.update {
            it.copy(
                lastVoiceInsert = LastVoiceInsert(
                    rawText = rawText,
                    polishedText = effectivePolished,
                    isPolishedApplied = usePolished,
                    isPolishing = false,
                    statusMessage = statusMessage,
                )
            )
        }
    }

    /**
     * 直前に音声入力したテキストに対して、任意で AI 整形または原文復元をトグル適用する。
     */
    fun togglePolishLastVoiceInsert() {
        val current = _uiState.value.lastVoiceInsert ?: return
        if (current.isPolishing) return

        if (current.isPolishedApplied) {
            val from = current.polishedText ?: return
            if (!replacePrecedingExact(from, current.rawText)) return dismissLastVoiceInsert()
            _uiState.update {
                it.copy(lastVoiceInsert = current.copy(isPolishedApplied = false, statusMessage = "原文へ戻しました"))
            }
            return
        }

        val cached = current.polishedText
        if (cached != null) {
            if (!replacePrecedingExact(current.rawText, cached)) return dismissLastVoiceInsert()
            _uiState.update {
                it.copy(lastVoiceInsert = current.copy(isPolishedApplied = true, statusMessage = "整形を適用しました"))
            }
            return
        }

        voicePolishJob?.cancel()
        _uiState.update { it.copy(lastVoiceInsert = current.copy(isPolishing = true, statusMessage = "ローカルAIで校正中…")) }
        voicePolishJob = scope.launch {
            val result = runCatching { polishVoice(current.rawText) }.getOrNull()
            val polished = result?.text?.trim()
            val status = result?.status.orEmpty()
            val valid = polished?.takeIf { it.isNotEmpty() && it != current.rawText }
            if (valid != null) {
                kotlin.coroutines.coroutineContext.ensureActive()
                if (!replacePrecedingExact(current.rawText, valid)) return@launch dismissLastVoiceInsert()
                _uiState.update { st ->
                    val latest = st.lastVoiceInsert
                    if (latest?.rawText == current.rawText) {
                        st.copy(
                            lastVoiceInsert = latest.copy(
                                polishedText = valid,
                                isPolishedApplied = true,
                                isPolishing = false,
                                statusMessage = status.ifBlank { "校正済み" },
                            )
                        )
                    } else {
                        st
                    }
                }
            } else {
                _uiState.update { st ->
                    val latest = st.lastVoiceInsert
                    if (latest?.rawText == current.rawText) {
                        st.copy(
                            lastVoiceInsert = latest.copy(
                                isPolishing = false,
                                statusMessage = status.ifBlank { "変更なし" },
                            )
                        )
                    } else {
                        st
                    }
                }
            }
        }
    }

    fun dismissLastVoiceInsert() {
        dismissDictationChunk()
        if (_uiState.value.lastVoiceInsert != null) {
            voicePolishJob?.cancel()
            _uiState.update { it.copy(lastVoiceInsert = null) }
        }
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

    private fun replacePrecedingExact(expectedSuffix: String, replacement: String): Boolean {
        val bridge = editorBridge ?: return false
        if (bridge.selected().isNotEmpty()) return false
        val preceding = bridge.getPrecedingContext(expectedSuffix.length)
        if (preceding != expectedSuffix) return false
        bridge.replacePrecedingText(expectedSuffix.length, replacement)
        return true
    }

    /**
     * 未確定文字列を確定する。
     * ライブ変換の暗黙確定による誤学習汚染を防ぐため、explicitCommit=true（Spaceサイクル等で
     * ユーザーが明示選択した確定）のときのみ学習辞書へ登録する。
     */
    private fun commitCurrentComposing(explicitCommit: Boolean) {
        val state = _uiState.value
        val reading = state.lookupReading
        commitSegment(Segment(reading + state.trailing, state.committedText, session.swipe),
            explicitCommit && state.allowLearning && state.trailing.isEmpty())
    }

    private fun commitSegment(active: Segment, learn: Boolean) {
        val full = session.text(active.text)
        val afterCursor = session.suffix.length
        if (full.isNotEmpty()) {
            editorBridge?.commitText(full)
            // 括弧の組を確定したら、続きを内側に打てるようカーソルを戻す。
            if (SymbolCandidates.isBracketPair(active.text)) editorBridge?.moveCursor(-(afterCursor + 1))
            val tail = if (active.text.isEmpty()) session.previous else active
            restore = tail?.takeIf { session.suffix.isEmpty() && !_uiState.value.isPasswordField &&
                (it.swipe || it.reading.isNotEmpty() && it.text != it.reading) }
            learned = null
            if (learn && active.reading.length >= 2 && active.text != active.reading) {
                learned = active
                converter.learnSelection(active.reading, active.text)
                scope.launch { onPersistHistory() }
            }
        }
        clearComposingInternal()
    }

    private fun clearComposingInternal() {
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

    private fun updateComposingAndConvert(
        composingKana: String,
        pendingRomaji: String,
        rawRomajiBuffer: String,
    ) {
        val state = _uiState.value
        val liveEnabled = isLiveModeActive(state)

        val readingForLookup = if (pendingRomaji == "n") composingKana + "ん" else composingKana
        val baseCandidates = converter.convert(
            ConversionRequest(
                reading = readingForLookup,
                precedingContext = if (state.isPasswordField) "" else precedingContext(state),
                // フリックや濁点キーと混ぜて打つと読みと合わなくなる。合わないローマ字は候補に使わない。
                rawRomaji = rawRomajiBuffer.takeIf { RomajiConverter.matches(it, composingKana, pendingRomaji) }.orEmpty(),
                enableFuzzy = currentSettings.enableFuzzyTyping,
            )
        )

        val liveText = if (liveEnabled && composingKana.length >= 2) {
            selectBestLiveText(readingForLookup, baseCandidates)
        } else {
            ""
        }

        val display = if (liveEnabled && liveText.isNotEmpty()) {
            liveText + pendingRomaji.takeUnless { it == "n" }.orEmpty()
        } else {
            composingKana + pendingRomaji
        }
        render(display)

        val selectedIdx = if (liveEnabled && liveText.isNotEmpty()) {
            baseCandidates.indexOfFirst { it.text == liveText }.coerceAtLeast(0)
        } else {
            0
        }

        _uiState.update {
            it.copy(
                composingKana = composingKana,
                liveConvertedText = liveText,
                selectedCandidateIndex = selectedIdx,
                isCandidateCycling = false,
                userCycledCandidate = false,
                pendingRomaji = pendingRomaji,
                rawRomajiBuffer = rawRomajiBuffer,
                candidates = baseCandidates,
                isLlmThinking = false,
            )
        }

        scheduleLocalLlmConversion(readingForLookup)
    }

    private fun precedingContext(state: ImeUiState): String {
        val composing = session.prefix + state.displayComposing
        return editorBridge?.getPrecedingContext(32 + composing.length).orEmpty()
            .removeSuffix(composing).takeLast(32)
    }

    private fun scheduleLocalLlmConversion(reading: String) {
        llmJob?.cancel()
        val state = _uiState.value
        if (state.isPasswordField || !currentSettings.enableZenzLlm || !state.zenzReady || reading.length < 2) {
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
                .filter { it.isNotBlank() && it != reading }
                .distinct()

            kotlin.coroutines.coroutineContext.ensureActive()
            val current = _uiState.value
            val next = CandidateCoordinator.merge(converter, current, reading, generatedList)
            if (next.displayComposing != current.displayComposing) {
                render(next.displayComposing)
            }
            _uiState.value = next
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
}
