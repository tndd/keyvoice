package com.keyvoice.converter

/**
 * ローマ字入力をひらがなへ変換し、さらに QWERTY 入力時の Typo 候補読みも生成するコンバータ。
 */
object RomajiConverter {

    private val romajiTable: Map<String, String> = mapOf(
        // 4文字
        "ltsu" to "っ", "xtsu" to "っ",
        // 3文字
        "kya" to "きゃ", "kyi" to "きぃ", "kyu" to "きゅ", "kye" to "きぇ", "kyo" to "きょ",
        "gya" to "ぎゃ", "gyi" to "ぎぃ", "gyu" to "ぎゅ", "gye" to "ぎぇ", "gyo" to "ぎょ",
        "sha" to "しゃ", "shi" to "し", "shu" to "しゅ", "she" to "しぇ", "sho" to "しょ",
        "sya" to "しゃ", "syi" to "しぃ", "syu" to "しゅ", "sye" to "しぇ", "syo" to "しょ",
        "zya" to "じゃ", "zyi" to "じぃ", "zyu" to "じゅ", "zye" to "じぇ", "zyo" to "じょ",
        "jya" to "じゃ", "jyi" to "じぃ", "jyu" to "じゅ", "jye" to "じぇ", "jyo" to "じょ",
        "cha" to "ちゃ", "chi" to "ち", "chu" to "ちゅ", "che" to "ちぇ", "cho" to "ちょ",
        "tya" to "ちゃ", "tyi" to "ちぃ", "tyu" to "ちゅ", "tye" to "ちぇ", "tyo" to "ちょ",
        "cya" to "ちゃ", "cyi" to "ちぃ", "cyu" to "ちゅ", "cye" to "ちぇ", "cyo" to "ちょ",
        "tsu" to "つ",
        "dya" to "ぢゃ", "dyi" to "ぢぃ", "dyu" to "ぢゅ", "dye" to "ぢぇ", "dyo" to "ぢょ",
        "tha" to "てゃ", "thi" to "てぃ", "thu" to "てゅ", "the" to "てぇ", "tho" to "てょ",
        "dha" to "でゃ", "dhi" to "でぃ", "dhu" to "でゅ", "dhe" to "でぇ", "dho" to "でょ",
        "nya" to "にゃ", "nyi" to "にぃ", "nyu" to "にゅ", "nye" to "にぇ", "nyo" to "にょ",
        "hya" to "ひゃ", "hyi" to "ひぃ", "hyu" to "ひゅ", "hye" to "ひぇ", "hyo" to "ひょ",
        "bya" to "びゃ", "byi" to "びぃ", "byu" to "びゅ", "bye" to "びぇ", "byo" to "びょ",
        "pya" to "ぴゃ", "pyi" to "ぴぃ", "pyu" to "ぴゅ", "pye" to "ぴぇ", "pyo" to "ぴょ",
        "mya" to "みゃ", "myi" to "みぃ", "myu" to "みゅ", "mye" to "みぇ", "myo" to "みょ",
        "rya" to "りゃ", "ryi" to "りぃ", "ryu" to "りゅ", "rye" to "りぇ", "ryo" to "りょ",
        "xtu" to "っ", "ltu" to "っ",
        "xya" to "ゃ", "xyu" to "ゅ", "xyo" to "ょ",
        "lya" to "ゃ", "lyu" to "ゅ", "lyo" to "ょ",
        "xwa" to "ゎ", "lwa" to "ゎ",
        "wha" to "うぁ", "whi" to "うぃ", "whu" to "う", "whe" to "うぇ", "who" to "うぉ",
        "tsa" to "つぁ", "tsi" to "つぃ", "tse" to "つぇ", "tso" to "つぉ",
        "twu" to "とぅ", "dwu" to "どぅ",
        "xka" to "ヵ", "lka" to "ヵ", "xke" to "ヶ", "lke" to "ヶ",
        "fya" to "ふゃ", "fyu" to "ふゅ", "fyo" to "ふょ",
        // 2文字
        "ka" to "か", "ki" to "き", "ku" to "く", "ke" to "け", "ko" to "こ",
        "ca" to "か", "ci" to "し", "cu" to "く", "ce" to "せ", "co" to "こ",
        "qa" to "くぁ", "qi" to "くぃ", "qu" to "く", "qe" to "くぇ", "qo" to "くぉ",
        "ga" to "が", "gi" to "ぎ", "gu" to "ぐ", "ge" to "げ", "go" to "ご",
        "sa" to "さ", "si" to "し", "su" to "す", "se" to "せ", "so" to "そ",
        "za" to "ざ", "zi" to "じ", "zu" to "ず", "ze" to "ぜ", "zo" to "ぞ",
        "ja" to "じゃ", "ji" to "じ", "ju" to "じゅ", "je" to "じぇ", "jo" to "じょ",
        "ta" to "た", "ti" to "ち", "tu" to "つ", "te" to "て", "to" to "と",
        "da" to "だ", "di" to "ぢ", "du" to "づ", "de" to "で", "do" to "ど",
        "na" to "な", "ni" to "に", "nu" to "ぬ", "ne" to "ね", "no" to "の",
        "ha" to "は", "hi" to "ひ", "hu" to "ふ", "he" to "へ", "ho" to "ほ",
        "fu" to "ふ", "fa" to "ふぁ", "fi" to "ふぃ", "fe" to "ふぇ", "fo" to "ふぉ",
        "ba" to "ば", "bi" to "び", "bu" to "ぶ", "be" to "べ", "bo" to "ぼ",
        "pa" to "ぱ", "pi" to "ぴ", "pu" to "ぷ", "pe" to "ぺ", "po" to "ぽ",
        "ma" to "ま", "mi" to "み", "mu" to "む", "me" to "め", "mo" to "も",
        "ya" to "や", "yu" to "ゆ", "yo" to "よ",
        "ra" to "ら", "ri" to "り", "ru" to "る", "re" to "れ", "ro" to "ろ",
        "wa" to "わ", "wi" to "うぃ", "we" to "うぇ", "wo" to "を",
        "va" to "ゔぁ", "vi" to "ゔぃ", "vu" to "ゔ", "ve" to "ゔぇ", "vo" to "ゔぉ",
        "xa" to "ぁ", "xi" to "ぃ", "xu" to "ぅ", "xe" to "ぇ", "xo" to "ぉ",
        "la" to "ぁ", "li" to "ぃ", "lu" to "ぅ", "le" to "ぇ", "lo" to "ぉ",
        "nn" to "ん", "n'" to "ん", "xn" to "ん",
        // 1文字
        "a" to "あ", "i" to "い", "u" to "う", "e" to "え", "o" to "お",
        "-" to "ー", "," to "、", "." to "。",
    )

