package com.keyvoice.ime.ime

import com.keyvoice.ai.llm.SpeechContext
import com.keyvoice.converter.KanaUtils
import com.keyvoice.converter.TrieDictionary
import java.text.BreakIterator
import java.util.Locale

/** 辞書にある複合語を優先し、未知語の境界は端末の日本語分割を利用する。 */
internal class CorrectionText(private val dict: TrieDictionary) {
    fun split(text: String): List<String> {
        if (text.isEmpty()) return emptyList()
        val iterator = BreakIterator.getWordInstance(Locale.JAPANESE).apply { setText(text) }
        val parts = mutableListOf<String>()
        var start = 0
        while (start < text.length) {
            val end = (minOf(start + 24, text.length) downTo start + 2).firstOrNull {
                dict.readings(text.substring(start, it)).isNotEmpty()
            } ?: iterator.following(start).takeIf { it > start } ?: text.length
            parts.add(text.substring(start, end))
            start = end
        }
        return parts
    }

    fun reading(text: String): String =
        dict.readings(text).firstOrNull() ?: KanaUtils.katakanaToHiragana(text)

    fun context(raw: String, alternate: String, before: String, after: String): SpeechContext {
        val sounds = listOf(raw, alternate).map { KanaUtils.katakanaToHiragana(it).replace(" ", "") }
        val words = dict.exportUserHistory().filter { (r, s, _) ->
            r.length >= 2 && sounds.any { r in it || s in it || KanaUtils.toBaseKana(r) in KanaUtils.toBaseKana(it) }
        }.sortedByDescending { (_, s, count) -> count + if (s in before || s in after) 100 else 0 }
        return SpeechContext(before, after, alternate, words.take(8).map { it.first to it.second })
    }

    companion object {
        fun alternative(before: String, after: String, alternate: String): String? {
            if (!alternate.startsWith(before) || !alternate.endsWith(after)) return null
            val size = alternate.length - before.length - after.length
            if (size !in 1..48) return null
            return alternate.substring(before.length, before.length + size)
        }

        fun replaceByCommand(source: String, command: String): String? {
            val value = command.trim().trimEnd('。', '！')
            val match = Regex("""^(.+?)(?:じゃなくて|ではなくて?)[、, ]*(.+)$""").matchEntire(value)
                ?: Regex("""^(.+?)を(.+?)に(?:変更|置換|修正|変えて)(?:して)?$""").matchEntire(value)
                ?: return null
            val (_, old, replacement) = match.groupValues
            if (old !in source || source.indexOf(old) != source.lastIndexOf(old)) return null
            return source.replaceFirst(old, replacement)
        }
    }
}
