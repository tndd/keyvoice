package com.keyvoice.ime.ime.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.automirrored.rounded.KeyboardReturn
import androidx.compose.material.icons.rounded.KeyboardCapslock
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Mic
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
import com.keyvoice.ime.data.KeyboardLayoutMode

private val qwertyRow1 = listOf('q', 'w', 'e', 'r', 't', 'y', 'u', 'i', 'o', 'p')
private val qwertyRow2 = listOf('a', 's', 'd', 'f', 'g', 'h', 'j', 'k', 'l')
private val qwertyRow3 = listOf('z', 'x', 'c', 'v', 'b', 'n', 'm')

private val symbolRow1 = listOf('1', '2', '3', '4', '5', '6', '7', '8', '9', '0')
private val symbolRow2 = listOf('@', '#', '_', '&', '-', '+', '(', ')', '/', ':')
private val symbolRow3 = listOf('「', '」', '、', '。', '？', '！', '・', '〜')

/**
 * QWERTY（日本語ローマ字 / 英数 / 記号）キーボード。
 * splitMode = true のとき、Galaxy Z Fold 7 メイン画面向けに左右分割配列＋中央マイクボタンを描画する。
 */
@Composable
fun QwertyKeyboard(
    layoutMode: KeyboardLayoutMode,
    splitMode: Boolean,
    shiftActive: Boolean,
    hasComposing: Boolean,
    onQwertyChar: (Char) -> Unit,
    onDirectText: (String) -> Unit,
    onBackspace: () -> Unit,
    onSpace: () -> Unit,
    onEnter: () -> Unit,
    onShift: () -> Unit,
    onCycleLayout: () -> Unit,
    onToggleSymbols: () -> Unit,
    onToggleVoice: () -> Unit,
    onSwitchToNextIme: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isSymbols = layoutMode == KeyboardLayoutMode.SYMBOLS
    val row1 = if (isSymbols) symbolRow1 else qwertyRow1
    val row2 = if (isSymbols) symbolRow2 else qwertyRow2
    val row3 = if (isSymbols) symbolRow3 else qwertyRow3

    Column(
        modifier = modifier
            .background(KeyVoiceColors.Background)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        // Row 1
        QwertyKeyRow(
            keys = row1,
            splitIndex = if (splitMode) 5 else -1,
            shiftActive = shiftActive && layoutMode == KeyboardLayoutMode.QWERTY_EN,
            centerSlot = null,
            onChar = { ch ->
                if (isSymbols) onDirectText(ch.toString()) else onQwertyChar(ch)
            },
        )

        // Row 2
        QwertyKeyRow(
            keys = row2,
            splitIndex = if (splitMode) 5 else -1,
            shiftActive = shiftActive && layoutMode == KeyboardLayoutMode.QWERTY_EN,
            centerSlot = if (splitMode) {
                {
                    ActionKeyBox(
                        modifier = Modifier
                            .width(56.dp)
                            .fillMaxHeight(),
                        background = KeyVoiceColors.ActionKey,
                        onClick = onToggleVoice,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Mic,
                            contentDescription = "音声",
                            tint = KeyVoiceColors.PrimaryAccent,
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }
            } else {
                null
            },
            onChar = { ch ->
                if (isSymbols) onDirectText(ch.toString()) else onQwertyChar(ch)
            },
        )

        // Row 3: [Shift/123] [keys...] [BS]
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            ActionKeyBox(
                modifier = Modifier
                    .weight(1.3f)
                    .fillMaxHeight(),
                background = if (shiftActive) KeyVoiceColors.PrimaryAccent else KeyVoiceColors.SurfaceBar,
                onClick = if (isSymbols) onCycleLayout else onShift,
            ) {
                if (isSymbols) {
                    Text("かな", color = KeyVoiceColors.TextPrimary, fontSize = 12.sp)
                } else {
                    Icon(
                        imageVector = Icons.Rounded.KeyboardCapslock,
                        contentDescription = "Shift",
                        tint = if (shiftActive) Color(0xFF0F172A) else KeyVoiceColors.TextPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }

            row3.forEachIndexed { idx, ch ->
                if (splitMode && idx == row3.size / 2) {
                    Spacer(Modifier.width(56.dp))
                }
                val label = if (shiftActive && layoutMode == KeyboardLayoutMode.QWERTY_EN) {
                    ch.uppercaseChar().toString()
                } else {
                    ch.toString()
                }
                CharKeyBox(
                    label = label,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    onClick = {
                        if (isSymbols) onDirectText(ch.toString()) else onQwertyChar(ch)
                    },
                )
            }

            ActionKeyBox(
                modifier = Modifier
                    .weight(1.3f)
                    .fillMaxHeight(),
                onClick = onBackspace,
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Backspace,
                    contentDescription = "削除",
                    tint = KeyVoiceColors.TextPrimary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        // Row 4: [切替] [記号] [IME] [スペース/変換] [ー/。] [確定/改行]
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(48.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            ActionKeyBox(
                modifier = Modifier
                    .weight(1.2f)
                    .fillMaxHeight(),
                onClick = onCycleLayout,
            ) {
                Text(
                    text = layoutMode.label,
                    color = KeyVoiceColors.TextPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                )
            }

            ActionKeyBox(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                onClick = onToggleSymbols,
            ) {
                Text(
                    text = if (isSymbols) "ABC" else "123",
                    color = KeyVoiceColors.TextPrimary,
                    fontSize = 12.sp,
                )
            }

            ActionKeyBox(
                modifier = Modifier
                    .weight(0.9f)
                    .fillMaxHeight(),
                onClick = onSwitchToNextIme,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Language,
                    contentDescription = "IME切替",
                    tint = KeyVoiceColors.TextSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }

            ActionKeyBox(
                modifier = Modifier
                    .weight(3.2f)
                    .fillMaxHeight(),
                background = KeyVoiceColors.KeyBackground,
                onClick = onSpace,
            ) {
                Text(
                    text = when {
                        hasComposing -> "変換"
                        layoutMode == KeyboardLayoutMode.QWERTY_EN -> "Space"
                        else -> "スペース"
                    },
                    color = if (hasComposing) KeyVoiceColors.PrimaryAccent else KeyVoiceColors.TextSecondary,
                    fontSize = 13.sp,
                    fontWeight = if (hasComposing) FontWeight.Bold else FontWeight.Normal,
                )
            }

            ActionKeyBox(
                modifier = Modifier
                    .weight(0.9f)
                    .fillMaxHeight(),
                onClick = { onDirectText(if (layoutMode == KeyboardLayoutMode.QWERTY_EN) "." else "。") },
            ) {
                Text(
                    text = if (layoutMode == KeyboardLayoutMode.QWERTY_EN) "." else "。",
                    color = KeyVoiceColors.TextPrimary,
                    fontSize = 16.sp,
                )
            }

            ActionKeyBox(
                modifier = Modifier
                    .weight(1.5f)
                    .fillMaxHeight(),
                background = if (hasComposing) KeyVoiceColors.PrimaryAccent else KeyVoiceColors.ActionKey,
                onClick = onEnter,
            ) {
                if (hasComposing) {
                    Text(
                        text = "確定",
                        color = Color(0xFF0F172A),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                    )
                } else {
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.KeyboardReturn,
                        contentDescription = "改行",
                        tint = KeyVoiceColors.TextPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun QwertyKeyRow(
    keys: List<Char>,
    splitIndex: Int,
    shiftActive: Boolean,
    centerSlot: (@Composable () -> Unit)?,
    onChar: (Char) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        keys.forEachIndexed { idx, ch ->
            if (splitIndex > 0 && idx == splitIndex) {
                if (centerSlot != null) {
                    centerSlot()
                } else {
                    Spacer(Modifier.width(56.dp))
                }
            }
            val label = if (shiftActive) ch.uppercaseChar().toString() else ch.toString()
            CharKeyBox(
                label = label,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                onClick = { onChar(ch) },
            )
        }
    }
}

@Composable
private fun CharKeyBox(
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(KeyVoiceColors.KeyBackground)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = KeyVoiceColors.TextPrimary,
            fontSize = 17.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}
