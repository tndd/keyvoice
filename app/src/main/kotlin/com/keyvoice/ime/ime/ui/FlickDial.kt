package com.keyvoice.ime.ime.ui

import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/** フリック中にキーの上へ出す円形ガイド。 */
internal data class ActiveFlickOverlay(
    val spec: FlickKeySpec,
    val direction: FlickDirection,
    val keyCenterInContainer: Offset,
    val pressedAt: Long,
)

@Composable
internal fun FlickTriangle(direction: FlickDirection, modifier: Modifier) {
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

private val dialShadowPadding = 8.dp

/** 押している間のガイド。下のキーへのタッチを横取りしないよう、触れられないウィンドウにする。 */
internal val guidePopupProperties = PopupProperties(
    flags = android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
        android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
        // 画面の端や IME の外にも、切り詰めずに出す。
        android.view.WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
    dismissOnClickOutside = false,
)

/** [center] のキーから [pitch] 上を下端にして置く。IME の領域の外にも出る。 */
@Composable
internal fun GuidePopup(center: IntOffset, pitch: Int, content: @Composable () -> Unit) {
    val padding = with(LocalDensity.current) { dialShadowPadding.roundToPx() }
    Popup(
        popupPositionProvider = object : androidx.compose.ui.window.PopupPositionProvider {
            override fun calculatePosition(
                anchorBounds: androidx.compose.ui.unit.IntRect,
                windowSize: androidx.compose.ui.unit.IntSize,
                layoutDirection: androidx.compose.ui.unit.LayoutDirection,
                popupContentSize: androidx.compose.ui.unit.IntSize,
            ) = IntOffset(
                (anchorBounds.left + center.x - popupContentSize.width / 2)
                    .coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
                anchorBounds.top + center.y - pitch - popupContentSize.height + padding,
            )
        },
        properties = guidePopupProperties,
    ) {
        Box(Modifier.padding(dialShadowPadding)) { content() }
    }
}

@Composable
internal fun FlickDial(
    overlay: ActiveFlickOverlay,
    rowHeight: Dp,
    rowGap: Dp,
) {
    // 下端をキー中心からちょうど1段上に置く。最上段でもIME領域の外に描画する。
    val waitMs = LocalGestures.current.guideDelayMs
    var ready by remember(overlay.pressedAt, waitMs) {
        mutableStateOf(waitMs <= 0 || overlay.pressedAt + waitMs <= android.os.SystemClock.uptimeMillis())
    }
    androidx.compose.runtime.LaunchedEffect(overlay.pressedAt, waitMs) {
        if (ready) return@LaunchedEffect
        delay((overlay.pressedAt + waitMs - android.os.SystemClock.uptimeMillis()).coerceAtLeast(0L))
        ready = true
    }
    if (!ready) return
    val options = LocalGestures.current
    val center = overlay.keyCenterInContainer
    val pitch = with(LocalDensity.current) { (rowHeight.roundToPx() + rowGap.roundToPx()) * options.distance / 100 }
    GuidePopup(IntOffset(center.x.roundToInt(), center.y.roundToInt()), pitch) { DialFace(overlay) }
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
                Text(
                    text = overlay.spec.charFor(direction).toString(),
                    color = if (highlighted) colors.onPrimaryAccent else colors.textPrimary,
                    fontSize = ((if (selected) 23 else 15) * scale).sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                )
            }
        }
    }
}
