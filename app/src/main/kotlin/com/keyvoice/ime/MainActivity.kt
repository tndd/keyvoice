package com.keyvoice.ime

import androidx.compose.runtime.saveable.rememberSaveable
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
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
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.keyvoice.ai.asr.PausePunctuationMode
import com.keyvoice.ai.model.ModelCategory
import com.keyvoice.ai.model.ModelDownloadState
import com.keyvoice.ai.model.ModelId
import com.keyvoice.ime.data.KeyVoiceSettings
import com.keyvoice.ime.data.KeyboardHeightLevel
import com.keyvoice.ime.data.PolishMode
import com.keyvoice.ime.ui.BrandCard
import com.keyvoice.ime.ui.DarkExtraColors
import com.keyvoice.ime.ui.FullSizeKeyboardHeightOverlay
import com.keyvoice.ime.ui.KeyVoiceBrandDarkScheme
import com.keyvoice.ime.ui.KeyVoiceBrandLightScheme
import com.keyvoice.ime.ui.LightExtraColors
import com.keyvoice.ime.ui.LocalAppExtraColors
import com.keyvoice.ime.ui.ModelsTab
import com.keyvoice.ime.ui.SettingsTab
import com.keyvoice.ime.ui.SetupCheckRow
import com.keyvoice.ime.ui.SummaryRow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val windowFocusTick = MutableStateFlow(0)
    /** キーボードから指定されたタブ。表示したら null に戻す。 */
    private val requestedTab = MutableStateFlow<Int?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        requestTab(intent)
    }

    private fun requestTab(intent: Intent) {
        requestedTab.value = intent.getIntExtra(EXTRA_TAB, -1).takeIf { it in TAB_HOME..TAB_SETTINGS } ?: return
    }

    companion object {
        const val EXTRA_TAB = "com.keyvoice.ime.TAB"
        const val TAB_HOME = 0
        const val TAB_MODELS = 1
        const val TAB_SETTINGS = 2
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            windowFocusTick.value++
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as KeyVoiceApp
        // 画面回転などの作り直しでは、利用者が選んだタブを優先する。
        if (savedInstanceState == null) requestTab(intent)
        setContent {
            val darkTheme = isSystemInDarkTheme()
            val colorScheme = if (darkTheme) KeyVoiceBrandDarkScheme else KeyVoiceBrandLightScheme
            val extraColors = if (darkTheme) DarkExtraColors else LightExtraColors
            val view = LocalView.current
            if (!view.isInEditMode) {
                SideEffect {
                    val barColor = colorScheme.surface.toArgb()
                    @Suppress("DEPRECATION")
                    window.statusBarColor = barColor
                    @Suppress("DEPRECATION")
                    window.navigationBarColor = barColor
                    val controller = WindowCompat.getInsetsController(window, view)
                    controller.isAppearanceLightStatusBars = !darkTheme
                    controller.isAppearanceLightNavigationBars = !darkTheme
                }
            }
            val focusTick by windowFocusTick.collectAsState()
            val tab by requestedTab.collectAsState()
            CompositionLocalProvider(LocalAppExtraColors provides extraColors) {
                MaterialTheme(colorScheme = colorScheme) {
                    KeyVoiceMainScreen(app, focusTick, tab) { requestedTab.value = null }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KeyVoiceMainScreen(
    app: KeyVoiceApp,
    focusTick: Int,
    requestedTab: Int?,
    onTabShown: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    var selectedTab by rememberSaveable { mutableIntStateOf(MainActivity.TAB_HOME) }
    LaunchedEffect(requestedTab) {
        if (requestedTab != null) {
            selectedTab = requestedTab
            onTabShown()
        }
    }
    var showFullSizeHeightAdjuster by remember { mutableStateOf(false) }
    val settings by app.settingsRepository.settingsFlow.collectAsState(initial = KeyVoiceSettings())
    val modelStates by app.modelManager.states.collectAsState()
    val legacySenseVoiceSizeBytes by app.modelManager.legacySenseVoiceSizeBytes.collectAsState()

    var imeEnabled by remember { mutableStateOf(isKeyVoiceEnabled(context)) }
    var imeSelected by remember { mutableStateOf(isKeyVoiceSelected(context)) }
    var micGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        )
    }

    fun refreshSetupStatus() {
        imeEnabled = isKeyVoiceEnabled(context)
        imeSelected = isKeyVoiceSelected(context)
        micGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        micGranted = granted
    }

    // ウィンドウ復帰（IMEピッカー閉鎖など ON_RESUME が飛ばない遷移）＋Android 14+ IMSS遅延を吸収
    LaunchedEffect(focusTick) {
        refreshSetupStatus()
        delay(150L)
        refreshSetupStatus()
        delay(350L)
        refreshSetupStatus()
    }

    // Settings.Secure.DEFAULT_INPUT_METHOD / ENABLED_INPUT_METHODS の変更をリアルタイム監視
    DisposableEffect(context) {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                refreshSetupStatus()
            }
        }
        runCatching {
            context.contentResolver.registerContentObserver(
                Settings.Secure.getUriFor(Settings.Secure.DEFAULT_INPUT_METHOD),
                false,
                observer,
            )
            context.contentResolver.registerContentObserver(
                Settings.Secure.getUriFor(Settings.Secure.ENABLED_INPUT_METHODS),
                false,
                observer,
            )
        }
        onDispose {
            runCatching { context.contentResolver.unregisterContentObserver(observer) }
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshSetupStatus()
                app.modelManager.refreshStates()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Box(modifier = Modifier.fillMaxSize()) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(34.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(Color.White)
                                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Image(
                                    painter = painterResource(id = R.drawable.ic_keyvoice_logo),
                                    contentDescription = "KeyVoice ロゴ",
                                    modifier = Modifier.size(24.dp),
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    text = "KeyVoice",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 19.sp,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Spacer(Modifier.width(8.dp))
                                Box(
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.primaryContainer)
                                        .padding(horizontal = 8.dp, vertical = 2.dp),
                                ) {
                                    Text(
                                        text = "Offline AI",
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                    ),
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp)
            }
        },
        bottomBar = {
            Column {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant, thickness = 1.dp)
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface,
                    tonalElevation = 0.dp,
                ) {
                    val navColors = NavigationBarItemDefaults.colors(
                        selectedIconColor = MaterialTheme.colorScheme.primary,
                        selectedTextColor = MaterialTheme.colorScheme.primary,
                        indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                        unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    NavigationBarItem(
                        selected = selectedTab == 0,
                        onClick = { selectedTab = 0 },
                        icon = { Icon(Icons.Rounded.Home, contentDescription = "ホーム") },
                        label = { Text("ホーム", fontWeight = if (selectedTab == 0) FontWeight.SemiBold else FontWeight.Normal) },
                        colors = navColors,
                    )
                    NavigationBarItem(
                        selected = selectedTab == 1,
                        onClick = { selectedTab = 1 },
                        icon = { Icon(Icons.Rounded.Memory, contentDescription = "AIモデル") },
                        label = { Text("AIモデル", fontWeight = if (selectedTab == 1) FontWeight.SemiBold else FontWeight.Normal) },
                        colors = navColors,
                    )
                    NavigationBarItem(
                        selected = selectedTab == 2,
                        onClick = { selectedTab = 2 },
                        icon = { Icon(Icons.Rounded.Settings, contentDescription = "設定") },
                        label = { Text("設定", fontWeight = if (selectedTab == 2) FontWeight.SemiBold else FontWeight.Normal) },
                        colors = navColors,
                    )
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
        ) {
            when (selectedTab) {
                0 -> HomeAndTestTab(
                    settings = settings,
                    imeEnabled = imeEnabled,
                    imeSelected = imeSelected,
                    micGranted = micGranted,
                    modelStates = modelStates,
                    zenzLoadError = app.llmEngine.zenzLastError,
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
                    zenzLoadError = app.llmEngine.zenzLastError,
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
                                ModelId.PARAKEET, ModelId.NEMOTRON, ModelId.MOONSHINE_BASE_JA, ModelId.TINYASR, ModelId.SILERO_VAD -> app.asrEngine.release()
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
                    onOpenFullSizeHeightAdjuster = {
                        showFullSizeHeightAdjuster = true
                    },
                )
            }
        }
    }

    if (showFullSizeHeightAdjuster) {
        FullSizeKeyboardHeightOverlay(
            currentPercent = settings.keyboardHeightPercent,
            onCommitPercent = { percent ->
                val clamped = KeyboardHeightLevel.clampPercent(percent)
                val nearestPreset = KeyboardHeightLevel.entries.minByOrNull { kotlin.math.abs(it.percent - clamped) }
                    ?: KeyboardHeightLevel.STANDARD
                scope.launch {
                    app.settingsRepository.update {
                        it.copy(
                            keyboardHeight = nearestPreset,
                            keyboardHeightPercent = clamped,
                        )
                    }
                }
            },
            onDismiss = { showFullSizeHeightAdjuster = false },
        )
    }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HomeAndTestTab(
    settings: KeyVoiceSettings,
    imeEnabled: Boolean,
    imeSelected: Boolean,
    micGranted: Boolean,
    modelStates: Map<ModelId, ModelDownloadState>,
    zenzLoadError: String?,
    onOpenImeSettings: () -> Unit,
    onShowImePicker: () -> Unit,
    onRequestMic: () -> Unit,
    onGoToModels: () -> Unit,
) {
    val extra = LocalAppExtraColors.current
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()
    val testFieldRequester = remember { BringIntoViewRequester() }
    val passwordFieldRequester = remember { BringIntoViewRequester() }

    var testText by remember { mutableStateOf("") }
    var passwordTestText by remember { mutableStateOf("") }
    val isInstalled: (ModelId) -> Boolean = { modelStates[it] is ModelDownloadState.Installed }
    val asrInstalled = ModelId.entries.any { it.isAsr && isInstalled(it) }
    val activePlan = settings.recognitionPlan(isInstalled)
    val completedSteps = listOf(imeEnabled, imeSelected, micGranted, asrInstalled).count { it }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(scrollState)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        BrandCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column {
                    Text(
                        text = "クイックセットアップ",
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = if (completedSteps == 4) "すべての準備が完了しています" else "4ステップで完全オフライン入力を開始",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (completedSteps == 4) extra.successBg else MaterialTheme.colorScheme.primaryContainer)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = "$completedSteps / 4",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (completedSteps == 4) extra.successFg else MaterialTheme.colorScheme.primary,
                    )
                }
            }

            LinearProgressIndicator(
                progress = { completedSteps / 4f },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(CircleShape),
                color = if (completedSteps == 4) extra.successFg else MaterialTheme.colorScheme.primary,
                trackColor = MaterialTheme.colorScheme.surfaceVariant,
            )

            SetupCheckRow(
                title = "キーボードとして有効化",
                done = imeEnabled,
                actionLabel = if (imeEnabled) "有効済み" else "設定を開く",
                onClick = onOpenImeSettings,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            SetupCheckRow(
                title = "入力方法に KeyVoice を選択",
                done = imeSelected,
                actionLabel = if (imeSelected) "選択中" else "切り替える",
                onClick = onShowImePicker,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            SetupCheckRow(
                title = "マイク権限を許可",
                done = micGranted,
                actionLabel = if (micGranted) "許可済み" else "許可する",
                onClick = onRequestMic,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            SetupCheckRow(
                title = "音声認識モデルを導入",
                done = asrInstalled,
                actionLabel = if (asrInstalled) "導入済み" else "モデル管理",
                onClick = onGoToModels,
            )
        }

        BrandCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "現在の AI 構成",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                )
                TextButton(onClick = onGoToModels) {
                    Text("管理・変更", fontSize = 13.sp)
                    Icon(Icons.Rounded.ChevronRight, contentDescription = null, modifier = Modifier.size(16.dp))
                }
            }

            SummaryRow(
                category = ModelCategory.ASR.title,
                value = activePlan?.let { plan ->
                    buildString {
                        append(plan.model.displayName)
                        if (plan.preview) append(" + 逐次表示")
                    }
                } ?: "未導入",
                active = activePlan != null,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            SummaryRow(
                category = "間の自動句点「。」",
                value = settings.pausePunctuation.label,
                active = settings.pausePunctuation != PausePunctuationMode.OFF,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            SummaryRow(
                category = ModelCategory.SPEECH_POLISH.title,
                value = settings.polish.label,
                active = settings.polish != PolishMode.RAW,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            SummaryRow(
                category = ModelCategory.KEYBOARD_AI.title,
                value = when {
                    !isInstalled(ModelId.ZENZ_V31_XSMALL) -> "未導入"
                    zenzLoadError != null -> "zenz v3.1（読込エラー）"
                    settings.enableZenzLlm -> "zenz v3.1（有効）"
                    else -> "zenz v3.1（オフ）"
                },
                active = isInstalled(ModelId.ZENZ_V31_XSMALL) && settings.enableZenzLlm && zenzLoadError == null,
            )
        }

        BrandCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(30.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Keyboard,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(17.dp),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Column {
                    Text("動作テストパッド", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text(
                        text = "通常変換・zenz AI候補・スワイプ・音声入力をすぐ試せます",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            OutlinedTextField(
                value = testText,
                onValueChange = { testText = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .bringIntoViewRequester(testFieldRequester)
                    .onFocusChanged { focusState ->
                        if (focusState.isFocused) {
                            scope.launch {
                                delay(280)
                                testFieldRequester.bringIntoView()
                            }
                        }
                    },
                label = { Text("日本語・英字・音声入力テスト") },
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                ),
                minLines = 3,
                maxLines = 5,
            )
            OutlinedTextField(
                value = passwordTestText,
                onValueChange = { passwordTestText = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .bringIntoViewRequester(passwordFieldRequester)
                    .onFocusChanged { focusState ->
                        if (focusState.isFocused) {
                            scope.launch {
                                delay(280)
                                passwordFieldRequester.bringIntoView()
                            }
                        }
                    },
                label = { Text("パスワード欄（AI・学習・スワイプ自動停止）") },
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = MaterialTheme.colorScheme.primary,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                ),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
            )
            if (testText.isNotEmpty() || passwordTestText.isNotEmpty()) {
                OutlinedButton(
                    onClick = {
                        testText = ""
                        passwordTestText = ""
                    },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.align(Alignment.End),
                ) {
                    Text("入力をクリア")
                }
            }
        }

        Spacer(Modifier.height(12.dp))
    }
}

private fun isKeyVoiceEnabled(context: Context): Boolean {
    val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
    return imm.enabledInputMethodList.any { it.packageName == context.packageName }
}

private fun isKeyVoiceSelected(context: Context): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        val info = runCatching { imm.currentInputMethodInfo }.getOrNull()
        if (info?.packageName == context.packageName) return true
    }
    val current = runCatching {
        Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
    }.getOrNull()
    return current?.substringBefore('/') == context.packageName
}
