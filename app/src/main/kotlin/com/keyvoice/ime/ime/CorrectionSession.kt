package com.keyvoice.ime.ime

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.keyvoice.ai.llm.SpeechContext
import com.keyvoice.converter.ConversionRequest
import com.keyvoice.converter.KanaKanjiConverter
import com.keyvoice.converter.KanaUtils
import com.keyvoice.converter.RomajiConverter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

enum class VoiceAction { REPLACE, COMMAND }

data class Correction(
    val parts: List<String>,
    val index: Int = -1,
    val selected: Boolean = false,
    val before: String = "",
    val after: String = "",
    val alternate: String = "",
    val options: List<String> = emptyList(),
    val choice: Int = 0,
    val filter: String? = null,
    val undo: String? = null,
    val message: String = "",
    val busy: Boolean = false,
) {
    val text = parts.joinToString("")
    val target = parts.getOrNull(index) ?: text
    val left = if (index < 0) "" else parts.take(index).joinToString("")
    val right = if (index < 0) "" else parts.drop(index + 1).joinToString("")
}

/** 編集対象と周辺を凍結し、録音・推論中に入力先が変わった場合は書き戻さない。 */
class CorrectionSession(
    private val ime: ImeController,
    private val converter: KanaKanjiConverter,
    private val scope: CoroutineScope,
    private val reconvert: suspend (String, String, String) -> List<String>,
    private val rewrite: suspend (String, String) -> String?,
    private val persist: () -> Unit,
    private val choose: suspend (List<String>, String, String) -> String? = { _, _, _ -> null },
) {
    private val words = CorrectionText(converter.dictionary)
    private val bridge get() = ime.editorBridge
    private var job: Job? = null
    var state by mutableStateOf<Correction?>(null)
        private set
    var action by mutableStateOf<VoiceAction?>(null)
        private set
    var record: () -> Unit = {}
    private var learned = emptyList<Pair<String, String>>()
    private var preview = ""

    fun clear() {
        job?.cancel()
        state = null
        action = null
        learned = emptyList()
        preview = ""
    }

    fun context(raw: String, alt: String): SpeechContext {
        val ic = bridge ?: return SpeechContext()
        if (ime.uiState.value.isPasswordField) return SpeechContext()
        return words.context(raw, alt.ifBlank { preview }, ic.getPrecedingContext(48 + raw.length).removeSuffix(raw).takeLast(48), ic.following())
    }

    fun openVoice(text: String, alternate: String) {
        clear()
        preview = alternate
        if (open(text)) {
            val options = listOf(text, words.learned(text), alternate).filter { it.isNotBlank() }.distinct()
            if (options.size > 1) state = state?.copy(options = options, message = "別の表記")
        }
    }

    private fun open(voice: String? = null): Boolean {
        if (ime.uiState.value.isPasswordField) return false
        val ic = bridge ?: return false
        val original = ime.uiState.value
        val composing = original.hasComposing
        if (composing) ime.finishCompositionForEdit()
        val selected = ic.selected()
        val preceding = ic.getPrecedingContext(maxOf(360, voice?.length ?: 0))
        val text = selected.ifEmpty {
            when {
                voice != null -> voice
                composing -> original.committedText
                else -> preceding.substringAfterLast('\n').takeLast(240)
            }
        }
        if (text.isBlank() || (selected.isEmpty() && !preceding.endsWith(text))) return false
        val prefix = ic.getPrecedingContext(text.length + 32)
        state = Correction(
            parts = words.split(text), selected = selected.isNotEmpty(),
            before = (if (selected.isEmpty()) prefix.dropLast(text.length) else prefix).takeLast(32),
            after = ic.following(), alternate = preview,
            options = if (composing && text == original.committedText && original.trailing.isEmpty()) {
                (listOf(text) + original.candidates.map { it.text }).distinct()
            } else emptyList(),
        )
        return true
    }

    private fun valid(s: Correction): Boolean {
        val ic = bridge ?: return false
        val expected = s.before + if (s.selected) "" else s.text
        return !ime.uiState.value.isPasswordField && ic.following() == s.after &&
            ic.selected() == (if (s.selected) s.text else "") &&
            ic.getPrecedingContext(expected.length) == expected
    }

    fun focus(index: Int, filter: String? = null) {
        val s = state ?: return
        if (index !in s.parts.indices) return
        if (filter != null) ime.setInputMode(InputMode.KEYBOARD)
        job?.cancel()
        val part = s.copy(index = index, choice = 0, filter = filter, message = "", busy = false)
        val raw = filter.orEmpty()
        val query = if (raw.isBlank()) words.reading(part.target) else {
            val converted = RomajiConverter.convert(raw)
            converted.confirmedKana + converted.pendingRomaji
        }
        val local = converter.convert(ConversionRequest(query, precedingContext = s.before + part.left))
        val alternate = CorrectionText.alternative(part.left, part.right, s.alternate)
        val history = words.context(part.target, alternate.orEmpty(), s.before + part.left, part.right + s.after)
        val choices = buildList {
            add(part.target)
            if (raw.isBlank()) {
                addAll(history.words.map { it.second })
                alternate?.let { add(it) }
            }
            addAll(local.map { it.text })
            if (raw.isNotBlank()) add(raw)
        }.filter { it.isNotBlank() }.distinct()
        state = part.copy(options = choices)
    }

    fun filterInput(ch: Char): Boolean {
        val s = state ?: return false
        val current = s.filter ?: return false
        if (current.length < 32) focus(s.index, current + ch)
        return true
    }

    fun cycleModifier(): Boolean {
        val s = state ?: return false
        val filter = s.filter ?: return false
        val next = filter.lastOrNull()?.let(KanaUtils::cycleModifier) ?: return true
        focus(s.index, filter.dropLast(1) + next)
        return true
    }

    fun backspace(): Boolean {
        val s = state ?: return false
        val current = s.filter ?: return false
        focus(s.index, if (current.isEmpty()) null else current.dropLast(1))
        return true
    }

    fun move(dx: Int, dy: Int) {
        if (state == null && !open()) return
        val s = state ?: return
        if (!valid(s)) return clear()
        val initial = if (s.index < 0) s.parts.indexOfLast { p -> p.any(Char::isLetterOrDigit) }.coerceAtLeast(0) else s.index
        if (dx != 0 || s.index < 0) focus((initial + dx).coerceIn(s.parts.indices))
        val current = state ?: return
        if (dy != 0 && current.options.isNotEmpty()) {
            state = current.copy(choice = Math.floorMod(current.choice + dy, current.options.size))
        }
    }

    fun release() {
        val s = state ?: return
        if (s.choice > 0) s.options.getOrNull(s.choice)?.let { apply(it) }
    }

    fun propose() {
        if (state == null && !open()) return
        val s = state ?: return
        suggest(s) {
            val before = (s.before + s.left).takeLast(32)
            val after = (s.right + s.after).take(32)
            val options = s.options.ifEmpty { listOf(s.target) }
            val best = if (options.size > 1) choose(options, before, after) else null
            if (best != null) (listOf(best) + options).distinct()
            else reconvert(s.target, before, after)
        }
    }

    fun start(action: VoiceAction) {
        if (state == null && !open()) return
        val s = state ?: return
        if (!valid(s)) return clear()
        job?.cancel()
        this.action = action
        state = s.copy(busy = false, message = "")
        ime.setInputMode(InputMode.VOICE)
        record()
    }

    fun cancelRecording() { action = null }

    fun receive(raw: String) {
        val mode = action ?: return
        action = null
        ime.setInputMode(InputMode.KEYBOARD)
        val s = state ?: return
        if (!valid(s)) return clear()
        suggest(s) {
            if (mode == VoiceAction.REPLACE) listOf(raw)
            else listOfNotNull(CorrectionText.replaceByCommand(s.target, raw) ?: rewrite(s.target, raw))
        }
    }

    private fun suggest(s: Correction, generate: suspend () -> List<String>) {
        job?.cancel()
        val pending = s.copy(busy = true, message = "")
        state = pending
        job = scope.launch {
            val generated = runCatching { generate() }.getOrDefault(emptyList())
            val items = generated
                .filter { it.isNotBlank() && it != s.target }.distinct()
            ensureActive()
            if (state != pending) return@launch
            if (!valid(s)) return@launch clear()
            state = s.copy(
                busy = false, choice = if (items.isNotEmpty() && generated.firstOrNull() != s.target) 1 else 0,
                options = (listOf(s.target) + items + s.options).distinct(),
                message = if (items.isEmpty()) "候補なし・モデル設定を確認" else "タップで適用",
            )
        }
    }

    fun apply(value: String, undo: Boolean = false) {
        val s = state ?: return
        if (!valid(s)) return clear()
        val replacement = if (undo) value else s.left + value + s.right
        if (replacement == s.text || replacement.isBlank()) return
        job?.cancel()
        ime.dismissLastVoiceInsert()
        ime.clearSelectionReconvert()
        val ic = bridge ?: return
        if (s.selected) ic.commitText(replacement)
        else if (!ic.replacePrecedingText(s.text.length, replacement)) {
            ic.notifyUser("この入力欄では差し替えられません")
            return clear()
        }
        if (undo && learned.isNotEmpty()) {
            learned.forEach { (key, surface) -> converter.dictionary.undoLearning(key, surface) }
            persist()
        }
        learned = emptyList()
        if (!undo && s.index >= 0 && ime.uiState.value.allowLearning &&
            value.length <= 48 && value.none(Char::isISOControl) && s.target.length <= 32 && s.target.any(Char::isLetter)
        ) {
            val reading = KanaUtils.katakanaToHiragana(s.target)
            val input = s.filter?.let { RomajiConverter.convert(it, flushTrailingN = true).confirmedKana }
            learned = listOfNotNull(reading, words.reading(s.target), input?.takeIf { it.length >= 2 })
                .distinct().filter { r -> r.none(Char::isISOControl) }.map { it to value }
            learned.forEach { (r, surface) -> converter.learnSelection(r, surface) }
            persist()
        }
        state = Correction(
            parts = words.split(replacement), before = s.before, after = s.after,
            undo = if (undo) null else s.text, message = if (undo) "元に戻しました" else "修正しました",
        )
    }
}
