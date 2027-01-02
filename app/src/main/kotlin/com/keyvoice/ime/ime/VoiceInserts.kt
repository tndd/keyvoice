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
    private val heardDifferently: suspend (text: String, raw: String, before: String) -> List<Suspect>,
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
    /** 話し終えた。話している間は、前の区切りの直し先が見つかっても移らない。 */
    private var ended = false

    /** [session] の中の、ひと区切り。位置は本文を直すたびにずらす。 */
    private class Part(var start: Int, var end: Int, val raw: String, var job: Job? = null)

    /** [session] の [start] から [end] の手前までの直し先。[heard] は聞き直した結果で、元の語とは読みが違うことがある。 */
    private class Fix(var start: Int, var end: Int, val replacement: String, val sure: Boolean, val heard: Boolean) {
        fun overlaps(from: Int, to: Int) = start < to && from < end
    }

    private val parts = mutableListOf<Part>()
    private val fixes = mutableListOf<Fix>()
    /** 自分で表記を決めた箇所。直し先を出し直さない。 */
    private val settled = mutableListOf<Fix>()

    fun startDictationSession() {
        session = ""
        ended = false
        clearFixes()
    }

    private fun clearFixes() {
        parts.forEach { it.job?.cancel() }
        parts.clear()
        fixes.clear()
        settled.clear()
    }

    /** [session] の [start] から [end] の手前までを [text] にし、後ろの位置をずらす。 */
    private fun edit(start: Int, end: Int, text: String) {
        session = session.replaceRange(start, end, text)
        val delta = text.length - (end - start)
        parts.removeAll { part ->
            when {
                part.end <= start -> false
                part.start >= end -> { part.start += delta; part.end += delta; false }
                start >= part.start && end <= part.end -> { part.end += delta; false }
                else -> { part.job?.cancel(); true }
            }
        }
        for (list in listOf(fixes, settled)) list.removeAll { fix ->
            if (fix.start >= end) { fix.start += delta; fix.end += delta }
            else if (fix.end > start) return@removeAll true
            false
        }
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
        if (!continued) clearFixes()
        session = if (continued) session + text else text
        val part = Part(session.length - text.length, session.length, raw).also(parts::add)
        dismissDictationChunk()
        val phrase = kept?.takeIf { continued }
        _uiState.update { it.copy(dictationChunk = DictationChunk(text, raw, phrase = phrase)) }
        if (phrase != null) park(phrase) else selectDefault()
        findSuspects(text)
        listen(part)
    }

    /** 話し終えた時点の全文を記録する。 */
    fun finishDictationSession() {
        ended = true
        val chunk = _uiState.value.dictationChunk ?: return
        returnCursor()
        if (chunk.phrase?.picked != true && nextFix() != null) selectDefault()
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
        clearFixes()
        suspectJob?.cancel()
        updateChunk {
            it.copy(suspects = emptyList(), phrase = null, rewrite = rewrite.copy(applied = text == rewrite.text, open = false))
        }
        selectDefault()
    }

    private fun findSuspects(text: String) {
        suspectJob?.cancel()
        if (!settings().detectSuspects) return
        suspectJob = scope.launch {
            val found = orNull { dictationSuspects(text) }.orEmpty()
            val chunk = _uiState.value.dictationChunk ?: return@launch
            if (chunk.text != text || chunk.rewrite?.applied == true || !session.endsWith(text)) return@launch
            addFixes(session.length - text.length, text.length, found, heard = false)
        }
    }

    /** 区切りを聞き直す。次の区切りが来ても続ける。 */
    private fun listen(part: Part) {
        part.job?.cancel()
        if (!settings().secondHearing) return
        part.job = scope.launch {
            while (part in parts) {
                val text = session.substring(part.start, part.end)
                val found = orNull { heardDifferently(text, part.raw, session.take(part.start)) }.orEmpty()
                if (part !in parts) return@launch
                // 待つ間にこの区切りを直していたら、今の文と比べ直す。
                if (session.substring(part.start, part.end) != text) continue
                return@launch addFixes(part.start, text.length, found, heard = true)
            }
        }
    }

    private fun addFixes(base: Int, length: Int, found: List<Suspect>, heard: Boolean) {
        for (item in found) {
            if (item.start < 0 || item.end > length) continue
            val fix = Fix(base + item.start, base + item.end, item.replacement, item.sure, heard)
            if (settled.any { it.overlaps(fix.start, fix.end) }) continue
            // 音声の裏付けがある聞き直しを優先する。
            if (!heard && fixes.any { it.heard && it.overlaps(fix.start, fix.end) }) continue
            if (heard) fixes.removeAll { !it.heard && it.overlaps(fix.start, fix.end) }
            fixes += fix
        }
        fixes.sortBy { it.start }
        updateChunk { it.copy(suspects = localFixes(it.text), phrase = it.phrase?.let(::withFixes)) }
        val phrase = _uiState.value.dictationChunk?.phrase
        // 自分で選んでいる間と、すでに怪しい語を示している間は動かさない。
        if (nextFix() == null || phrase != null && (phrase.picked || underReview(phrase))) return
        selectDefault()
    }

    /** 直前の区切り [chunk] の中にある直し先を、区切りの中の位置で返す。 */
    private fun localFixes(chunk: String): List<Suspect> {
        if (!session.endsWith(chunk)) return emptyList()
        val base = session.length - chunk.length
        return fixes.filter { it.start >= base }.map { Suspect(it.start - base, it.end - base, it.replacement, it.sure) }
    }

    /** 次に勧める直し先。話している間は直前の区切りだけから選ぶ。 */
    private fun nextFix(from: Int = 0): Fix? {
        val sure = fixes.filter { it.sure && (ended || it.start >= (parts.lastOrNull()?.start ?: 0)) }
        return sure.firstOrNull { it.start >= from } ?: sure.firstOrNull()
    }

    private fun underReview(phrase: DictationPhrase) = fixes.any { it.sure && it.overlaps(phrase.start, phrase.end) }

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
        if (session.endsWith(chunk.text)) edit(session.length - chunk.text.length, session.length, text)
        else {
            session = text
            clearFixes()
        }
        learnedGuess?.let { learnGuess(chunk.source, it, true) }
        learnedGuess = text.takeIf { it in chunk.guesses.orEmpty() && _uiState.value.allowLearning }
        learnedGuess?.let { learnGuess(chunk.source, it, false) }
        updateChunk { it.copy(text = text, open = false, suspects = emptyList(), phrase = null) }
        selectDefault()
        findSuspects(text)
        parts.lastOrNull()?.takeIf { it.end == session.length }?.let(::listen)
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
        if (_uiState.value.dictationChunk == null) return
        val offset = nextFix()?.start ?: session.indexOfLast { it.isLetterOrDigit() }
        if (offset >= 0) find(offset, picked = false)
    }

    private fun find(offset: Int, picked: Boolean, park: Boolean = false) {
        val text = session
        phraseJob?.cancel()
        phraseJob = scope.launch {
            val found = orNull { phraseAt(text, offset) }?.copy(picked = picked)
            if (text != session) return@launch
            val phrase = found?.let(::withFixes)
            updateChunk { it.copy(phrase = phrase) }
            if (park && phrase != null) park(phrase)
        }
    }

    /** 誤りらしい語の直し先を、今の表記のすぐ後に並べる。 */
    private fun withFixes(phrase: DictationPhrase): DictationPhrase {
        val inside = fixes.filter { it.start >= phrase.start && it.start < phrase.end }
        // 直し先が次の文節にまたがるときは、そこまでをまとめて直す。
        inside.firstOrNull { it.end > phrase.end }?.let { wide ->
            val word = session.substring(phrase.start, wide.end)
            return phrase.copy(end = wide.end, reading = "",
                options = listOf(word, word.replaceRange(wide.start - phrase.start, word.length, wide.replacement)))
        }
        val word = phrase.options.first()
        val fixed = inside.map { word.replaceRange(it.start - phrase.start, it.end - phrase.start, it.replacement) to it.heard }
        // 読みからの変換にもある語は、読みが合っている。
        val converted = phrase.options - phrase.heard
        return phrase.copy(
            options = (listOf(word) + fixed.map { it.first } + phrase.options).distinct(),
            heard = phrase.heard + fixed.filter { it.second }.map { it.first } - converted.toSet(),
        )
    }

    /** 選んだ文節の後ろにカーソルを置く。末尾の文節なら末尾のまま。 */
    private fun park(phrase: DictationPhrase) {
        val rest = session.substring(phrase.end)
        if (rest.none { it.isLetterOrDigit() }) returnCursor() else parkCursor(rest.length)
    }

    /** 文節を [text] に直す。怪しい語を確かめている間は、今の表記を選ぶとそのままにして次へ進む。 */
    fun choosePhrase(text: String) {
        val chunk = _uiState.value.dictationChunk ?: return
        val phrase = chunk.phrase ?: return
        val reviewing = underReview(phrase)
        if (text == phrase.options.first()) {
            closeDictationVariants()
            if (reviewing) {
                fixes.removeAll { it.overlaps(phrase.start, phrase.end) }
                settle(phrase.start, phrase.end)
                updateChunk { it.copy(suspects = localFixes(it.text)) }
                advance(phrase.end)
            }
            return
        }
        val old = session
        if (!replace(old.substring(phrase.start), text + old.substring(phrase.end))) return
        edit(phrase.start, phrase.end, text)
        settle(phrase.start, phrase.start + text.length)
        // 聞き直した語は元の語と読みが違うので、元の読みでは覚えない。
        if (text !in phrase.heard && phrase.reading.isNotEmpty()) learnPhrase(phrase.reading, text)
        // 直前の区切りの中なら、区切りの本文も合わせる。前の区切りにまたがる文節は対象を作り直す。
        val start = old.length - chunk.text.length
        val inside = old.endsWith(chunk.text) && phrase.end > start
        val changed = if (inside) session.substring(minOf(start, phrase.start)) else chunk.text
        val chosen = phrase.copy(end = phrase.start + text.length,
            options = (listOf(text) + phrase.options).distinct(), picked = true)
        updateChunk { it.copy(text = changed, phrase = chosen, open = false, suspects = localFixes(changed)) }
        if (inside) findSuspects(changed)
        if (chunk.rewrite != null) offerRewrite()
        if (!reviewing || !advance(chosen.end)) park(chosen)
    }

    /** 候補から消した語を、直し先にも残さない。 */
    fun dropOption(text: String) {
        val phrase = _uiState.value.dictationChunk?.phrase ?: return
        val word = phrase.options.first()
        fixes.removeAll {
            it.start >= phrase.start && it.end <= phrase.end &&
                word.replaceRange(it.start - phrase.start, it.end - phrase.start, it.replacement) == text
        }
        updateChunk { chunk ->
            // 先頭は入力欄にある今の表記なので残す。
            chunk.copy(suspects = localFixes(chunk.text), phrase = phrase.copy(options = listOf(word) + phrase.options.drop(1).filter { it != text }))
        }
    }

    private fun settle(start: Int, end: Int) {
        settled += Fix(start, end, "", sure = false, heard = false)
    }

    /** 話し終えていれば、[from] から後ろ、なければ先頭から、次の怪しい語へ移る。 */
    private fun advance(from: Int): Boolean {
        val next = (if (ended) nextFix(from) else null) ?: return false
        find(next.start, picked = true, park = true)
        return true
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
