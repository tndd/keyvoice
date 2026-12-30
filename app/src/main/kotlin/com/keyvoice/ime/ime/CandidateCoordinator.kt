package com.keyvoice.ime.ime

import com.keyvoice.converter.Candidate
import com.keyvoice.converter.CandidateSource
import com.keyvoice.converter.KanaKanjiConverter

/** 手動操作を開始したら表示順を固定し、遅れて届いた候補は末尾に足す。 */
internal object CandidateCoordinator {
    fun merge(
        converter: KanaKanjiConverter, state: ImeUiState, reading: String, texts: List<String>,
    ): ImeUiState {
        val done = state.copy(isLlmThinking = false)
        val current = state.composingKana + if (state.pendingRomaji == "n") "ん" else ""
        if (reading != current || texts.isEmpty() || state.isPasswordField) return done
        val extra = texts.mapIndexed { index, text ->
            Candidate(text = text, reading = reading, score = 100 + index * 10, source = CandidateSource.LOCAL_LLM)
        }
        if (state.isCandidateCycling || state.userCycledCandidate) {
            return done.copy(candidates = (state.candidates + extra).distinctBy { it.text })
        }
        val merged = converter.mergeExternalCandidates(state.candidates, extra)
        return done.copy(
            candidates = merged,
            liveConvertedText = if (state.isLiveConversionEnabled) merged.first().text else state.liveConvertedText,
            selectedCandidateIndex = 0,
        )
    }
}
