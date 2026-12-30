package com.keyvoice.ime

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.keyvoice.ai.asr.MemoryPolicy
import com.keyvoice.ai.model.ModelDownloadState
import com.keyvoice.ai.model.ModelId
import com.keyvoice.ime.data.KeyVoiceSettings
import com.keyvoice.ime.data.PolishMode
import com.keyvoice.ime.data.KeyboardLayoutMode
import com.keyvoice.ime.data.WideLayoutMode
import kotlinx.coroutines.launch

private val KeyVoiceDarkScheme = darkColorScheme(
    primary = Color(0xFF38BDF8),
    onPrimary = Color(0xFF0F172A),
    secondary = Color(0xFF10B981),
    background = Color(0xFF0B1120),
    surface = Color(0xFF151F32),
    surfaceVariant = Color(0xFF1E293B),
    onBackground = Color(0xFFF8FAFC),
    onSurface = Color(0xFFF8FAFC),
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as KeyVoiceApp
        setContent {
            MaterialTheme(colorScheme = KeyVoiceDarkScheme) {
                KeyVoiceCompanionApp(app = app)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KeyVoiceCompanionApp(app: KeyVoiceApp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    var selectedTab by remember { mutableIntStateOf(0) }
    val modelStates by app.modelManager.states.collectAsState()
    val legacySenseVoiceSizeBytes by app.modelManager.legacySenseVoiceSizeBytes.collectAsState()
    val settings by app.settingsRepository.settingsFlow.collectAsState(initial = KeyVoiceSettings())

    var imeEnabled by remember { mutableStateOf(isKeyVoiceEnabled(context)) }
    var imeSelected by remember { mutableStateOf(isKeyVoiceSelected(context)) }
    var micGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        micGranted = granted
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                imeEnabled = isKeyVoiceEnabled(context)
                imeSelected = isKeyVoiceSelected(context)
                micGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
                app.modelManager.refreshStates()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(28.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color.White),
                            contentAlignment = Alignment.Center,
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.ic_keyvoice_logo),
                                contentDescription = "KeyVoice ロゴ",
                                modifier = Modifier.size(21.dp),
                            )
                        }
                        Spacer(Modifier.width(10.dp))
                        Text("KeyVoice", fontWeight = FontWeight.Bold)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
            )
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Rounded.Home, contentDescription = "ホーム") },
                    label = { Text("ホーム") },
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Rounded.Memory, contentDescription = "AIモデル") },
                    label = { Text("AIモデル") },
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Rounded.Settings, contentDescription = "設定") },
                    label = { Text("設定") },
                )
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (selectedTab) {
                0 -> HomeAndTestTab(
                    imeEnabled = imeEnabled,
                    imeSelected = imeSelected,
                    micGranted = micGranted,
                    modelStates = modelStates,
                    onOpenImeSettings = {
                        context.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
                    },
                    onShowImePicker = {
                        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                        imm.showInputMethodPicker()
                    },
                    onRequestMic = {
                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    onGoToModels = { selectedTab = 1 },
                )

                1 -> ModelsTab(
                    settings = settings,
                    onUpdate = { transform ->
                        scope.launch {
                            app.settingsRepository.update(transform)
                            app.llmEngine.unloadPolishLlm()
                        }
                    },
                    modelStates = modelStates,
                    legacySenseVoiceSizeBytes = legacySenseVoiceSizeBytes,
                    onDownload = { id -> app.installModel(id) },
                    onImport = { id, uri ->
                        app.installModel(id) { checkNotNull(app.contentResolver.openInputStream(uri)) }
                    },
                    onDelete = { id ->
                        scope.launch {
                            when (id) {
                                ModelId.PARAKEET, ModelId.NEMOTRON, ModelId.MOONSHINE_BASE_JA, ModelId.SILERO_VAD -> app.asrEngine.release()
                                ModelId.ZENZ_V31_XSMALL -> app.llmEngine.unloadZenz()
                                ModelId.LFM_JP, ModelId.QWEN25_05B_INSTRUCT -> app.llmEngine.unloadPolishLlm()
                            }
                            app.modelManager.deleteModel(id)
                            app.settingsRepository.update {
                                it.copy(
                                    asr = it.asr?.takeUnless { model -> model == id },
                                    polish = if (it.polish.model == id) PolishMode.RAW else it.polish,
                                    preview = it.preview && id != ModelId.NEMOTRON,
                                )
                            }
                        }
                    },
                    onDeleteLegacySenseVoice = {
                        scope.launch {
                            app.modelManager.deleteLegacySenseVoice()
                        }
                    },
                )

                2 -> SettingsTab(
                    settings = settings,
                    onUpdate = { transform ->
                        scope.launch { app.settingsRepository.update(transform) }
                    },
                )
            }
        }
    }
}

