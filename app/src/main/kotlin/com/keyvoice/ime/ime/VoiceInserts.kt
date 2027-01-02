package com.keyvoice.ime.ime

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
    private val dictationVariants: suspend (String) -> List<String>,
    private val dictationSuspects: suspend (String) -> List<Suspect>,
    /** 音声を別のモデルで聞き直して、文と食い違った箇所。時間がかかる。 */
    private val heardDifferently: suspend (text: String, raw: String) -> List<Suspect>,
    private val settings: () -> com.keyvoice.ime.data.KeyVoiceSettings,
    private val rewriteDictation: suspend (String) -> String?,
    private val precedes: (String) -> Boolean,
    private val replacePrecedingExact: (expected: String, replacement: String) -> Boolean,
    private val notifyUser: (String) -> Unit = {},
    private val dictationGuesses: suspend (String) -> List<String> = { emptyList() },
    private val learnGuess: (raw: String, chosen: String, undo: Boolean) -> Unit = { _, _, _ -> },
    private val phraseAt: suspend (text: String, offset: Int) -> DictationPhrase?,
    private val returnCursor: () -> Unit,
    /** カーソルを、入れた本文の末尾から指定の文字数だけ戻す。 */
    private val parkCursor: (Int) -> Unit,
    private val learnPhrase: (reading: String, text: String) -> Unit,
) {
    private var chunkJob: Job? = null
    private var suspectJob: Job? = null
    private var rewriteJob: Job? = null
    private var guessJob: Job? = null
    private var phraseJob: Job? = null
    /** 推測を選んで覚えた文。別の候補に選び直したら取り消す。 */
    private var learnedGuess: String? = null
    /** 今回の音声入力で、カーソルの前へ続けて入れた本文。 */
    private var session = ""

    fun startDictationSession() {
        session = ""
    }

    /** 区切りを入れる前にカーソルを末尾へ戻し、自分で選んでいた文節を返す。 */
    fun suspendPhrase(): DictationPhrase? {
        val chunk = _uiState.value.dictationChunk ?: return null
        returnCursor()
        return chunk.phrase?.takeIf { it.picked }
    }

    fun rememberDictation(text: String, raw: String, kept: DictationPhrase? = null) {
        // 間に手で入力した文があれば、そこから数え直す。
        val continued = session.isNotEmpty() && precedes(session + text)
        session = if (continued) session + text else text
        dismissDictationChunk()
        val phrase = kept?.takeIf { continued }
        _uiState.update { it.copy(dictationChunk = DictationChunk(text, raw, phrase = phrase)) }
        if (phrase != null) park(phrase) else selectDefault()
        findSuspects(text)
    }

    /** 話し終えた時点の全文を記録する。 */
    fun finishDictationSession() {
        val chunk = _uiState.value.dictationChunk ?: return
        returnCursor()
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
            // 先に全文の候補を作る。整形モデルと同時に動かすと、候補が大きく遅れる。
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
            returnCursor()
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
        updateChunk {
            it.copy(suspects = emptyList(), phrase = null, rewrite = rewrite.copy(applied = text == rewrite.text, open = false))
        }
        selectDefault()
    }

    private fun findSuspects(text: String) {
        suspectJob?.cancel()
        val current = settings()
        if (!current.detectSuspects && !current.secondHearing) return
        val raw = _uiState.value.dictationChunk?.raw ?: return
        suspectJob = scope.launch {
            val found = if (current.detectSuspects) orNull { dictationSuspects(text) }.orEmpty() else emptyList()
            showSuspects(text, found)
            if (!current.secondHearing) return@launch
            val heard = orNull { heardDifferently(text, raw) }.orEmpty()
            if (heard.isEmpty()) return@launch
            // 音声の裏付けがある聞き直しを優先する。
            val rest = found.filter { a -> heard.none { it.start < a.end && a.start < it.end } }
            showSuspects(text, (heard + rest).sortedBy { it.start })
        }
    }

    private fun showSuspects(text: String, found: List<Suspect>) {
        var applied = false
        updateChunk { chunk ->
            applied = chunk.text == text && chunk.rewrite?.applied != true
            if (!applied) chunk else chunk.copy(suspects = found, phrase = chunk.phrase?.let { withSuspects(it, found, text) })
        }
        // 自分で選んでいなければ、誤りらしい語のある文節へ移る。
        if (applied && found.any { it.sure } && _uiState.value.dictationChunk?.phrase?.picked != true) selectDefault()
    }

    /** 一覧を開き、直前の区切りの全文候補を作る。 */
    fun convertDictationChunk() {
        val chunk = _uiState.value.dictationChunk ?: return
        if (chunk.open) return
        updateChunk { it.copy(open = true) }
        // 全文を差し替えた後は、直前の区切りだけを作り直せない。語の候補だけを見せる。
        if (chunk.rewrite?.applied == true) return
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
        updateChunk { it.copy(text = text, open = false, suspects = emptyList(), phrase = null) }
        selectDefault()
        findSuspects(text)
        // 整える対象の全文が変わったので作り直す。
        if (chunk.rewrite != null) offerRewrite()
    }

    /** 今回の音声入力の、末尾から [back] 文字戻った所の文節を選ぶ。カーソルは触れた位置に残す。 */
    fun selectPhrase(back: Int): Boolean {
        if (_uiState.value.dictationChunk == null || back !in 1..session.length) return false
        updateChunk { it.copy(open = false) }
        find(session.length - back, picked = true)
        return true
    }

    /** 触れた後に末尾へ戻った。選ぶ前の状態にする。 */
    fun releasePhrase() {
        if (_uiState.value.dictationChunk?.phrase?.picked == true) selectDefault()
    }

    /**
     * 左右キーで隣の文節へ移る。文節を選んでいなければ false。
     * 最後の文節から右へ出たら帯を閉じ、そのまま続きを打てるようにする。
     */
    fun movePhrase(delta: Int): Boolean {
        val phrase = _uiState.value.dictationChunk?.phrase ?: return false
        val offset = if (delta > 0) (phrase.end until session.length).firstOrNull { session[it].isLetterOrDigit() }
        else (phrase.start - 1 downTo 0).firstOrNull { session[it].isLetterOrDigit() }
        when {
            offset != null -> find(offset, picked = true, park = true)
            delta > 0 -> {
                returnCursor()
                dismissDictationChunk()
            }
        }
        return true
    }

    /** 誤りらしい語のある文節、なければ末尾の文節を選ぶ。カーソルは動かさない。 */
    private fun selectDefault() {
        val chunk = _uiState.value.dictationChunk ?: return
        val suspect = chunk.suspects.firstOrNull { it.sure }
        val offset = if (suspect != null && session.endsWith(chunk.text)) session.length - chunk.text.length + suspect.start
        else session.indexOfLast { it.isLetterOrDigit() }
        if (offset >= 0) find(offset, picked = false)
    }

    private fun find(offset: Int, picked: Boolean, park: Boolean = false) {
        val text = session
        phraseJob?.cancel()
        phraseJob = scope.launch {
            val found = orNull { phraseAt(text, offset) }?.copy(picked = picked)
            if (text != session) return@launch
            updateChunk { it.copy(phrase = found?.let { phrase -> withSuspects(phrase, it.suspects, it.text) }) }
            if (park && found != null) park(found)
        }
    }

    /** 誤りらしい語の直し先を、今の表記のすぐ後に並べる。 */
    private fun withSuspects(phrase: DictationPhrase, suspects: List<Suspect>, chunk: String): DictationPhrase {
        if (!session.endsWith(chunk)) return phrase
        val base = session.length - chunk.length
        val word = phrase.options.first()
        val fixed = suspects.mapNotNull {
            val from = base + it.start - phrase.start
            val to = base + it.end - phrase.start
            if (from < 0 || to > word.length) null else word.replaceRange(from, to, it.replacement)
        }
        return phrase.copy(options = (listOf(word) + fixed + phrase.options).distinct())
    }

    /** 選んだ文節の後ろにカーソルを置く。末尾の文節なら末尾のまま。 */
    private fun park(phrase: DictationPhrase) {
        val rest = session.substring(phrase.end)
        if (rest.none { it.isLetterOrDigit() }) returnCursor() else parkCursor(rest.length)
    }

    fun choosePhrase(text: String) {
        val chunk = _uiState.value.dictationChunk ?: return
        val phrase = chunk.phrase ?: return
        val old = session
        if (text == phrase.options.first()) return closeDictationVariants()
        if (!replace(old.substring(phrase.start), text + old.substring(phrase.end))) return
        session = old.replaceRange(phrase.start, phrase.end, text)
        learnPhrase(phrase.reading, text)
        // 直前の区切りの中なら、区切りの本文も合わせる。前の区切りにまたがる文節は対象を作り直す。
        val start = old.length - chunk.text.length
        val inside = old.endsWith(chunk.text) && phrase.end > start
        val changed = if (inside) session.substring(minOf(start, phrase.start)) else chunk.text
        val chosen = phrase.copy(end = phrase.start + text.length,
            options = (listOf(text) + phrase.options).distinct(), picked = true)
        updateChunk {
            it.copy(text = changed, phrase = chosen, open = false, suspects = if (inside) emptyList() else it.suspects)
        }
        if (inside) findSuspects(changed)
        if (chunk.rewrite != null) offerRewrite()
        park(chosen)
    }

    /** 区切りの後ろが変わっていたら、別の場所を書き換えないように何もしない。 */
    private fun replace(from: String, to: String): Boolean {
        returnCursor()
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
        phraseJob?.cancel()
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
}
