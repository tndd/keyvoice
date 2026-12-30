package com.keyvoice.ime.ime

import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection

/** 接続だけを保持し、選択と周辺テキストは操作ごとに取得する。 */
internal class EditorConnection(val target: InputConnection) : InputConnection by target {
    data class Snapshot(val text: String, val offset: Int, val position: Int) {
        val cursor get() = offset + position
        fun before(count: Int) = text.substring(maxOf(0, position - count), position)
        fun after(count: Int) = text.substring(position, minOf(text.length, position + count))
    }

    fun snapshot(): Snapshot? {
        val value = try {
            target.getExtractedText(ExtractedTextRequest(), 0)
        } catch (_: RuntimeException) {
            null
        } ?: return null
        val text = value.text?.toString() ?: return null
        if (value.startOffset < 0 || value.selectionStart != value.selectionEnd ||
            value.selectionEnd !in 0..text.length || value.partialStartOffset >= 0) return null
        return Snapshot(text, value.startOffset, value.selectionEnd)
    }

    fun cursor() = snapshot()?.cursor
}
