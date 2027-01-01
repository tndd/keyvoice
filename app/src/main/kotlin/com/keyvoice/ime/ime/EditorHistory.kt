package com.keyvoice.ime.ime

/**
 * 入力欄への変更を塊単位で取り消し・やり直しする。
 * 変更位置の本文と前後の文脈が一致する場合だけ書き換え、一致しなければ何も変えない。
 */
internal class EditorHistory {
    enum class Result { DONE, EMPTY, MISMATCH }

    private sealed interface Entry
    /** [start] の位置で [old] を [new] に置き換えた変更。 */
    private data class Edit(
        val start: Int, val old: String, val new: String, val left: String, val right: String,
        val typing: Boolean = false,
    ) : Entry
    /** 未確定文の復元。[at] があれば、その位置にカーソルと文脈が残る場合だけ戻す。 */
    private data class Composition(
        val at: Int?, val left: String, val right: String, val restore: () -> Unit,
    ) : Entry

    private val undos = ArrayDeque<Entry>()
    private val redos = ArrayDeque<Entry>()
    // 取り消し・やり直しの後の入力は、それ以前の塊にまとめない。
    private var sealed = false
    private var restoring = false
    var composingStart: Int? = null
    var expected: Int? = null

    fun reset() {
        undos.clear()
        redos.clear()
        sealed = false
        detach()
    }

    /** 入力接続が切れたりカーソルが動いた場合は、位置の追跡だけをやめて履歴は残す。 */
    fun detach() {
        composingStart = null
        expected = null
    }

    fun forget() { undos.removeLastOrNull() }

    fun matches(ic: EditorConnection, text: String): Boolean =
        expected != null && ic.snapshot(text.length, 0)?.let { it.cursor == expected && it.before(text.length) == text } == true

    private fun push(entry: Entry) {
        undos.addLast(entry)
        if (undos.size > LIMIT) undos.removeFirst()
    }

    private fun record(change: Edit) {
        redos.clear()
        val previous = undos.lastOrNull() as? Edit
        val merged = if (sealed || previous == null) null else when {
            // 続けて打った文字は、句読点までを1つの塊にする。
            change.typing && previous.typing && change.start == previous.start + previous.new.length &&
                previous.new.last() !in SENTENCE_END -> previous.copy(new = previous.new + change.new, right = change.right)
            // 続けて消した文字は1回で戻す。
            change.new.isEmpty() && previous.new.isEmpty() && change.old.isNotEmpty() && previous.old.isNotEmpty() &&
                change.start + change.old.length == previous.start ->
                change.copy(old = change.old + previous.old, right = previous.right)
            else -> null
        }
        sealed = false
        if (merged == null) push(change) else undos[undos.lastIndex] = merged
    }

    /** 新しい未確定文を書き始めると、やり直しはできなくなる。 */
    fun startComposing() {
        if (!restoring) redos.clear()
    }

    // 空になった未確定文も、直前の確定操作より先に取り消せるよう同じ履歴に積む。
    fun recordDeletion(ic: EditorConnection, restore: () -> Unit) {
        val end = expected ?: return
        val snapshot = ic.snapshot(CONTEXT, CONTEXT) ?: return
        if (snapshot.cursor != end) return
        redos.clear()
        sealed = true
        push(Composition(end, snapshot.before(CONTEXT), snapshot.after(CONTEXT), restore))
    }

    /** 取り消しで消した未確定文は、やり直しで戻す。 */
    fun recordUndoneComposition(restore: () -> Unit) {
        redos.addLast(Composition(null, "", "", restore))
        sealed = true
    }

