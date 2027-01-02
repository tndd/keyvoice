package com.keyvoice.converter

import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.PriorityQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 簡易品詞クラス（Viterbi の接続コスト計算に使用）。
 */
enum class PosTag(val code: String) {
    NOUN("N"),
    VERB("V"),
    VERB_STEM("VS"),
    ADJ("A"),
    ADVERB("D"),
    PARTICLE("P"),
    AUX("X"),
    SUFFIX("S"),
    PREFIX("R"),
    OTHER("O");

    companion object {
        fun fromCode(code: String?): PosTag = when (code?.trim()) {
            "N" -> NOUN
            "V" -> VERB
            "VS" -> VERB_STEM
            "A" -> ADJ
            "D" -> ADVERB
            "P" -> PARTICLE
            "X" -> AUX
            "S" -> SUFFIX
            "R" -> PREFIX
            else -> OTHER
        }
    }
}

/**
 * 辞書エントリ。
 */
data class DictEntry(
    val reading: String,
    val surface: String,
    val cost: Int,
    val pos: PosTag = PosTag.OTHER,
)

/**
 * Pure Kotlin による高速 Trie 辞書 + 基底かな（濁点/小書き無視）インデックス + ユーザー学習辞書。
 */
class TrieDictionary {

    internal class TrieNode {
        val children = HashMap<Char, TrieNode>(4)
        var entries: MutableList<DictEntry>? = null

        /** この先にある語の最小コスト。予測の探索順に使う。 */
        var bestCost = Int.MAX_VALUE / 2
    }

    internal val root = TrieNode()

    /** 文節変換に使う Mozc の辞書と接続コスト表。自前の語彙だけを入れた辞書では空。 */
    internal var lattice: LatticeDictionary = LatticeDictionary.EMPTY

    /** 基底かな（濁点・半濁点・小書き除去） -> 元の読み集合 */
    private val baseKanaIndex = HashMap<String, MutableSet<String>>(16384)

    private val added = mutableSetOf<Pair<String, String>>()
    private val reverse = ConcurrentHashMap<String, MutableList<String>>()

    /** ユーザー学習データ: (reading, surface) -> 学習回数。音声の候補作りなど別スレッドからも読む。 */
    private val userHistory = ConcurrentHashMap<Pair<String, String>, Int>()

    /** 候補から消した語: (reading, surface)。同梱の辞書の語も、ここに入れて出さないようにする。 */
    private val hidden: MutableSet<Pair<String, String>> = ConcurrentHashMap.newKeySet()

    var entryCount: Int = 0
        private set

    fun insert(reading: String, surface: String, cost: Int, pos: PosTag = PosTag.OTHER) {
        if (reading.isEmpty() || surface.isEmpty()) return
        var node = root
        for (ch in reading) {
            node.bestCost = minOf(node.bestCost, cost)
            node = node.children.getOrPut(ch) { TrieNode() }
        }
        node.bestCost = minOf(node.bestCost, cost)
        val list = node.entries ?: ArrayList<DictEntry>(2).also { node.entries = it }
        // 同一表記があれば低コストで更新
        val existingIdx = list.indexOfFirst { it.surface == surface }
        if (existingIdx >= 0) {
            if (cost < list[existingIdx].cost) {
                list[existingIdx] = DictEntry(reading, surface, cost, pos)
            }
        } else {
            list.add(DictEntry(reading, surface, cost, pos))
            reverse.getOrPut(surface) { CopyOnWriteArrayList() }.add(reading)
            entryCount++
        }
        list.sortBy { it.cost }

        val base = KanaUtils.toBaseKana(reading)
        baseKanaIndex.getOrPut(base) { LinkedHashSet(2) }.add(reading)
    }

    fun loadFromTsv(inputStream: InputStream) {
        BufferedReader(InputStreamReader(inputStream, StandardCharsets.UTF_8)).use { reader ->
            reader.lineSequence().forEach { line ->
                if (line.isBlank() || line.startsWith("#")) return@forEach
                val parts = line.split('\t')
                if (parts.size >= 3) {
                    val reading = parts[0]
                    val surface = parts[1]
                    val cost = parts[2].toIntOrNull() ?: 6000
                    val pos = if (parts.size >= 4) PosTag.fromCode(parts[3]) else PosTag.OTHER
                    insert(reading, surface, cost, pos)
                }
            }
        }
    }

    /**
     * 登録済み全エントリを列挙する（スワイプデコーダとの辞書共有用）。
     */
    fun allEntries(): List<DictEntry> {
        val result = ArrayList<DictEntry>(entryCount.coerceAtLeast(16))
        val stack = ArrayDeque<TrieNode>()
        stack.addLast(root)
        while (stack.isNotEmpty()) {
            val cur = stack.removeLast()
            cur.entries?.let { result.addAll(it) }
            for (child in cur.children.values) {
                stack.addLast(child)
            }
        }
        return result
    }

    /**
     * 完全一致エントリを取得（コスト昇順）。
     */
    fun exactMatch(reading: String): List<DictEntry> {
        var node = root
        for (ch in reading) {
            node = node.children[ch] ?: return emptyList()
        }
        return node.entries ?: emptyList()
    }

    /**
     * 指定開始位置から辞書に一致するすべてのプレフィックスとエントリを返す（Viterbiラティス用）。
     */
    fun commonPrefixSearch(text: String, startIndex: Int): List<Pair<Int, List<DictEntry>>> {
        val result = ArrayList<Pair<Int, List<DictEntry>>>()
        var node = root
        for (i in startIndex until text.length) {
            node = node.children[text[i]] ?: break
            val entries = node.entries
            if (!entries.isNullOrEmpty()) {
                result.add((i + 1) to entries)
            }
        }
        return result
    }

