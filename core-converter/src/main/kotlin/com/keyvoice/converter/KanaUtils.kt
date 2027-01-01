package com.keyvoice.converter

/**
 * ひらがな・カタカナ・濁点・フリック行に関する日本語文字列ユーティリティ。
 */
object KanaUtils {

    private val dakutenMap: Map<Char, Char> = mapOf(
        'か' to 'が', 'き' to 'ぎ', 'く' to 'ぐ', 'け' to 'げ', 'こ' to 'ご',
        'さ' to 'ざ', 'し' to 'じ', 'す' to 'ず', 'せ' to 'ぜ', 'そ' to 'ぞ',
        'た' to 'だ', 'ち' to 'ぢ', 'つ' to 'づ', 'て' to 'で', 'と' to 'ど',
        'は' to 'ば', 'ひ' to 'び', 'ふ' to 'ぶ', 'へ' to 'べ', 'ほ' to 'ぼ',
        'う' to 'ゔ',
    )

    private val handakutenMap: Map<Char, Char> = mapOf(
        'は' to 'ぱ', 'ひ' to 'ぴ', 'ふ' to 'ぷ', 'へ' to 'ぺ', 'ほ' to 'ぽ',
    )

    private val smallKanaMap: Map<Char, Char> = mapOf(
        'あ' to 'ぁ', 'い' to 'ぃ', 'う' to 'ぅ', 'え' to 'ぇ', 'お' to 'ぉ',
        'つ' to 'っ', 'や' to 'ゃ', 'ゆ' to 'ゅ', 'よ' to 'ょ', 'わ' to 'ゎ',
    )

    private val baseKanaMap: Map<Char, Char> = buildMap {
        dakutenMap.forEach { (base, voiced) -> put(voiced, base) }
        handakutenMap.forEach { (base, semi) -> put(semi, base) }
        smallKanaMap.forEach { (base, small) -> put(small, base) }
    }

    /**
     * 12キーフリックの各キーに属する文字グループ。
     * フリック方向を誤った場合、同一キー内の他文字になりやすい。
     */
    val flickGroups: List<Set<Char>> = listOf(
        setOf('あ', 'い', 'う', 'え', 'お'),
        setOf('か', 'き', 'く', 'け', 'こ'),
        setOf('さ', 'し', 'す', 'せ', 'そ'),
        setOf('た', 'ち', 'つ', 'て', 'と'),
        setOf('な', 'に', 'ぬ', 'ね', 'の'),
        setOf('は', 'ひ', 'ふ', 'へ', 'ほ'),
        setOf('ま', 'み', 'む', 'め', 'も'),
        setOf('や', 'ゆ', 'よ'),
        setOf('ら', 'り', 'る', 'れ', 'ろ'),
        setOf('わ', 'を', 'ん', 'ー'),
    )

    private val charToFlickGroup: Map<Char, Set<Char>> = buildMap {
        for (group in flickGroups) {
            for (ch in group) {
                put(ch, group)
            }
        }
    }

