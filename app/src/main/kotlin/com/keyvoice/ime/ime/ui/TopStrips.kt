package com.keyvoice.ime.ime.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Height
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.sp
import com.keyvoice.ime.data.ToolbarItem
import com.keyvoice.ime.ui.KeyVoiceIcons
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
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.SentimentSatisfied
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.keyvoice.ime.ime.ImeUiState
import com.keyvoice.ime.ime.VoiceAction
import com.keyvoice.ai.asr.VoiceSessionState

internal val ToolbarItem.icon: ImageVector
    get() = when (this) {
        ToolbarItem.MENU -> Icons.Rounded.GridView
        ToolbarItem.REDO -> KeyVoiceIcons.Redo
        ToolbarItem.CLIPBOARD -> Icons.Rounded.ContentPaste
        ToolbarItem.EMOJI -> Icons.Rounded.SentimentSatisfied
        ToolbarItem.SETTINGS -> Icons.Rounded.Settings
        ToolbarItem.VOICE -> KeyVoiceIcons.VoiceWave
    }

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ToolbarAction(
    icon: ImageVector,
    label: String,
    enabled: Boolean = true,
    active: Boolean = false,
    modifier: Modifier = Modifier,
    highlighted: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val colors = KeyVoiceColors
    Box(
        modifier.size(48.dp, 42.dp).clip(RoundedCornerShape(16.dp))
            .background(if (highlighted) colors.primaryAccent else Color.Transparent)
            .combinedClickable(enabled = enabled, role = Role.Button, onClick = onClick, onLongClick = onLongClick),
        contentAlignment = Alignment.Center,
    ) {
        // 強調するのは連続音声入力中だけ。アイコンの代わりに声の波を出す。
        if (highlighted) {
            DictationWave(label, colors.background)
        } else {
            Icon(icon, label, Modifier.size(22.dp),
                tint = if (enabled) colors.textPrimary else colors.hintText.copy(alpha = 0.55f))
        }
        if (active) {
            Box(Modifier.align(Alignment.TopEnd).padding(top = 7.dp, end = 8.dp)
                .size(6.dp).background(colors.primaryAccent, RoundedCornerShape(50)))
        }
    }
}

/** ツールバーとメニューで共通の操作。 */
internal class ToolbarActions(
    val menu: () -> Unit,
    val redo: () -> Unit,
    val clipboard: () -> Unit,
    val emoji: () -> Unit,
    val settings: () -> Unit,
    val dictation: () -> Unit,
    val voiceCommand: () -> Unit,
) {
    fun run(item: ToolbarItem) = when (item) {
        ToolbarItem.MENU -> menu()
        ToolbarItem.REDO -> redo()
        ToolbarItem.CLIPBOARD -> clipboard()
        ToolbarItem.EMOJI -> emoji()
        ToolbarItem.SETTINGS -> settings()
        ToolbarItem.VOICE -> dictation()
    }
}

@Composable
internal fun IdleTopStrip(
    state: ImeUiState, clips: List<String>,
    quickClip: String?, paste: (String) -> Unit, dismissQuick: () -> Unit,
    actions: ToolbarActions,
) {
    val colors = KeyVoiceColors
    Row(Modifier.fillMaxWidth().height(42.dp).background(colors.surfaceBar),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly) {
        // 音声入力中は終了ボタンが隠れないよう、貼り付け候補を出さない。
        if (!state.isPasswordField && !state.isDictating && state.clipHistoryEnabled && quickClip != null) {
            // コピー直後は貼り付けを優先し、×で通常のボタンに戻す。
            ToolbarAction(Icons.Rounded.Close, "貼り付け候補を閉じる", onClick = dismissQuick)
            Row(
                Modifier.weight(1f).padding(end = 8.dp).clip(RoundedCornerShape(16.dp)).background(colors.actionKey)
                    .clickable { paste(quickClip) }.padding(horizontal = 12.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Rounded.ContentPaste, "貼り付け", Modifier.size(18.dp), tint = colors.textPrimary)
                Text(quickClip.take(80).replace('\n', ' '), color = colors.textPrimary, maxLines = 1,
                    overflow = TextOverflow.Ellipsis)
            }
            MicButton(state.isDictating, actions.dictation, actions.voiceCommand)
            return@Row
        }
        if (state.isPasswordField) {
            Text("パスワード入力", color = colors.hintText)
            ToolbarAction(Icons.Rounded.Settings, "設定", onClick = actions.settings)
            return@Row
        }
        state.toolbar.forEach { item ->
            val dictating = item == ToolbarItem.VOICE && state.isDictating
            ToolbarAction(
                item.icon,
                when {
                    item == ToolbarItem.CLIPBOARD -> "クリップボード履歴、${clips.size}件"
                    dictating -> "音声入力を終了"
                    else -> item.label
                },
                active = item == ToolbarItem.CLIPBOARD && clips.isNotEmpty(),
                highlighted = dictating,
                modifier = Modifier.weight(1f),
                onLongClick = actions.voiceCommand.takeIf { item == ToolbarItem.VOICE },
            ) { actions.run(item) }
        }
    }
}

