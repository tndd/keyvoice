package com.keyvoice.ime.ime.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.keyvoice.ai.asr.VoiceSessionState

/**
 * 完全ローカル音声入力パネル。
 * フル画面音声モードと、Z Fold 7 ワイド画面右側の常時表示ドックモードの両方に対応。
 */
@Composable
fun VoicePanel(
    voiceState: VoiceSessionState,
    asrReady: Boolean,
    isDockMode: Boolean = false,
    onStartVoice: () -> Unit,
    onStopVoice: () -> Unit,
    onCancelVoice: () -> Unit,
    onCommitText: (String) -> Unit,
    onBackToKeyboard: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var preferRawText by remember(voiceState) { mutableStateOf(false) }

    Column(
        modifier = modifier
            .background(KeyVoiceColors.background)
            .padding(horizontal = if (isDockMode) 8.dp else 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // ステータスヘッダー
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(
                            when {
                                voiceState is VoiceSessionState.Listening -> KeyVoiceColors.voiceActive
                                asrReady -> KeyVoiceColors.voiceReady
                                else -> KeyVoiceColors.badgeFuzzyBg
                            }
                        )
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = when {
                        voiceState is VoiceSessionState.Listening ->
                            "ローカル録音中 ${voiceState.elapsedSeconds}s"
                        voiceState is VoiceSessionState.LoadingModel -> "音声モデル起動中..."
                        voiceState is VoiceSessionState.Processing -> "ローカル認識・整形中..."
                        voiceState is VoiceSessionState.Ready ->
                            voiceState.status
                        asrReady -> "オフライン音声 待機中"
                        else -> "音声モデル未導入"
                    },
                    color = KeyVoiceColors.textSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (!isDockMode) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    SmallChipButton(
                        label = "キーボード",
                        icon = Icons.Rounded.Keyboard,
                        onClick = onBackToKeyboard,
                    )
                }
            }
        }

        Spacer(Modifier.height(6.dp))

        // 中央コンテンツ：認識結果・波形・エラー表示
        when (voiceState) {
            is VoiceSessionState.Listening -> {
                val pulseSize by animateDpAsState(
                    targetValue = (62 + (voiceState.amplitude * 26)).dp,
                    label = "micPulse",
                )
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    if (voiceState.partialText.isNotBlank()) {
                        Text(
                            text = voiceState.partialText,
                            color = KeyVoiceColors.textPrimary,
                            fontSize = 15.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(KeyVoiceColors.keyBackground)
                                .border(0.75.dp, KeyVoiceColors.keyBorder, RoundedCornerShape(10.dp))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                        Spacer(Modifier.height(8.dp))
                    }

                    Box(
                        modifier = Modifier.size(92.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(pulseSize)
                                .clip(CircleShape)
                                .background(KeyVoiceColors.voiceActive.copy(alpha = 0.24f))
                        )
                        Box(
                            modifier = Modifier
                                .size(60.dp)
                                .clip(CircleShape)
                                .background(KeyVoiceColors.voiceActive)
                                .clickable { onStopVoice() },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Stop,
                                contentDescription = "録音停止",
                                tint = Color.White,
                                modifier = Modifier.size(30.dp),
                            )
                        }
                    }

                    Text(
                        text = if (voiceState.isSpeechDetected) "音声を検出中… タップで確定" else "話しかけてください",
                        color = KeyVoiceColors.textSecondary,
                        fontSize = 12.sp,
                    )
                }
            }

            is VoiceSessionState.Ready -> {
                val selectedText = if (preferRawText) voiceState.rawText else voiceState.polishedText
                val hasDiff = voiceState.rawText != voiceState.polishedText

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(KeyVoiceColors.keyBackground)
                            .border(1.dp, KeyVoiceColors.primaryAccent.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                            .padding(10.dp),
                    ) {
                        Text(
                            text = selectedText,
                            color = KeyVoiceColors.textPrimary,
                            fontSize = 15.sp,
                            lineHeight = 20.sp,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    Spacer(Modifier.height(6.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (hasDiff) {
                            SmallChipButton(
                                label = if (preferRawText) "整形版へ" else "生テキスト",
                                icon = Icons.Rounded.AutoFixHigh,
                                onClick = { preferRawText = !preferRawText },
                            )
                        }
                        SmallChipButton(
                            label = "再録音",
                            icon = Icons.Rounded.Refresh,
                            onClick = onStartVoice,
                        )
                        Spacer(Modifier.weight(1f))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(KeyVoiceColors.primaryAccent)
                                .clickable { onCommitText(selectedText) }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = "挿入",
                                    tint = KeyVoiceColors.onPrimaryAccent,
                                    modifier = Modifier.size(16.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    text = "挿入",
                                    color = KeyVoiceColors.onPrimaryAccent,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
            }

            is VoiceSessionState.Error -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = voiceState.message,
                        color = KeyVoiceColors.errorText,
                        fontSize = 12.sp,
                        maxLines = 3,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!asrReady) {
                            SmallChipButton(
                                label = "モデル設定を開く",
                                icon = Icons.Rounded.Settings,
                                onClick = onOpenSettings,
                            )
                        }
                        SmallChipButton(
                            label = "もう一度",
                            icon = Icons.Rounded.Mic,
                            onClick = onStartVoice,
                        )
                    }
                }
            }

            VoiceSessionState.LoadingModel,
            is VoiceSessionState.Processing,
            -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = if (voiceState is VoiceSessionState.LoadingModel) {
                                "ローカル音声モデルをロード中..."
                            } else {
                                if (voiceState is VoiceSessionState.Processing && voiceState.rawText.isBlank()) "認識を確定中..." else "テキストを整形中..."
                            },
                            color = KeyVoiceColors.primaryAccent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                        )
                        if (voiceState is VoiceSessionState.Processing && voiceState.rawText.isNotBlank()) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = voiceState.rawText,
                                color = KeyVoiceColors.textSecondary,
                                fontSize = 12.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            SmallChipButton(
                                label = "原文を挿入",
                                icon = Icons.Rounded.Check,
                                onClick = {
                                    onCancelVoice()
                                    onCommitText(voiceState.rawText)
                                },
                            )
                        }
                    }
                }
            }

            VoiceSessionState.Idle -> {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(if (isDockMode) 64.dp else 72.dp)
                            .clip(CircleShape)
                            .background(if (asrReady) KeyVoiceColors.primaryAccent else KeyVoiceColors.actionKey)
                            .clickable {
                                if (asrReady) onStartVoice() else onOpenSettings()
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Mic,
                            contentDescription = "ローカル音声開始",
                            tint = if (asrReady) KeyVoiceColors.onPrimaryAccent else KeyVoiceColors.textSecondary,
                            modifier = Modifier.size(34.dp),
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = if (asrReady) "タップしてオフライン音声入力" else "タップして音声モデルを導入",
                        color = KeyVoiceColors.textSecondary,
                        fontSize = 12.sp,
                    )
                }
            }
        }

        // 下部クイックアクション（録音中・待機時のキャンセル）
        if (voiceState is VoiceSessionState.Listening) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                SmallChipButton(
                    label = "キャンセル",
                    icon = Icons.Rounded.Close,
                    onClick = onCancelVoice,
                )
            }
        }
    }
}

@Composable
private fun SmallChipButton(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
) {
    val colors = KeyVoiceColors
    val shape = RoundedCornerShape(9.dp)
    Row(
        modifier = Modifier
            .clip(shape)
            .background(colors.keyBackground)
            .border(0.75.dp, colors.keyBorder, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = colors.primaryAccent,
            modifier = Modifier.size(14.dp),
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = label,
            color = colors.textPrimary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}