@Composable
private fun HomeAndTestTab(
    imeEnabled: Boolean,
    imeSelected: Boolean,
    micGranted: Boolean,
    modelStates: Map<ModelId, ModelDownloadState>,
    onOpenImeSettings: () -> Unit,
    onShowImePicker: () -> Unit,
    onRequestMic: () -> Unit,
    onGoToModels: () -> Unit,
) {
    var testText by remember { mutableStateOf("") }
    var passwordTestText by remember { mutableStateOf("") }
    val asrInstalled = modelStates.any { it.key.isAsr && it.value is ModelDownloadState.Installed }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // セットアップチェックリスト
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(16.dp),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "クイックセットアップ",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                )
                SetupCheckRow(
                    title = "1. キーボードとして有効化",
                    done = imeEnabled,
                    actionLabel = if (imeEnabled) "有効済み" else "設定を開く",
                    onClick = onOpenImeSettings,
                )
                SetupCheckRow(
                    title = "2. 入力方法に KeyVoice を選択",
                    done = imeSelected,
                    actionLabel = if (imeSelected) "選択中" else "切替",
                    onClick = onShowImePicker,
                )
                SetupCheckRow(
                    title = "3. マイク権限を許可（ローカル音声用）",
                    done = micGranted,
                    actionLabel = if (micGranted) "許可済み" else "許可する",
                    onClick = onRequestMic,
                )
                SetupCheckRow(
                    title = "4. 音声認識モデルを1つ導入",
                    done = asrInstalled,
                    actionLabel = if (asrInstalled) "導入済み" else "モデル管理へ",
                    onClick = onGoToModels,
                )
            }
        }

        // ローカルAI構成サマリ
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(16.dp),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "オンデバイス AI ステータス",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
                ModelId.entries.forEach { id ->
                    val installed = modelStates[id] is ModelDownloadState.Installed
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(id.roleLabel, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Text(id.displayName, fontSize = 11.sp, color = Color(0xFF94A3B8))
                        }
                        StatusPill(installed = installed)
                    }
                }
            }
        }

        // インアプリ動作テストパッド
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(16.dp),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.Keyboard,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("動作テストパッド", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
                Text(
                    text = "ライブ変換（打つそばからリアルタイム漢字変換）・曖昧変換（例:「ありがうと」「あろがとう」「きよう」）・ローカル音声入力をここで試せます。",
                    fontSize = 12.sp,
                    color = Color(0xFF94A3B8),
                )
                OutlinedTextField(
                    value = testText,
                    onValueChange = { testText = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("日本語・音声入力テスト欄") },
                    minLines = 3,
                    maxLines = 5,
                )
                OutlinedTextField(
                    value = passwordTestText,
                    onValueChange = { passwordTestText = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("パスワード欄テスト（AI・学習自動停止）") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                )
                if (testText.isNotEmpty() || passwordTestText.isNotEmpty()) {
                    OutlinedButton(
                        onClick = {
                            testText = ""
                            passwordTestText = ""
                        },
                        modifier = Modifier.align(Alignment.End),
                    ) {
                        Text("クリア")
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelsTab(
    modelStates: Map<ModelId, ModelDownloadState>,
    legacySenseVoiceSizeBytes: Long,
    onDownload: (ModelId) -> Unit,
    onImport: (ModelId, android.net.Uri) -> Unit,
    onDelete: (ModelId) -> Unit,
    onDeleteLegacySenseVoice: () -> Unit,
    settings: KeyVoiceSettings,
    onUpdate: ((KeyVoiceSettings) -> KeyVoiceSettings) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = Color(0xFF172554)),
            shape = RoundedCornerShape(16.dp),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                fun installed(model: ModelId) = modelStates[model] is ModelDownloadState.Installed
                val plan = settings.recognitionPlan(::installed)
                Text("音声入力の構成", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Text(
                    "まずは Parakeet JA 単体で試せます。下の一覧から追加すると選択肢が増えます。変更は次の録音から反映されます。",
                    fontSize = 13.sp, color = Color(0xFFBFDBFE),
                )
                Text("確定に使うモデル", fontWeight = FontWeight.Bold)
                if (plan == null) Text("音声認識モデルが未導入です", fontSize = 13.sp)
                ModelId.entries.filter { it.isAsr && installed(it) }.forEach { model ->
                    VoiceChoice(model.displayName, plan?.model == model) {
                        onUpdate { it.copy(asr = model, preview = false) }
                    }
                }
                if (plan != null && plan.model != ModelId.NEMOTRON && installed(ModelId.NEMOTRON)) {
                    SwitchRow(
                        title = "Nemotron で途中表示",
                        subtitle = "録音終了時に選択したモデルで確定。2モデル分のメモリを使います。",
                        checked = plan.preview,
                        onCheckedChange = { value -> onUpdate { it.copy(preview = value) } },
                    )
                }
                if (plan != null && plan.model != ModelId.NEMOTRON && installed(ModelId.SILERO_VAD)) {
                    SwitchRow(
                        title = "Silero VAD で発話を区切る",
                        subtitle = "短い発話が抜ける場合はオフにして比較できます。",
                        checked = plan.useVad,
                        onCheckedChange = { value -> onUpdate { it.copy(useVad = value) } },
                    )
                }
                HorizontalDivider()
                Text("認識後の整形", fontWeight = FontWeight.Bold)
                PolishMode.entries.filter { it.model == null || installed(it.model) }.forEach { mode ->
                    VoiceChoice(mode.label, settings.polish == mode) {
                        onUpdate { it.copy(polish = mode) }
                    }
                }
                Text("ルールで余分な空白・フィラーを削除。LLM はさらに句読点の追加だけを許可します。", fontSize = 12.sp)
            }
        }

        if (settings.recognitionPlan { modelStates[it] is ModelDownloadState.Installed } != null) {
            VoiceComparison(settings.memoryPolicy)
        }

        if (legacySenseVoiceSizeBytes > 0L) {
            val legacyMb = (legacySenseVoiceSizeBytes / (1024L * 1024L)).coerceAtLeast(1L)
            Card(
                colors = CardDefaults.cardColors(containerColor = Color(0xFF451A03)),
                shape = RoundedCornerShape(14.dp),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "旧音声モデル（SenseVoice Small）が見つかりました",
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp,
                        color = Color(0xFFFDE68A),
                    )
                    Text(
                        text = "旧バージョンの音声認識ファイルは不要です（約 ${legacyMb} MB）。削除して端末容量を解放できます。",
                        fontSize = 12.sp,
                        color = Color(0xFFFCD34D),
                    )
                    OutlinedButton(onClick = onDeleteLegacySenseVoice) {
                        Text("旧モデルを削除（約 ${legacyMb} MB）", color = Color(0xFFFDE68A))
                    }
                }
            }
        }

        ModelId.entries.forEach { model ->
            val state = modelStates[model] ?: ModelDownloadState.NotInstalled
            ModelCard(
                model = model,
                state = state,
                onDownload = { onDownload(model) },
                onImport = { onImport(model, it) },
                onDelete = { onDelete(model) },
            )
        }
    }
}

