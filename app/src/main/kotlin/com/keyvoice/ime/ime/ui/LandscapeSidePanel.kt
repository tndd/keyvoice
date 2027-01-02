package com.keyvoice.ime.ime.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.keyvoice.converter.Candidate
import com.keyvoice.ime.ime.ImeUiState

/** 横画面でキーの反対側に置く、メニューと変換候補。 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LandscapeSidePanel(
    state: ImeUiState,
    height: Dp,
    topStrip: @Composable () -> Unit,
    onSelect: (Candidate) -> Unit,
    onRevert: () -> Unit,
    modifier: Modifier = Modifier,
    onHold: (Candidate) -> Unit = {},
) {
    val colors = KeyVoiceColors
    Column(modifier.height(height).background(colors.surfaceBar)) {
        topStrip()
        if (state.hasComposing && state.isLiveConversionEnabled) {
            Text("ひらがなに戻す", Modifier.clickable(onClick = onRevert).padding(horizontal = 12.dp, vertical = 6.dp),
                color = colors.primaryAccent, fontSize = 12.sp)
        }
        if (state.candidates.isNotEmpty()) {
            LazyVerticalGrid(GridCells.Adaptive(96.dp), Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(4.dp)) {
                items(state.candidates.size) { index ->
                    val candidate = state.candidates[index]
                    Box(Modifier.fillMaxWidth().combinedClickable(onLongClick = { onHold(candidate) }) { onSelect(candidate) }.padding(10.dp),
                        contentAlignment = Alignment.Center) {
                        Text(candidate.text, fontSize = 16.sp, maxLines = 1,
                            color = if (index == state.selectedCandidateIndex) colors.primaryAccent else colors.textPrimary)
                    }
                }
            }
        }
    }
}
