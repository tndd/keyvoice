package com.keyvoice.ime.ui

import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.keyvoice.ime.data.ToolbarItem
import com.keyvoice.ime.ime.ui.KeyVoiceColors
import com.keyvoice.ime.ime.ui.KeyVoiceImeTheme
import com.keyvoice.ime.ime.ui.icon
import kotlin.math.roundToInt

private const val TRAY_COLUMNS = 4
private val BAR_HEIGHT = 42.dp
private val TRAY_TOP = BAR_HEIGHT + 36.dp
private val TRAY_ROW = 60.dp

/**
 * [x] は幅に対する割合（0〜1）。[item] をツールバーのその位置へ入れた並びを返す。
 * [inBar] が false なら外す。
 */
internal fun moveToolbarItem(shown: List<ToolbarItem>, item: ToolbarItem, inBar: Boolean, x: Float): List<ToolbarItem> {
    val rest = shown - item
    if (!inBar) return rest
    val index = (x * (rest.size + 1)).toInt().coerceIn(0, rest.size)
    return rest.toMutableList().apply { add(index, item) }
}

/** キーボードと同じ見た目のツールバーで、ドラッグして並べ替える。下の欄へ移すと外れる。 */
@Composable
internal fun ToolbarEditor(shown: List<ToolbarItem>, save: (List<ToolbarItem>) -> Unit) = KeyVoiceImeTheme {
    val colors = KeyVoiceColors
    val density = LocalDensity.current
    // 指を離すまでは保存せず、画面だけを並べ替える。
    var draft by remember { mutableStateOf(shown) }
    var dragged by remember { mutableStateOf<ToolbarItem?>(null) }
    var finger by remember { mutableStateOf(Offset.Zero) }
    val saved by rememberUpdatedState(shown)
    val commit by rememberUpdatedState(save)
    LaunchedEffect(shown) { if (dragged == null) draft = shown }
    fun update(items: List<ToolbarItem>) {
        draft = items
        commit(items)
    }

    val trayRows = ((ToolbarItem.entries.size - draft.size + TRAY_COLUMNS - 1) / TRAY_COLUMNS).coerceAtLeast(1)
    Column {
        Text(
            dragged?.let { "「${it.label}」を移動中" } ?: "ドラッグで並べ替え、下に移すと外れます",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 8.dp),
        )
        BoxWithConstraints(Modifier.fillMaxWidth().height(TRAY_TOP + TRAY_ROW * trayRows)) {
            val width = with(density) { maxWidth.toPx() }
            val barHeight = with(density) { BAR_HEIGHT.toPx() }
            val trayTop = with(density) { TRAY_TOP.toPx() }
            val trayRow = with(density) { TRAY_ROW.toPx() }

            fun center(item: ToolbarItem): Offset {
                val index = draft.indexOf(item)
                if (index >= 0) return Offset(width * (index + 0.5f) / draft.size, barHeight / 2)
                val slot = ToolbarItem.entries.filter { it !in draft }.indexOf(item)
                return Offset(width * (slot % TRAY_COLUMNS + 0.5f) / TRAY_COLUMNS, trayTop + trayRow * (slot / TRAY_COLUMNS + 0.5f))
            }

            Box(Modifier.fillMaxWidth().height(BAR_HEIGHT).background(colors.surfaceBar, RoundedCornerShape(10.dp))
                .border(1.dp, if (dragged != null) colors.primaryAccent else colors.divider, RoundedCornerShape(10.dp)))
            Row(Modifier.offset(y = BAR_HEIGHT + 12.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("外した項目", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (draft.size == ToolbarItem.entries.size) {
                    Text("なし", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            for (item in ToolbarItem.entries) key(item) {
                val isDragged = dragged == item
                val inBar = item in draft
                val target = if (isDragged) finger else center(item)
                val position by animateOffsetAsState(target, if (isDragged) snap() else spring(stiffness = 700f), label = item.name)
                val cellWidth = 64.dp
                val cellHeight = if (inBar) BAR_HEIGHT else TRAY_ROW
                Column(
                    Modifier
                        .offset {
                            IntOffset((position.x - cellWidth.toPx() / 2).roundToInt(), (position.y - cellHeight.toPx() / 2).roundToInt())
                        }
                        .zIndex(if (isDragged) 1f else 0f)
                        // 隣のボタンに触れないよう、つかめる幅は並んでいる間隔までにする。
                        .size(cellWidth, cellHeight)
                        .padding(horizontal = if (inBar && !isDragged) ((cellWidth - maxWidth / draft.size) / 2).coerceAtLeast(0.dp) else 0.dp)
                        .semantics {
                            contentDescription = item.label
                            stateDescription = if (inBar) "ツールバーの${draft.indexOf(item) + 1}番目" else "外した項目"
                            val index = draft.indexOf(item)
                            customActions = buildList {
                                fun move(label: String, to: Int) = add(CustomAccessibilityAction(label) {
                                    update(draft.toMutableList().apply { add(to, removeAt(index)) }); true
                                })
                                if (index > 0) move("左へ移動", index - 1)
                                if (index in 0 until draft.lastIndex) move("右へ移動", index + 1)
                                add(CustomAccessibilityAction(if (inBar) "ツールバーから外す" else "ツールバーに入れる") {
                                    update(if (item in draft) draft - item else draft + item); true
                                })
                            }
                        }
                        .pointerInput(item) { detectTapGestures { if (item !in draft) update(draft + item) } }
                        .pointerInput(item, width) {
                            detectDragGestures(
                                onDragStart = { finger = center(item); dragged = item },
                                onDragEnd = { dragged = null; commit(draft) },
                                onDragCancel = { dragged = null; draft = saved },
                            ) { change, amount ->
                                change.consume()
                                finger = Offset((finger.x + amount.x).coerceIn(0f, width), finger.y + amount.y)
                                draft = moveToolbarItem(draft, item, finger.y < (barHeight + trayTop) / 2, finger.x / width)
                            }
                        },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                ) {
                    Box(
                        if (isDragged) Modifier.shadow(6.dp, RoundedCornerShape(14.dp)).background(colors.primaryContainer, RoundedCornerShape(14.dp)).padding(9.dp)
                        else Modifier,
                    ) {
                        Icon(item.icon, null, Modifier.size(22.dp), tint = if (isDragged) colors.primaryAccent else colors.textPrimary)
                    }
                    if (!inBar && !isDragged) {
                        Text(item.label, fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
        TextButton(enabled = shown != ToolbarItem.entries.toList(), onClick = { update(ToolbarItem.entries) }) { Text("標準に戻す") }
    }
}
