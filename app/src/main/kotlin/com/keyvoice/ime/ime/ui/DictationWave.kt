package com.keyvoice.ime.ime.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** 連続音声入力の直近の音量。 */
val LocalDictationLevels = compositionLocalOf<StateFlow<List<Float>>> { MutableStateFlow(emptyList()) }

/** 声の大きさに合わせて伸び縮みする波。無音でも点を並べ、聞いていることを示す。 */
@Composable
internal fun DictationWave(label: String, color: Color) {
    val levels by LocalDictationLevels.current.collectAsState()
    Row(
        Modifier.height(26.dp).semantics { contentDescription = label },
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (i in 0 until BARS) {
            // 1本おきに取り、約0.4秒分を左から古い順に並べる。
            val level = levels.getOrNull(levels.size - 1 - (BARS - 1 - i) * 2) ?: 0f
            Box(Modifier.width(3.dp).height((3f + 21f * level).dp).clip(CircleShape).background(color))
        }
    }
}

private const val BARS = 7
