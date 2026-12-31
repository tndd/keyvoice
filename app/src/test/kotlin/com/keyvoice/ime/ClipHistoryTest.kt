package com.keyvoice.ime

import com.keyvoice.ime.ime.ClipHistory
import org.junit.Assert.*
import org.junit.Test

class ClipHistoryTest {
    @Test fun expirationAndDisable() {
        var time = 0L
        val history = ClipHistory { time }
        history.configure(1)
        history.add("a")
        time = 10_000
        history.add("b")
        assertEquals(50_000L, history.prune())
        time = 60_000
        assertFalse(history.contains("a"))
        assertEquals(listOf("b"), history.items)
        history.configure(-1)
        history.add("c")
        assertTrue(history.items.isEmpty())
        history.configure(0)
        repeat(12) { history.add(it.toString()) }
        time += 9999999
        assertTrue(history.contains("2"))
        assertEquals(10, history.items.size)
    }
}
