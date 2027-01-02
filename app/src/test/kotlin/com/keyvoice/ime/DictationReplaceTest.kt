package com.keyvoice.ime

import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import com.keyvoice.converter.KanaKanjiConverter
import com.keyvoice.converter.TrieDictionary
import com.keyvoice.ime.ime.EditorConnection
import com.keyvoice.ime.ime.EditorHistory
import com.keyvoice.ime.ime.ImeController
import com.keyvoice.ime.ime.InputConnectionBridge
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 音声の区切りの差し替えを、標準の EditText 以外の入力欄の実際の接続で確かめる。 */
@RunWith(RobolectricTestRunner::class)
class DictationReplaceTest {
    @get:Rule val compose = createComposeRule()

    private fun replacesIn(tag: String, text: () -> String, view: () -> View) {
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
        lateinit var controller: ImeController
        val messages = mutableListOf<String>()
        fun step(action: () -> Unit) { compose.runOnUiThread(action); compose.waitForIdle() }
        step {
            val target = checkNotNull(view().onCreateInputConnection(EditorInfo())) { "入力欄の接続がない" }
            val editor = EditorConnection(target)
            controller = ImeController(KanaKanjiConverter(TrieDictionary.loadBundled()), CoroutineScope(Dispatchers.Main))
            controller.editorBridge = InputConnectionBridge(EditorHistory(), { editor }, { EditorInfo() }, { false },
                { null }, {}, { messages += it })
            controller.onDictationText("前の文。")
            controller.onDictationText("今日は会議です。")
        }
        assertEquals("前の文。今日は会議です。", text())
        step { controller.chooseDictationVariant("今日は、会議です。") }
        assertEquals("前の文。今日は、会議です。", text())
        step { controller.undo() }
        assertEquals("$messages", "前の文。今日は会議です。", text())
    }

    @Test fun replacesInComposeValueField() {
        var value by mutableStateOf("")
        lateinit var view: View
        compose.setContent {
            view = LocalView.current
            Column { BasicTextField(value, { value = it }, Modifier.testTag("field")) }
        }
        replacesIn("field", { value }, { view })
    }

    @Test fun replacesInComposeStateField() {
        lateinit var state: TextFieldState
        lateinit var view: View
        compose.setContent {
            view = LocalView.current
            state = rememberTextFieldState()
            Column { BasicTextField(state, Modifier.testTag("field")) }
        }
        replacesIn("field", { state.text.toString() }, { view })
    }
}