/** 非表示にした機能も含めて、キーの位置にすべて並べる。 */
@Composable
internal fun ToolbarMenuPanel(
    onPick: (ToolbarItem) -> Unit,
    onHeightAdjust: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = KeyVoiceColors
    val entries: List<Triple<ImageVector, String, () -> Unit>> =
        (ToolbarItem.entries - ToolbarItem.MENU).map { item -> Triple(item.icon, item.label) { onPick(item) } } + listOf(
            Triple(Icons.Rounded.Height, "高さ調整", onHeightAdjust),
        )
    Column(modifier.background(colors.surfaceBar)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(ToolbarItem.MENU.label, Modifier.weight(1f).padding(start = 12.dp), color = colors.textPrimary)
            ToolbarAction(Icons.Rounded.Close, "メニューを閉じる", onClick = onClose)
        }
        LazyVerticalGrid(GridCells.Adaptive(88.dp), Modifier.fillMaxWidth().weight(1f)) {
            items(entries.size) { index ->
                val (icon, label, action) = entries[index]
                Column(
                    Modifier.clip(RoundedCornerShape(16.dp)).clickable { onClose(); action() }.padding(vertical = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(icon, null, Modifier.size(24.dp), tint = colors.textPrimary)
                    Text(label, color = colors.textPrimary, fontSize = 12.sp, maxLines = 1)
                }
            }
        }
    }
}

/** どの帯でも右端に置くマイク。長押しは、直前の文への音声での編集指示。 */
@Composable
internal fun MicButton(dictating: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) =
    ToolbarAction(KeyVoiceIcons.VoiceWave, if (dictating) "音声入力を終了" else "音声入力",
        highlighted = dictating, onLongClick = onLongClick, onClick = onClick)

/** 話し直しや編集指示の録音中に出す帯。 */
@Composable
internal fun VoiceEditStrip(action: VoiceAction, voice: VoiceSessionState, onDone: () -> Unit, onCancel: () -> Unit) {
    val colors = KeyVoiceColors
    Row(Modifier.fillMaxWidth().height(42.dp).background(colors.surfaceBar), verticalAlignment = Alignment.CenterVertically) {
        ToolbarAction(Icons.Rounded.Close, "録音をやめる", onClick = onCancel)
        Text(
            when {
                voice is VoiceSessionState.Error -> voice.message
                voice is VoiceSessionState.Processing -> "認識中…"
                voice is VoiceSessionState.LoadingModel -> "モデルを起動中…"
                action == VoiceAction.COMMAND -> "編集指示を話してください"
                else -> "選んだ部分を話し直してください"
            },
            Modifier.weight(1f), color = if (voice is VoiceSessionState.Error) colors.errorText else colors.textPrimary,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        if (voice is VoiceSessionState.Listening) {
            Box(Modifier.padding(end = 8.dp).clip(RoundedCornerShape(14.dp)).background(colors.primaryContainer)
                .clickable(onClick = onDone).padding(horizontal = 14.dp, vertical = 7.dp)) {
                Text("決定", color = colors.primaryAccent, fontSize = 14.sp)
            }
        }
    }
}
