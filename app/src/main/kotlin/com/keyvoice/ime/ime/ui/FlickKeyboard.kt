package com.keyvoice.ime.ime.ui

import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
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

internal class DirectionFeedback {
    private var last = -100L
    val notified get() = last >= 0
    fun transition(from: FlickDirection, to: FlickDirection, time: Long): Boolean {
        if (from == to || to == FlickDirection.CENTER || time - last < 55L) return false
        last = time
        return true
    }
}

internal enum class FlickDirection(val x: Int, val y: Int) {
    CENTER(0, 0),
    LEFT(-1, 0),
    UP(0, -1),
    RIGHT(1, 0),
    DOWN(0, 1),
}

private data class FlickKeySpec(
    val center: Char,
    val left: Char?,
    val up: Char?,
    val right: Char?,
    val down: Char?,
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
        FlickKeySpec('あ', 'い', 'う', 'え', 'お', glideKeyIndex = 0),
        FlickKeySpec('か', 'き', 'く', 'け', 'こ', glideKeyIndex = 1),
        FlickKeySpec('さ', 'し', 'す', 'せ', 'そ', glideKeyIndex = 2),
    ),
    listOf(
        FlickKeySpec('た', 'ち', 'つ', 'て', 'と', glideKeyIndex = 3),
        FlickKeySpec('な', 'に', 'ぬ', 'ね', 'の', glideKeyIndex = 4),
        FlickKeySpec('は', 'ひ', 'ふ', 'へ', 'ほ', glideKeyIndex = 5),
    ),
    listOf(
        FlickKeySpec('ま', 'み', 'む', 'め', 'も', glideKeyIndex = 6),
        FlickKeySpec('や', '「', 'ゆ', '」', 'よ', glideKeyIndex = 7),
        FlickKeySpec('ら', 'り', 'る', 'れ', 'ろ', glideKeyIndex = 8),
    ),
    listOf(
        FlickKeySpec('わ', 'を', 'ん', 'ー', '〜', glideKeyIndex = 9),
    ),
)

