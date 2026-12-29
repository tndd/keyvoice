package com.keyvoice.ime.ime.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.automirrored.rounded.KeyboardReturn
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.SpaceBar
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.keyvoice.ime.data.KeyboardLayoutMode
import kotlin.math.abs

private data class FlickKeySpec(
    val center: Char,
    val left: Char?,
    val up: Char?,
    val right: Char?,
    val down: Char?,
    val hint: String,
)

private val flickGrid: List<List<FlickKeySpec>> = listOf(
    listOf(
        FlickKeySpec('あ', 'い', 'う', 'え', 'お', "い う え お"),
        FlickKeySpec('か', 'き', 'く', 'け', 'こ', "き く け こ"),
        FlickKeySpec('さ', 'し', 'す', 'せ', 'そ', "し す せ そ"),
    ),
    listOf(
        FlickKeySpec('た', 'ち', 'つ', 'て', 'と', "ち つ て と"),
        FlickKeySpec('な', 'に', 'ぬ', 'ね', 'の', "に ぬ ね の"),
        FlickKeySpec('は', 'ひ', 'ふ', 'へ', 'ほ', "ひ ふ へ ほ"),
    ),
    listOf(
        FlickKeySpec('ま', 'み', 'む', 'め', 'も', "み む め も"),
        FlickKeySpec('や', '「', 'ゆ', '」', 'よ', "ゆ よ"),
        FlickKeySpec('ら', 'り', 'る', 'れ', 'ろ', "り る れ ろ"),
    ),
    listOf(
        FlickKeySpec('わ', 'を', 'ん', 'ー', '〜', "を ん ー"),
    ),
)

/**
 * 12キー 5方向フリック日本語キーボード。
 * Z Fold 7 の片手カバー画面でも、メイン画面の左側ドックでも快適に打てる設計。
 */
