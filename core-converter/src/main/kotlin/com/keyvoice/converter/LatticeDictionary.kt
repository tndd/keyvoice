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
 * 22万語をオブジェクトにすると起動とメモリが重いので、読み順に並んだバイト列を二分探索して引く。
 */
internal class LatticeDictionary private constructor(
    private val connections: ShortArray,
    private val leftSize: Int,
    val nounRightId: Int,
    val nounLeftId: Int,
    private val data: ByteBuffer,
    private val size: Int,
) {
    private val bodyStart = 4 + (size + 1) * 4

    /** 右ID [rightId] の語の後ろに、左ID [leftId] の語を置くコスト。 */
    fun connection(rightId: Int, leftId: Int): Int =
        if (size == 0) EMPTY_CONNECTION else connections[rightId * leftSize + leftId].toInt()

    /** [start] から始まる語を、短い順に終了位置つきで返す。 */
    fun prefixSearch(text: String, start: Int): List<Pair<Int, List<LatticeWord>>> {
        val result = ArrayList<Pair<Int, List<LatticeWord>>>()
        var low = 0
        var high = size
        var depth = 0
        while (start + depth < text.length) {
            val char = text[start + depth].code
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

    private fun offset(index: Int) = bodyStart + data.getInt(4 + index * 4)

    private fun readingLength(index: Int) = data.get(offset(index)).toInt() and 0xff

    /** [depth] 文字目が [char] 以上になる最初の読み。[depth] より短い読みは手前に並ぶ。 */
    private fun lowerBound(from: Int, to: Int, depth: Int, char: Int): Int {
        var low = from
        var high = to
        while (low < high) {
            val mid = (low + high) ushr 1
            val current = if (readingLength(mid) <= depth) -1 else data.getChar(offset(mid) + 1 + depth * 2).code
            if (current < char) low = mid + 1 else high = mid
        }
        return low
    }

    private fun wordsAt(index: Int): List<LatticeWord> {
        var position = offset(index) + 1 + readingLength(index) * 2
        val count = data.get(position++).toInt() and 0xff
        return List(count) {
            val length = data.get(position++).toInt() and 0xff
            val surface = String(data.array(), position, length, Charsets.UTF_8)
            position += length
            val cost = data.getChar(position + 4).code
            val word = LatticeWord(
                surface,
                leftId = data.getChar(position).code,
                rightId = data.getChar(position + 2).code,
                cost = cost and 0x7fff,
                attached = cost and 0x8000 != 0,
            )
            position += 6
            word
        }
    }

    companion object {
        /** 文頭・文末の ID。 */
        const val BOUNDARY_ID = 0

        /** 接続表がない辞書では、区切りごとに同じコストを足して語数の少ない分け方を選ぶ。 */
        private const val EMPTY_CONNECTION = 720

        val EMPTY = LatticeDictionary(ShortArray(0), 0, 0, 0, ByteBuffer.wrap(ByteArray(8)), 0)

        val bundled: LatticeDictionary by lazy {
            val matrix = ByteBuffer.wrap(resource("dict/connection.bin"))
            val rightSize = matrix.int
            val leftSize = matrix.int
            val nounRightId = matrix.int
            val nounLeftId = matrix.int
            val connections = ShortArray(rightSize * leftSize)
            matrix.asShortBuffer().get(connections)
            val data = ByteBuffer.wrap(resource("dict/lattice.bin"))
            LatticeDictionary(connections, leftSize, nounRightId, nounLeftId, data, data.getInt(0))
        }

        private fun resource(name: String): ByteArray =
            requireNotNull(LatticeDictionary::class.java.classLoader?.getResourceAsStream(name)) { "$name がありません" }
                .use { it.readBytes() }
    }
}
