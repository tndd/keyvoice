package com.keyvoice.ime.ime.ui

import androidx.compose.foundation.background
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
import com.keyvoice.ime.data.KeyboardLayoutMode
import com.keyvoice.ime.data.WideLayoutMode
import com.keyvoice.ime.ime.ImeUiState
import com.keyvoice.ime.ime.InputMode

/**
 * KeyVoice IME のルートコンポーザブル。
 * 上部：ハイブリッド候補バー（従来 + 曖昧「曖」 + ローカルLLM「AI」）＋常設マイクボタン
 * 本体：音声パネル / 12キーフリック / QWERTY / Z Fold 7 ワイド画面レイアウト
 */
@Composable
fun KeyVoiceImeRoot(
    state: ImeUiState,
    onFlickChar: (Char) -> Unit,
    onCycleModifier: () -> Unit,
    onQwertyChar: (Char) -> Unit,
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
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(KeyVoiceColors.Background)
            .navigationBarsPadding(),
    ) {
        TopCandidateAndToolBar(
            state = state,
            onSelectCandidate = onSelectCandidate,
            onRevertLiveToHiragana = onRevertLiveToHiragana,
            onSwitchLayout = onSwitchLayout,
            onToggleVoiceMode = onToggleVoiceMode,
            onOpenSettings = onOpenSettings,
        )

        HorizontalDivider(color = KeyVoiceColors.Divider, thickness = 1.dp)

        when {
            state.inputMode == InputMode.VOICE -> {
                VoicePanel(
                    voiceState = state.voiceState,
                    asrReady = state.asrReady,
                    polishLlmReady = state.polishLlmReady,
                    isDockMode = false,
                    onStartVoice = onStartVoice,
                    onStopVoice = onStopVoice,
                    onCancelVoice = onCancelVoice,
                    onCommitText = onCommitVoiceText,
                    onBackToKeyboard = onToggleVoiceMode,
                    onOpenSettings = onOpenSettings,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(236.dp),
                )
            }

            // Z Fold 7 ワイド画面: 左 12キーフリック ＋ 右 常時音声ドック
            state.isWideScreen &&
                state.wideLayoutMode == WideLayoutMode.FLICK_WITH_VOICE_DOCK &&
                state.layoutMode == KeyboardLayoutMode.FLICK_12KEY -> {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(238.dp),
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
                            .height(238.dp)
                            .background(KeyVoiceColors.Divider)
                    )
                    VoicePanel(
                        voiceState = state.voiceState,
                        asrReady = state.asrReady,
                        polishLlmReady = state.polishLlmReady,
                        isDockMode = true,
                        onStartVoice = onStartVoice,
                        onStopVoice = onStopVoice,
                        onCancelVoice = onCancelVoice,
                        onCommitText = onCommitVoiceText,
                        onBackToKeyboard = {},
                        onOpenSettings = onOpenSettings,
                        modifier = Modifier
                            .weight(0.95f)
                            .height(238.dp),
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
                    onQwertyChar = onQwertyChar,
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

@Composable
private fun TopCandidateAndToolBar(
    state: ImeUiState,
    onSelectCandidate: (Candidate) -> Unit,
    onRevertLiveToHiragana: () -> Unit,
    onSwitchLayout: (KeyboardLayoutMode) -> Unit,
    onToggleVoiceMode: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(46.dp)
            .background(KeyVoiceColors.SurfaceBar)
            .padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (state.candidates.isNotEmpty() && state.inputMode == InputMode.KEYBOARD) {
            LazyRow(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                contentPadding = PaddingValues(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (state.isLiveConversionEnabled && state.composingKana.length >= 2) {
                    item(key = "live_pill") {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color(0xFF065F46))
                                .clickable { onRevertLiveToHiragana() }
                                .padding(horizontal = 7.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "LIVE",
                                color = Color(0xFF6EE7B7),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = state.composingKana,
                                color = Color.White,
                                fontSize = 11.sp,
                            )
                        }
                    }
                }
                if (state.isLlmThinking) {
                    item(key = "llm_thinking") {
                        Text(
                            text = "AI…",
                            color = KeyVoiceColors.PrimaryAccent,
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
                        selected = state.isLiveConversionEnabled && index == state.selectedCandidateIndex,
                        onClick = { onSelectCandidate(candidate) },
                    )
                }
            }
        } else {
            // 候補がないときはクイックツールバー
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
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
                        tint = KeyVoiceColors.TextSecondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
        }

        Spacer(Modifier.width(6.dp))

        // 右端の常設ローカル音声切替ボタン（本丸アクセス）
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(
                    if (state.inputMode == InputMode.VOICE) KeyVoiceColors.VoiceActive else KeyVoiceColors.PrimaryAccent
                )
                .clickable { onToggleVoiceMode() },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = if (state.inputMode == InputMode.VOICE) Icons.Rounded.Keyboard else Icons.Rounded.Mic,
                contentDescription = "ローカル音声切替",
                tint = Color(0xFF0F172A),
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
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) KeyVoiceColors.ActionKey else KeyVoiceColors.KeyBackground)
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
                            KeyVoiceColors.BadgeAiBg
                        } else {
                            KeyVoiceColors.BadgeFuzzyBg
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
            color = KeyVoiceColors.TextPrimary,
            fontSize = 15.sp,
            fontWeight = if (candidate.source == CandidateSource.LOCAL_LLM) FontWeight.Bold else FontWeight.Normal,
        )
    }
}

@Composable
private fun ModePill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) KeyVoiceColors.ActionKey else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp),
    ) {
        Text(
            text = label,
            color = if (selected) KeyVoiceColors.PrimaryAccent else KeyVoiceColors.TextSecondary,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        )
    }
}
