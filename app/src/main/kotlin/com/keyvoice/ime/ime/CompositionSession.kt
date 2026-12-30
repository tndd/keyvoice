package com.keyvoice.ime.ime

import java.text.BreakIterator

internal fun String.step(offset: Int, direction: Int): Int {
    val boundaries = BreakIterator.getCharacterInstance().apply { setText(this@step) }
    val next = if (direction < 0) boundaries.preceding(offset) else boundaries.following(offset)
    return if (next == BreakIterator.DONE) offset else next
}

internal data class Segment(val reading: String, val text: String, val swipe: Boolean = false)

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
    fun text(active: String) = prefix + active + suffix
    fun region(active: String) = text(active) to (cursor + active.length)

    fun freeze(reading: String, text: String, segments: List<Pair<String, String>>) {
        if (text.isNotEmpty()) {
            val added = if (!swipe && segments.size > 1 && segments.joinToString("") { it.second } == text) {
                segments.map { (kana, value) -> Segment(kana, value) }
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
