package com.keyvoice.ime.ime.ui

import com.keyvoice.converter.CandidateText
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.runtime.remember
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Stop
import com.keyvoice.ime.ui.KeyVoiceIcons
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
    onReviewVoice: (() -> Unit)?,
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
    if (voiceState is VoiceSessionState.Review) {
        TranscriptReview(voiceState, onCancelVoice, modifier)
        return
    }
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
                    .weight(1f, fill = false)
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
                // 長押しで続けて削除する。左へのドラッグはキーボードと同じくまとめて削除。
                RepeatableActionKeyBox(
                    onTrigger = onBackspace,
                    modifier = Modifier.size(width = 76.dp, height = 48.dp),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.Backspace,
                        contentDescription = "削除",
                        tint = colors.textPrimary,
                        modifier = Modifier.size(26.dp),
                    )
                }
            } else {
                Spacer(Modifier.size(width = 76.dp, height = 48.dp))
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
                is VoiceSessionState.Review -> Unit
                is VoiceSessionState.Listening -> {
                    ListeningWaveformHero(
                        partialText = voiceState.partialText,
                        levels = voiceState.levels,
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
                            "変換候補を作成中…"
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
                                icon = KeyVoiceIcons.VoiceWave,
                                background = colors.primaryContainer,
                                contentColor = colors.secondaryAccent,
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
            isListening -> "変換"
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

            // 中央：録音中は「決定」で文字起こしを確認し、待機中は「送信」
            val decides = isListening && onReviewVoice != null
            val centerLabel = if (decides) "決定" else "送信"
            Row(
                modifier = Modifier
                    .height(46.dp)
                    .defaultMinSize(minWidth = if (isDockMode) 96.dp else 136.dp)
                    .clip(CircleShape)
                    .background(colors.secondaryAccent)
                    .clickable(enabled = !isBusy) {
                        when {
                            !isListening -> onEnter()
                            onReviewVoice != null -> onReviewVoice()
                            else -> onStopVoice()
                        }
                    }
                    .padding(horizontal = if (isDockMode) 16.dp else 24.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(
                    imageVector = if (isListening) Icons.Rounded.Stop else Icons.AutoMirrored.Rounded.KeyboardReturn,
                    contentDescription = centerLabel,
                    tint = colors.onPrimaryAccent,
                    modifier = Modifier.size(if (isListening) 18.dp else 19.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = centerLabel,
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
                // 決定後の確認画面で変換を選ぶため、ここでは出さない。
                if (!decides) Row(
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
    levels: List<Float>,
    elapsedSeconds: Int,
) {
    val colors = KeyVoiceColors
    val barCount = 32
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
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (i in 0 until barCount) {
                val level = levels.getOrNull(i + levels.size - barCount) ?: 0f
                val barHeight = (4f + 40f * level).dp
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .height(barHeight)
                        .clip(CircleShape)
                        .background(
                            Brush.verticalGradient(
                                listOf(androidx.compose.ui.graphics.Color(0xFFA8A5F8), colors.secondaryAccent)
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
                        .background(colors.secondaryAccent.copy(alpha = 0.22f))
                )
            }
            Box(
                modifier = Modifier
                    .size(62.dp)
                    .clip(CircleShape)
                    .background(
                        if (asrReady) {
                            Brush.linearGradient(listOf(androidx.compose.ui.graphics.Color(0xFFA8A5F8), colors.secondaryAccent))
                        } else {
                            Brush.linearGradient(listOf(colors.actionKey, colors.actionKey))
                        }
                    )
                    .clickable(onClick = onTapOrb),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = KeyVoiceIcons.VoiceWave,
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

@Composable
private fun TranscriptReview(
    review: VoiceSessionState.Review,
    cancel: () -> Unit,
    modifier: Modifier,
) {
    val colors = KeyVoiceColors
    val variants = review.variants
    Column(modifier.background(colors.voiceSurface).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(when {
            variants == null -> "認識結果"
            variants.isEmpty() && review.guesses.isEmpty() -> "別候補なし · 原文を確認してください"
            else -> "候補をタップして入力"
        }, color = colors.textSecondary, fontSize = 12.sp)
        LazyColumn(Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(variants.orEmpty().size) { index ->
                val value = variants.orEmpty()[index]
                Text(markDifferences(value, variants.orEmpty() + review.raw), Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .background(colors.aiContainer).clickable { review.choose(value) }.padding(12.dp),
                    color = colors.textPrimary, fontSize = 16.sp)
            }
            if (review.guesses.isNotEmpty()) item { GuessHeader() }
            items(review.guesses.size) { index ->
                val value = review.guesses[index]
                Text(markDifferences(value, listOf(review.raw)), Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                    .background(colors.aiContainer).clickable { review.choose(value) }.padding(12.dp),
                    color = colors.textPrimary, fontSize = 16.sp)
            }
            item {
                Text(if (variants.isNullOrEmpty()) AnnotatedString(review.raw)
                    else AnnotatedString("原文　") + markDifferences(review.raw, variants), Modifier.fillMaxWidth().padding(6.dp),
                    color = colors.textPrimary, fontSize = 16.sp)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Close, "キャンセル", Modifier.size(40.dp).clip(CircleShape)
                .clickable(onClick = cancel).padding(9.dp), tint = colors.textSecondary)
            CompactVoicePill(if (variants == null) "送信" else "原文を送信",
                Icons.AutoMirrored.Rounded.KeyboardReturn, colors.secondaryAccent, colors.onPrimaryAccent,
                { review.choose(review.raw) })
            if (variants == null) {
                CompactVoicePill("変換", Icons.Rounded.AutoAwesome, colors.aiContainer,
                    colors.secondaryAccent, { review.choose(null) })
            }
        }
    }
}

/** 候補どうしで食い違う語に色を付け、確認する箇所を示す。 */
@Composable
internal fun markDifferences(text: String, others: List<String>): AnnotatedString {
    val color = KeyVoiceColors.secondaryAccent
    val ranges = remember(text, others) { CandidateText.differences(text, others) }
    return buildAnnotatedString {
        append(text)
        for (range in ranges) {
            addStyle(SpanStyle(color = color, fontWeight = FontWeight.Bold), range.first, range.last + 1)
        }
    }
}
