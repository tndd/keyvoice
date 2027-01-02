package com.keyvoice.ime

import android.text.InputType
import android.text.style.BackgroundColorSpan
import android.view.InputDevice
import android.view.MotionEvent
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.keyvoice.converter.KanaKanjiConverter
import com.keyvoice.converter.TrieDictionary
import com.keyvoice.ime.data.KeyVoiceSettings
import com.keyvoice.ime.data.KeyboardLayoutMode
import com.keyvoice.ime.data.ToolbarItem
import com.keyvoice.ime.ime.ClipHistory
import com.keyvoice.ime.ime.CorrectionSession
import com.keyvoice.ime.ime.EditorConnection
import com.keyvoice.ime.ime.EditorHistory
import com.keyvoice.ime.ime.ImeController
import com.keyvoice.ime.ime.InputConnectionBridge
import com.keyvoice.ime.ime.ui.GestureOptions
import com.keyvoice.ime.ime.ui.KeyAreas
import com.keyvoice.ime.ime.ui.KeyVoiceImeRoot
import com.keyvoice.ime.ime.ui.LocalGestures
import com.keyvoice.ime.ime.ui.LocalKeyAreas
import com.keyvoice.ime.ime.ui.PanelBack
import com.keyvoice.ime.ime.ui.SingleTouchLayout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * 本物のキーボード画面・入力の処理・入力欄をつないで、端末を使わずに操作する。
 * サービスの起動や画面の回転、ガイドの窓との重なりは KeyboardProbeTest で確かめる。
 */
