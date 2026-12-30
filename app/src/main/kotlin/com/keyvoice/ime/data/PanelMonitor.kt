package com.keyvoice.ime.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow

// ウィンドウ幅は分割表示でも変化する。対応端末の物理パネルの縦横比のみ使用する。
internal fun panel(model: String, width: Int, height: Int): String {
    if (!model.startsWith("SM-F966") || minOf(width, height) <= 0) return ""
    val ratio = minOf(width, height).toFloat() / maxOf(width, height)
    return when {
        ratio < 0.56f -> "cover"
        ratio > 0.75f -> "inner"
        else -> ""
    }
}

// Application と同じ寿命で既定ディスプレイだけを監視する。
internal class PanelMonitor(context: Context) {
    private val detectedPanel = MutableStateFlow("")
    val currentPanel: kotlinx.coroutines.flow.StateFlow<String> = detectedPanel
    init {
        val manager = context.getSystemService(android.hardware.display.DisplayManager::class.java)
        fun refresh() {
            val mode = manager.getDisplay(android.view.Display.DEFAULT_DISPLAY)?.mode
            detectedPanel.value = if (mode == null) "" else panel(android.os.Build.MODEL, mode.physicalWidth, mode.physicalHeight)
        }
        refresh()
        manager.registerDisplayListener(object : android.hardware.display.DisplayManager.DisplayListener {
            override fun onDisplayAdded(id: Int) = refresh()
            override fun onDisplayRemoved(id: Int) = refresh()
            override fun onDisplayChanged(id: Int) = refresh()
        }, android.os.Handler(android.os.Looper.getMainLooper()))
    }
}
