package com.keyvoice.ime.ime.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Height
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.keyvoice.ime.data.KeyboardLayoutMode

@Composable
internal fun QuickLayoutMenuPopover(
    currentLayout: KeyboardLayoutMode,
    onSelectLayout: (KeyboardLayoutMode) -> Unit,
    onStartHeightAdjust: () -> Unit,
    onSwitchToNextIme: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = KeyVoiceColors
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = modifier
            .width(172.dp)
            .shadow(10.dp, shape, clip = false)
            .clip(shape)
            .background(colors.popupSurface)
            .border(1.dp, colors.popupBorder, shape)
            .padding(5.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        listOf(
            Triple(KeyboardLayoutMode.FLICK_12KEY, "かな", "12キー"),
            Triple(KeyboardLayoutMode.QWERTY_JP, "ローマ字", "日本語 QWERTY"),
            Triple(KeyboardLayoutMode.QWERTY_EN, "ABC", "英語 QWERTY"),
            Triple(KeyboardLayoutMode.NUMPAD, "123", "テンキー"),
        ).forEach { (layout, title, sub) ->
            val active = currentLayout == layout
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (active) colors.primaryContainer else Color.Transparent)
                    .clickable { onSelectLayout(layout) }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    color = if (active) colors.primaryAccent else colors.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                )
                Text(
                    text = sub,
                    color = colors.textSecondary,
                    fontSize = 10.sp,
                )
            }
        }
        HorizontalDivider(color = colors.divider, modifier = Modifier.padding(vertical = 2.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onStartHeightAdjust)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.Height,
                contentDescription = "高さ調整",
                tint = colors.primaryAccent,
                modifier = Modifier.size(15.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text("高さを調整", color = colors.primaryAccent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onSwitchToNextIme)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.Language,
                contentDescription = "IME切替",
                tint = colors.textSecondary,
                modifier = Modifier.size(15.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text("他のキーボード", color = colors.textSecondary, fontSize = 12.sp)
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onOpenSettings)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.Settings,
                contentDescription = "設定",
                tint = colors.textSecondary,
                modifier = Modifier.size(15.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text("設定", color = colors.textSecondary, fontSize = 12.sp)
        }
    }
}
@Composable
internal fun ImeHeightAdjustStrip(
    currentPercent: Int,
    onDragDeltaPercent: (Float) -> Unit,
    onDragFinished: () -> Unit,
    onResetStandard: () -> Unit,
    onDone: () -> Unit,
) {
    val colors = KeyVoiceColors
    val density = LocalDensity.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
            .background(colors.primaryContainer)
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragEnd = { onDragFinished() },
                    onDragCancel = { onDragFinished() },
                    onVerticalDrag = { change, dragAmountPx ->
                        change.consume()
                        val dragDp = with(density) { dragAmountPx.toDp().value }
                        onDragDeltaPercent((-dragDp / 295.2f) * 100f)
                    },
                )
            }
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .width(26.dp)
                .height(4.dp)
                .clip(CircleShape)
                .background(colors.primaryAccent.copy(alpha = 0.7f)),
        )
        Text(
            text = "↕ 高さ $currentPercent%",
            color = colors.primaryAccent,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(7.dp))
                .background(colors.popupSurface)
                .clickable(onClick = onResetStandard)
                .padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
            Text(
                text = "標準",
                color = colors.textSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(7.dp))
                .background(colors.primaryAccent)
                .clickable(onClick = onDone)
                .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Text(
                text = "完了",
                color = colors.onPrimaryAccent,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}
