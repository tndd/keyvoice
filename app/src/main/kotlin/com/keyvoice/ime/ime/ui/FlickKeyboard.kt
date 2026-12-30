package com.keyvoice.ime.ime.ui

import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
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
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.keyvoice.converter.SwipePoint
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.hypot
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
    val longPressDigit: Char? = null,
    val glideKeyIndex: Int? = null,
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
        FlickKeySpec('あ', 'い', 'う', 'え', 'お', longPressDigit = '1', glideKeyIndex = 0),
        FlickKeySpec('か', 'き', 'く', 'け', 'こ', longPressDigit = '2', glideKeyIndex = 1),
        FlickKeySpec('さ', 'し', 'す', 'せ', 'そ', longPressDigit = '3', glideKeyIndex = 2),
    ),
    listOf(
        FlickKeySpec('た', 'ち', 'つ', 'て', 'と', longPressDigit = '4', glideKeyIndex = 3),
        FlickKeySpec('な', 'に', 'ぬ', 'ね', 'の', longPressDigit = '5', glideKeyIndex = 4),
        FlickKeySpec('は', 'ひ', 'ふ', 'へ', 'ほ', longPressDigit = '6', glideKeyIndex = 5),
    ),
    listOf(
        FlickKeySpec('ま', 'み', 'む', 'め', 'も', longPressDigit = '7', glideKeyIndex = 6),
        FlickKeySpec('や', '「', 'ゆ', '」', 'よ', longPressDigit = '8', glideKeyIndex = 7),
        FlickKeySpec('ら', 'り', 'る', 'れ', 'ろ', longPressDigit = '9', glideKeyIndex = 8),
    ),
    listOf(
        FlickKeySpec('わ', 'を', 'ん', 'ー', '〜', longPressDigit = '0', glideKeyIndex = 9),
    ),
)

/**
 * フラット 12キー 5方向フリック ＋ 日本語連続グライド（スワイプ）キーボード。
 * - 左列: [マイク] [◀] [123] [あ/A (長押しで配列・設定メニュー)]
 * - 右列: [⌫] [▶] [␣/変換] [↵ (ブランドブルー丸型)]
 * - 中央キー: サブ文字なしのフラット外観 ＋ 長押し（350ms）で数字 1〜9, 0 を直接入力
 * - 3キー以上を連続でなぞると自動で日本語グライド軌跡へ移行して一括変換
 */
