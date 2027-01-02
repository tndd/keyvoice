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
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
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
import kotlin.math.hypot
import kotlin.math.roundToInt

private val qwertyRow1 = listOf('q', 'w', 'e', 'r', 't', 'y', 'u', 'i', 'o', 'p')
internal val qwertyHints = "qwertyuiopasdfghjklzxcvbnm"
    .zip("1234567890@#¥%&-+()*/:;!?_").toMap()

/** 上フリックで入る文字。ローマ字配列の「-」は長音になる。 */
internal fun qwertyHint(ch: Char, layout: KeyboardLayoutMode): Char =
    qwertyHints.getValue(ch).let { if (it == '-' && layout == KeyboardLayoutMode.QWERTY_JP) 'ー' else it }

internal fun isUpFlick(dx: Float, dy: Float, threshold: Float): Boolean =
    dy <= -threshold && kotlin.math.abs(dx) < -dy * 0.75f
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
 * - 上フリックで数字と記号を入力
 * - スワイプ入力は英語モード（QWERTY_EN）限定
 */
@Composable
fun QwertyKeyboard(
    layoutMode: KeyboardLayoutMode,
    splitMode: Boolean,
    shiftActive: Boolean,
    hasComposing: Boolean,
    heightScale: Float,
    flickDistanceDp: Int,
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
    val flickPx = with(density) { flickDistanceDp.dp.toPx() }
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
    val currentLayout by rememberUpdatedState(layoutMode)
    // 長音は読みの一部なので、ローマ字の「-」として渡す。
    fun enterHint(hint: Char) {
        if (hint == 'ー') currentOnQwertyChar('-') else currentOnDirectText(hint.toString())
    }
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
                .pointerInput(layoutMode, splitMode, isEnglishSwipeActive, flickPx) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val origin = currentAlphaRootOffset
                        val rects = keyRectsInRoot.mapValues { it.value.translate(-origin) }
                        val ch = findHitChar(down.position, rects) ?: return@awaitEachGesture
                        down.consume()
                        val center = rects.getValue(ch).center
                        val label = if (currentShiftActive) ch.uppercaseChar() else ch
                        val hint = qwertyHint(ch, currentLayout)
                        activeSwipeKey = ch
                        keyPopPreview = KeyPopPreview(label.toString(), center)
                        val path = mutableListOf(down.position)
                        var glide = false
                        try {
                            while (true) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                if (change.isConsumed) break
                                change.consume()
                                val pos = change.position
                                val delta = pos - down.position
                                val up = isUpFlick(delta.x, delta.y, flickPx)
                                if ((pos - path.last()).getDistance() >= minTrailStepPx) path.add(pos)
                                // 上方向の途中では英単語入力に移らず、横に曲がれば軌跡を復元する。
                                if (!glide && isEnglishSwipeActive && delta.getDistance() >= swipeThresholdPx &&
                                    !isUpFlick(delta.x, delta.y, 0f)
                                ) {
                                    glide = true
                                    keyPopPreview = null
                                    activeSwipeKey = null
                                    swipeTrail.addAll(path)
                                } else if (glide) {
                                    if (swipeTrail.last() != path.last()) swipeTrail.add(path.last())
                                } else {
                                    keyPopPreview = KeyPopPreview((if (up) hint else label).toString(), center)
                                }
                                if (!change.pressed) {
                                    when {
                                        glide -> currentOnEnglishSwipe(
                                            path.map { SwipePoint(it.x, it.y) },
                                            rects.mapValues { SwipePoint(it.value.center.x, it.value.center.y) },
                                        )
                                        up -> enterHint(hint)
                                        else -> currentOnQwertyChar(ch)
                                    }
                                    break
                                }
                            }
                        } finally {
                            swipeTrail.clear()
                            activeSwipeKey = null
                            keyPopPreview = null
                        }
                    }
                },
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                QwertyKeyRow(
                    keys = qwertyRow1,
                    rowHeight = rowHeight,
                    splitIndex = if (splitMode) 5 else -1,
                    shiftActive = shiftActive && layoutMode == KeyboardLayoutMode.QWERTY_EN,
                    activeSwipeKey = activeSwipeKey,
                    onMeasureKeyRoot = { ch, rect -> keyRectsInRoot[ch] = rect },
                    layoutMode = layoutMode,
                    onPress = { currentOnQwertyChar(it) },
                    onHint = ::enterHint,
                    centerSlot = null,
                )

                // Row 2
                QwertyKeyRow(
                    keys = qwertyRow2,
                    rowHeight = rowHeight,
                    splitIndex = if (splitMode) 5 else -1,
                    shiftActive = shiftActive && layoutMode == KeyboardLayoutMode.QWERTY_EN,
                    activeSwipeKey = activeSwipeKey,
                    onMeasureKeyRoot = { ch, rect -> keyRectsInRoot[ch] = rect },
                    layoutMode = layoutMode,
                    onPress = { currentOnQwertyChar(it) },
                    onHint = ::enterHint,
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
                                    tint = colors.secondaryAccent,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                    } else {
                        null
                    },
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
                            label = label,
                            hint = qwertyHint(ch, layoutMode),
                            onPress = { currentOnQwertyChar(ch) },
                            onHint = ::enterHint,
                            forcePressed = activeSwipeKey == ch,
                            onMeasureKeyRoot = { keyRectsInRoot[ch] = it },
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight(),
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

        // Row 4: [あ/A (左下統一)] [123] [スペース] [.] [音声入力] [青丸 Enter]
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
                    .weight(if (layoutMode == KeyboardLayoutMode.QWERTY_JP) 2.2f else 3.0f)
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

            if (layoutMode == KeyboardLayoutMode.QWERTY_JP) ActionKeyBox(
                modifier = Modifier
                    .weight(0.9f)
                    .fillMaxHeight(),
                shape = RoundedCornerShape(9.dp),
                onClick = { onDirectText("、") },
            ) {
                Text("、", color = colors.textPrimary, fontSize = 17.sp, fontWeight = FontWeight.Medium)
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
                    .weight(0.95f)
                    .fillMaxHeight(),
                shape = RoundedCornerShape(9.dp),
                onClick = onToggleVoice,
                onHold = { edits.start(com.keyvoice.ime.ime.VoiceAction.COMMAND) },
            ) {
                Icon(
                    imageVector = KeyVoiceIcons.VoiceWave,
                    contentDescription = "音声入力",
                    tint = colors.secondaryAccent,
                    modifier = Modifier.size(20.dp),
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
                    EnterKeyIcon(Modifier.size(20.dp))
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
    activeSwipeKey: Char?,
    onMeasureKeyRoot: (Char, Rect) -> Unit,
    layoutMode: KeyboardLayoutMode,
    onPress: (Char) -> Unit,
    onHint: (Char) -> Unit,
    centerSlot: (@Composable () -> Unit)?,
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
            val hint = qwertyHint(ch, layoutMode)
            CharKeyBox(
                label = label,
                hint = hint,
                onPress = { onPress(ch) },
                onHint = onHint,
                forcePressed = activeSwipeKey == ch,
                onMeasureKeyRoot = { onMeasureKeyRoot(ch, it) },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
            )
        }
    }
}

@Composable
private fun CharKeyBox(
    label: String,
    hint: Char,
    onPress: () -> Unit,
    onHint: (Char) -> Unit,
    forcePressed: Boolean,
    onMeasureKeyRoot: (Rect) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = KeyVoiceColors
    val pressed = forcePressed
    val shape = RoundedCornerShape(8.dp)

    Box(
        modifier = modifier
            .clearAndSetSemantics {
                role = Role.Button
                contentDescription = label
                onClick { onPress(); true }
                customActions = listOf(CustomAccessibilityAction(hint.toString()) { onHint(hint); true })
            }
            .onGloballyPositioned { coords ->
                val topLeft = coords.positionInRoot()
                val rect = Rect(
                    left = topLeft.x,
                    top = topLeft.y,
                    right = topLeft.x + coords.size.width,
                    bottom = topLeft.y + coords.size.height,
                )
                onMeasureKeyRoot(rect)
            }
            .snapTarget(shape)
            .clip(shape)
            .background(if (pressed) colors.keyPressed else colors.keyBackground),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = hint.toString(),
            color = colors.hintText,
            fontSize = 9.sp,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 2.dp, end = 3.dp),
        )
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
