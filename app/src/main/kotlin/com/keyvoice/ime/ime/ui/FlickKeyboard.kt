package com.keyvoice.ime.ime.ui

import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.rounded.ArrowLeft
import androidx.compose.material.icons.rounded.ArrowRight
import androidx.compose.material.icons.rounded.SpaceBar
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.keyvoice.converter.SwipePoint
import com.keyvoice.ime.ui.KeyVoiceIcons
import kotlin.math.hypot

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
 * - 3キー以上を方向転換またはゆっくりなぞると自動で日本語グライド軌跡へ移行して一括変換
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
                        EnterKeyIcon(Modifier.size(21.dp))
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
            // 読み上げでは、フリックの文字を追加の操作として選べるようにする。
            .clearAndSetSemantics {
                role = Role.Button
                contentDescription = spec.center.toString()
                onClick { currentOnCommit(spec.center); true }
                customActions = listOfNotNull(spec.left, spec.up, spec.right, spec.down).map { ch ->
                    CustomAccessibilityAction(ch.toString()) { currentOnCommit(ch); true }
                }
            }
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
            .snapTarget(shape)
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
                    val gesture = KanaGesture(spec.glideKeyIndex)
                    val localPath = ArrayList<Offset>(32)
                    var lastTrailPt = btnOriginInContainer + startPos
                    localPath.add(lastTrailPt)

                    activeDirection = dir
                    currentOnOverlay(ActiveFlickOverlay(spec, dir, relativeCenter, down.uptimeMillis))


                    var releasedCleanly = false
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (change.isConsumed) break
                            if (!change.pressed) {
                                // 素早いフリックでは移動の通知が間引かれるので、離した位置で方向を決める。
                                if (!isGliding) {
                                    val moved = change.position - startPos
                                    dir = resolveFlickDirection(spec, moved.x, moved.y, thresholdPx)
                                }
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
                            // 移動量をキーの幅・高さで正規化し、配列や端末サイズに依存させない
                            if (currentSwipeEnabled && spec.glideKeyIndex != null && !isGliding) {
                                val hitIdx = findHitKanaKey(posInContainer, localKanaRects)
                                val delta = change.position - startPos
                                if (gesture.visit(hitIdx, delta.x / size.width, delta.y / size.height,
                                        change.uptimeMillis - down.uptimeMillis)) {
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
                                    currentOnOverlay(ActiveFlickOverlay(spec, dir, relativeCenter, down.uptimeMillis))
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

private fun findHitKanaKey(position: Offset, keyRects: Map<Int, Rect>): Int? {
    for ((idx, rect) in keyRects) {
        if (rect.contains(position)) return idx
    }
    return null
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
            settings.flickDistanceDp, settings.hapticFeedback, settings.guideDelayMs, settings.repeatDelayMs,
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
