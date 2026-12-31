package com.keyvoice.ime.ime

import com.keyvoice.ai.llm.SpeechContext
import com.keyvoice.converter.Candidate
import com.keyvoice.converter.PosTag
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

    // 「ヲ」「ノ」だけを入れ替えた案や、助詞の直前が動詞の語幹になる案を除く。
    fun naturalSegments(candidate: Candidate): Boolean {
        val parts = candidate.segments
        val entries = parts.map { (sound, text) -> dict.exactMatch(sound).find { it.surface == text } }
        return parts.indices.none { i ->
            val (sound, surface) = parts[i]
            val pos = entries[i]?.pos
            (pos == PosTag.PARTICLE && surface != sound) ||
                (pos == PosTag.VERB_STEM && entries.getOrNull(i + 1)?.pos == PosTag.PARTICLE)
        }
    }

    // 逆引きの格納順は五十音順。単独の「橋」に接尾辞の「きょう」を使わない。
    fun speechReading(text: String): String = dict.readings(text).flatMap { sound ->
        dict.exactMatch(sound).filter { it.surface == text }
    }.minByOrNull {
        it.cost + if (it.pos == PosTag.SUFFIX || it.pos == PosTag.PREFIX) 2000 else 0
    }?.reading ?: KanaUtils.katakanaToHiragana(text)

    // 原文の一箇所だけを同じ読みの語に置換する。助詞や単音の候補は増やさない。
    fun homophones(text: String, segments: List<Pair<String, String>> = emptyList()): List<String> {
        val results = linkedSetOf<String>()
        var start = 0
        val parts = segments.ifEmpty { split(text).map { speechReading(it) to it } }
        for ((sound, part) in parts) {
            val end = start + part.length
            if (sound.length >= 2) {
                val matches = dict.exactMatch(sound)
                val pos = matches.find { it.surface == part }?.pos
                for (entry in matches.sortedBy { it.cost }) {
                    if (pos != null && entry.pos != pos) continue
                    if (entry.surface == part || KanaUtils.katakanaToHiragana(entry.surface) == sound) continue
                    results.add(text.replaceRange(start, end, entry.surface))
                    if (results.size == 6) return results.toList()
                }
            }
            start = end
        }
        return results.toList()
    }

    fun context(raw: String, alternate: String, before: String, after: String): SpeechContext {
        val sounds = listOf(raw, alternate).map { KanaUtils.katakanaToHiragana(it).replace(" ", "") }
        val base = sounds.map(KanaUtils::toBaseKana)
        val words = dict.exportUserHistory().filter { (r, s, _) ->
            r.length >= 2 && sounds.any { r in it || s in it } || (r.length >= 3 && base.any { KanaUtils.toBaseKana(r) in it })
        }.sortedByDescending { (_, s, count) -> count + if (s in before || s in after) 100 else 0 }
        return SpeechContext(before, after, alternate, words.take(8).map { it.first to it.second })
    }

    fun learned(text: String): String {
        val kana = KanaUtils.katakanaToHiragana(text)
        val pairs = context(text, "", "", "").words.sortedByDescending { it.first.length }
        if (pairs.isEmpty()) return text
        return buildString {
            var offset = 0
            while (offset < kana.length) {
                val match = pairs.firstOrNull { kana.startsWith(it.first, offset) }
                if (match == null) append(text[offset++]) else {
                    append(match.second)
                    offset += match.first.length
                }
            }
        }
    }

    companion object {
        fun alternative(before: String, after: String, alternate: String): String? {
            if (alternate.isBlank()) return null
            // 別の箇所にも差分がある場合は、隣接する一意の文字列を手掛かりにする。
            fun anchor(text: String, left: Boolean): Int? {
                if (text.isEmpty()) return if (left) 0 else alternate.length
                for (n in minOf(12, text.length) downTo 1) {
                    val key = if (left) text.takeLast(n) else text.take(n)
                    val pos = alternate.indexOf(key)
                    if (pos >= 0 && pos == alternate.lastIndexOf(key)) return pos + if (left) n else 0
                }
                return null
            }
            val start = anchor(before, true) ?: return null
            val end = anchor(after, false) ?: return null
            return if (end - start in 1..48) alternate.substring(start, end).trim() else null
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
