package com.keyvoice.converter

import java.util.PriorityQueue

/** 文全体の読み方1つ。[cost] は文頭から文末までの単語コストと接続コストの合計で、小さいほど自然。 */
internal class LatticePath(val reading: String, val cost: Int, private val nodes: List<LatticeSearch.Node>) {
    val text: String = nodes.joinToString("") { it.word.surface }
    val words: List<LatticeWord> get() = nodes.map { it.word }
    val unknownChars: Int = nodes.count { it.unknown }
    val isSingleWord: Boolean get() = nodes.size == 1

    /** 助動詞や接続助詞を前の語とまとめた区切り（行き|まし|た → 行きました）。 */
    val segments: List<Pair<String, String>> by lazy {
        val result = ArrayList<Pair<String, String>>()
        for (node in nodes) {
            val kana = reading.substring(node.start, node.end)
            if (node.word.attached && result.isNotEmpty()) {
                val head = result.removeAt(result.lastIndex)
                result.add(head.first + kana to head.second + node.word.surface)
            } else {
                result.add(kana to node.word.surface)
            }
        }
        result
    }
}

/**
 * 単語ラティスの N-best 探索。
 *
 * 前向きの Viterbi で各語までの最小コストを求め、それを正確な見積もりとして文末から A* でたどる。
 * 途中で候補を捨てないので、返す順番はコストの小さい順になる（Mozc と同じ方式）。
 */
internal class LatticeSearch(
    private val lattice: LatticeDictionary,
    private val wordsFrom: (start: Int) -> Map<Int, List<LatticeWord>>,
) {
    class Node(val word: LatticeWord, val start: Int, val end: Int, val unknown: Boolean) {
        /** 文頭からこの語の終わりまでの最小コスト。 */
        var forward = 0
    }

    private class Partial(val node: Node, val next: Partial?, val backward: Int) {
        val total = node.forward + backward
    }

    fun search(reading: String, nBest: Int): List<LatticePath> {
        val n = reading.length
        val endsAt = Array(n + 1) { ArrayList<Node>() }
        for (start in 0 until n) {
            if (start > 0 && endsAt[start].isEmpty()) continue
            // 同じ右IDの語は、いちばん安いものだけが次の語の最小コストに効く。
            val previous = HashMap<Int, Int>()
            if (start == 0) previous[LatticeDictionary.BOUNDARY_ID] = 0
            for (node in endsAt[start]) previous.merge(node.word.rightId, node.forward, ::minOf)
            val rightIds = previous.keys.toIntArray()
            val costs = IntArray(rightIds.size) { previous.getValue(rightIds[it]) }
            val entry = HashMap<Int, Int>()

            fun add(word: LatticeWord, end: Int, unknown: Boolean) {
                val before = entry.getOrPut(word.leftId) {
                    var best = Int.MAX_VALUE
                    for (i in rightIds.indices) best = minOf(best, costs[i] + lattice.connection(rightIds[i], word.leftId))
                    best
                }
                endsAt[end].add(Node(word, start, end, unknown).apply { forward = before + word.cost })
            }
            for ((end, words) in wordsFrom(start)) for (word in words) add(word, end, unknown = false)
            add(LatticeWord(reading[start].toString(), lattice.nounLeftId, lattice.nounRightId, UNKNOWN_COST), start + 1, unknown = true)
        }

        val queue = PriorityQueue<Partial>(compareBy { it.total })
        for (node in endsAt[n]) {
            queue.add(Partial(node, null, lattice.connection(node.word.rightId, LatticeDictionary.BOUNDARY_ID)))
        }
        val results = LinkedHashMap<String, LatticePath>()
        var steps = 0
        while (queue.isNotEmpty() && results.size < nBest && steps++ < MAX_STEPS) {
            val head = queue.poll()
            if (head.node.start == 0) {
                val path = LatticePath(reading, head.total, generateSequence(head) { it.next }.map { it.node }.toList())
                results.putIfAbsent(path.text, path)
                continue
            }
            val backward = head.backward + head.node.word.cost
            for (node in endsAt[head.node.start]) {
                queue.add(Partial(node, head, backward + lattice.connection(node.word.rightId, head.node.word.leftId)))
            }
        }
        return results.values.toList()
    }

    private companion object {
        /** 辞書にない1文字を通すコスト。 */
        const val UNKNOWN_COST = 15000
        const val MAX_STEPS = 400
    }
}
