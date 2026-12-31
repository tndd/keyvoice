package com.keyvoice.ime.ime.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.keyvoice.ime.ime.ImeUiState

@Composable
internal fun ToolbarAction(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean = true,
    active: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = KeyVoiceColors
    Box(
        Modifier.size(48.dp, 42.dp).clip(RoundedCornerShape(16.dp))
            .clickable(enabled = enabled, role = androidx.compose.ui.semantics.Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, label, Modifier.size(22.dp),
            tint = if (enabled) colors.textPrimary else colors.hintText.copy(alpha = 0.55f))
        if (active) {
            Box(Modifier.align(Alignment.TopEnd).padding(top = 7.dp, end = 8.dp)
                .size(6.dp).background(colors.primaryAccent, RoundedCornerShape(50)))
        }
    }
}

@Composable
internal fun IdleTopStrip(
    state: ImeUiState, clips: List<String>, clearClips: () -> Unit, pruneClips: () -> Unit,
    paste: (String) -> Unit, undo: () -> Unit, redo: () -> Unit, settings: () -> Unit,
) {
    val colors = KeyVoiceColors
    var open by remember(state.isPasswordField, state.clipHistoryEnabled) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().height(42.dp).background(colors.surfaceBar),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly) {
        if (state.isPasswordField) Text("パスワード入力", color = colors.hintText)
        else {
            if (state.clipHistoryEnabled) {
                Box {
                    ToolbarAction(Icons.Rounded.ContentPaste, "クリップボード履歴、${clips.size}件",
                        active = clips.isNotEmpty()) {
                        pruneClips()
                        open = true
                    }
                    androidx.compose.material3.DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                        if (clips.isEmpty()) Text("表示中にコピーしたテキストがここに入ります", Modifier.padding(12.dp))
                        for (clip in clips) androidx.compose.material3.DropdownMenuItem(
                            text = { Text(clip.take(60), maxLines = 2) }, onClick = { open = false; paste(clip) })
                        if (clips.isNotEmpty()) {
                            androidx.compose.material3.DropdownMenuItem(text = { Text("すべて消去") },
                                onClick = { open = false; clearClips() })
                        }
                    }
                }
            } else {
                ToolbarAction(Icons.Rounded.ContentPaste, "クリップボード履歴オフ", enabled = false) {}
            }
            ToolbarAction(Icons.AutoMirrored.Rounded.Undo, "元に戻す", onClick = undo)
            ToolbarAction(Icons.AutoMirrored.Rounded.Redo, "やり直す", onClick = redo)
        }
        ToolbarAction(Icons.Rounded.Settings, "設定", onClick = settings)
    }
}
