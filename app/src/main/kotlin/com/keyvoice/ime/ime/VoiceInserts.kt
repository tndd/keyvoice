package com.keyvoice.ime.ime

import com.keyvoice.ai.llm.PolishResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 直前に音声で入力した本文を覚え、整形・原文への復元・全文候補への差し替えを行う。 */
internal class VoiceInserts(
    private val _uiState: MutableStateFlow<ImeUiState>,
    private val scope: CoroutineScope,
    private val polishVoice: suspend (rawText: String) -> PolishResult?,
    private val dictationVariants: suspend (String) -> List<String>,
    private val dictationSuspects: suspend (String) -> List<Suspect>,
    private val settings: () -> com.keyvoice.ime.data.KeyVoiceSettings,
    private val rewriteDictation: suspend (String) -> String?,
    private val precedes: (String) -> Boolean,
    private val replacePrecedingExact: (expected: String, replacement: String) -> Boolean,
    private val notifyUser: (String) -> Unit = {},
    private val dictationGuesses: suspend (String) -> List<String> = { emptyList() },
    private val learnGuess: (raw: String, chosen: String, undo: Boolean) -> Unit = { _, _, _ -> },
) {
    private var polishJob: Job? = null
    private var chunkJob: Job? = null
    private var suspectJob: Job? = null
    private var rewriteJob: Job? = null
    private var guessJob: Job? = null
    /** 推測を選んで覚えた文。別の候補に選び直したら取り消す。 */
    private var learnedGuess: String? = null
    /** 今回の音声入力で、カーソルの前へ続けて入れた本文。 */
    private var session = ""

    fun startDictationSession() {
        session = ""
    }

    fun rememberDictation(text: String, raw: String) {
        // 間に手で入力した文があれば、そこから数え直す。
        session = if (session.isNotEmpty() && precedes(session + text)) session + text else text
        dismissDictationChunk()
        _uiState.update { it.copy(dictationChunk = DictationChunk(text, raw)) }
        findSuspects(text)
    }

    /** 話し終えた時点の全文を記録する。 */
    fun finishDictationSession() {
        val chunk = _uiState.value.dictationChunk ?: return
        if (chunk.rewrite != null || !session.endsWith(chunk.text) || !precedes(session)) return
        offerRewrite()
    }

    private fun offerRewrite() {
        rewriteJob?.cancel()
        if (settings().autoRewrite) startRewrite(session, manual = false)
        else updateChunk { it.copy(rewrite = DictationRewrite(session, awaitingTap = true)) }
    }

    private fun startRewrite(source: String, manual: Boolean) {
        rewriteJob?.cancel()
        updateChunk { it.copy(rewrite = DictationRewrite(source)) }
        rewriteJob = scope.launch {
            // 先に「変換」の候補を作る。整形モデルと同時に動かすと、候補が大きく遅れる。
            if (!manual) prepareVariants()?.join()
            val output = orNull { rewriteDictation(source) }
            val result = output?.takeIf { it.isNotBlank() && it != source }
            if (manual && result == null) notifyUser(if (output == null) "整形できませんでした" else "変更はありません")
            updateChunk { chunk ->
                if (chunk.rewrite?.source != source) chunk
                else chunk.copy(rewrite = result?.let { DictationRewrite(source, it, open = manual && !chunk.open) })
            }
        }
    }

    fun openRewrite() {
        val rewrite = _uiState.value.dictationChunk?.rewrite ?: return
        if (rewrite.awaitingTap) {
            if (!precedes(rewrite.source)) return dismissDictationChunk()
            startRewrite(rewrite.source, manual = true)
        } else if (rewrite.text != null) {
            updateChunk { it.copy(open = false, rewrite = rewrite.copy(open = true)) }
        }
    }

    /** 全文を、整えた案か元の文へ差し替える。 */
    fun chooseRewrite(text: String) {
        val chunk = _uiState.value.dictationChunk ?: return
        val rewrite = chunk.rewrite ?: return
        if (text == rewrite.current) return closeDictationVariants()
        if (!replace(rewrite.current, text)) return
        session = text
        suspectJob?.cancel()
        updateChunk { it.copy(suspects = emptyList(), rewrite = rewrite.copy(applied = text == rewrite.text, open = false)) }
    }

    private fun findSuspects(text: String) {
        suspectJob?.cancel()
        if (!settings().detectSuspects) return
        suspectJob = scope.launch {
            val found = orNull { dictationSuspects(text) }.orEmpty()
            updateChunk { if (it.text == text && it.rewrite?.applied != true) it.copy(suspects = found) else it }
        }
    }

    /** 直前の区切りの全文候補を作って一覧を開く。 */
    fun convertDictationChunk() {
        val chunk = _uiState.value.dictationChunk ?: return
        if (chunk.open || chunk.rewrite?.applied == true) return
        updateChunk { it.copy(open = true) }
        val variants = prepareVariants()
        if (chunk.guesses != null || guessJob?.isActive == true) return
        // 推測は時間がかかるので、変換候補を先に見せる。
        guessJob = scope.launch {
            variants?.join()
            val guesses = orNull { dictationGuesses(chunk.source) }.orEmpty()
            updateChunk { if (it.source == chunk.source) it.copy(guesses = guesses - it.variants.orEmpty().toSet()) else it }
        }
    }

    /** 候補がなければ作り始める。選び直すときは、最初に入力した文の候補をそのまま使う。 */
    private fun prepareVariants(): Job? {
        val chunk = _uiState.value.dictationChunk ?: return null
        if (chunk.variants != null) return null
        chunkJob?.takeIf { it.isActive }?.let { return it }
        return scope.launch {
            val variants = orNull { dictationVariants(chunk.source) }.orEmpty()
            updateChunk { if (it.source == chunk.source) it.copy(variants = variants) else it }
        }.also { chunkJob = it }
    }

    fun chooseDictationVariant(text: String) {
        val chunk = _uiState.value.dictationChunk ?: return
        if (text == chunk.text) return closeDictationVariants()
        if (!replace(chunk.text, text)) return
        session = if (session.endsWith(chunk.text)) session.dropLast(chunk.text.length) + text else text
        learnedGuess?.let { learnGuess(chunk.source, it, true) }
        learnedGuess = text.takeIf { it in chunk.guesses.orEmpty() && _uiState.value.allowLearning }
        learnedGuess?.let { learnGuess(chunk.source, it, false) }
        updateChunk { it.copy(text = text, open = false, suspects = emptyList()) }
        findSuspects(text)
        // 整える対象の全文が変わったので作り直す。
        if (chunk.rewrite != null) offerRewrite()
    }

    /** 区切りの後ろが変わっていたら、別の場所を書き換えないように何もしない。 */
    private fun replace(from: String, to: String): Boolean {
        if (replacePrecedingExact(from, to)) return true
        dismissDictationChunk()
        notifyUser("入力欄の文面が変わっているため差し替えられません")
        return false
    }

    /** 一覧だけを閉じ、差し替えの対象は残す。 */
    fun closeDictationVariants() {
        updateChunk { it.copy(open = false, rewrite = it.rewrite?.copy(open = false)) }
    }

    fun dismissDictationChunk() {
        chunkJob?.cancel()
        suspectJob?.cancel()
        rewriteJob?.cancel()
        guessJob?.cancel()
        learnedGuess = null
        _uiState.update { it.copy(dictationChunk = null) }
    }

    private fun updateChunk(transform: (DictationChunk) -> DictationChunk) {
        _uiState.update { state -> state.copy(dictationChunk = state.dictationChunk?.let(transform)) }
    }

    /** 候補作りの失敗は、候補なしとして扱う。 */
    private suspend fun <T> orNull(block: suspend () -> T): T? = try {
        block()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /** 入力する本文を決め、後から切り替えられるように覚える。 */
    fun record(rawText: String, polishedText: String?, alreadyPolished: Boolean, statusMessage: String): String {
        polishJob?.cancel()
        val polished = polishedText?.takeIf { it.isNotBlank() && it != rawText }
        val usePolished = alreadyPolished && polished != null
        _uiState.update {
            it.copy(lastVoiceInsert = LastVoiceInsert(rawText, polished, usePolished, statusMessage = statusMessage))
        }
        return if (usePolished) polished!! else rawText
    }

    /**
     * 直前に音声入力したテキストに対して、任意で AI 整形または原文復元をトグル適用する。
     */
    fun togglePolish() {
        val current = _uiState.value.lastVoiceInsert ?: return
        if (current.isPolishing) return

        if (current.isPolishedApplied) {
            val from = current.polishedText ?: return
            if (!replacePrecedingExact(from, current.rawText)) return dismiss()
            _uiState.update {
                it.copy(lastVoiceInsert = current.copy(isPolishedApplied = false, statusMessage = "原文へ戻しました"))
            }
            return
        }

        val cached = current.polishedText
        if (cached != null) {
            if (!replacePrecedingExact(current.rawText, cached)) return dismiss()
            _uiState.update {
                it.copy(lastVoiceInsert = current.copy(isPolishedApplied = true, statusMessage = "整形を適用しました"))
            }
            return
        }

        polishJob?.cancel()
        _uiState.update { it.copy(lastVoiceInsert = current.copy(isPolishing = true, statusMessage = "ローカルAIで校正中…")) }
        polishJob = scope.launch {
            val result = runCatching { polishVoice(current.rawText) }.getOrNull()
            val polished = result?.text?.trim()
            val status = result?.status.orEmpty()
            val valid = polished?.takeIf { it.isNotEmpty() && it != current.rawText }
            if (valid != null) {
                kotlin.coroutines.coroutineContext.ensureActive()
                if (!replacePrecedingExact(current.rawText, valid)) return@launch dismiss()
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

    fun dismiss() {
        dismissDictationChunk()
        if (_uiState.value.lastVoiceInsert != null) {
            polishJob?.cancel()
            _uiState.update { it.copy(lastVoiceInsert = null) }
        }
    }
}
