package com.keyvoice.ime.ime.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class FlickDirection {
    CENTER, LEFT, UP, RIGHT, DOWN
}

private data class FlickKeySpec(
    val center: Char,
    val left: Char?,
    val up: Char?,
    val right: Char?,
    val down: Char?,
    val hint: String,
) {
    fun charFor(direction: FlickDirection): Char = when (direction) {
        FlickDirection.CENTER -> center
        FlickDirection.LEFT -> left ?: center
        FlickDirection.UP -> up ?: center
        FlickDirection.RIGHT -> right ?: center
        FlickDirection.DOWN -> down ?: center
    }
}

private data class ActiveFlickOverlay(
    val spec: FlickKeySpec,
    val direction: FlickDirection,
    val keyCenterInContainer: Offset,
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
 * Gboard 風のフリック方向ガイド表示と Backspace 長押し連続削除に対応。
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
    val colors = KeyVoiceColors
    var containerRootOffset by remember { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var activeOverlay by remember { mutableStateOf<ActiveFlickOverlay?>(null) }

    Box(
        modifier = modifier
            .background(colors.background)
            .onGloballyPositioned { coords ->
                containerRootOffset = coords.positionInRoot()
                containerSize = coords.size
            },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 5.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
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
                            background = colors.primaryContainer,
                            pressedBackground = colors.keyPressed,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Mic,
                                contentDescription = "音声入力",
                                tint = colors.primaryAccent,
                                modifier = Modifier.size(22.dp),
                            )
                        }

                        1 -> ActionKeyBox(
                            modifier = Modifier.weight(0.85f).fillMaxHeight(),
                            onClick = onCycleLayout,
                        ) {
                            Text(
                                text = "あ/A",
                                color = colors.textPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }

                        2 -> ActionKeyBox(
                            modifier = Modifier.weight(0.85f).fillMaxHeight(),
                            onClick = onSwitchSymbols,
                        ) {
                            Text(
                                text = "記号",
                                color = colors.textPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }

                    // 中央 3列フリックキー
                    for (spec in flickGrid[rowIdx]) {
                        FlickKeyButton(
                            spec = spec,
                            containerRootOffset = containerRootOffset,
                            onOverlayChange = { activeOverlay = it },
                            onCommitChar = onFlickChar,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        )
                    }

                    // 右アクション列
                    when (rowIdx) {
                        0 -> RepeatableActionKeyBox(
                            modifier = Modifier.weight(0.95f).fillMaxHeight(),
                            onTrigger = onBackspace,
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Backspace,
                                contentDescription = "削除",
                                tint = colors.textPrimary,
                                modifier = Modifier.size(20.dp),
                            )
                        }

                        1 -> ActionKeyBox(
                            modifier = Modifier.weight(0.95f).fillMaxHeight(),
                            onClick = onSpace,
                            background = if (hasComposing) colors.primaryContainer else colors.actionKey,
                        ) {
                            if (hasComposing) {
                                Text(
                                    text = "変換",
                                    color = colors.primaryAccent,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Rounded.SpaceBar,
                                    contentDescription = "空白",
                                    tint = colors.textPrimary,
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
                                color = colors.textPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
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
                        tint = colors.textSecondary,
                        modifier = Modifier.size(20.dp),
                    )
                }

                ActionKeyBox(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onClick = onCycleModifier,
                    background = colors.keyBackground,
                    pressedBackground = colors.keyPressed,
                ) {
                    Text(
                        text = "゛゜小",
                        color = colors.textPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                FlickKeyButton(
                    spec = flickGrid[3][0],
                    containerRootOffset = containerRootOffset,
                    onOverlayChange = { activeOverlay = it },
                    onCommitChar = onFlickChar,
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )

                FlickKeyButton(
                    spec = FlickKeySpec('。', '、', '？', '！', '…', "、 ？ ！"),
                    containerRootOffset = containerRootOffset,
                    onOverlayChange = { activeOverlay = it },
                    onCommitChar = { ch -> onDirectText(ch.toString()) },
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )

                ActionKeyBox(
                    modifier = Modifier.weight(0.95f).fillMaxHeight(),
                    onClick = onEnter,
                    background = colors.primaryAccent,
                    pressedBackground = colors.primaryAccent.copy(alpha = 0.85f),
                ) {
                    if (hasComposing) {
                        Text(
                            text = "確定",
                            color = colors.onPrimaryAccent,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    } else {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.KeyboardReturn,
                            contentDescription = "改行",
                            tint = colors.onPrimaryAccent,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }

        // Gboard 風のフリック方向ガイドオーバーレイ（倒している方向をリアルタイム強調）
        activeOverlay?.let { overlay ->
            FlickCrossGuideOverlay(
                overlay = overlay,
                containerSize = containerSize,
            )
        }
    }
}

@Composable
private fun FlickKeyButton(
    spec: FlickKeySpec,
    containerRootOffset: Offset,
    onOverlayChange: (ActiveFlickOverlay?) -> Unit,
    onCommitChar: (Char) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = KeyVoiceColors
    val density = LocalDensity.current
    val thresholdPx = with(density) { 26.dp.toPx() }
    val currentOnCommit by rememberUpdatedState(onCommitChar)
    val currentOnOverlay by rememberUpdatedState(onOverlayChange)
    val currentContainerRoot by rememberUpdatedState(containerRootOffset)

    var keyCenterRoot by remember { mutableStateOf(Offset.Zero) }
    var activeDirection by remember { mutableStateOf<FlickDirection?>(null) }

    val shape = RoundedCornerShape(10.dp)
    val isPressed = activeDirection != null

    Box(
        modifier = modifier
            .onGloballyPositioned { coords ->
                val pos = coords.positionInRoot()
                keyCenterRoot = Offset(
                    pos.x + coords.size.width / 2f,
                    pos.y + coords.size.height / 2f,
                )
            }
            .shadow(elevation = if (isPressed) 0.dp else 1.dp, shape = shape, clip = false)
            .clip(shape)
            .background(if (isPressed) colors.keyPressed else colors.keyBackground)
            .border(
                width = if (isPressed) 1.dp else 0.75.dp,
                color = if (isPressed) colors.primaryAccent.copy(alpha = 0.6f) else colors.keyBorder,
                shape = shape,
            )
            .pointerInput(spec, thresholdPx) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val startPos = down.position
                    var dir = FlickDirection.CENTER
                    activeDirection = dir
                    val relativeCenter = keyCenterRoot - currentContainerRoot
                    currentOnOverlay(ActiveFlickOverlay(spec, dir, relativeCenter))

                    var committed = false
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            change.consume()
                            committed = true
                            break
                        }
                        val dx = change.position.x - startPos.x
                        val dy = change.position.y - startPos.y
                        val nextDir = resolveFlickDirection(spec, dx, dy, thresholdPx)
                        if (nextDir != dir) {
                            dir = nextDir
                            activeDirection = dir
                            currentOnOverlay(ActiveFlickOverlay(spec, dir, relativeCenter))
                        }
                        change.consume()
                    }

                    activeDirection = null
                    currentOnOverlay(null)
                    if (committed) {
                        currentOnCommit(spec.charFor(dir))
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (activeDirection != null) {
            Text(
                text = spec.charFor(activeDirection!!).toString(),
                color = colors.primaryAccent,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
            )
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = spec.center.toString(),
                    color = colors.textPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    text = spec.hint,
                    color = colors.textSecondary,
                    fontSize = 8.sp,
                    lineHeight = 9.sp,
                )
            }
        }
    }
}

@Composable
private fun FlickCrossGuideOverlay(
    overlay: ActiveFlickOverlay,
    containerSize: IntSize,
) {
    val colors = KeyVoiceColors
    val density = LocalDensity.current
    val cellSizeDp = 42.dp
    val crossSizeDp = cellSizeDp * 3 + 6.dp
    val crossSizePx = with(density) { crossSizeDp.toPx() }
    val halfCross = crossSizePx / 2f

    // 画面端からはみ出さないように座標をクランプ（上方向フリックも見切れないように調整）
    val maxX = (containerSize.width - crossSizePx - 4f).coerceAtLeast(4f)
    val maxY = (containerSize.height - crossSizePx - 4f).coerceAtLeast(4f)
    val rawX = overlay.keyCenterInContainer.x - halfCross
    val rawY = overlay.keyCenterInContainer.y - halfCross - with(density) { 10.dp.toPx() }
    val clampedX = rawX.coerceIn(4f, maxX).roundToInt()
    val clampedY = rawY.coerceIn(4f, maxY).roundToInt()

    Box(
        modifier = Modifier
            .zIndex(20f)
            .offset { IntOffset(clampedX, clampedY) }
            .size(crossSizeDp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            // 上
            FlickGuidePetal(
                char = overlay.spec.up,
                selected = overlay.direction == FlickDirection.UP,
                size = cellSizeDp,
            )
            // 左・中央・右
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FlickGuidePetal(
                    char = overlay.spec.left,
                    selected = overlay.direction == FlickDirection.LEFT,
                    size = cellSizeDp,
                )
                FlickGuidePetal(
                    char = overlay.spec.center,
                    selected = overlay.direction == FlickDirection.CENTER,
                    size = cellSizeDp,
                )
                FlickGuidePetal(
                    char = overlay.spec.right,
                    selected = overlay.direction == FlickDirection.RIGHT,
                    size = cellSizeDp,
                )
            }
            // 下
            FlickGuidePetal(
                char = overlay.spec.down,
                selected = overlay.direction == FlickDirection.DOWN,
                size = cellSizeDp,
            )
        }
    }
}

@Composable
private fun FlickGuidePetal(
    char: Char?,
    selected: Boolean,
    size: androidx.compose.ui.unit.Dp,
) {
    if (char == null) {
        Box(modifier = Modifier.size(size))
        return
    }
    val colors = KeyVoiceColors
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = Modifier
            .size(size)
            .shadow(elevation = if (selected) 8.dp else 4.dp, shape = shape, clip = false)
            .clip(shape)
            .background(if (selected) colors.primaryAccent else colors.popupSurface)
            .border(
                width = if (selected) 1.5.dp else 1.dp,
                color = if (selected) colors.primaryAccent else colors.popupBorder,
                shape = shape,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = char.toString(),
            color = if (selected) colors.onPrimaryAccent else colors.textPrimary,
            fontSize = if (selected) 22.sp else 17.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
        )
    }
}

private fun resolveFlickDirection(
    spec: FlickKeySpec,
    dx: Float,
    dy: Float,
    threshold: Float,
): FlickDirection {
    if (abs(dx) < threshold && abs(dy) < threshold) return FlickDirection.CENTER
    val candidate = if (abs(dx) >= abs(dy)) {
        if (dx < 0) FlickDirection.LEFT else FlickDirection.RIGHT
    } else {
        if (dy < 0) FlickDirection.UP else FlickDirection.DOWN
    }
    // 該当方向に文字が定義されていない場合は中央に戻す
    return when (candidate) {
        FlickDirection.LEFT -> if (spec.left != null) candidate else FlickDirection.CENTER
        FlickDirection.UP -> if (spec.up != null) candidate else FlickDirection.CENTER
        FlickDirection.RIGHT -> if (spec.right != null) candidate else FlickDirection.CENTER
        FlickDirection.DOWN -> if (spec.down != null) candidate else FlickDirection.CENTER
        FlickDirection.CENTER -> FlickDirection.CENTER
    }
}

@Composable
internal fun ActionKeyBox(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    background: Color = KeyVoiceColors.actionKey,
    pressedBackground: Color = KeyVoiceColors.actionKeyPressed,
    content: @Composable () -> Unit,
) {
    val colors = KeyVoiceColors
    val currentOnClick by rememberUpdatedState(onClick)
    var pressed by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)

    Box(
        modifier = modifier
            .shadow(elevation = if (pressed) 0.dp else 1.dp, shape = shape, clip = false)
            .clip(shape)
            .background(if (pressed) pressedBackground else background)
            .border(0.75.dp, colors.keyBorder.copy(alpha = 0.85f), shape)
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    pressed = true
                    val up = waitForUpOrCancellation()
                    pressed = false
                    if (up != null) {
                        currentOnClick()
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

/**
 * 長押しで連続発火するアクションキー（Backspace の連続削除用）。
 * 押下直後に 1 回実行し、360ms 押し続けると高速リピートへ移行する。
 */
@Composable
internal fun RepeatableActionKeyBox(
    onTrigger: () -> Unit,
    modifier: Modifier = Modifier,
    background: Color = KeyVoiceColors.actionKey,
    pressedBackground: Color = KeyVoiceColors.actionKeyPressed,
    content: @Composable () -> Unit,
) {
    val colors = KeyVoiceColors
    val scope = rememberCoroutineScope()
    val currentOnTrigger by rememberUpdatedState(onTrigger)
    var pressed by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(10.dp)

    Box(
        modifier = modifier
            .shadow(elevation = if (pressed) 0.dp else 1.dp, shape = shape, clip = false)
            .clip(shape)
            .background(if (pressed) pressedBackground else background)
            .border(0.75.dp, colors.keyBorder.copy(alpha = 0.85f), shape)
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    pressed = true
                    currentOnTrigger()
                    val repeatJob = scope.launch {
                        delay(360L)
                        var repeats = 0
                        while (isActive) {
                            currentOnTrigger()
                            repeats++
                            delay(if (repeats > 12) 35L else 55L)
                        }
                    }
                    try {
                        waitForUpOrCancellation()
                    } finally {
                        repeatJob.cancel()
                        pressed = false
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}
