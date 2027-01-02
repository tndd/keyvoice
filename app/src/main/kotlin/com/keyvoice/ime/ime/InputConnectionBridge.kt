package com.keyvoice.ime.ime

import android.text.InputType
import android.text.SpannableString
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.UnderlineSpan
import android.view.KeyEvent
import android.view.inputmethod.CursorAnchorInfo
import android.view.inputmethod.EditorInfo

/** Enter で実行する操作。送信などの指定があっても、Enter で実行しない入力欄では改行にする。 */
internal fun enterAction(imeOptions: Int): Int =
    if (imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0) EditorInfo.IME_ACTION_NONE
    else imeOptions and EditorInfo.IME_MASK_ACTION

internal fun enterKey(imeOptions: Int): EnterKey = when (enterAction(imeOptions)) {
    EditorInfo.IME_ACTION_SEARCH -> EnterKey.SEARCH
    EditorInfo.IME_ACTION_GO -> EnterKey.GO
    EditorInfo.IME_ACTION_SEND -> EnterKey.SEND
    EditorInfo.IME_ACTION_DONE -> EnterKey.DONE
    EditorInfo.IME_ACTION_NEXT -> EnterKey.NEXT
    EditorInfo.IME_ACTION_PREVIOUS -> EnterKey.PREVIOUS
    else -> EnterKey.NEWLINE
}

