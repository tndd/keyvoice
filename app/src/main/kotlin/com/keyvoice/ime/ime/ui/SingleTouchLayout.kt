package com.keyvoice.ime.ime.ui

import android.content.Context
import android.view.MotionEvent
import android.widget.FrameLayout

/**
 * 中の画面に指を1本ずつ伝える。次の指が触れたら、前の指はその位置で離したことにする。
 *
 * 速く打つと、前の指が離れる前に次のキーを押す。離した順に文字を入れると順番が入れ替わるため、
 * 次のキーを押した時点で前のキーを、その時の向きで確定させる。
 */
internal class SingleTouchLayout(context: Context) : FrameLayout(context) {
    private var active = NONE
    private var downTime = 0L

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
        val single = MotionEvent.obtain(
            downTime, event.eventTime, action, 1, arrayOf(properties), arrayOf(coords), event.metaState,
            event.buttonState, event.xPrecision, event.yPrecision, event.deviceId, event.edgeFlags, event.source, event.flags,
        )
        single.offsetLocation(x - coords.x, y - coords.y)
        return try {
            super.dispatchTouchEvent(single)
        } finally {
            single.recycle()
        }
    }

    private companion object {
        const val NONE = -1
    }
}
