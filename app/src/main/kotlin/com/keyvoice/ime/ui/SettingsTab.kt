package com.keyvoice.ime.ui

import com.keyvoice.ime.data.ToolbarItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.Checkbox
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.OpenInFull
import androidx.compose.material.icons.rounded.SpaceBar
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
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
    onOpenFullSizeHeightAdjuster: () -> Unit = {},
) {
    val commitHeightPercent: (Int) -> Unit = { percent ->
        val clamped = KeyboardHeightLevel.clampPercent(percent)
        val nearestPreset = KeyboardHeightLevel.entries.minByOrNull { kotlin.math.abs(it.percent - clamped) }
            ?: KeyboardHeightLevel.STANDARD
        onUpdate {
            it.copy(
                keyboardHeight = nearestPreset,
                keyboardHeightPercent = clamped,
            )
        }
    }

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
                PersonalWords()
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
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
                icon = KeyVoiceIcons.VoiceWave,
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
                if (settings.screen.isNotEmpty()) {
                    SwitchRow(
                        title = "Fold の画面別設定",
                        subtitle = if (!settings.separateScreens) "共通設定を使用中" else
                            if (settings.screen == "inner") "内側画面を編集中" else "カバー画面を編集中",
                        checked = settings.separateScreens,
                        onCheckedChange = { enabled -> onUpdate { it.copy(separateScreens = enabled) } },
                    )
                }
                var distance by remember(settings.flickDistanceDp) {
                    mutableFloatStateOf(settings.flickDistanceDp.toFloat())
                }
                SubsectionLabel("フリックの移動距離　${distance.roundToInt()} dp")
                Slider(
                    value = distance,
                    onValueChange = { distance = it },
                    valueRange = 10f..42f,
                    steps = 15,
                    onValueChangeFinished = {
                        val value = distance.roundToInt()
                        onUpdate { it.copy(flickDistanceDp = value) }
                    },
                )
                val sharedNote = if (settings.separateScreens && settings.screen.isNotEmpty()) "（全画面共通）" else ""
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SubsectionLabel("矢印キーの長押し$sharedNote")
                DialAdjuster("反復開始", settings.repeatDelayMs, 300..2000, "ms", step = 50) { n -> onUpdate { it.copy(repeatDelayMs = n) } }
                if (settings.repeatDelayMs <= settings.guideDelayMs) {
                    Text(
                        "ガイド表示前または同時に移動を開始します",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary,
                    )
                }
                androidx.compose.material3.TextButton(onClick = {
                    onUpdate { it.copy(repeatDelayMs = 800) }
                }) { Text("反復開始を標準に戻す") }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SubsectionLabel("フリックガイド")
                DialAdjuster("表示まで$sharedNote", settings.guideDelayMs, 0..1500, "ms", step = 50) { n -> onUpdate { it.copy(guideDelayMs = n) } }
                DialAdjuster("直径", settings.dialDiameter, 90..156, "dp") { n -> onUpdate { it.copy(dialDiameter = n) } }
                DialAdjuster("背景の不透明度", settings.dialOpacity, 45..100, "%") { n -> onUpdate { it.copy(dialOpacity = n) } }
                DialAdjuster("表示距離（1段 = 100%）", settings.dialDistance, 50..180, "%") { n -> onUpdate { it.copy(dialDistance = n) } }
                com.keyvoice.ime.ime.ui.DialPreview(settings)
                androidx.compose.material3.TextButton(onClick = {
                    onUpdate { it.copy(dialDiameter = 114, dialOpacity = 100, dialDistance = 100, guideDelayMs = 500) }
                }) { Text("ガイドを標準に戻す") }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SubsectionLabel("クリップボード履歴の自動消去$sharedNote")
                val choices = mapOf(-1 to "履歴を無効化", 0 to "期限なし", 1 to "1分", 5 to "5分", 15 to "15分", 60 to "1時間")
                for ((minutes, label) in choices) {
                    RadioOptionRow(label, null, settings.clipMinutes == minutes) {
                        onUpdate { it.copy(clipMinutes = minutes) }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SubsectionLabel("キーボードの縦幅（高さ）")
                KeyboardHeightAdjuster(
                    currentPercent = settings.keyboardHeightPercent,
                    onCommitPercent = commitHeightPercent,
                    onOpenFullSize = onOpenFullSizeHeightAdjuster,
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
                SubsectionLabel("ワイド画面レイアウト（幅600dp以上）")
                WideLayoutMode.entries.forEach { mode ->
                    RadioOptionRow(
                        title = mode.label,
                        subtitle = mode.description,
                        selected = settings.wideLayout == mode,
                        onClick = { onUpdate { it.copy(wideLayout = mode) } },
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SubsectionLabel("横画面の12キーの位置")
                for ((left, label) in listOf(false to "右に寄せる", true to "左に寄せる")) {
                    RadioOptionRow(label, null, settings.landscapeKeysLeft == left) {
                        onUpdate { it.copy(landscapeKeysLeft = left) }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SubsectionLabel("ツールバーの項目と順序")
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(settings.showMenuButton, onCheckedChange = { shown -> onUpdate { it.copy(showMenuButton = shown) } })
                    Text("左端の機能一覧ボタン（四角のアイコン）")
                }
                ToolbarEditor(settings.toolbar) { items -> onUpdate { it.copy(toolbar = items) } }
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

private const val KEY_ROW_BASE_HEIGHT_DP = 64.8f
private const val KEY_ROW_COUNT = 4
private const val KEY_VERTICAL_INSETS_DP = 30f // 上下padding(6*2) + 行間(6*3)
private const val SCALABLE_KEYS_HEIGHT_DP = KEY_ROW_BASE_HEIGHT_DP * KEY_ROW_COUNT
private const val TOP_STRIP_HEIGHT_DP = 42f

internal fun calculateTotalKeyboardHeightDp(scale: Float): Int =
    (SCALABLE_KEYS_HEIGHT_DP * scale + KEY_VERTICAL_INSETS_DP + TOP_STRIP_HEIGHT_DP).roundToInt()

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KeyboardHeightAdjuster(
    currentPercent: Int,
    onCommitPercent: (Int) -> Unit,
    onOpenFullSize: () -> Unit,
) {
    val density = LocalDensity.current
    val screenWidthDp = LocalConfiguration.current.screenWidthDp.toFloat().coerceAtLeast(1f)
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
    val totalRealKeyboardDp = calculateTotalKeyboardHeightDp(scale)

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
                    text = "全体 約 ${totalRealKeyboardDp} dp",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(
                enabled = displayPercent != KeyboardHeightLevel.DEFAULT_PERCENT,
                onClick = {
                    draftPercent = KeyboardHeightLevel.DEFAULT_PERCENT.toFloat()
                    onCommitPercent(KeyboardHeightLevel.DEFAULT_PERCENT)
                },
            ) {
                Text("標準に戻す", fontSize = 12.sp)
            }
        }

        // カード内プレビュー：実際の画面幅との比率(widthRatio)を掛けて実物と100%同じ縦横比に揃える
        val frameShape = RoundedCornerShape(14.dp)
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .clip(frameShape)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, frameShape)
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)),
        ) {
            val widthRatio = (maxWidth.value / screenWidthDp).coerceIn(0.5f, 1.0f)
            val previewRowHeight = (54f * scale * widthRatio).dp
            val previewPad = (6f * widthRatio).dp
            val previewStripHeight = (TOP_STRIP_HEIGHT_DP * widthRatio).dp

            val maxRows = (SCALABLE_KEYS_HEIGHT_DP * maxPct / 100f * widthRatio).dp
            Column(
                modifier = Modifier.fillMaxWidth()
                    .height(maxRows + previewPad * 5 + previewStripHeight.coerceAtLeast(32.dp)),
                verticalArrangement = Arrangement.Bottom,
            ) {
                // ドラッグハンドル（ここを摘んで上下に動かす）
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(previewStripHeight.coerceAtLeast(32.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f))
                        .pointerInput(widthRatio) {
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
                                    val effectiveBase = SCALABLE_KEYS_HEIGHT_DP * widthRatio
                                    val deltaPercent = (-dragDp / effectiveBase) * 100f
                                    draftPercent = (draftPercent + deltaPercent).coerceIn(minPct, maxPct)
                                },
                            )
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .width(38.dp)
                            .height(3.5.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.7f)),
                    )
                    Spacer(Modifier.height(2.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DragHandle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(13.dp),
                        )
                        Text(
                            text = "上下ドラッグで調整（実物比率プレビュー）",
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }

                // 12キーフリック風プレビュー（横幅×縦幅を実物と同一比率で描画）
                KeyboardPreviewKeysGrid(
                    rowHeight = previewRowHeight,
                    pad = previewPad,
                    fontScale = widthRatio,
                )
            }
        }

        // 画面下部に実物フルサイズで出して調整するボタン
        FilledTonalButton(
            onClick = onOpenFullSize,
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(
                imageVector = Icons.Rounded.OpenInFull,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text("画面下部の実寸キーボードで確認・調整", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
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

/**
 * 画面最下部に実際の IME と同一の横幅 100% × 実寸縦幅で表示し、
 * 上端ハンドルを摘んで高さを確認・調整できるオーバーレイ。
 */
@Composable
fun FullSizeKeyboardHeightOverlay(
    currentPercent: Int,
    onCommitPercent: (Int) -> Unit,
    onDismiss: () -> Unit,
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
    val realRowHeight = (KEY_ROW_BASE_HEIGHT_DP * scale).dp
    val totalRealDp = calculateTotalKeyboardHeightDp(scale)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.42f))
            .clickable(onClick = {
                onCommitPercent(displayPercent)
                onDismiss()
            }),
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .navigationBarsPadding()
                .clickable(enabled = false) {},
        ) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(TOP_STRIP_HEIGHT_DP.dp)
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .pointerInput(Unit) {
                        detectVerticalDragGestures(
                            onDragEnd = { onCommitPercent(draftPercent.roundToInt()) },
                            onDragCancel = { onCommitPercent(draftPercent.roundToInt()) },
                            onVerticalDrag = { change, dragAmountPx ->
                                change.consume()
                                val dragDp = with(density) { dragAmountPx.toDp().value }
                                val deltaPercent = (-dragDp / SCALABLE_KEYS_HEIGHT_DP) * 100f
                                draftPercent = (draftPercent + deltaPercent).coerceIn(minPct, maxPct)
                            },
                        )
                    }
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .width(28.dp)
                        .height(4.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.75f)),
                )
                Text(
                    text = "↕ 実寸 $displayPercent%（約 ${totalRealDp} dp）",
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f),
                )
                TextButton(
                    onClick = {
                        draftPercent = KeyboardHeightLevel.DEFAULT_PERCENT.toFloat()
                        onCommitPercent(KeyboardHeightLevel.DEFAULT_PERCENT)
                    },
                ) {
                    Text("標準", fontSize = 12.sp)
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.primary)
                        .clickable {
                            onCommitPercent(displayPercent)
                            onDismiss()
                        }
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                ) {
                    Text(
                        text = "完了",
                        color = MaterialTheme.colorScheme.onPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            KeyboardPreviewKeysGrid(
                rowHeight = realRowHeight,
                pad = 6.dp,
                fontScale = 1f,
            )
        }
    }
}