@Composable
fun FlickKeyboard(
    hasComposing: Boolean,
    onFlickChar: (Char) -> Unit,
    onDirectText: (String) -> Unit,
    onCycleModifier: () -> Unit,
    onBackspace: () -> Unit,
    onSpace: () -> Unit,
    onEnter: () -> Unit,
    onCycleLayout: () -> Unit,
    onSwitchSymbols: () -> Unit,
    onToggleVoice: () -> Unit,
    onSwitchToNextIme: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .background(KeyVoiceColors.Background)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        // 1〜3行目
        for (rowIdx in 0..2) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(54.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                // 左アクション列
                when (rowIdx) {
                    0 -> ActionKeyBox(
                        modifier = Modifier.weight(0.85f).fillMaxHeight(),
                        onClick = onToggleVoice,
                        background = KeyVoiceColors.ActionKey,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Mic,
                            contentDescription = "音声入力",
                            tint = KeyVoiceColors.PrimaryAccent,
                            modifier = Modifier.size(22.dp),
                        )
                    }

                    1 -> ActionKeyBox(
                        modifier = Modifier.weight(0.85f).fillMaxHeight(),
                        onClick = onCycleLayout,
                    ) {
                        Text(
                            text = "あ/A",
                            color = KeyVoiceColors.TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }

                    2 -> ActionKeyBox(
                        modifier = Modifier.weight(0.85f).fillMaxHeight(),
                        onClick = onSwitchSymbols,
                    ) {
                        Text(
                            text = "記号",
                            color = KeyVoiceColors.TextPrimary,
                            fontSize = 13.sp,
                        )
                    }
                }

                // 中央 3列フリックキー
                for (spec in flickGrid[rowIdx]) {
                    FlickKeyButton(
                        spec = spec,
                        onCommitChar = onFlickChar,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    )
                }

                // 右アクション列
                when (rowIdx) {
                    0 -> ActionKeyBox(
                        modifier = Modifier.weight(0.95f).fillMaxHeight(),
                        onClick = onBackspace,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Backspace,
                            contentDescription = "削除",
                            tint = KeyVoiceColors.TextPrimary,
                            modifier = Modifier.size(20.dp),
                        )
                    }

                    1 -> ActionKeyBox(
                        modifier = Modifier.weight(0.95f).fillMaxHeight(),
                        onClick = onSpace,
                    ) {
                        if (hasComposing) {
                            Text(
                                text = "変換",
                                color = KeyVoiceColors.PrimaryAccent,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Rounded.SpaceBar,
                                contentDescription = "空白",
                                tint = KeyVoiceColors.TextPrimary,
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }

                    2 -> ActionKeyBox(
                        modifier = Modifier.weight(0.95f).fillMaxHeight(),
                        onClick = { onDirectText("、") },
                    ) {
                        Text(
                            text = "、。",
                            color = KeyVoiceColors.TextPrimary,
                            fontSize = 15.sp,
                        )
                    }
                }
            }
        }

        // 4行目: [IME切替] [゛゜小] [わをん] [、。？！フリック] [確定/改行]
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(54.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            ActionKeyBox(
                modifier = Modifier.weight(0.85f).fillMaxHeight(),
                onClick = onSwitchToNextIme,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Language,
                    contentDescription = "IME切替",
                    tint = KeyVoiceColors.TextSecondary,
                    modifier = Modifier.size(20.dp),
                )
            }

            ActionKeyBox(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                onClick = onCycleModifier,
                background = KeyVoiceColors.KeyBackground,
            ) {
                Text(
                    text = "゛゜小",
                    color = KeyVoiceColors.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                )
            }

            FlickKeyButton(
                spec = flickGrid[3][0],
                onCommitChar = onFlickChar,
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )

            FlickKeyButton(
                spec = FlickKeySpec('。', '、', '？', '！', '…', "、 ？ ！"),
                onCommitChar = { ch -> onDirectText(ch.toString()) },
                modifier = Modifier.weight(1f).fillMaxHeight(),
            )

            ActionKeyBox(
                modifier = Modifier.weight(0.95f).fillMaxHeight(),
                onClick = onEnter,
                background = if (hasComposing) KeyVoiceColors.PrimaryAccent else KeyVoiceColors.ActionKey,
            ) {
                if (hasComposing) {
                    Text(
                        text = "確定",
                        color = Color(0xFF0F172A),
                        fontSize = 14.sp,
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
private fun FlickKeyButton(
    spec: FlickKeySpec,
    onCommitChar: (Char) -> Unit,
    modifier: Modifier = Modifier,
) {
    var activeChar by remember(spec) { mutableStateOf<Char?>(null) }

    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (activeChar != null) KeyVoiceColors.KeyPressed else KeyVoiceColors.KeyBackground)
            .pointerInput(spec) {
                detectTapGestures(
                    onPress = {
                        activeChar = spec.center
                        val released = tryAwaitRelease()
                        activeChar = null
                        if (released) {
                            onCommitChar(spec.center)
                        }
                    }
                )
            }
            .pointerInput(spec) {
                var totalX = 0f
                var totalY = 0f
                val thresholdPx = 32f
                detectDragGestures(
                    onDragStart = {
                        totalX = 0f
                        totalY = 0f
                        activeChar = spec.center
                    },
                    onDrag = { change, dragAmount ->
                        change.consume()
                        totalX += dragAmount.x
                        totalY += dragAmount.y
                        activeChar = resolveFlickChar(spec, totalX, totalY, thresholdPx)
                    },
                    onDragEnd = {
                        val chosen = resolveFlickChar(spec, totalX, totalY, thresholdPx)
                        activeChar = null
                        onCommitChar(chosen)
                    },
                    onDragCancel = {
                        activeChar = null
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        if (activeChar != null) {
            Text(
                text = activeChar.toString(),
                color = KeyVoiceColors.PrimaryAccent,
                fontSize = 23.sp,
                fontWeight = FontWeight.Bold,
            )
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = spec.center.toString(),
                    color = KeyVoiceColors.TextPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = spec.hint,
                    color = KeyVoiceColors.TextSecondary,
                    fontSize = 8.sp,
                    lineHeight = 9.sp,
                )
            }
        }
    }
}

private fun resolveFlickChar(spec: FlickKeySpec, dx: Float, dy: Float, threshold: Float): Char {
    if (abs(dx) < threshold && abs(dy) < threshold) return spec.center
    return if (abs(dx) >= abs(dy)) {
        if (dx < 0) spec.left ?: spec.center else spec.right ?: spec.center
    } else {
        if (dy < 0) spec.up ?: spec.center else spec.down ?: spec.center
    }
}

@Composable
internal fun ActionKeyBox(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    background: Color = KeyVoiceColors.SurfaceBar,
    content: @Composable () -> Unit,
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(background)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}
