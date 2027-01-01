package com.keyvoice.ime.ime.ui

import com.keyvoice.ime.ui.KeyVoiceIcons
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.keyvoice.converter.Candidate
import com.keyvoice.converter.CandidateSource
import com.keyvoice.ime.ime.ImeUiState
import com.keyvoice.ime.ime.SelectionReconvertState

@Composable
internal fun OnDemandCandidateStrip(
    undo: () -> Unit,
    expanded: Boolean,
    onToggle: () -> Unit,
    state: ImeUiState,
    onSelectCandidate: (Candidate) -> Unit,
    onRevertLiveToHiragana: () -> Unit,
) {
    val colors = KeyVoiceColors
    val listState = rememberLazyListState()
    val hasRevertPill = (state.isLiveConversionEnabled || state.isCandidateCycling) &&
        state.composingKana.length >= 2 &&
        state.liveConvertedText.isNotEmpty() &&
        state.liveConvertedText != state.composingKana

    // 読み変化時や Space サイクル時に、先頭・選択中候補が画面外へ見切れないよう自動追従
    LaunchedEffect(state.composingKana, state.selectedCandidateIndex, state.isCandidateCycling, state.candidates.firstOrNull()?.text) {
        val targetIdx = if (state.isCandidateCycling || state.isLiveConversionEnabled) {
            state.selectedCandidateIndex + (if (hasRevertPill) 1 else 0)
        } else {
            0
        }
        if (targetIdx >= 0) {
            listState.scrollToItem(targetIdx)
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
            .background(colors.surfaceBar)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LazyRow(
            state = listState,
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (hasRevertPill) {
                item(key = "live_pill") {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.actionKey)
                            .clickable { onRevertLiveToHiragana() }
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = state.composingKana,
                            color = colors.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
            items(
                // AI候補は展開した一覧だけに出す。選択中のものは閉じていても見せる。
                items = state.candidates.mapIndexed { idx, c -> idx to c }.filter { (idx, c) ->
                    c.source != CandidateSource.LOCAL_LLM ||
                        (state.isCandidateCycling && idx == state.selectedCandidateIndex)
                },
                key = { (index, c) -> "cand_${index}_${c.text}" },
            ) { (index, candidate) ->
                CandidateChip(
                    candidate = candidate,
                    selected = index == state.selectedCandidateIndex &&
                        (state.isCandidateCycling || state.isLiveConversionEnabled || !state.hasComposing),
                    onClick = { onSelectCandidate(candidate) },
                )
            }
        }
        if (state.candidates.isNotEmpty()) {
            if (state.hasComposing) {
                Box(Modifier.size(42.dp).clickable(onClick = undo), contentAlignment = Alignment.Center) {
                    Icon(Icons.AutoMirrored.Rounded.Undo, "元に戻す", Modifier.size(22.dp), tint = KeyVoiceColors.textPrimary)
                }
            }
            Box(Modifier.size(42.dp).clickable(onClick = onToggle), contentAlignment = Alignment.Center) {
                Icon(
                    if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "候補を閉じる" else "候補を展開",
                    tint = colors.textPrimary,
                )
            }
        }
    }
}

@Composable
internal fun SelectionReconvertStrip(
    reconvert: SelectionReconvertState,
    onSelectCandidate: (Candidate) -> Unit,
    onTriggerLlm: () -> Unit,
    onUndo: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = KeyVoiceColors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
            .background(colors.surfaceBar)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (reconvert.undoOriginal != null) {
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(colors.actionKey)
                    .clickable(onClick = onUndo)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Undo,
                    contentDescription = "戻す",
                    tint = colors.textPrimary,
                    modifier = Modifier.size(13.dp),
                )
                Text("戻す", color = colors.textPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "閉じる",
                    tint = colors.textSecondary,
                    modifier = Modifier.size(14.dp),
                )
            }
            return
        }

        // 明示タップ時のみ LLM（zenz / LFM）再変換を実行
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(7.dp))
                .background(if (reconvert.hasTriggeredLlm) colors.actionKey else colors.aiContainer)
                .clickable(enabled = !reconvert.isThinking, onClick = onTriggerLlm)
                .padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.AutoAwesome,
                contentDescription = null,
                tint = colors.secondaryAccent,
                modifier = Modifier.size(12.dp),
            )
            Text(
                text = if (reconvert.isThinking) "生成中…" else "AI再変換",
                color = colors.secondaryAccent,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
            )
        }

        LazyRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items(
                items = reconvert.candidates.mapIndexed { idx, c -> idx to c },
                key = { (idx, c) -> "sel_${idx}_${c.text}_${c.source}" },
            ) { (idx, cand) ->
                CandidateChip(
                    candidate = cand,
                    selected = idx == 0,
                    onClick = { onSelectCandidate(cand) },
                )
            }
        }
    }
}

@Composable
internal fun CandidateChip(
    candidate: Candidate,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = KeyVoiceColors
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier = Modifier
            .clip(shape)
            .background(if (selected) colors.primaryContainer else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val badge = candidate.badge
        if (badge != null) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(colors.badgeFuzzyBg)
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            ) {
                Text(
                    text = badge,
                    color = Color.White,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.width(5.dp))
        }
        Text(
            text = candidate.text,
            color = if (selected) colors.primaryAccent else colors.textPrimary,
            fontSize = 15.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}
