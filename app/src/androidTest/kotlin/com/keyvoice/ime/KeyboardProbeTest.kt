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
        // 直前のコピーが残っていると、貼り付け候補がツールバーを覆う。
        main { app.getSystemService(android.content.ClipboardManager::class.java).clearPrimaryClip() }
        automation.restartKeyboard(app.packageName)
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

    private fun expectText(expected: String) {
        var actual = ""
        try {
            waitFor("text", tries = 100) { main { actual = field.text.toString() }; actual == expected }
        } catch (failure: Throwable) {
            error("expected=$expected actual=$actual")
        }
    }

    /** キーボードがせり上がる途中の位置を押すと別のキーに当たるので、ボタンが止まってから押す。 */
    private fun tap(name: String) {
        var rect: Rect? = null
        waitFor("tap=$name", tries = 30) {
            Thread.sleep(250)
            if (android.os.Build.VERSION.SDK_INT >= 34) automation.clearCache()
            val before = rect
            rect = find(name)
            rect != null && rect == before
        }
        touch(checkNotNull(rect))
    }

    /** キーボードを閉じて開き直しても、履歴と、閉じている間のコピーを使える。 */
    @Test fun undoAndCopyAcrossKeyboardSessions() = probe {
        runBlocking { app.settingsRepository.update { it.copy(clipMinutes = 60) } }
        val imm = app.getSystemService(InputMethodManager::class.java)
        launch("")
        Thread.sleep(700)
        val enter = key("改行")
        touch(key("あ")); expect(1, true)
        touch(key("か")); expect(2, true)
        Thread.sleep(300)
        touch(enter); expect(2)
        main { imm.hideSoftInputFromWindow(field.windowToken, 0) }
        Thread.sleep(800)
        main {
            app.getSystemService(android.content.ClipboardManager::class.java)
                .setPrimaryClip(android.content.ClipData.newPlainText("probe", "閉じている間"))
        }
        Thread.sleep(300)
        main { imm.showSoftInput(field, 0) }
        tap("貼り付け"); expectText("あか閉じている間")
        tap("元に戻す"); expectText("あか")
        tap("元に戻す"); expectText("")
        main { imm.restartInput(field) }
        Thread.sleep(800)
        tap("やり直す"); expectText("あか")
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

    @Test fun accessibilityActionsAndBack() = probe {
        fun fresh(name: String): Rect? {
            if (android.os.Build.VERSION.SDK_INT >= 34) automation.clearCache()
            return find(name)
        }
        fun see(name: String) = waitFor("see=$name") { fresh(name) != null }
        launch("")
        press("か"); press("か", "き"); press("か", "く")
        expectText("かきく")
        press("確定")

        // 戻る操作では、開いているメニューだけを閉じる。
        press("メニュー"); see("メニューを閉じる")
        instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        waitFor("menu closed") { fresh("メニューを閉じる") == null }
        see("削除")

        // Enter は入力欄の操作を示す。
        main {
            field.setSingleLine()
            field.imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            app.getSystemService(InputMethodManager::class.java).restartInput(field)
        }
        see("検索")
    }

    /** 横画面で入力欄とキーが両方見え、打てること。 */
    @Test fun landscape() = probe {
        val display = app.getSystemService(android.hardware.display.DisplayManager::class.java)
            .getDisplay(android.view.Display.DEFAULT_DISPLAY)
        val screen = android.util.DisplayMetrics()
        try {
            // ホーム画面は縦のままなので、入力欄を開いてから回転を待つ。回転で Activity が作り直されるため、開き直す。
            check(automation.setRotation(android.app.UiAutomation.ROTATION_FREEZE_90))
            launch("")
            var polls = 0
            waitFor("rotation", tries = 300) {
                // 画面の切り替わりと重なると、回転の要求が無視されることがある。
                if (++polls % 40 == 0) automation.setRotation(android.app.UiAutomation.ROTATION_FREEZE_90)
                @Suppress("DEPRECATION") display.getRealMetrics(screen)
                screen.widthPixels > screen.heightPixels
            }
            launch("")
            var top: Rect? = null
            try {
                waitFor("compact") {
                    if (android.os.Build.VERSION.SDK_INT >= 34) automation.clearCache()
                    top = find("絵文字")
                    top?.let { it.top > screen.heightPixels * 2 / 5 } == true
                }
            } catch (failure: Throwable) {
                error("keyboard too tall: $top/${screen.heightPixels}")
            }
            val letter = key("か")
            check(letter.centerX() > screen.widthPixels / 2) { "keys not on right: $letter" }
            touch(letter); expect(1, true)
        } finally {
            automation.setRotation(android.app.UiAutomation.ROTATION_FREEZE_0)
            automation.setRotation(android.app.UiAutomation.ROTATION_UNFREEZE)
        }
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

    /**
     * ブラウザと同じ仕組みの入力欄で、音声入力・候補の差し替え・取り消しを通しで確かめる。打っている間は音声の文を待たせる。
     *
     * 事前に TinyASR を入れ、files/speech.pcm（16kHz モノラル16bit）を置いて、-e dictation true で実行する。
     * 録音は無音で区切った2文にし、1文目に「会議」、2文目（最後の区切り）に「天気」「資料」を入れる。作り方（macOS）:
     * say -v Kyoko -o speech.aiff "今日の会議の内容を確認します。[[slnc 1800]]明日の天気の資料を確認します。"
     * afconvert -f WAVE -d LEI16@16000 -c 1 speech.aiff speech.wav
     * python3 -c "import wave; open('speech.pcm','wb').write(bytes(16000)+wave.open('speech.wav').readframes(10**7)+bytes(48000))"
     */
    @Test fun dictationVariantInWebField() = probe {
        assumeTrue(InstrumentationRegistry.getArguments().getString("dictation") == "true")
        check(app.modelManager.isInstalled(com.keyvoice.ai.model.ModelId.TINYASR))
        automation.grantRuntimePermission(app.packageName, android.Manifest.permission.RECORD_AUDIO)
        val pcm = java.nio.ByteBuffer.wrap(app.filesDir.resolve("speech.pcm").readBytes())
            .order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val samples = FloatArray(pcm.remaining()) { pcm.get(it) / 32768f }
        // 端末が重いと実時間より遅く流れるので、秒数ではなく流し終わりを待つ。
        val played = java.util.concurrent.atomic.AtomicBoolean(false)
        com.keyvoice.ai.asr.MicrophoneTestSource.source = { stop, send ->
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
            waitFor("keyboard", tries = 300) {
                if (android.os.Build.VERSION.SDK_INT >= 34) automation.clearCache()
                find("音声入力") != null
            }
            tap("音声入力")
            touch(key("か"))
            waitFor("composing") { text() == "か" }
            val end = SystemClock.uptimeMillis() + 90_000
            while (!played.get()) { check(SystemClock.uptimeMillis() < end) { "音声を流し終えられない" }; Thread.sleep(100) }
            Thread.sleep(2000)
            check(text() == "か") { "入力中に割り込んだ: ${text()}" }
            tap("確定")
            val limit = SystemClock.uptimeMillis() + 60_000
            while ("資料" !in text()) { check(SystemClock.uptimeMillis() < limit) { text() }; Thread.sleep(200) }
            tap("音声入力を終了")
            Thread.sleep(1500)
            val dictated = text()
            check(dictated.startsWith("か") && "会議" in dictated && "天気" in dictated) { dictated }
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

    @Test fun gestures() = probe {
        val seed = "あいうえお".repeat(15)
        launch(seed, 0)
        var pitch = 0
        main { pitch = field.layout.getLineStart(1) }
        val start = pitch + 3
        val leftArrow = key("カーソル左")
        for ((x, y) in listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1)) {
            main { field.setSelection(start) }
            touch(leftArrow, x, y, guide = true)
            expect(start + x + pitch * y)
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

    /** 打鍵の速さを測る。端末の混み具合で結果が変わり時間もかかるので、入力の処理を変えたときに `-e modelEval true` で実行する。 */
    private fun measure(run: () -> Unit) {
        assumeModelEvaluation()
        probe(run)
    }

    @Test fun latency() = measure {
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
    @Test fun longInput() = measure {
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

    /** 前の指が残っていても文字は押した順に入り（issue 100）、ガイドに隠れたキーも押せる（issue 99）。 */
    @Test fun overlappingTapsAndGuide() = probe {
        launch("")
        val keys = listOf(key("あ"), key("さ"))
        val random = java.util.Random(7)
        // 押している長さを不揃いにして、後の指が先に離れる組を混ぜる。
        play(List(40) { Press(keys[it % 2], it * 60L, it * 60L + 20 + random.nextInt(88)) })
        expectText("あさ".repeat(20))
        launch("")
        // 後の指は、ガイドが出る位置のキーを押す。
        play(listOf(Press(key("た"), 0, 900), Press(key("あ"), 600, 700)))
        expectText("たあ")
    }
}
