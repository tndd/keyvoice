package com.keyvoice.ime.ime

import android.view.inputmethod.CursorAnchorInfo
import java.text.BreakIterator
import kotlin.math.abs

// 未確定文の範囲内だけを移動する。古いレイアウトや部分的な座標は採用しない。
internal fun CursorAnchorInfo.visualTarget(text: String, start: Int, offset: Int, direction: Int): Int? {
    if (composingTextStart != start || composingText?.toString() != text ||
        selectionStart != start + offset || selectionEnd != selectionStart ||
        !insertionMarkerHorizontal.isFinite() || !insertionMarkerTop.isFinite()) return null
    val boundaries = BreakIterator.getCharacterInstance().apply { setText(text) }
    var best = -1
    var nearest = Float.MAX_VALUE
    var distance = Float.MAX_VALUE
    var index = boundaries.first()
    while (index < text.length) {
        val box = getCharacterBounds(start + index) ?: return null
        val dy = (box.top - insertionMarkerTop) * direction
        val dx = abs(box.left - insertionMarkerHorizontal)
        if (dy > 1f && (dy < nearest || (dy == nearest && dx < distance))) {
            nearest = dy
            distance = dx
            best = index
        }
        index = boundaries.next()
        // 最終文字の右端にも挿入位置がある。短い最終行の末尾まで戻れるようにする。
        if (index == text.length && text.last() != '\n' && dy == nearest &&
            abs(box.right - insertionMarkerHorizontal) < distance) best = index
    }
    return best.takeIf { it >= 0 }
}