@Composable
private fun VoiceChoice(label: String, selected: Boolean, onSelect: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onSelect),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(label, modifier = Modifier.padding(12.dp), fontSize = 14.sp)
    }
}

@Composable
private fun ModelCard(
    model: ModelId,
    state: ModelDownloadState,
    onDownload: () -> Unit,
    onImport: (android.net.Uri) -> Unit,
    onDelete: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(14.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = model.roleLabel,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = model.displayName,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Text(
                    text = "約 ${model.approxSizeMb} MB",
                    fontSize = 12.sp,
                    color = Color(0xFF94A3B8),
                )
            }

            Text(
                text = model.description,
                fontSize = 12.sp,
                color = Color(0xFFCBD5E1),
            )

            when (state) {
                is ModelDownloadState.Downloading -> {
                    LinearProgressIndicator(
                        progress = { state.progress },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text(
                        text = state.statusMessage,
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }

                is ModelDownloadState.Installed -> {
                    val mb = state.sizeBytes / (1024 * 1024)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.secondary,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text("導入済み (${mb} MB)", fontSize = 13.sp, color = MaterialTheme.colorScheme.secondary)
                        }
                        IconButton(onClick = onDelete) {
                            Icon(Icons.Rounded.Delete, contentDescription = "削除", tint = Color(0xFFF87171))
                        }
                    }
                }

                is ModelDownloadState.Error -> {
                    Text(
                        text = "エラー: ${state.message}",
                        fontSize = 12.sp,
                        color = Color(0xFFFCA5A5),
                    )
                    FilledTonalButton(onClick = onDownload) {
                        Text("再試行")
                    }
                }

                ModelDownloadState.NotInstalled -> {
                    FilledTonalButton(onClick = onDownload) {
                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("ダウンロード")
                    }
                }
            }
            if (model.sha256 != null && (state is ModelDownloadState.NotInstalled || state is ModelDownloadState.Error)) {
                val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                    if (uri != null) onImport(uri)
                }
                OutlinedButton(onClick = { picker.launch(arrayOf("*/*")) }) {
                    Text(if (model.isArchiveTarBz2) "配布ファイルから導入 (.tar.bz2)" else "配布ファイルから導入 (.gguf)")
                }
            }
        }
    }
}