@Composable
fun FlickKeyboard(
    hasComposing: Boolean,
    heightScale: Float,
    japaneseSwipeEnabled: Boolean = true,
    onFlickChar: (Char) -> Unit,
    onJapaneseSwipe: (path: List<SwipePoint>, keyCenters: Map<Int, SwipePoint>) -> Unit = { _, _ -> },
    onDirectText: (String) -> Unit,
    onCycleModifier: () -> Unit,
    onBackspace: () -> Unit,
    onMoveCursor: (Int) -> Unit,
    onSpace: () -> Unit,
    edits: com.keyvoice.ime.ime.CorrectionSession,
    onEnter: () -> Unit,
    onCycleLayout: () -> Unit,
    onSwitchNumpad: () -> Unit,
    onOpenQuickMenu: () -> Unit,
    onToggleVoice: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = KeyVoiceColors
    val rowHeight = (54f * heightScale).dp
    var containerRootOffset by remember { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }
    var activeOverlay by remember { mutableStateOf<ActiveFlickOverlay?>(null) }
    val kanaKeyRectsInRoot = remember { mutableStateMapOf<Int, Rect>() }
    val glideTrail = remember { mutableStateListOf<Offset>() }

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
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // 1〜3行目
            for (rowIdx in 0..2) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(rowHeight),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    // 左アクション列: [音声入力] [◀] [123]
                    when (rowIdx) {
                        0 -> ActionKeyBox(
                            modifier = Modifier.weight(0.92f).fillMaxHeight(),
                            onClick = onToggleVoice,
                            onHold = { edits.start(com.keyvoice.ime.ime.VoiceAction.COMMAND) },
                        ) {
                            Icon(
                                imageVector = KeyVoiceIcons.VoiceWave,
                                contentDescription = "音声入力",
                                tint = colors.textPrimary,
                                modifier = Modifier.size(22.dp),
                            )
                        }

                        1 -> RepeatableActionKeyBox(
                            modifier = Modifier.weight(0.92f).fillMaxHeight(),
                            onTrigger = { onMoveCursor(-1) },
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ArrowLeft,
                                contentDescription = "カーソル左",
                                tint = colors.textPrimary,
                                modifier = Modifier.size(26.dp),
                            )
                        }

                        2 -> ActionKeyBox(
                            modifier = Modifier.weight(0.92f).fillMaxHeight(),
                            onClick = onSwitchNumpad,
                        ) {
                            Text(
                                text = "123",
                                color = colors.textPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }

                    // 中央 3列フリックキー（サブ文字なし＋右上長押し数字＋日本語グライド対応）
                    for (spec in flickGrid[rowIdx]) {
                        FlickKeyButton(
                            spec = spec,
                            containerRootOffset = containerRootOffset,
                            japaneseSwipeEnabled = japaneseSwipeEnabled,
                            kanaKeyRectsInRoot = kanaKeyRectsInRoot,
                            glideTrail = glideTrail,
                            onMeasureKanaRect = { idx, rect -> kanaKeyRectsInRoot[idx] = rect },
                            onOverlayChange = { activeOverlay = it },
                            onCommitChar = onFlickChar,
                            onJapaneseSwipe = onJapaneseSwipe,
                            onLongPressDigit = { digit -> onDirectText(digit.toString()) },
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                        )
                    }

                    // 右アクション列: [⌫] [▶] [␣/変換]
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

                        1 -> RepeatableActionKeyBox(
                            modifier = Modifier.weight(0.92f).fillMaxHeight(),
                            onTrigger = { onMoveCursor(1) },
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.ArrowRight,
                                contentDescription = "カーソル右",
                                tint = colors.textPrimary,
                                modifier = Modifier.size(26.dp),
                            )
                        }

                        2 -> ActionKeyBox(
                            modifier = Modifier.weight(0.92f).fillMaxHeight(),
                            onClick = onSpace,
                            editing = edits,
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
                                    modifier = Modifier.size(21.dp),
                                )
                            }
                        }
                    }
                }
            }

            // 4行目: [あ/A] [゛゜大⇔小] [わ(0)] [、。？！…フリック] [青丸 確定/改行]
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(rowHeight),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                LongPressActionKeyBox(
                    modifier = Modifier.weight(0.92f).fillMaxHeight(),
                    onClick = onCycleLayout,
                    onLongPress = onOpenQuickMenu,
                ) {
                    Text(
                        text = "あ/A",
                        color = colors.textPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }

                ActionKeyBox(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onClick = onCycleModifier,
                    background = colors.keyBackground,
                    pressedBackground = colors.keyPressed,
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "゛゜",
                            color = colors.textPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                            lineHeight = 16.sp,
                        )
                        Text(
                            text = "大⇔小",
                            color = colors.textSecondary,
                            fontSize = 9.sp,
                            lineHeight = 11.sp,
                        )
                    }
                }

                FlickKeyButton(
                    spec = flickGrid[3][0],
                    containerRootOffset = containerRootOffset,
                    japaneseSwipeEnabled = japaneseSwipeEnabled,
                    kanaKeyRectsInRoot = kanaKeyRectsInRoot,
                    glideTrail = glideTrail,
                    onMeasureKanaRect = { idx, rect -> kanaKeyRectsInRoot[idx] = rect },
                    onOverlayChange = { activeOverlay = it },
                    onCommitChar = onFlickChar,
                    onJapaneseSwipe = onJapaneseSwipe,
                    onLongPressDigit = { digit -> onDirectText(digit.toString()) },
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )

                FlickKeyButton(
                    spec = FlickKeySpec('、', '。', '？', '！', '…'),
                    containerRootOffset = containerRootOffset,
                    japaneseSwipeEnabled = false,
                    kanaKeyRectsInRoot = kanaKeyRectsInRoot,
                    glideTrail = glideTrail,
                    onMeasureKanaRect = { _, _ -> },
                    onOverlayChange = { activeOverlay = it },
                    onCommitChar = { ch -> onDirectText(ch.toString()) },
                    onJapaneseSwipe = { _, _ -> },
                    onLongPressDigit = {},
                    customLabel = {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("？", color = colors.textSecondary, fontSize = 10.sp, lineHeight = 11.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text("。", color = colors.textPrimary, fontSize = 14.sp, lineHeight = 15.sp)
                                Text("、", color = colors.textPrimary, fontSize = 14.sp, lineHeight = 15.sp)
                                Text("！", color = colors.textSecondary, fontSize = 11.sp, lineHeight = 15.sp)
                            }
                            Text("…", color = colors.hintText, fontSize = 9.sp, lineHeight = 9.sp)
                        }
                    },
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                )

                ActionKeyBox(
                    modifier = Modifier.weight(0.92f).fillMaxHeight(),
                    shape = CircleShape,
                    onClick = onEnter,
                    background = colors.primaryAccent,
                    pressedBackground = colors.primaryAccent.copy(alpha = 0.85f),
                ) {
                    if (hasComposing) {
                        Text(
                            text = "確定",
                            color = colors.onPrimaryAccent,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    } else {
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

        // 12キー日本語グライド軌跡オーバーレイ
        if (glideTrail.size >= 2) {
            Canvas(
                modifier = Modifier
                    .matchParentSize()
                    .zIndex(16f),
            ) {
                val total = glideTrail.size - 1
                val minW = 3.dp.toPx()
                val maxW = 8.5.dp.toPx()
                for (i in 0 until total) {
                    val t = (i + 1).toFloat() / total.toFloat()
                    val strokeColor = lerp(colors.secondaryAccent, colors.primaryAccent, t)
                    val strokeW = minW + (maxW - minW) * t
                    drawLine(
                        color = strokeColor.copy(alpha = 0.22f * t),
                        start = glideTrail[i],
                        end = glideTrail[i + 1],
                        strokeWidth = strokeW * 1.85f,
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = strokeColor.copy(alpha = 0.35f + 0.65f * t),
                        start = glideTrail[i],
                        end = glideTrail[i + 1],
                        strokeWidth = strokeW,
                        cap = StrokeCap.Round,
                    )
                }
            }
        }

        // Gboard 風フリック方向ガイドオーバーレイ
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
    japaneseSwipeEnabled: Boolean,
    kanaKeyRectsInRoot: Map<Int, Rect>,
    glideTrail: MutableList<Offset>,
    onMeasureKanaRect: (Int, Rect) -> Unit,
    onOverlayChange: (ActiveFlickOverlay?) -> Unit,
    onCommitChar: (Char) -> Unit,
    onJapaneseSwipe: (path: List<SwipePoint>, keyCenters: Map<Int, SwipePoint>) -> Unit,
    onLongPressDigit: (Char) -> Unit,
    modifier: Modifier = Modifier,
    customLabel: (@Composable () -> Unit)? = null,
) {
    val colors = KeyVoiceColors
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val thresholdPx = with(density) { 26.dp.toPx() }
    val minTrailStepPx = with(density) { 4.dp.toPx() }
    val currentOnCommit by rememberUpdatedState(onCommitChar)
    val currentOnJapaneseSwipe by rememberUpdatedState(onJapaneseSwipe)
    val currentOnLongPressDigit by rememberUpdatedState(onLongPressDigit)
    val currentOnOverlay by rememberUpdatedState(onOverlayChange)
    val currentContainerRoot by rememberUpdatedState(containerRootOffset)
    val currentSwipeEnabled by rememberUpdatedState(japaneseSwipeEnabled)

    var keyTopLeftRoot by remember { mutableStateOf(Offset.Zero) }
    var keyCenterRoot by remember { mutableStateOf(Offset.Zero) }
    var activeDirection by remember { mutableStateOf<FlickDirection?>(null) }
    var longPressDigitActive by remember { mutableStateOf(false) }

    val shape = RoundedCornerShape(10.dp)
    val isPressed = activeDirection != null || longPressDigitActive

    Box(
        modifier = modifier
            .onGloballyPositioned { coords ->
                val topLeft = coords.positionInRoot()
                keyTopLeftRoot = topLeft
                keyCenterRoot = Offset(
                    topLeft.x + coords.size.width / 2f,
                    topLeft.y + coords.size.height / 2f,
                )
                spec.glideKeyIndex?.let { idx ->
                    onMeasureKanaRect(
                        idx,
                        Rect(
                            left = topLeft.x,
                            top = topLeft.y,
                            right = topLeft.x + coords.size.width,
                            bottom = topLeft.y + coords.size.height,
                        ),
                    )
                }
            }
            .clip(shape)
            .background(if (isPressed) colors.keyPressed else colors.keyBackground)
            .pointerInput(spec, thresholdPx) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val startPos = down.position
                    val containerOrigin = currentContainerRoot
                    val btnOriginInContainer = keyTopLeftRoot - containerOrigin
                    val relativeCenter = keyCenterRoot - containerOrigin
                    val localKanaRects = kanaKeyRectsInRoot.mapValues { (_, r) ->
                        r.translate(-containerOrigin)
                    }

                    var dir = FlickDirection.CENTER
                    var digitCommitted = false
                    var isGliding = false
                    val visitedKeys = LinkedHashSet<Int>(6)
                    spec.glideKeyIndex?.let { visitedKeys.add(it) }
                    val localPath = ArrayList<Offset>(32)
                    var lastTrailPt = btnOriginInContainer + startPos
                    localPath.add(lastTrailPt)

                    activeDirection = dir
                    longPressDigitActive = false
                    currentOnOverlay(ActiveFlickOverlay(spec, dir, relativeCenter))

                    val longPressJob = spec.longPressDigit?.let { digit ->
                        scope.launch {
                            delay(350L)
                            if (dir == FlickDirection.CENTER && !isGliding) {
                                digitCommitted = true
                                longPressDigitActive = true
                                activeDirection = null
                                currentOnOverlay(null)
                                currentOnLongPressDigit(digit)
                            }
                        }
                    }

                    var releasedCleanly = false
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) {
                                change.consume()
                                releasedCleanly = true
                                break
                            }
                            if (!digitCommitted) {
                                val posInContainer = btnOriginInContainer + change.position
                                if (hypot(posInContainer.x - lastTrailPt.x, posInContainer.y - lastTrailPt.y) >= minTrailStepPx) {
                                    localPath.add(posInContainer)
                                    lastTrailPt = posInContainer
                                    if (isGliding) {
                                        glideTrail.add(posInContainer)
                                    }
                                }

                                // 3キー以上を通過した瞬間に通常フリックから日本語グライドへ自動移行
                                if (currentSwipeEnabled && spec.glideKeyIndex != null && !isGliding) {
                                    val hitIdx = findHitKanaKey(posInContainer, localKanaRects)
                                    if (hitIdx != null) {
                                        visitedKeys.add(hitIdx)
                                    }
                                    if (visitedKeys.size >= 3) {
                                        longPressJob?.cancel()
                                        isGliding = true
                                        activeDirection = null
                                        currentOnOverlay(null)
                                        glideTrail.clear()
                                        glideTrail.addAll(localPath)
                                    }
                                }

                                if (!isGliding) {
                                    val dx = change.position.x - startPos.x
                                    val dy = change.position.y - startPos.y
                                    val nextDir = resolveFlickDirection(spec, dx, dy, thresholdPx)
                                    if (nextDir != dir) {
                                        longPressJob?.cancel()
                                        dir = nextDir
                                        activeDirection = dir
                                        currentOnOverlay(ActiveFlickOverlay(spec, dir, relativeCenter))
                                    }
                                }
                            }
                            change.consume()
                        }
                    } finally {
                        longPressJob?.cancel()
                        activeDirection = null
                        longPressDigitActive = false
                        currentOnOverlay(null)
                        glideTrail.clear()
                    }

                    if (releasedCleanly && !digitCommitted) {
                        if (isGliding && localPath.size >= 2) {
                            val centers = localKanaRects.mapValues { (_, r) ->
                                SwipePoint(r.center.x, r.center.y)
                            }
                            val path = localPath.map { SwipePoint(it.x, it.y) }
                            currentOnJapaneseSwipe(path, centers)
                        } else {
                            currentOnCommit(spec.charFor(dir))
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        if (spec.longPressDigit != null && activeDirection == null && !longPressDigitActive) {
            Text(
                text = spec.longPressDigit.toString(),
                color = colors.hintText,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 3.dp, end = 6.dp),
            )
        }

        when {
            longPressDigitActive && spec.longPressDigit != null -> {
                Text(
                    text = spec.longPressDigit.toString(),
                    color = colors.primaryAccent,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            activeDirection != null -> {
                Text(
                    text = spec.charFor(activeDirection!!).toString(),
                    color = colors.primaryAccent,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            customLabel != null -> customLabel()
            else -> {
                Text(
                    text = spec.center.toString(),
                    color = colors.textPrimary,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
    }
}

private fun findHitKanaKey(position: Offset, keyRects: Map<Int, Rect>): Int? {
    for ((idx, rect) in keyRects) {
        if (rect.contains(position)) return idx
    }
    return null
}

@Composable
private fun FlickCrossGuideOverlay(
    overlay: ActiveFlickOverlay,
    containerSize: IntSize,
) {
    val density = LocalDensity.current
    val cellSizeDp = 42.dp
    val crossSizeDp = cellSizeDp * 3 + 6.dp
    val crossSizePx = with(density) { crossSizeDp.toPx() }
    val halfCross = crossSizePx / 2f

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
            FlickGuidePetal(
                char = overlay.spec.up,
                selected = overlay.direction == FlickDirection.UP,
                size = cellSizeDp,
            )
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
            .shadow(elevation = if (selected) 6.dp else 3.dp, shape = shape, clip = false)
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
    editing: com.keyvoice.ime.ime.CorrectionSession? = null,
    onHold: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(10.dp),
    background: Color = KeyVoiceColors.actionKey,
    pressedBackground: Color = KeyVoiceColors.actionKeyPressed,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val hold by rememberUpdatedState(onHold)
    val currentOnClick by rememberUpdatedState(onClick)
    var pressed by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .clip(shape)
            .background(if (pressed) pressedBackground else background)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    pressed = true
                    var held = false
                    val timer = if (editing != null || hold != null) scope.launch {
                        delay(450)
                        held = true
                        if (editing != null) editing.propose() else hold?.invoke()
                    } else null
                    try {
                        if (editing == null) {
                            if (waitForUpOrCancellation() != null && !held) currentOnClick()
                        } else {
                            var anchor = down.position
                            var moved = false
                            while (true) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                if (change.isConsumed) break
                                if (!change.pressed) {
                                    if (moved) editing.release() else if (!held) currentOnClick()
                                    break
                                }
                                val delta = change.position - anchor
                                val dx = (delta.x / 26.dp.toPx()).toInt()
                                val dy = (delta.y / 23.dp.toPx()).toInt()
                                if (!held && (dx != 0 || dy != 0)) {
                                    timer?.cancel()
                                    moved = true
                                    anchor = change.position
                                    editing.move(dx, dy)
                                    change.consume()
                                }
                            }
                        }
                    } finally {
                        timer?.cancel()
                        pressed = false
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
internal fun LongPressActionKeyBox(
    onClick: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(10.dp),
    background: Color = KeyVoiceColors.actionKey,
    pressedBackground: Color = KeyVoiceColors.actionKeyPressed,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val currentOnClick by rememberUpdatedState(onClick)
    val currentOnLongPress by rememberUpdatedState(onLongPress)
    var pressed by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .clip(shape)
            .background(if (pressed) pressedBackground else background)
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    pressed = true
                    var longPressed = false
                    val lpJob = scope.launch {
                        delay(350L)
                        longPressed = true
                        currentOnLongPress()
                    }
                    try {
                        val up = waitForUpOrCancellation()
                        if (up != null && !longPressed) {
                            currentOnClick()
                        }
                    } finally {
                        lpJob.cancel()
                        pressed = false
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
internal fun RepeatableActionKeyBox(
    onTrigger: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(10.dp),
    background: Color = KeyVoiceColors.actionKey,
    pressedBackground: Color = KeyVoiceColors.actionKeyPressed,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val currentOnTrigger by rememberUpdatedState(onTrigger)
    var pressed by remember { mutableStateOf(false) }

    Box(
        modifier = modifier
            .clip(shape)
            .background(if (pressed) pressedBackground else background)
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
                            delay(if (repeats > 12) 40L else 60L)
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
