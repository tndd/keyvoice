package com.keyvoice.ime.ime.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.KeyboardReturn
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import com.keyvoice.ime.ime.EnterKey

internal val LocalEnterKey = compositionLocalOf { EnterKey.NEWLINE }

/** 改行・検索・送信など、押したときに起きることを示す Enter のアイコン。 */
@Composable
internal fun EnterKeyIcon(modifier: Modifier = Modifier) {
    val key = LocalEnterKey.current
    Icon(
        imageVector = when (key) {
            EnterKey.NEWLINE -> Icons.AutoMirrored.Rounded.KeyboardReturn
            EnterKey.SEARCH -> Icons.Rounded.Search
            EnterKey.SEND -> Icons.AutoMirrored.Rounded.Send
            EnterKey.DONE -> Icons.Rounded.Check
            EnterKey.GO, EnterKey.NEXT -> Icons.AutoMirrored.Rounded.ArrowForward
            EnterKey.PREVIOUS -> Icons.AutoMirrored.Rounded.ArrowBack
        },
        contentDescription = key.label,
        tint = KeyVoiceColors.onPrimaryAccent,
        modifier = modifier,
    )
}
