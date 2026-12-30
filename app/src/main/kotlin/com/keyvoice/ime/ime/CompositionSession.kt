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
    private val left = mutableListOf<Segment>()
    private val right = mutableListOf<Segment>()
    var swipe = false
    var immediateSwipe = false
    val prefix get() = left.joinToString("") { it.text }
    val suffix get() = right.joinToString("") { it.text }
    val previous get() = left.lastOrNull()
    val hasContext get() = left.isNotEmpty() || right.isNotEmpty()
    fun text(active: String) = prefix + active + suffix
    fun freeze(reading: String, text: String, segments: List<Pair<String, String>>) {
        if (!swipe && segments.size > 1 && segments.joinToString("") { it.second } == text) {
            segments.forEach { (kana, surface) -> left.add(Segment(kana, surface)) }
        } else if (text.isNotEmpty()) left.add(Segment(reading, text, swipe))
        swipe = false
        immediateSwipe = false
    }
    fun pop() = left.removeLastOrNull()

    fun snapshot(): CompositionSession = CompositionSession().also {
        it.left.addAll(left)
        it.right.addAll(right)
        it.swipe = swipe
    }
    fun reset() {
        left.clear()
        right.clear()
        swipe = false
        immediateSwipe = false
    }

    // 文節の内部を編集した場合だけ、その断片を表記どおりの文字列として扱う。
    fun move(offset: Int) {
        val parts = left + right
        left.clear()
        right.clear()
        var remaining = offset
        for (part in parts) {
            when {
                remaining <= 0 -> right.add(part)
                remaining >= part.text.length -> left.add(part)
                else -> {
                    val head = part.text.take(remaining)
                    val tail = part.text.drop(remaining)
                    left.add(Segment(head, head))
                    right.add(Segment(tail, tail))
                }
            }
            remaining -= part.text.length
        }
    }

    fun erase(count: Int) {
        var end = prefix.length
        repeat(count) { end = prefix.step(end, -1) }
        eraseText(prefix.length - end)
    }

    fun eraseText(length: Int) {
        val end = prefix.length - length
        val after = right.toList()
        move(end)
        right.clear()
        right.addAll(after)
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
