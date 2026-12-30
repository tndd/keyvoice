package com.keyvoice.ime.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.automirrored.rounded.KeyboardReturn
import androidx.compose.material.icons.rounded.ArrowLeft
import androidx.compose.material.icons.rounded.ArrowRight
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.SpaceBar
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import com.keyvoice.ai.asr.MemoryPolicy
import com.keyvoice.ai.asr.PausePunctuationMode
import com.keyvoice.ime.data.KeyVoiceSettings
import com.keyvoice.ime.data.KeyboardHeightLevel
import com.keyvoice.ime.data.KeyboardLayoutMode
import com.keyvoice.ime.data.WideLayoutMode

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsTab(
    settings: KeyVoiceSettings,
    onUpdate: ((KeyVoiceSettings) -> KeyVoiceSettings) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        // 1. キーボード入力
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader(
                icon = Icons.Rounded.Keyboard,
                title = "キーボード入力",
                subtitle = "変換・スワイプ・学習の動作を設定",
                accentColor = MaterialTheme.colorScheme.primary,
            )
            BrandCard {
                SwitchRow(
                    title = "ライブ変換（任意・リアルタイム自動変換）",
                    subtitle = "オフ（推奨）では通常どおり変換キー・候補タップで確定。オンにすると打鍵中に自動変換します",
                    checked = settings.enableLiveConversion,
                    onCheckedChange = { v -> onUpdate { it.copy(enableLiveConversion = v) } },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SwitchRow(
                    title = "12キー日本語スワイプ入力",
                    subtitle = "3キー以上を連続でなぞって単語を一括入力（通常の5方向フリックと併用可能）",
                    checked = settings.enableJapaneseSwipe,
                    onCheckedChange = { v -> onUpdate { it.copy(enableJapaneseSwipe = v) } },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SwitchRow(
                    title = "英字スワイプ入力（英語 QWERTY 限定）",
                    subtitle = "ABC モードでキー上をなぞって英単語を連続入力・候補バーから差し替え可能",
                    checked = settings.enableEnglishSwipe,
                    onCheckedChange = { v -> onUpdate { it.copy(enableEnglishSwipe = v) } },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SwitchRow(
                    title = "曖昧入力・Typo 候補を表示（曖）",
                    subtitle = "フリック誤爆・濁点抜け・文字転置・ローマ字 Typo を従来候補と併用",
                    checked = settings.enableFuzzyTyping,
                    onCheckedChange = { v -> onUpdate { it.copy(enableFuzzyTyping = v) } },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SwitchRow(
                    title = "ローカル LLM かな漢字変換（zenz）",
                    subtitle = "直前の文脈を踏まえた変換候補を非同期で追加（AIバッジ）",
                    checked = settings.enableZenzLlm,
                    onCheckedChange = { v -> onUpdate { it.copy(enableZenzLlm = v) } },
                )
            }
        }

        // 2. 音声入力
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader(
                icon = Icons.Rounded.Mic,
                title = "音声入力",
                subtitle = "起動動作とリアルタイム句点ルールを設定",
                accentColor = MaterialTheme.colorScheme.primary,
            )
            BrandCard {
                SwitchRow(
                    title = "音声入力モードを優先起動",
                    subtitle = "キーボードを開いたときに最初からローカル音声パネルを表示",
                    checked = settings.startInVoiceMode,
                    onCheckedChange = { v -> onUpdate { it.copy(startInVoiceMode = v) } },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SubsectionLabel("間（ポーズ）を自動で「。」に変換")
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    PausePunctuationMode.entries.forEach { mode ->
                        ChoiceChipPill(
                            label = mode.label,
                            selected = settings.pausePunctuation == mode,
                            onClick = { onUpdate { it.copy(pausePunctuation = mode) } },
                        )
                    }
                }
                Text(
                    text = settings.pausePunctuation.description,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // 3. レイアウト・外観・操作感
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader(
                icon = Icons.Rounded.Tune,
                title = "レイアウト・操作感",
                subtitle = "キーボード外観は端末のライト／ダーク設定に自動追従します",
                accentColor = MaterialTheme.colorScheme.secondary,
            )
            BrandCard {
                SwitchRow(
                    title = "キー触覚フィードバック",
                    subtitle = "打鍵・スワイプ・フリック確定時に軽いバイブレーションを返す",
                    checked = settings.hapticFeedback,
                    onCheckedChange = { v -> onUpdate { it.copy(hapticFeedback = v) } },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SubsectionLabel("キーボードの縦幅（高さ）")
                KeyboardHeightAdjuster(
                    currentPercent = settings.keyboardHeightPercent,
                    onCommitPercent = { percent ->
                        val clamped = KeyboardHeightLevel.clampPercent(percent)
                        val nearestPreset = KeyboardHeightLevel.entries.minByOrNull { kotlin.math.abs(it.percent - clamped) }
                            ?: KeyboardHeightLevel.STANDARD
                        onUpdate {
                            it.copy(
                                keyboardHeight = nearestPreset,
                                keyboardHeightPercent = clamped,
                            )
                        }
                    },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SubsectionLabel("デフォルトキーボード配列")
                listOf(
                    KeyboardLayoutMode.FLICK_12KEY,
                    KeyboardLayoutMode.QWERTY_EN,
                    KeyboardLayoutMode.QWERTY_JP,
                ).forEach { layout ->
                    RadioOptionRow(
                        title = layout.label,
                        subtitle = null,
                        selected = settings.defaultLayout == layout,
                        onClick = { onUpdate { it.copy(defaultLayout = layout) } },
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SubsectionLabel("ワイド画面レイアウト（Z Fold 等 >= 600dp）")
                WideLayoutMode.entries.forEach { mode ->
                    RadioOptionRow(
                        title = mode.label,
                        subtitle = mode.description,
                        selected = settings.wideLayout == mode,
                        onClick = { onUpdate { it.copy(wideLayout = mode) } },
                    )
                }
            }
        }

        // 4. パフォーマンス・メモリ
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader(
                icon = Icons.Rounded.Memory,
                title = "パフォーマンス・メモリ",
                subtitle = "音声モデルの常駐時間とメモリ解放タイミングを調整",
                accentColor = MaterialTheme.colorScheme.secondary,
            )
            BrandCard {
                MemoryPolicy.entries.forEach { policy ->
                    RadioOptionRow(
                        title = policy.label,
                        subtitle = null,
                        selected = settings.memoryPolicy == policy,
                        onClick = { onUpdate { it.copy(memoryPolicy = policy) } },
                    )
                }
            }
        }
    }
}

private const val BASE_KEYBOARD_HEIGHT_DP = 246f

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KeyboardHeightAdjuster(
    currentPercent: Int,
    onCommitPercent: (Int) -> Unit,
) {
    val density = LocalDensity.current
    val minPct = KeyboardHeightLevel.MIN_PERCENT.toFloat()
    val maxPct = KeyboardHeightLevel.MAX_PERCENT.toFloat()

    var draftPercent by remember { mutableFloatStateOf(currentPercent.toFloat()) }
    LaunchedEffect(currentPercent) {
        draftPercent = currentPercent.toFloat()
    }

    val displayPercent = draftPercent.roundToInt().coerceIn(
        KeyboardHeightLevel.MIN_PERCENT,
        KeyboardHeightLevel.MAX_PERCENT,
    )
    val scale = displayPercent / 100f
    val previewRowHeight = (54f * scale).dp
    val approxKeyboardDp = (BASE_KEYBOARD_HEIGHT_DP * scale).roundToInt()

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // 数値表示＋標準リセット
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = "$displayPercent%",
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Text(
                    text = "約 ${approxKeyboardDp} dp（実寸プレビュー）",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (displayPercent != KeyboardHeightLevel.DEFAULT_PERCENT) {
                TextButton(
                    onClick = {
                        draftPercent = KeyboardHeightLevel.DEFAULT_PERCENT.toFloat()
                        onCommitPercent(KeyboardHeightLevel.DEFAULT_PERCENT)
                    },
                ) {
                    Text("標準に戻す", fontSize = 12.sp)
                }
            }
        }

        // 摘んで上下にドラッグできる実寸キーボードプレビュー
        val frameShape = RoundedCornerShape(14.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(frameShape)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, frameShape)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)),
        ) {
            // ドラッグハンドル（ここを摘んで上下に動かす）
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f))
                    .pointerInput(Unit) {
                        detectVerticalDragGestures(
                            onDragEnd = {
                                onCommitPercent(draftPercent.roundToInt())
                            },
                            onDragCancel = {
                                onCommitPercent(draftPercent.roundToInt())
                            },
                            onVerticalDrag = { change, dragAmountPx ->
                                change.consume()
                                val dragDp = with(density) { dragAmountPx.toDp().value }
                                // 上へドラッグ(負)で高く、下へドラッグ(正)で低く。指の動きに1:1追従
                                val deltaPercent = (-dragDp / BASE_KEYBOARD_HEIGHT_DP) * 100f
                                draftPercent = (draftPercent + deltaPercent).coerceIn(minPct, maxPct)
                            },
                        )
                    }
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Box(
                    modifier = Modifier
                        .width(42.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Rounded.DragHandle,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = "つまんで上下に動かして高さを調整",
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }

            // 12キーフリック風ミニプレビュー（実際の rowHeight * scale と連動）
            val previewRows = listOf(
                listOf("voice", "あ", "か", "さ", "bs"),
                listOf("left", "た", "な", "は", "right"),
                listOf("123", "ま", "や", "ら", "space"),
                listOf("あ/A", "゛゜", "わ", "、。", "enter"),
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                previewRows.forEachIndexed { rIdx, row ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(previewRowHeight),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        row.forEachIndexed { cIdx, label ->
                            val isEdge = cIdx == 0 || cIdx == row.lastIndex
                            val isEnter = rIdx == previewRows.lastIndex && cIdx == row.lastIndex
                            val tint = if (isEnter) {
                                MaterialTheme.colorScheme.onPrimary
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            }
                            Box(
                                modifier = Modifier
                                    .weight(if (isEdge) 0.92f else 1f)
                                    .fillMaxHeight()
                                    .clip(if (isEnter) CircleShape else RoundedCornerShape(8.dp))
                                    .background(
                                        when {
                                            isEnter -> MaterialTheme.colorScheme.primary
                                            isEdge -> MaterialTheme.colorScheme.surfaceVariant
                                            else -> MaterialTheme.colorScheme.surface
                                        },
                                    ),
                                contentAlignment = Alignment.Center,
                            ) {
                                when (label) {
                                    "voice" -> Icon(Icons.Rounded.GraphicEq, contentDescription = "音声", tint = tint, modifier = Modifier.size(16.dp))
                                    "bs" -> Icon(Icons.AutoMirrored.Rounded.Backspace, contentDescription = "削除", tint = tint, modifier = Modifier.size(15.dp))
                                    "left" -> Icon(Icons.Rounded.ArrowLeft, contentDescription = "左", tint = tint, modifier = Modifier.size(19.dp))
                                    "right" -> Icon(Icons.Rounded.ArrowRight, contentDescription = "右", tint = tint, modifier = Modifier.size(19.dp))
                                    "space" -> Icon(Icons.Rounded.SpaceBar, contentDescription = "空白", tint = tint, modifier = Modifier.size(16.dp))
                                    "enter" -> Icon(Icons.AutoMirrored.Rounded.KeyboardReturn, contentDescription = "改行", tint = tint, modifier = Modifier.size(16.dp))
                                    else -> Text(
                                        text = label,
                                        fontSize = if (isEdge) 11.sp else 14.sp,
                                        fontWeight = FontWeight.Medium,
                                        color = tint,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // 微調整用スライダー
        Slider(
            value = draftPercent,
            onValueChange = { draftPercent = it },
            onValueChangeFinished = {
                onCommitPercent(draftPercent.roundToInt())
            },
            valueRange = minPct..maxPct,
            modifier = Modifier.fillMaxWidth(),
        )

        // プリセットチップ
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            KeyboardHeightLevel.entries.forEach { level ->
                ChoiceChipPill(
                    label = "${level.label} (${level.percent}%)",
                    selected = displayPercent == level.percent,
                    onClick = {
                        draftPercent = level.percent.toFloat()
                        onCommitPercent(level.percent)
                    },
                )
            }
        }
    }
}
