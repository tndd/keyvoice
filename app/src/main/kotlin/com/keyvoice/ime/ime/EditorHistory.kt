package com.keyvoice.ime.ime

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
    fun matches(ic: EditorConnection, text: String): Boolean =
        expected != null && ic.snapshot(text.length, 0)?.let { it.cursor == expected && it.before(text.length) == text } == true

    private fun record(change: Change) {
        changes.addLast(change)
        if (changes.size > 32) changes.removeFirst()
    }

    // 空になった未確定文も、直前の確定操作より先に取り消せるよう同じ履歴に積む。
    fun recordDeletion(ic: EditorConnection, restore: () -> Unit) {
        val end = expected ?: return reset()
        val snapshot = ic.snapshot(24, 24) ?: return reset()
        if (snapshot.cursor != end) return reset()
        val left = snapshot.before(24)
        val right = snapshot.after(24)
        record(Change(end, "", "", left, right, restore))
    }

    fun apply(ic: EditorConnection, deleted: Int, inserted: String, track: Boolean = true,
              snapshot: EditorConnection.Snapshot? = if (track && (composingStart == null || deleted > 0)) ic.snapshot(deleted + 24, 0) else null) {
        val pos = if (track) (if (deleted > 0) snapshot?.cursor else composingStart ?: snapshot?.cursor) else null
        val before = snapshot?.before(deleted + 24)
        val old = before?.takeLast(deleted).orEmpty()
        if (track && deleted > 0 && old.length != deleted) return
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
        val after = ic.snapshot(inserted.length + 24, 24) ?: return reset()
        val around = after.before(inserted.length + 24)
        if (after.cursor != end || !around.endsWith(inserted)) return reset()
        val right = after.after(24)
        record(Change(end, old, inserted, around.dropLast(inserted.length), right))
    }

    fun undo(ic: EditorConnection) {
        val change = changes.lastOrNull() ?: return
        val text = change.left + change.inserted
        val snapshot = ic.snapshot(text.length, 24) ?: return reset()
        if (snapshot.cursor != change.end || snapshot.before(text.length) != text ||
            snapshot.after(24) != change.right) return reset()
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
