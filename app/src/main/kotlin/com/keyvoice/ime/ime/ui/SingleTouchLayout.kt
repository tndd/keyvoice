package com.keyvoice.ime.ime.ui

import android.content.Context
import android.view.MotionEvent
import android.widget.FrameLayout
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import kotlin.math.hypot

/** 画面にあるキーの場所。キーの隙間や丸い角に触れた分を、近いキーへ寄せるために持つ。 */
internal class KeyAreas {
    private class Area(val bounds: Rect, val round: Boolean)

    private val areas = mutableMapOf<Any, Area>()

    fun put(token: Any, bounds: Rect, round: Boolean) {
        areas[token] = Area(bounds, round)
    }

    fun remove(token: Any) {
        areas.remove(token)
    }

    /**
     * [point] がどのキーの形にも入らず、[reach] 以内にキーがあれば、そのキーの内側までのずれを返す。
     * [corner] は角の丸みの半径。
     */
    fun snap(point: Offset, reach: Float, corner: Float): Offset {
        var nearest: Area? = null
        var best = reach
        for (area in areas.values) {
            val bounds = area.bounds
            val distance = hypot(
                maxOf(bounds.left - point.x, point.x - bounds.right, 0f),
                maxOf(bounds.top - point.y, point.y - bounds.bottom, 0f),
            )
            if (distance <= best) {
                nearest = area
                best = distance
            }
        }
        val bounds = nearest?.bounds ?: return Offset.Zero
        val half = minOf(bounds.width, bounds.height) / 2f
        val radius = if (nearest.round) half else minOf(corner, half)
        // 角の円の中心が動ける範囲。そこからの距離が半径以内なら、キーの形の内側。
        val core = bounds.deflate(radius)
        val anchor = Offset(point.x.coerceIn(core.left, core.right), point.y.coerceIn(core.top, core.bottom))
        val away = point - anchor
        val length = away.getDistance()
        val inside = radius - 1f
        if (length <= inside) return Offset.Zero
        return anchor + away * (inside / length) - point
    }
}

internal val LocalKeyAreas = staticCompositionLocalOf<KeyAreas?> { null }

/** このキーを、隙間のタッチを寄せる先にする。 */
@Composable
internal fun Modifier.snapTarget(shape: Shape? = null): Modifier {
    val areas = LocalKeyAreas.current ?: return this
    val token = remember { Any() }
    DisposableEffect(areas) { onDispose { areas.remove(token) } }
    return onGloballyPositioned { areas.put(token, it.boundsInRoot(), shape == CircleShape) }
}

/**
 * 中の画面に指を1本ずつ伝える。次の指が触れたら、前の指はその位置で離したことにする。
 *
 * 速く打つと、前の指が離れる前に次のキーを押す。離した順に文字を入れると順番が入れ替わるため、
 * 次のキーを押した時点で前のキーを、その時の向きで確定させる。
 */
internal class SingleTouchLayout(context: Context, private val keys: KeyAreas) : FrameLayout(context) {
    private var active = NONE
    private var downTime = 0L
    private var snapped = Offset.Zero

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        val index = event.actionIndex
        return when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> begin(event, 0)
            MotionEvent.ACTION_POINTER_DOWN -> {
                end(event)
                begin(event, index)
            }
            MotionEvent.ACTION_MOVE -> {
                val at = event.findPointerIndex(active)
                if (at >= 0) send(event, at, MotionEvent.ACTION_MOVE)
                true
            }
            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP -> {
                // 先に離したことにした指が本当に離れても、何も起こさない。
                if (event.getPointerId(index) == active) end(event)
                true
            }
            MotionEvent.ACTION_CANCEL -> {
                val at = event.findPointerIndex(active)
                active = NONE
                if (at >= 0) send(event, at, MotionEvent.ACTION_CANCEL)
                true
            }
            else -> super.dispatchTouchEvent(event)
        }
    }

    private fun begin(event: MotionEvent, index: Int): Boolean {
        active = event.getPointerId(index)
        downTime = event.eventTime
        val density = resources.displayMetrics.density
        snapped = keys.snap(Offset(event.getX(index), event.getY(index)), SNAP_DP * density, CORNER_DP * density)
        return send(event, index, MotionEvent.ACTION_DOWN)
    }

    private fun end(event: MotionEvent) {
        val index = event.findPointerIndex(active)
        active = NONE
        if (index >= 0) send(event, index, MotionEvent.ACTION_UP)
    }

    /** [index] の指だけの操作として伝える。画面上の位置とビュー内の位置の両方を保つ。 */
    private fun send(event: MotionEvent, index: Int, action: Int): Boolean {
        val properties = MotionEvent.PointerProperties().also { event.getPointerProperties(index, it) }
        val coords = MotionEvent.PointerCoords().also { event.getPointerCoords(index, it) }
        val x = coords.x
        val y = coords.y
        coords.x = event.getRawX(index)
        coords.y = event.getRawY(index)
        val offsetX = x - coords.x
        val offsetY = y - coords.y
        // 触れ始めに寄せた分は指を離すまで保ち、指の動き（フリック）は変えない。
        coords.x += snapped.x
        coords.y += snapped.y
        val single = MotionEvent.obtain(
            downTime, event.eventTime, action, 1, arrayOf(properties), arrayOf(coords), event.metaState,
            event.buttonState, event.xPrecision, event.yPrecision, event.deviceId, event.edgeFlags, event.source, event.flags,
        )
        single.offsetLocation(offsetX, offsetY)
        return try {
            super.dispatchTouchEvent(single)
        } finally {
            single.recycle()
        }
    }

    private companion object {
        const val NONE = -1

        /** キーの間隔（最大6dp）の角まで届く距離。 */
        const val SNAP_DP = 5f
        const val CORNER_DP = 10f
    }
}