    /**
     * 濁点・半濁点・小書き文字をすべて基底のひらがなへ正規化する。
     * 例: "がっこう" -> "かつこう", "きょう" -> "きよう"
     */
    fun toBaseKana(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text) {
            val hira = katakanaToHiraganaChar(ch)
            sb.append(baseKanaMap[hira] ?: hira)
        }
        return sb.toString()
    }

    private val smallKana = mapOf(
        'ぁ' to 'あ', 'ぃ' to 'い', 'ぅ' to 'う', 'ぇ' to 'え', 'ぉ' to 'お',
        'っ' to 'つ', 'ゃ' to 'や', 'ゅ' to 'ゆ', 'ょ' to 'よ', 'ゎ' to 'わ',
    )

    /** [typed] が [word] の小書きを大きい文字のまま打ったものか。濁点の違いは含めない。 */
    fun omitsSmallKana(typed: String, word: String): Boolean =
        typed.length == word.length && typed != word &&
            typed.indices.all { typed[it] == word[it] || typed[it] == smallKana[word[it]] }

    /**
     * 濁点・半濁点・小書きを順送りトグルする（12キーの「゛゜小」キー用）。
     */
    fun cycleModifier(ch: Char): Char? {
        return when (ch) {
            'あ' -> 'ぁ'; 'ぁ' -> 'あ'
            'い' -> 'ぃ'; 'ぃ' -> 'い'
            'う' -> 'ぅ'; 'ぅ' -> 'ゔ'; 'ゔ' -> 'う'
            'え' -> 'ぇ'; 'ぇ' -> 'え'
            'お' -> 'ぉ'; 'ぉ' -> 'お'
            'か' -> 'が'; 'が' -> 'か'
            'き' -> 'ぎ'; 'ぎ' -> 'き'
            'く' -> 'ぐ'; 'ぐ' -> 'く'
            'け' -> 'げ'; 'げ' -> 'け'
            'こ' -> 'ご'; 'ご' -> 'こ'
            'さ' -> 'ざ'; 'ざ' -> 'さ'
            'し' -> 'じ'; 'じ' -> 'し'
            'す' -> 'ず'; 'ず' -> 'す'
            'せ' -> 'ぜ'; 'ぜ' -> 'せ'
            'そ' -> 'ぞ'; 'ぞ' -> 'そ'
            'た' -> 'だ'; 'だ' -> 'た'
            'ち' -> 'ぢ'; 'ぢ' -> 'ち'
            'つ' -> 'っ'; 'っ' -> 'づ'; 'づ' -> 'つ'
            'て' -> 'で'; 'で' -> 'て'
            'と' -> 'ど'; 'ど' -> 'と'
            'は' -> 'ば'; 'ば' -> 'ぱ'; 'ぱ' -> 'は'
            'ひ' -> 'び'; 'び' -> 'ぴ'; 'ぴ' -> 'ひ'
            'ふ' -> 'ぶ'; 'ぶ' -> 'ぷ'; 'ぷ' -> 'ふ'
            'へ' -> 'べ'; 'べ' -> 'ぺ'; 'ぺ' -> 'へ'
            'ほ' -> 'ぼ'; 'ぼ' -> 'ぽ'; 'ぽ' -> 'ほ'
            'や' -> 'ゃ'; 'ゃ' -> 'や'
            'ゆ' -> 'ゅ'; 'ゅ' -> 'ゆ'
            'よ' -> 'ょ'; 'ょ' -> 'よ'
            'わ' -> 'ゎ'; 'ゎ' -> 'わ'
            else -> null
        }
    }

    /**
     * 同一フリックキー内の他候補文字を返す（基底かな基準）。
     */
    fun flickSiblings(ch: Char): Set<Char> {
        val base = baseKanaMap[ch] ?: ch
        return charToFlickGroup[base] ?: emptySet()
    }

    private val grid = listOf(
        "あいうえお", "かきくけこ", "さしすせそ", "たちつてと", "なにぬねの",
        "はひふへほ", "まみむめも", "や ゆ よ", "らりるれろ", "わ   を",
    )

    private val gridPositions: Map<Char, Pair<Int, Int>> by lazy {
        ('\u3041'..'\u3096').mapNotNull { char ->
            val base = toBaseKana(char.toString()).single()
            val row = grid.indexOfFirst { base in it }
            if (row < 0) null else char to (row to grid[row].indexOf(base))
        }.toMap()
    }

    /** 五十音表での行と段。濁点や小書きは元の字と同じ位置。表にない字は null。 */
    fun gridPosition(char: Char): Pair<Int, Int>? = gridPositions[char]

    fun isKana(ch: Char): Boolean = ch in '\u3041'..'\u3096' || ch == 'ー'

    fun hiraganaToKatakana(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text) {
            if (ch in '\u3041'..'\u3096') {
                sb.append((ch.code + 0x60).toChar())
            } else {
                sb.append(ch)
            }
        }
        return sb.toString()
    }

    // 半角に対応する文字だけを分解する。英数字や対応のない小書き文字は保持する。
    private val narrowKana = buildMap<Char, Char> {
        for (narrow in '｡'..'ﾟ') {
            val wide = java.text.Normalizer.normalize(narrow.toString(), java.text.Normalizer.Form.NFKC)
            put(wide.single(), narrow)
        }
    }

    fun halfWidthKatakana(text: String): String = buildString {
        for (ch in text) {
            val parts = if (ch in 'ァ'..'ヺ') {
                java.text.Normalizer.normalize(ch.toString(), java.text.Normalizer.Form.NFD)
            } else ch.toString()
            if (parts.all { it in narrowKana }) parts.forEach { append(narrowKana.getValue(it)) }
            else append(ch)
        }
    }

    fun katakanaToHiragana(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text) {
            sb.append(katakanaToHiraganaChar(ch))
        }
        return sb.toString()
    }

    private fun katakanaToHiraganaChar(ch: Char): Char {
        return if (ch in '\u30A1'..'\u30F6') {
            (ch.code - 0x60).toChar()
        } else {
            ch
        }
    }
}