/**
 * フラット 12キー 5方向フリック ＋ 日本語連続グライド（スワイプ）キーボード。
 * - 左列: [マイク] [◀] [123] [あ/A (長押しで配列・設定メニュー)]
 * - 数字は専用テンキーで入力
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
    flickDistanceDp: Int,
    onCycleModifier: () -> Unit,
    onBackspace: () -> Unit,
    onMoveCursor: (Int, Boolean) -> Unit,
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
    val rowGap = 6.dp
    var containerRootOffset by remember { mutableStateOf(Offset.Zero) }
    var activeOverlay by remember { mutableStateOf<ActiveFlickOverlay?>(null) }
    val kanaKeyRectsInRoot = remember { mutableStateMapOf<Int, Rect>() }
    val glideTrail = remember { mutableStateListOf<Offset>() }

    Box(
        modifier = modifier
            .background(colors.background)
            .onGloballyPositioned { coords ->
                containerRootOffset = coords.positionInRoot()
            },
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(rowGap),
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

                    // 中央のかなキー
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
                            flickDistanceDp = flickDistanceDp,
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
                    flickDistanceDp = flickDistanceDp,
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
                    flickDistanceDp = flickDistanceDp,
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
            FlickDial(
                overlay = overlay,
                rowHeight = rowHeight,
                rowGap = rowGap,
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
    flickDistanceDp: Int,
    modifier: Modifier = Modifier,
    customLabel: (@Composable () -> Unit)? = null,
) {
    val colors = KeyVoiceColors
    val density = LocalDensity.current
    val tick = directionTick()
    val options = LocalGestures.current
    val thresholdPx = with(density) { flickDistanceDp.dp.toPx() }
    val minTrailStepPx = with(density) { 4.dp.toPx() }
    val currentOnCommit by rememberUpdatedState(onCommitChar)
    val currentOnJapaneseSwipe by rememberUpdatedState(onJapaneseSwipe)
    val currentOnOverlay by rememberUpdatedState(onOverlayChange)
    val currentContainerRoot by rememberUpdatedState(containerRootOffset)
    val currentSwipeEnabled by rememberUpdatedState(japaneseSwipeEnabled)

    var keyTopLeftRoot by remember { mutableStateOf(Offset.Zero) }
    var keyCenterRoot by remember { mutableStateOf(Offset.Zero) }
    var activeDirection by remember { mutableStateOf<FlickDirection?>(null) }

    val shape = RoundedCornerShape(10.dp)
    val isPressed = activeDirection != null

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
            .pointerInput(spec, thresholdPx, options.haptic) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val startPos = down.position
                    val containerOrigin = currentContainerRoot
                    val btnOriginInContainer = keyTopLeftRoot - containerOrigin
                    val relativeCenter = keyCenterRoot - containerOrigin
                    val localKanaRects = kanaKeyRectsInRoot.mapValues { (_, r) ->
                        r.translate(-containerOrigin)
                    }

                    val feedback = DirectionFeedback()
                    var dir = FlickDirection.CENTER
                    var isGliding = false
                    val visitedKeys = LinkedHashSet<Int>(6)
                    spec.glideKeyIndex?.let { visitedKeys.add(it) }
                    val localPath = ArrayList<Offset>(32)
                    var lastTrailPt = btnOriginInContainer + startPos
                    localPath.add(lastTrailPt)

                    activeDirection = dir
                    currentOnOverlay(ActiveFlickOverlay(spec, dir, relativeCenter))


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
                                    if (feedback.transition(dir, nextDir, change.uptimeMillis)) tick()
                                    dir = nextDir
                                    activeDirection = dir
                                    currentOnOverlay(ActiveFlickOverlay(spec, dir, relativeCenter))
                                }
                            }
                            change.consume()
                        }
                    } finally {
                        activeDirection = null
                        currentOnOverlay(null)
                        glideTrail.clear()
                    }

                    if (releasedCleanly) {
                        if (isGliding && localPath.size >= 2) {
                            val centers = localKanaRects.mapValues { (_, r) ->
                                SwipePoint(r.center.x, r.center.y)
                            }
                            val path = localPath.map { SwipePoint(it.x, it.y) }
                            currentOnJapaneseSwipe(path, centers)
                        } else {
                            if (feedback.notified) options.afterTick()
                            currentOnCommit(spec.charFor(dir))
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val direction = activeDirection
        when {
            direction != null -> {
                if (direction != FlickDirection.CENTER) {
                    FlickTriangle(direction, Modifier.matchParentSize())
                }
                Text(
                    text = spec.charFor(direction).toString(),
                    color = colors.textPrimary,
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

@Composable
private fun FlickTriangle(direction: FlickDirection, modifier: Modifier) {
    val colors = KeyVoiceColors
    val fill = if (colors.isDark) colors.primaryAccent else lerp(colors.primaryAccent, colors.keyPressed, 0.25f)
    val path = remember { Path() }
    Canvas(modifier) {
        // 選択方向の辺を底辺にし、直線を残して三つの頂点だけを丸める。
        val inset = 3.dp.toPx()
        val halfWidth = center.x - inset
        val halfHeight = center.y - inset
        val base = center + Offset(direction.x * halfWidth, direction.y * halfHeight)
        val side = Offset(direction.y * halfWidth, -direction.x * halfHeight)
        val a = base - side
        val b = base + side
        val cut = 4.dp.toPx()
        fun toward(from: Offset, to: Offset): Offset {
            val delta = to - from
            return from + delta * (cut / delta.getDistance())
        }
        fun corner(previous: Offset, point: Offset, next: Offset) {
            val start = toward(point, previous)
            val end = toward(point, next)
            path.lineTo(start.x, start.y)
            path.quadraticTo(point.x, point.y, end.x, end.y)
        }
        path.reset()
        path.moveTo(base.x, base.y)
        corner(base, b, center)
        corner(b, center, a)
        corner(center, a, base)
        path.close()
        drawPath(path, fill)
    }
}

private fun findHitKanaKey(position: Offset, keyRects: Map<Int, Rect>): Int? {
    for ((idx, rect) in keyRects) {
        if (rect.contains(position)) return idx
    }
    return null
}

internal data class GestureOptions(
    val diameter: Int = 114, val opacity: Int = 100, val distance: Int = 100,
    val threshold: Int = 20, val haptic: Boolean = true,
    val previewDelete: (Int) -> String = { "" },
    val deleteRange: (String) -> Unit = {},
    val repeatDelete: () -> Unit = {},
    val afterTick: () -> Unit = {},
)
internal val LocalGestures = androidx.compose.runtime.compositionLocalOf { GestureOptions() }

private val arrows = FlickKeySpec('•', '←', '↑', '→', '↓')

@Composable
private fun directionTick(): () -> Unit {
    val view = androidx.compose.ui.platform.LocalView.current
    val enabled = LocalGestures.current.haptic
    return {
        if (enabled) view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
    }
}
private val dialShadowPadding = 8.dp

@Composable
private fun FlickDial(
    overlay: ActiveFlickOverlay,
    rowHeight: Dp,
    rowGap: Dp,
) {
    // 下端をキー中心からちょうど1段上に置く。最上段でもIME領域の外に描画する。
    var ready by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        delay(500)
        ready = true
    }
    if (!ready) return
    val options = LocalGestures.current
    val dialDiameter = options.diameter.dp
    val offset = with(LocalDensity.current) {
        val center = overlay.keyCenterInContainer
        val pitch = (rowHeight.roundToPx() + rowGap.roundToPx()) * options.distance / 100
        val diameter = dialDiameter.roundToPx()
        val padding = dialShadowPadding.roundToPx()
        IntOffset(
            (center.x - diameter / 2f).roundToInt() - padding,
            center.y.roundToInt() - pitch - diameter - padding,
        )
    }
    Popup(
        popupPositionProvider = object : androidx.compose.ui.window.PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: androidx.compose.ui.unit.IntRect,
                windowSize: androidx.compose.ui.unit.IntSize,
                layoutDirection: androidx.compose.ui.unit.LayoutDirection,
                popupContentSize: androidx.compose.ui.unit.IntSize,
            ) = IntOffset(
                (anchorBounds.left + offset.x).coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
                anchorBounds.top + offset.y,
            )
        },
        properties = PopupProperties(
            focusable = false,
            dismissOnClickOutside = false,
            clippingEnabled = false,
        ),
    ) {
        DialFace(overlay)
    }
}

@Composable
private fun DialFace(overlay: ActiveFlickOverlay) {
    val colors = KeyVoiceColors
    val options = LocalGestures.current
    val dialDiameter = options.diameter.dp
    val scale = options.diameter / 114f
    val active = overlay.direction
    val position by animateOffsetAsState(
        targetValue = Offset(active.x.toFloat(), active.y.toFloat()),
        animationSpec = tween(95),
        label = "フリック方向",
    )
    val radius = 20f + 22f * position.getDistance()
    Box(
        modifier = Modifier
            .padding(dialShadowPadding)
            .size(dialDiameter)
            .shadow(8.dp, CircleShape, clip = true)
            .background(colors.popupSurface.copy(alpha = options.opacity / 100f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.matchParentSize()) {
            drawCircle(
                colors.primaryAccent,
                radius = (radius * scale).dp.toPx(),
                center = center + position * (56 * scale).dp.toPx(),
            )
        }
        for (direction in FlickDirection.entries) {
            val selected = direction == active
            val label = Offset(direction.x * 36f, direction.y * 36f)
            val highlighted = (label - position * 56f).getDistance() < radius
            Box(
                Modifier.offset((direction.x * 36 * scale).dp, (direction.y * 36 * scale).dp).size((40 * scale).dp),
                contentAlignment = Alignment.Center,
            ) {
                if (overlay.spec === arrows && direction != FlickDirection.CENTER) {
                    val tint = if (highlighted) Color.White else colors.textPrimary
                    val axis = Offset(direction.x.toFloat(), direction.y.toFloat())
                    val side = Offset(-axis.y, axis.x)
                    Canvas(Modifier.size(((if (selected) 24 else 20) * scale).dp)) {
                        val tip = center + axis * (size.width * 0.44f)
                        val base = center - axis * (size.width * 0.32f)
                        val a = base + side * (size.width * 0.44f)
                        val b = base - side * (size.width * 0.44f)
                        drawPath(Path().apply {
                            moveTo(tip.x, tip.y)
                            lineTo(a.x, a.y)
                            lineTo(b.x, b.y)
                            close()
                        }, tint)
                    }
                } else Text(
                    text = overlay.spec.charFor(direction).toString(),
                    color = if (highlighted) colors.onPrimaryAccent else colors.textPrimary,
                    fontSize = ((if (selected) 23 else 15) * scale).sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                )
            }
        }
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
    val options by rememberUpdatedState(LocalGestures.current)
    var pressed by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf("") }
    Box(
        modifier.clip(shape).background(if (pressed) pressedBackground else background)
            .pointerInput(Unit) {
                val step = 16.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    pressed = true
                    var ranged = false
                    var repeating = false
                    var count = 0
                    val job = scope.launch {
                        delay(360)
                        repeating = true
                        while (isActive) {
                            options.repeatDelete()
                            delay(60)
                        }
                    }
                    try {
                        while (true) {
                            val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (c.isConsumed) break
                            c.consume()
                            val n = ((down.position.x - c.position.x) / step).toInt().coerceIn(0, 64)
                            if (!repeating && n != count) {
                                job.cancel()
                                ranged = true
                                count = n
                                preview = if (n > 0) options.previewDelete(n) else ""
                            }
                            if (!c.pressed) {
                                if (!repeating && !ranged) currentOnTrigger()
                                else if (preview.isNotEmpty()) options.deleteRange(preview)
                                break
                            }
                        }
                    } finally {
                        job.cancel()
                        pressed = false
                        preview = ""
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        content()
        if (preview.isNotEmpty()) Popup(alignment = Alignment.TopEnd, offset = IntOffset(0, -160)) {
            Text(preview, Modifier.background(Color(0xffa22536)).padding(10.dp), color = Color.White)
        }
    }
}

@Composable
internal fun CursorKeyBox(
    direction: Int,
    onMove: (Int, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val colors = KeyVoiceColors
    val move by rememberUpdatedState(onMove)
    val options = LocalGestures.current
    val tick = directionTick()
    val scope = rememberCoroutineScope()
    var active by remember { mutableStateOf<FlickDirection?>(null) }
    var center by remember { mutableStateOf(Offset.Zero) }
    Box(
        modifier.onGloballyPositioned { center = Offset(it.size.width / 2f, it.size.height / 2f) }
            .clip(RoundedCornerShape(10.dp))
            .background(if (active != null) colors.actionKeyPressed else colors.actionKey)
            .pointerInput(direction, options.threshold, options.haptic) {
                val threshold = options.threshold.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    active = FlickDirection.CENTER
                    var repeated = false
                    var dragging = false
                    var anchor = down.position.x
                    val step = 14.dp.toPx()
                    val feedback = DirectionFeedback()
                    val hold = scope.launch {
                        delay(800)
                        while (isActive) {
                            repeated = true
                            move(direction, false)
                            delay(80)
                        }
                    }
                    try {
                        while (true) {
                            val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (c.isConsumed) break
                            c.consume()
                            val displacement = c.position - down.position
                            val next = resolveFlickDirection(arrows, displacement.x, displacement.y, threshold)
                            if (next != active) {
                                hold.cancel()
                                if (feedback.transition(active ?: FlickDirection.CENTER, next, c.uptimeMillis)) tick()
                                active = next
                            }
                            // 短いフリックは1文字。キー幅を越えた横ドラッグは反転にも追従する。
                            if (!dragging && next.x != 0 && abs(displacement.x) >= size.width) {
                                dragging = true
                                anchor = down.position.x + next.x * (size.width - step)
                            }
                            if (dragging) {
                                val delta = ((c.position.x - anchor) / step).toInt()
                                if (delta != 0) {
                                    if (feedback.notified) options.afterTick()
                                    move(delta, false)
                                    anchor += delta * step
                                }
                            }
                            if (!c.pressed) {
                                if (!dragging && (!repeated || next != FlickDirection.CENTER)) {
                                    if (feedback.notified) options.afterTick()
                                    when (next) {
                                        FlickDirection.CENTER -> move(direction, false)
                                        FlickDirection.UP, FlickDirection.DOWN -> move(next.y, true)
                                        else -> move(next.x, false)
                                    }
                                }
                                break
                            }
                        }
                    } finally {
                        hold.cancel()
                        active = null
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        content()
        active?.let {
            FlickDial(ActiveFlickOverlay(arrows, it, center), with(LocalDensity.current) { center.y.toDp() * 2 }, 4.dp)
            if (it != FlickDirection.CENTER) FlickTriangle(it, Modifier.matchParentSize())
        }
    }
}

@Composable
internal fun DialPreview(settings: com.keyvoice.ime.data.KeyVoiceSettings) {
    var overlay by remember { mutableStateOf<ActiveFlickOverlay?>(null) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    var result by remember { mutableStateOf("長押ししてフリック") }
    val row = (64.8f * settings.keyboardHeightScale).dp
    KeyVoiceImeTheme {
        androidx.compose.runtime.CompositionLocalProvider(LocalGestures provides GestureOptions(
            settings.dialDiameter, settings.dialOpacity, settings.dialDistance,
            settings.flickDistanceDp, settings.hapticFeedback,
        )) {
            Row(Modifier.fillMaxWidth().onGloballyPositioned { origin = it.positionInRoot() },
                verticalAlignment = Alignment.CenterVertically) {
                FlickKeyButton(flickGrid.first().first(), origin, false, emptyMap(),
                    remember { mutableListOf() }, { _, _ -> }, { overlay = it }, { result = it.toString() },
                    { _, _ -> }, settings.flickDistanceDp, Modifier.size(82.dp, row))
                Text(result, modifier = Modifier.padding(12.dp), color = KeyVoiceColors.textPrimary)
                overlay?.let { FlickDial(it, row, 4.dp) }
            }
        }
    }
}
