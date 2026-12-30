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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.automirrored.rounded.KeyboardReturn
import androidx.compose.material.icons.rounded.KeyboardCapslock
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.keyvoice.converter.SwipePoint
import com.keyvoice.ime.data.KeyboardLayoutMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.roundToInt

private val qwertyRow1 = listOf('q', 'w', 'e', 'r', 't', 'y', 'u', 'i', 'o', 'p')
private val qwertyRow1Digits = mapOf(
    'q' to '1', 'w' to '2', 'e' to '3', 'r' to '4', 't' to '5',
    'y' to '6', 'u' to '7', 'i' to '8', 'o' to '9', 'p' to '0',
)
private val qwertyRow2 = listOf('a', 's', 'd', 'f', 'g', 'h', 'j', 'k', 'l')
private val qwertyRow3 = listOf('z', 'x', 'c', 'v', 'b', 'n', 'm')

private data class KeyPopPreview(
    val label: String,
    val centerInArea: Offset,
)

/**
 * フラット QWERTY（英語 ABC / ローマ字）キーボード。
 * - 左下を 12キーと同じ「あ/A」に統一（タップでかなへ復帰、長押しで切替・設定メニュー）
 * - 右下をブランドブルー丸型 Enter に統一
 * - 上段 q〜p の長押し（350ms）で数字 1〜0 を直接入力
 * - スワイプ入力は英語モード（QWERTY_EN）限定
 */