@Composable
private fun SettingsTab(
    settings: KeyVoiceSettings,
    onUpdate: ((KeyVoiceSettings) -> KeyVoiceSettings) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(16.dp),
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("AI・変換機能", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                SwitchRow(
                    title = "ライブ変換（macOS 風リアルタイム入力）",
                    subtitle = "変換キーを押さずに打鍵しながら自動で漢字仮名交じり文へ変換（LIVEチップから即ひらがな戻し可能）",
                    checked = settings.enableLiveConversion,
                    onCheckedChange = { v -> onUpdate { it.copy(enableLiveConversion = v) } },
                )
                HorizontalDivider(color = Color(0xFF334155))
                SwitchRow(
                    title = "曖昧入力・Typo候補を表示（曖）",
                    subtitle = "フリック誤爆・濁点/小書き抜け・文字転置・ローマ字Typoを従来候補と併用",
                    checked = settings.enableFuzzyTyping,
                    onCheckedChange = { v -> onUpdate { it.copy(enableFuzzyTyping = v) } },
                )
                HorizontalDivider(color = Color(0xFF334155))
                SwitchRow(
                    title = "ローカルLLMかな漢字変換（zenz）",
                    subtitle = "文脈を考慮した変換候補を非同期でマージ（AIバッジ）",
                    checked = settings.enableZenzLlm,
                    onCheckedChange = { v -> onUpdate { it.copy(enableZenzLlm = v) } },
                )
                HorizontalDivider(color = Color(0xFF334155))
                SwitchRow(
                    title = "音声入力モードを優先起動",
                    subtitle = "キーボード起動時に最初から音声パネルを開く",
                    checked = settings.startInVoiceMode,
                    onCheckedChange = { v -> onUpdate { it.copy(startInVoiceMode = v) } },
                )
                HorizontalDivider(color = Color(0xFF334155))
                SwitchRow(
                    title = "キー触覚フィードバック",
                    subtitle = "打鍵時に軽いバイブレーションを返す",
                    checked = settings.hapticFeedback,
                    onCheckedChange = { v -> onUpdate { it.copy(hapticFeedback = v) } },
                )
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(16.dp),
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Z Fold 7 ワイド画面レイアウト（>= 600dp）", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                WideLayoutMode.entries.forEach { mode ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onUpdate { it.copy(wideLayout = mode) } }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = settings.wideLayout == mode,
                            onClick = { onUpdate { it.copy(wideLayout = mode) } },
                        )
                        Column {
                            Text(mode.label, fontSize = 14.sp)
                            Text(mode.description, fontSize = 11.sp, color = Color(0xFF94A3B8))
                        }
                    }
                }
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(16.dp),
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("音声モデルのメモリ保持ポリシー", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                MemoryPolicy.entries.forEach { policy ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onUpdate { it.copy(memoryPolicy = policy) } }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = settings.memoryPolicy == policy,
                            onClick = { onUpdate { it.copy(memoryPolicy = policy) } },
                        )
                        Text(policy.label, fontSize = 14.sp)
                    }
                }
            }
        }

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(16.dp),
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("デフォルトキーボード配列", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                listOf(
                    KeyboardLayoutMode.FLICK_12KEY,
                    KeyboardLayoutMode.QWERTY_JP,
                    KeyboardLayoutMode.QWERTY_EN,
                ).forEach { layout ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onUpdate { it.copy(defaultLayout = layout) } }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = settings.defaultLayout == layout,
                            onClick = { onUpdate { it.copy(defaultLayout = layout) } },
                        )
                        Text(layout.label, fontSize = 14.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun SetupCheckRow(
    title: String,
    done: Boolean,
    actionLabel: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = if (done) Icons.Rounded.CheckCircle else Icons.Rounded.RadioButtonUnchecked,
                contentDescription = null,
                tint = if (done) MaterialTheme.colorScheme.secondary else Color(0xFF64748B),
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text(title, fontSize = 13.sp)
        }
        Spacer(Modifier.width(8.dp))
        FilledTonalButton(onClick = onClick) {
            Text(actionLabel, fontSize = 12.sp)
        }
    }
}

@Composable
private fun StatusPill(installed: Boolean) {
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (installed) Color(0xFF064E3B) else Color(0xFF334155))
            .padding(horizontal = 10.dp, vertical = 4.dp),
    ) {
        Text(
            text = if (installed) "導入済み" else "未導入",
            color = if (installed) Color(0xFF6EE7B7) else Color(0xFFCBD5E1),
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, fontSize = 11.sp, color = Color(0xFF94A3B8))
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

private fun isKeyVoiceEnabled(context: Context): Boolean {
    val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
    return imm.enabledInputMethodList.any { it.packageName == context.packageName }
}

private fun isKeyVoiceSelected(context: Context): Boolean {
    val current = Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
    return current?.substringBefore('/') == context.packageName
}
