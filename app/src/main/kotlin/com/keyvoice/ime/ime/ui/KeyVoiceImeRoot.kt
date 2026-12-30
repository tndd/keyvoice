package com.keyvoice.ime.ime.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.keyvoice.converter.Candidate
import com.keyvoice.converter.CandidateSource
import com.keyvoice.converter.SwipePoint
import com.keyvoice.ime.data.KeyboardLayoutMode
import com.keyvoice.ime.data.WideLayoutMode
import com.keyvoice.ime.ime.ImeUiState
import com.keyvoice.ime.ime.InputMode

/**
 * KeyVoice IME のルートコンポーザブル。
 * 端末のライト／ダークテーマに自動追従し、アイコン準拠のロイヤルブルー＆ラベンダー差し色を適用する。
 */
@Composable
fun KeyVoiceImeRoot(
    state: ImeUiState,
    darkTheme: Boolean,
    onFlickChar: (Char) -> Unit,
    onCycleModifier: () -> Unit,
    onQwertyChar: (Char) -> Unit,
    onEnglishSwipe: (path: List<SwipePoint>, keyCenters: Map<Char, SwipePoint>) -> Unit,
    onDirectText: (String) -> Unit,
    onBackspace: () -> Unit,
    onSpace: () -> Unit,
    onEnter: () -> Unit,
    onShift: () -> Unit,
    onSelectCandidate: (Candidate) -> Unit,
    onRevertLiveToHiragana: () -> Unit,
    onSwitchLayout: (KeyboardLayoutMode) -> Unit,
    onCycleLayout: () -> Unit,
    onToggleVoiceMode: () -> Unit,
    onStartVoice: () -> Unit,
    onStopVoice: () -> Unit,
    onCancelVoice: () -> Unit,
    onCommitVoiceText: (String) -> Unit,
    onSwitchToNextIme: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    KeyVoiceImeTheme(darkTheme = darkTheme) {
        val colors = KeyVoiceColors
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.background)
                .navigationBarsPadding(),
        ) {
            HorizontalDivider(color = colors.divider, thickness = 1.dp)

            TopCandidateAndToolBar(
                state = state,
                onSelectCandidate = onSelectCandidate,
                onRevertLiveToHiragana = onRevertLiveToHiragana,
                onSwitchLayout = onSwitchLayout,
                onToggleVoiceMode = onToggleVoiceMode,
                onOpenSettings = onOpenSettings,
            )

            HorizontalDivider(color = colors.divider, thickness = 1.dp)

            when {
                state.inputMode == InputMode.VOICE -> {
                    VoicePanel(
                        voiceState = state.voiceState,
                        asrReady = state.asrReady,
                        isDockMode = false,
                        onStartVoice = onStartVoice,
                        onStopVoice = onStopVoice,
                        onCancelVoice = onCancelVoice,
                        onCommitText = onCommitVoiceText,
                        onBackToKeyboard = onToggleVoiceMode,
                        onOpenSettings = onOpenSettings,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(242.dp),
                    )
                }

                // Z Fold 7 ワイド画面: 左 12キーフリック ＋ 右 常時音声ドック
                state.isWideScreen &&
                    state.wideLayoutMode == WideLayoutMode.FLICK_WITH_VOICE_DOCK &&
                    state.layoutMode == KeyboardLayoutMode.FLICK_12KEY -> {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(244.dp),
                    ) {
                        FlickKeyboard(
                            hasComposing = state.hasComposing,
                            onFlickChar = onFlickChar,
                            onDirectText = onDirectText,
                            onCycleModifier = onCycleModifier,
                            onBackspace = onBackspace,
                            onSpace = onSpace,
                            onEnter = onEnter,
                            onCycleLayout = onCycleLayout,
                            onSwitchSymbols = { onSwitchLayout(KeyboardLayoutMode.SYMBOLS) },
                            onToggleVoice = onStartVoice,
                            onSwitchToNextIme = onSwitchToNextIme,
                            modifier = Modifier.weight(1.35f),
                        )
                        Box(
                            modifier = Modifier
                                .width(1.dp)
                                .height(244.dp)
                                .background(colors.divider)
                        )
                        VoicePanel(
                            voiceState = state.voiceState,
                            asrReady = state.asrReady,
                            isDockMode = true,
                            onStartVoice = onStartVoice,
                            onStopVoice = onStopVoice,
                            onCancelVoice = onCancelVoice,
                            onCommitText = onCommitVoiceText,
                            onBackToKeyboard = {},
                            onOpenSettings = onOpenSettings,
                            modifier = Modifier
                                .weight(0.95f)
                                .height(244.dp),
                        )
                    }
                }

                state.layoutMode == KeyboardLayoutMode.FLICK_12KEY -> {
                    FlickKeyboard(
                        hasComposing = state.hasComposing,
                        onFlickChar = onFlickChar,
                        onDirectText = onDirectText,
                        onCycleModifier = onCycleModifier,
                        onBackspace = onBackspace,
                        onSpace = onSpace,
                        onEnter = onEnter,
                        onCycleLayout = onCycleLayout,
                        onSwitchSymbols = { onSwitchLayout(KeyboardLayoutMode.SYMBOLS) },
                        onToggleVoice = onToggleVoiceMode,
                        onSwitchToNextIme = onSwitchToNextIme,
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
                        englishSwipeEnabled = state.isEnglishSwipeEnabled,
                        onQwertyChar = onQwertyChar,
                        onEnglishSwipe = onEnglishSwipe,
                        onDirectText = onDirectText,
                        onBackspace = onBackspace,
                        onSpace = onSpace,
                        onEnter = onEnter,
                        onShift = onShift,
                        onCycleLayout = onCycleLayout,
                        onToggleSymbols = {
                            val next = if (state.layoutMode == KeyboardLayoutMode.SYMBOLS) {
                                KeyboardLayoutMode.QWERTY_JP
                            } else {
                                KeyboardLayoutMode.SYMBOLS
                            }
                            onSwitchLayout(next)
                        },
                        onToggleVoice = onToggleVoiceMode,
                        onSwitchToNextIme = onSwitchToNextIme,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun TopCandidateAndToolBar(
    state: ImeUiState,
    onSelectCandidate: (Candidate) -> Unit,
    onRevertLiveToHiragana: () -> Unit,
    onSwitchLayout: (KeyboardLayoutMode) -> Unit,
    onToggleVoiceMode: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val colors = KeyVoiceColors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(46.dp)
            .background(colors.surfaceBar)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (state.candidates.isNotEmpty() && state.inputMode == InputMode.KEYBOARD) {
            LazyRow(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.isLiveConversionEnabled && state.composingKana.length >= 2) {
                    item(key = "live_pill") {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(colors.livePillBg)
                                .border(0.75.dp, colors.primaryAccent.copy(alpha = 0.35f), RoundedCornerShape(8.dp))
                                .clickable { onRevertLiveToHiragana() }
                                .padding(horizontal = 8.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "LIVE",
                                color = colors.livePillTag,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = state.composingKana,
                                color = colors.livePillText,
                                fontSize = 11.sp,
                            )
                        }
                    }
                }
                if (state.isLlmThinking) {
                    item(key = "llm_thinking") {
                        Text(
                            text = "AI…",
                            color = colors.primaryAccent,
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
        } else {
            // 候補がないときはクイックツールバー
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                ModePill(
                    label = "かな12",
                    selected = state.inputMode == InputMode.KEYBOARD && state.layoutMode == KeyboardLayoutMode.FLICK_12KEY,
                    onClick = { onSwitchLayout(KeyboardLayoutMode.FLICK_12KEY) },
                )
                ModePill(
                    label = "ローマ字",
                    selected = state.inputMode == InputMode.KEYBOARD && state.layoutMode == KeyboardLayoutMode.QWERTY_JP,
                    onClick = { onSwitchLayout(KeyboardLayoutMode.QWERTY_JP) },
                )
                ModePill(
                    label = "ABC",
                    selected = state.inputMode == InputMode.KEYBOARD && state.layoutMode == KeyboardLayoutMode.QWERTY_EN,
                    onClick = { onSwitchLayout(KeyboardLayoutMode.QWERTY_EN) },
                )
                Spacer(Modifier.weight(1f))
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .clickable { onOpenSettings() },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Settings,
                        contentDescription = "設定",
                        tint = colors.textSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        Spacer(Modifier.width(6.dp))

        // 右端の常設ローカル音声切替ボタン（アイコンのロイヤルブルー）
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(
                    if (state.inputMode == InputMode.VOICE) colors.voiceActive else colors.primaryAccent
                )
                .clickable { onToggleVoiceMode() },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (state.inputMode == InputMode.VOICE) Icons.Rounded.Keyboard else Icons.Rounded.Mic,
                contentDescription = "ローカル音声切替",
                tint = colors.onPrimaryAccent,
                modifier = Modifier.size(19.dp),
            )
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
    val shape = RoundedCornerShape(9.dp)
    Row(
        modifier = Modifier
            .clip(shape)
            .background(if (selected) colors.primaryContainer else colors.keyBackground)
            .border(
                width = 0.75.dp,
                color = if (selected) colors.primaryAccent.copy(alpha = 0.45f) else colors.keyBorder,
                shape = shape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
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
private fun ModePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = KeyVoiceColors
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) colors.primaryContainer else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
    ) {
        Text(
            text = label,
            color = if (selected) colors.primaryAccent else colors.textSecondary,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        )
    }
}
