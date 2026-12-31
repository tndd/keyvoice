package com.keyvoice.ime.ime

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** 端末には書き込まず、メモリ内だけに持つコピー履歴。 */
internal class ClipHistory(private val now: () -> Long) {
    private val times = mutableMapOf<String, Long>()
    private val entries = mutableStateListOf<String>()
    val items: List<String> get() = entries
    private var minutes = -1

    /** コピー直後に上部へ出す、ワンタップ貼り付けの対象。 */
    var quick: String? by mutableStateOf(null)
        private set
    private var quickUntil = 0L

    fun configure(value: Int) {
        prune()
        minutes = value
        if (value < 0) clear() else prune()
    }

    /** [age] はコピーされてからの経過時間。キーボードを閉じていた間のコピーにも使う。 */
    fun add(text: String, age: Long = 0) {
        if (minutes < 0 || minutes > 0 && age >= minutes * 60_000L) return
        prune()
        entries.remove(text)
        entries.add(0, text)
        times[text] = now() - age
        if (entries.size > MAX) times.remove(entries.removeAt(MAX))
        if (age < QUICK_MILLIS) {
            quick = text
            quickUntil = now() + QUICK_MILLIS - age
        }
    }

    fun dismissQuick() {
        quick = null
    }

    fun remove(text: String) {
        entries.remove(text)
        times.remove(text)
        if (quick == text) dismissQuick()
    }

    fun clear() {
        entries.clear()
        times.clear()
        dismissQuick()
    }

    fun contains(text: String): Boolean {
        prune()
        return text in times
    }

    /** 期限切れを消し、次に履歴が期限を迎えるまでの時間を返す。 */
    fun prune(): Long? {
        val time = now()
        if (quick != null && time >= quickUntil) dismissQuick()
        if (minutes <= 0) return null
        while (entries.isNotEmpty()) {
            val left = times.getValue(entries.last()) + minutes * 60_000L - time
            if (left > 0) return left
            remove(entries.last())
        }
        return null
    }

    /** 次に画面の内容が変わるまでの時間。 */
    fun nextChange(): Long? {
        val history = prune()
        val shortcut = if (quick != null) quickUntil - now() else null
        return listOfNotNull(history, shortcut).minOrNull()
    }

    private companion object {
        const val MAX = 10
        const val QUICK_MILLIS = 30_000L
    }
}
