package com.keyvoice.ime.ime.ui

import com.keyvoice.converter.Candidate
import com.keyvoice.converter.CandidateSource
import com.keyvoice.converter.CandidateText
import androidx.compose.runtime.remember
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.keyvoice.ime.ime.DictationChunk
import com.keyvoice.ime.ime.DictationPhrase
import com.keyvoice.ime.ime.DictationRewrite
import com.keyvoice.ime.ui.KeyVoiceIcons

/** 直前に音声入力した文の帯。選んでいる文節の候補を、打鍵の変換と同じように並べる。 */
@Composable
internal fun DictationChunkStrip(
    chunk: DictationChunk,
    dictating: Boolean,
    onConvert: () -> Unit,
    onOpenRewrite: () -> Unit,
    onToggleDictation: () -> Unit,
    onVoiceCommand: () -> Unit,
    onChoosePhrase: (String) -> Unit = {},
    onCloseVariants: () -> Unit = {},
    onHold: (Candidate) -> Unit = {},
) {
    val colors = KeyVoiceColors
    Row(Modifier.fillMaxWidth().height(42.dp).background(colors.surfaceBar).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        val options = chunk.phrase?.options.orEmpty()
        val list = rememberLazyListState()
        LaunchedEffect(chunk.phrase?.start, options.firstOrNull()) { list.scrollToItem(0) }
        LazyRow(Modifier.weight(1f), state = list, verticalAlignment = Alignment.CenterVertically) {
            // 先頭は今の表記。
            items(options) { option ->
                StripButton(option, strong = option == options.first(), { chunk.phrase?.let { onHold(it.candidate(option)) } }) { onChoosePhrase(option) }
            }
        }
        chunk.rewrite?.let {
            if (it.awaitingTap) StripButton("整形", strong = false, onClick = onOpenRewrite)
            else if (it.text == null) Text("整形中…", Modifier.padding(horizontal = 6.dp), color = colors.textSecondary, fontSize = 12.sp)
            else StripButton("整形案", strong = false, onClick = onOpenRewrite)
        }
        ExpandButton(chunk.open) { if (chunk.open) onCloseVariants() else onConvert() }
        MicButton(dictating, onToggleDictation, onVoiceCommand)
    }
}

