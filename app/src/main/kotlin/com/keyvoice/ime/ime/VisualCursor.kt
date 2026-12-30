package com.keyvoice.ime.ime

import android.view.inputmethod.CursorAnchorInfo
import java.text.BreakIterator
import kotlin.math.abs

// 未確定文の範囲内だけを移動する。古いレイアウトや部分的な座標は採用しない。
internal fun CursorAnchorInfo.visualTarget(text: String, start: Int, offset: Int, direction: Int): Int? {
    if (composingTextStart != start || composingText?.toString() != text ||
        selectionStart != start + offset || selectionEnd != selectionStart ||
        !insertionMarkerHorizontal.isFinite() || !insertionMarkerTop.isFinite()) return null
    val markerHeight = (insertionMarkerBottom - insertionMarkerTop).takeIf { it.isFinite() && it > 0f } ?: 0f
    // 混在フォントのわずかな上下差を別行と誤認しないよう、行高基準でしきい値を決める。
    val minRowStep = if (markerHeight > 0f) markerHeight * 0.5f else 1f
    val sameRowTolerance = if (markerHeight > 0f) markerHeight * 0.25f else 1f
    val boundaries = BreakIterator.getCharacterInstance().apply { setText(text) }
    var best = -1
    var nearest = Float.MAX_VALUE
    var distance = Float.MAX_VALUE
    var index = boundaries.first()
    while (index < text.length) {
        val box = getCharacterBounds(start + index) ?: return null
        val dy = (box.top - insertionMarkerTop) * direction
        val dx = abs(box.left - insertionMarkerHorizontal)
        if (dy > minRowStep) {
            when {
                dy < nearest - sameRowTolerance -> {
                    nearest = dy
                    distance = dx
                    best = index
                }
                abs(dy - nearest) <= sameRowTolerance -> {
                    if (dx < distance) {
                        distance = dx
                        best = index
                    }
                    nearest = minOf(nearest, dy)
                }
            }
        }
        index = boundaries.next()
        // 最終文字の右端にも挿入位置がある。短い最終行の末尾まで戻れるようにする。
        if (index == text.length && text.last() != '\n' && dy > minRowStep &&
            abs(dy - nearest) <= sameRowTolerance &&
            abs(box.right - insertionMarkerHorizontal) < distance) best = index
    }
    return best.takeIf { it >= 0 }
}

/** 単一行や文書端で DPAD 上下を送ると入力欄外へフォーカスが外れるため抑止する。 */
internal fun shouldSendVerticalMove(inputType: Int, direction: Int, cursor: Int?, atEnd: Boolean?): Boolean {
    if (direction == 0) return false
    val isTextClass = (inputType and android.text.InputType.TYPE_MASK_CLASS) == android.text.InputType.TYPE_CLASS_TEXT
    if (isTextClass && (inputType and android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE) == 0) return false
    if (direction < 0 && cursor == 0) return false
    if (direction > 0 && atEnd == true) return false
    return true
}
