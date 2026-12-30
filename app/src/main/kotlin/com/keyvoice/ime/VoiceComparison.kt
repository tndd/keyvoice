package com.keyvoice.ime

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.keyvoice.ai.asr.MemoryPolicy
import com.keyvoice.ai.asr.VoiceSessionState

@Composable
fun VoiceComparison(policy: MemoryPolicy) {
    val app = LocalContext.current.applicationContext as KeyVoiceApp
    val session = remember(app) { app.voiceController(allowReplay = true) }
    val state by session.state.collectAsState()
    val results = remember { mutableStateListOf<VoiceSessionState.Ready>() }
    val owner = LocalLifecycleOwner.current
    fun clear() {
        session.cancelSession()
        results.clear()
    }
    DisposableEffect(owner, session) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) clear()
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            clear()
        }
    }
    LaunchedEffect(policy) { session.setMemoryPolicy(policy) }
    LaunchedEffect(state) {
        val ready = state as? VoiceSessionState.Ready ?: return@LaunchedEffect
        results.add(0, ready)
        if (results.size > 4) results.removeAt(results.lastIndex)
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        results.clear()
        session.startListening()
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("同じ音声で比較", fontWeight = FontWeight.Bold, fontSize = 16.sp)
            Text("一度録音し、上の設定を変えて再認識できます。音声と結果はこの画面を離れると消えます。", fontSize = 13.sp)
            when (val current = state) {
                VoiceSessionState.LoadingModel -> Text("モデルを準備中…")
                is VoiceSessionState.Listening -> {
                    Text(current.partialText.ifBlank { "録音中 " + current.elapsedSeconds + "秒" })
                    Button(onClick = session::stopListening) { Text("停止して認識") }
                }
                is VoiceSessionState.Processing -> Text(if (current.rawText.isEmpty()) "認識中…" else "整形中…")
                else -> {
                    if (current is VoiceSessionState.Error) Text(current.message, color = MaterialTheme.colorScheme.error)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { permission.launch(Manifest.permission.RECORD_AUDIO) }) {
                            Text(if (session.canReplay) "録り直す" else "録音して試す")
                        }
                        if (session.canReplay) {
                            OutlinedButton(onClick = session::replay) { Text("再認識") }
                        }
                    }
                }
            }
            if (state != VoiceSessionState.Idle) TextButton(onClick = { clear() }) { Text("中止・クリア") }
            results.forEach { result ->
                HorizontalDivider()
                Text(result.status, color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
                Text(result.polishedText)
                if (result.polishedText != result.rawText) Text("原文　" + result.rawText, fontSize = 13.sp)
            }
        }
    }
}