/** 読みの分からない語は、読みを空にして長押しの削除の対象から外す。 */
internal fun DictationPhrase.candidate(text: String) =
    Candidate(text, if (text in heard) "" else reading, 0, CandidateSource.CONVENTIONAL)

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun StripButton(label: String, strong: Boolean = true, onHold: (() -> Unit)? = null, onClick: () -> Unit) {
    val colors = KeyVoiceColors
    Box(Modifier.padding(horizontal = 3.dp).clip(RoundedCornerShape(14.dp)).background(if (strong) colors.primaryContainer else colors.actionKey)
        .combinedClickable(onLongClick = onHold, onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp)) {
        Text(label, color = if (strong) colors.primaryAccent else colors.textPrimary, fontSize = 14.sp,
            fontWeight = if (strong) FontWeight.Bold else FontWeight.Normal, maxLines = 1)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DictationVariantsPanel(
    chunk: DictationChunk,
    onChoose: (String) -> Unit,
    modifier: Modifier = Modifier,
    onChoosePhrase: (String) -> Unit = {},
    onHold: (Candidate) -> Unit = {},
) {
    val colors = KeyVoiceColors
    val variants = chunk.variants
    val guesses = chunk.guesses.orEmpty()
    Column(modifier.background(colors.background).pointerInput(Unit) { detectTapGestures {} }.padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // 読点を自動で入れたときは、入力した時点の文にも戻れるようにする。
        val options = (listOfNotNull(chunk.source.takeIf { it != chunk.raw }) + variants.orEmpty())
            .distinct().filter { it != chunk.raw }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val words = chunk.phrase?.options.orEmpty()
            if (words.isNotEmpty() || chunk.suspects.isNotEmpty()) item { SectionHeader("語") }
            if (words.isNotEmpty()) item {
                FlowRow(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    words.forEach { word ->
                        StripButton(word, strong = word == words.first(), { chunk.phrase?.let { onHold(it.candidate(word)) } }) { onChoosePhrase(word) }
                    }
                }
            }
            // 気になる箇所は、そこだけを直せるようにする。
            items(chunk.suspects) { suspect ->
                val before = chunk.text.substring(0, suspect.start).takeLast(8)
                val after = chunk.text.substring(suspect.end).take(8)
                val word = chunk.text.substring(suspect.start, suspect.end)
                VariantRow(buildAnnotatedString {
                    append("この語だけ直す　$before")
                    withStyle(SpanStyle(color = colors.secondaryAccent, fontWeight = FontWeight.Bold)) {
                        append("$word → ${suspect.replacement}")
                    }
                    append(after)
                }, false) { onChoose(chunk.text.replaceRange(suspect.start, suspect.end, suspect.replacement)) }
            }
            // 全文を差し替えた後は、直前の区切りだけを作り直せない。
            if (chunk.rewrite?.applied == true) return@LazyColumn
            item {
                SectionHeader(when {
                    variants == null -> "文ごと（候補を作成中…）"
                    variants.isEmpty() && chunk.guesses != null && guesses.isEmpty() -> "文ごと（別の候補はありません）"
                    else -> "文ごと（タップで差し替え・確率の高い順）"
                })
            }
            // 差し替えた後は、スクロールしなくても原文へ戻せるよう先頭に置く。
            if (chunk.raw != chunk.text) item { OriginalRow(chunk, onChoose) }
            items(options) { value ->
                VariantRow(markDifferences(value, listOf(chunk.raw)), value == chunk.text) { onChoose(value) }
            }
            if (guesses.isNotEmpty()) item { GuessHeader() }
            items(guesses) { value ->
                VariantRow(markDifferences(value, listOf(chunk.raw)), value == chunk.text) { onChoose(value) }
            }
            if (chunk.raw == chunk.text) item { OriginalRow(chunk, onChoose) }
        }
    }
}

/** 話し終えた全文を整えた案と、元の文を切り替える。 */
@Composable
internal fun DictationRewritePanel(
    rewrite: DictationRewrite,
    onChoose: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = KeyVoiceColors
    val text = rewrite.text ?: return
    Column(modifier.background(colors.background).pointerInput(Unit) { detectTapGestures {} }.padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("全文を整えた案（タップで差し替え）", Modifier.weight(1f), color = colors.textSecondary, fontSize = 12.sp)
            ToolbarAction(Icons.Rounded.Close, "整形案を閉じる", onClick = onClose)
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item {
                VariantRow(markDifferences(text, listOf(rewrite.source)), rewrite.applied) { onChoose(text) }
            }
            item {
                // 省かれる部分は原文の側で分かるようにする。
                VariantRow(AnnotatedString("原文　") + markDifferences(rewrite.source, listOf(text)), !rewrite.applied) {
                    onChoose(rewrite.source)
                }
            }
        }
    }
}

@Composable
private fun SectionHeader(text: String) =
    Text(text, Modifier.padding(start = 4.dp), color = KeyVoiceColors.textSecondary, fontSize = 12.sp)

/** ここから下は、認識が崩れたとみて推測した文。意味が変わることがあるので、変換候補と分けて示す。 */
@Composable
internal fun GuessHeader() = Text("もしかして（内容を確かめて選択）", Modifier.padding(start = 4.dp, top = 6.dp),
    color = KeyVoiceColors.textSecondary, fontSize = 12.sp)

@Composable
private fun OriginalRow(chunk: DictationChunk, onChoose: (String) -> Unit) =
    VariantRow(AnnotatedString("原文　${chunk.raw}"), chunk.raw == chunk.text) { onChoose(chunk.raw) }

/** いま入力欄にある文には枠を付け、どれを選んでいるか分かるようにする。 */
@Composable
private fun VariantRow(text: AnnotatedString, current: Boolean, onClick: () -> Unit) {
    val colors = KeyVoiceColors
    val shape = RoundedCornerShape(14.dp)
    Text(text, Modifier.fillMaxWidth().clip(shape).background(colors.aiContainer)
        .border(1.5.dp, if (current) colors.primaryAccent else Color.Transparent, shape)
        .semantics { selected = current }.clickable(onClick = onClick).padding(12.dp),
        color = colors.textPrimary, fontSize = 16.sp)
}

/** 候補どうしで食い違う語に色を付け、確認する箇所を示す。 */
@Composable
internal fun markDifferences(text: String, others: List<String>): AnnotatedString {
    val color = KeyVoiceColors.secondaryAccent
    val ranges = remember(text, others) { CandidateText.differences(text, others) }
    return buildAnnotatedString {
        append(text)
        for (range in ranges) {
            addStyle(SpanStyle(color = color, fontWeight = FontWeight.Bold), range.first, range.last + 1)
        }
    }
}