    private val vowels = setOf('a', 'i', 'u', 'e', 'o', 'y')

    /**
     * QWERTY キーボード上の隣接キーマップ（ローマ字 Typo 吸収用）。
     */
    private val qwertyNeighbors: Map<Char, String> = mapOf(
        'q' to "wa", 'w' to "qesa", 'e' to "wrds", 'r' to "etfd", 't' to "rygf",
        'y' to "tuhg", 'u' to "yijh", 'i' to "uokj", 'o' to "iplk", 'p' to "ol",
        'a' to "qwsz", 's' to "awedxz", 'd' to "serfcx", 'f' to "drtgvc",
        'g' to "ftyhbv", 'h' to "gyujnb", 'j' to "huikmn", 'k' to "jiolm", 'l' to "kop",
        'z' to "asx", 'x' to "zsdc", 'c' to "xdfv", 'v' to "cfgb",
        'b' to "vghn", 'n' to "bhjm", 'm' to "njk",
    )

    data class Result(
        val confirmedKana: String,
        val pendingRomaji: String,
    )

    /**
     * ローマ字列を「確定済みひらがな + 未確定ローマ字バッファ」へ変換する。
     */
    fun convert(input: String, flushTrailingN: Boolean = false): Result {
        val lower = input.lowercase()
        val out = StringBuilder()
        var i = 0
        while (i < lower.length) {
            val ch = lower[i]
            // 既にひらがな・記号ならそのまま通す
            if (ch !in 'a'..'z' && ch != '-' && ch != ',' && ch != '.' && ch != '\'') {
                out.append(ch)
                i++
                continue
            }

            // 促音（同じ子音の連続: 例 "tt", "kk", ただし "nn" は除く）
            if (i + 1 < lower.length && ch == lower[i + 1] && ch in 'a'..'z' && ch !in vowels && ch != 'n') {
                out.append('っ')
                i++
                continue
            }

            // "tch" は「っち」（例: matcha）。
            if (lower.startsWith("tch", i)) {
                out.append('っ')
                i++
                continue
            }
            if (lower.substring(i) == "tc") return Result(out.toString(), "tc")

            // 最長一致（4 -> 1文字）
            var matched = false
            for (len in 4 downTo 1) {
                if (i + len <= lower.length) {
                    val sub = lower.substring(i, i + len)
                    val kana = romajiTable[sub]
                    if (kana != null) {
                        out.append(kana)
                        i += len
                        matched = true
                        break
                    }
                }
            }
            if (matched) continue

            // "n" + 非母音（'n', 'y', 母音以外）は即座に "ん"
            if (ch == 'n') {
                if (i + 1 < lower.length) {
                    val next = lower[i + 1]
                    if (next !in vowels && next != 'n' && next != '\'') {
                        out.append('ん')
                        i++
                        continue
                    }
                } else if (flushTrailingN) {
                    out.append('ん')
                    i++
                    continue
                }
            }

            // まだ有効なプレフィックスなら未確定バッファとして残す
            val remaining = lower.substring(i)
            if (remaining.length <= 3 && isRomajiPrefix(remaining)) {
                return Result(out.toString(), remaining)
            }

            // 変換不能な文字はそのまま残して次へ進む
            out.append(ch)
            i++
        }
        return Result(out.toString(), "")
    }

