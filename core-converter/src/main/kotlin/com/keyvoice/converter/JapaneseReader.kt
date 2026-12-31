package com.keyvoice.converter

import com.atilika.kuromoji.ipadic.Tokenizer

/** 漢字かな交じりの文を語に分け、読みを付ける。辞書の読み込みは初回利用時。 */
class JapaneseReader {
    data class Token(val surface: String, val reading: String, val independentNoun: Boolean)

    private val tokenizer by lazy { Tokenizer() }

    fun tokens(text: String): List<Token> = tokenizer.tokenize(text).map {
        val reading = it.reading.takeUnless { value -> value == "*" || value.isEmpty() } ?: it.surface
        Token(
            it.surface, toHiragana(reading),
            it.partOfSpeechLevel1 == "名詞" && it.partOfSpeechLevel2 != "非自立" && it.partOfSpeechLevel2 != "接尾",
        )
    }

    /**
     * かな漢字変換の入力。漢字を含む語だけを読みにし、数字・英字・かなは元のまま残す。
     * 数字に続く助数詞は、読みから変換し直すと「3時」が「3次」になるため残す。
     */
    fun reading(text: String): String {
        var previous = ""
        return tokens(text).joinToString("") {
            val counter = previous.lastOrNull()?.isDigit() == true
            previous = it.surface
            if (!counter && it.surface.any(::isKanji)) it.reading else it.surface
        }
    }

    companion object {
        fun isKanji(char: Char) = char in '一'..'鿿' || char in '㐀'..'䶿' || char == '々'

        fun toHiragana(text: String) = buildString {
            for (char in text) append(if (char in 'ァ'..'ヶ') char - 0x60 else char)
        }
    }
}