@RunWith(RobolectricTestRunner::class)
class KeyboardUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val app = RuntimeEnvironment.getApplication() as? KeyVoiceApp
    private val converter = app?.converter ?: KanaKanjiConverter(dictionary)
    private val history = EditorHistory()
    private val clips = ClipHistory { 0L }.apply { configure(60) }
    private val back = PanelBack()
    private val info = EditorInfo()
    private val actions = mutableListOf<Int>()
    private var guesses: List<Pair<String, String>> = emptyList()
    private var settings = KeyVoiceSettings(
        defaultLayout = KeyboardLayoutMode.FLICK_12KEY, enableLiveConversion = false, enableZenzLlm = false,
        flickDistanceDp = 20, toolbar = ToolbarItem.entries,
    )
    private val controller = ImeController(converter, scope, typedGuesses = { _, _ -> guesses },
        onPersistHistory = { app?.persistWords() })
    private lateinit var field: EditText
    private lateinit var keyboard: SingleTouchLayout
    private val density get() = compose.activity.resources.displayMetrics.density

    @After fun stop() = scope.cancel()

    private fun open(change: (KeyVoiceSettings) -> KeyVoiceSettings = { it }) {
        settings = change(settings)
        compose.runOnUiThread {
            val activity = compose.activity
            field = EditText(activity)
            field.setOnEditorActionListener { _, action, _ -> actions += action; true }
            info.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            val edits = CorrectionSession(controller, converter, scope, { _, _, _ -> emptyList() }, { _, _ -> null }, {})
            controller.editorBridge = InputConnectionBridge(
                history, { connection }, { info }, { false }, { null }, {}, {},
            )
            controller.applySettings(settings)
            controller.onStartInput(isPassword = false, isNumericOrAscii = false)
            val areas = KeyAreas()
            val view = ComposeView(activity).apply {
                setContent {
                    val state by controller.uiState.collectAsState()
                    CompositionLocalProvider(
                        LocalGestures provides GestureOptions(threshold = settings.flickDistanceDp, haptic = false),
                        LocalKeyAreas provides areas,
                    ) { Root(state, edits) }
                }
            }
            keyboard = SingleTouchLayout(activity, areas).apply { addView(view) }
            activity.setContentView(LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                // 入力欄が伸びると、押している間にキーの位置がずれる。
                addView(field, LinearLayout.LayoutParams.MATCH_PARENT, (120 * density).toInt())
                addView(keyboard)
            })
            field.requestFocus()
            connection = EditorConnection(checkNotNull(field.onCreateInputConnection(info)))
        }
        compose.waitForIdle()
    }

    private var connection: EditorConnection? = null

    @androidx.compose.runtime.Composable
    private fun Root(state: com.keyvoice.ime.ime.ImeUiState, edits: CorrectionSession) = KeyVoiceImeRoot(
        clips = clips.items, clearClips = clips::clear, paste = { clips.dismissQuick(); controller.paste(it) },
        quickClip = clips.quick, dismissQuick = clips::dismissQuick, removeClip = clips::remove,
        toggleClips = { settings = settings.copy(clipMinutes = -1); clips.configure(-1); controller.applySettings(settings) },
        insertEmoji = controller::paste, undo = controller::undo, redo = controller::redo,
        state = state, edits = edits, darkTheme = false,
        onFlickChar = controller::onFlickChar, onJapaneseSwipe = controller::onJapaneseSwipe,
        onCycleModifier = controller::onCycleModifier, onQwertyChar = controller::onQwertyChar,
        onEnglishSwipe = controller::onEnglishSwipe, onDirectText = controller::onDirectText,
        onBackspace = { controller.onBackspace() }, onMoveCursor = controller::onMoveCursor,
        onSpace = controller::onSpace, onEnter = controller::onEnter, onShift = controller::toggleShift,
        onSelectCandidate = controller::onSelectCandidate, onDeleteCandidate = controller::deleteCandidate,
        onSelectReconvertCandidate = controller::onSelectReconvertCandidate,
        onTriggerSelectionLlmReconvert = {}, onUndoSelectionReconvert = {}, onDismissSelectionReconvert = {},
        onRevertLiveToHiragana = controller::revertLiveToHiragana,
        onSwitchLayout = controller::setLayoutMode, onCycleLayout = controller::cycleLayoutMode,
        onToggleDictation = {}, onStopVoice = {}, onCancelVoice = {}, onSwitchToNextIme = {}, onOpenSettings = {},
        panelBack = back,
    )

    private fun shown(name: String) =
        compose.onAllNodes(hasText(name) or hasContentDescription(name), useUnmergedTree = true).fetchSemanticsNodes()

    /** 候補欄にも同じ文字が並ぶことがあるので、いちばん下にあるものをキーとみなす。 */
    private fun key(name: String): Rect {
        compose.waitUntil(5_000) { shown(name).isNotEmpty() }
        return shown(name).maxBy { it.boundsInWindow.top }.boundsInWindow
    }

    /** [at] を [from] ミリ秒に押し、(dx, dy) へ払って [to] ミリ秒に離す。 */
    private class Press(val at: Offset, val from: Long, val to: Long, val dx: Int = 0, val dy: Int = 0)

    private fun press(name: String, from: Long, to: Long, dx: Int = 0, dy: Int = 0) = Press(key(name).center, from, to, dx, dy)

    /** 複数の指の操作を、重なりも含めて時刻どおりに画面へ送る。 */
    private fun play(vararg presses: Press) {
        val order = presses.indices.flatMap { i ->
            val press = presses[i]
            listOfNotNull(Triple(press.from, 2, i), Triple(press.to, 0, i),
                Triple(press.from + 8, 1, i).takeIf { press.dx != 0 || press.dy != 0 })
        }.sortedWith(compareBy({ it.first }, { it.second }))
        val held = java.util.TreeMap<Int, Int>()
        val moved = mutableSetOf<Int>()
        val start = compose.mainClock.currentTime
        var down = 0L
        compose.mainClock.autoAdvance = false
        for ((time, kind, i) in order) {
            (start + time - compose.mainClock.currentTime).takeIf { it > 0 }?.let(compose.mainClock::advanceTimeBy)
            if (kind == 2) {
                if (held.isEmpty()) down = start + time
                held[(0..9).first { it !in held }] = i
            }
            if (kind == 1) moved += i
            val ids = held.keys.toList()
            val index = ids.indexOfFirst { held[it] == i }
            val action = when {
                kind == 1 -> MotionEvent.ACTION_MOVE
                ids.size == 1 -> if (kind == 2) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_UP
                else -> (if (kind == 2) MotionEvent.ACTION_POINTER_DOWN else MotionEvent.ACTION_POINTER_UP) or (index shl 8)
            }
            val properties = Array(ids.size) { n ->
                MotionEvent.PointerProperties().apply { id = ids[n]; toolType = MotionEvent.TOOL_TYPE_FINGER }
            }
            val coords = Array(ids.size) { n ->
                val press = presses[held.getValue(ids[n])]
                val shift = if (held.getValue(ids[n]) in moved) 32 * density else 0f
                MotionEvent.PointerCoords().apply {
                    x = press.at.x + press.dx * shift
                    y = press.at.y + press.dy * shift
                    pressure = 1f
                    size = 1f
                }
            }
            val event = MotionEvent.obtain(down, start + time, action, ids.size, properties, coords, 0, 0, 1f, 1f, 0, 0,
                InputDevice.SOURCE_TOUCHSCREEN, 0)
            compose.runOnUiThread { compose.activity.window.decorView.dispatchTouchEvent(event) }
            event.recycle()
            if (kind == 0) held.remove(ids[index])
        }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
    }

    private fun tap(name: String, dx: Int = 0, dy: Int = 0) = play(press(name, 0, 40, dx, dy))

    private fun text() = compose.runOnUiThread<String> { field.text.toString() }
    private fun composing() = BaseInputConnection.getComposingSpanStart(field.text) >= 0

    /** 色の付いた文節。 */
    private fun marked() = field.text.run {
        getSpans(0, length, BackgroundColorSpan::class.java).firstOrNull()?.let { substring(getSpanStart(it), getSpanEnd(it)) }
    }

    /** 押している長さを不揃いにして、後の指が先に離れる組を混ぜる。 */
    private fun alternate(a: String, b: String, step: Long): Array<Press> {
        val keys = listOf(key(a).center, key(b).center)
        val random = java.util.Random(7)
        val presses = Array(40) { Press(keys[it % 2], it * step, it * step + 20 + random.nextInt((step * 2 - 32).toInt())) }
        assertTrue(presses.toList().zipWithNext().count { (x, y) -> x.to > y.to } >= 3)
        return presses
    }

    private fun clear() {
        compose.runOnUiThread {
            controller.onStartInput(isPassword = false, isNumericOrAscii = false)
            history.reset()
            field.setText("")
        }
        compose.waitForIdle()
    }

    /** 前の指が残っていても、文字は押した順に入る（issue 100）。 */
    @Test fun overlappingTapsKeepTheirOrder() {
        open()
        for (step in listOf(80L, 60L)) {
            play(*alternate("あ", "さ", step))
            assertEquals("あさ".repeat(20), text())
            clear()
        }
        // フリックは、次の指が触れた時の向きで決まる。
        play(press("あ", 0, 200, dx = -1), press("さ", 60, 120, dy = -1), press("か", 260, 300))
        assertEquals("いすか", text())
        clear()
        play(press("か", 0, 200), press("か", 60, 120), press("か", 150, 260))
        assertEquals("かかか", text())
        clear()
        play(press("か", 0, 200), press("さ", 60, 220), press("削除", 120, 160))
        assertEquals("か", text())
    }

    @Test fun overlappingTapsKeepTheirOrderInEnglish() {
        open { it.copy(defaultLayout = KeyboardLayoutMode.QWERTY_EN) }
        play(*alternate("q", "p", 70))
        assertEquals("qp".repeat(20), text())
    }

    /** キーの隙間や丸い角に触れても、近いキーが入る（issue 100）。 */
    @Test fun gapTapsGoToTheNearestKey() {
        open()
        val a = key("あ")
        val ka = key("か")
        val gap = 2 * density
        fun at(x: Float, y: Float, index: Int, dx: Int = 0) = Press(Offset(x, y), index * 150L, index * 150L + 60, dx)
        play(at(a.right + gap, a.center.y, 0), at(ka.left - gap, ka.center.y, 1), at(a.center.x, a.bottom + gap, 2),
            at(a.left + 1f, a.top + 1f, 3),
            // 隙間から払っても、フリックの向きは変わらない。
            at(a.right + gap, a.center.y, 4, dx = -1))
        assertEquals("あかああい", text())
    }

    @Test fun gapTapsGoToTheNearestEnglishKey() {
        open { it.copy(defaultLayout = KeyboardLayoutMode.QWERTY_EN) }
        val q = key("q")
        // 英字キーは読み上げの枠が見た目とずれるので、横は画面の左右の余白5dpと間隔4dpから隙間の中央を求める。
        val between = (compose.activity.resources.displayMetrics.widthPixels - 6 * density) / 10 + 3 * density
        fun at(x: Float, y: Float, index: Int) = Press(Offset(x, y), index * 150L, index * 150L + 60)
        play(at(between - density, q.center.y, 0), at(between + density, q.center.y, 1), at(q.center.x, q.bottom + 2 * density, 2))
        assertEquals("qwq", text())
    }

    /** 配列を切り替えて打ち、確定と取り消しを経ても、文字と未確定の状態が合う。 */
    @Test fun layoutsConversionAndUndo() {
        open { it.copy(defaultLayout = KeyboardLayoutMode.QWERTY_JP) }
        tap("あ/A")
        assertTrue(shown("English • Swipe").isNotEmpty())
        tap("あ/A")
        assertTrue(shown("スペース").isNotEmpty())
        tap("k"); tap("a"); tap("h", dy = -1); tap("、")
        assertEquals("かー、", text())
        tap("確定")
        assertFalse(composing())
        clear()
        tap("k"); tap("a"); tap("k"); tap("i")
        tap("変換"); tap("変換")
        val converted = text()
        assertNotEquals("かき", converted)
        tap("確定"); tap("元に戻す")
        assertEquals(converted, text())
        assertTrue(composing())
        tap("確定"); tap("削除")
        assertEquals(converted.dropLast(1), text())
    }

    /** 変換した文の中を左右のキーで移り、その文節だけを直せる。 */
    @Test fun arrowKeysSelectAPhraseToFix() {
        open()
        for ((name, dx) in listOf("か" to 0, "あ" to -1, "さ" to -1, "や" to 0, "゛゜" to 0, "な" to -1, "あ" to -1, "か" to -1,
            "ま" to 0, "さ" to -1, "た" to 0)) tap(name, dx)
        assertEquals("かいしゃにいきました", text())
        tap("変換")
        val before = text()
        tap("カーソル左")
        val last = checkNotNull(marked())
        assertTrue(before.endsWith(last) && last != before)
        tap("カーソル左")
        val previous = checkNotNull(marked())
        assertTrue(before.endsWith(previous + last))
        tap("変換")
        assertNotEquals(before, text())
        assertTrue(text().endsWith(last))
        val changed = text()
        // 戻しても、選んでいた文節が重複しない。
        tap("元に戻す")
        assertEquals("", text())
        tap("やり直す")
        assertEquals(changed, text())
        tap("カーソル右"); tap("カーソル右")
        assertNull(marked())
        assertEquals(changed, text())
    }

    /** 候補を長押しして消すと、次に起動した後も出ないよう保存される。 */
    @Config(application = KeyVoiceApp::class)
    @Test fun heldCandidateIsDeletedAndSaved() {
        open()
        tap("か"); tap("あ", dx = -1); tap("さ", dx = -1)
        val word = controller.uiState.value.candidates[1].text
        fun offered() = controller.uiState.value.candidates.any { it.text == word }
        play(press(word, 0, 800))
        assertEquals("長押しで選ばれた", "かいし", text())
        tap("やめる")
        assertTrue(offered())
        play(press(word, 0, 800))
        tap("消す")
        assertFalse(offered())
        assertEquals("かいし", text())
        compose.waitUntil(5_000) {
            runBlocking { checkNotNull(app).settingsRepository.loadHiddenWords() }.any { it.second == word }
        }
    }

    @Test fun clipboardPanelPastesEditsAndTurnsOff() {
        open { it.copy(clipMinutes = 60) }
        compose.runOnUiThread { clips.add("一つ目"); clips.add("二つ目") }
        compose.waitForIdle()
        tap("貼り付け")
        assertEquals("二つ目", text())
        tap("元に戻す")
        assertEquals("", text())
        compose.runOnUiThread { clips.add("二つ目") }
        compose.waitForIdle()
        // ×を押すと通常のボタンに戻る。
        tap("貼り付け候補を閉じる")
        tap("クリップボード履歴、2件")
        compose.onNode(isRoot()).saveScreen("clip-panel.png")
        tap("一つ目")
        assertEquals("一つ目", text())
        tap("クリップボード履歴、2件")
        tap("履歴を編集"); tap("二つ目"); tap("編集を終える"); tap("キーボードに戻る")
        assertEquals(listOf("一つ目"), clips.items.toList())
        tap("クリップボード履歴、1件")
        tap("クリップボード履歴")
        assertTrue(shown("クリップボード履歴はオフです").isNotEmpty())
        assertTrue(clips.items.isEmpty())
    }

    @Test fun toolbarFollowsTheSettingAndMenuHoldsTheRest() {
        open()
        fun lefts(vararg names: String) = names.map { key(it).left }.also { assertEquals(it.sorted(), it) }
        lefts("メニュー", "やり直す", "クリップボード履歴、0件", "絵文字", "設定", "音声入力")
        compose.runOnUiThread {
            controller.applySettings(settings.copy(toolbar = listOf(ToolbarItem.VOICE, ToolbarItem.REDO, ToolbarItem.MENU)))
        }
        compose.waitForIdle()
        lefts("音声入力", "やり直す", "メニュー")
        assertTrue(shown("絵文字").isEmpty())
        // 外した機能はメニューから使える。戻る操作では、開いている画面だけを閉じる。
        tap("メニュー"); tap("絵文字"); tap("😃")
        assertEquals("😃", text())
        tap("1文字削除")
        assertEquals("", text())
        compose.runOnUiThread { checkNotNull(back.close)() }
        compose.waitForIdle()
        assertTrue(shown("😃").isEmpty())
        assertNull(back.close)
        tap("か")
        assertEquals("か", text())
    }

    /** Enter で実行しない複数行の欄では、送信せず改行する。 */
    @Test fun enterSendsOnlyWhenTheFieldAsks() {
        open()
        info.imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_ENTER_ACTION
        tap("改行")
        assertEquals("\n", text())
        assertEquals(emptyList<Int>(), actions)
        info.imeOptions = EditorInfo.IME_ACTION_SEND
        tap("改行")
        assertEquals(listOf(EditorInfo.IME_ACTION_SEND), actions)
        assertEquals("\n", text())
    }

    @Test fun typedGuessReplacesTheMistypedReading() {
        guesses = listOf("おんせいへんかん" to "音声変換")
        open { it.copy(enableZenzLlm = true, enableFuzzyTyping = true) }
        compose.runOnUiThread { controller.updateCapabilities(zenzReady = true) }
        for (c in "おぬせいへんかぬ") compose.runOnUiThread { controller.onFlickChar(c) }
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitUntil(5_000) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper(100, java.util.concurrent.TimeUnit.MILLISECONDS)
            shown("音声変換").isNotEmpty()
        }
        tap("音声変換")
        assertEquals("音声変換", text())
        assertFalse(composing())
    }

    private companion object {
        val dictionary by lazy { TrieDictionary.loadBundled() }
    }
}
