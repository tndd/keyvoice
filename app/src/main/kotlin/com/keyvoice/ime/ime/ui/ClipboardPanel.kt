package com.keyvoice.ime.ime.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** キーの上に重ねて表示するコピー履歴。 */
@Composable
fun ClipboardPanel(
    clips: List<String>,
    enabled: Boolean,
    onToggle: () -> Unit,
    onPaste: (String) -> Unit,
    onRemove: (String) -> Unit,
    onClear: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = KeyVoiceColors
    var editing by remember { mutableStateOf(false) }
    Column(
        // すき間のタップが下のキーへ抜けないようにする。
        modifier.background(colors.background).pointerInput(Unit) { detectTapGestures {} },
    ) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PanelButton(Icons.AutoMirrored.Rounded.ArrowBack, "キーボードに戻る", onClose)
            Text("クリップボード", Modifier.weight(1f), color = colors.textPrimary, fontSize = 15.sp)
            Switch(enabled, onCheckedChange = { onToggle() },
                modifier = Modifier.semantics { contentDescription = "クリップボード履歴" })
            if (enabled && clips.isNotEmpty()) {
                PanelButton(if (editing) Icons.Rounded.Check else Icons.Rounded.Edit,
                    if (editing) "編集を終える" else "履歴を編集") { editing = !editing }
            }
        }
        if (!enabled || clips.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text(if (enabled) "コピーしたテキストがここに入ります" else "クリップボード履歴はオフです",
                    color = colors.hintText, fontSize = 13.sp)
            }
        } else {
            if (editing) {
                Text("すべて消去", Modifier.align(Alignment.End).clickable { editing = false; onClear() }
                    .padding(horizontal = 16.dp, vertical = 6.dp), color = colors.primaryAccent, fontSize = 13.sp)
            }
            LazyVerticalStaggeredGrid(
                columns = StaggeredGridCells.Fixed(2),
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalItemSpacing = 8.dp,
            ) {
                items(clips, key = { it }) { clip ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(colors.actionKey)
                            .clickable { if (editing) onRemove(clip) else onPaste(clip) }.padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(clip.take(200), Modifier.weight(1f), color = colors.textPrimary, fontSize = 14.sp,
                            maxLines = 4, overflow = TextOverflow.Ellipsis)
                        if (editing) Icon(Icons.Rounded.Close, "削除", Modifier.size(18.dp), tint = colors.textSecondary)
                    }
                }
            }
        }
    }
}

@Composable
private fun PanelButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Box(Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, label, Modifier.size(20.dp), tint = KeyVoiceColors.textPrimary)
    }
}
