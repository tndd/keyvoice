package com.keyvoice.ime.ime

import com.keyvoice.ai.asr.VoiceSessionState
import com.keyvoice.converter.Candidate
import com.keyvoice.converter.CandidateSource
import com.keyvoice.converter.ConversionRequest
import com.keyvoice.converter.KanaKanjiConverter
import com.keyvoice.converter.KanaUtils
import com.keyvoice.converter.RomajiConverter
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
}

/**
 * KeyVoice の入力状態・従来変換・曖昧変換・非同期ローカルLLM候補マージを統括するコントローラ。
 */
class ImeController(
    private val converter: KanaKanjiConverter,
    private val scope: CoroutineScope,
    private val zenzConvert: suspend (reading: String, leftContext: String) -> String? = { _, _ -> null },
    private val onPersistHistory: suspend () -> Unit = {},
) {
    private val _uiState = MutableStateFlow(ImeUiState())
    val uiState: StateFlow<ImeUiState> = _uiState.asStateFlow()

    var editorBridge: ImeEditorBridge? = null
    private var currentSettings: KeyVoiceSettings = KeyVoiceSettings()
    private var llmJob: Job? = null

    fun applySettings(settings: KeyVoiceSettings) {
        currentSettings = settings
        _uiState.update { state ->
            state.copy(
                wideLayoutMode = settings.wideLayout,
            )
        }
    }

    fun updateCapabilities(asrReady: Boolean, zenzReady: Boolean, polishLlmReady: Boolean) {
        _uiState.update {
            it.copy(
                asrReady = asrReady,
                zenzReady = zenzReady,
                polishLlmReady = polishLlmReady,
            )
        }
    }

    fun updateScreenWidth(isWide: Boolean) {
        _uiState.update { it.copy(isWideScreen = isWide) }
    }

    fun updateVoiceState(voiceState: VoiceSessionState) {
        _uiState.update { it.copy(voiceState = voiceState) }
    }

    fun onStartInput(isPassword: Boolean, isNumericOrAscii: Boolean) {
        clearComposingInternal(commitToEditor = false)
        val initialLayout = when {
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
                shiftActive = false,
            )
        }
    }

    fun setInputMode(mode: InputMode) {
        if (mode == InputMode.VOICE && _uiState.value.hasComposing) {
            commitCurrentComposing()
        }
        _uiState.update { it.copy(inputMode = mode) }
    }

    fun setLayoutMode(layout: KeyboardLayoutMode) {
        if (_uiState.value.hasComposing) {
            commitCurrentComposing()
        }
        _uiState.update { it.copy(layoutMode = layout, inputMode = InputMode.KEYBOARD) }
    }

    fun cycleLayoutMode() {
        val next = when (_uiState.value.layoutMode) {
            KeyboardLayoutMode.FLICK_12KEY -> KeyboardLayoutMode.QWERTY_JP
            KeyboardLayoutMode.QWERTY_JP -> KeyboardLayoutMode.QWERTY_EN
            KeyboardLayoutMode.QWERTY_EN -> KeyboardLayoutMode.FLICK_12KEY
            KeyboardLayoutMode.SYMBOLS -> currentSettings.defaultLayout
        }
        setLayoutMode(next)
    }

    fun toggleShift() {
        _uiState.update { it.copy(shiftActive = !it.shiftActive) }
    }

    /**
     * 12キーフリックからのかな文字入力。
     */
    fun onFlickChar(ch: Char) {
        val state = _uiState.value
        if (state.isPasswordField) {
            editorBridge?.commitText(ch.toString())
            return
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
        val state = _uiState.value
        if (state.isPasswordField || state.layoutMode == KeyboardLayoutMode.QWERTY_EN || state.layoutMode == KeyboardLayoutMode.SYMBOLS) {
            val out = if (state.shiftActive && ch.isLetter()) ch.uppercaseChar() else ch
            editorBridge?.commitText(out.toString())
            if (state.shiftActive) {
                _uiState.update { it.copy(shiftActive = false) }
            }
            return
        }

        // 日本語ローマ字モード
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
     * 記号や句読点の直接入力。未確定文字列があれば先に確定する。
     */
    fun onDirectText(text: String) {
        if (_uiState.value.hasComposing) {
            commitCurrentComposing()
        }
        editorBridge?.commitText(text)
    }

    fun onBackspace() {
        val state = _uiState.value
        if (!state.hasComposing) {
            editorBridge?.deleteBackward()
            return
        }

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

    fun onSpace() {
        val state = _uiState.value
        if (state.hasComposing) {
            val top = state.candidates.firstOrNull()
            if (top != null) {
                onSelectCandidate(top)
            } else {
                commitCurrentComposing()
            }
        } else {
            val spaceChar = if (state.layoutMode == KeyboardLayoutMode.QWERTY_EN) " " else "　"
            editorBridge?.commitText(spaceChar)
        }
    }

    fun onEnter() {
        if (_uiState.value.hasComposing) {
            commitCurrentComposing()
        } else {
            editorBridge?.sendEnterAction()
        }
    }

    fun onSelectCandidate(candidate: Candidate) {
        val state = _uiState.value
        llmJob?.cancel()
        editorBridge?.commitText(candidate.text)
        if (!state.isPasswordField && candidate.reading.isNotEmpty()) {
            converter.learnSelection(candidate.reading, candidate.text)
            scope.launch { onPersistHistory() }
        }
        clearComposingInternal(commitToEditor = false)
    }

    fun commitVoiceResult(text: String) {
        if (text.isBlank()) return
        if (_uiState.value.hasComposing) {
            commitCurrentComposing()
        }
        editorBridge?.commitText(text)
    }

    private fun commitCurrentComposing() {
        val state = _uiState.value
        val flushed = if (state.pendingRomaji == "n") {
            state.composingKana + "ん"
        } else {
            state.displayComposing
        }
        if (flushed.isNotEmpty()) {
            editorBridge?.commitText(flushed)
        }
        clearComposingInternal(commitToEditor = false)
    }

    private fun clearComposingInternal(commitToEditor: Boolean) {
        llmJob?.cancel()
        if (!commitToEditor) {
            editorBridge?.setComposingText("")
        }
        _uiState.update {
            it.copy(
                composingKana = "",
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
        val display = composingKana + pendingRomaji
        editorBridge?.setComposingText(display)

        val readingForLookup = if (pendingRomaji == "n") composingKana + "ん" else composingKana
        val baseCandidates = converter.convert(
            ConversionRequest(
                reading = readingForLookup,
                rawRomaji = rawRomajiBuffer,
                enableFuzzy = currentSettings.enableFuzzyTyping,
            )
        )

        _uiState.update {
            it.copy(
                composingKana = composingKana,
                pendingRomaji = pendingRomaji,
                rawRomajiBuffer = rawRomajiBuffer,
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

        llmJob = scope.launch {
            // 連続打鍵中は待ってから推論を走らせる（180ms デバウンス）
            delay(180)
            _uiState.update { it.copy(isLlmThinking = true) }
            val leftContext = editorBridge?.getPrecedingContext(32).orEmpty()
            val generated = runCatching { zenzConvert(reading, leftContext) }.getOrNull()

            _uiState.update { current ->
                // 推論中にユーザー入力が進んでいたら結果を破棄
                val currentReading = if (current.pendingRomaji == "n") current.composingKana + "ん" else current.composingKana
                if (currentReading != reading) {
                    current.copy(isLlmThinking = false)
                } else if (!generated.isNullOrBlank()) {
                    val llmCandidate = Candidate(
                        text = generated,
                        reading = reading,
                        score = 100,
                        source = CandidateSource.LOCAL_LLM,
                    )
                    current.copy(
                        candidates = converter.mergeExternalCandidates(current.candidates, listOf(llmCandidate)),
                        isLlmThinking = false,
                    )
                } else {
                    current.copy(isLlmThinking = false)
                }
            }
        }
    }
}
