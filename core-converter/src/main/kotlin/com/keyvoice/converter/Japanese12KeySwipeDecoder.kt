package com.keyvoice.converter

import java.io.BufferedReader
import java.io.InputStreamReader
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * 12キー（あ〜わ の10キー）上で指を離さず行キーを連続でなぞる日本語スワイプ（グライド）デコーダ。
 * 3キー以上を通過した軌跡から開始/終了キー近傍で高速絞り込みし、2D軌跡形状・通過キー距離・辞書コストでスコアリングする。
 */
class Japanese12KeySwipeDecoder(
    entriesInput: List<DictEntry>,
) {
    private data class GlideEntry(
        val reading: String,
        val surface: String,
        val keySeq: IntArray,
        val dictCostNorm: Float,
    )

    private val entriesByEndpoints: Map<Int, List<GlideEntry>>

    init {
        // 同一 (keySeq, reading) は最もコストが低い表記を1件採用し、各 keySeq ごとに上位8件へ絞る
        val groupedBySeq = LinkedHashMap<String, MutableList<DictEntry>>()
        for (e in entriesInput) {
            if (e.reading.length < 3) continue
            val seq = encodeDeduplicatedKeySeq(e.reading) ?: continue
            if (seq.size < 3) continue
            val seqKey = seq.joinToString("")
            groupedBySeq.getOrPut(seqKey) { ArrayList(4) }.add(e)
        }

        val byEndpoints = HashMap<Int, MutableList<GlideEntry>>(128)
        for ((seqKey, list) in groupedBySeq) {
            val seqArr = IntArray(seqKey.length) { seqKey[it] - '0' }
            val topList = list
                .sortedBy { it.cost }
                .distinctBy { it.surface }
                .take(6)
            val endpointKey = seqArr.first() * 10 + seqArr.last()
            val bucket = byEndpoints.getOrPut(endpointKey) { ArrayList() }
            for (entry in topList) {
                bucket.add(
                    GlideEntry(
                        reading = entry.reading,
                        surface = entry.surface,
                        keySeq = seqArr,
                        dictCostNorm = (entry.cost.coerceIn(0, 10000) / 10000f) * 0.36f,
                    )
                )
            }
        }
        entriesByEndpoints = byEndpoints
    }

    /**
     * 12キー上のスワイプ軌跡から日本語候補をスコア順に返す。
     *
     * @param rawPath タッチ軌跡座標
     * @param keyCenters 10キー（0=あ .. 8=ら, 9=わ）の中心座標
     */
    fun decode(
        rawPath: List<SwipePoint>,
        keyCenters: Map<Int, SwipePoint> = DEFAULT_KEY_CENTERS,
        maxCandidates: Int = 8,
    ): List<Candidate> {
        if (rawPath.size < 2 || entriesByEndpoints.isEmpty()) return emptyList()

        val pitch = estimateKeyPitch(keyCenters)
        if (pitch <= 0.0001f) return emptyList()

        val pathLength = polylineLength(rawPath)
        if (pathLength < pitch * 0.9f) return emptyList()

        val start = rawPath.first()
        val end = rawPath.last()
        val userResampled = resample(rawPath, SAMPLE_COUNT)
        val userNormalized = normalizeShape(userResampled)

        // 開始キー・終了キー近傍のバケットだけを対象にする
        var pool = collectByEndpoints(start, end, keyCenters, pitch * 0.78f)
        if (pool.size < 4) {
            pool = collectByEndpoints(start, end, keyCenters, pitch * 1.35f)
        }
        if (pool.isEmpty()) return emptyList()

        val scored = ArrayList<Pair<GlideEntry, Float>>(pool.size)
        for (entry in pool) {
            val idealRaw = ArrayList<SwipePoint>(entry.keySeq.size)
            for (k in entry.keySeq) {
                val pt = keyCenters[k] ?: continue
                idealRaw.add(pt)
            }
            if (idealRaw.size < 3) continue
            val idealLength = polylineLength(idealRaw)
            if (idealLength <= 0.0001f) continue

            val ratio = pathLength / idealLength
            val lengthRatioErr = when {
                ratio < 0.62f -> (0.62f - ratio) * 1.9f
                ratio > 1.75f -> (ratio - 1.75f) * 0.75f
                else -> 0f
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
                    0.20f * shapeErr +
                    0.36f * waypointErr +
                    0.44f * endErr +
                    0.18f * lengthRatioErr +
                    entry.dictCostNorm
                )
            scored.add(entry to totalCost)
        }

        scored.sortBy { it.second }
        val result = ArrayList<Candidate>(maxCandidates)
        val seen = HashSet<String>()
        for ((entry, cost) in scored) {
            if (seen.add(entry.surface)) {
                result.add(
                    Candidate(
                        text = entry.surface,
                        reading = entry.reading,
                        score = (cost * 1000f).toInt(),
                        source = CandidateSource.CONVENTIONAL,
                    )
                )
                if (result.size >= maxCandidates) break
            }
        }
        return result
    }

    private fun collectByEndpoints(
        start: SwipePoint,
        end: SwipePoint,
        keyCenters: Map<Int, SwipePoint>,
        radius: Float,
    ): List<GlideEntry> {
        val nearStart = ArrayList<Int>(3)
        val nearEnd = ArrayList<Int>(3)
        for ((k, pt) in keyCenters) {
            if (dist(start, pt) <= radius) nearStart.add(k)
            if (dist(end, pt) <= radius) nearEnd.add(k)
        }
        if (nearStart.isEmpty() || nearEnd.isEmpty()) return emptyList()
        val out = ArrayList<GlideEntry>()
        for (s in nearStart) {
            for (e in nearEnd) {
                entriesByEndpoints[s * 10 + e]?.let { out.addAll(it) }
            }
        }
        return out
    }

    companion object {
        private const val SAMPLE_COUNT = 24

        /**
         * 12キー（中央3列×4行）の標準正規化座標。
         * 0:あ 1:か 2:さ / 3:た 4:な 5:は / 6:ま 7:や 8:ら / 9:わ
         */
        val DEFAULT_KEY_CENTERS: Map<Int, SwipePoint> = mapOf(
            0 to SwipePoint(0.5f / 3f, 0.5f / 4f),
            1 to SwipePoint(1.5f / 3f, 0.5f / 4f),
            2 to SwipePoint(2.5f / 3f, 0.5f / 4f),
            3 to SwipePoint(0.5f / 3f, 1.5f / 4f),
            4 to SwipePoint(1.5f / 3f, 1.5f / 4f),
            5 to SwipePoint(2.5f / 3f, 1.5f / 4f),
            6 to SwipePoint(0.5f / 3f, 2.5f / 4f),
            7 to SwipePoint(1.5f / 3f, 2.5f / 4f),
            8 to SwipePoint(2.5f / 3f, 2.5f / 4f),
            9 to SwipePoint(1.5f / 3f, 3.5f / 4f),
        )

        private val charToKeyIndex: Map<Char, Int> = buildMap {
            val groups = listOf(
                "あいうえおぁぃぅぇぉ",
                "かきくけこがぎぐげご",
                "さしすせそざじずぜぞ",
                "たちつてとだぢづでどっ",
                "なにぬねの",
                "はひふへほばびぶべぼぱぴぷぺぽ",
                "まみむめも",
                "やゆよゃゅょ",
                "らりるれろ",
                "わをんーゎ",
            )
            groups.forEachIndexed { idx, chars ->
                for (ch in chars) put(ch, idx)
            }
        }

        fun encodeDeduplicatedKeySeq(reading: String): List<Int>? {
            val out = ArrayList<Int>(reading.length)
            var prev = -1
            for (ch in reading) {
                val k = charToKeyIndex[ch] ?: return null
                if (k != prev) {
                    out.add(k)
                    prev = k
                }
            }
            return out
        }

        fun loadBundled(): Japanese12KeySwipeDecoder {
            val stream = Japanese12KeySwipeDecoder::class.java.classLoader
                ?.getResourceAsStream("dict/base_dict.tsv")
                ?: return Japanese12KeySwipeDecoder(emptyList())
            val entries = ArrayList<DictEntry>(36000)
            BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { reader ->
                reader.lineSequence().forEach { line ->
                    if (line.isBlank() || line.startsWith("#")) return@forEach
                    val parts = line.split('\t')
                    if (parts.size >= 3) {
                        val reading = parts[0]
                        val surface = parts[1]
                        val cost = parts[2].toIntOrNull() ?: 6000
                        entries.add(DictEntry(reading, surface, cost))
                    }
                }
            }
            return Japanese12KeySwipeDecoder(entries)
        }

        private fun estimateKeyPitch(keyCenters: Map<Int, SwipePoint>): Float {
            val k0 = keyCenters[0]
            val k1 = keyCenters[1]
            if (k0 != null && k1 != null) return dist(k0, k1).coerceAtLeast(0.01f)
            return 0.33f
        }

        private fun dist(a: SwipePoint, b: SwipePoint): Float = hypot(a.x - b.x, a.y - b.y)

        private fun polylineLength(points: List<SwipePoint>): Float {
            var total = 0f
            for (i in 1 until points.size) {
                total += dist(points[i - 1], points[i])
            }
            return total
        }

        private fun resample(points: List<SwipePoint>, count: Int): List<SwipePoint> {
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
                    val nextPt = SwipePoint(
                        prev.x + t * (curr.x - prev.x),
                        prev.y + t * (curr.y - prev.y),
                    )
                    out.add(nextPt)
                    prev = nextPt
                    accumulated = 0f
                } else {
                    accumulated += segLen
                    prev = curr
                    segIdx++
                }
            }
            while (out.size < count) out.add(points.last())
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
            for (i in 0 until n) sum += dist(a[i], b[i])
            return sum / n
        }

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
