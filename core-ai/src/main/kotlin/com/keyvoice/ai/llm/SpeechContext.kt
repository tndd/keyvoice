package com.keyvoice.ai.llm

/** 音声そのものやアプリ名は保持せず、その場の推論だけに使う。 */
data class SpeechContext(
    val before: String = "",
    val after: String = "",
    val alternate: String = "",
    val words: List<Pair<String, String>> = emptyList(),
) {
    fun hints(): String = buildString {
        fun hint(label: String, value: String) {
            if (value.isNotBlank()) append("$label=${value.replace("<|", "").replace('\n', ' ')}\n")
        }
        hint("直前", before.takeLast(48))
        hint("直後", after.take(48))
        hint("別の認識候補", alternate.take(120))
        hint("表記候補", words.take(6).joinToString("、") { "${it.first}→${it.second}" }.take(120))
    }
}
