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
    private val replacePrecedingExact: (expected: String, replacement: String) -> Boolean,
    private val notifyUser: (String) -> Unit = {},
) {
    private var polishJob: Job? = null
    private var chunkJob: Job? = null

    fun rememberDictation(text: String) {
        _uiState.update { it.copy(dictationChunk = DictationChunk(text)) }
    }

    /** 直前の区切りの全文候補を作って一覧を開く。 */
    fun convertDictationChunk() {
        val chunk = _uiState.value.dictationChunk ?: return
        if (chunk.open) return
        _uiState.update { it.copy(dictationChunk = chunk.copy(open = true)) }
        // 選び直すときは、最初に認識した文の候補をそのまま出す。
        if (chunk.variants != null) return
        chunkJob?.cancel()
        chunkJob = scope.launch {
            val variants = try {
                dictationVariants(chunk.raw)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            _uiState.update { state ->
                if (state.dictationChunk?.raw != chunk.raw) state
                else state.copy(dictationChunk = state.dictationChunk.copy(variants = variants))
            }
        }
    }

    fun chooseDictationVariant(text: String) {
        val chunk = _uiState.value.dictationChunk ?: return
        if (text == chunk.text) return closeDictationVariants()
        // 区切りの後ろが変わっていたら、別の場所を書き換えないように何もしない。
        if (replacePrecedingExact(chunk.text, text)) {
            _uiState.update { it.copy(dictationChunk = chunk.copy(text = text, open = false)) }
        } else {
            dismissDictationChunk()
            notifyUser("入力欄の文面が変わっているため差し替えられません")
        }
    }

    /** 一覧だけを閉じ、差し替えの対象は残す。 */
    fun closeDictationVariants() {
        val chunk = _uiState.value.dictationChunk ?: return
        if (chunk.variants == null) chunkJob?.cancel()
        _uiState.update { it.copy(dictationChunk = chunk.copy(open = false)) }
    }

    fun dismissDictationChunk() {
        chunkJob?.cancel()
        _uiState.update { it.copy(dictationChunk = null) }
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