    /** 入力欄へ反映できたら true。カーソル位置を返さない入力欄では、履歴を残さずに反映する。 */
    fun apply(ic: EditorConnection, deleted: Int, inserted: String, track: Boolean = true,
              snapshot: EditorConnection.Snapshot? = if (track && (composingStart == null || deleted > 0)) ic.snapshot(deleted + CONTEXT, 0) else null): Boolean {
        val composing = composingStart
        var selected = ""
        var pos = if (track) (if (deleted > 0) snapshot?.cursor else composing ?: snapshot?.cursor) else null
        if (track && pos == null && deleted == 0 && composing == null) {
            // 範囲選択への上書きは、選択していた本文へ戻せるよう記録する。
            selected = ic.getSelectedText(0)?.toString().orEmpty()
            if (selected.isNotEmpty()) pos = ic.selectionStart()
        }
        val before = if (snapshot != null || deleted == 0) snapshot?.before(deleted + CONTEXT)
            else ic.getTextBeforeCursor(deleted, 0)?.toString()
        val old = if (deleted > 0) before?.takeLast(deleted).orEmpty() else selected
        if (track && deleted > 0 && old.length != deleted) return false
        val start = pos?.let { it - deleted }
        val end = start?.plus(inserted.length)
        ic.beginBatchEdit()
        try {
            if (deleted > 0 && !ic.deleteSurroundingText(deleted, 0) ||
                (inserted.isNotEmpty() || deleted == 0) && !ic.commitText(inserted, 1)) {
                detach()
                return false
            }
        } finally {
            ic.endBatchEdit()
        }
        composingStart = null
        expected = end
        val after = if (start == null || inserted.length + old.length > MAX_TEXT) null
            else ic.snapshot(inserted.length + CONTEXT, CONTEXT)
        val around = after?.before(inserted.length + CONTEXT)
        if (start == null || after == null || around == null || after.cursor != end || !around.endsWith(inserted)) {
            detach()
            return true
        }
        if (old.isEmpty() && inserted.isEmpty()) return true
        val typing = composing == null && old.isEmpty() && inserted.isNotBlank() &&
            inserted.codePointCount(0, inserted.length) == 1
        record(Edit(start, old, inserted, around.dropLast(inserted.length), after.after(CONTEXT), typing))
        return true
    }

    fun undo(ic: EditorConnection): Result {
        val entry = undos.lastOrNull() ?: return Result.EMPTY
        when (entry) {
            is Edit -> {
                if (!replace(ic, entry, entry.new, entry.old)) return Result.MISMATCH
                undos.removeLast()
                redos.addLast(entry)
            }
            is Composition -> {
                val snapshot = ic.snapshot(CONTEXT, CONTEXT) ?: return Result.MISMATCH
                if (snapshot.cursor != entry.at || snapshot.before(entry.left.length) != entry.left ||
                    snapshot.after(CONTEXT) != entry.right) return Result.MISMATCH
                undos.removeLast()
                restoreComposition(entry)
            }
        }
        sealed = true
        return Result.DONE
    }

    fun redo(ic: EditorConnection): Result {
        val entry = redos.lastOrNull() ?: return Result.EMPTY
        when (entry) {
            is Edit -> {
                if (!replace(ic, entry, entry.old, entry.new)) return Result.MISMATCH
                redos.removeLast()
                push(entry)
            }
            is Composition -> {
                redos.removeLast()
                restoreComposition(entry)
            }
        }
        sealed = true
        return Result.DONE
    }

    private fun restoreComposition(entry: Composition) {
        composingStart = null
        restoring = true
        try {
            entry.restore()
        } finally {
            restoring = false
        }
    }

    /** 変更位置にある [from] を [to] に置き換える。カーソルが離れていても文脈が合えば戻る。 */
    private fun replace(ic: EditorConnection, edit: Edit, from: String, to: String): Boolean {
        val reach = maxOf(SEARCH, from.length + CONTEXT)
        val snapshot = ic.snapshot(reach, reach) ?: return false
        val begin = edit.start - snapshot.offset - edit.left.length
        val expectedText = edit.left + from + edit.right
        if (begin < 0 || !snapshot.text.startsWith(expectedText, begin)) return false
        val end = edit.start + from.length
        ic.beginBatchEdit()
        try {
            if (snapshot.cursor != end && !ic.setSelection(end, end)) return false
            if (from.isNotEmpty() && !ic.deleteSurroundingText(from.length, 0)) return false
            if (to.isNotEmpty() && !ic.commitText(to, 1)) return false
        } finally {
            ic.endBatchEdit()
        }
        composingStart = null
        expected = edit.start + to.length
        return true
    }

    private companion object {
        const val LIMIT = 64
        const val CONTEXT = 24
        const val SEARCH = 1024
        const val MAX_TEXT = 4096
        const val SENTENCE_END = "。、.!?！？\n"
    }
}