/** コントローラの編集操作を、履歴を残しながら入力欄（InputConnection）へ反映する。 */
internal class InputConnectionBridge(
    private val history: EditorHistory,
    private val editor: () -> EditorConnection?,
    private val editorInfo: () -> EditorInfo?,
    private val isPassword: () -> Boolean,
    private val anchor: () -> CursorAnchorInfo?,
    private val clearAnchor: () -> Unit,
    private val showMessage: (String) -> Unit,
) : ImeEditorBridge {
    override fun selectionMatches(expected: String) = selected() == expected
    override fun selected() = editor()?.getSelectedText(0)?.toString().orEmpty()
    override fun following() = editor()?.getTextAfterCursor(32, 0)?.toString().orEmpty()

    override fun setComposingText(text: String) = compose(text, text.length)

    override fun compose(text: String, cursor: Int) = write(text, text, cursor)

    override fun compose(text: String, cursor: Int, marked: IntRange) {
        // 装飾を付けると既定の下線が消えるので、下線も付ける。
        val styled = SpannableString(text)
        styled.setSpan(UnderlineSpan(), 0, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        styled.setSpan(BackgroundColorSpan(0x662E66E6), marked.first, marked.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        write(styled, text, cursor)
    }

    private fun write(shown: CharSequence, text: String, cursor: Int) {
        val ic = editor() ?: return
        clearAnchor()
        val start = history.composingStart ?: ic.cursor()
        if (history.composingStart == null && text.isNotEmpty()) history.startComposing()
        ic.beginBatchEdit()
        try {
            if (!ic.setComposingText(shown, 1)) return history.detach()
            history.composingStart = start?.takeIf { text.isNotEmpty() }
            history.expected = start?.plus(cursor)
            if (start != null && cursor != text.length) ic.setSelection(start + cursor, start + cursor)
        } finally {
            ic.endBatchEdit()
        }
    }

    override fun matchesLast(text: String) = editor()?.let { history.matches(it, text) } == true
    override fun forgetLast() = history.forget()
    /** 文節を示すためにカーソルを置いた位置。その通知はタップとして扱わない。 */
    var parked: Int? = null
        private set
    /** 音声で入れた文に触れて、カーソルが末尾を離れている。自分で動かしたら下ろす。 */
    var touched = false

    override fun returnCursor() {
        touched = false
        parked = null
        history.expected?.let { editor()?.setSelection(it, it) }
    }

    override fun parkCursor(back: Int) {
        val at = history.expected?.minus(back) ?: return
        touched = false
        parked = at
        editor()?.setSelection(at, at)
    }

    override fun recordDeletion(restore: () -> Unit) {
        val ic = editor() ?: return
        history.recordDeletion(ic, restore)
    }

    override fun undoEditor(): Boolean {
        val result = editor()?.let(history::undo)
        notifyMismatch(result, "文面が変わっているため元に戻せません")
        return result == EditorHistory.Result.DONE
    }

    override fun redoEditor() {
        notifyMismatch(editor()?.let(history::redo), "文面が変わっているためやり直せません")
    }

    override fun recordUndoneComposition(restore: () -> Unit) = history.recordUndoneComposition(restore)

    private fun notifyMismatch(result: EditorHistory.Result?, message: String) {
        if (result == EditorHistory.Result.MISMATCH) {
            showMessage(message)
        }
    }

    override fun commitText(text: String) {
        val ic = editor() ?: return
        history.apply(ic, 0, text, !isPassword())
    }

    override fun deleteBackward() {
        val ic = editor() ?: return
        val data = if (isPassword()) null else ic.snapshot(256, 0)
        if (data == null) {
            history.detach()
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL))
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL))
            return
        }
        val before = data.before(256)
        if (before.isNotEmpty()) history.apply(ic, before.length - before.step(before.length, -1), "", snapshot = data)
    }

    override fun replacePrecedingText(deleteLength: Int, replacement: String): Boolean {
        val ic = editor() ?: return false
        return history.apply(ic, deleteLength, replacement)
    }

    override fun notifyUser(message: String) = showMessage(message)

    override fun sendEnterAction() {
        val ic = editor() ?: return
        val info = editorInfo()
        val options = info?.imeOptions ?: 0
        if (options and EditorInfo.IME_FLAG_NO_ENTER_ACTION != 0 && (info?.inputType ?: 0) and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0) {
            history.apply(ic, 0, "\n", !isPassword())
            return
        }
        val handled = enterKey(options) != EnterKey.NEWLINE && ic.performEditorAction(enterAction(options))
        if (!handled) {
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
        }
    }

    override fun getPrecedingContext(maxChars: Int): String {
        return editor()?.getTextBeforeCursor(maxChars, 0)?.toString().orEmpty()
    }

    override fun visualOffset(text: String, offset: Int, direction: Int): Int? {
        val start = history.composingStart ?: return null
        return anchor()?.visualTarget(text, start, offset, direction)
    }

    // 確定済みなら入力先のレイアウトに上下移動を委ねる。単一行や先頭・末尾ではフォーカス外れを防ぐ。
    override fun moveLine(direction: Int) {
        val ic = editor() ?: return
        val inputType = editorInfo()?.inputType ?: 0
        if (direction == 0 || isSingleLineInput(inputType)) return
        val boundary = if (isPassword()) null else ic.snapshot(1, 1)
        if (!shouldSendVerticalMove(inputType, direction, boundary?.cursor, boundary?.let { it.after(1).isEmpty() })) return
        val key = if (direction < 0) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN
        val now = android.os.SystemClock.uptimeMillis()
        val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, key, 0, 0,
            android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, android.view.InputDevice.SOURCE_DPAD)
        if (ic.sendKeyEvent(down)) {
            val up = KeyEvent(now, now, KeyEvent.ACTION_UP, key, 0, 0,
                android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, android.view.InputDevice.SOURCE_DPAD)
            ic.sendKeyEvent(up)
        } else relocate(direction, true)
    }
    override fun moveCursor(delta: Int) = relocate(delta, false)

    private fun relocate(delta: Int, vertical: Boolean) {
        val ic = editor() ?: return
        val radius = if (vertical) 2048 else 256
        val data = if (isPassword()) null else ic.snapshot(radius, radius)
        if (data != null) {
            var pos = data.position
            if (vertical) pos = lineTarget(data.text, pos, delta)
            else repeat(kotlin.math.abs(delta)) { pos = data.text.step(pos, delta) }
            val absolute = pos + data.offset
            if (ic.setSelection(absolute, absolute)) return
        }
        val key = when {
            vertical && delta < 0 -> KeyEvent.KEYCODE_DPAD_UP
            vertical -> KeyEvent.KEYCODE_DPAD_DOWN
            delta < 0 -> KeyEvent.KEYCODE_DPAD_LEFT
            else -> KeyEvent.KEYCODE_DPAD_RIGHT
        }
        repeat(kotlin.math.abs(delta)) {
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
            ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
        }
    }
}
