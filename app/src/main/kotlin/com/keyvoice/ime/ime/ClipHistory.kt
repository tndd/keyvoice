package com.keyvoice.ime.ime

internal class ClipHistory(private val now: () -> Long) {
    private val times = mutableMapOf<String, Long>()
    private val entries = androidx.compose.runtime.mutableStateListOf<String>()
    val items: List<String> get() = entries
    private var minutes = -1

    fun configure(value: Int) {
        prune()
        minutes = value
        if (value < 0) clear() else prune()
    }

    fun add(text: String) {
        if (minutes < 0) return
        prune()
        entries.remove(text)
        entries.add(0, text)
        times[text] = now()
        if (entries.size > 10) times.remove(entries.removeAt(10))
    }

    fun clear() {
        entries.clear()
        times.clear()
    }

    fun contains(text: String): Boolean {
        prune()
        return text in times
    }

    fun prune(): Long? {
        if (minutes <= 0) return null
        val time = now()
        while (entries.isNotEmpty()) {
            val left = times.getValue(entries.last()) + minutes * 60_000L - time
            if (left > 0) return left
            times.remove(entries.removeAt(entries.lastIndex))
        }
        return null
    }
}
