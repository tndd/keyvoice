package com.keyvoice.ime.data

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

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

// 既定ディスプレイだけを監視する。不要時は close() で解除できる。
internal class PanelMonitor(context: Context) : AutoCloseable {
    private val manager: DisplayManager? = context.getSystemService(DisplayManager::class.java)
    private val detectedPanel = MutableStateFlow("")
    val currentPanel: StateFlow<String> = detectedPanel
    private val listener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) { if (id == Display.DEFAULT_DISPLAY) refresh() }
        override fun onDisplayRemoved(id: Int) { if (id == Display.DEFAULT_DISPLAY) refresh() }
        override fun onDisplayChanged(id: Int) { if (id == Display.DEFAULT_DISPLAY) refresh() }
    }

    init {
        refresh()
        manager?.registerDisplayListener(listener, Handler(Looper.getMainLooper()))
    }

    private fun refresh() {
        val mode = manager?.getDisplay(Display.DEFAULT_DISPLAY)?.mode
        detectedPanel.value = if (mode == null) "" else panel(Build.MODEL, mode.physicalWidth, mode.physicalHeight)
    }

    override fun close() {
        manager?.unregisterDisplayListener(listener)
    }
}
