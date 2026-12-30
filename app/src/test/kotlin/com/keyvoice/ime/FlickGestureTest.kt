package com.keyvoice.ime

import com.keyvoice.ime.ime.ui.DirectionFeedback
import com.keyvoice.ime.ime.ui.FlickDirection.*
import com.keyvoice.ime.ime.ui.isUpFlick
import com.keyvoice.ime.ime.ui.qwertyHints
import org.junit.Assert.*
import org.junit.Test

class FlickGestureTest {
    @Test fun directionChangesSkipCenterAndJitter() {
        val signal = DirectionFeedback()
        assertTrue(signal.transition(CENTER, RIGHT, 0))
        assertFalse(signal.transition(RIGHT, RIGHT, 60))
        assertTrue(signal.transition(RIGHT, UP, 100))
        assertFalse(signal.transition(UP, RIGHT, 115))
        assertFalse(signal.transition(RIGHT, CENTER, 200))
        assertTrue(signal.transition(CENTER, LEFT, 205))
    }

    @Test fun allLettersHaveDistinctHints() {
        assertEquals(('a'..'z').toSet(), qwertyHints.keys)
        assertEquals(26, qwertyHints.values.toSet().size)
        assertEquals("1234567890", "qwertyuiop".map { qwertyHints.getValue(it) }.joinToString(""))
    }

    @Test fun upFlickRespectsDistanceAndDirection() {
        assertTrue(isUpFlick(3f, -26f, 26f))
        assertFalse(isUpFlick(3f, -26f, 28f))
        assertFalse(isUpFlick(26f, -26f, 26f))
        assertFalse(isUpFlick(0f, 30f, 26f))
    }
}
