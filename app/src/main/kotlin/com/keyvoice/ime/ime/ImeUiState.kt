package com.keyvoice.ime.ime

import com.keyvoice.ai.asr.VoiceSessionState
import com.keyvoice.converter.Candidate
import com.keyvoice.ime.data.KeyboardLayoutMode
import com.keyvoice.ime.data.WideLayoutMode

data class SelectionReconvertState(
    val selectedText: String = "",
    val leftContext: String = "",
    val rightContext: String = "",
    val candidates: List<Candidate> = emptyList(),
    val isThinking: Boolean = false,
    val hasTriggeredLlm: Boolean = false,
    val undoOriginal: String? = null,
    val undoReplaced: String? = null,
) {
    val isVisible: Boolean
        get() = selectedText.isNotEmpty() || undoOriginal != null
}

/** Enter キーで実行される操作。入力欄の指定に合わせて表示を変える。 */
enum class EnterKey(val label: String) {
    NEWLINE("改行"),
    SEARCH("検索"),
    GO("移動"),
    SEND("送信"),
    DONE("完了"),
    NEXT("次へ"),
    PREVIOUS("前へ"),
}

data class ImeUiState(
    val enterKey: EnterKey = EnterKey.NEWLINE,
    /** 英字や数字から戻る先の、かなを打つ配列。 */
    val kanaLayout: KeyboardLayoutMode = KeyboardLayoutMode.FLICK_12KEY,
    val layoutMode: KeyboardLayoutMode = KeyboardLayoutMode.FLICK_12KEY,
    val wideLayoutMode: WideLayoutMode = WideLayoutMode.FULL_QWERTY,
    val flickDistanceDp: Int = 20,
    val dialDiameter: Int = 114,
    val dialOpacity: Int = 100,
    val guideDelayMs: Int = 500,
    val repeatDelayMs: Int = 800,
    val clipHistoryEnabled: Boolean = true,
    val inputSession: Int = 0,
    val landscapeKeysLeft: Boolean = false,
    val toolbar: List<com.keyvoice.ime.data.ToolbarItem> = com.keyvoice.ime.data.ToolbarItem.entries,
    val dictationChunk: DictationChunk? = null,
    val isDictating: Boolean = false,
    val dialDistance: Int = 100,
    val haptics: Boolean = true,
    val keyboardHeightScale: Float = 1.0f,
    val isWideScreen: Boolean = false,
    val isLiveConversionEnabled: Boolean = false,
    val isEnglishSwipeEnabled: Boolean = true,
    val isJapaneseSwipeEnabled: Boolean = true,
    val hasSegments: Boolean = false,
    /** タップして直している文節の、未確定文の中の範囲。 */
    val tapped: IntRange? = null,
    val composingKana: String = "",
    val liveConvertedText: String = "",
    val selectedCandidateIndex: Int = 0,
    val isCandidateCycling: Boolean = false,
    val userCycledCandidate: Boolean = false,
    val pendingRomaji: String = "",
    val rawRomajiBuffer: String = "",
    val candidates: List<Candidate> = emptyList(),
    val isLlmThinking: Boolean = false,
    val allowLearning: Boolean = true,
    val isPasswordField: Boolean = false,
    val shiftActive: Boolean = false,
    val voiceState: VoiceSessionState = VoiceSessionState.Idle,
    val selectionReconvert: SelectionReconvertState? = null,
    val zenzReady: Boolean = false,
) {
    val trailing: String get() = pendingRomaji.takeUnless { it == "n" }.orEmpty()
    val lookupReading: String get() = composingKana + if (pendingRomaji == "n") "ん" else ""
    val committedText: String get() = when {
        (isCandidateCycling || isLiveConversionEnabled) && liveConvertedText.isNotEmpty() -> liveConvertedText + trailing
        else -> lookupReading + trailing
    }
    val displayComposing: String
        get() = when {
            isCandidateCycling && liveConvertedText.isNotEmpty() -> liveConvertedText + trailing
            isLiveConversionEnabled && liveConvertedText.isNotEmpty() -> liveConvertedText + trailing
            else -> composingKana + pendingRomaji
        }

    val hasComposing: Boolean
        get() = hasSegments || composingKana.isNotEmpty() || pendingRomaji.isNotEmpty()
}

/**
 * 連続音声入力で直前に入力したひと区切り。[text] は入力欄にある文、[source] は入力した時点の文、
 * [raw] は認識した文。読点を自動で入れた場合は [source] と [raw] が異なる。
 */
data class DictationChunk(
    val text: String,
    val raw: String = text,
    val source: String = text,
    /** 変換候補の一覧を開いている。 */
    val open: Boolean = false,
    /** null は未生成。開いている間の null は生成中。 */
    val variants: List<String>? = null,
    /** 認識が崩れたとみて推測した文。null は未生成か生成中。 */
    val guesses: List<String>? = null,
    /** 別の表記のほうが自然な箇所。 */
    val suspects: List<Suspect> = emptyList(),
    /** 話し終えた全文をAIで整えた案。 */
    val rewrite: DictationRewrite? = null,
    /** 直している文節。音声で入れた直後は、末尾か誤りらしい語のある文節。 */
    val phrase: DictationPhrase? = null,
) {
    /** 一覧を開いている間は、次の区切りを入力せずに待つ。 */
    val isPanelOpen get() = open || rewrite?.open == true
}

/** 今回の音声入力の全文の [start] から [end] の手前までの文節と、その候補。先頭は今の表記。 */
data class DictationPhrase(
    val start: Int,
    val end: Int,
    val reading: String,
    val options: List<String>,
    /** タップや左右キーで自分で選んだ。続きの音声が入っても選んだままにする。 */
    val picked: Boolean = false,
    /** [options] のうち、聞き直した語。[reading] とは読みが違うので、学習や辞書からの削除に使わない。 */
    val heard: Set<String> = emptySet(),
)

/** [DictationChunk.text] の [start] から [end] の手前までは [replacement] のほうが自然。[sure] でなければ、あり得る別の表記。 */
data class Suspect(val start: Int, val end: Int, val replacement: String, val sure: Boolean = true)

/** [source] は話した全文、[text] は整えた案で、null はタップ待ちまたは作成中。 */
data class DictationRewrite(
    val source: String,
    val text: String? = null,
    val applied: Boolean = false,
    val awaitingTap: Boolean = false,
    val open: Boolean = false,
) {
    /** いま入力欄にある全文。 */
    val current get() = if (applied) text.orEmpty() else source
}
