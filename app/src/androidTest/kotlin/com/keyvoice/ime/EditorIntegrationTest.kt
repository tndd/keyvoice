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
}
