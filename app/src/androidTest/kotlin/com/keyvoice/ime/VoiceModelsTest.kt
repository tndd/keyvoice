package com.keyvoice.ime

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import com.keyvoice.ai.asr.RecognitionPlan
import com.keyvoice.ai.model.ModelId
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class VoiceModelsTest {
    // 実モデルと 16 kHz モノラル PCM を端末に用意した場合だけ実行する。
    @Test
    fun compareOnSameAudio() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as KeyVoiceApp
        val pcm = app.filesDir.resolve("test.pcm")
        assumeTrue(pcm.isFile)
        val manager = app.modelManager
        for (id in listOf(ModelId.PARAKEET, ModelId.NEMOTRON, ModelId.LFM_JP)) {
            val name = if (id.isArchiveTarBz2) id.downloadUrl.substringAfterLast('/') else "lfm.gguf"
            Log.i("VoiceTest", "導入 " + id)
            manager.downloadModel(id) { app.filesDir.resolve(name).inputStream() }.getOrThrow()
            assertTrue(manager.isInstalled(id))
        }
        val plans = buildList {
            add(RecognitionPlan(ModelId.PARAKEET))
            if (manager.isInstalled(ModelId.SILERO_VAD)) add(RecognitionPlan(ModelId.PARAKEET, useVad = true))
            add(RecognitionPlan(ModelId.NEMOTRON))
            add(RecognitionPlan(ModelId.PARAKEET, preview = true))
        }
        for (plan in plans) {
            val audio = Channel<FloatArray>(Channel.UNLIMITED)
            val bytes = ByteBuffer.wrap(pcm.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            while (bytes.hasRemaining()) {
                audio.send(FloatArray(minOf(512, bytes.remaining())) { bytes.get() / 32768f })
            }
            audio.close()
            var preview = ""
            val start = System.currentTimeMillis()
            val text = app.asrEngine.recognize(plan, audio) { preview = it }
            Log.i("VoiceTest", plan.toString() + " " + (System.currentTimeMillis() - start) + "ms " + text + " / " + preview)
            assertTrue(text.contains("日本語"))
            assertTrue(text.contains("テスト"))
            if (plan.streaming) assertTrue(preview.isNotBlank())
        }
        val silence = Channel<FloatArray>(1)
        silence.send(FloatArray(16000))
        silence.close()
        assertTrue(app.asrEngine.recognize(plans.last(), silence).isEmpty())
        if (manager.isInstalled(ModelId.SILERO_VAD)) {
            val tone = Channel<FloatArray>(Channel.UNLIMITED)
            repeat(100) { frame ->
                tone.send(FloatArray(512) { i ->
                    (0.02 * kotlin.math.sin((frame * 512 + i) * 2 * Math.PI * 440 / 16000)).toFloat()
                })
            }
            tone.close()
            val gated = RecognitionPlan(ModelId.PARAKEET, useVad = true)
            assertTrue(app.asrEngine.recognize(gated, tone).isEmpty())
        }
        app.asrEngine.release()
    }

    @Test
    fun polishJapanese() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as KeyVoiceApp
        assumeTrue(app.modelManager.isInstalled(ModelId.LFM_JP))
        val result = app.llmEngine.polishSpeechWithLlm("今日は晴れです明日は雨です", ModelId.LFM_JP)
        Log.i("VoiceTest", "LFM " + result)
        assertTrue(!result.isNullOrBlank())
        assertTrue(com.keyvoice.ai.llm.SpeechTextPostProcessor.acceptPunctuation(
            "今日は晴れです明日は雨です", result!!
        ) != null)
        app.llmEngine.unloadPolishLlm()
    }
}
