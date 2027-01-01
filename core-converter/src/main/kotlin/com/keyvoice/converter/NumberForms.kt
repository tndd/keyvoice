package com.keyvoice.converter

/** 漢数字の並びを算用数字に直す（二千五年 → 2005年）。 */
internal object NumberForms {
    private val digits = "〇一二三四五六七八九".withIndex().associate { it.value to it.index.toLong() } + ('零' to 0L)
    private val units = mapOf('十' to 10L, '百' to 100L, '千' to 1000L)
    private val bigUnits = mapOf('万' to 10_000L, '億' to 100_000_000L, '兆' to 1_000_000_000_000L)

    private val kanaDigits = mapOf(
        "いち" to '一', "いっ" to '一', "に" to '二', "さん" to '三', "よん" to '四', "し" to '四', "よ" to '四', "ご" to '五',
        "ろく" to '六', "ろっ" to '六', "なな" to '七', "しち" to '七', "はち" to '八', "はっ" to '八', "きゅう" to '九', "く" to '九',
    )
    private val kanaUnits = mapOf(
        "じゅう" to '十', "じゅっ" to '十', "じっ" to '十', "ひゃく" to '百', "びゃく" to '百', "ぴゃく" to '百', "ひゃっ" to '百',
        "びゃっ" to '百', "ぴゃっ" to '百', "せん" to '千', "ぜん" to '千', "まん" to '万', "おく" to '億', "ちょう" to '兆',
    )
    private val kanaNumbers = kanaDigits + kanaUnits

    /** [start] から読める、位取りのある2語以上の数（にせんご → 二千五）を、終わりの位置と組にして返す。 */
    fun readKana(text: String, start: Int): List<Pair<Int, String>> {
        val result = ArrayList<Pair<Int, String>>()
        fun read(position: Int, number: String) {
            if (number.length >= 2 && number.any { it !in digits } && parse(number) != null) result.add(position to number)
            if (number.isNotEmpty() && number.length >= 2 && parse(number) == null) return
            for (length in 1..3) {
                if (position + length > text.length) break
                val next = kanaNumbers[text.substring(position, position + length)] ?: continue
                read(position + length, number + next)
            }
        }
        read(start, "")
        return result
    }

    fun isNumeral(char: Char): Boolean = char in digits || char in units || char in bigUnits

    private val counted = Regex("[一二三四五六七八九十百千万]+[人本個回枚年月日時分秒円階冊匹台歳度点件]")

    /** 一本・三回のように、数と助数詞だけでできた語。一般・一緒などは含めない。 */
    fun isCounted(text: String): Boolean = counted.matches(text)

    /** 数詞から始まる語をつなげて直す。一人・一般のような熟語は、数詞の語ではないので触らない。 */
    fun arabic(words: List<LatticeWord>, isNumber: (LatticeWord) -> Boolean): String? {
        val result = StringBuilder()
        var run = StringBuilder()
        var changed = false
        fun flush(): Boolean {
            if (run.isEmpty()) return true
            val value = parse(run.toString()) ?: return false
            result.append(value)
            run = StringBuilder()
            changed = true
            return true
        }
        for (word in words) {
            if (!isNumber(word)) {
                if (!flush()) return null
                result.append(word.surface)
                continue
            }
            for (char in word.surface) {
                if (isNumeral(char)) {
                    run.append(char)
                } else {
                    if (!flush()) return null
                    result.append(char)
                }
            }
        }
        return if (flush() && changed) result.toString() else null
    }

    /** 位取りの漢数字（二千五）と、数字を並べた書き方（二〇〇五）を読む。万以上の単位は漢字のまま残す。 */
    fun parse(text: String): String? {
        if (text.length > 1 && text.all { it in digits }) return text.map { digits.getValue(it) }.joinToString("")
        val result = StringBuilder()
        var section = 0L
        var digit: Long? = null
        var lastUnit = Long.MAX_VALUE
        var lastBig = Long.MAX_VALUE
        for (char in text) {
            when (char) {
                in digits -> {
                    if (digit != null) return null
                    digit = digits.getValue(char)
                }
                in units -> {
                    val unit = units.getValue(char)
                    if (unit >= lastUnit || digit == 0L) return null
                    section += (digit ?: 1L) * unit
                    lastUnit = unit
                    digit = null
                }
                else -> {
                    val unit = bigUnits.getValue(char)
                    val value = section + (digit ?: 0L)
                    if (unit >= lastBig || value == 0L) return null
                    result.append(value).append(char)
                    lastBig = unit
                    section = 0L
                    digit = null
                    lastUnit = Long.MAX_VALUE
                }
            }
        }
        val rest = section + (digit ?: 0L)
        if (rest > 0 || result.isEmpty()) result.append(rest)
        return result.toString()
    }
}