    /** 読みから末尾を消したあとに残るローマ字。対応が取れないときは空。 */
    fun prefixFor(rawRomaji: String, kana: String): String =
        (rawRomaji.length downTo 1).map(rawRomaji::take)
            .firstOrNull { convert(it) == Result(kana, "") }.orEmpty()

    /** [rawRomaji] をかなにすると [kana] + [pending] になるか。 */
    fun matches(rawRomaji: String, kana: String, pending: String): Boolean =
        convert(rawRomaji) == Result(kana, pending)

    /**
     * ローマ字入力時の Typo（隣接文字転置・重複打鍵・1文字隣接ミス）から
     * あり得るひらがな読みのバリエーションを生成する。
     */
    fun generateFuzzyReadings(rawRomaji: String, maxVariants: Int = 16): List<String> {
        val lower = rawRomaji.lowercase().trim()
        if (lower.length < 3 || lower.length > 24 || !lower.all { it in 'a'..'z' || it == '-' }) {
            return emptyList()
        }

        val base = convert(lower, flushTrailingN = true)
        val baseReading = if (base.pendingRomaji.isEmpty()) base.confirmedKana else ""
        val variants = LinkedHashSet<String>()

        fun tryAdd(candidateRomaji: String) {
            if (variants.size >= maxVariants) return
            val res = convert(candidateRomaji, flushTrailingN = true)
            if (res.pendingRomaji.isEmpty() && res.confirmedKana.isNotEmpty() &&
                res.confirmedKana != baseReading &&
                res.confirmedKana.all { it in '\u3041'..'\u3096' || it == 'ー' }
            ) {
                variants.add(res.confirmedKana)
            }
        }

        // 1. 隣接2文字の転置（例: arigaotu -> arigatou, ohayuo -> ohayou）
        val chars = lower.toCharArray()
        for (i in 0 until chars.size - 1) {
            if (chars[i] == chars[i + 1]) continue
            val swapped = chars.copyOf()
            swapped[i] = chars[i + 1]
            swapped[i + 1] = chars[i]
            tryAdd(String(swapped))
        }

        // 2. 重複文字の1文字削除（例: konnnitiha -> konnitiha, aarigatou -> arigatou）
        for (i in 0 until chars.size - 1) {
            if (chars[i] == chars[i + 1]) {
                tryAdd(lower.removeRange(i, i + 1))
            }
        }

        // 3. 1文字削除（余計な隣接キー巻き込み打鍵の除去）
        if (lower.length >= 4) {
            for (i in lower.indices) {
                tryAdd(lower.removeRange(i, i + 1))
            }
        }

        // 4. 1文字を QWERTY 隣接キーに置換（未確定ローマ字が残っている場合や短い入力に有効）
        if (lower.length <= 12) {
            for (i in lower.indices) {
                val neighbors = qwertyNeighbors[lower[i]] ?: continue
                for (nCh in neighbors) {
                    val replaced = chars.copyOf()
                    replaced[i] = nCh
                    tryAdd(String(replaced))
                }
            }
        }

        return variants.toList()
    }

    private fun isRomajiPrefix(prefix: String): Boolean {
        return romajiTable.keys.any { it.startsWith(prefix) }
    }
}
