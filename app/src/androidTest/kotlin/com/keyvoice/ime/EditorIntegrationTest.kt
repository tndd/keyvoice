package com.keyvoice.ime

import android.widget.EditText
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.test.platform.app.InstrumentationRegistry
import com.keyvoice.ime.data.KeyboardLayoutMode
import com.keyvoice.ime.data.SettingsRepository
import com.keyvoice.ime.ime.EditorHistory
import com.keyvoice.ime.ime.EditorConnection
import android.view.inputmethod.*
import com.keyvoice.ime.ime.step
import com.keyvoice.ime.ime.visualTarget
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class EditorIntegrationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun visualRowsRejectStaleOrMissingBounds() {
        val builder = CursorAnchorInfo.Builder().setMatrix(android.graphics.Matrix())
            .setComposingText(10, "あいうえ").setSelectionRange(13, 13)
            .setInsertionMarkerLocation(20f, 30f, 52f, 60f, 1)
        assertEquals(null, builder.build().visualTarget("あいうえ", 10, 3, -1))
        repeat(4) {
            val x = it % 2 * 20f
            val y = it / 2 * 30f
            builder.addCharacterBounds(10 + it, x, y, x + 20, y + 30, 1)
        }
        val info = builder.build()
        assertEquals(1, info.visualTarget("あいうえ", 10, 3, -1))
        assertEquals(null, info.visualTarget("あいうえ", 10, 2, -1))
        assertEquals(null, info.visualTarget("別の文字", 10, 3, -1))

        // 混在フォント等で同行に数pxの上下差があっても、同じ行へ横飛びせず隣の行を選ぶ。
        val mixed = CursorAnchorInfo.Builder().setMatrix(android.graphics.Matrix())
            .setComposingText(0, "あいうえ").setSelectionRange(3, 3)
            .setInsertionMarkerLocation(20f, 30f, 52f, 60f, 1)
            .addCharacterBounds(0, 0f, 1f, 20f, 30f, 1)
            .addCharacterBounds(1, 20f, 0f, 40f, 30f, 1)
            .addCharacterBounds(2, 0f, 28f, 20f, 60f, 1)
            .addCharacterBounds(3, 20f, 30f, 40f, 60f, 1)
            .build()
        assertEquals(1, mixed.visualTarget("あいうえ", 0, 3, -1))
        assertEquals(null, mixed.visualTarget("あいうえ", 0, 3, 1))
        assertEquals(null, mixed.visualTarget("あいうえ", 0, 3, 0))
        assertEquals(null, mixed.visualTarget("あいうえ", 0, 3, 2))

        // 空 Rect が混在しても別行と誤認しない。
        val withEmpty = CursorAnchorInfo.Builder().setMatrix(android.graphics.Matrix())
            .setComposingText(0, "あい").setSelectionRange(1, 1)
            .setInsertionMarkerLocation(20f, 30f, 52f, 60f, 1)
            .addCharacterBounds(0, 0f, 0f, 0f, 0f, 1)
            .addCharacterBounds(1, 20f, 30f, 40f, 60f, 1)
            .build()
        assertEquals(null, withEmpty.visualTarget("あい", 0, 1, -1))

        val single = android.text.InputType.TYPE_CLASS_TEXT
        val multi = single or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
        val imeMulti = single or android.text.InputType.TYPE_TEXT_FLAG_IME_MULTI_LINE
        assertEquals(false, com.keyvoice.ime.ime.shouldSendVerticalMove(single, -1, 3, false))
        assertEquals(false, com.keyvoice.ime.ime.shouldSendVerticalMove(android.text.InputType.TYPE_CLASS_NUMBER, 1, 1, false))
        assertEquals(false, com.keyvoice.ime.ime.shouldSendVerticalMove(android.text.InputType.TYPE_CLASS_PHONE, -1, 2, false))
        assertEquals(false, com.keyvoice.ime.ime.shouldSendVerticalMove(android.text.InputType.TYPE_CLASS_DATETIME, 1, 2, false))
        assertEquals(false, com.keyvoice.ime.ime.shouldSendVerticalMove(multi, -1, 0, false))
        assertEquals(false, com.keyvoice.ime.ime.shouldSendVerticalMove(multi, 1, 10, true))
        assertEquals(true, com.keyvoice.ime.ime.shouldSendVerticalMove(multi, -1, 3, false))
        assertEquals(true, com.keyvoice.ime.ime.shouldSendVerticalMove(multi, 1, 3, false))
        assertEquals(true, com.keyvoice.ime.ime.shouldSendVerticalMove(imeMulti, -1, 3, false))
        assertEquals(true, com.keyvoice.ime.ime.shouldSendVerticalMove(android.text.InputType.TYPE_NULL, 1, 3, false))
    }

    @Test fun migrationAndPanelSwitches() = runBlocking {
        val context = instrumentation.targetContext
        val job = SupervisorJob()
        val file = File(context.cacheDir, "panel-${System.nanoTime()}.preferences_pb")
        val store = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) { file }
        try {
            store.edit {
                it[intPreferencesKey("keyboard_height_percent")] = 120
                it[intPreferencesKey("flick_distance_dp")] = 26
            }
            val screen = MutableStateFlow("cover")
            val repo = SettingsRepository(context, store, screen)
            assertEquals(100, repo.settingsFlow.first().keyboardHeightPercent)
            assertEquals(20, repo.settingsFlow.first().flickDistanceDp)
            repo.update { it.copy(separateScreens = true) }
            repo.update { it.copy(keyboardHeightPercent = 120, flickDistanceDp = 26, repeatDelayMs = 650, guideDelayMs = 250, clipMinutes = 5) }
            screen.value = "inner"
            assertEquals(100, repo.settingsFlow.first().keyboardHeightPercent)
            repo.update { it.copy(dialDiameter = 136, defaultLayout = KeyboardLayoutMode.QWERTY_EN) }
            screen.value = "cover"
            val restored = SettingsRepository(context, store, screen)
            assertEquals(650, restored.settingsFlow.first().repeatDelayMs)
            assertEquals(250, restored.settingsFlow.first().guideDelayMs)
            assertEquals(5, restored.settingsFlow.first().clipMinutes)
            assertEquals(120, restored.settingsFlow.first().keyboardHeightPercent)
            assertEquals(26, restored.settingsFlow.first().flickDistanceDp)
            assertEquals(114, restored.settingsFlow.first().dialDiameter)
            screen.value = ""
            assertEquals(20, restored.settingsFlow.first().flickDistanceDp)
            screen.value = "inner"
            assertEquals(136, restored.settingsFlow.first().dialDiameter)
            restored.update { it.copy(separateScreens = false) }
            assertEquals(KeyboardLayoutMode.FLICK_12KEY, restored.settingsFlow.first().defaultLayout)
        } finally {
            job.cancelAndJoin()
            file.delete()
        }
        Unit
    }

    @Test fun oneReadPerCheckAndNoSelectionCache() {
        instrumentation.runOnMainSync {
            val edit = EditText(instrumentation.targetContext)
            var reads = 0
            var fail = false
            val ic = EditorConnection(object : InputConnectionWrapper(edit.onCreateInputConnection(EditorInfo()), false) {
                override fun getSurroundingText(beforeLength: Int, afterLength: Int, flags: Int): SurroundingText? {
                    reads++
                    if (fail) return null
                    return super.getSurroundingText(beforeLength, afterLength, flags)
                }
                override fun getExtractedText(request: ExtractedTextRequest, flags: Int): ExtractedText? {
                    reads++
                    if (fail) return null
                    return super.getExtractedText(request, flags)
                }
                override fun getTextBeforeCursor(n: Int, flags: Int): CharSequence? = error("extra IPC")
                override fun getTextAfterCursor(n: Int, flags: Int): CharSequence? = error("extra IPC")
            })
            edit.setText("abc")
            edit.setSelection(3)
            val history = EditorHistory().apply { expected = 3 }
            history.recordDeletion(ic) { error("stale undo") }
            assertEquals(1, reads)
            edit.setSelection(1)
            history.undo(ic)
            assertEquals(2, reads)
            fail = true
            assertEquals(null, ic.cursor())
            assertEquals(3, reads)
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                assertEquals(EditorConnection.SelectionUpdate(null, null), ic.selectionUpdate(true))
                assertEquals(4, reads)
            }

            // partialStartOffset == 0 も部分取得として拒否する。
            assertEquals(
                null,
                EditorConnection.fromExtracted(ExtractedText().apply {
                    text = "ab"
                    startOffset = 0
                    selectionStart = 2
                    selectionEnd = 2
                    partialStartOffset = 0
                    partialEndOffset = 2
                }),
            )

            // 長文でも cursor() は周辺文字をコピーせず位置だけ取得する。
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                edit.setText("あ".repeat(500))
                edit.setSelection(500)
                var copied = -1
                val bounded = EditorConnection(object : InputConnectionWrapper(edit.onCreateInputConnection(EditorInfo()), false) {
                    override fun getSurroundingText(beforeLength: Int, afterLength: Int, flags: Int): SurroundingText? {
                        copied = beforeLength + afterLength
                        return super.getSurroundingText(beforeLength, afterLength, flags)
                    }
                    override fun getExtractedText(request: ExtractedTextRequest, flags: Int): ExtractedText? =
                        error("full text IPC")
                })
                assertEquals(500, bounded.cursor())
                assertEquals(0, copied)
            }

            // composingStart が残っていても deleted > 0 の編集を握りつぶさない。
            edit.setText("abcd")
            edit.setSelection(4)
            val real = EditorConnection(edit.onCreateInputConnection(EditorInfo())!!)
            val replacing = EditorHistory().apply { composingStart = 1 }
            replacing.apply(real, 2, "XY")
            assertEquals("abXY", edit.text.toString())
            replacing.undo(real)
            assertEquals("abcd", edit.text.toString())

            // composingStart が実態とずれて確定後のカーソル位置が一致しない場合は履歴に積まない。
            edit.setText("ab")
            edit.setSelection(2)
            val drifted = EditorHistory().apply { composingStart = 0 }
            drifted.apply(real, 0, "Z")
            assertEquals("abZ", edit.text.toString())
            assertEquals(null, drifted.expected)
            drifted.undo(real)
            assertEquals("abZ", edit.text.toString())

            // 選択範囲と前後文脈を API 31+ では 1 回の getSurroundingText で取得できる。
            assertEquals(
                EditorConnection.SelectionSnapshot("漢字", "前の", "後ろ"),
                EditorConnection.fromSurroundingSelection("前の漢字後ろ", 4, 2, 2, 2),
            )
            assertEquals(null, EditorConnection.fromSurroundingSelection("同じ位置", 2, 2, 32, 32))
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
                edit.setText("左側の文脈[選択部分]右側の文脈")
                edit.setSelection(5, 11)
                var selectionReads = 0
                val selConn = EditorConnection(object : InputConnectionWrapper(edit.onCreateInputConnection(EditorInfo()), false) {
                    override fun getSurroundingText(beforeLength: Int, afterLength: Int, flags: Int): SurroundingText? {
                        selectionReads++
                        return super.getSurroundingText(beforeLength, afterLength, flags)
                    }
                    override fun getSelectedText(flags: Int): CharSequence? = error("extra IPC")
                    override fun getTextBeforeCursor(n: Int, flags: Int): CharSequence? = error("extra IPC")
                    override fun getTextAfterCursor(n: Int, flags: Int): CharSequence? = error("extra IPC")
                })
                assertEquals(
                    EditorConnection.SelectionSnapshot("[選択部分]", "左側の文脈", "右側の文脈"),
                    selConn.selectionUpdate(true).also { assertEquals(null, it.cursor) }.selection,
                )
                assertEquals(1, selectionReads)
                edit.setSelection(5)
                assertEquals(EditorConnection.SelectionUpdate(5, null), selConn.selectionUpdate(true))
                assertEquals(2, selectionReads)
                edit.setSelection(11, 5)
                assertEquals("[選択部分]", selConn.selectionUpdate(false).selection?.selected)
                assertEquals(3, selectionReads)
            }
        }
    }

    @Test fun deletedPreeditIsCheckedBeforeCommittedHistory() {
        instrumentation.runOnMainSync {
            val edit = EditText(instrumentation.targetContext)
            val ic = EditorConnection(edit.onCreateInputConnection(EditorInfo())!!)
            val history = EditorHistory()
            history.apply(ic, 0, "か")
            var restored = 0
            history.recordDeletion(ic) { restored++ }
            history.undo(ic)
            assertEquals(1, restored)
            assertEquals("か", edit.text.toString())
            history.recordDeletion(ic) { restored++ }
            edit.setSelection(0)
            history.undo(ic)
            assertEquals(1, restored)
            edit.setSelection(1)
            history.recordDeletion(ic) { restored++ }
            edit.setText("き")
            edit.setSelection(1)
            history.undo(ic)
            assertEquals(1, restored)
            assertEquals("き", edit.text.toString())
            history.apply(ic, 0, "く")
            history.recordDeletion(ic) { restored++ }
            history.reset()
            history.undo(ic)
            assertEquals(1, restored)
        }
    }

    @Test fun undoRechecksRealEditorAndRespectsGraphemes() {
        instrumentation.runOnMainSync {
            val edit = EditText(instrumentation.targetContext)
            val ic = EditorConnection(edit.onCreateInputConnection(EditorInfo())!!)
            val history = EditorHistory()
            history.apply(ic, 0, "朝")
            history.apply(ic, 0, "ごはん")
            history.undo(ic)
            assertEquals("朝", edit.text.toString())
            history.undo(ic)
            assertEquals("", edit.text.toString())
            history.apply(ic, 0, "今日")
            edit.setText("明日")
            edit.setSelection(2)
            history.undo(ic)
            assertEquals("明日", edit.text.toString())
            for (symbol in listOf("😀", "か\u3099", "👨‍👩‍👧‍👦")) {
                assertEquals(0, symbol.step(symbol.length, -1))
            }
        }
    }

    @Test fun undoRedoWorksPerUnit() {
        instrumentation.runOnMainSync {
            val edit = EditText(instrumentation.targetContext)
            val ic = EditorConnection(edit.onCreateInputConnection(EditorInfo())!!)
            val history = EditorHistory()
            fun text() = edit.text.toString()
            // 続けて打った文字は1つの塊、確定した語は別の塊になる。
            for (char in "abc") history.apply(ic, 0, char.toString())
            history.apply(ic, 0, "日本語")
            assertEquals(EditorHistory.Result.DONE, history.undo(ic))
            assertEquals("abc", text())
            history.undo(ic)
            assertEquals("", text())
            history.redo(ic)
            history.redo(ic)
            assertEquals("abc日本語", text())
            assertEquals(EditorHistory.Result.EMPTY, history.redo(ic))
            // 続けて消した文字は1回で戻る。
            repeat(3) { history.apply(ic, 1, "") }
            assertEquals("abc", text())
            history.undo(ic)
            assertEquals("abc日本語", text())
            // カーソルを動かしても文面が合えば戻り、接続が切れても履歴は残る。
            edit.setSelection(0)
            history.detach()
            assertEquals(EditorHistory.Result.DONE, history.undo(ic))
            assertEquals("abc", text())
            // 文面が変わっていれば何も変えず、元の文面に戻れば使える。
            edit.setText("xyz")
            assertEquals(EditorHistory.Result.MISMATCH, history.undo(ic))
            assertEquals("xyz", text())
            edit.setText("abc")
            assertEquals(EditorHistory.Result.DONE, history.undo(ic))
            assertEquals("", text())
            // 新しい入力の後はやり直せない。
            history.apply(ic, 0, "新規")
            assertEquals(EditorHistory.Result.EMPTY, history.redo(ic))
            // 選択範囲への上書きも元に戻る。
            history.reset()
            edit.setText("前の語です")
            edit.setSelection(2, 3)
            history.apply(ic, 0, "単語")
            assertEquals("前の単語です", text())
            history.undo(ic)
            assertEquals("前の語です", text())
        }
    }

    /** カーソル位置を一切返さない入力欄では、履歴を残さずに直前の文だけを差し替える。 */
    @Test fun replacesWithoutCursorPosition() {
        instrumentation.runOnMainSync {
            val edit = EditText(instrumentation.targetContext)
            val ic = EditorConnection(object : InputConnectionWrapper(edit.onCreateInputConnection(EditorInfo()), false) {
                override fun getSurroundingText(beforeLength: Int, afterLength: Int, flags: Int): SurroundingText? = null
                override fun getExtractedText(request: ExtractedTextRequest, flags: Int): ExtractedText? = null
            })
            val history = EditorHistory()
            history.apply(ic, 0, "今日は会議です。")
            assertEquals(true, history.apply(ic, 8, "今日は、会議です。"))
            assertEquals("今日は、会議です。", edit.text.toString())
            assertEquals(false, history.apply(ic, 20, "短い"))
            assertEquals("今日は、会議です。", edit.text.toString())
        }
    }
}
