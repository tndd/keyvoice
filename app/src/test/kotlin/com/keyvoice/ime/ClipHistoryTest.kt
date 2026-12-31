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

    @Test fun quickPasteLastsThirtySecondsFromCopy() {
        var time = 100_000L
        val history = ClipHistory { time }
        history.configure(60)
        history.add("閉じている間のコピー", age = 20_000)
        assertEquals("閉じている間のコピー", history.quick)
        assertEquals(10_000L, history.nextChange())
        time += 10_000
        history.prune()
        assertNull(history.quick)
        assertEquals(1, history.items.size)
        history.add("古いコピー", age = 40_000)
        assertNull(history.quick)
        history.add("期限切れ", age = 60 * 60_000L)
        assertFalse(history.contains("期限切れ"))
        history.add("新しい")
        history.dismissQuick()
        assertNull(history.quick)
        history.add("消す")
        history.remove("消す")
        assertNull(history.quick)
        assertFalse(history.contains("消す"))
    }
}
