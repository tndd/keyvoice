package com.keyvoice.ime.ime.ui

import kotlin.math.abs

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

internal data class FlickKeySpec(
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

internal fun resolveFlickDirection(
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

// 1回の押下につき1インスタンス。キャンセル時は離指を通知せず破棄する。
internal class KanaGesture(start: Int?) {
    private val visited = mutableSetOf<Int>().apply { if (start != null) add(start) }
    private var axis: FlickDirection? = null

    // 素早い直線は行をまたいでもフリック。方向転換または丁寧になぞる操作で移行。
    fun visit(key: Int?, dx: Float, dy: Float, elapsed: Long): Boolean {
        if (key != null) visited.add(key)
        if (axis == null && maxOf(abs(dx), abs(dy)) >= 0.5f) {
            axis = if (abs(dx) > abs(dy)) FlickDirection.RIGHT else FlickDirection.UP
        }
        val cross = if (axis == FlickDirection.RIGHT) abs(dy) else abs(dx)
        return visited.size >= 3 && (cross >= 0.75f || elapsed >= 220L)
    }
}

internal class DeleteGesture {
    private var count: Int? = null
    private var repeating = false
    fun hold(): Boolean {
        repeating = count == null
        return repeating
    }
    fun drag(n: Int): Boolean {
        if (repeating || n == (count ?: 0)) return false
        count = n
        return true
    }
    fun tap() = !repeating && count == null
}

internal data class CursorMove(val delta: Int, val vertical: Boolean = false)

internal class CursorGesture(private val direction: Int, private val width: Int, private val step: Float) {
    private var repeated = false
    private var canRepeat = true
    private var anchor: Float? = null
    val isRepeating: Boolean get() = repeated

    fun hold(): Boolean {
        if (!canRepeat) return false
        repeated = true
        return true
    }

    fun update(next: FlickDirection, dx: Float, released: Boolean): CursorMove? {
        if (next != FlickDirection.CENTER) canRepeat = false
        if (repeated) return null
        if (anchor == null && width > 0 && step > 0f && next.x != 0 && abs(dx) >= width) {
            anchor = next.x * (width - step)
        }
        anchor?.let {
            val delta = ((dx - it) / step).toInt()
            if (delta == 0) return null
            anchor = it + delta * step
            return CursorMove(delta)
        }
        if (!released) return null
        return when {
            next.y != 0 -> CursorMove(next.y, true)
            next.x != 0 -> CursorMove(next.x)
            else -> CursorMove(direction)
        }
    }
}
