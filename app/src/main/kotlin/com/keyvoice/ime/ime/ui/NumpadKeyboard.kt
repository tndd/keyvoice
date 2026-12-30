package com.keyvoice.ime.ime.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.automirrored.rounded.KeyboardReturn
import androidx.compose.material.icons.rounded.ArrowLeft
import androidx.compose.material.icons.rounded.ArrowRight
import androidx.compose.material.icons.rounded.SpaceBar
import com.keyvoice.ime.ui.KeyVoiceIcons
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val numpadDigitGrid = listOf(
    listOf("1", "2", "3"),
    listOf("4", "5", "6"),
    listOf("7", "8", "9"),
    listOf("-", "0", "."),
)

private val numpadSymbolGrid = listOf(
    listOf("@", "#", "&", "%", "¥"),
    listOf("-", "_", "/", ":", ";"),
    listOf("(", ")", "[", "]", "="),
    listOf("「", "」", "・", "？", "！"),
)

/**
 * 3×4 テンキー＋記号トグル配列。
 * 左右のアクション列（左: 音声入力 / ◀ / & / あ/A、右: ⌫ / ▶ / ␣ / 青丸↵）を 12キーと完全統一。
 */
@Composable
fun NumpadKeyboard(
    heightScale: Float,
    onDirectText: (String) -> Unit,
    onBackspace: () -> Unit,
    onMoveCursor: (Int, Boolean) -> Unit,
    onSpace: () -> Unit,
    onEnter: () -> Unit,
    onBackToKana: () -> Unit,
    onOpenQuickMenu: () -> Unit,
    onToggleVoice: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = KeyVoiceColors
    var symbolsMode by remember { mutableStateOf(false) }
    val rowHeight = (54f * heightScale).dp
    val grid = if (symbolsMode) numpadSymbolGrid else numpadDigitGrid

    Column(
        modifier = modifier
            .background(colors.background)
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        for (rowIdx in 0..3) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(rowHeight),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // 左アクション列（12キーと完全統一）
                when (rowIdx) {
                    0 -> ActionKeyBox(
                        modifier = Modifier.weight(0.92f).fillMaxHeight(),
                        onClick = onToggleVoice,
                    ) {
                        Icon(
                            imageVector = KeyVoiceIcons.VoiceWave,
                            contentDescription = "音声入力",
                            tint = colors.secondaryAccent,
                            modifier = Modifier.size(22.dp),
                        )
                    }

                    1 -> CursorKeyBox(
                        modifier = Modifier.weight(0.92f).fillMaxHeight(),
                        direction = -1, onMove = onMoveCursor,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ArrowLeft,
                            contentDescription = "カーソル左",
                            tint = colors.textPrimary,
                            modifier = Modifier.size(38.dp),
                        )
                    }

                    2 -> ActionKeyBox(
                        modifier = Modifier.weight(0.92f).fillMaxHeight(),
                        background = if (symbolsMode) colors.primaryContainer else colors.actionKey,
                        onClick = { symbolsMode = !symbolsMode },
                    ) {
                        Text(
                            text = if (symbolsMode) "123" else "&",
                            color = if (symbolsMode) colors.primaryAccent else colors.textPrimary,
                            fontSize = if (symbolsMode) 13.sp else 17.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }

                    else -> LongPressActionKeyBox(
                        modifier = Modifier.weight(0.92f).fillMaxHeight(),
                        onClick = onBackToKana,
                        onLongPress = onOpenQuickMenu,
                    ) {
                        Text(
                            text = "あ/A",
                            color = colors.textPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }

                // 中央 3列
                for (label in grid[rowIdx]) {
                    ActionKeyBox(
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        background = colors.keyBackground,
                        pressedBackground = colors.keyPressed,
                        onClick = { onDirectText(label) },
                    ) {
                        Text(
                            text = label,
                            color = colors.textPrimary,
                            fontSize = if (symbolsMode) 19.sp else 22.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }

                // 右アクション列（12キーと完全統一）
                when (rowIdx) {
                    0 -> RepeatableActionKeyBox(
                        modifier = Modifier.weight(0.92f).fillMaxHeight(),
                        onTrigger = onBackspace,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Backspace,
                            contentDescription = "削除",
                            tint = colors.textPrimary,
                            modifier = Modifier.size(21.dp),
                        )
                    }

                    1 -> CursorKeyBox(
                        modifier = Modifier.weight(0.92f).fillMaxHeight(),
                        direction = 1, onMove = onMoveCursor,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.ArrowRight,
                            contentDescription = "カーソル右",
                            tint = colors.textPrimary,
                            modifier = Modifier.size(38.dp),
                        )
                    }

                    2 -> ActionKeyBox(
                        modifier = Modifier.weight(0.92f).fillMaxHeight(),
                        onClick = onSpace,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SpaceBar,
                            contentDescription = "空白",
                            tint = colors.textPrimary,
                            modifier = Modifier.size(21.dp),
                        )
                    }

                    else -> ActionKeyBox(
                        modifier = Modifier.weight(0.92f).fillMaxHeight(),
                        shape = CircleShape,
                        background = colors.primaryAccent,
                        pressedBackground = colors.primaryAccent.copy(alpha = 0.85f),
                        onClick = onEnter,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardReturn,
                            contentDescription = "改行",
                            tint = colors.onPrimaryAccent,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                }
            }
        }
    }
}
