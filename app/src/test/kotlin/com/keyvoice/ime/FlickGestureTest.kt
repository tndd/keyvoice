package com.keyvoice.ime

import com.keyvoice.ime.ime.ui.isUpFlick
import com.keyvoice.ime.ime.ui.qwertyHints
import org.junit.Assert.*
import org.junit.Test

class FlickGestureTest {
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
