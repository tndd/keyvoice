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
    // 明示的に実行する。通常のテストではモデルを取得しない。
    @Test fun tinyAsrSmoke() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("tinySmoke") == "true")
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as KeyVoiceApp
        val id = ModelId.TINYASR
        val manager = app.modelManager
        manager.downloadModel(id).getOrThrow()
        val plan = checkNotNull(com.keyvoice.ime.data.KeyVoiceSettings(asr = id).recognitionPlan(manager::isInstalled))
        check(plan.model == id && !plan.preview && !plan.useVad)
        val pcm = ByteBuffer.wrap(app.filesDir.resolve("trial.pcm").readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val audio = Channel<FloatArray>(Channel.UNLIMITED)
        while (pcm.hasRemaining()) audio.send(FloatArray(minOf(512, pcm.remaining())) { pcm.get() / 32768f })
        audio.close()
        try {
            assertTrue(app.asrEngine.recognize(plan, audio).isNotBlank())
        } finally {
            app.asrEngine.release()
        }
    }

    // 実モデルと 16 kHz モノラル PCM を端末に用意した場合だけ実行する。
    @Test
    fun compareOnSameAudio() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as KeyVoiceApp
        val pcm = app.filesDir.resolve("test.pcm")
        assumeTrue(pcm.isFile)
        val manager = app.modelManager
        for (id in listOf(ModelId.PARAKEET, ModelId.NEMOTRON, ModelId.LFM_JP)) {
            if (manager.isInstalled(id)) continue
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
    fun speechVariants() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as KeyVoiceApp
        assumeTrue(app.modelManager.isInstalled(ModelId.LFM_JP))
        val variants = app.speechVariants("はしをわたる", com.keyvoice.ai.llm.SpeechContext(), ModelId.LFM_JP)
        Log.i("VoiceTest", "音声の別候補 $variants")
        assertTrue(variants.size >= 2 && "橋を渡る" in variants)
        val valid = Regex("(橋|箸|はし)を(渡る|亘る|わたる)")
        assertTrue(variants.toString(), variants.all { it.matches(valid) && it != "はしをわたる" })
    }

    @Test
    fun voiceCommandAndContext() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as KeyVoiceApp
        assumeTrue(app.modelManager.isInstalled(ModelId.LFM_JP))
        val choices = listOf("試料", "資料")
        val chosen = app.llmEngine.chooseCandidate(choices, "会議の", "を送って", ModelId.LFM_JP)
        Log.i("VoiceTest", "文脈選択 $chosen")
        assertTrue(chosen in choices)
        val revised = app.llmEngine.editByVoice("資料を送って", "丁寧にして", ModelId.LFM_JP)
        Log.i("VoiceTest", "敬語の提案 $revised")
        assertTrue(!revised.isNullOrBlank())
        val context = com.keyvoice.ai.llm.SpeechContext("明日の", "をお願いします", "会議の資料")
        val edited = app.speechPostProcessor.process("かいぎのしりょう", ModelId.LFM_JP, context = context)
        Log.i("VoiceTest", "文脈補正 ${edited.text} ${edited.status}")
        assertTrue(edited.text.isNotBlank())
        app.llmEngine.unloadPolishLlm()
    }

    @Test
    fun polishJapanese() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as KeyVoiceApp
        assumeTrue(app.modelManager.isInstalled(ModelId.LFM_JP))
        val samples = listOf(
            "えーとあしたのかいぎは15じからなのでしりょうをもっていってください",
            "きゅうに雨がふってきてでんしゃがちえんしてるみたいです",
            "今日は晴れです明日は雨です",
        )
        for (sample in samples) {
            val res = app.speechPostProcessor.process(sample, ModelId.LFM_JP)
            Log.i("VoiceTest", "LFM [$sample] -> [${res.text}] (${res.status})")
            assertTrue("Expected non-blank result for $sample", res.text.isNotBlank())
            assertTrue("Expected LFM to edit/punctuate [$sample], got [${res.text}] (${res.status})", res.text != sample)
            assertTrue("Expected accepted status, got ${res.status}", !res.status.contains("不採用"))
        }
        app.llmEngine.unloadPolishLlm()
    }

    @Test
    fun convertWithZenzRealModel() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as KeyVoiceApp
        assumeTrue(app.modelManager.isInstalled(ModelId.ZENZ_V31_XSMALL))
        val cands1 = app.llmEngine.convertWithZenzCandidates("にほんご", leftContext = "", maxCandidates = 3)
        Log.i("VoiceTest", "zenz にほんご -> $cands1 (err=${app.llmEngine.zenzLastError})")
        assertTrue("zenz failed to load: ${app.llmEngine.zenzLastError}", app.llmEngine.zenzLastError == null)
        assertTrue("Expected 日本語 in $cands1", cands1.any { it.contains("日本語") })

        val cands2 = app.llmEngine.convertWithZenzCandidates("かいぎのしりょう", leftContext = "明日の", maxCandidates = 3)
        Log.i("VoiceTest", "zenz かいぎのしりょう -> $cands2")
        assertTrue("Expected 会議 in $cands2", cands2.any { it.contains("会議") })
        for (length in listOf(35, 36, 37, 80, 160, 320)) {
            for (left in listOf("", "12月30日、午後の予定です。")) {
                val reading = "あ".repeat(length - 5) + "９じです。"
                val start = android.os.SystemClock.elapsedRealtime()
                val candidates = app.llmEngine.convertWithZenzCandidates(reading, left, 3)
                Log.i("VoiceTest", "zenz length=$length context=${left.length} count=${candidates.size} ms=${android.os.SystemClock.elapsedRealtime()-start}")
                assertTrue(candidates.all { it.endsWith("。") })
            }
        }
        app.llmEngine.unloadZenz()
        val file = app.modelManager.resolveSingleModelFile(ModelId.ZENZ_V31_XSMALL)!!
        val native = com.keyvoice.ai.llm.LlamaNative
        val handle = native.nativeLoadModel(file.absolutePath, 256, 2, 1)
        assertTrue(handle != 0L)
        try {
            for (prompt in listOf("\uEE00ニホンゴ\uEE01", "にほんご".repeat(500))) {
                for (count in listOf(1, 3)) {
                    assertTrue(native.nativeCompleteNBest(handle, prompt, 1, "\n", count).isEmpty())
                }
            }
        } finally { native.nativeFreeModel(handle) }
    }
}
