package com.keyvoice.ai.llm

/**
 * llama.cpp JNI ネイティブブリッジ。
 * JVM単体テスト環境などネイティブライブラリが存在しない環境でも安全にロード失敗を吸収する。
 */
object LlamaNative {
    @Volatile
    var isAvailable: Boolean = false
        private set

    init {
        isAvailable = try {
            System.loadLibrary("keyvoice_llama")
            nativeInitBackend()
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        } catch (_: Throwable) {
            false
        }
    }

    private external fun nativeInitBackend()
    external fun nativeGetLastError(): String
    external fun nativeLoadModel(modelPath: String, nCtx: Int, nThreads: Int, nSeqMax: Int): Long
    external fun nativeCompleteBeam(
        handle: Long,
        prompt: String,
        maxTokens: Int,
        stopSeq: String,
        beamWidth: Int,
    ): String
    external fun nativeComplete(
        handle: Long,
        prompt: String,
        maxTokens: Int,
        temperature: Float,
        repeatPenalty: Float,
        stopSeq: String,
    ): String

    external fun nativeCompleteWithGrammar(
        handle: Long,
        prompt: String,
        maxTokens: Int,
        temperature: Float,
        stopSeq: String,
        grammar: String,
    ): String

    external fun nativeCompleteNBest(
        handle: Long,
        prompt: String,
        maxTokens: Int,
        stopSeq: String,
        maxCandidates: Int,
    ): String

    /** \u001E 区切りの各文が [prefix] に続く対数確率を、同じ区切りで返す。 */
    external fun nativeScoreTexts(handle: Long, prefix: String, texts: String): String

    /** [nativeScoreTexts] と同じ値をまとめて計算する。一部だけが違う文を多く比べるときに速い。 */
    external fun nativeScoreBatch(handle: Long, prefix: String, texts: String): String

    /** 字の抜けや取り違えを含むカタカナの [reading] から、本来の読みの候補を推定する。[flick] なら12キーの打ち間違いとみなす。形式は [nativeCompleteBeam] と同じ。 */
    external fun nativeRestoreReading(handle: Long, prefix: String, reading: String, beamWidth: Int, flick: Boolean): String

    /** true の間、[handle] の計算を途中でやめさせる。別スレッドから呼べる。 */
    external fun nativeSetAbort(handle: Long, abort: Boolean)

    external fun nativeFreeModel(handle: Long)
}