    /**
     * 前方一致による予測変換候補を返す。
     */
    fun predictPrefix(prefix: String, limit: Int = 12): List<DictEntry> {
        if (prefix.isEmpty()) return emptyList()
        var node = root
        for (ch in prefix) {
            node = node.children[ch] ?: return emptyList()
        }

        // よく使う語がある枝から先にたどる。短い順に見ると、長いがよく使う語が見つかる前に打ち切られる。
        fun estimate(node: TrieNode, missing: Int) = node.bestCost + missing * PREDICT_LENGTH_COST
        val queue = PriorityQueue<Triple<Int, TrieNode, Int>>(compareBy { it.first })
        queue.add(Triple(estimate(node, 0), node, 0))
        val collected = ArrayList<DictEntry>()
        var visited = 0
        while (queue.isNotEmpty() && visited++ < PREDICT_VISITS) {
            val (_, current, missing) = queue.poll()
            // 各ノードからは上位2件だけ拾って多様性を確保
            current.entries?.let { collected += if (current === node) it else it.take(2) }
            for (child in current.children.values) queue.add(Triple(estimate(child, missing + 1), child, missing + 1))
        }
        // 学習した語は、枝のコストに関わらず必ず比べる。
        for ((key, _) in userHistory) {
            if (key.first.startsWith(prefix)) exactMatch(key.first).firstOrNull { it.surface == key.second }?.let(collected::add)
        }

        return collected
            .sortedBy { entry ->
                val boost = userBoost(entry.reading, entry.surface)
                // 選んだことのある語は、長さで不利にしない。
                val lengthPenalty = if (boost > 0) 0 else (entry.reading.length - prefix.length) * PREDICT_LENGTH_COST
                entry.cost + lengthPenalty - boost
            }
            .distinctBy { it.surface }
            .take(limit)
    }

    /**
     * 基底かな（濁点・半濁点・小書き無視）に一致する読み一覧を返す。
     */
    fun findReadingsByBaseKana(baseKana: String): Set<String> {
        return baseKanaIndex[baseKana] ?: emptySet()
    }

    /**
     * ユーザーが明示的に確定した変換を学習する。別スレッドの変換中に語を増減させないよう、変換と同じロックを取る。
     */
    @Synchronized
    fun recordSelection(reading: String, surface: String) {
        if (reading.isEmpty() || surface.isEmpty()) return
        val key = reading to surface
        // 消した語でも、自分で選び直すか登録したら、また使う。
        hidden.remove(key)
        val count = (userHistory[key] ?: 0) + 1
        userHistory[key] = count
        if (exactMatch(reading).none { it.surface == surface }) {
            added.add(key)
            insert(reading, surface, 3000, PosTag.NOUN)
        }
    }

    fun userBoost(reading: String, surface: String): Int {
        val count = userHistory[reading to surface] ?: return 0
        return minOf(2600, 1200 + count * 300)
    }

    /** 同梱の辞書になく、学習や登録で加えた語か。 */
    fun isAdded(reading: String, surface: String) = (reading to surface) in added

    val hasHidden: Boolean get() = hidden.isNotEmpty()

    fun isHidden(reading: String, surface: String) = (reading to surface) in hidden

    /** 学習を消し、今後の候補にも出さない。 */
    @Synchronized
    fun hide(reading: String, surface: String) {
        forget(reading, surface)
        hidden.add(reading to surface)
    }

    fun unhide(reading: String, surface: String) {
        hidden.remove(reading to surface)
    }

    fun exportHidden(): List<Pair<String, String>> = hidden.toList()

    fun importHidden(items: List<Pair<String, String>>) {
        hidden.addAll(items)
    }

    fun readings(surface: String): List<String> = reverse[surface].orEmpty()

    @Synchronized
    fun undoLearning(reading: String, surface: String) {
        val key = reading to surface
        val count = userHistory[key] ?: return
        if (count <= 1) forget(reading, surface) else userHistory[key] = count - 1
    }

    @Synchronized
    fun forget(reading: String, surface: String) {
        val pair = reading to surface
        userHistory.remove(pair)
        if (!added.remove(pair)) return
        var node = root
        for (ch in reading) node = node.children[ch] ?: return
        node.entries?.removeAll { it.surface == surface }
        reverse[surface]?.remove(reading)
        if (node.entries.isNullOrEmpty()) baseKanaIndex[KanaUtils.toBaseKana(reading)]?.remove(reading)
        entryCount--
    }

    fun exportUserHistory(): List<Triple<String, String, Int>> {
        return userHistory.entries.map { (k, v) -> Triple(k.first, k.second, v) }
    }

    @Synchronized
    fun importUserHistory(items: List<Triple<String, String, Int>>) {
        for ((reading, surface, count) in items) {
            if (count > 0) {
                userHistory[reading to surface] = count
                if (exactMatch(reading).none { it.surface == surface }) {
                    added.add(reading to surface)
                    insert(reading, surface, 3000, PosTag.NOUN)
                }
            }
        }
    }

    companion object {
        private const val PREDICT_VISITS = 250
        private const val PREDICT_LENGTH_COST = 350

        fun loadBundled(): TrieDictionary {
            val dict = TrieDictionary()
            val stream = TrieDictionary::class.java.classLoader
                ?.getResourceAsStream("dict/base_dict.tsv")
            if (stream != null) {
                dict.loadFromTsv(stream)
                dict.lattice = LatticeDictionary.bundled
            }
            return dict
        }
    }
}
