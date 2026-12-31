package com.keyvoice.ai.asr

import java.io.File
import org.json.JSONArray

/** 日本語の一括認識。呼び出しと解放は認識エンジンの mutex 内に限定する。 */
internal object TinyAsr {
    private external fun loadTiny(path: String, vad: String)
    private external fun freeTiny()
    private external fun decodeTiny(samples: FloatArray, live: Boolean, batch: Boolean)
    private val text = StringBuilder()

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

    fun recognize(samples: FloatArray): String = try {
        decodeTiny(samples, live = false, batch = true)
        text.toString().replace("。.", "。").trim()
    } finally {
        text.clear()
    }

    fun release() = freeTiny()
}
