package com.keyvoice.ime

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Stop
import com.keyvoice.ime.ui.KeyVoiceIcons
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
    val session = remember(app) { app.voiceController(allowReplay = true, autoPolishByDefault = false) }
    val state by session.state.collectAsState()
    val results = remember { mutableStateListOf<VoiceSessionState.Ready>() }
    var reference by remember { mutableStateOf("") }
    var terms by remember { mutableStateOf("") }
    var permissionDenied by remember { mutableStateOf(false) }
    val owner = LocalLifecycleOwner.current
    fun clear() {
        reference = ""
        terms = ""
        session.cancelSession()
        results.clear()
        permissionDenied = false
    }
    DisposableEffect(owner, session) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) clear()
        }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            session.close()
            results.clear()
        }
    }
    LaunchedEffect(policy) { session.setMemoryPolicy(policy) }
    LaunchedEffect(state) {
        val ready = state as? VoiceSessionState.Ready ?: return@LaunchedEffect
        results.add(0, ready)
        if (results.size > 4) results.removeAt(results.lastIndex)
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            permissionDenied = false
            results.clear()
            reference = ""
            terms = ""
            session.startListening()
        } else {
            permissionDenied = true
        }
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = RoundedCornerShape(18.dp),
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.secondaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = KeyVoiceIcons.VoiceWave,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Column {
                    Text("録音テスト・モデル比較", fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    Text(
                        "1回録音し、上のモデルや句読点設定を切り替えて再認識を比較できます",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            when (val current = state) {
                VoiceSessionState.LoadingModel -> {
                    Text(
                        "モデルを準備しています…",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium,
                    )
                }

                is VoiceSessionState.Listening -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f))
                            .padding(12.dp),
                    ) {
                        Text(
                            text = current.partialText.ifBlank { "録音中（${current.elapsedSeconds}秒）…" },
                            fontSize = 14.sp,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Button(
                        onClick = { session.stopListening() },
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                        shape = RoundedCornerShape(12.dp),
                    ) {
                        Icon(Icons.Rounded.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("停止して認識")
                    }
                }

                is VoiceSessionState.Processing -> {
                    Text(
                        if (current.rawText.isEmpty()) "音声を認識しています…" else "句読点・テキストを整形しています…",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium,
                    )
                }

                else -> {
                    if (permissionDenied) {
                        Text(
                            "マイク権限が拒否されたため録音できません。設定から許可してください。",
                            color = MaterialTheme.colorScheme.error,
                            fontSize = 13.sp,
                        )
                    } else if (current is VoiceSessionState.Error) {
                        Text(current.message, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { permission.launch(Manifest.permission.RECORD_AUDIO) },
                            shape = RoundedCornerShape(12.dp),
                        ) {
                            Icon(KeyVoiceIcons.VoiceWave, contentDescription = null, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (session.canReplay) "録り直す" else "録音して試す")
                        }
                        if (session.canReplay) {
                            OutlinedButton(
                                onClick = session::replay,
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(17.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("今の設定で再認識")
                            }
                        }
                    }
                }
            }

            if (state != VoiceSessionState.Idle || results.isNotEmpty()) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { clear() }) {
                        Text("クリア", fontSize = 12.sp)
                    }
                }
            }

            if (results.isNotEmpty()) {
                androidx.compose.material3.OutlinedTextField(
                    reference, { reference = it.take(512) }, label = { Text("正解文（任意）") },
                )
                androidx.compose.material3.OutlinedTextField(
                    terms, { terms = it.take(160) }, label = { Text("固有名詞（読点区切り）") },
                )
            }
            results.forEachIndexed { idx, result ->
                if (idx > 0) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = result.status,
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = result.polishedText,
                        fontSize = 14.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        lineHeight = 20.sp,
                    )
                    val score = remember(reference, terms, result) {
                        VoiceScore.compare(reference, terms, result.rawText, result.polishedText)
                    }
                    Text("処理 ${result.processingMillis} ms$score", fontSize = 12.sp)
                    androidx.compose.runtime.key(result) { CorrectionTrial(result.polishedText) }
                    if (result.alternative.isNotBlank()) Text("逐次認識: ${result.alternative}", fontSize = 12.sp)
                    if (result.polishedText != result.rawText) {
                        Text(
                            text = "原文: ${result.rawText}",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

/** 元の録音・認識結果に触れず、修正の負担を同じ画面で比較する。 */
@Composable
private fun CorrectionTrial(original: String) {
    var draft by remember { mutableStateOf(original) }
    var updates by remember { mutableStateOf(0) }
    var start by remember { mutableStateOf<Long?>(null) }
    var elapsed by remember { mutableStateOf<Long?>(null) }
    if (start == null) {
        TextButton(onClick = {
            draft = original
            updates = 0
            elapsed = null
            start = android.os.SystemClock.elapsedRealtime()
        }) { Text("修正を計測") }
    } else {
        androidx.compose.material3.OutlinedTextField(
            draft, { if (draft != it) { updates++; draft = it } }, label = { Text("修正用コピー") },
        )
        TextButton(onClick = {
            elapsed = android.os.SystemClock.elapsedRealtime() - (start ?: 0L)
            start = null
        }) { Text("修正完了") }
    }
    elapsed?.let {
        Text("修正 ${it}ms • 本文更新 ${updates}回 • 変更距離 ${VoiceScore.distance(original, draft)}", fontSize = 12.sp)
    }
}
