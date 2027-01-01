package com.keyvoice.ime.ime.ui

import com.keyvoice.ime.ui.KeyVoiceIcons
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.keyvoice.ime.ime.CorrectionSession
import com.keyvoice.ime.ime.VoiceAction

@Composable
internal fun CorrectionBar(edits: CorrectionSession, undo: () -> Unit = {}, redo: () -> Unit = {}) {
    val s = edits.state ?: return
    val parts = rememberLazyListState()
    val options = rememberLazyListState()
    LaunchedEffect(s.index, s.text) { if (s.index >= 0) parts.scrollToItem((s.index - 1).coerceAtLeast(0)) }
    LaunchedEffect(s.choice, s.options) { if (s.options.isNotEmpty()) options.scrollToItem(s.choice) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 5.dp, vertical = 3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            LazyRow(Modifier.weight(1f), state = parts) {
                itemsIndexed(s.parts) { idx, token ->
                    EditItem(token, idx == s.index) { edits.focus(idx) }
                }
            }
            if (s.undo != null) EditItem("戻す") { edits.apply(s.undo, undo = true) }
            ToolbarAction(Icons.AutoMirrored.Rounded.Undo, "元に戻す") { edits.clear(); undo() }
            ToolbarAction(Icons.AutoMirrored.Rounded.Redo, "やり直す") { edits.clear(); redo() }
            EditItem("閉じる") { edits.clear() }
        }
        LazyRow(verticalAlignment = Alignment.CenterVertically) {
            if (s.busy) item { Text("候補を生成中…", color = KeyVoiceColors.textPrimary) }
            if (s.message.isNotEmpty()) item { Text(s.message, color = KeyVoiceColors.textPrimary, fontSize = 12.sp) }
            if (s.index >= 0) {
                item { EditItem(s.filter?.let { "読み「$it」" } ?: "読み入力", s.filter != null) {
                    edits.focus(s.index, if (s.filter == null) "" else null)
                } }
                item { EditItem("話し直す") { edits.start(VoiceAction.REPLACE) } }
            } else if (s.message.isEmpty() && !s.busy) item { Text("語をタップして修正", color = KeyVoiceColors.textPrimary, fontSize = 12.sp) }
            item { EditItem("AI候補") { edits.propose() } }
            item { EditItem("音声指示") { edits.start(VoiceAction.COMMAND) } }
        }
        if (s.options.isNotEmpty()) LazyRow(state = options) {
            itemsIndexed(s.options) { idx, value ->
                EditItem(value, idx == s.choice) { edits.apply(value) }
            }
        }
    }
}

@Composable
private fun EditItem(label: String, active: Boolean = false, click: () -> Unit) {
    val colors = KeyVoiceColors
    Box(
        Modifier.padding(1.dp).clip(RoundedCornerShape(8.dp))
            .background(if (active) colors.primaryContainer else colors.actionKey)
            .clickable(onClick = click).heightIn(min = 36.dp).padding(horizontal = 10.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (active) colors.primaryAccent else colors.textPrimary,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium, fontSize = 14.sp)
    }
}
