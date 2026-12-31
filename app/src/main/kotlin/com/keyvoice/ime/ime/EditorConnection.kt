package com.keyvoice.ime.ime

import android.os.Build
import android.view.inputmethod.ExtractedText
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection

/** 接続だけを保持し、選択と周辺テキストは操作ごとに必要な範囲だけ取得する。 */
internal class EditorConnection(val target: InputConnection) : InputConnection by target {
    data class Snapshot(val text: String, val offset: Int, val position: Int) {
        val cursor get() = offset + position
        fun before(count: Int) = text.substring(maxOf(0, position - count), position)
        fun after(count: Int) = text.substring(position, minOf(text.length, position + count))
    }

    data class SelectionSnapshot(val selected: String, val before: String, val after: String)

    fun snapshot(beforeChars: Int = 256, afterChars: Int = 256): Snapshot? {
        val before = beforeChars.coerceAtLeast(0)
        val after = afterChars.coerceAtLeast(0)
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val surrounding = target.getSurroundingText(before, after, 0) ?: return null
                fromSurrounding(surrounding.text, surrounding.offset, surrounding.selectionStart, surrounding.selectionEnd)
            } else {
                // API 30 以下では hintMaxChars 指定による先頭切り詰めを避け、制限なしで取得する。
                fromExtracted(target.getExtractedText(ExtractedTextRequest(), 0) ?: return null)
            }
        } catch (_: RuntimeException) {
            null
        }
    }

    fun selectionSnapshot(beforeChars: Int = 32, afterChars: Int = 32): SelectionSnapshot? {
        val before = beforeChars.coerceAtLeast(0)
        val after = afterChars.coerceAtLeast(0)
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val surrounding = target.getSurroundingText(before, after, 0) ?: return null
                fromSurroundingSelection(
                    surrounding.text,
                    surrounding.selectionStart,
                    surrounding.selectionEnd,
                    before,
                    after,
                )
            } else {
                val selected = target.getSelectedText(0)?.toString().orEmpty()
                if (selected.isEmpty()) return null
                val left = target.getTextBeforeCursor(before, 0)?.toString().orEmpty()
                val right = target.getTextAfterCursor(after, 0)?.toString().orEmpty()
                SelectionSnapshot(selected, left, right)
            }
        } catch (_: RuntimeException) {
            null
        }
    }

    fun cursor() = snapshot(0, 0)?.cursor

    companion object {
        internal fun fromSurrounding(raw: CharSequence?, offset: Int, selStart: Int, selEnd: Int): Snapshot? {
            val text = raw?.toString() ?: return null
            if (offset < 0 || selStart != selEnd || selEnd !in 0..text.length) return null
            return Snapshot(text, offset, selEnd)
        }

        internal fun fromSurroundingSelection(
            raw: CharSequence?,
            selStart: Int,
            selEnd: Int,
            beforeChars: Int,
            afterChars: Int,
        ): SelectionSnapshot? {
            val text = raw?.toString() ?: return null
            if (selStart < 0 || selEnd < 0 || selStart == selEnd) return null
            val start = minOf(selStart, selEnd)
            val end = maxOf(selStart, selEnd)
            if (end > text.length) return null
            val selected = text.substring(start, end)
            val left = text.substring(maxOf(0, start - beforeChars), start)
            val right = text.substring(end, minOf(text.length, end + afterChars))
            return SelectionSnapshot(selected, left, right)
        }

        internal fun fromExtracted(value: ExtractedText): Snapshot? {
            val text = value.text?.toString() ?: return null
            if (value.startOffset < 0 || value.selectionStart != value.selectionEnd ||
                value.selectionEnd !in 0..text.length || value.partialStartOffset >= 0) return null
            return Snapshot(text, value.startOffset, value.selectionEnd)
        }
    }
}
