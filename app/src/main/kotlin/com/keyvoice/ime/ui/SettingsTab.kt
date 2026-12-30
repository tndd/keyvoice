package com.keyvoice.ime.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    KeyboardHeightLevel.entries.forEach { level ->
                        ChoiceChipPill(
                            label = "${level.label} (${level.percent}%)",
                            selected = settings.keyboardHeight == level,
                            onClick = { onUpdate { it.copy(keyboardHeight = level) } },
                        )
                    }
                }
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
