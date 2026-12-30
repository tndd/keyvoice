package com.keyvoice.ime.ime

import com.keyvoice.converter.Candidate
import com.keyvoice.converter.CandidateSource
import com.keyvoice.converter.ConversionRequest
import com.keyvoice.converter.KanaKanjiConverter
import com.keyvoice.converter.KanaUtils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal class SelectionReconverter(
    private val _uiState: MutableStateFlow<ImeUiState>,
    private val scope: CoroutineScope,
    private val converter: KanaKanjiConverter,
    private val editor: () -> ImeEditorBridge?,
    private val settings: () -> com.keyvoice.ime.data.KeyVoiceSettings,
    private val zenzConvertCandidates: suspend (String, String) -> List<String>,
    private val reconvertSelectionLlm: suspend (String, String, String) -> List<String>,
    private val replacePrecedingExact: (String, String) -> Boolean,
    private val onPersistHistory: suspend () -> Unit,
) {
    private var selectionJob: Job? = null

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

        state.selectionReconvert?.let { if (it.selectedText == selectedText && it.leftContext == leftContext && it.rightContext == rightContext) return }

        selectionJob?.cancel()
        val isPureKana = isPureJapaneseKana(trimmed)
        val reading = if (isPureKana) KanaUtils.katakanaToHiragana(trimmed) else ""

        val immediateCandidates = if (isPureKana && reading.isNotEmpty()) {
            converter.convert(
                ConversionRequest(
                    reading = reading,
                    enableFuzzy = settings().enableFuzzyTyping,
                    maxCandidates = 10,
                )
            ).filter { it.text != trimmed }
        } else {
            emptyList()
        }

        _uiState.update {
            it.copy(
                selectionReconvert = SelectionReconvertState(
                    selectedText = selectedText,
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
        val trimmed = active.selectedText.trim()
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
            if (isPureKana && reading.isNotEmpty() && _uiState.value.zenzReady && settings().enableZenzLlm) {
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

            kotlin.coroutines.coroutineContext.ensureActive()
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
                if (latest?.selectedText != active.selectedText || latest.leftContext != active.leftContext || latest.rightContext != active.rightContext) {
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
        val replacement = original.takeWhile(Char::isWhitespace) + candidate.text + original.takeLastWhile(Char::isWhitespace)
        val bridge = editor() ?: return
        if (!bridge.selectionMatches(original)) return clearSelectionReconvert()
        bridge.commitText(replacement)
        if (_uiState.value.allowLearning && candidate.reading.isNotEmpty() && candidate.source != CandidateSource.LITERAL) {
            converter.learnSelection(candidate.reading, candidate.text)
            scope.launch { onPersistHistory() }
        }
        _uiState.update {
            it.copy(
                selectionReconvert = SelectionReconvertState(
                    undoOriginal = original,
                    undoReplaced = replacement,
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

    private fun isPureJapaneseKana(text: String): Boolean {
        return text.isNotEmpty() && text.all { ch ->
            ch in '\u3041'..'\u3096' || ch in '\u30A1'..'\u30F6' || ch == 'ー'
        }
    }

}
