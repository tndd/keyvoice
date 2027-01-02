package com.keyvoice.ime.ime.ui

import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Popup
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal data class GestureOptions(
    val diameter: Int = 114, val opacity: Int = 100, val distance: Int = 100,
    val threshold: Int = 20, val haptic: Boolean = true,
    val guideDelayMs: Int = 500,
    val repeatDelayMs: Int = 800,
    val previewDelete: (Int) -> String = { "" },
    val deleteRange: (String) -> Unit = {},
    val repeatDelete: () -> Unit = {},
    val afterTick: () -> Unit = {},
)
internal val LocalGestures = androidx.compose.runtime.compositionLocalOf { GestureOptions() }

private val arrows = FlickKeySpec('•', '◀', '▲', '▶', '▼')

@Composable
internal fun directionTick(): () -> Unit {
    val view = androidx.compose.ui.platform.LocalView.current
    val enabled = LocalGestures.current.haptic
    return {
        if (enabled) view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
    }
}
/** キーは独自のジェスチャーで動くため、読み上げ機能から押せるように操作を公開する。 */
internal fun Modifier.keySemantics(onLongPress: (() -> Unit)? = null, onPress: () -> Unit) =
    semantics(mergeDescendants = true) {
        role = Role.Button
        onClick { onPress(); true }
        if (onLongPress != null) onLongClick { onLongPress(); true }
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
            .keySemantics(
                onLongPress = if (editing != null) editing::propose else hold,
                onPress = { currentOnClick() },
            )
            .snapTarget(shape)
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
            .keySemantics(onLongPress = { currentOnLongPress() }) { currentOnClick() }
            .snapTarget(shape)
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
        modifier.keySemantics { currentOnTrigger() }.snapTarget(shape).clip(shape).background(if (pressed) pressedBackground else background)
            .pointerInput(Unit) {
                val step = 16.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    pressed = true
                    val gesture = DeleteGesture()
                    val job = scope.launch {
                        delay(360)
                        if (!gesture.hold()) return@launch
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
                            if (gesture.drag(n)) {
                                job.cancel()
                                preview = if (n > 0) options.previewDelete(n) else ""
                            }
                            if (!c.pressed) {
                                if (gesture.tap()) currentOnTrigger()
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
    var pressedAt by remember { androidx.compose.runtime.mutableLongStateOf(0L) }
    var pressed by remember { mutableStateOf(false) }
    var active by remember { mutableStateOf<FlickDirection?>(null) }
    var center by remember { mutableStateOf(Offset.Zero) }
    Box(
        modifier.keySemantics { move(direction, false) }.onGloballyPositioned { center = Offset(it.size.width / 2f, it.size.height / 2f) }
            .snapTarget()
            .clip(RoundedCornerShape(10.dp))
            .background(if (pressed) colors.actionKeyPressed else colors.actionKey)
            .pointerInput(direction, options.threshold, options.haptic, options.repeatDelayMs) {
                val threshold = options.threshold.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    pressedAt = down.uptimeMillis
                    pressed = true
                    active = FlickDirection.CENTER
                    val gesture = CursorGesture(direction, size.width, 14.dp.toPx())
                    val feedback = DirectionFeedback()
                    val hold = scope.launch {
                        delay(options.repeatDelayMs.toLong())
                        while (isActive) {
                            if (!gesture.hold()) break
                            // 反復開始後はガイド・方向矢印を閉じ、フリック操作と競合させない。
                            active = null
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
                            if (next != FlickDirection.CENTER) hold.cancel()
                            if (!gesture.isRepeating && next != active) {
                                if (feedback.transition(active ?: FlickDirection.CENTER, next, c.uptimeMillis)) tick()
                                active = next
                            }
                            gesture.update(next, displacement.x, !c.pressed)?.let {
                                if (feedback.notified) options.afterTick()
                                move(it.delta, it.vertical)
                            }
                            if (!c.pressed) break
                        }
                    } finally {
                        hold.cancel()
                        pressed = false
                        active = null
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        content()
        active?.let {
            FlickDial(ActiveFlickOverlay(arrows, it, center, pressedAt), with(LocalDensity.current) { center.y.toDp() * 2 }, 4.dp)
            if (it != FlickDirection.CENTER) FlickTriangle(it, Modifier.matchParentSize())
        }
    }
}
