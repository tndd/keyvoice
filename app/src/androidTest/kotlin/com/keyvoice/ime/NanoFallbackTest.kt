package com.keyvoice.ime

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.keyvoice.ai.llm.SpeechContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Gemini Nano のない端末で、オンにしても落ちず、端末内の処理へ切り替わることを確かめる。 */
class NanoFallbackTest {
    @Test fun fallsBackWhenNanoIsUnavailable() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as KeyVoiceApp
        assumeTrue(android.os.Build.FINGERPRINT.contains("generic") || android.os.Build.HARDWARE == "ranchu")
        val previous = app.settingsRepository.settingsFlow.first()
        try {
            app.settingsRepository.update { it.copy(geminiNano = true) }
            Log.i("KVPROBE", "Nano ${app.nano.prepare()}")
            val text = "えーと、明日の会議は4時からです。"
            val rewritten = app.rewriteDictation(text, SpeechContext())
            Log.i("KVPROBE", "Nano 切り替え ${app.nano.lastResult} $rewritten")
            assertNotEquals(NanoProofreader.Result.USED, app.nano.lastResult)
            assertNotEquals(NanoProofreader.Result.NONE, app.nano.lastResult)
            assertEquals("明日の会議は4時からです。", rewritten)
        } finally {
            app.settingsRepository.update { it.copy(geminiNano = previous.geminiNano) }
        }
    }
}
