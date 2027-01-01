package com.keyvoice.converter

import java.nio.ByteBuffer

/** ラティス上の1語。[leftId] と [rightId] は接続コスト表の添字。 */
internal data class LatticeWord(
    val surface: String,
    val leftId: Int,
    val rightId: Int,
    val cost: Int,
    /** 助動詞・接尾辞・接続助詞のように、前の語とまとめて1区切りにする語。 */
    val attached: Boolean = false,
)

/**
 * 文節変換用の辞書と単語間の接続コスト表（Mozc OSS）。形式は scripts/build_lattice_dict.py を参照。
 * 120万語をオブジェクトにすると起動とメモリが重いので、読み順に並んだバイト列を二分探索して引く。
 */
internal class LatticeDictionary private constructor(
    private val connections: ShortArray,
    private val leftSize: Int,
    val nounRightId: Int,
    val nounLeftId: Int,
    private val numberLeftIds: IntRange,
    private val data: ByteBuffer,
    private val size: Int,
) {
    private val pairCount = data.getInt(4)
    private val symbolCount = data.getInt(8)
    private val pairStart = HEADER_BYTES
    private val offsetStart = pairStart + (pairCount + symbolCount) * 4
    private val bodyStart = offsetStart + (size + 1) * 4

    /** 句読点・括弧・数字など、打ったまま通す文字。 */
    private val symbols: Map<Char, LatticeWord> = (0 until symbolCount).associate {
        val position = pairStart + (pairCount + it) * 4
        val char = data.getChar(position)
        char to word(char.toString(), data.getChar(position + 2).code, 0)
    }

    /** 右ID [rightId] の語の後ろに、左ID [leftId] の語を置くコスト。 */
    fun connection(rightId: Int, leftId: Int): Int =
        if (size == 0) EMPTY_CONNECTION else connections[rightId * leftSize + leftId].toInt()

    /** 数詞（二千・五）か、数詞で始まる語（五年）。 */
    fun isNumber(word: LatticeWord): Boolean = word.leftId in numberLeftIds

    /** 数詞の品詞を持つ語を作る。末尾が千・百などでも、助数詞へのつながりは一般の漢数字で近似する。 */
    fun number(surface: String, cost: Int): LatticeWord? = numberWord?.copy(surface = surface, cost = cost)

    private val numberWord by lazy { words("に").firstOrNull { it.surface == "二" && isNumber(it) } }

    /** [start] から始まる語を、短い順に終了位置つきで返す。 */
    fun prefixSearch(text: String, start: Int): List<Pair<Int, List<LatticeWord>>> {
        symbols[text.getOrNull(start)]?.let { return listOf(start + 1 to listOf(it)) }
        val result = ArrayList<Pair<Int, List<LatticeWord>>>()
        var low = 0
        var high = size
        var depth = 0
        while (start + depth < text.length) {
            val code = text[start + depth].code
            if (code !in 0x3000..0x30ff) break
            val char = code and 0xff
            low = lowerBound(low, high, depth, char)
            high = lowerBound(low, high, depth, char + 1)
            if (low == high) break
            depth++
            // 同じ前置きの中では、そこで終わる読みが先頭に来る。
            if (readingLength(low) == depth) result.add(start + depth to wordsAt(low))
        }
        return result
    }

    fun words(reading: String): List<LatticeWord> =
        prefixSearch(reading, 0).lastOrNull()?.takeIf { it.first == reading.length }?.second.orEmpty()

    private fun offset(index: Int) = bodyStart + data.getInt(offsetStart + index * 4)

    private fun readingLength(index: Int) = data.get(offset(index)).toInt() and 0xff

    /** [depth] 文字目が [char] 以上になる最初の読み。[depth] より短い読みは手前に並ぶ。 */
    private fun lowerBound(from: Int, to: Int, depth: Int, char: Int): Int {
        var low = from
        var high = to
        while (low < high) {
            val mid = (low + high) ushr 1
            val current = if (readingLength(mid) <= depth) -1 else data.get(offset(mid) + 1 + depth).toInt() and 0xff
            if (current < char) low = mid + 1 else high = mid
        }
        return low
    }

    private fun wordsAt(index: Int): List<LatticeWord> {
        val start = offset(index) + 1
        val length = readingLength(index)
        val reading = String(CharArray(length) { (0x3000 or (data.get(start + it).toInt() and 0xff)).toChar() })
        var position = start + length
        val count = data.get(position++).toInt() and 0xff
        return List(count) {
            val size = data.get(position++).toInt() and 0xff
            val surface = when (size) {
                SAME_AS_READING -> reading
                KATAKANA -> KanaUtils.hiraganaToKatakana(reading)
                else -> String(CharArray(size) { data.getChar(position + it * 2) }).also { position += size * 2 }
            }
            word(surface, data.getChar(position).code, data.getChar(position + 2).code).also { position += 4 }
        }
    }

    private fun word(surface: String, pair: Int, cost: Int): LatticeWord {
        val position = pairStart + pair * 4
        return LatticeWord(
            surface,
            leftId = data.getChar(position).code,
            rightId = data.getChar(position + 2).code,
            cost = cost and 0x7fff,
            attached = cost and 0x8000 != 0,
        )
    }

    companion object {
        private const val HEADER_BYTES = 12
        private const val SAME_AS_READING = 0
        private const val KATAKANA = 255

        /** 文頭・文末の ID。 */
        const val BOUNDARY_ID = 0

        /** 接続表がない辞書では、区切りごとに同じコストを足して語数の少ない分け方を選ぶ。 */
        private const val EMPTY_CONNECTION = 720

        val EMPTY = LatticeDictionary(ShortArray(0), 0, 0, 0, IntRange.EMPTY, ByteBuffer.wrap(ByteArray(HEADER_BYTES + 4)), 0)

        val bundled: LatticeDictionary by lazy {
            val matrix = ByteBuffer.wrap(resource("dict/connection.dat"))
            val rightSize = matrix.int
            val leftSize = matrix.int
            val nounRightId = matrix.int
            val nounLeftId = matrix.int
            val numberLeftIds = matrix.int..matrix.int
            val connections = ShortArray(rightSize * leftSize)
            matrix.asShortBuffer().get(connections)
            val data = ByteBuffer.wrap(resource("dict/lattice.dat"))
            LatticeDictionary(connections, leftSize, nounRightId, nounLeftId, numberLeftIds, data, data.getInt(0))
        }

        private fun resource(name: String): ByteArray =
            requireNotNull(LatticeDictionary::class.java.classLoader?.getResourceAsStream(name)) { "$name がありません" }
                .use { it.readBytes() }
    }
}
