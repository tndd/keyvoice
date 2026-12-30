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
        assertTrue(hold.hold())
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
        assertFalse(kana.visit(1))
        assertFalse(kana.visit(0))
        assertTrue(kana.visit(2))
    }
}