@Composable
fun QwertyKeyboard(
    layoutMode: KeyboardLayoutMode,
    splitMode: Boolean,
    shiftActive: Boolean,
    hasComposing: Boolean,
    heightScale: Float,
    englishSwipeEnabled: Boolean,
    onQwertyChar: (Char) -> Unit,
    onEnglishSwipe: (path: List<SwipePoint>, keyCenters: Map<Char, SwipePoint>) -> Unit,
    onDirectText: (String) -> Unit,
    onBackspace: () -> Unit,
    onSpace: () -> Unit,
    edits: com.keyvoice.ime.ime.CorrectionSession,
    onEnter: () -> Unit,
    onShift: () -> Unit,
    onCycleLayout: () -> Unit,
    onSwitchNumpad: () -> Unit,
    onOpenQuickMenu: () -> Unit,
    onToggleVoice: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = KeyVoiceColors
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val rowHeight = (48f * heightScale).dp
    val isEnglishSwipeActive = layoutMode == KeyboardLayoutMode.QWERTY_EN && englishSwipeEnabled

    val swipeThresholdPx = with(density) { 22.dp.toPx() }
    val minTrailStepPx = with(density) { 4.dp.toPx() }

    var alphaAreaRootOffset by remember { mutableStateOf(Offset.Zero) }
    val keyRectsInRoot = remember { mutableStateMapOf<Char, Rect>() }
    val swipeTrail = remember { mutableStateListOf<Offset>() }
    var activeSwipeKey by remember { mutableStateOf<Char?>(null) }
    var keyPopPreview by remember { mutableStateOf<KeyPopPreview?>(null) }

    val currentAlphaRootOffset by rememberUpdatedState(alphaAreaRootOffset)
    val currentOnQwertyChar by rememberUpdatedState(onQwertyChar)
    val currentOnDirectText by rememberUpdatedState(onDirectText)
    val currentOnEnglishSwipe by rememberUpdatedState(onEnglishSwipe)
    val currentShiftActive by rememberUpdatedState(shiftActive)

    Column(
        modifier = modifier
            .background(colors.background)
            .padding(horizontal = 5.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .onGloballyPositioned { coords ->
                    alphaAreaRootOffset = coords.positionInRoot()
                }
                .then(
                    if (isEnglishSwipeActive) {
                        Modifier.pointerInput(layoutMode, splitMode, isEnglishSwipeActive) {
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                val areaOrigin = currentAlphaRootOffset
                                val localRects = keyRectsInRoot.mapValues { (_, r) ->
                                    r.translate(-areaOrigin)
                                }
                                val startChar = findHitChar(down.position, localRects)
                                    ?: return@awaitEachGesture

                                down.consume()
                                val startPos = down.position
                                var isSwiping = false
                                var digitCommitted = false
                                var lastTrailPos = startPos
                                activeSwipeKey = startChar
                                val rect = localRects[startChar]
                                if (rect != null) {
                                    val lbl = if (currentShiftActive) startChar.uppercaseChar().toString() else startChar.toString()
                                    keyPopPreview = KeyPopPreview(lbl, rect.center)
                                }
                                swipeTrail.clear()
                                swipeTrail.add(startPos)

                                val longPressDigit = qwertyRow1Digits[startChar]
                                val lpJob = longPressDigit?.let { digit ->
                                    scope.launch {
                                        delay(350L)
                                        if (!isSwiping) {
                                            digitCommitted = true
                                            if (rect != null) {
                                                keyPopPreview = KeyPopPreview(digit.toString(), rect.center)
                                            }
                                            currentOnDirectText(digit.toString())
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
                                        val pos = change.position
                                        if (!digitCommitted) {
                                            if (!isSwiping && hypot(pos.x - startPos.x, pos.y - startPos.y) >= swipeThresholdPx) {
                                                lpJob?.cancel()
                                                isSwiping = true
                                                keyPopPreview = null
                                                activeSwipeKey = null
                                            }
                                            if (isSwiping && hypot(pos.x - lastTrailPos.x, pos.y - lastTrailPos.y) >= minTrailStepPx) {
                                                swipeTrail.add(pos)
                                                lastTrailPos = pos
                                            }
                                        }
                                        change.consume()
                                    }
                                } finally {
                                    lpJob?.cancel()
                                }

                                val capturedTrail = swipeTrail.toList()
                                swipeTrail.clear()
                                activeSwipeKey = null
                                keyPopPreview = null

                                if (releasedCleanly && !digitCommitted) {
                                    if (isSwiping && capturedTrail.size >= 2) {
                                        val centers = localRects.mapValues { (_, r) ->
                                            SwipePoint(r.center.x, r.center.y)
                                        }
                                        val path = capturedTrail.map { SwipePoint(it.x, it.y) }
                                        currentOnEnglishSwipe(path, centers)
                                    } else {
                                        currentOnQwertyChar(startChar)
                                    }
                                }
                            }
                        }
                    } else {
                        Modifier
                    }
                ),
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                // Row 1 (with subtle top-right 1-0 long-press hints)
                QwertyKeyRow(
                    keys = qwertyRow1,
                    rowHeight = rowHeight,
                    splitIndex = if (splitMode) 5 else -1,
                    shiftActive = shiftActive && layoutMode == KeyboardLayoutMode.QWERTY_EN,
                    interceptedBySwipe = isEnglishSwipeActive,
                    activeSwipeKey = activeSwipeKey,
                    alphaAreaRootOffset = alphaAreaRootOffset,
                    onMeasureKeyRoot = { ch, rect -> keyRectsInRoot[ch] = rect },
                    onPreviewChange = { keyPopPreview = it },
                    centerSlot = null,
                    onChar = onQwertyChar,
                    onLongPressDigit = { digit -> onDirectText(digit.toString()) },
                )

                // Row 2
                QwertyKeyRow(
                    keys = qwertyRow2,
                    rowHeight = rowHeight,
                    splitIndex = if (splitMode) 5 else -1,
                    shiftActive = shiftActive && layoutMode == KeyboardLayoutMode.QWERTY_EN,
                    interceptedBySwipe = isEnglishSwipeActive,
                    activeSwipeKey = activeSwipeKey,
                    alphaAreaRootOffset = alphaAreaRootOffset,
                    onMeasureKeyRoot = { ch, rect -> keyRectsInRoot[ch] = rect },
                    onPreviewChange = { keyPopPreview = it },
                    centerSlot = if (splitMode) {
                        {
                            ActionKeyBox(
                                modifier = Modifier
                                    .width(56.dp)
                                    .fillMaxHeight(),
                                onClick = onToggleVoice,
                                onHold = { edits.start(com.keyvoice.ime.ime.VoiceAction.COMMAND) },
                            ) {
                                Icon(
                                    imageVector = KeyVoiceIcons.VoiceWave,
                                    contentDescription = "音声",
                                    tint = colors.textPrimary,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                    } else {
                        null
                    },
                    onChar = onQwertyChar,
                    onLongPressDigit = {},
                )

                // Row 3: [Shift] [z..m] [BS]
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(rowHeight),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    ActionKeyBox(
                        modifier = Modifier
                            .weight(1.35f)
                            .fillMaxHeight(),
                        shape = RoundedCornerShape(8.dp),
                        background = if (shiftActive) colors.primaryAccent else colors.actionKey,
                        pressedBackground = if (shiftActive) colors.primaryAccent.copy(alpha = 0.85f) else colors.actionKeyPressed,
                        onClick = onShift,
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.KeyboardCapslock,
                            contentDescription = "Shift",
                            tint = if (shiftActive) colors.onPrimaryAccent else colors.textPrimary,
                            modifier = Modifier.size(20.dp),
                        )
                    }

                    qwertyRow3.forEachIndexed { idx, ch ->
                        if (splitMode && idx == qwertyRow3.size / 2) {
                            Spacer(Modifier.width(56.dp))
                        }
                        val label = if (shiftActive && layoutMode == KeyboardLayoutMode.QWERTY_EN) {
                            ch.uppercaseChar().toString()
                        } else {
                            ch.toString()
                        }
                        CharKeyBox(
                            ch = ch,
                            label = label,
                            digitHint = null,
                            interceptedBySwipe = isEnglishSwipeActive,
                            forcePressed = activeSwipeKey == ch,
                            alphaAreaRootOffset = alphaAreaRootOffset,
                            onMeasureKeyRoot = { keyRectsInRoot[ch] = it },
                            onPreviewChange = { keyPopPreview = it },
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
                            onClick = { onQwertyChar(ch) },
                            onLongPressDigit = {},
                        )
                    }

                    RepeatableActionKeyBox(
                        modifier = Modifier
                            .weight(1.35f)
                            .fillMaxHeight(),
                        shape = RoundedCornerShape(8.dp),
                        onTrigger = onBackspace,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.Backspace,
                            contentDescription = "削除",
                            tint = colors.textPrimary,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }

            // 英語限定スワイプ軌跡オーバーレイ
            if (swipeTrail.size >= 2) {
                Canvas(
                    modifier = Modifier
                        .matchParentSize()
                        .zIndex(15f),
                ) {
                    val total = swipeTrail.size - 1
                    val minW = 2.5.dp.toPx()
                    val maxW = 8.dp.toPx()
                    for (i in 0 until total) {
                        val t = (i + 1).toFloat() / total.toFloat()
                        val strokeColor = lerp(colors.secondaryAccent, colors.primaryAccent, t)
                        val strokeW = minW + (maxW - minW) * t
                        drawLine(
                            color = strokeColor.copy(alpha = 0.22f * t),
                            start = swipeTrail[i],
                            end = swipeTrail[i + 1],
                            strokeWidth = strokeW * 1.9f,
                            cap = StrokeCap.Round,
                        )
                        drawLine(
                            color = strokeColor.copy(alpha = 0.35f + 0.65f * t),
                            start = swipeTrail[i],
                            end = swipeTrail[i + 1],
                            strokeWidth = strokeW,
                            cap = StrokeCap.Round,
                        )
                    }
                }
            }

            // キー押下拡大プレビュー
            keyPopPreview?.let { pop ->
                val popW = 46.dp
                val popH = 52.dp
                val popWPx = with(density) { popW.toPx() }
                val popHPx = with(density) { popH.toPx() }
                val x = (pop.centerInArea.x - popWPx / 2f).coerceAtLeast(2f).roundToInt()
                val y = (pop.centerInArea.y - popHPx - with(density) { 18.dp.toPx() })
                    .coerceAtLeast(-with(density) { 28.dp.toPx() })
                    .roundToInt()
                val popShape = RoundedCornerShape(12.dp)
                Box(
                    modifier = Modifier
                        .zIndex(20f)
                        .offset { IntOffset(x, y) }
                        .size(width = popW, height = popH)
                        .shadow(5.dp, popShape, clip = false)
                        .clip(popShape)
                        .background(colors.popupSurface)
                        .border(1.dp, colors.popupBorder, popShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = pop.label,
                        color = colors.primaryAccent,
                        fontSize = 24.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }

        // Row 4: [あ/A (左下統一)] [123] [音声入力] [スペース] [.] [青丸 Enter]
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(rowHeight),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            LongPressActionKeyBox(
                modifier = Modifier
                    .weight(1.25f)
                    .fillMaxHeight(),
                shape = RoundedCornerShape(9.dp),
                onClick = onCycleLayout,
                onLongPress = onOpenQuickMenu,
            ) {
                Text(
                    text = "あ/A",
                    color = colors.textPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            ActionKeyBox(
                modifier = Modifier
                    .weight(1.05f)
                    .fillMaxHeight(),
                shape = RoundedCornerShape(9.dp),
                onClick = onSwitchNumpad,
            ) {
                Text(
                    text = "123",
                    color = colors.textPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            ActionKeyBox(
                modifier = Modifier
                    .weight(0.95f)
                    .fillMaxHeight(),
                shape = RoundedCornerShape(9.dp),
                onClick = onToggleVoice,
                onHold = { edits.start(com.keyvoice.ime.ime.VoiceAction.COMMAND) },
            ) {
                Icon(
                    imageVector = KeyVoiceIcons.VoiceWave,
                    contentDescription = "音声入力",
                    tint = colors.textPrimary,
                    modifier = Modifier.size(20.dp),
                )
            }

            ActionKeyBox(
                modifier = Modifier
                    .weight(3.0f)
                    .fillMaxHeight(),
                shape = RoundedCornerShape(9.dp),
                background = if (hasComposing) colors.primaryContainer else colors.keyBackground,
                pressedBackground = colors.keyPressed,
                onClick = onSpace,
                editing = edits,
            ) {
                Text(
                    text = when {
                        hasComposing -> "変換"
                        layoutMode == KeyboardLayoutMode.QWERTY_EN && englishSwipeEnabled -> "English • Swipe"
                        layoutMode == KeyboardLayoutMode.QWERTY_EN -> "English"
                        else -> "スペース"
                    },
                    color = if (hasComposing) colors.primaryAccent else colors.textSecondary,
                    fontSize = 12.sp,
                    fontWeight = if (hasComposing) FontWeight.Bold else FontWeight.Medium,
                )
            }

            ActionKeyBox(
                modifier = Modifier
                    .weight(0.9f)
                    .fillMaxHeight(),
                shape = RoundedCornerShape(9.dp),
                onClick = { onDirectText(if (layoutMode == KeyboardLayoutMode.QWERTY_EN) "." else "。") },
            ) {
                Text(
                    text = if (layoutMode == KeyboardLayoutMode.QWERTY_EN) "." else "。",
                    color = colors.textPrimary,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Medium,
                )
            }

            ActionKeyBox(
                modifier = Modifier
                    .weight(1.35f)
                    .fillMaxHeight(),
                shape = CircleShape,
                background = colors.primaryAccent,
                pressedBackground = colors.primaryAccent.copy(alpha = 0.85f),
                onClick = onEnter,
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
    rowHeight: androidx.compose.ui.unit.Dp,
    splitIndex: Int,
    shiftActive: Boolean,
    interceptedBySwipe: Boolean,
    activeSwipeKey: Char?,
    alphaAreaRootOffset: Offset,
    onMeasureKeyRoot: (Char, Rect) -> Unit,
    onPreviewChange: (KeyPopPreview?) -> Unit,
    centerSlot: (@Composable () -> Unit)?,
    onChar: (Char) -> Unit,
    onLongPressDigit: (Char) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(rowHeight),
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
            val digitHint = qwertyRow1Digits[ch]
            CharKeyBox(
                ch = ch,
                label = label,
                digitHint = digitHint,
                interceptedBySwipe = interceptedBySwipe,
                forcePressed = activeSwipeKey == ch,
                alphaAreaRootOffset = alphaAreaRootOffset,
                onMeasureKeyRoot = { onMeasureKeyRoot(ch, it) },
                onPreviewChange = onPreviewChange,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                onClick = { onChar(ch) },
                onLongPressDigit = onLongPressDigit,
            )
        }
    }
}

@Composable
private fun CharKeyBox(
    ch: Char,
    label: String,
    digitHint: Char?,
    interceptedBySwipe: Boolean,
    forcePressed: Boolean,
    alphaAreaRootOffset: Offset,
    onMeasureKeyRoot: (Rect) -> Unit,
    onPreviewChange: (KeyPopPreview?) -> Unit,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onLongPressDigit: (Char) -> Unit,
) {
    val colors = KeyVoiceColors
    val scope = rememberCoroutineScope()
    val currentOnClick by rememberUpdatedState(onClick)
    val currentOnLongPressDigit by rememberUpdatedState(onLongPressDigit)
    val currentOnPreview by rememberUpdatedState(onPreviewChange)
    val currentAreaOrigin by rememberUpdatedState(alphaAreaRootOffset)
    var localPressed by remember { mutableStateOf(false) }
    var rectInRoot by remember { mutableStateOf(Rect.Zero) }
    val pressed = localPressed || forcePressed
    val shape = RoundedCornerShape(8.dp)

    Box(
        modifier = modifier
            .onGloballyPositioned { coords ->
                val topLeft = coords.positionInRoot()
                val rect = Rect(
                    left = topLeft.x,
                    top = topLeft.y,
                    right = topLeft.x + coords.size.width,
                    bottom = topLeft.y + coords.size.height,
                )
                rectInRoot = rect
                onMeasureKeyRoot(rect)
            }
            .clip(shape)
            .background(if (pressed) colors.keyPressed else colors.keyBackground)
            .then(
                if (!interceptedBySwipe) {
                    Modifier.pointerInput(ch, label, digitHint) {
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            localPressed = true
                            var digitCommitted = false
                            currentOnPreview(KeyPopPreview(label, rectInRoot.translate(-currentAreaOrigin).center))
                            val lpJob = digitHint?.let { digit ->
                                scope.launch {
                                    delay(350L)
                                    digitCommitted = true
                                    currentOnPreview(KeyPopPreview(digit.toString(), rectInRoot.translate(-currentAreaOrigin).center))
                                    currentOnLongPressDigit(digit)
                                }
                            }
                            try {
                                val up = waitForUpOrCancellation()
                                if (up != null && !digitCommitted) {
                                    currentOnClick()
                                }
                            } finally {
                                lpJob?.cancel()
                                localPressed = false
                                currentOnPreview(null)
                            }
                        }
                    }
                } else {
                    Modifier
                }
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (digitHint != null) {
            Text(
                text = digitHint.toString(),
                color = colors.hintText,
                fontSize = 9.sp,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 2.dp, end = 3.dp),
            )
        }
        Text(
            text = label,
            color = if (pressed) colors.primaryAccent else colors.textPrimary,
            fontSize = 17.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

private fun findHitChar(position: Offset, keyRects: Map<Char, Rect>): Char? {
    for ((ch, rect) in keyRects) {
        if (rect.contains(position)) return ch
    }
    var bestChar: Char? = null
    var bestDist = 28f
    for ((ch, rect) in keyRects) {
        val d = hypot(position.x - rect.center.x, position.y - rect.center.y)
        if (d < bestDist) {
            bestDist = d
            bestChar = ch
        }
    }
    return bestChar
}
