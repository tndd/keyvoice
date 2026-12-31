package com.keyvoice.ime.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.keyvoice.ai.asr.PausePunctuationMode
import com.keyvoice.ai.llm.SpeechPolishStyle
import com.keyvoice.ai.model.ModelCategory
import com.keyvoice.ai.model.ModelDownloadState
import com.keyvoice.ai.model.ModelId
import com.keyvoice.ime.VoiceComparison
import com.keyvoice.ime.data.KeyVoiceSettings
import com.keyvoice.ime.data.PolishMode

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ModelsTab(
    modelStates: Map<ModelId, ModelDownloadState>,
    legacySenseVoiceSizeBytes: Long,
    zenzLoadError: String?,
    onDownload: (ModelId) -> Unit,
    onImport: (ModelId, Uri) -> Unit,
    onDelete: (ModelId) -> Unit,
    onDeleteLegacySenseVoice: () -> Unit,
    settings: KeyVoiceSettings,
    onUpdate: ((KeyVoiceSettings) -> KeyVoiceSettings) -> Unit,
) {
    fun installed(model: ModelId) = modelStates[model] is ModelDownloadState.Installed
    val plan = settings.recognitionPlan(::installed)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // 音声入力のアクティブ設定カード
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)),
            shape = RoundedCornerShape(18.dp),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = KeyVoiceIcons.VoiceWave,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Column {
                        Text("音声入力の構成", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text(
                            "選択した構成はキーボードの音声入力にもそのまま反映されます",
                            fontSize = 12.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                // 1. 確定に使う音声認識モデル
                SubsectionLabel("使用する音声認識モデル")
                val installedAsr = ModelId.entries.filter { it.isAsr && installed(it) }
                if (installedAsr.isEmpty()) {
                    Text(
                        "下の「音声認識」セクションからモデルを1つ以上ダウンロードしてください。",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        installedAsr.forEach { model ->
                            SelectableOptionTile(
                                title = model.displayName,
                                badge = model.roleLabel,
                                selected = plan?.model == model,
                                onClick = { onUpdate { it.copy(asr = model, preview = false) } },
                            )
                        }
                    }
                }

                if (plan != null && plan.model != ModelId.NEMOTRON && plan.model != ModelId.TINYASR && installed(ModelId.NEMOTRON)) {
                    SwitchRow(
                        title = "Nemotron でリアルタイム途中表示",
                        subtitle = "録音中は Nemotron で逐次表示し、停止時に ${plan.model.displayName} で確定（2モデル分のメモリを使用）",
                        checked = plan.preview,
                        onCheckedChange = { value -> onUpdate { it.copy(preview = value) } },
                    )
                }
                if (plan != null && plan.model != ModelId.NEMOTRON && plan.model != ModelId.TINYASR && installed(ModelId.SILERO_VAD)) {
                    SwitchRow(
                        title = "Silero VAD で発話区間を検出",
                        subtitle = "環境音による誤認識を抑制。短い語が抜ける場合はオフにして比較できます",
                        checked = plan.useVad,
                        onCheckedChange = { value -> onUpdate { it.copy(useVad = value) } },
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                if (plan?.model == ModelId.TINYASR) {
                    Text("TinyASR は発話区間と句読点を自動で判定します。", fontSize = 13.sp)
                } else {
                    // 2. 間の自動句点「。」
                    SubsectionLabel("間（ポーズ）を自動で「。」に変換")
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        PausePunctuationMode.entries.forEach { mode ->
                            ChoiceChipPill(
                                label = mode.label,
                                selected = settings.pausePunctuation == mode,
                                onClick = { onUpdate { it.copy(pausePunctuation = mode) } },
                            )
                        }
                    }
                    Text(
                        text = settings.pausePunctuation.description + "（リアルタイム認識・無音分割の両方に対応）",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // 3. 認識後のテキスト整形
                SubsectionLabel("比較画面と入力後の整形")
                Text(
                    "録音中の「決定」で原文を確認し、「送信」か「変換」を選びます。文全体の変換候補には「かな漢字文脈変換」の zenz が必要です。ない場合は辞書の同音語を示します。",
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val availablePolish = PolishMode.entries.filter { it.model == null || installed(it.model) }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    availablePolish.forEach { mode ->
                        ChoiceChipPill(
                            label = mode.label,
                            selected = settings.polish == mode,
                            onClick = { onUpdate { it.copy(polish = mode) } },
                        )
                    }
                }

                if (settings.polish.model != null) {
                    SubsectionLabel("AI 整形スタイル")
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ChoiceChipPill(
                            label = "AI校正・整文（推奨）",
                            selected = settings.polishStyle == SpeechPolishStyle.SMART_EDIT,
                            onClick = { onUpdate { it.copy(polishStyle = SpeechPolishStyle.SMART_EDIT) } },
                        )
                        ChoiceChipPill(
                            label = "句読点のみ（原文厳格固定）",
                            selected = settings.polishStyle == SpeechPolishStyle.PUNCTUATION_ONLY,
                            onClick = { onUpdate { it.copy(polishStyle = SpeechPolishStyle.PUNCTUATION_ONLY) } },
                        )
                    }
                }

                Text(
                    text = when {
                        settings.polish == PolishMode.RAW -> "認識結果をそのまま入力します。入力後でも右下の「整形」から随時整形できます。"
                        settings.polish == PolishMode.RULES -> "余分な空白・フィラー（「えーと」等）をルールベースで整理します。"
                        settings.polishStyle == SpeechPolishStyle.SMART_EDIT ->
                            "LFM / Qwen が誤認識・同音異義語・ひらがな・句読点を自然な日本語へ校正します（長文は自動分割）。"
                        else ->
                            "GBNF 文法制約により原文の文字は1文字も変えず、句読点「、」「。」のみ補完します。"
                    },
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // 録音テスト・比較
        if (plan != null) {
            VoiceComparison(settings.memoryPolicy)
        }

        // 旧モデルクリーンアップ案内
        if (legacySenseVoiceSizeBytes > 0L) {
            val extra = LocalAppExtraColors.current
            val legacyMb = (legacySenseVoiceSizeBytes / (1024L * 1024L)).coerceAtLeast(1L)
            Card(
                colors = CardDefaults.cardColors(containerColor = extra.warningCardBg),
                border = BorderStroke(1.dp, extra.warningBorder),
                shape = RoundedCornerShape(16.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "旧音声モデル（SenseVoice Small）が残っています",
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = extra.warningTitle,
                    )
                    Text(
                        text = "旧バージョンの不要なファイル（約 ${legacyMb} MB）を削除して空き容量を増やせます。",
                        fontSize = 12.sp,
                        color = extra.warningText,
                    )
                    OutlinedButton(
                        onClick = onDeleteLegacySenseVoice,
                        shape = RoundedCornerShape(10.dp),
                    ) {
                        Text("旧モデルを削除（約 ${legacyMb} MB）", color = extra.warningTitle)
                    }
                }
            }
        }

        // カテゴリ別に整理されたモデル一覧
        ModelCategory.entries.forEach { category ->
            val modelsInCategory = ModelId.entries.filter { it.category == category && it in modelStates }
                .sortedByDescending { it == ModelId.TINYASR }
            val installedCount = modelsInCategory.count { installed(it) }
            val categoryIcon = when (category) {
                ModelCategory.ASR -> KeyVoiceIcons.VoiceWave
                ModelCategory.VOICE_ASSIST -> KeyVoiceIcons.VoiceWaveSimple
                ModelCategory.SPEECH_POLISH -> Icons.Rounded.AutoFixHigh
                ModelCategory.KEYBOARD_AI -> Icons.Rounded.Keyboard
            }
            val accentColor = when (category) {
                ModelCategory.ASR -> MaterialTheme.colorScheme.primary
                ModelCategory.VOICE_ASSIST,
                ModelCategory.SPEECH_POLISH,
                ModelCategory.KEYBOARD_AI,
                -> MaterialTheme.colorScheme.secondary
            }

            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionHeader(
                    icon = categoryIcon,
                    title = category.title,
                    subtitle = category.subtitle,
                    trailingBadge = "${installedCount}/${modelsInCategory.size} 導入済み",
                    accentColor = accentColor,
                )

                modelsInCategory.forEach { model ->
                    val state = modelStates[model] ?: ModelDownloadState.NotInstalled
                    val runtimeError = if (model == ModelId.ZENZ_V31_XSMALL) zenzLoadError else null
                    ModelCard(
                        model = model,
                        state = state,
                        runtimeError = runtimeError,
                        accentColor = accentColor,
                        onDownload = { onDownload(model) },
                        onImport = { onImport(model, it) },
                        onDelete = { onDelete(model) },
                    )
                }
            }
        }
    }
}

@Composable
private fun ModelCard(
    model: ModelId,
    state: ModelDownloadState,
    runtimeError: String?,
    accentColor: Color,
    onDownload: () -> Unit,
    onImport: (Uri) -> Unit,
    onDelete: () -> Unit,
) {
    val isInstalled = state is ModelDownloadState.Installed
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(
            width = 1.dp,
            color = if (isInstalled) accentColor.copy(alpha = 0.35f) else MaterialTheme.colorScheme.outlineVariant,
        ),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = model.displayName,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(accentColor.copy(alpha = 0.12f))
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        ) {
                            Text(
                                text = model.roleLabel,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = accentColor,
                            )
                        }
                    }
                    Text(
                        text = model.description,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "約 ${model.approxSizeMb} MB",
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (!runtimeError.isNullOrBlank()) {
                Text(
                    text = "読込エラー: $runtimeError",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            when (state) {
                is ModelDownloadState.Downloading -> {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        LinearProgressIndicator(
                            progress = { state.progress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(CircleShape),
                        )
                        Text(
                            text = state.statusMessage,
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }

                is ModelDownloadState.Installed -> {
                    val extra = LocalAppExtraColors.current
                    val mb = (state.sizeBytes / (1024 * 1024)).coerceAtLeast(1L)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = Modifier
                                .clip(CircleShape)
                                .background(extra.successBg)
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = extra.successFg,
                                modifier = Modifier.size(15.dp),
                            )
                            Spacer(Modifier.width(5.dp))
                            Text(
                                text = "導入済み (${mb} MB)",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = extra.successFg,
                            )
                        }
                        // 同梱モデルは消しても次の起動で戻るため、削除を出さない。
                        if (model.bundledAsset == null) IconButton(onClick = onDelete) {
                            Icon(
                                imageVector = Icons.Rounded.DeleteOutline,
                                contentDescription = "削除",
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }

                is ModelDownloadState.Error -> {
                    Text(
                        text = "エラー: ${state.message}",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.error,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = onDownload, shape = RoundedCornerShape(10.dp)) {
                            Text("再試行")
                        }
                        ImportButtonIfSupported(model = model, onImport = onImport)
                    }
                }

                ModelDownloadState.NotInstalled -> {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilledTonalButton(onClick = onDownload, shape = RoundedCornerShape(10.dp)) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("ダウンロード")
                        }
                        ImportButtonIfSupported(model = model, onImport = onImport)
                    }
                }
            }
        }
    }
}

@Composable
private fun ImportButtonIfSupported(
    model: ModelId,
    onImport: (Uri) -> Unit,
) {
    if (model.sha256 == null) return
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onImport(uri)
    }
    OutlinedButton(
        onClick = { picker.launch(arrayOf("*/*")) },
        shape = RoundedCornerShape(10.dp),
    ) {
        Text(
            text = if (model.isArchiveTarBz2) "ファイル導入" else "GGUF導入",
            fontSize = 12.sp,
        )
    }
}
