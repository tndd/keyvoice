package com.keyvoice.ime
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import android.view.*
import android.view.accessibility.*
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Test
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/** 設定画面の入力欄（Compose）で、触れた文節を直せることを確かめる。-e probe true で実行する。 */
class TestPadProbeTest {
    val ins = InstrumentationRegistry.getInstrumentation(); val au = ins.uiAutomation
    val app = ins.targetContext.applicationContext as KeyVoiceApp
    fun visit(n: AccessibilityNodeInfo?, m: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (n == null) return null; if (m(n)) return n
        for (i in 0 until n.childCount) visit(n.getChild(i), m)?.let { return it }; return null }
    fun find(m: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? { au.clearCache(); return au.windows.firstNotNullOfOrNull { visit(it.root, m) } }
    fun tapAt(x: Float, y: Float, dx: Float = 0f, hold: Long = 40) { val d = SystemClock.uptimeMillis()
        fun s(t: Int, xx: Float) { val e = MotionEvent.obtain(d, SystemClock.uptimeMillis(), t, xx, y, 0); e.source = InputDevice.SOURCE_TOUCHSCREEN; au.injectInputEvent(e, true); e.recycle() }
        s(0, x); Thread.sleep(hold); if (dx != 0f) s(2, x + dx); s(1, x + dx); Thread.sleep(250) }
    fun key(name: String, dir: Int = 0) { var r: Rect? = null
        for (i in 0..30) { r = find { it.text?.toString() == name || it.contentDescription?.toString() == name }?.let { n -> Rect().also(n::getBoundsInScreen) }; if (r != null) break; Thread.sleep(100) }
        tapAt(checkNotNull(r) { name }.exactCenterX(), r!!.exactCenterY(), dir * 32 * app.resources.displayMetrics.density) }
    fun field() = find { it.isEditable }
    fun shot(n: String) { au.takeScreenshot()?.let { b -> app.cacheDir.resolve(n).outputStream().use { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 90, it) } } }
    fun sh(c: String) = android.os.ParcelFileDescriptor.AutoCloseInputStream(au.executeShellCommand(c)).use { it.readBytes() }
    private var previous: com.keyvoice.ime.data.KeyVoiceSettings? = null

    @org.junit.After fun restoreSettings() {
        previous?.let { old -> runBlocking { app.settingsRepository.update { old } } }
    }

