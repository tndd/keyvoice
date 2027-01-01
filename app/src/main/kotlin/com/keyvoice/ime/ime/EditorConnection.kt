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
                fromSurrounding(surrounding.text, offsetOf(surrounding), surrounding.selectionStart, surrounding.selectionEnd)
            } else {
                // API 30 以下では hintMaxChars 指定による先頭切り詰めを避け、制限なしで取得する。
                fromExtracted(target.getExtractedText(ExtractedTextRequest(), 0) ?: return null)
            }
        } catch (_: RuntimeException) {
            null
        }
    }

    data class SelectionUpdate(val cursor: Int?, val selection: SelectionSnapshot?)

    // 遅れて届いた範囲選択通知では、既にカーソルだけに戻っている場合がある。
    fun selectionUpdate(checkCursor: Boolean): SelectionUpdate {
        val context = 32
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val value = try {
                target.getSurroundingText(context, context, 0)
            } catch (_: RuntimeException) {
                null
            } ?: return SelectionUpdate(null, null)
            val start = value.selectionStart
            val end = value.selectionEnd
            return if (start == end) {
                SelectionUpdate(fromSurrounding(value.text, offsetOf(value), start, end)?.cursor, null)
            } else {
                SelectionUpdate(null, fromSurroundingSelection(value.text, start, end, context, context))
            }
        }
        val position = if (checkCursor) cursor() else null
        val selection = try {
            val selected = target.getSelectedText(0)?.toString().orEmpty()
            if (selected.isEmpty()) null else SelectionSnapshot(
                selected,
                target.getTextBeforeCursor(context, 0)?.toString().orEmpty(),
                target.getTextAfterCursor(context, 0)?.toString().orEmpty(),
            )
        } catch (_: RuntimeException) {
            null
        }
        return SelectionUpdate(position, selection)
    }

    /**
     * 周辺テキストの先頭の位置。Compose や Chrome など既定の実装をそのまま使う入力欄は -1 を返すため、
     * その場合だけ全文の取得で位置を補う。
     */
    @androidx.annotation.RequiresApi(Build.VERSION_CODES.S)
    private fun offsetOf(value: android.view.inputmethod.SurroundingText): Int {
        if (value.offset >= 0 || value.selectionStart != value.selectionEnd) return value.offset
        val cursor = fromExtracted(target.getExtractedText(ExtractedTextRequest(), 0) ?: return -1)?.cursor ?: return -1
        return cursor - value.selectionEnd
    }

    fun cursor() = snapshot(0, 0)?.cursor

    /** 範囲選択中の開始位置。 */
    fun selectionStart(): Int? = try {
        target.getExtractedText(ExtractedTextRequest(), 0)?.let {
            if (it.selectionStart < 0 || it.selectionEnd < 0) null
            else it.startOffset + minOf(it.selectionStart, it.selectionEnd)
        }
    } catch (_: RuntimeException) {
        null
    }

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
