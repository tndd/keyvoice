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
import com.keyvoice.converter.RomajiConverter
import com.keyvoice.converter.SwipePoint
import com.keyvoice.ime.data.KeyVoiceSettings
import com.keyvoice.ime.data.KeyboardLayoutMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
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
    fun commitText(text: String)
    fun deleteBackward()
    fun sendEnterAction()
    fun getPrecedingContext(maxChars: Int = 32): String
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
    private val onPersistHistory: suspend () -> Unit = {},
) {
    private val _uiState = MutableStateFlow(ImeUiState())
    val uiState: StateFlow<ImeUiState> = _uiState.asStateFlow()

    var editorBridge: ImeEditorBridge? = null
    private var currentSettings: KeyVoiceSettings = KeyVoiceSettings()
    private var llmJob: Job? = null
    private var voicePolishJob: Job? = null
    private var selectionJob: Job? = null
    private var lastSwipeInsertedLength: Int = 0
    private var lastSwipePrependedSpace: Boolean = false

    fun applySettings(settings: KeyVoiceSettings) {
        currentSettings = settings
        _uiState.update { state ->
            state.copy(
                wideLayoutMode = settings.wideLayout,
                keyboardHeightScale = settings.keyboardHeight.scale,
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

    fun updateVoiceState(voiceState: VoiceSessionState) {
        _uiState.update { it.copy(voiceState = voiceState) }
    }

    fun onStartInput(
        isPassword: Boolean,
        isNumericOrAscii: Boolean,
        isNumericOnly: Boolean = false,
    ) {
        clearComposingInternal(commitToEditor = false)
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
        if (_uiState.value.hasComposing) {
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

    fun onMoveCursor(delta: Int) {
        if (delta == 0) return
        clearSwipeState()
        if (_uiState.value.hasComposing) {
            commitCurrentComposing(explicitCommit = false)
        }
        editorBridge?.moveCursor(delta)
    }

    fun toggleShift() {
        _uiState.update { it.copy(shiftActive = !it.shiftActive) }
    }

    /**
     * 12キーフリックからのかな文字入力。
     * 通常変換で Space 候補サイクル中だった場合は選択中候補を確定してから新しい読みを開始する。
     */
    fun onFlickChar(ch: Char) {
        dismissLastVoiceInsert()
        clearSelectionReconvert()
        var state = _uiState.value
        if (state.isPasswordField) {
            editorBridge?.commitText(ch.toString())
            return
        }
        if (state.isCandidateCycling) {
            commitCurrentComposing(explicitCommit = true)
            state = _uiState.value
        }
        val nextKana = state.composingKana + ch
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
        val state = _uiState.value
        if (state.composingKana.isEmpty()) return
        val last = state.composingKana.last()
        val toggled = KanaUtils.cycleModifier(last) ?: return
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

        if (state.isCandidateCycling) {
            commitCurrentComposing(explicitCommit = true)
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

        if (state.hasComposing) {
            commitCurrentComposing(explicitCommit = state.isCandidateCycling)
        }

        val top = decoded.first()
        val reading = top.reading
        val liveEnabled = isLiveModeActive(_uiState.value)
        val display = if (liveEnabled) top.text else reading
        editorBridge?.setComposingText(display)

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
        if (lastSwipeInsertedLength > 0 || _uiState.value.candidates.any { it.reading == EnglishSwipeDecoder.SWIPE_READING_TAG }) {
            lastSwipeInsertedLength = 0
            lastSwipePrependedSpace = false
            if (!_uiState.value.hasComposing) {
                _uiState.update { it.copy(candidates = emptyList(), selectedCandidateIndex = 0) }
            }
        }
    }

    /**
     * 記号や句読点の直接入力。未確定文字列があれば確定してから挿入する。
     */
    fun onDirectText(text: String) {
        dismissLastVoiceInsert()
        clearSelectionReconvert()
        clearSwipeState()
        val state = _uiState.value
        if (state.hasComposing) {
            commitCurrentComposing(explicitCommit = state.isCandidateCycling || state.userCycledCandidate)
        }
        editorBridge?.commitText(text)
    }

    fun onBackspace() {
        val state = _uiState.value
        if (!state.hasComposing) {
            if (lastSwipeInsertedLength > 0) {
                val deleteCount = lastSwipeInsertedLength + if (lastSwipePrependedSpace) 1 else 0
                editorBridge?.replacePrecedingText(deleteCount, "")
                clearSwipeState()
                return
            }
            editorBridge?.deleteBackward()
            return
        }

        // 通常変換で候補サイクル中なら、まず変換を解除してひらがな読み編集へ戻す
        if (state.isCandidateCycling && !isLiveModeActive(state)) {
            val rawKana = state.composingKana + state.pendingRomaji
            editorBridge?.setComposingText(rawKana)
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
                val nextKana = state.composingKana.dropLast(1)
                val nextRaw = if (nextKana.isEmpty()) "" else state.rawRomajiBuffer.dropLast(1)
                if (nextKana.isEmpty()) {
                    clearComposingInternal(commitToEditor = false)
                } else {
                    updateComposingAndConvert(
                        composingKana = nextKana,
                        pendingRomaji = "",
                        rawRomajiBuffer = nextRaw,
                    )
                }
            }
        }
    }

    /**
     * 変換／スペースキー。
     * 通常変換・ライブ変換のいずれでも未確定中は候補を順番にサイクル表示し、
     * Enter または次入力・候補タップで確定する（1位即確定による誤確定を防止）。
     */
    fun onSpace() {
        val state = _uiState.value
        if (state.hasComposing) {
            if (state.candidates.isEmpty()) {
                commitCurrentComposing(explicitCommit = false)
                return
            }
            val nextIndex = if (!isLiveModeActive(state) && !state.isCandidateCycling) {
                0
            } else {
                (state.selectedCandidateIndex + 1) % state.candidates.size
            }
            val nextCand = state.candidates[nextIndex]
            val trailing = if (state.pendingRomaji == "n") "" else state.pendingRomaji
            editorBridge?.setComposingText(nextCand.text + trailing)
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
        clearSwipeState()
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
        editorBridge?.setComposingText(rawKana)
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
            if (lastSwipeInsertedLength > 0) {
                editorBridge?.replacePrecedingText(lastSwipeInsertedLength, candidate.text)
                lastSwipeInsertedLength = candidate.text.length
            }
            val selectedIdx = state.candidates.indexOfFirst { it.text == candidate.text }.coerceAtLeast(0)
            _uiState.update { it.copy(selectedCandidateIndex = selectedIdx) }
            return
        }
        llmJob?.cancel()
        editorBridge?.commitText(candidate.text)
        if (!state.isPasswordField && candidate.reading.isNotEmpty() && candidate.source != CandidateSource.LITERAL) {
            converter.learnSelection(candidate.reading, candidate.text)
            scope.launch { onPersistHistory() }
        }
        clearComposingInternal(commitToEditor = false)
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
            replacePrecedingExact(from, current.rawText)
            _uiState.update {
                it.copy(lastVoiceInsert = current.copy(isPolishedApplied = false, statusMessage = "原文へ戻しました"))
            }
            return
        }

        val cached = current.polishedText
        if (cached != null) {
            replacePrecedingExact(current.rawText, cached)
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
                replacePrecedingExact(current.rawText, valid)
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
        if (_uiState.value.lastVoiceInsert != null) {
            voicePolishJob?.cancel()
            _uiState.update { it.copy(lastVoiceInsert = null) }
        }
    }

    /**
     * 任意アプリ上でユーザーがテキストを範囲選択した際に呼び出される。
     * コピペ目的の選択だけで巨大な LFM モデルが勝手に起動しないよう、
     * ここでは軽量な辞書候補のみ即表示し、LLM 再変換はユーザーの明示タップ（triggerSelectionLlmReconvert）で実行する。
     */
    fun onEditorSelectionChanged(
        selectedText: String,
        leftContext: String = "",
        rightContext: String = "",
    ) {
        val state = _uiState.value
        if (state.isPasswordField || state.hasComposing) {
            clearSelectionReconvert()
            return
        }

        val trimmed = selectedText.trim()
        if (trimmed.isEmpty() || trimmed.length > 80) {
            selectionJob?.cancel()
            _uiState.update { cur ->
                val prev = cur.selectionReconvert
                if (prev?.undoOriginal != null) {
                    cur.copy(
                        selectionReconvert = SelectionReconvertState(
                            undoOriginal = prev.undoOriginal,
                            undoReplaced = prev.undoReplaced,
                        )
                    )
                } else {
                    cur.copy(selectionReconvert = null)
                }
            }
            return
        }

        if (state.selectionReconvert?.selectedText == trimmed) return

        selectionJob?.cancel()
        val isPureKana = isPureJapaneseKana(trimmed)
        val reading = if (isPureKana) KanaUtils.katakanaToHiragana(trimmed) else ""

        val immediateCandidates = if (isPureKana && reading.isNotEmpty()) {
            converter.convert(
                ConversionRequest(
                    reading = reading,
                    enableFuzzy = currentSettings.enableFuzzyTyping,
                    maxCandidates = 10,
                )
            ).filter { it.text != trimmed }
        } else {
            emptyList()
        }

        _uiState.update {
            it.copy(
                selectionReconvert = SelectionReconvertState(
                    selectedText = trimmed,
                    leftContext = leftContext,
                    rightContext = rightContext,
                    candidates = immediateCandidates,
                    isThinking = false,
                    hasTriggeredLlm = false,
                )
            )
        }
    }

    /**
     * 選択再変換ストリップ上の「AI再変換」ボタン押下時に、zenz / LFM で文脈候補を生成する。
     */
    fun triggerSelectionLlmReconvert() {
        val active = _uiState.value.selectionReconvert ?: return
        val trimmed = active.selectedText
        if (trimmed.isEmpty() || active.isThinking) return

        val isPureKana = isPureJapaneseKana(trimmed)
        val reading = if (isPureKana) KanaUtils.katakanaToHiragana(trimmed) else ""

        selectionJob?.cancel()
        _uiState.update { cur ->
            val currentActive = cur.selectionReconvert ?: return@update cur
            cur.copy(
                selectionReconvert = currentActive.copy(
                    isThinking = true,
                    hasTriggeredLlm = true,
                )
            )
        }

        selectionJob = scope.launch {
            val llmTexts = mutableListOf<String>()
            if (isPureKana && reading.isNotEmpty() && _uiState.value.zenzReady && currentSettings.enableZenzLlm) {
                val zenzList = runCatching { zenzConvertCandidates(reading, active.leftContext) }
                    .getOrDefault(emptyList())
                llmTexts.addAll(zenzList)
            }
            if (!isPureKana || llmTexts.isEmpty()) {
                val ctxList = runCatching {
                    reconvertSelectionLlm(trimmed, active.leftContext, active.rightContext)
                }.getOrDefault(emptyList())
                llmTexts.addAll(ctxList)
            }

            val llmCandidates = llmTexts
                .map { it.trim() }
                .filter { it.isNotEmpty() && it != trimmed }
                .distinct()
                .mapIndexed { idx, text ->
                    Candidate(
                        text = text,
                        reading = reading,
                        score = 100 + idx * 10,
                        source = CandidateSource.LOCAL_LLM,
                    )
                }

            _uiState.update { cur ->
                val latest = cur.selectionReconvert
                if (latest?.selectedText != trimmed) {
                    cur
                } else {
                    val merged = converter.mergeExternalCandidates(latest.candidates, llmCandidates, maxCandidates = 12)
                    cur.copy(
                        selectionReconvert = latest.copy(
                            candidates = merged,
                            isThinking = false,
                        )
                    )
                }
            }
        }
    }

    /**
     * 選択範囲に対する変換候補をタップして選択箇所だけを差し替える。
     */
    fun onSelectReconvertCandidate(candidate: Candidate) {
        val active = _uiState.value.selectionReconvert ?: return
        val original = active.selectedText
        if (original.isEmpty()) return
        selectionJob?.cancel()
        editorBridge?.commitText(candidate.text)
        if (!_uiState.value.isPasswordField && candidate.reading.isNotEmpty() && candidate.source != CandidateSource.LITERAL) {
            converter.learnSelection(candidate.reading, candidate.text)
            scope.launch { onPersistHistory() }
        }
        _uiState.update {
            it.copy(
                selectionReconvert = SelectionReconvertState(
                    undoOriginal = original,
                    undoReplaced = candidate.text,
                )
            )
        }
    }

    fun undoLastSelectionReconvert() {
        val active = _uiState.value.selectionReconvert ?: return
        val original = active.undoOriginal ?: return
        val replaced = active.undoReplaced ?: return
        replacePrecedingExact(replaced, original)
        _uiState.update { it.copy(selectionReconvert = null) }
    }

    fun clearSelectionReconvert() {
        if (_uiState.value.selectionReconvert != null) {
            selectionJob?.cancel()
            _uiState.update { it.copy(selectionReconvert = null) }
        }
    }

    private fun replacePrecedingExact(expectedSuffix: String, replacement: String): Boolean {
        val bridge = editorBridge ?: return false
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
        val reading = if (state.pendingRomaji == "n") state.composingKana + "ん" else state.composingKana
        val useConverted = (state.isCandidateCycling || isLiveModeActive(state)) && state.liveConvertedText.isNotEmpty()
        val flushed = if (useConverted) {
            val suffix = if (state.pendingRomaji == "n") "" else state.pendingRomaji
            state.liveConvertedText + suffix
        } else if (state.pendingRomaji == "n") {
            state.composingKana + "ん"
        } else {
            state.composingKana + state.pendingRomaji
        }

        if (flushed.isNotEmpty()) {
            editorBridge?.commitText(flushed)
            if (explicitCommit && !state.isPasswordField && reading.length >= 2 && flushed != reading) {
                converter.learnSelection(reading, flushed)
                scope.launch { onPersistHistory() }
            }
        }
        clearComposingInternal(commitToEditor = false)
    }

    private fun clearComposingInternal(commitToEditor: Boolean) {
        llmJob?.cancel()
        lastSwipeInsertedLength = 0
        lastSwipePrependedSpace = false
        if (!commitToEditor) {
            editorBridge?.setComposingText("")
        }
        _uiState.update {
            it.copy(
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

        // ライブ変換時の長文スライディング自動確定は 36 文字以上の超長文のみに緩和
        var activeKana = composingKana
        var activeRawRomaji = rawRomajiBuffer
        if (liveEnabled && pendingRomaji.isEmpty() && activeKana.length >= SLIDING_COMMIT_THRESHOLD) {
            val splitIndex = findSlidingCommitBoundary(activeKana)
            if (splitIndex in 6 until activeKana.length - 4) {
                val headReading = activeKana.substring(0, splitIndex)
                val headCandidates = converter.convert(
                    ConversionRequest(
                        reading = headReading,
                        enableFuzzy = false,
                        maxCandidates = 4,
                    )
                )
                val headText = selectBestLiveText(headReading, headCandidates)
                editorBridge?.commitText(headText)
                activeKana = activeKana.substring(splitIndex)
                activeRawRomaji = ""
            }
        }

        val readingForLookup = if (pendingRomaji == "n") activeKana + "ん" else activeKana
        val baseCandidates = converter.convert(
            ConversionRequest(
                reading = readingForLookup,
                rawRomaji = activeRawRomaji,
                enableFuzzy = currentSettings.enableFuzzyTyping,
            )
        )

        val liveText = if (liveEnabled && activeKana.length >= 2) {
            selectBestLiveText(readingForLookup, baseCandidates)
        } else {
            ""
        }

        val display = if (liveEnabled && liveText.isNotEmpty()) {
            liveText + pendingRomaji
        } else {
            activeKana + pendingRomaji
        }
        editorBridge?.setComposingText(display)

        val selectedIdx = if (liveEnabled && liveText.isNotEmpty()) {
            baseCandidates.indexOfFirst { it.text == liveText }.coerceAtLeast(0)
        } else {
            0
        }

        _uiState.update {
            it.copy(
                composingKana = activeKana,
                liveConvertedText = liveText,
                selectedCandidateIndex = selectedIdx,
                isCandidateCycling = false,
                userCycledCandidate = false,
                pendingRomaji = pendingRomaji,
                rawRomajiBuffer = activeRawRomaji,
                candidates = baseCandidates,
                isLlmThinking = false,
            )
        }

        scheduleLocalLlmConversion(readingForLookup)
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
            val currentDisplay = _uiState.value.displayComposing
            val rawBefore = editorBridge?.getPrecedingContext(32 + currentDisplay.length).orEmpty()
            val leftContext = if (currentDisplay.isNotEmpty() && rawBefore.endsWith(currentDisplay)) {
                rawBefore.dropLast(currentDisplay.length).takeLast(32)
            } else {
                rawBefore.takeLast(32)
            }
            val generatedList = runCatching { zenzConvertCandidates(reading, leftContext) }
                .getOrDefault(emptyList())
                .map { it.trim() }
                .filter { it.isNotBlank() && it != reading }
                .distinct()

            _uiState.update { current ->
                val currentReading = if (current.pendingRomaji == "n") current.composingKana + "ん" else current.composingKana
                if (currentReading != reading) {
                    current.copy(isLlmThinking = false)
                } else if (generatedList.isNotEmpty()) {
                    val llmCandidates = generatedList.mapIndexed { idx, text ->
                        Candidate(
                            text = text,
                            reading = reading,
                            score = 100 + idx * 10,
                            source = CandidateSource.LOCAL_LLM,
                        )
                    }
                    val topGenerated = generatedList.first()
                    val merged = converter.mergeExternalCandidates(current.candidates, llmCandidates)
                    val shouldApplyLive = isLiveModeActive(current) && !current.userCycledCandidate && !current.isCandidateCycling
                    if (shouldApplyLive) {
                        editorBridge?.setComposingText(topGenerated + current.pendingRomaji)
                    }
                    current.copy(
                        candidates = merged,
                        liveConvertedText = if (shouldApplyLive) topGenerated else current.liveConvertedText,
                        selectedCandidateIndex = if (shouldApplyLive) {
                            merged.indexOfFirst { it.text == topGenerated }.coerceAtLeast(0)
                        } else {
                            current.selectedCandidateIndex
                        },
                        isLlmThinking = false,
                    )
                } else {
                    current.copy(isLlmThinking = false)
                }
            }
        }
    }

    private fun isLiveModeActive(state: ImeUiState): Boolean {
        return currentSettings.enableLiveConversion && !state.isPasswordField
    }

    private fun isPureJapaneseKana(text: String): Boolean {
        return text.isNotEmpty() && text.all { ch ->
            ch in '\u3041'..'\u3096' || ch in '\u30A1'..'\u30F6' || ch == 'ー'
        }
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

    private fun findSlidingCommitBoundary(kana: String): Int {
        val particles = setOf('は', 'が', 'を', 'に', 'で', 'と', 'も', 'の', 'て', 'へ')
        val searchEnd = minOf(kana.length - 8, 22)
        for (i in searchEnd downTo 8) {
            if (kana[i] in particles) {
                return i + 1
            }
        }
        return minOf(16, kana.length - 8)
    }

    companion object {
        private const val SLIDING_COMMIT_THRESHOLD = 36
    }
}
