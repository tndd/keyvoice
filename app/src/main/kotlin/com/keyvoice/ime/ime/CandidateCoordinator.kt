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

    /** 打ち間違いを直した候補（読みと表記）を、先頭の候補を動かさずに足す。 */
    fun addGuesses(state: ImeUiState, reading: String, guesses: List<Pair<String, String>>): ImeUiState {
        if (reading != state.lookupReading || state.isPasswordField) return state
        val known = state.candidates.mapTo(mutableSetOf()) { it.text }
        val extra = guesses.filter { known.add(it.second) }.map { (fixed, text) ->
            Candidate(text = text, reading = fixed, score = 0, source = CandidateSource.GUESS)
        }
        if (extra.isEmpty()) return state
        val at = if (state.isCandidateCycling || state.userCycledCandidate) state.candidates.size
            else minOf(BEFORE_GUESSES, state.candidates.size)
        return state.copy(candidates = state.candidates.take(at) + extra + state.candidates.drop(at))
    }

    /** 3番目より後ろでは、候補欄の端で切れて気づきにくい。 */
    private const val BEFORE_GUESSES = 1
}
