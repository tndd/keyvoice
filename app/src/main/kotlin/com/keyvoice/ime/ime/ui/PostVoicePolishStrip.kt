package com.keyvoice.ime.ime.ui

import com.keyvoice.ime.ui.KeyVoiceIcons
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.keyvoice.ime.ime.LastVoiceInsert

@Composable
internal fun PostVoicePolishStrip(
    lastVoiceInsert: LastVoiceInsert,
    onTogglePolish: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = KeyVoiceColors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
            .background(colors.surfaceBar)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = when {
                lastVoiceInsert.isPolishing -> "音声を校正中…"
                lastVoiceInsert.statusMessage.isNotBlank() -> lastVoiceInsert.statusMessage
                lastVoiceInsert.isPolishedApplied -> "音声を校正しました"
                else -> "音声を入力しました"
            },
            color = colors.textSecondary,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (!lastVoiceInsert.isPolishing) {
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (lastVoiceInsert.isPolishedApplied) colors.actionKey else colors.aiContainer)
                    .clickable(onClick = onTogglePolish)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = if (lastVoiceInsert.isPolishedApplied) Icons.AutoMirrored.Rounded.Undo else Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = if (lastVoiceInsert.isPolishedApplied) colors.textPrimary else colors.secondaryAccent,
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text = if (lastVoiceInsert.isPolishedApplied) "戻す" else "AI校正",
                    color = if (lastVoiceInsert.isPolishedApplied) colors.textPrimary else colors.secondaryAccent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(CircleShape)
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "閉じる",
                tint = colors.textSecondary,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}
