package com.keyvoice.ime.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.keyvoice.ime.KeyVoiceApp
import com.keyvoice.converter.KanaUtils

@Composable
internal fun PersonalWords() {
    val app = LocalContext.current.applicationContext as KeyVoiceApp
    val words by app.personalWords.collectAsState()
    val hidden by app.hiddenWords.collectAsState()
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }) { Text("音声・打鍵の個人辞書（${words.size}件）") }
    if (!open) return
    var reading by remember { mutableStateOf("") }
    var surface by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { open = false },
        title = { Text("個人辞書") },
        confirmButton = { TextButton(onClick = { open = false }) { Text("閉じる") } },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                item {
                    Text("よみ・誤認識と正しい表記を端末内に保存します。タップした変換候補も学習します。")
                    OutlinedTextField(reading, { reading = it.take(48) }, label = { Text("よみ・誤認識") }, singleLine = true)
                    OutlinedTextField(surface, { surface = it.take(64) }, label = { Text("表記") }, singleLine = true)
                    TextButton(
                        enabled = listOf(reading, surface).all { it.isNotBlank() && it.none(Char::isISOControl) },
                        onClick = {
                            app.updateWord(KanaUtils.katakanaToHiragana(reading.trim()), surface.trim(), false)
                            reading = ""
                            surface = ""
                        }
                    ) { Text("登録") }
                }
                items(words) { (r, s, _) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("$r → $s", Modifier.weight(1f))
                        TextButton(onClick = { app.updateWord(r, s, true) }) { Text("削除") }
                    }
                }
                if (hidden.isNotEmpty()) item {
                    Text("候補から消した語", Modifier.padding(top = 12.dp), style = MaterialTheme.typography.titleSmall)
                }
                items(hidden) { (r, s) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("$r → $s", Modifier.weight(1f))
                        TextButton(onClick = { app.restoreWord(r, s) }) { Text("戻す") }
                    }
                }
            }
        }
    )
}
