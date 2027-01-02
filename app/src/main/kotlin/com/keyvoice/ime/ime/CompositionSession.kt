package com.keyvoice.ime.ime

import com.keyvoice.converter.JapaneseReader
import java.text.BreakIterator

internal fun String.step(offset: Int, direction: Int): Int {
    val boundaries = BreakIterator.getCharacterInstance().apply { setText(this@step) }
    val next = if (direction < 0) boundaries.preceding(offset) else boundaries.following(offset)
    return if (next == BreakIterator.DONE) offset else next
}

/** [divided] は文節に分け終えた塊で、分け直さない。[chosen] は文節の候補から選んだ表記で、確定時に覚える。 */
internal data class Segment(
    val reading: String, val text: String, val swipe: Boolean = false,
    val divided: Boolean = false, val chosen: Boolean = false,
)

/** カーソルの直前の編集中の文節だけを変換器に渡す。左右の確定前の文節は再変換しない。 */
internal class CompositionSession {
    private var parts: List<Segment> = emptyList()
    private var surface = ""
    private var cursor = 0
    var swipe = false
    var immediateSwipe = false
    val prefix get() = surface.take(cursor)
    val suffix get() = surface.drop(cursor)
    val previous get() = parts.lastOrNull()?.takeIf { cursor == surface.length }
    val hasContext get() = parts.isNotEmpty()
    val chosen get() = parts.filter { it.chosen }
    fun text(active: String) = prefix + active + suffix
    fun region(active: String) = text(active) to (cursor + active.length)

    fun freeze(reading: String, text: String, segments: List<Pair<String, String>>) {
        if (text.isNotEmpty()) {
            val added = if (!swipe && segments.size > 1 && segments.joinToString("") { it.second } == text) {
                segments.map { (kana, value) -> Segment(kana, value, divided = true) }
            } else listOf(Segment(reading, text, swipe))
            replace(cursor, cursor, added)
        }
        swipe = false
        immediateSwipe = false
    }

    /** カーソルが文節内にある場合も、元の読み全体を再変換に渡す。 */
    fun pop(): Segment? {
        if (cursor == 0) return null
        var start = 0
        for (part in parts) {
            val end = start + part.text.length
            if (cursor <= end) {
                replace(start, end, emptyList())
                return part
            }
            start = end
        }
        return null
    }

    /** [offset] の文字を含む、まとめる前の塊。 */
    fun partAt(offset: Int): Segment? = find(parts, offset)?.second

    /** [offset] の文字を含む塊を [smaller] に分け直し、その文字を含む文節を返す。助詞は前の語にまとめる。 */
    fun segmentAt(offset: Int, smaller: List<Segment>): Pair<IntRange, Segment>? {
        val (range, _) = find(parts, offset) ?: return null
        val cursor = cursor
        if (smaller.size > 1) replace(range.first, range.last + 1, smaller)
        this.cursor = cursor
        val groups = mutableListOf<Segment>()
        for (part in parts) {
            val last = groups.lastOrNull()
            if (last != null && part.text in PARTICLES) {
                groups[groups.lastIndex] = Segment(last.reading + part.reading, last.text + part.text, divided = true)
            } else groups.add(part)
        }
        return find(groups, offset)
    }

    private fun find(segments: List<Segment>, offset: Int): Pair<IntRange, Segment>? {
        var start = 0
        for (segment in segments) {
            val end = start + segment.text.length
            if (offset in start until end) return (start until end) to segment
            start = end
        }
        return null
    }

    /** [range] の文節を差し替え、カーソルをその直後に置く。 */
    fun substitute(range: IntRange, segment: Segment) = replace(range.first, range.last + 1, listOf(segment))

    fun snapshot(): CompositionSession = CompositionSession().also {
        it.parts = parts
        it.surface = surface
        it.cursor = cursor
        it.swipe = swipe
    }

    fun reset() {
        parts = emptyList()
        surface = ""
        cursor = 0
        swipe = false
        immediateSwipe = false
    }

    fun move(offset: Int) {
        cursor = offset.coerceIn(0, surface.length)
    }

    fun erase(count: Int) {
        var start = cursor
        repeat(count) { start = surface.step(start, -1) }
        eraseText(cursor - start)
    }

    fun eraseText(length: Int) {
        replace(cursor - length, cursor, emptyList())
    }

    // 文節を分割するのは挿入・削除時だけ。影響を受けない文節の読みと入力元を保持する。
    private fun replace(start: Int, end: Int, added: List<Segment>) {
        require(start in 0..end && end <= surface.length)
        val before = mutableListOf<Segment>()
        val after = mutableListOf<Segment>()
        var pos = 0
        for (part in parts) {
            val next = pos + part.text.length
            when {
                next <= start -> before.add(part)
                pos >= end -> after.add(part)
                else -> {
                    if (pos < start) {
                        val head = surface.substring(pos, start)
                        before.add(Segment(head, head))
                    }
                    if (next > end) {
                        val tail = surface.substring(end, next)
                        after.add(Segment(tail, tail))
                    }
                }
            }
            pos = next
        }
        parts = before + added + after
        surface = parts.joinToString("") { it.text }
        cursor = start + added.sumOf { it.text.length }
    }
}

private val PARTICLES = setOf(
    "は", "が", "を", "に", "で", "と", "も", "の", "へ", "や", "か", "ね", "よ",
    "から", "まで", "より", "には", "では", "とは", "にも", "でも", "へは", "ので", "のに",
)

private val DEPENDENT_WORDS = setOf("助詞", "助動詞", "記号")

/** 区切りの分からない変換結果（AIの文など）を、形態素解析で文節に分け直す。分けられなければ空。 */
internal fun phrases(reader: JapaneseReader, segment: Segment): List<Segment> {
    val parts = mutableListOf<Segment>()
    for (token in reader.tokens(segment.text)) {
        val last = parts.lastOrNull()
        val attached = token.partOfSpeech in DEPENDENT_WORDS || token.detail == "非自立" || token.detail == "接尾"
        if (last != null && attached) {
            parts[parts.lastIndex] = last.copy(reading = last.reading + token.reading, text = last.text + token.surface)
        } else parts.add(Segment(token.reading, token.surface, divided = true))
    }
    return parts.takeIf { it.size > 1 && it.joinToString("") { part -> part.text } == segment.text }.orEmpty()
}

internal fun lineTarget(text: String, offset: Int, direction: Int): Int {
    val start = text.lastIndexOf('\n', offset - 1) + 1
    val column = offset - start
    val next = if (direction < 0) {
        if (start == 0) return offset
        text.lastIndexOf('\n', start - 2) + 1
    } else {
        val end = text.indexOf('\n', offset)
        if (end < 0) return offset
        end + 1
    }
    val limit = text.indexOf('\n', next).let { if (it < 0) text.length else it }
    var pos = next
    while (pos < limit && pos < next + column) pos = text.step(pos, 1)
    return pos
}
