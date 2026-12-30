package com.keyvoice.ime.ime.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.keyvoice.converter.Candidate
import com.keyvoice.converter.CandidateSource
import com.keyvoice.converter.SwipePoint
import com.keyvoice.ime.data.KeyboardLayoutMode
import com.keyvoice.ime.data.WideLayoutMode
import com.keyvoice.ime.ime.ImeUiState
import com.keyvoice.ime.ime.InputMode

/**
 * KeyVoice IME のルートコンポーザブル。
 * - 常設上部バーを撤去し、変換候補・AI推論時のみオンデマンドストリップを表示
 * - 端末のライト／ダーク設定と縦幅スケール設定に連動
 * - 「あ/A」長押しで 3配列（かな / ABC / 123）・IME切替・設定のクイックメニューを展開
 */
@Composable
fun KeyVoiceImeRoot(
    state: ImeUiState,
    darkTheme: Boolean,
    onFlickChar: (Char) -> Unit,
    onJapaneseSwipe: (path: List<SwipePoint>, keyCenters: Map<Int, SwipePoint>) -> Unit,
    onCycleModifier: () -> Unit,
    onQwertyChar: (Char) -> Unit,
    onEnglishSwipe: (path: List<SwipePoint>, keyCenters: Map<Char, SwipePoint>) -> Unit,
    onDirectText: (String) -> Unit,
    onBackspace: () -> Unit,
    onMoveCursor: (Int) -> Unit,
    onSpace: () -> Unit,
    onEnter: () -> Unit,
    onShift: () -> Unit,
    onSelectCandidate: (Candidate) -> Unit,
    onSelectReconvertCandidate: (Candidate) -> Unit,
    onUndoSelectionReconvert: () -> Unit,
    onDismissSelectionReconvert: () -> Unit,
    onRevertLiveToHiragana: () -> Unit,
    onSwitchLayout: (KeyboardLayoutMode) -> Unit,
    onCycleLayout: () -> Unit,
    onToggleVoiceMode: () -> Unit,
    onStartVoice: () -> Unit,
    onStopVoice: () -> Unit,
    onStopVoiceAndPolish: () -> Unit,
    onCancelVoice: () -> Unit,
    onTogglePolishLastVoice: () -> Unit,
    onDismissLastVoice: () -> Unit,
    onSwitchToNextIme: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    KeyVoiceImeTheme(darkTheme = darkTheme) {
        val colors = KeyVoiceColors
        var showQuickMenu by remember { mutableStateOf(false) }
        val voiceHeight = (242f * state.keyboardHeightScale).dp

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.background)
                .navigationBarsPadding(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                HorizontalDivider(color = colors.divider, thickness = 1.dp)

                // 上部常設バーは廃止。変換候補・選択再変換・音声直後の任意整形がある時だけオンデマンド表示する
                val showCandidateStrip = state.inputMode == InputMode.KEYBOARD &&
                    (state.candidates.isNotEmpty() || state.isLlmThinking)
                val selectionReconvert = state.selectionReconvert
                val showSelectionStrip = state.inputMode == InputMode.KEYBOARD &&
                    !showCandidateStrip && selectionReconvert?.isVisible == true
                val showPostVoiceStrip = state.inputMode == InputMode.KEYBOARD &&
                    !showCandidateStrip && !showSelectionStrip && state.lastVoiceInsert != null

                if (showCandidateStrip) {
                    OnDemandCandidateStrip(
                        state = state,
                        onSelectCandidate = onSelectCandidate,
                        onRevertLiveToHiragana = onRevertLiveToHiragana,
                    )
                    HorizontalDivider(color = colors.divider, thickness = 1.dp)
                } else if (showSelectionStrip && selectionReconvert != null) {
                    SelectionReconvertStrip(
                        reconvert = selectionReconvert,
                        onSelectCandidate = onSelectReconvertCandidate,
                        onUndo = onUndoSelectionReconvert,
                        onDismiss = onDismissSelectionReconvert,
                    )
                    HorizontalDivider(color = colors.divider, thickness = 1.dp)
                } else if (showPostVoiceStrip) {
                    PostVoicePolishStrip(
                        lastVoiceInsert = state.lastVoiceInsert!!,
                        onTogglePolish = onTogglePolishLastVoice,
                        onDismiss = onDismissLastVoice,
                    )
                    HorizontalDivider(color = colors.divider, thickness = 1.dp)
                }

                when {
                    state.inputMode == InputMode.VOICE -> {
                        VoicePanel(
                            voiceState = state.voiceState,
                            lastVoiceInsert = state.lastVoiceInsert,
                            asrReady = state.asrReady,
                            asrModelName = state.activeAsrModelName,
                            isDockMode = false,
                            onStartVoice = onStartVoice,
                            onStopVoice = onStopVoice,
                            onStopVoiceAndPolish = onStopVoiceAndPolish,
                            onCancelVoice = onCancelVoice,
                            onTogglePolishLastVoice = onTogglePolishLastVoice,
                            onBackspace = onBackspace,
                            onEnter = onEnter,
                            onBackToKeyboard = onToggleVoiceMode,
                            onOpenSettings = onOpenSettings,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(voiceHeight),
                        )
                    }

                    // Z Fold ワイド画面: 左 12キー ＋ 右 常時音声ドック
                    state.isWideScreen &&
                        state.wideLayoutMode == WideLayoutMode.FLICK_WITH_VOICE_DOCK &&
                        state.layoutMode == KeyboardLayoutMode.FLICK_12KEY -> {
                        val dockHeight = (244f * state.keyboardHeightScale).dp
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(dockHeight),
                        ) {
                            FlickKeyboard(
                                hasComposing = state.hasComposing,
                                heightScale = state.keyboardHeightScale,
                                japaneseSwipeEnabled = state.isJapaneseSwipeEnabled,
                                onFlickChar = onFlickChar,
                                onJapaneseSwipe = onJapaneseSwipe,
                                onDirectText = onDirectText,
                                onCycleModifier = onCycleModifier,
                                onBackspace = onBackspace,
                                onMoveCursor = onMoveCursor,
                                onSpace = onSpace,
                                onEnter = onEnter,
                                onCycleLayout = onCycleLayout,
                                onSwitchNumpad = { onSwitchLayout(KeyboardLayoutMode.NUMPAD) },
                                onOpenQuickMenu = { showQuickMenu = true },
                                onToggleVoice = onStartVoice,
                                modifier = Modifier.weight(1.35f),
                            )
                            Box(
                                modifier = Modifier
                                    .width(1.dp)
                                    .height(dockHeight)
                                    .background(colors.divider),
                            )
                            VoicePanel(
                                voiceState = state.voiceState,
                                lastVoiceInsert = state.lastVoiceInsert,
                                asrReady = state.asrReady,
                                asrModelName = state.activeAsrModelName,
                                isDockMode = true,
                                onStartVoice = onStartVoice,
                                onStopVoice = onStopVoice,
                                onStopVoiceAndPolish = onStopVoiceAndPolish,
                                onCancelVoice = onCancelVoice,
                                onTogglePolishLastVoice = onTogglePolishLastVoice,
                                onBackspace = onBackspace,
                                onEnter = onEnter,
                                onBackToKeyboard = {},
                                onOpenSettings = onOpenSettings,
                                modifier = Modifier
                                    .weight(0.95f)
                                    .height(dockHeight),
                            )
                        }
                    }

                    state.layoutMode == KeyboardLayoutMode.FLICK_12KEY -> {
                        FlickKeyboard(
                            hasComposing = state.hasComposing,
                            heightScale = state.keyboardHeightScale,
                            japaneseSwipeEnabled = state.isJapaneseSwipeEnabled,
                            onFlickChar = onFlickChar,
                            onJapaneseSwipe = onJapaneseSwipe,
                            onDirectText = onDirectText,
                            onCycleModifier = onCycleModifier,
                            onBackspace = onBackspace,
                            onMoveCursor = onMoveCursor,
                            onSpace = onSpace,
                            onEnter = onEnter,
                            onCycleLayout = onCycleLayout,
                            onSwitchNumpad = { onSwitchLayout(KeyboardLayoutMode.NUMPAD) },
                            onOpenQuickMenu = { showQuickMenu = true },
                            onToggleVoice = onToggleVoiceMode,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    state.layoutMode == KeyboardLayoutMode.NUMPAD ||
                        state.layoutMode == KeyboardLayoutMode.SYMBOLS -> {
                        NumpadKeyboard(
                            heightScale = state.keyboardHeightScale,
                            onDirectText = onDirectText,
                            onBackspace = onBackspace,
                            onMoveCursor = onMoveCursor,
                            onSpace = onSpace,
                            onEnter = onEnter,
                            onBackToKana = { onSwitchLayout(KeyboardLayoutMode.FLICK_12KEY) },
                            onOpenQuickMenu = { showQuickMenu = true },
                            onToggleVoice = onToggleVoiceMode,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    else -> {
                        val useSplit = state.isWideScreen && state.wideLayoutMode == WideLayoutMode.SPLIT_QWERTY
                        QwertyKeyboard(
                            layoutMode = state.layoutMode,
                            splitMode = useSplit,
                            shiftActive = state.shiftActive,
                            hasComposing = state.hasComposing,
                            heightScale = state.keyboardHeightScale,
                            englishSwipeEnabled = state.isEnglishSwipeEnabled,
                            onQwertyChar = onQwertyChar,
                            onEnglishSwipe = onEnglishSwipe,
                            onDirectText = onDirectText,
                            onBackspace = onBackspace,
                            onSpace = onSpace,
                            onEnter = onEnter,
                            onShift = onShift,
                            onCycleLayout = onCycleLayout,
                            onSwitchNumpad = { onSwitchLayout(KeyboardLayoutMode.NUMPAD) },
                            onOpenQuickMenu = { showQuickMenu = true },
                            onToggleVoice = onToggleVoiceMode,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            // 「あ/A」長押し時のクイック切替・設定ポップオーバー
            if (showQuickMenu) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .zIndex(25f)
                        .background(Color.Black.copy(alpha = 0.22f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { showQuickMenu = false },
                ) {
                    QuickLayoutMenuPopover(
                        currentLayout = state.layoutMode,
                        onSelectLayout = { layout ->
                            showQuickMenu = false
                            onSwitchLayout(layout)
                        },
                        onSwitchToNextIme = {
                            showQuickMenu = false
                            onSwitchToNextIme()
                        },
                        onOpenSettings = {
                            showQuickMenu = false
                            onOpenSettings()
                        },
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(start = 10.dp, bottom = 58.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun SelectionReconvertStrip(
    reconvert: com.keyvoice.ime.ime.SelectionReconvertState,
    onSelectCandidate: (Candidate) -> Unit,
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

        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(7.dp))
                .background(colors.aiContainer)
                .padding(horizontal = 7.dp, vertical = 4.dp),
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
                text = "再変換",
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
            if (reconvert.isThinking) {
                item(key = "sel_thinking") {
                    Text(
                        text = "LLM候補を生成中…",
                        color = colors.secondaryAccent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }
            items(
                items = reconvert.candidates.mapIndexed { idx, c -> idx to c },
                key = { (_, c) -> "sel_${c.text}_${c.source}" },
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
private fun PostVoicePolishStrip(
    lastVoiceInsert: com.keyvoice.ime.ime.LastVoiceInsert,
    onTogglePolish: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = KeyVoiceColors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(38.dp)
            .background(colors.surfaceBar)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = when {
                lastVoiceInsert.isPolishing -> "音声を整形中…"
                lastVoiceInsert.isPolishedApplied -> "音声を整形しました"
                else -> "音声を入力しました"
            },
            color = colors.textSecondary,
            fontSize = 11.sp,
        )
        if (!lastVoiceInsert.isPolishing) {
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (lastVoiceInsert.isPolishedApplied) colors.actionKey else colors.aiContainer)
                    .clickable(onClick = onTogglePolish)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = if (lastVoiceInsert.isPolishedApplied) Icons.AutoMirrored.Rounded.Undo else Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = if (lastVoiceInsert.isPolishedApplied) colors.textPrimary else colors.secondaryAccent,
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text = if (lastVoiceInsert.isPolishedApplied) "戻す" else "整形",
                    color = if (lastVoiceInsert.isPolishedApplied) colors.textPrimary else colors.secondaryAccent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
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
    }
}

@Composable
private fun OnDemandCandidateStrip(
    state: ImeUiState,
    onSelectCandidate: (Candidate) -> Unit,
    onRevertLiveToHiragana: () -> Unit,
) {
    val colors = KeyVoiceColors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
            .background(colors.surfaceBar)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LazyRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (state.isLiveConversionEnabled && state.composingKana.length >= 2 &&
                state.liveConvertedText != state.composingKana
            ) {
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
            if (state.isLlmThinking) {
                item(key = "llm_thinking") {
                    Text(
                        text = "AI…",
                        color = colors.secondaryAccent,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }
            items(
                items = state.candidates.mapIndexed { idx, c -> idx to c },
                key = { (_, c) -> "${c.text}_${c.source}" },
            ) { (index, candidate) ->
                CandidateChip(
                    candidate = candidate,
                    selected = index == state.selectedCandidateIndex && (state.isLiveConversionEnabled || !state.hasComposing),
                    onClick = { onSelectCandidate(candidate) },
                )
            }
        }
    }
}

@Composable
private fun CandidateChip(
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
                    .background(
                        if (candidate.source == CandidateSource.LOCAL_LLM) {
                            colors.badgeAiBg
                        } else {
                            colors.badgeFuzzyBg
                        }
                    )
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
            fontWeight = if (selected || candidate.source == CandidateSource.LOCAL_LLM) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

@Composable
private fun QuickLayoutMenuPopover(
    currentLayout: KeyboardLayoutMode,
    onSelectLayout: (KeyboardLayoutMode) -> Unit,
    onSwitchToNextIme: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = KeyVoiceColors
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = modifier
            .width(168.dp)
            .shadow(10.dp, shape, clip = false)
            .clip(shape)
            .background(colors.popupSurface)
            .border(1.dp, colors.popupBorder, shape)
            .padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        listOf(
            Triple(KeyboardLayoutMode.FLICK_12KEY, "かな", "12キー"),
            Triple(KeyboardLayoutMode.QWERTY_EN, "ABC", "英語 QWERTY"),
            Triple(KeyboardLayoutMode.NUMPAD, "123", "テンキー"),
        ).forEach { (layout, title, sub) ->
            val active = currentLayout == layout
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(9.dp))
                    .background(if (active) colors.primaryContainer else Color.Transparent)
                    .clickable { onSelectLayout(layout) }
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    color = if (active) colors.primaryAccent else colors.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                )
                Text(
                    text = sub,
                    color = colors.textSecondary,
                    fontSize = 10.sp,
                )
            }
        }
        HorizontalDivider(color = colors.divider, modifier = Modifier.padding(vertical = 2.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(9.dp))
                .clickable(onClick = onSwitchToNextIme)
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.Language,
                contentDescription = "IME切替",
                tint = colors.textSecondary,
                modifier = Modifier.size(15.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text("他のキーボード", color = colors.textSecondary, fontSize = 12.sp)
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(9.dp))
                .clickable(onClick = onOpenSettings)
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.Settings,
                contentDescription = "設定",
                tint = colors.textSecondary,
                modifier = Modifier.size(15.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text("設定・高さ調整", color = colors.textSecondary, fontSize = 12.sp)
        }
    }
}