@Composable
private fun KeyboardPreviewKeysGrid(
    rowHeight: androidx.compose.ui.unit.Dp,
    pad: androidx.compose.ui.unit.Dp,
    fontScale: Float,
) {
    val previewRows = listOf(
        listOf("voice", "あ", "か", "さ", "bs"),
        listOf("left", "た", "な", "は", "right"),
        listOf("123", "ま", "や", "ら", "space"),
        listOf("あ/A", "゛゜", "わ", "、。", "enter"),
    )
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = pad, vertical = pad),
        verticalArrangement = Arrangement.spacedBy(pad),
    ) {
        previewRows.forEachIndexed { rIdx, row ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(rowHeight),
                horizontalArrangement = Arrangement.spacedBy(pad),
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
                            .clip(if (isEnter) CircleShape else RoundedCornerShape((10f * fontScale).dp))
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
                            "voice" -> Icon(KeyVoiceIcons.VoiceWave, contentDescription = "音声", tint = tint, modifier = Modifier.size((21f * fontScale).dp))
                            "bs" -> Icon(Icons.AutoMirrored.Rounded.Backspace, contentDescription = "削除", tint = tint, modifier = Modifier.size((20f * fontScale).dp))
                            "left" -> Icon(Icons.Rounded.ArrowLeft, contentDescription = "左", tint = tint, modifier = Modifier.size((24f * fontScale).dp))
                            "right" -> Icon(Icons.Rounded.ArrowRight, contentDescription = "右", tint = tint, modifier = Modifier.size((24f * fontScale).dp))
                            "space" -> Icon(Icons.Rounded.SpaceBar, contentDescription = "空白", tint = tint, modifier = Modifier.size((20f * fontScale).dp))
                            "enter" -> Icon(Icons.AutoMirrored.Rounded.KeyboardReturn, contentDescription = "改行", tint = tint, modifier = Modifier.size((20f * fontScale).dp))
                            else -> Text(
                                text = label,
                                fontSize = (if (isEdge) 13f else 18f).times(fontScale).sp,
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

/** 表示中の項目を左から順に並べ、非表示の項目は後ろに置く。 */
@Composable
private fun ToolbarEditor(shown: List<ToolbarItem>, save: (List<ToolbarItem>) -> Unit) {
    fun move(index: Int, to: Int) = save(shown.toMutableList().apply { add(to, removeAt(index)) })
    (shown + (ToolbarItem.entries - shown.toSet())).forEach { item ->
        val index = shown.indexOf(item)
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(index >= 0, onCheckedChange = { save(if (it) shown + item else shown - item) })
            Text(item.label, Modifier.weight(1f))
            IconButton(onClick = { move(index, index - 1) }, enabled = index > 0) {
                Icon(Icons.Rounded.KeyboardArrowUp, "${item.label}を左へ")
            }
            IconButton(onClick = { move(index, index + 1) }, enabled = index >= 0 && index < shown.lastIndex) {
                Icon(Icons.Rounded.KeyboardArrowDown, "${item.label}を右へ")
            }
        }
    }
}

@Composable
private fun DialAdjuster(label: String, value: Int, range: IntRange, unit: String, step: Int = 1, save: (Int) -> Unit) {
    var draft by remember(value) { mutableFloatStateOf(value.toFloat()) }
    val steps = if (step > 1) ((range.last - range.first) / step - 1).coerceAtLeast(0) else 0
    fun snapped() = if (step > 1) {
        val offset = ((draft - range.first) / step).roundToInt() * step
        (range.first + offset).coerceIn(range.first, range.last)
    } else draft.roundToInt()
    SubsectionLabel("$label　${snapped()} $unit")
    Slider(
        value = draft,
        onValueChange = { draft = it },
        valueRange = range.first.toFloat()..range.last.toFloat(),
        steps = steps,
        onValueChangeFinished = { save(snapped()) },
    )
}
