package com.keyvoice.ime

import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.keyvoice.ai.asr.RecognitionPlan
import com.keyvoice.ai.model.ModelId
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class AsrComparisonTest {
    private external fun loadTiny(path: String, vad: String)
    private external fun freeTiny()
    private external fun decodeTiny(samples: FloatArray, live: Boolean, batch: Boolean)
    private val output = StringBuilder()
    private var first = 0L

    private fun markPreview() {
        if (first == 0L) first = SystemClock.elapsedRealtime()
    }

    // JNI 経由で UTF-8 の結果を受け取る。途中仮説は最終テキストに連結しない。
    fun receive(bytes: ByteArray) {
        val items = JSONArray(bytes.decodeToString())
        for (i in 0 until items.length()) {
            val item = items.getJSONObject(i)
            when (item.optString("type")) {
                "" -> output.append(item.getString("text"))
                "partial" -> if (item.getJSONArray("open").length() + item.getJSONArray("tail").length() > 0) markPreview()
                "commit" -> {
                    val words = item.getJSONArray("words")
                    for (j in 0 until words.length()) output.append(words.getJSONObject(j).getString("text"))
                }
            }
        }
    }

    @Test fun compare() = runBlocking {
        val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as KeyVoiceApp
        val name = requireNotNull(InstrumentationRegistry.getArguments().getString("model"))
        val tiny = name in setOf("tiny", "live", "batch")
        val plan = if (tiny) null else RecognitionPlan(ModelId.valueOf(name))
        val root = app.filesDir
        val files = root.resolve("bench").listFiles().orEmpty().filter { it.extension == "pcm" }.sorted()
        check(files.isNotEmpty())
        val loadStart = SystemClock.elapsedRealtime()
        if (tiny) {
            System.loadLibrary("tinyprobe")
            loadTiny(root.resolve("models/ja.tzf").path, root.resolve("models/silero_vad.onnx").path)
        }
        var loaded = SystemClock.elapsedRealtime()
        try {
            root.resolve("$name.jsonl").bufferedWriter().use { writer ->
                for ((index, file) in files.withIndex()) {
                    val pcm = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                    val samples = FloatArray(pcm.remaining()) { pcm.get() / 32768f }
                    check(samples.size in 1..960000)
                    first = 0L
                    output.clear()
                    val start = SystemClock.elapsedRealtime()
                    val text = if (plan == null) {
                        decodeTiny(samples, name == "live", name == "batch")
                        output.toString()
                    } else {
                        val audio = Channel<FloatArray>(Channel.UNLIMITED)
                        for (i in samples.indices step 512) {
                            audio.send(samples.copyOfRange(i, minOf(i + 512, samples.size)))
                        }
                        audio.close()
                        app.asrEngine.recognize(plan, audio, onLoaded = {
                            if (index == 0) loaded = SystemClock.elapsedRealtime()
                        }) { if (it.isNotBlank()) markPreview() }
                    }
                    val end = SystemClock.elapsedRealtime()
                    val begin = maxOf(start, loaded)
                    val peak = File("/proc/self/status").useLines { lines -> lines.first { it.startsWith("VmHWM:") } }
                    writer.appendLine(JSONObject().put("id", file.nameWithoutExtension).put("text", text)
                        .put("load", loaded - loadStart).put("ms", end - begin)
                        .put("first", if (first == 0L) -1 else first - begin).put("peak", peak).toString())
                    writer.flush()
                }
            }
        } finally {
            if (tiny) freeTiny() else app.asrEngine.release()
        }
    }
}
