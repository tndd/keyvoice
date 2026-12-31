package com.keyvoice.ime

import com.keyvoice.ime.ime.ui.*
import com.keyvoice.ime.ime.ui.FlickDirection.*
import org.junit.Assert.*
import org.junit.Test

class KeyGesturesTest {
    @Test fun tapHoldFlickReverseAndCancel() {
        fun press() = CursorGesture(-1, 100, 10f)
        assertEquals(CursorMove(-1), press().update(CENTER, 0f, true))
        val hold = press()
        assertFalse(hold.isRepeating)
        assertTrue(hold.hold())
        assertTrue(hold.isRepeating)
        assertNull(hold.update(RIGHT, 42f, false))
        assertFalse(hold.hold())
        assertNull(hold.update(RIGHT, 42f, true))
        val flick = press()
        assertNull(flick.update(UP, 0f, false))
        assertFalse(flick.hold())
        assertEquals(CursorMove(1, true), flick.update(DOWN, 0f, true))
        val drag = press()
        assertEquals(CursorMove(2), drag.update(RIGHT, 110f, false))
        assertEquals(CursorMove(-3), drag.update(RIGHT, 80f, false))
        assertNull(drag.update(RIGHT, 80f, true))
        assertNull(press().update(LEFT, -30f, false))
        // 幅・ステップ0でも例外や誤ドラッグを起こさない。
        assertEquals(CursorMove(1), CursorGesture(-1, 0, 0f).update(RIGHT, 50f, true))
    }

    @Test fun directionResolveAndFeedbackDebounce() {
        val full = FlickKeySpec('あ', 'い', 'う', 'え', 'お')
        assertEquals(CENTER, resolveFlickDirection(full, 19f, -19f, 20f))
        assertEquals(LEFT, resolveFlickDirection(full, -20f, 10f, 20f))
        assertEquals(RIGHT, resolveFlickDirection(full, 25f, -10f, 20f))
        assertEquals(UP, resolveFlickDirection(full, 10f, -25f, 20f))
        assertEquals(DOWN, resolveFlickDirection(full, -10f, 25f, 20f))
        val partial = FlickKeySpec('わ', 'を', null, 'ん', null)
        assertEquals(CENTER, resolveFlickDirection(partial, 0f, -30f, 20f))
        assertEquals(RIGHT, resolveFlickDirection(partial, 30f, 0f, 20f))

        val feedback = DirectionFeedback()
        assertFalse(feedback.notified)
        assertFalse(feedback.transition(CENTER, CENTER, 100L))
        assertTrue(feedback.transition(CENTER, LEFT, 100L))
        assertTrue(feedback.notified)
        assertFalse(feedback.transition(LEFT, UP, 140L))
        assertFalse(feedback.transition(UP, CENTER, 200L))
        assertTrue(feedback.transition(LEFT, RIGHT, 155L))
    }

    @Test fun deleteAndGlide() {
        val delete = DeleteGesture()
        assertTrue(delete.tap())
        assertTrue(delete.drag(3))
        assertTrue(delete.drag(0))
        assertFalse(delete.tap())
        assertFalse(delete.hold())
        val hold = DeleteGesture()
        assertTrue(hold.hold())
        assertFalse(hold.drag(5))
        assertFalse(hold.tap())
        val kana = KanaGesture(0)
        assertFalse(kana.visit(1, 0f, -1f, 40))
        assertFalse(kana.visit(2, 0.2f, -2f, 90))
        assertFalse(kana.visit(3, 0.3f, -3f, 150))
        assertTrue(kana.visit(4, 1f, -3f, 180))
        val slow = KanaGesture(0)
        assertFalse(slow.visit(1, 1f, 0f, 120))
        assertTrue(slow.visit(2, 2f, 0f, 260))
    }
}