    /** 設定画面の入力欄を開き、触れられる位置まで送る。 */
    private fun open() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("probe") == "true")
        val info = au.serviceInfo; info.flags = info.flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS; au.serviceInfo = info
        val ime = "${app.packageName}/com.keyvoice.ime.ime.KeyVoiceImeService"
        sh("ime disable $ime"); Thread.sleep(600); sh("ime enable $ime"); sh("ime set $ime"); Thread.sleep(800)
        previous = runBlocking { app.settingsRepository.settingsFlow.first() }
        runBlocking { app.settingsRepository.update { it.copy(clipMinutes = -1, enableLiveConversion = false, enableZenzLlm = false, detectSuspects = true, autoRewrite = false) } }
        ins.targetContext.startActivity(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        Thread.sleep(3000)
        for (i in 0..5) { if (field() != null) break
            val w = app.resources.displayMetrics
            val d = SystemClock.uptimeMillis(); for (k in 0..10) { val e = MotionEvent.obtain(d, SystemClock.uptimeMillis(), if (k == 0) 0 else if (k == 10) 1 else 2, w.widthPixels / 2f, w.heightPixels * (0.7f - 0.04f * k), 0); e.source = InputDevice.SOURCE_TOUCHSCREEN; au.injectInputEvent(e, true); e.recycle() }
            Thread.sleep(800) }
        val f = bounds(); tapAt(f.exactCenterX(), f.exactCenterY()); Thread.sleep(1500)
    }
    /** 帯に並ぶ候補。矢印と同じ高さにある、押せる文字。 */
    private fun chips(): List<String> {
        au.clearCache()
        val arrow = find { it.contentDescription?.toString() == "候補を展開" } ?: return emptyList()
        val row = Rect().also(arrow::getBoundsInScreen)
        val found = mutableListOf<Pair<Int, String>>()
        fun visit(node: AccessibilityNodeInfo?) {
            if (node == null) return
            val r = Rect().also(node::getBoundsInScreen)
            if (r.centerY() in row.top..row.bottom && r.right <= row.left && !node.text.isNullOrEmpty()) found += r.left to node.text.toString()
            for (i in 0 until node.childCount) visit(node.getChild(i))
        }
        au.windows.filter { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }.forEach { visit(it.root) }
        return found.sortedBy { it.first }.map { it.second }
    }
    private fun bounds() = Rect().also { checkNotNull(field()) { "入力欄がない" }.getBoundsInScreen(it) }
    private fun text() = field()?.text?.toString().orEmpty()
    /** 1行目の [index] 文字目（全角）の、少し左寄りに触れる。 */
    private fun tapChar(index: Int) {
        val dens = app.resources.displayMetrics.density; val size = 16 * app.resources.displayMetrics.scaledDensity
        tapAt(bounds().left + 16 * dens + (index + 0.3f) * size, bounds().top + 36 * dens, hold = 60); Thread.sleep(700)
    }
    private fun await(what: String, seconds: Int = 5, ready: () -> Boolean) {
        val limit = SystemClock.uptimeMillis() + seconds * 1000
        while (!ready()) { check(SystemClock.uptimeMillis() < limit) { "$what: ${text()}" }; Thread.sleep(150) }
    }
    private fun shown(label: String) = find { it.text?.toString() == label && !it.isEditable } != null

    @Test fun tappedPhraseOfComposition() {
        open()
        key("か"); key("あ", -1); key("さ", -1); key("や"); key("゛゜"); key("な", -1); key("あ", -1); key("か", -1); key("ま"); key("さ", -1); key("た"); key("変換")
        await("convert") { text() == "会社に行きました" }
        tapChar(1); await("phrase") { shown("会社似") }
        check(field()!!.textSelectionStart == 1) { "カーソルが動いた: ${field()!!.textSelectionStart}" }
        shot("pad-typed.png")
        tapChar(5); await("next phrase") { shown("生きました") }
        key("生きました"); await("replace") { text() == "会社に生きました" }
    }

    @Test fun heldCandidateIsDeleted() {
        open()
        key("か"); key("あ", -1); key("さ", -1)
        await("candidates") { chips().size >= 3 }
        val word = chips()[1]
        fun hidden() = app.hiddenWords.value.filter { it.second == word }
        try {
            val r = Rect().also { checkNotNull(find { it.text?.toString() == word && !it.isEditable }).getBoundsInScreen(it) }
            tapAt(r.exactCenterX(), r.exactCenterY(), hold = 800)
            await("confirm") { shown("消す") }
            shot("pad-delete.png")
            check(text() == "かいし") { "長押しで選ばれた" }
            key("やめる"); await("cancel") { word in chips() }
            tapAt(r.exactCenterX(), r.exactCenterY(), hold = 800)
            await("confirm again") { shown("消す") }
            key("消す"); await("deleted") { chips().isNotEmpty() && word !in chips() }
            check(text() == "かいし")
            await("saved") { runBlocking { app.settingsRepository.loadHiddenWords() }.any { it.second == word } }
        } finally {
            hidden().forEach { app.restoreWord(it.first, it.second) }
        }
        check(hidden().isEmpty())
    }

    /** files/speech.pcm の用意は KeyboardProbeTest.continuousDictation を参照。 */
    @Test fun tappedPhraseOfDictation() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("dictation") == "true")
        au.grantRuntimePermission(app.packageName, android.Manifest.permission.RECORD_AUDIO)
        val pcm = java.nio.ByteBuffer.wrap(app.filesDir.resolve("speech.pcm").readBytes()).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val samples = FloatArray(pcm.remaining()) { pcm.get(it) / 32768f }
        com.keyvoice.ai.asr.MicrophoneTestSource.source = { stop, send ->
            var at = 0
            while (!stop.get()) { val c = FloatArray(512); if (at < samples.size) samples.copyInto(c, 0, at, minOf(at + 512, samples.size)); at += 512; send(c); kotlinx.coroutines.delay(32) }
        }
        try {
            open()
            key("音声入力")
            await("dictation", 60) { "資料" in text() }
            await("strip", 20) { chips().isNotEmpty() }; Thread.sleep(2500)
            shot("pad-options.png")
            val before = text()
            Log.i("TapProbe", "音声の直後 ${chips()}")
            // 左右キーで文節を移ると、本文は変えずにカーソルが文節の後ろへ動く。
            val start = chips().first()
            key("カーソル左"); await("previous phrase") { chips().firstOrNull() != start }
            await("caret") { field()!!.textSelectionStart < before.length }
            key("カーソル右"); await("back") { chips().firstOrNull() == start }
            // タップした文節の候補に替わり、選ぶとそこだけが直る。
            tapChar(0); await("phrase") { chips().firstOrNull()?.let(before::startsWith) == true }
            shot("pad-voice.png")
            check(text() == before) { "触れただけで本文が変わった: ${text()}" }
            val word = chips()[0]; val other = chips()[1]
            key(other); await("replace") { text() == other + before.substring(word.length) }
            Log.i("TapProbe", "$before -> ${text()}")
            app.converter.dictionary.exportUserHistory().filter { it.second == other }
                .forEach { app.updateWord(it.first, it.second, remove = true) }
            await("caret at phrase") { field()!!.textSelectionStart == other.length }
            Thread.sleep(1000)
            check(chips().first() == other) { "直した文節から離れた: ${chips()}" }
            key("候補を展開"); await("panel") { find { it.text?.toString() == "語" } != null }
            shot("pad-panel.png")
            key("候補を閉じる")
        } finally { com.keyvoice.ai.asr.MicrophoneTestSource.source = null }
    }
}
