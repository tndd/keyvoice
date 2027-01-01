package com.keyvoice.ai.asr

/**
 * 発話検出が切り出した音声の手前に、実際の録音を足す。
 * 検出は声がはっきりしてから始まるため、そのままでは最初の子音や語が欠けて認識を誤る。
 */
internal class SpeechLead(private val lead: Int = 8000, private val capacity: Int = 16000 * 30) {
    private val recent = FloatArray(capacity)
    private var total = 0L
    private var previousEnd = 0L

    /** 発話検出に渡すのと同じ音声を、同じ順に渡す。 */
    fun add(chunk: FloatArray) {
        for (sample in chunk) recent[(total++ % capacity).toInt()] = sample
    }

    /** 録音の [start] サンプル目から切り出された [speech] に、手前を足したもの。前の発話とは重ねない。 */
    fun extend(start: Long, speech: FloatArray): FloatArray {
        val from = maxOf(start - lead, previousEnd, total - capacity, 0L).coerceAtMost(start)
        previousEnd = start + speech.size
        val extra = (start - from).toInt()
        return FloatArray(extra + speech.size).also { joined ->
            for (i in 0 until extra) joined[i] = recent[((from + i) % capacity).toInt()]
            speech.copyInto(joined, extra)
        }
    }
}
