package com.keyvoice.ai.asr

import java.io.File
import org.json.JSONArray

/** 日本語の一括認識。呼び出しと解放は認識エンジンの mutex 内に限定する。 */
internal object TinyAsr {
    private external fun loadTiny(path: String, vad: String)
    private external fun freeTiny()
    private external fun decodeTiny(samples: FloatArray, live: Boolean, batch: Boolean)
    private val text = StringBuilder()
    /** 内蔵の発話検出は、冒頭すぐに話し始めると最初の発話を落とす（100ms 以下で再現、300ms で解消）。 */
    private const val LEADING_SILENCE = 8000

    fun load(dir: File) {
        try {
            System.loadLibrary("tinyasr")
        } catch (e: UnsatisfiedLinkError) {
            throw IllegalStateException("TinyASR ライブラリを読み込めません", e)
        }
        loadTiny(dir.resolve("ja.tzf").path, dir.resolve("silero_vad.onnx").path)
    }

    // JNI から確定した文のみを受け取る。
    fun receive(bytes: ByteArray) {
        val words = JSONArray(bytes.decodeToString())
        for (i in 0 until words.length()) text.append(words.getJSONObject(i).getString("text"))
    }

    /** 録音をそのまま渡すときは冒頭に無音を足す。区切り済みの音声に足すと認識が変わるので足さない。 */
    fun recognizeRecording(samples: FloatArray): String =
        recognize(FloatArray(LEADING_SILENCE + samples.size).also { samples.copyInto(it, LEADING_SILENCE) })

    fun recognize(samples: FloatArray): String = try {
        decodeTiny(samples, live = false, batch = true)
        text.toString().replace("。.", "。").trim()
    } finally {
        text.clear()
    }

    fun release() = freeTiny()
}
