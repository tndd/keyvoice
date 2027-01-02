package com.keyvoice.ime.ime.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.keyvoice.converter.Candidate

/**
 * 展開した言葉の候補。文字の長さに合わせた幅で左から詰め、行の余りは均等に配って端まで広げる。
 * [shown] は (候補一覧での位置, 候補)。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun CandidateFlow(
    shown: List<Pair<Int, Candidate>>,
    selectedIndex: Int,
    onSelect: (Candidate) -> Unit,
    modifier: Modifier = Modifier,
    onHold: (Candidate) -> Unit = {},
) {
    val colors = KeyVoiceColors
    // 候補が入れ替わったら先頭へ戻す。
    val scroll = key(shown) { rememberScrollState() }
    Box(modifier.verticalScroll(scroll)) {
        Layout(
            modifier = Modifier.fillMaxWidth(),
            content = {
                shown.forEach { (index, candidate) ->
                    Box(
                        Modifier.heightIn(min = 44.dp)
                            .drawBehind {
                                drawLine(colors.divider, Offset(size.width, size.height * 0.25f),
                                    Offset(size.width, size.height * 0.75f), 1.dp.toPx())
                            }
                            .combinedClickable(onLongClick = { onHold(candidate) }) { onSelect(candidate) }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            candidate.text,
                            color = if (index == selectedIndex) colors.primaryAccent else colors.textPrimary,
                            fontSize = 16.sp,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            },
        ) { measurables, constraints ->
            val width = constraints.maxWidth
            val widths = measurables.map {
                it.maxIntrinsicWidth(Constraints.Infinity).coerceIn(44.dp.roundToPx(), width)
            }
            val rows = mutableListOf<MutableList<Int>>()
            var used = 0
            widths.forEachIndexed { i, w ->
                if (rows.isEmpty() || used + w > width) {
                    rows.add(mutableListOf())
                    used = 0
                }
                rows.last().add(i)
                used += w
            }
            val placed = rows.mapIndexed { rowIndex, row ->
                val spare = width - row.sumOf { widths[it] }
                // 最後の行は、少ない候補が間延びしないよう広げない。
                val stretch = rowIndex < rows.lastIndex
                val cells = row.mapIndexed { n, i ->
                    val extra = if (stretch) spare / row.size + (if (n < spare % row.size) 1 else 0) else 0
                    widths[i] + extra to i
                }
                val height = cells.maxOf { (w, i) -> measurables[i].maxIntrinsicHeight(w) }
                cells.map { (w, i) -> measurables[i].measure(Constraints.fixed(w, height)) }
            }
            val height = placed.sumOf { it.first().height }
            layout(width, height) {
                var y = 0
                placed.forEach { row ->
                    var x = 0
                    row.forEach { it.place(x, y); x += it.width }
                    y += row.first().height
                }
            }
        }
    }
}
