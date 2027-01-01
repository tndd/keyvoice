package com.keyvoice.ime.ime

import com.keyvoice.converter.Candidate
import com.keyvoice.converter.CandidateSource
import com.keyvoice.converter.KanaKanjiConverter

/**
 * 遅れて届いたAI候補を足す。AIの1位が通常の候補にもあれば先頭へ移す。
 * 手動操作を開始した後は、並びを変えず末尾に足す。
 */
internal object CandidateCoordinator {
    fun merge(
        converter: KanaKanjiConverter, state: ImeUiState, reading: String, texts: List<String>,
    ): ImeUiState {
        val done = state.copy(isLlmThinking = false)
        val current = state.lookupReading
        if (reading != current || texts.isEmpty() || state.isPasswordField) return done
        val extra = texts.filter { it != reading }.mapIndexed { index, text ->
            Candidate(text = text, reading = reading, score = 100 + index * 10, source = CandidateSource.LOCAL_LLM)
        }
        if (state.isCandidateCycling || state.userCycledCandidate) {
            return done.copy(candidates = (state.candidates + extra).distinctBy { it.text })
        }
        val merged = converter.mergeExternalCandidates(
            converter.promoteAgreed(state.candidates, reading, texts.first()), extra,
        )
        return done.copy(
            candidates = merged,
            liveConvertedText = if (state.isLiveConversionEnabled) merged.first().text else state.liveConvertedText,
            selectedCandidateIndex = 0,
        )
    }
}
