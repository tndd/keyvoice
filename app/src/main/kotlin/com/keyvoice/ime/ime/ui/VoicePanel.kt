package com.keyvoice.ime.ime.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.automirrored.rounded.KeyboardReturn
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.keyvoice.ai.asr.VoiceSessionState
import com.keyvoice.ime.ime.LastVoiceInsert
import kotlin.math.PI
import kotlin.math.sin

/**
 * 端末ライト／ダーク追従のフラット音声入力 UI。
 * - 中央: リアルタイム波形バー（録音中） / ブランドグラデーションオーブ（待機中）
 * - 下部: 左に「かな」（録音中はキャンセル✕）、中央揃えで大きめの「送信」、その右に小さめの「整形」
 */
@Composable
fun VoicePanel(
    voiceState: VoiceSessionState,
    lastVoiceInsert: LastVoiceInsert?,
    asrReady: Boolean,
    asrModelName: String,
    isDockMode: Boolean = false,
    onStartVoice: () -> Unit,
    onStopVoice: () -> Unit,
    onStopVoiceAndPolish: () -> Unit,
    onCancelVoice: () -> Unit,
    onTogglePolishLastVoice: () -> Unit,
    onBackspace: () -> Unit,
    onEnter: () -> Unit,
    onBackToKeyboard: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = KeyVoiceColors
    val isListening = voiceState is VoiceSessionState.Listening
    val isBusy = voiceState is VoiceSessionState.LoadingModel || voiceState is VoiceSessionState.Processing

    Column(
        modifier = modifier
            .background(colors.voiceSurface)
            .padding(horizontal = if (isDockMode) 10.dp else 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // 上部ミニマルヘッダー（モデル名ピル ＋ 待機時のみ控えめな Backspace）
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(colors.voiceCard)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(
                    text = when {
                        asrModelName.isNotBlank() -> "$asrModelName • オフライン"
                        asrReady -> "オフライン音声"
                        else -> "音声モデル未導入"
                    },
                    color = colors.textSecondary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (!isListening && !isBusy) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onBackspace),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Backspace,
                        contentDescription = "1文字削除",
                        tint = colors.textSecondary,
                        modifier = Modifier.size(17.dp),
                    )
                }
            } else {
                Spacer(Modifier.size(30.dp))
            }
        }

        // 中央ヒーローエリア
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            contentAlignment = Alignment.Center,
        ) {
            when (voiceState) {
                is VoiceSessionState.Listening -> {
                    ListeningWaveformHero(
                        partialText = voiceState.partialText,
                        amplitude = voiceState.amplitude,
                        elapsedSeconds = voiceState.elapsedSeconds,
                    )
                }

                VoiceSessionState.LoadingModel,
                is VoiceSessionState.Processing,
                -> {
                    ProcessingVoiceHero(
                        label = if (voiceState is VoiceSessionState.LoadingModel) {
                            "モデルを起動中…"
                        } else if (voiceState is VoiceSessionState.Processing && voiceState.rawText.isNotBlank()) {
                            "テキストを整形中…"
                        } else {
                            "認識を確定中…"
                        }
                    )
                }

                is VoiceSessionState.Error -> {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = voiceState.message,
                            color = colors.errorText,
                            fontSize = 12.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!asrReady) {
                                CompactVoicePill(
                                    label = "モデル設定",
                                    icon = Icons.Rounded.Settings,
                                    background = colors.actionKey,
                                    contentColor = colors.textPrimary,
                                    onClick = onOpenSettings,
                                )
                            }
                            CompactVoicePill(
                                label = "もう一度",
                                icon = Icons.Rounded.Mic,
                                background = colors.primaryContainer,
                                contentColor = colors.primaryAccent,
                                onClick = onStartVoice,
                            )
                        }
                    }
                }

                VoiceSessionState.Idle,
                is VoiceSessionState.Ready,
                -> {
                    IdleMicOrbHero(
                        asrReady = asrReady,
                        lastVoiceInsert = lastVoiceInsert,
                        onTapOrb = { if (asrReady) onStartVoice() else onOpenSettings() },
                    )
                }
            }
        }

        // 下部コントロールバー：左[かな / ✕]、中央揃え[大きめ 送信]、右[小さめ 整形]
        val polishEnabled = isListening || (lastVoiceInsert != null && !lastVoiceInsert.isPolishing && !isBusy)
        val polishIsRevert = !isListening && lastVoiceInsert?.isPolishedApplied == true
        val polishLabel = when {
            isListening -> "整形"
            lastVoiceInsert?.isPolishing == true -> "整形中"
            polishIsRevert -> "戻す"
            else -> "整形"
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 左スロット（weight 1f で中央ボタンを完全中央揃えにする）
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (isListening || isBusy) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(colors.actionKey)
                            .clickable(onClick = onCancelVoice),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "キャンセル",
                            tint = colors.textSecondary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                } else if (!isDockMode) {
                    Row(
                        modifier = Modifier
                            .height(40.dp)
                            .clip(CircleShape)
                            .background(colors.actionKey)
                            .clickable(onClick = onBackToKeyboard)
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Keyboard,
                            contentDescription = "かなキーボード",
                            tint = colors.textPrimary,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "かな",
                            color = colors.textPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }

            // 中央：大きめの「送信」ボタン（完全中央揃え）
            Row(
                modifier = Modifier
                    .height(46.dp)
                    .defaultMinSize(minWidth = if (isDockMode) 96.dp else 136.dp)
                    .clip(CircleShape)
                    .background(colors.primaryAccent)
                    .clickable(enabled = !isBusy) {
                        if (isListening) onStopVoice() else onEnter()
                    }
                    .padding(horizontal = if (isDockMode) 16.dp else 24.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(
                    imageVector = if (isListening) Icons.Rounded.Stop else Icons.AutoMirrored.Rounded.KeyboardReturn,
                    contentDescription = "送信",
                    tint = colors.onPrimaryAccent,
                    modifier = Modifier.size(if (isListening) 18.dp else 19.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "送信",
                    color = colors.onPrimaryAccent,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                )
            }

            // 右スロット：小さめの「整形 / 戻す」ボタン
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Row(
                    modifier = Modifier
                        .height(36.dp)
                        .alpha(if (polishEnabled) 1f else 0.45f)
                        .clip(CircleShape)
                        .background(
                            when {
                                !polishEnabled -> colors.actionKey
                                polishIsRevert -> colors.actionKey
                                else -> colors.aiContainer
                            }
                        )
                        .clickable(enabled = polishEnabled) {
                            if (isListening) onStopVoiceAndPolish() else onTogglePolishLastVoice()
                        }
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = if (polishIsRevert) Icons.AutoMirrored.Rounded.Undo else Icons.Rounded.AutoAwesome,
                        contentDescription = polishLabel,
                        tint = when {
                            !polishEnabled -> colors.hintText
                            polishIsRevert -> colors.textPrimary
                            else -> colors.secondaryAccent
                        },
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = polishLabel,
                        color = when {
                            !polishEnabled -> colors.hintText
                            polishIsRevert -> colors.textPrimary
                            else -> colors.secondaryAccent
                        },
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
    }
}

@Composable
private fun ListeningWaveformHero(
    partialText: String,
    amplitude: Float,
    elapsedSeconds: Int,
) {
    val colors = KeyVoiceColors
    val infinite = rememberInfiniteTransition(label = "wave")
    val phase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2f * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "wavePhase",
    )

    val barCount = 12
    val mins = elapsedSeconds / 60
    val secs = elapsedSeconds % 60
    val timeText = "%d:%02d".format(mins, secs)

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        if (partialText.isNotBlank()) {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(colors.voiceCard)
                    .padding(horizontal = 14.dp, vertical = 6.dp),
            ) {
                Text(
                    text = partialText,
                    color = colors.textPrimary,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        Row(
            modifier = Modifier.height(44.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (i in 0 until barCount) {
                val centerWeight = 1f - (kotlin.math.abs(i - (barCount - 1) / 2f) / (barCount / 2f)) * 0.45f
                val wave = ((sin(phase + i * 0.65f) + 1f) * 0.5f)
                val level = (0.18f + (amplitude.coerceIn(0.08f, 1f) * 0.68f + 0.14f) * wave) * centerWeight
                val barHeight = (level * 40f).coerceIn(8f, 42f).dp
                Box(
                    modifier = Modifier
                        .width(5.dp)
                        .height(barHeight)
                        .clip(CircleShape)
                        .background(
                            Brush.verticalGradient(
                                listOf(colors.secondaryAccent, colors.primaryAccent)
                            )
                        )
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(colors.voiceActive)
            )
            Text(
                text = "話しかけてください • $timeText",
                color = colors.textSecondary,
                fontSize = 11.sp,
            )
        }
    }
}

@Composable
private fun IdleMicOrbHero(
    asrReady: Boolean,
    lastVoiceInsert: LastVoiceInsert?,
    onTapOrb: () -> Unit,
) {
    val colors = KeyVoiceColors
    val infinite = rememberInfiniteTransition(label = "orb")
    val haloScale by infinite.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.15f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "orbScale",
    )

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier.size(76.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (asrReady) {
                Box(
                    modifier = Modifier
                        .size(66.dp)
                        .scale(haloScale)
                        .clip(CircleShape)
                        .background(colors.primaryAccent.copy(alpha = 0.22f))
                )
            }
            Box(
                modifier = Modifier
                    .size(62.dp)
                    .clip(CircleShape)
                    .background(
                        if (asrReady) {
                            Brush.linearGradient(listOf(colors.primaryAccent, colors.secondaryAccent))
                        } else {
                            Brush.linearGradient(listOf(colors.actionKey, colors.actionKey))
                        }
                    )
                    .clickable(onClick = onTapOrb),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.GraphicEq,
                    contentDescription = "録音開始",
                    tint = if (asrReady) colors.onPrimaryAccent else colors.textSecondary,
                    modifier = Modifier.size(28.dp),
                )
            }
        }

        Text(
            text = when {
                !asrReady -> "タップして音声モデルを導入"
                lastVoiceInsert?.isPolishing == true -> "ローカル AI で校正中…"
                lastVoiceInsert?.isPolishedApplied == true -> "${lastVoiceInsert.statusMessage.ifBlank { "校正して差し替えました" }} • タップで続ける"
                lastVoiceInsert != null -> "${lastVoiceInsert.statusMessage.ifBlank { "入力しました" }} • 右下で AI 校正"
                else -> "タップして話す"
            },
            color = colors.textSecondary,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ProcessingVoiceHero(label: String) {
    val colors = KeyVoiceColors
    val infinite = rememberInfiniteTransition(label = "proc")
    val pulse by infinite.animateFloat(
        initialValue = 0.9f,
        targetValue = 1.12f,
        animationSpec = infiniteRepeatable(
            animation = tween(700, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "procPulse",
    )
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(48.dp)
                .scale(pulse)
                .clip(CircleShape)
                .background(colors.aiContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.AutoAwesome,
                contentDescription = null,
                tint = colors.secondaryAccent,
                modifier = Modifier.size(22.dp),
            )
        }
        Text(
            text = label,
            color = colors.textPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun CompactVoicePill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    background: Color,
    contentColor: Color,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(background)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Icon(imageVector = icon, contentDescription = label, tint = contentColor, modifier = Modifier.size(15.dp))
        Text(text = label, color = contentColor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}
