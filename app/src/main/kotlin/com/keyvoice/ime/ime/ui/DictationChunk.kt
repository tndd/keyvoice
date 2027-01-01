package com.keyvoice.ime.ime.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.keyvoice.ime.ime.DictationChunk
import com.keyvoice.ime.ui.KeyVoiceIcons

/** 直前に音声入力した区切りと「変換」を出すバー。音声入力の開始・終了は隠さない。 */
@Composable
internal fun DictationChunkStrip(
    chunk: DictationChunk,
    dictating: Boolean,
    onConvert: () -> Unit,
    onToggleDictation: () -> Unit,
    onVoicePanel: () -> Unit,
    onUndo: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = KeyVoiceColors
    Row(Modifier.fillMaxWidth().height(42.dp).background(colors.surfaceBar), verticalAlignment = Alignment.CenterVertically) {
        ToolbarAction(Icons.Rounded.Close, "音声の区切りを閉じる", onClick = onDismiss)
        // 長い区切りは、直したいことの多い末尾を見せる。
        val shown = if (chunk.text.length > 14) "…" + chunk.text.takeLast(13) else chunk.text
        Text(shown, Modifier.weight(1f).clickable(onClick = onConvert), color = colors.textPrimary,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Box(Modifier.padding(horizontal = 6.dp).clip(RoundedCornerShape(14.dp)).background(colors.primaryContainer)
            .clickable(onClick = onConvert).padding(horizontal = 16.dp, vertical = 7.dp)) {
            Text("変換", color = colors.primaryAccent, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
        ToolbarAction(Icons.AutoMirrored.Rounded.Undo, "元に戻す", onClick = onUndo)
        ToolbarAction(KeyVoiceIcons.VoiceWave, if (dictating) "音声入力を終了" else "音声入力",
            highlighted = dictating, onLongClick = onVoicePanel, onClick = onToggleDictation)
    }
}

@Composable
internal fun DictationVariantsPanel(
    chunk: DictationChunk,
    onChoose: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = KeyVoiceColors
    val variants = chunk.variants
    Column(modifier.background(colors.background).pointerInput(Unit) { detectTapGestures {} }.padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(when {
                variants == null -> "変換候補を作成中…"
                variants.isEmpty() -> "別の候補はありません"
                else -> "タップで差し替え（確率の高い順）"
            }, Modifier.weight(1f), color = colors.textSecondary, fontSize = 12.sp)
            ToolbarAction(Icons.Rounded.Close, "変換候補を閉じる", onClick = onClose)
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // 差し替えた後は、スクロールしなくても原文へ戻せるよう先頭に置く。
            if (chunk.raw != chunk.text) item { OriginalRow(chunk, onChoose) }
            items(variants.orEmpty()) { value ->
                VariantRow(markDifferences(value, listOf(chunk.raw)), value == chunk.text) { onChoose(value) }
            }
            if (chunk.raw == chunk.text) item { OriginalRow(chunk, onChoose) }
        }
    }
}

@Composable
private fun OriginalRow(chunk: DictationChunk, onChoose: (String) -> Unit) =
    VariantRow(AnnotatedString("原文　${chunk.raw}"), chunk.raw == chunk.text) { onChoose(chunk.raw) }

/** いま入力欄にある文には枠を付け、どれを選んでいるか分かるようにする。 */
@Composable
private fun VariantRow(text: AnnotatedString, current: Boolean, onClick: () -> Unit) {
    val colors = KeyVoiceColors
    val shape = RoundedCornerShape(14.dp)
    Text(text, Modifier.fillMaxWidth().clip(shape).background(colors.aiContainer)
        .border(1.5.dp, if (current) colors.primaryAccent else Color.Transparent, shape)
        .semantics { selected = current }.clickable(onClick = onClick).padding(12.dp),
        color = colors.textPrimary, fontSize = 16.sp)
}
