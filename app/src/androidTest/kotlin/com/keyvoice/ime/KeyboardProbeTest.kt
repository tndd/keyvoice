package com.keyvoice.ime

import com.keyvoice.ime.data.ToolbarItem
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.InputMethodManager
import androidx.test.platform.app.InstrumentationRegistry
import com.keyvoice.ime.data.KeyboardLayoutMode
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** scripts/keyboard-probe.sh から合成文専用のエミュレーターで実行する。 */
class KeyboardProbeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val automation get() = instrumentation.uiAutomation
    private val app get() = instrumentation.targetContext.applicationContext as KeyVoiceApp
    private lateinit var activity: EditorProbeActivity
    private val field get() = activity.field
    private fun main(action: () -> Unit) = instrumentation.runOnMainSync(action)

    private fun find(name: String): Rect? = find { it == name }

    private fun find(match: (String) -> Boolean): Rect? {
        fun visit(node: AccessibilityNodeInfo?): Rect? {
            if (node == null) return null
            if (listOfNotNull(node.text, node.contentDescription).any { match(it.toString()) }) {
                return Rect().also { node.getBoundsInScreen(it) }
            }
            for (i in 0 until node.childCount) visit(node.getChild(i))?.let { return it }
            return null
        }
        for (window in automation.windows) visit(window.root)?.let { return it }
        return null
    }

    private fun waitFor(label: String, tries: Int = 60, ready: () -> Boolean) {
        repeat(tries) {
            if (ready()) return
            Thread.sleep(50)
        }
        error(label)
    }

    private fun key(name: String): Rect {
        var rect: Rect? = null
        waitFor("key=$name") { rect = find(name); rect != null }
        return checkNotNull(rect)
    }

    /** ガイドは触れられないウィンドウで読み上げの一覧に載らないため、同じプロセスの窓を調べる。 */
    private fun guideShown(): Boolean {
        var shown = false
        main {
            shown = android.view.inspector.WindowInspector.getGlobalWindowViews()
                .any { it.javaClass.simpleName == "PopupLayout" && it.isAttachedToWindow }
        }
        return shown
    }

    private fun touch(key: Rect, dx: Int = 0, dy: Int = 0, guide: Boolean = false, holdMs: Long = 0, moves: Boolean = true) {
        val down = SystemClock.uptimeMillis()
        val step = 32 * app.resources.displayMetrics.density
        fun send(type: Int, x: Int, y: Int) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), type,
                key.exactCenterX() + x * step, key.exactCenterY() + y * step, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            check(automation.injectInputEvent(event, true))
            event.recycle()
        }
        send(MotionEvent.ACTION_DOWN, 0, 0)
        try {
            if (holdMs > 0) Thread.sleep(holdMs)
            if (guide) {
                Thread.sleep(150)
                check(!guideShown())
            }
            if (!moves) Unit else if (dy < -1) {
                for (stepY in -1 downTo dy) send(MotionEvent.ACTION_MOVE, dx, stepY)
            } else if (dx != 0 || dy != 0) send(MotionEvent.ACTION_MOVE, dx, dy)
            if (guide) waitFor("guide") { guideShown() }
        } finally {
            send(MotionEvent.ACTION_UP, dx, dy)
        }
        if (guide) waitFor("dismiss") { !guideShown() }
    }

    private fun launch(seed: String, pos: Int = seed.length, ready: String = "カーソル左") {
        if (::activity.isInitialized) {
            main { activity.finish() }
            instrumentation.waitForIdleSync()
        }
        activity = instrumentation.startActivitySync(Intent(app, EditorProbeActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as EditorProbeActivity
        waitFor("focus") { field.hasWindowFocus() }
        main {
            field.requestFocus()
            field.setText(seed)
            field.setSelection(pos)
            val imm = app.getSystemService(InputMethodManager::class.java)
            imm.restartInput(field)
            field.windowInsetsController?.show(android.view.WindowInsets.Type.ime())
            imm.showSoftInput(field, 0)
        }
        // 計測の開始直後はキーボードが起動し直すため、表示に時間がかかり、表示要求が取り消されることもある。
        var polls = 0
        waitFor("key=$ready", tries = 300) {
            val shown = find(ready) != null
            if (!shown && ++polls % 40 == 0) main {
                app.getSystemService(InputMethodManager::class.java).showSoftInput(field, 0)
            }
            shown
        }
        Thread.sleep(400)
    }

    private fun expect(pos: Int, composing: Boolean = false) {
        var actual = -1
        var span = false
        try {
            waitFor("selection") {
                main {
                    actual = field.selectionStart
                    span = BaseInputConnection.getComposingSpanStart(field.text) >= 0
                }
                actual == pos && span == composing
            }
        } catch (failure: Throwable) {
            error("expected=$pos/$composing actual=$actual/$span")
        }
    }

    private fun probe(run: () -> Unit) {
        assumeTrue(InstrumentationRegistry.getArguments().getString("probe") == "true")
        val ime = android.content.ComponentName(app, com.keyvoice.ime.ime.KeyVoiceImeService::class.java).flattenToShortString()
        fun shell(command: String) {
            android.os.ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command)).use { it.readBytes() }
        }
        // 直前のコピーが残っていると、貼り付け候補がツールバーを覆う。
        main { app.getSystemService(android.content.ClipboardManager::class.java).clearPrimaryClip() }
        // 同じプロセスで先に流れた画面テストがキーボードを表示すると、画面の更新が止まったまま残るため、作り直す。
        shell("ime disable $ime")
        Thread.sleep(600)
        shell("ime enable $ime")
        shell("ime set $ime")
        Thread.sleep(600)
        val repo = app.settingsRepository
        val previous = runBlocking { repo.settingsFlow.first() }
        val service = automation.serviceInfo
        service.flags = service.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        automation.serviceInfo = service
        val captureFile = app.cacheDir.resolve("keyboard-probe.png")
        captureFile.delete()
        try {
            runBlocking {
                repo.update { it.copy(defaultLayout = KeyboardLayoutMode.FLICK_12KEY,
                    enableJapaneseSwipe = true, flickDistanceDp = 20, enableZenzLlm = false,
                    guideDelayMs = 500, repeatDelayMs = 800, enableLiveConversion = false,
                    // 端末に残っている並びでは、試験で押すボタンがないことがある。
                    toolbar = ToolbarItem.entries) }
            }
            run()
        } catch (failure: Throwable) {
            if (InstrumentationRegistry.getArguments().getString("capture") != "true") throw failure
            val shot = automation.takeScreenshot()
            if (shot != null) {
                captureFile.outputStream().use { shot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
            }
            throw failure
        } finally {
            if (::activity.isInitialized) main { activity.finish() }
            runBlocking { repo.update { previous } }
        }
    }

    @Test fun undoRedoAcrossKeyboardSessions() = probe {
        fun expectText(expected: String) {
            var actual = ""
            try {
                waitFor("text") { main { actual = field.text.toString() }; actual == expected }
            } catch (failure: Throwable) {
                error("expected=$expected actual=$actual")
            }
        }
        // 画面の切り替わり後に押すため、ボタンの位置は少し待ってから取り直す。
        fun tap(name: String) {
            Thread.sleep(1000)
            if (android.os.Build.VERSION.SDK_INT >= 34) automation.clearCache()
            touch(key(name))
        }
        val imm = app.getSystemService(InputMethodManager::class.java)
        launch("")
        Thread.sleep(700)
        val enter = key("改行")
        touch(key("あ")); expect(1, true)
        touch(key("か")); expect(2, true)
        Thread.sleep(300)
        touch(enter); expect(2)
        fun cycle() {
            tap("元に戻す"); expectText("")
            tap("やり直す"); expectText("あか")
        }
        cycle()
        main { imm.hideSoftInputFromWindow(field.windowToken, 0) }
        Thread.sleep(800)
        main { imm.showSoftInput(field, 0) }
        key("カーソル左")
        cycle()
        main { imm.restartInput(field) }
        Thread.sleep(800)
        cycle()
        // 未確定中は塊ごと取り消し、やり直しで戻る。
        Thread.sleep(1000)
        touch(key("か")); expect(3, true)
        tap("元に戻す"); expectText("あか")
        tap("やり直す"); expectText("あかか")
        expect(3, true)
    }

    /** 変換中の文節を、左右のキーと入力欄へのタップの両方で選んで直せる。 */
    @Test fun phraseSelectionByKeysAndTouch() = probe {
        fun text(): String { var value = ""; main { value = field.text.toString() }; return value }
        /** 色の付いた文節の範囲。 */
        fun marked(): IntRange? {
            var range: IntRange? = null
            main {
                val body = field.text
                range = body.getSpans(0, body.length, android.text.style.BackgroundColorSpan::class.java).firstOrNull()
                    ?.let { body.getSpanStart(it) until body.getSpanEnd(it) }
            }
            return range
        }
        fun press(name: String, dx: Int = 0) { touch(key(name), dx = dx); Thread.sleep(150) }
        launch("")
        Thread.sleep(700)
        // 文字がステータスバーに重なると触れられない。
        main { field.setPadding(0, 300, 0, 0) }
        press("か"); press("あ", -1); press("さ", -1); press("や"); press("゛゜"); press("な", -1)
        press("あ", -1); press("か", -1); press("ま"); press("さ", -1); press("た")
        press("変換")
        Thread.sleep(500)
        val before = text()
        check(before.endsWith("ました")) { before }

        press("カーソル左")
        waitFor("last phrase") { marked()?.last == before.length - 1 }
        val last = checkNotNull(marked())
        check(last.first > 0) { "文節に分かれていない: $before" }
        press("カーソル左")
        waitFor("previous phrase") { marked()?.last == last.first - 1 }
        Thread.sleep(300)
        press("変換")
        waitFor("replace") { text() != before && text().endsWith(before.substring(last.first)) }
        val changed = text()

        // 文節の2文字目の手前に触れる。
        val tail = changed.length - (before.length - last.first)
        var spot = Rect()
        main {
            val at = IntArray(2).also(field::getLocationOnScreen)
            val x = at[0] + field.totalPaddingLeft + field.layout.getPrimaryHorizontal(tail + 1).toInt()
            val y = at[1] + field.totalPaddingTop + (field.layout.getLineTop(0) + field.layout.getLineBottom(0)) / 2
            spot = Rect(x - 1, y - 1, x + 1, y + 1)
        }
        touch(spot)
        waitFor("touched phrase") { marked() == tail until changed.length }

        // 戻してから候補を選んでも、文節が重複しない。
        press("元に戻す"); waitFor("undo") { text().isEmpty() }
        press("やり直す"); waitFor("redo") { text() == changed }
        waitFor("restored phrase") { marked() == tail until changed.length }
        Thread.sleep(300)
        press("変換")
        waitFor("no duplicate") { text().startsWith(changed.take(tail)) && text().length < changed.length + 4 && text() != changed }
        press("カーソル右")
        waitFor("leave") { marked() == null }
    }

    @Test fun clipboardShortcutAndPanel() = probe {
        fun expectText(expected: String) {
            var actual = ""
            try {
                waitFor("text") { main { actual = field.text.toString() }; actual == expected }
            } catch (failure: Throwable) {
                error("expected=$expected actual=$actual")
            }
        }
        fun tap(name: String) {
            Thread.sleep(1000)
            if (android.os.Build.VERSION.SDK_INT >= 34) automation.clearCache()
            touch(key(name))
        }
        fun shot(name: String) = automation.takeScreenshot()?.let { bitmap ->
            app.cacheDir.resolve(name).outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it) }
        }
        val clipboard = app.getSystemService(android.content.ClipboardManager::class.java)
        fun copy(text: String) = main { clipboard.setPrimaryClip(android.content.ClipData.newPlainText("probe", text)) }
        runBlocking { app.settingsRepository.update { it.copy(clipMinutes = 60) } }
        launch("")
        val imm = app.getSystemService(InputMethodManager::class.java)
        // キーボードを閉じている間のコピーも、開くと貼り付け候補になる。
        main { imm.hideSoftInputFromWindow(field.windowToken, 0) }
        Thread.sleep(800)
        copy("閉じている間")
        Thread.sleep(500)
        main { imm.showSoftInput(field, 0) }
        Thread.sleep(1000)
        shot("clip-quick.png")
        tap("貼り付け")
        expectText("閉じている間")
        tap("元に戻す")
        expectText("")
        // ×を押すと通常のボタンに戻る。
        copy("二つ目")
        tap("貼り付け候補を閉じる")
        tap("クリップボード履歴、2件")
        Thread.sleep(1000)
        shot("clip-panel.png")
        tap("閉じている間")
        expectText("閉じている間")
        // 個別に削除できる。
        tap("クリップボード履歴、2件")
        tap("履歴を編集")
        tap("二つ目")
        tap("編集を終える")
        tap("キーボードに戻る")
        tap("クリップボード履歴、1件")
        tap("クリップボード履歴")
        Thread.sleep(1000)
        check(find("クリップボード履歴はオフです") != null) { "off" }
    }

    /** Enter で実行しない複数行の欄では、送信せず改行する。 */
    @Test fun enterInsertsNewlineWhenActionIsDisabled() = probe {
        var sent = 0
        launch("abc")
        val imm = app.getSystemService(InputMethodManager::class.java)
        main {
            field.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            field.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEND or
                android.view.inputmethod.EditorInfo.IME_FLAG_NO_ENTER_ACTION
            field.setOnEditorActionListener { _, _, _ -> sent++; true }
            field.setSelection(3)
            imm.restartInput(field)
        }
        Thread.sleep(2000)
        touch(key("改行"))
        waitFor("newline") {
            var text = ""
            main { text = field.text.toString() }
            text == "abc\n"
        }
        check(sent == 0) { "send=$sent" }
    }

    /** 読み上げ機能と同じ操作でキーを押す。[action] はフリックで入る文字。 */
    private fun press(name: String, action: String? = null) {
        // キーの文字は子のノードにあるため、それを含む押せるノードを探す。
        fun visit(node: AccessibilityNodeInfo?, parent: AccessibilityNodeInfo? = null): AccessibilityNodeInfo? {
            if (node == null) return null
            val target = if (node.isClickable) node else parent
            // 候補欄にも同じ文字が並ぶので、フリックの操作を持つキーだけを選ぶ。
            val offers = action == null || target?.actionList.orEmpty().any { it.label?.toString() == action }
            if (offers && (node.text?.toString() == name || node.contentDescription?.toString() == name)) return target
            for (i in 0 until node.childCount) visit(node.getChild(i), target)?.let { return it }
            return null
        }
        var node: AccessibilityNodeInfo? = null
        waitFor("press=$name") {
            if (android.os.Build.VERSION.SDK_INT >= 34) automation.clearCache()
            node = automation.windows
                .filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }
                .firstNotNullOfOrNull { visit(it.root) }
            node != null
        }
        val target = checkNotNull(node)
        val id = if (action == null) AccessibilityNodeInfo.ACTION_CLICK
            else target.actionList.first { it.label?.toString() == action }.id
        check(target.performAction(id)) { "press=$name/$action" }
        Thread.sleep(400)
    }

    @Test fun layoutsDeletionAndBackByAccessibilityActions() = probe {
        fun expectText(expected: String) {
            var actual = ""
            try {
                waitFor("text") { main { actual = field.text.toString() }; actual == expected }
            } catch (failure: Throwable) {
                error("expected=$expected actual=$actual")
            }
        }
        fun fresh(name: String): Rect? {
            if (android.os.Build.VERSION.SDK_INT >= 34) automation.clearCache()
            return find(name)
        }
        fun see(name: String) = waitFor("see=$name") { fresh(name) != null }
        launch("")
        // 変換の確定後は1文字ずつ消え、「元に戻す」では確定前に戻る。
        press("か"); press("か", "き"); press("か", "く")
        expectText("かきく")
        press("変換"); press("変換")
        var converted = ""
        main { converted = field.text.toString() }
        press("確定")
        press("元に戻す"); expectText(converted)
        check(BaseInputConnection.getComposingSpanStart(field.text) >= 0)
        press("確定")
        press("削除"); expectText(converted.dropLast(1))

        // 既定のローマ字配列から英字へ移り、また戻れる。
        runBlocking { app.settingsRepository.update { it.copy(defaultLayout = KeyboardLayoutMode.QWERTY_JP) } }
        launch("", 0, ready = "スペース")
        press("あ/A"); see("English • Swipe")
        press("あ/A"); see("スペース")
        press("k"); press("a"); press("h", "ー"); press("、")
        expectText("かー、")
        press("確定")

        // 戻る操作では、開いているメニューだけを閉じる。
        press("メニュー"); see("メニューを閉じる")
        instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        waitFor("menu closed") { fresh("メニューを閉じる") == null }
        see("スペース")

        // Enter は入力欄の操作を示す。
        main {
            field.setSingleLine()
            field.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            app.getSystemService(InputMethodManager::class.java).restartInput(field)
        }
        see("検索")
    }

    /** 絵文字の挿入と削除、横画面で入力欄とキーが両方見えること。 */
    @Test fun emojiAndLandscape() = probe {
        fun expectText(expected: String) {
            var actual = ""
            try {
                waitFor("text") { main { actual = field.text.toString() }; actual == expected }
            } catch (failure: Throwable) {
                error("expected=$expected actual=$actual")
            }
        }
        fun tap(name: String) {
            Thread.sleep(1000)
            if (android.os.Build.VERSION.SDK_INT >= 34) automation.clearCache()
            touch(key(name))
        }
        fun shot(name: String) = automation.takeScreenshot()?.let { bitmap ->
            app.cacheDir.resolve(name).outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it) }
        }
        app.getSharedPreferences("keyvoice_emoji", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        launch("")
        tap("絵文字")
        tap("😃")
        expectText("😃")
        shot("emoji.png")
        tap("1文字削除")
        expectText("")
        tap("キーボードに戻る")
        // 回転で Activity が作り直されるため、先に端末を回してから開き直す。
        check(automation.setRotation(android.app.UiAutomation.ROTATION_FREEZE_90))
        Thread.sleep(3000)
        launch("")
        Thread.sleep(2000)
        if (android.os.Build.VERSION.SDK_INT >= 34) automation.clearCache()
        val screen = android.util.DisplayMetrics().also {
            @Suppress("DEPRECATION") activity.windowManager.defaultDisplay.getRealMetrics(it)
        }
        val top = key("絵文字")
        val letter = key("か")
        check(screen.widthPixels > screen.heightPixels) { "not landscape" }
        check(top.top > screen.heightPixels * 2 / 5) { "keyboard too tall: ${top.top}/${screen.heightPixels}" }
        check(letter.centerX() > screen.widthPixels / 2) { "keys not on right: $letter" }
        touch(letter); expect(1, true)
        Thread.sleep(1500)
        shot("land.png")
        automation.setRotation(android.app.UiAutomation.ROTATION_FREEZE_0)
        automation.setRotation(android.app.UiAutomation.ROTATION_UNFREEZE)
    }

    @Test fun toolbarMenuAndOrder() = probe {
        fun tap(name: String) {
            Thread.sleep(1000)
            if (android.os.Build.VERSION.SDK_INT >= 34) automation.clearCache()
            touch(key(name))
        }
        fun shot(name: String) = automation.takeScreenshot()?.let { bitmap ->
            app.cacheDir.resolve(name).outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it) }
        }
        // 前のテストでコピーした内容がツールバーに出ないようにする。
        runBlocking { app.settingsRepository.update { it.copy(clipMinutes = -1, toolbar = ToolbarItem.entries) } }
        launch("")
        Thread.sleep(1500)
        if (android.os.Build.VERSION.SDK_INT >= 34) automation.clearCache()
        val order = listOf("メニュー", "元に戻す", "やり直す", "クリップボード履歴、0件", "絵文字", "設定", "音声入力")
            .map { key(it).left }
        check(order == order.sorted()) { "order: $order" }
        shot("toolbar.png")
        tap("メニュー")
        Thread.sleep(800)
        shot("menu.png")
        tap("メニューを閉じる")
        runBlocking {
            app.settingsRepository.update { it.copy(toolbar = listOf(ToolbarItem.VOICE, ToolbarItem.REDO, ToolbarItem.MENU)) }
        }
        Thread.sleep(1500)
        if (android.os.Build.VERSION.SDK_INT >= 34) automation.clearCache()
        check(key("音声入力").left < key("やり直す").left)
        check(key("元に戻す").left < key("メニュー").left)
        check(find("絵文字") == null)
        // 外した機能はメニューから使える。
        tap("メニュー")
        tap("絵文字")
        waitFor("emoji panel") {
            if (android.os.Build.VERSION.SDK_INT >= 34) automation.clearCache()
            find("😃") != null
        }
        runBlocking { app.settingsRepository.update { it.copy(clipMinutes = 60, toolbar = ToolbarItem.entries) } }
    }

    /** 変換候補の作成を待つ。端末が重いと、整形モデルと重なる間は数秒以上かかる。 */
    private fun awaitVariants() {
        val start = SystemClock.uptimeMillis()
        while (find("文ごと（タップで差し替え・確率の高い順）") == null && find("文ごと（別の候補はありません）") == null) {
            check(SystemClock.uptimeMillis() < start + 60_000) { "変換候補が出ない" }
            Thread.sleep(200)
            if (android.os.Build.VERSION.SDK_INT >= 34) automation.clearCache()
        }
        android.util.Log.i("VoiceTest", "変換候補まで ${SystemClock.uptimeMillis() - start}ms")
    }

    /** 候補一覧の先頭の行。語だけを直す行は除く。 */
    private fun firstVariant(): Rect = panelRow("文ごと（タップで差し替え・確率の高い順）") { !it.startsWith("この語だけ直す") }

    /** 一覧の見出しより下で、条件に合う最初の行。 */
    private fun panelRow(title: String, match: (String) -> Boolean): Rect {
        var rect: Rect? = null
        waitFor("row $title") {
            if (android.os.Build.VERSION.SDK_INT >= 34) automation.clearCache()
            val header = find(title)
            val rows = mutableListOf<Rect>()
            fun visit(node: AccessibilityNodeInfo?) {
                if (node == null) return
                val bounds = Rect().also { node.getBoundsInScreen(it) }
                if (header != null && node.isClickable && !node.text.isNullOrEmpty() && bounds.top >= header.bottom &&
                    match(node.text.toString())
                ) rows += bounds
                for (i in 0 until node.childCount) visit(node.getChild(i))
            }
            automation.windows.filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }
                .forEach { visit(it.root) }
            rect = rows.minByOrNull { it.top }
            rect != null
        }
        return checkNotNull(rect)
    }

    /** ブラウザと同じ仕組みの入力欄で、音声入力の候補の差し替えと取り消しを通しで確かめる。 */
    @Test fun dictationVariantInWebField() = probe {
        assumeTrue(InstrumentationRegistry.getArguments().getString("dictation") == "true")
        check(app.modelManager.isInstalled(com.keyvoice.ai.model.ModelId.TINYASR))
        automation.grantRuntimePermission(app.packageName, android.Manifest.permission.RECORD_AUDIO)
        val pcm = java.nio.ByteBuffer.wrap(app.filesDir.resolve("speech.pcm").readBytes())
            .order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val samples = FloatArray(pcm.remaining()) { pcm.get(it) / 32768f }
        com.keyvoice.ai.asr.MicrophoneTestSource.source = { stop, send ->
            var at = 0
            while (!stop.get()) {
                val chunk = FloatArray(512)
                if (at < samples.size) samples.copyInto(chunk, 0, at, minOf(at + 512, samples.size))
                at += 512
                send(chunk)
                kotlinx.coroutines.delay(32)
            }
        }
        fun tap(name: String) {
            Thread.sleep(800)
            if (android.os.Build.VERSION.SDK_INT >= 34) automation.clearCache()
            touch(key(name))
        }
        try {
            runBlocking { app.settingsRepository.update { it.copy(clipMinutes = -1) } }
            val target = instrumentation.context.packageName + "/com.keyvoice.ime.WebFieldActivity"
            android.os.ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand("am start -W -n $target"))
                .use { it.readBytes() }
            fun area(): AccessibilityNodeInfo? {
                fun visit(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
                    if (node == null || node.isEditable) return node
                    for (i in 0 until node.childCount) visit(node.getChild(i))?.let { return it }
                    return null
                }
                if (android.os.Build.VERSION.SDK_INT >= 34) automation.clearCache()
                return automation.windows.filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
                    .firstNotNullOfOrNull { visit(it.root) }
            }
            fun text() = area()?.text?.toString().orEmpty()
            val opened = SystemClock.uptimeMillis() + 20_000
            while (area() == null) { check(SystemClock.uptimeMillis() < opened) { "入力欄が出ない" }; Thread.sleep(200) }
            touch(Rect().also { area()!!.getBoundsInScreen(it) })
            tap("音声入力")
            val limit = SystemClock.uptimeMillis() + 60_000
            while ("資料" !in text()) { check(SystemClock.uptimeMillis() < limit) { text() }; Thread.sleep(200) }
            tap("音声入力を終了")
            Thread.sleep(1500)
            val dictated = text()
            tap("候補を展開")
            awaitVariants()
            touch(firstVariant())
            waitFor("variant applied") { text() != dictated }
            val replaced = text()
            android.util.Log.i("VoiceTest", "ウェブ欄 $dictated -> $replaced")
            // 差し替えは直前の区切りだけに及び、前の文は残る。
            check(replaced.take(6) == dictated.take(6)) { replaced }
            tap("元に戻す")
            waitFor("undo") { text() == dictated }
        } finally {
            com.keyvoice.ai.asr.MicrophoneTestSource.source = null
        }
    }

    /**
     * 事前に files/speech.pcm（16kHz モノラル16bit）を置き、-e dictation true で実行する。モデルを取得する。
     * 録音は無音で区切った2文にし、1文目に「会議」、2文目（最後の区切り）に「天気」「資料」を入れる。
     * 「元に戻す」で2文目だけが消えることを見るため、「資料」が1文目にあると失敗する。作り方（macOS）:
     * say -v Kyoko -o speech.aiff "今日の会議の内容を確認します。[[slnc 1800]]明日の天気の資料を確認します。"
     * afconvert -f WAVE -d LEI16@16000 -c 1 speech.aiff speech.wav
     * python3 -c "import wave; open('speech.pcm','wb').write(bytes(16000)+wave.open('speech.wav').readframes(10**7)+bytes(48000))"
     */
    @Test fun continuousDictation() = probe {
        org.junit.Assume.assumeTrue(
            androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("dictation") == "true")
        if (!app.modelManager.isInstalled(com.keyvoice.ai.model.ModelId.TINYASR)) {
            runBlocking { app.modelManager.downloadModel(com.keyvoice.ai.model.ModelId.TINYASR).getOrThrow() }
        }
        automation.grantRuntimePermission(app.packageName, android.Manifest.permission.RECORD_AUDIO)
        val bytes = app.filesDir.resolve("speech.pcm").readBytes()
        val pcm = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val samples = FloatArray(pcm.remaining()) { pcm.get(it) / 32768f }
        val release = java.util.concurrent.atomic.AtomicBoolean(false)
        // 端末が重いと実時間より遅く流れるので、秒数ではなく流し終わりを待つ。
        val played = java.util.concurrent.atomic.AtomicBoolean(false)
        fun awaitPlayback() {
            val limit = SystemClock.uptimeMillis() + 90_000
            while (!played.get()) {
                check(SystemClock.uptimeMillis() < limit) { "音声を流し終えられない" }
                Thread.sleep(100)
            }
            Thread.sleep(3000)
        }
        com.keyvoice.ai.asr.MicrophoneTestSource.source = { stop, send ->
            // 打鍵中の保持を確かめるため、合図があるまで無音を流す。
            while (!stop.get() && !release.get()) { send(FloatArray(512)); kotlinx.coroutines.delay(32) }
            var at = 0
            while (!stop.get()) {
                val chunk = FloatArray(512)
                if (at < samples.size) samples.copyInto(chunk, 0, at, minOf(at + 512, samples.size))
                at += 512
                send(chunk)
                if (at >= samples.size) played.set(true)
                kotlinx.coroutines.delay(32)
            }
        }
        fun text(): String { var value = ""; main { value = field.text.toString() }; return value }
        fun tap(name: String) {
            Thread.sleep(1000)
            if (android.os.Build.VERSION.SDK_INT >= 34) automation.clearCache()
            touch(key(name))
        }
        fun shot(name: String) = automation.takeScreenshot()?.let { bitmap ->
            app.cacheDir.resolve(name).outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it) }
        }
        try {
            runBlocking { app.settingsRepository.update { it.copy(clipMinutes = -1, enableZenzLlm = false, autoRewrite = false) } }
            launch("")
            tap("音声入力")
            Thread.sleep(3000)
            shot("dictating.png")
            val kana = key("か")
            touch(kana)
            expect(1, true)
            release.set(true)
            awaitPlayback()
            check(text() == "か") { "入力中に割り込んだ: ${text()}" }
            tap("確定")
            waitFor("dictated") { text().length > 1 && "資料" in text() }
            val dictated = text()
            android.util.Log.i("VoiceTest", "連続入力 $dictated")
            check(dictated.startsWith("か") && "会議" in dictated && "天気" in dictated) { dictated }
            // 直前の区切りを「変換」で作り直せる。一覧を閉じても本文は変わらない。
            tap("候補を展開")
            awaitVariants()
            shot("variants.png")
            tap("候補を閉じる")
            check(text() == dictated) { "候補を閉じたら本文が変わった: ${text()}" }
            // 候補を選ぶと本文が変わる。開き直して入力した文を選ぶと戻る。
            tap("候補を展開")
            touch(firstVariant())
            waitFor("variant applied") { text() != dictated }
            android.util.Log.i("VoiceTest", "差し替え ${text()}")
            tap("候補を展開")
            touch(panelRow("文ごと（タップで差し替え・確率の高い順）") { dictated.endsWith(it.removePrefix("原文　")) })
            waitFor("original restored") { text() == dictated }
            tap("音声入力を終了")
            // 初期設定では終了後に「整形」を押すまで生成しない。
            Thread.sleep(3000)
            check(find("整形中…") == null)
            tap("整形")
            Thread.sleep(500)
            val rewritten = SystemClock.uptimeMillis() + 180_000
            while (true) {
                if (android.os.Build.VERSION.SDK_INT >= 34) automation.clearCache()
                if (find("整形中…") == null) break
                check(SystemClock.uptimeMillis() < rewritten) { "整形案ができない" }
                Thread.sleep(500)
            }
            check(find("音声入力") != null && find("音声入力を終了") == null)
            shot("finished.png")
            var changes = 2
            val header = "全文を整えた案（タップで差し替え）"
            if (find(header) != null) {
                Thread.sleep(1000)
                shot("rewrite.png")
                touch(panelRow(header) { !it.startsWith("原文　") })
                waitFor("rewrite applied") { text() != dictated }
                android.util.Log.i("VoiceTest", "全文の整形 ${text()}")
                check(text().startsWith("か")) { "音声入力より前の文が変わった: ${text()}" }
                tap("整形案")
                touch(panelRow(header) { it.startsWith("原文　") })
                waitFor("rewrite restored") { text() == dictated }
                changes += 2
            } else android.util.Log.i("VoiceTest", "全文の整形案なし")
            // 差し替えと原文への復帰も1回ずつ戻る。
            repeat(changes + 1) { tap("元に戻す") }
            waitFor("undo") { text().length < dictated.length && "資料" !in text() && "会議" in text() }
        } finally {
            com.keyvoice.ai.asr.MicrophoneTestSource.source = null
            runBlocking { app.settingsRepository.update { it.copy(clipMinutes = 60, enableZenzLlm = true) } }
        }
    }

    /** 12キーで打ち間違えたまま手を止めると候補欄に推測が出て、選ぶと直した文が入る。 */
    @Test fun typedGuess() = probe {
        runBlocking { app.settingsRepository.update { it.copy(enableZenzLlm = true, enableFuzzyTyping = true) } }
        launch("")
        // おぬせいへんかぬ（「ん」を「ぬ」と打ち間違えた形）
        for ((name, x, y) in listOf(
            Triple("あ", 0, 1), Triple("な", 0, -1), Triple("さ", 1, 0), Triple("あ", -1, 0),
            Triple("は", 1, 0), Triple("わ", 0, -1), Triple("か", 0, 0), Triple("な", 0, -1),
        )) touch(key(name), x, y)
        waitFor("composing") { var value = ""; main { value = field.text.toString() }; value == "おぬせいへんかぬ" }
        val started = SystemClock.uptimeMillis()
        var guess: Rect? = null
        waitFor("guess") {
            // 候補欄が後から出たとき、古い画面情報が残っていることがある。
            if (android.os.Build.VERSION.SDK_INT >= 34) automation.clearCache()
            guess = find { "もしかして" in it && "音声変換" in it } ?: find("音声変換")
            guess != null
        }
        android.util.Log.i("KVPROBE", "推測が出るまで ${SystemClock.uptimeMillis() - started}ms")
        automation.takeScreenshot()?.let { shot ->
            app.cacheDir.resolve("typed-guess.png").outputStream().use { shot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
        touch(checkNotNull(guess))
        waitFor("commit") { var value = ""; main { value = field.text.toString() }; value == "音声変換" }
        app.updateWord("おんせいへんかん", "音声変換", remove = true)
    }

    @Test fun gestures() = probe {
        val seed = "あいうえお".repeat(15)
        launch(seed, 0)
        var pitch = 0
        main { pitch = field.layout.getLineStart(1) }
        val start = pitch + 3
        for (name in listOf("カーソル左", "カーソル右")) {
            val arrow = key(name)
            for ((x, y) in listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1)) {
                main { field.setSelection(start) }
                touch(arrow, x, y, guide = true)
                expect(start + x + pitch * y)
            }
        }
        main { field.setSelection(start) }
        touch(key("カーソル右"), dx = -1)
        expect(start - 1)
        Thread.sleep(550)
        check(!guideShown())
        expect(start - 1)
        main { field.setSelection(start) }
        touch(key("カーソル右"), holdMs = 450)
        expect(start + 1)
        runBlocking { app.settingsRepository.update { it.copy(repeatDelayMs = 300) } }
        Thread.sleep(200)
        // 反復開始後（repeatDelayMs < guideDelayMs）はガイドを表示せずに連続移動する。
        val repeatArrow = key("カーソル右")
        val repeatDown = SystemClock.uptimeMillis()
        val downEvent = MotionEvent.obtain(repeatDown, repeatDown, MotionEvent.ACTION_DOWN,
            repeatArrow.exactCenterX(), repeatArrow.exactCenterY(), 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
        check(automation.injectInputEvent(downEvent, true))
        downEvent.recycle()
        try {
            Thread.sleep(550)
            check(!guideShown())
        } finally {
            val upEvent = MotionEvent.obtain(repeatDown, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP,
                repeatArrow.exactCenterX(), repeatArrow.exactCenterY(), 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
            check(automation.injectInputEvent(upEvent, true))
            upEvent.recycle()
        }
        waitFor("repeat") {
            var pos = -1
            main { pos = field.selectionStart }
            pos >= start + 3
        }
        // guideDelayMs = 0 へ変更すると即座にガイドが表示され、離指後に消える。
        runBlocking { app.settingsRepository.update { it.copy(guideDelayMs = 0, repeatDelayMs = 800) } }
        Thread.sleep(200)
        val immediateArrow = key("カーソル左")
        val immDown = SystemClock.uptimeMillis()
        val immDownEv = MotionEvent.obtain(immDown, immDown, MotionEvent.ACTION_DOWN,
            immediateArrow.exactCenterX(), immediateArrow.exactCenterY(), 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
        check(automation.injectInputEvent(immDownEv, true))
        immDownEv.recycle()
        try {
            waitFor("immediate-guide") { guideShown() }
        } finally {
            val immUpEv = MotionEvent.obtain(immDown, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP,
                immediateArrow.exactCenterX(), immediateArrow.exactCenterY(), 0).apply { source = InputDevice.SOURCE_TOUCHSCREEN }
            check(automation.injectInputEvent(immUpEv, true))
            immUpEv.recycle()
        }
        waitFor("immediate-dismiss") { !guideShown() }
        runBlocking { app.settingsRepository.update { it.copy(guideDelayMs = 500) } }
        Thread.sleep(200)
        main { field.setSelection(start) }
        touch(key("削除"))
        expect(start - 1)
        touch(key("元に戻す"))
        expect(start)
        main { check(field.text.toString() == seed) }
        launch("")
        // わ→や行→な行をまたぐ高速フリックでも「ん」の未確定入力を維持。
        touch(key("わ"), dy = -4)
        expect(1, true)
        main { check(field.text.toString() == "ん") }
        touch(key("削除"))
        expect(0)
        // 移動の通知が届かないほど速いフリックも、離した位置で判定する。
        touch(key("か"), dy = 1, moves = false)
        expect(1, true)
        main { check(field.text.toString() == "こ") }
        touch(key("削除"))
        expect(0)
        val kana = key("あ")
        val total = pitch + 3
        repeat(total) { touch(kana) }
        expect(total, true)
        Thread.sleep(300)
        var composingPitch = 0
        main { composingPitch = field.layout.getLineStart(1) }
        check(composingPitch in 1 until total)
        touch(key("カーソル左"), dy = -1)
        expect(total - composingPitch, true)
        Thread.sleep(200)
        touch(key("カーソル右"), dy = 1)
        expect(total, true)
    }

    @Test fun latency() = probe {
        check(app.llmEngine.isZenzAvailable()) { "試用版のモデル管理で zenz v3.1 xsmall を導入し、--install latency を再実行してください" }
        // 初回JIT・描画・入力経路のウォームアップを先頭条件の計測から分離する。
        runBlocking { app.settingsRepository.update { it.copy(enableZenzLlm = false) } }
        launch("かな")
        val warmKey = key("か")
        repeat(5) { touch(warmKey) }
        expect(7, true)
        Thread.sleep(300)
        for (size in listOf(20, 5000)) for (ai in listOf(false, true)) {
            runBlocking { app.settingsRepository.update { it.copy(enableZenzLlm = ai) } }
            launch("かな".repeat(size / 2))
            val kanaKey = key("か")
            repeat(5) { touch(kanaKey) }
            expect(size + 5, true)
            Thread.sleep(500)
            val samples = mutableListOf<Long>()
            val hz = field.display.refreshRate
            val budget = 1_000_000_000.0 / hz
            var frames = 0
            var late = 0
            var missed = 0
            var lost = 0
            val listener = android.view.Window.OnFrameMetricsAvailableListener { _, metrics, dropped ->
                val duration = metrics.getMetric(android.view.FrameMetrics.TOTAL_DURATION)
                val deadline = if (android.os.Build.VERSION.SDK_INT >= 31) {
                    metrics.getMetric(android.view.FrameMetrics.DEADLINE)
                } else budget.toLong()
                if (duration > deadline) late++
                frames++
                missed += (kotlin.math.ceil(duration / budget).toInt() - 1).coerceAtLeast(0)
                lost += dropped
            }
            main {
                activity.window.addOnFrameMetricsAvailableListener(listener, android.os.Handler(app.mainLooper))
            }
            repeat(40) { index ->
                val done = java.util.concurrent.CountDownLatch(1)
                var stamp = 0L
                val watcher = object : android.text.TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                    override fun afterTextChanged(s: android.text.Editable) {
                        if (s.length != size + index + 6) return
                        field.removeTextChangedListener(this)
                        field.viewTreeObserver.registerFrameCommitCallback {
                            stamp = System.nanoTime()
                            done.countDown()
                        }
                    }
                }
                main { field.addTextChangedListener(watcher) }
                try {
                    val start = System.nanoTime()
                    touch(kanaKey)
                    check(done.await(3, java.util.concurrent.TimeUnit.SECONDS)) { "frame=$index" }
                    samples.add((stamp - start) / 1000)
                } finally {
                    main { field.removeTextChangedListener(watcher) }
                }
                Thread.sleep(180)
            }
            main { activity.window.removeOnFrameMetricsAvailableListener(listener) }
            check(app.llmEngine.isZenzAvailable())
            samples.sort()
            val result = "chars=$size ai=$ai hz=$hz n=40 medianUs=${(samples[19] + samples[20]) / 2} " +
                "p95Us=${samples[37]} frames=$frames late=$late missedEstimate=$missed lostReports=$lost"
            instrumentation.sendStatus(0, android.os.Bundle().apply { putString("stream", result + "\n") })
        }
    }

    /** 未確定文が長くなっても、AI変換を動かしたまま打った文字がすぐ出る（issue 100）。 */
    @Test fun longInput() = probe {
        check(app.llmEngine.isZenzAvailable()) { "試用版で zenz を使える状態にしてください" }
        runBlocking { app.settingsRepository.update { it.copy(enableZenzLlm = true) } }
        launch("")
        val count = 200
        val keys = listOf(key("あ"), key("さ"))
        val sent = LongArray(count + 1)
        val seen = LongArray(count + 1)
        main {
            field.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: android.text.Editable) {
                    if (s.length in seen.indices && seen[s.length] == 0L) seen[s.length] = System.nanoTime()
                }
            })
        }
        val start = SystemClock.uptimeMillis() + 50
        for (i in 0 until count) {
            // 20文字ごとに手を止め、AI変換が始まるようにする。
            val wait = start + i * 70L + (i / 20) * 260L - SystemClock.uptimeMillis()
            if (wait > 0) Thread.sleep(wait)
            val down = SystemClock.uptimeMillis()
            fun send(type: Int) {
                val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), type,
                    keys[i % 2].exactCenterX(), keys[i % 2].exactCenterY(), 0)
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                check(automation.injectInputEvent(event, false))
                event.recycle()
            }
            send(MotionEvent.ACTION_DOWN)
            Thread.sleep(25)
            sent[i + 1] = System.nanoTime()
            send(MotionEvent.ACTION_UP)
        }
        expect(count, true)
        main { assertEquals("あさ".repeat(count / 2), field.text.toString()) }
        val late = (count - 39..count).map { (seen[it] - sent[it]) / 1_000_000 }.sorted()
        instrumentation.sendStatus(0, android.os.Bundle().apply {
            putString("stream", "longInput medianMs=${late[late.size / 2]} maxMs=${late.last()}\n")
        })
        assertTrue("遅れの中央値=${late[late.size / 2]}ms", late[late.size / 2] < 70)
    }

    /** [key] を [from] ミリ秒に押し、(dx, dy) へ払って [to] ミリ秒に離す。 */
    private class Press(val key: Rect, val from: Long, val to: Long, val dx: Int = 0, val dy: Int = 0)

    /** 複数の指の操作を、重なりも含めて時刻どおりに送る。 */
    private fun play(presses: List<Press>) {
        val step = 32 * app.resources.displayMetrics.density
        val order = presses.indices.flatMap { i ->
            listOfNotNull(Triple(presses[i].from, 2, i), Triple(presses[i].from + 8, 1, i).takeIf { presses[i].dx != 0 || presses[i].dy != 0 },
                Triple(presses[i].to, 0, i))
        }.sortedWith(compareBy({ it.first }, { it.second }))
        val held = java.util.TreeMap<Int, Int>()
        val moved = mutableSetOf<Int>()
        val start = SystemClock.uptimeMillis() + 50
        var down = 0L
        for ((at, kind, i) in order) {
            (start + at - SystemClock.uptimeMillis()).takeIf { it > 0 }?.let(Thread::sleep)
            val now = SystemClock.uptimeMillis()
            if (kind == 2) {
                if (held.isEmpty()) down = now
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
                val shift = if (held.getValue(ids[n]) in moved) step else 0f
                MotionEvent.PointerCoords().apply {
                    x = press.key.exactCenterX() + press.dx * shift
                    y = press.key.exactCenterY() + press.dy * shift
                    pressure = 1f
                    size = 1f
                }
            }
            val event = MotionEvent.obtain(down, now, action, ids.size, properties, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            check(automation.injectInputEvent(event, false))
            event.recycle()
            if (kind == 0) held.remove(ids[index])
        }
    }

    private fun expectTyped(name: String, expected: String) {
        var actual = ""
        try {
            waitFor(name, tries = 100) { main { actual = field.text.toString() }; actual == expected }
        } catch (failure: Throwable) {
            error("$name expected=$expected actual=$actual")
        }
    }

    /** 前の指が残っていても、文字は押した順に入る（issue 100）。 */
    @Test fun overlappingTaps() = probe {
        /** 押している長さを不揃いにして、後の指が先に離れる組を混ぜる。 */
        fun alternate(a: String, b: String, step: Long): List<Press> {
            val keys = listOf(key(a), key(b))
            val random = java.util.Random(7)
            val presses = List(40) { Press(keys[it % 2], it * step, it * step + 20 + random.nextInt((step * 2 - 32).toInt())) }
            check(presses.zipWithNext().count { (x, y) -> x.to > y.to } >= 3)
            return presses
        }
        for (step in listOf(80L, 60L)) {
            launch("")
            play(alternate("あ", "さ", step))
            expectTyped("かな$step", "あさ".repeat(20))
        }
        // 前の指が残る間に次を押す。フリックは、その時の向きで決まる。
        launch("")
        play(listOf(Press(key("あ"), 0, 200, dx = -1), Press(key("さ"), 60, 120, dy = -1), Press(key("か"), 260, 300)))
        expectTyped("フリック", "いすか")
        launch("")
        play(listOf(Press(key("か"), 0, 200), Press(key("か"), 60, 120), Press(key("か"), 150, 260)))
        expectTyped("同じキー", "かかか")
        launch("")
        play(listOf(Press(key("か"), 0, 200), Press(key("さ"), 60, 220), Press(key("削除"), 120, 160)))
        expectTyped("削除", "か")
        runBlocking { app.settingsRepository.update { it.copy(defaultLayout = KeyboardLayoutMode.QWERTY_EN) } }
        launch("", ready = "q")
        play(alternate("q", "p", 70))
        expectTyped("英字", "qp".repeat(20))
    }

    /** キーの隙間や丸い角に触れても、近いキーが入る（issue 100）。 */
    @Test fun gapTaps() = probe {
        val dp = app.resources.displayMetrics.density
        fun at(x: Float, y: Float, index: Int, dx: Int = 0) =
            Press(Rect(x.toInt(), y.toInt(), x.toInt(), y.toInt()), index * 150L, index * 150L + 60, dx = dx)
        launch("")
        val a = key("あ")
        val ka = key("か")
        play(listOf(
            at(a.right + 2 * dp, a.exactCenterY(), 0),
            at(ka.left - 2 * dp, ka.exactCenterY(), 1),
            at(a.exactCenterX(), a.bottom + 2 * dp, 2),
            at(a.left + 1f, a.top + 1f, 3),
            // 隙間から払っても、フリックの向きは変わらない。
            at(a.right + 2 * dp, a.exactCenterY(), 4, dx = -1),
        ))
        expectTyped("かなの隙間", "あかああい")
        runBlocking { app.settingsRepository.update { it.copy(defaultLayout = KeyboardLayoutMode.QWERTY_EN) } }
        launch("", ready = "q")
        val q = key("q")
        val w = key("w")
        // 英字キーは読み上げの枠が見た目とずれるので、横は画面の左右の余白5dpと間隔4dpから隙間の中央を求める。
        val between = (app.resources.displayMetrics.widthPixels - 6 * dp) / 10 + 3 * dp
        play(listOf(
            at(between - 1 * dp, q.exactCenterY(), 0),
            at(between + 1 * dp, w.exactCenterY(), 1),
            at(q.exactCenterX(), q.bottom + 2 * dp, 2),
        ))
        expectTyped("英字の隙間", "qwq")
    }

    /** ガイドに隠れたキーも押せる（issue 99）。後の指は、ガイドが出る位置のキーを押す。 */
    @Test fun tapsThroughGuide() = probe {
        launch("")
        play(listOf(Press(key("た"), 0, 900), Press(key("あ"), 600, 700)))
        expectTyped("かなのガイド", "たあ")
        runBlocking { app.settingsRepository.update { it.copy(defaultLayout = KeyboardLayoutMode.QWERTY_EN) } }
        launch("", ready = "q")
        play(listOf(Press(key("a"), 0, 900), Press(key("q"), 600, 700), Press(key("d"), 1000, 1900), Press(key("e"), 1600, 1700)))
        expectTyped("英字のガイド", "aqde")
    }
}
