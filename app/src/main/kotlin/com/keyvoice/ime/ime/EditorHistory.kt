package com.keyvoice.ime.ime

import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection

internal fun InputConnection.cursor(): Int? {
    val value = getExtractedText(ExtractedTextRequest(), 0) ?: return null
    if (value.selectionStart < 0 || value.selectionStart != value.selectionEnd) return null
    return value.startOffset + value.selectionStart
}

/** 同じ入力接続内の、照合可能な変更だけを取り消す。 */
internal class EditorHistory {
    private data class Change(
        val end: Int, val old: String, val inserted: String, val left: String, val right: String,
        val restoreComposition: (() -> Unit)? = null,
    )
    private val changes = ArrayDeque<Change>()
    var composingStart: Int? = null
    var expected: Int? = null
    fun reset() {
        changes.clear()
        composingStart = null
        expected = null
    }
    fun forget() { changes.removeLastOrNull() }
    fun matches(ic: InputConnection, text: String): Boolean =
        expected != null && expected == ic.cursor() && ic.getTextBeforeCursor(text.length, 0)?.toString() == text

    private fun record(change: Change) {
        changes.addLast(change)
        if (changes.size > 32) changes.removeFirst()
    }

    // 空になった未確定文も、直前の確定操作より先に取り消せるよう同じ履歴に積む。
    fun recordDeletion(ic: InputConnection, restore: () -> Unit) {
        val end = expected ?: return reset()
        if (ic.cursor() != end) return reset()
        val left = ic.getTextBeforeCursor(24, 0)?.toString() ?: return reset()
        val right = ic.getTextAfterCursor(24, 0)?.toString() ?: return reset()
        record(Change(end, "", "", left, right, restore))
    }

    fun apply(ic: InputConnection, deleted: Int, inserted: String, track: Boolean = true) {
        val pos = if (track) composingStart ?: ic.cursor() else null
        val before = if (pos != null && composingStart == null)
            ic.getTextBeforeCursor(deleted + 24, 0)?.toString() else null
        val old = before?.takeLast(deleted).orEmpty()
        if (deleted > 0 && old.length != deleted) return
        val end = pos?.let { it - deleted + inserted.length }
        ic.beginBatchEdit()
        try {
            if (deleted > 0 && !ic.deleteSurroundingText(deleted, 0)) return reset()
            if ((inserted.isNotEmpty() || deleted == 0) && !ic.commitText(inserted, 1)) return reset()
        } finally {
            ic.endBatchEdit()
        }
        composingStart = null
        expected = end
        if (end == null || inserted.length + deleted > 4096) return reset()
        val around = ic.getTextBeforeCursor(inserted.length + 24, 0)?.toString() ?: return reset()
        if (!around.endsWith(inserted)) return reset()
        val right = ic.getTextAfterCursor(24, 0)?.toString() ?: return reset()
        record(Change(end, old, inserted, around.dropLast(inserted.length), right))
    }

    fun undo(ic: InputConnection) {
        val change = changes.lastOrNull() ?: return
        val text = change.left + change.inserted
        if (ic.cursor() != change.end || ic.getTextBeforeCursor(text.length, 0)?.toString() != text ||
            ic.getTextAfterCursor(24, 0)?.toString() != change.right) return reset()
        changes.removeLast()
        change.restoreComposition?.let { return it() }
        ic.beginBatchEdit()
        try {
            if (change.inserted.isNotEmpty() && !ic.deleteSurroundingText(change.inserted.length, 0)) return reset()
            if (change.old.isNotEmpty() && !ic.commitText(change.old, 1)) return reset()
        } finally {
            ic.endBatchEdit()
        }
        expected = change.end - change.inserted.length + change.old.length
    }
}
