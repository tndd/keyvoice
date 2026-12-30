package com.keyvoice.converter

import java.io.BufferedReader
import java.io.InputStreamReader
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * スワイプ軌跡またはキー中心の 2D 座標。
 */
data class SwipePoint(val x: Float, val y: Float)

/**
 * QWERTY 英字キーボード向けスワイプ（グライドタイピング）デコーダ。
 * 開始・終了キー近傍フィルタ＋等間隔リサンプリングによる位置・形状・通過キー距離＋単語頻度でスコアリングする。
 */
class EnglishSwipeDecoder(
    wordsWithRank: List<Pair<String, Int>>,
) {
    private data class WordEntry(
        val word: String,
        val deduplicated: String,
        val rank: Int,
        val freqCost: Float,
    )

    private val entries: List<WordEntry>
    private val maxRank: Int

    init {
        val unique = linkedMapOf<String, Int>()
        for ((raw, rank) in wordsWithRank) {
            val w = raw.trim().lowercase()
            if (w.length < 2 || !w.all { it in 'a'..'z' }) continue
            val existing = unique[w]
            if (existing == null || rank < existing) {
                unique[w] = rank
            }
        }
        maxRank = unique.values.maxOrNull()?.coerceAtLeast(1) ?: 1
        entries = unique.entries.map { (word, rank) ->
            WordEntry(
                word = word,
                deduplicated = deduplicateConsecutive(word),
                rank = rank,
                freqCost = (rank.toFloat() / maxRank.toFloat()) * 0.28f,
            )
        }
    }

    /**
     * ユーザーのスワイプ軌跡から英単語候補をスコア順に返す。
     *
     * @param rawPath ユーザーのタッチ軌跡（ピクセルまたは正規化座標）
     * @param keyCenters 各英字キーの中心座標（rawPath と同じ座標系）。省略時は標準 10x3 QWERTY 座標を使用。
     * @param maxCandidates 返却する最大候補数
     */
    fun decode(
        rawPath: List<SwipePoint>,
        keyCenters: Map<Char, SwipePoint> = DEFAULT_KEY_CENTERS,
        maxCandidates: Int = 6,
    ): List<Candidate> {
        if (rawPath.size < 2 || entries.isEmpty()) return emptyList()

        val pitch = estimateKeyPitch(keyCenters)
        if (pitch <= 0.0001f) return emptyList()

        val start = rawPath.first()
        val end = rawPath.last()
        val pathLength = polylineLength(rawPath)
        if (pathLength < pitch * 0.35f) return emptyList()

        val userResampled = resample(rawPath, SAMPLE_COUNT)
        val userNormalized = normalizeShape(userResampled)

        // 開始キー・終了キー近傍で高速候補絞り込み
        var filtered = filterByEndpoints(start, end, keyCenters, pitch * 1.65f)
        if (filtered.size < 5) {
            filtered = filterByEndpoints(start, end, keyCenters, pitch * 2.4f)
        }
        if (filtered.isEmpty()) return emptyList()

        val scored = ArrayList<Pair<WordEntry, Float>>(filtered.size)
        for (entry in filtered) {
            val idealRaw = entry.deduplicated.mapNotNull { keyCenters[it] }
            if (idealRaw.isEmpty()) continue
            val idealLength = polylineLength(idealRaw)

            // 軌跡長と理想長の大きな乖離を軽くペナルティ
            val lengthRatioErr = if (idealLength < pitch * 0.2f) {
                (pathLength / pitch) * 0.35f
            } else {
                val ratio = pathLength / idealLength
                when {
                    ratio < 0.55f -> (0.55f - ratio) * 1.8f
                    ratio > 2.2f -> (ratio - 2.2f) * 0.5f
                    else -> 0f
                }
            }

            val startDist = dist(start, idealRaw.first()) / pitch
            val endDist = dist(end, idealRaw.last()) / pitch
            val endErr = (startDist + endDist) * 0.5f

            val idealResampled = resample(idealRaw, SAMPLE_COUNT)
            val locErr = meanDistance(userResampled, idealResampled) / pitch

            val idealNormalized = normalizeShape(idealResampled)
            val shapeErr = meanDistance(userNormalized, idealNormalized)

            val waypointErr = monotonicWaypointDistance(idealRaw, userResampled) / pitch

            val totalCost = (
                0.38f * locErr +
                    0.22f * shapeErr +
                    0.34f * waypointErr +
                    0.46f * endErr +
                    0.14f * lengthRatioErr +
                    entry.freqCost
                )
            scored.add(entry to totalCost)
        }

        scored.sortBy { it.second }
        return scored
            .take(maxCandidates)
            .map { (entry, cost) ->
                Candidate(
                    text = entry.word,
                    reading = SWIPE_READING_TAG,
                    score = (cost * 1000f).toInt(),
                    source = CandidateSource.CONVENTIONAL,
                )
            }
    }

    private fun filterByEndpoints(
        start: SwipePoint,
        end: SwipePoint,
        keyCenters: Map<Char, SwipePoint>,
        radius: Float,
    ): List<WordEntry> {
        val nearStart = HashSet<Char>()
        val nearEnd = HashSet<Char>()
        for ((ch, pt) in keyCenters) {
            if (dist(start, pt) <= radius) nearStart.add(ch)
            if (dist(end, pt) <= radius) nearEnd.add(ch)
        }
        if (nearStart.isEmpty() || nearEnd.isEmpty()) return emptyList()
        return entries.filter { it.word.first() in nearStart && it.word.last() in nearEnd }
    }

    companion object {
        const val SWIPE_READING_TAG = "__en_swipe__"
        private const val SAMPLE_COUNT = 28

        val DEFAULT_KEY_CENTERS: Map<Char, SwipePoint> = buildMap {
            val row1 = "qwertyuiop"
            val row2 = "asdfghjkl"
            val row3 = "zxcvbnm"
            row1.forEachIndexed { i, ch -> put(ch, SwipePoint((i + 0.5f) / 10f, 0.5f / 3f)) }
            row2.forEachIndexed { i, ch -> put(ch, SwipePoint((i + 1.0f) / 10f, 1.5f / 3f)) }
            row3.forEachIndexed { i, ch -> put(ch, SwipePoint((i + 1.8f) / 10f, 2.5f / 3f)) }
        }

        fun loadBundled(): EnglishSwipeDecoder {
            val stream = EnglishSwipeDecoder::class.java.getResourceAsStream("/dict/en_swipe_dict.tsv")
                ?: return EnglishSwipeDecoder(emptyList())
            val words = mutableListOf<Pair<String, Int>>()
            BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { reader ->
                reader.lineSequence().forEachIndexed { index, line ->
                    val trimmed = line.trim()
                    if (trimmed.isEmpty() || trimmed.startsWith("#")) return@forEachIndexed
                    val parts = trimmed.split('\t')
                    val word = parts[0]
                    val rank = parts.getOrNull(1)?.toIntOrNull() ?: (index + 1)
                    words.add(word to rank)
                }
            }
            return EnglishSwipeDecoder(words)
        }

        internal fun deduplicateConsecutive(word: String): String {
            if (word.length <= 1) return word
            val sb = StringBuilder(word.length)
            var prev = '\u0000'
            for (ch in word) {
                if (ch != prev) {
                    sb.append(ch)
                    prev = ch
                }
            }
            return sb.toString()
        }

        private fun estimateKeyPitch(keyCenters: Map<Char, SwipePoint>): Float {
            val q = keyCenters['q']
            val w = keyCenters['w']
            if (q != null && w != null) return dist(q, w).coerceAtLeast(0.01f)
            val a = keyCenters['a']
            val s = keyCenters['s']
            if (a != null && s != null) return dist(a, s).coerceAtLeast(0.01f)
            return 0.1f
        }

        private fun dist(a: SwipePoint, b: SwipePoint): Float = hypot(a.x - b.x, a.y - b.y)

        private fun polylineLength(points: List<SwipePoint>): Float {
            var total = 0f
            for (i in 1 until points.size) {
                total += dist(points[i - 1], points[i])
            }
            return total
        }

        internal fun resample(points: List<SwipePoint>, count: Int): List<SwipePoint> {
            if (points.isEmpty()) return emptyList()
            if (points.size == 1) return List(count) { points.first() }
            val totalLen = polylineLength(points)
            if (totalLen <= 0.0001f) return List(count) { points.first() }

            val step = totalLen / (count - 1)
            val out = ArrayList<SwipePoint>(count)
            out.add(points.first())

            var segIdx = 1
            var prev = points.first()
            var accumulated = 0f

            while (out.size < count && segIdx < points.size) {
                val curr = points[segIdx]
                val segLen = dist(prev, curr)
                if (accumulated + segLen >= step) {
                    val t = if (segLen > 0f) (step - accumulated) / segLen else 0f
                    val nx = prev.x + t * (curr.x - prev.x)
                    val ny = prev.y + t * (curr.y - prev.y)
                    val nextPt = SwipePoint(nx, ny)
                    out.add(nextPt)
                    prev = nextPt
                    accumulated = 0f
                } else {
                    accumulated += segLen
                    prev = curr
                    segIdx++
                }
            }
            while (out.size < count) {
                out.add(points.last())
            }
            return out
        }

        private fun normalizeShape(points: List<SwipePoint>): List<SwipePoint> {
            if (points.isEmpty()) return emptyList()
            var minX = Float.MAX_VALUE
            var maxX = -Float.MAX_VALUE
            var minY = Float.MAX_VALUE
            var maxY = -Float.MAX_VALUE
            var sumX = 0f
            var sumY = 0f
            for (p in points) {
                minX = min(minX, p.x)
                maxX = max(maxX, p.x)
                minY = min(minY, p.y)
                maxY = max(maxY, p.y)
                sumX += p.x
                sumY += p.y
            }
            val cx = sumX / points.size
            val cy = sumY / points.size
            val span = max(maxX - minX, maxY - minY).coerceAtLeast(0.0001f)
            return points.map { SwipePoint((it.x - cx) / span, (it.y - cy) / span) }
        }

        private fun meanDistance(a: List<SwipePoint>, b: List<SwipePoint>): Float {
            val n = min(a.size, b.size)
            if (n == 0) return Float.MAX_VALUE
            var sum = 0f
            for (i in 0 until n) {
                sum += dist(a[i], b[i])
            }
            return sum / n
        }

        /**
         * 単語の各文字がユーザー軌跡の順序に沿ってどれだけ近くを通過したかを測る。
         */
        private fun monotonicWaypointDistance(
            waypoints: List<SwipePoint>,
            userSampled: List<SwipePoint>,
        ): Float {
            if (waypoints.isEmpty() || userSampled.isEmpty()) return Float.MAX_VALUE
            var searchStart = 0
            var total = 0f
            val n = userSampled.size
            for (idx in waypoints.indices) {
                val wp = waypoints[idx]
                // 後ろの文字が残りの区間に収まるよう探索範囲を制限しつつ単調前進
                val remaining = waypoints.size - 1 - idx
                val searchEnd = (n - 1 - min(remaining, n - 1)).coerceAtLeast(searchStart)
                var bestDist = Float.MAX_VALUE
                var bestIdx = searchStart
                for (j in searchStart..searchEnd) {
                    val d = dist(wp, userSampled[j])
                    if (d < bestDist) {
                        bestDist = d
                        bestIdx = j
                    }
                }
                total += bestDist
                searchStart = bestIdx
            }
            return total / waypoints.size
        }
    }
}
