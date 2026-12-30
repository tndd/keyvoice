package com.keyvoice.ime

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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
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
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import kotlinx.coroutines.delay
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.keyvoice.ai.asr.MemoryPolicy
import com.keyvoice.ai.asr.PausePunctuationMode
import com.keyvoice.ai.model.ModelCategory
import com.keyvoice.ai.model.ModelDownloadState
import com.keyvoice.ai.model.ModelId
import com.keyvoice.ime.data.KeyVoiceSettings
import com.keyvoice.ime.data.KeyboardHeightLevel
import com.keyvoice.ime.data.KeyboardLayoutMode
import com.keyvoice.ime.data.PolishMode
import com.keyvoice.ime.data.WideLayoutMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * アイコンの白基調＋ロイヤルブルー（#2E66E6）＋ソフトラベンダー（#7B78F2）に統一したライトテーマ。
 */
private val KeyVoiceBrandLightScheme = lightColorScheme(
    primary = Color(0xFF2E66E6),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE8F0FF),
    onPrimaryContainer = Color(0xFF1542B5),
    secondary = Color(0xFF7B78F2),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFEFEFFE),
    onSecondaryContainer = Color(0xFF4744B8),
    tertiary = Color(0xFF16A34A),
    background = Color(0xFFF6F8FC),
    onBackground = Color(0xFF0F172A),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFEEF2FA),
    onSurfaceVariant = Color(0xFF52627A),
    outline = Color(0xFFCBD6EA),
    outlineVariant = Color(0xFFE3EAF6),
    error = Color(0xFFDC2626),
    onError = Color(0xFFFFFFFF),
)

/**
 * やや灰色っぽい黒（チャコールグレー）＋同じロイヤルブルー＆ラベンダー差し色のダークテーマ。
 */
private val KeyVoiceBrandDarkScheme = darkColorScheme(
    primary = Color(0xFF527EF9),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF233359),
    onPrimaryContainer = Color(0xFFD6E3FF),
    secondary = Color(0xFFA8A5F8),
    onSecondary = Color(0xFF181A1F),
    secondaryContainer = Color(0xFF2C2B4A),
    onSecondaryContainer = Color(0xFFE3E2FF),
    tertiary = Color(0xFF22C55E),
    background = Color(0xFF16181C),
    onBackground = Color(0xFFF1F3F7),
    surface = Color(0xFF202328),
    onSurface = Color(0xFFF1F3F7),
    surfaceVariant = Color(0xFF2A2E35),
    onSurfaceVariant = Color(0xFFA0A7B4),
    outline = Color(0xFF454B57),
    outlineVariant = Color(0xFF323741),
    error = Color(0xFFF87171),
    onError = Color(0xFF16181C),
)

@Immutable
private data class AppExtraColors(
    val successBg: Color,
    val successFg: Color,
    val neutralPillBg: Color,
    val warningCardBg: Color,
    val warningBorder: Color,
    val warningTitle: Color,
    val warningText: Color,
)

private val LightExtraColors = AppExtraColors(
    successBg = Color(0xFFE8F8EE),
    successFg = Color(0xFF15803D),
    neutralPillBg = Color(0xFFEEF2FA),
    warningCardBg = Color(0xFFFFF8EB),
    warningBorder = Color(0xFFF3D49A),
    warningTitle = Color(0xFF92400E),
    warningText = Color(0xFF78350F),
)

private val DarkExtraColors = AppExtraColors(
    successBg = Color(0xFF1B3325),
    successFg = Color(0xFF6EE7B7),
    neutralPillBg = Color(0xFF2A2E35),
    warningCardBg = Color(0xFF2F2414),
    warningBorder = Color(0xFF6B4F1D),
    warningTitle = Color(0xFFFDE68A),
    warningText = Color(0xFFFCD34D),
)

private val LocalAppExtraColors = staticCompositionLocalOf { LightExtraColors }

class MainActivity : ComponentActivity() {
    private val windowFocusTick = MutableStateFlow(0)

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            windowFocusTick.value++
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as KeyVoiceApp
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
            CompositionLocalProvider(LocalAppExtraColors provides extraColors) {
                MaterialTheme(colorScheme = colorScheme) {
                    KeyVoiceMainScreen(app = app, focusTick = focusTick)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun KeyVoiceMainScreen(app: KeyVoiceApp, focusTick: Int) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current

    var selectedTab by remember { mutableIntStateOf(0) }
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
                            Column {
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HomeAndTestTab(
    settings: KeyVoiceSettings,
    imeEnabled: Boolean,
    imeSelected: Boolean,
    micGranted: Boolean,
    modelStates: Map<ModelId, ModelDownloadState>,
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
        // セットアップ進捗カード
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

        // 現在の構成サマリ（区分別に一目で把握）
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
                value = if (isInstalled(ModelId.ZENZ_V31_XSMALL)) {
                    if (settings.enableZenzLlm) "zenz v3.1（有効）" else "zenz v3.1（オフ）"
                } else {
                    "未導入"
                },
                active = isInstalled(ModelId.ZENZ_V31_XSMALL) && settings.enableZenzLlm,
            )
        }

        // インアプリ動作テストパッド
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
                        text = "フリック表示・長押し連続削除・英字スワイプ・ライブ変換・音声入力をすぐ試せます",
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

@OptIn(ExperimentalLayoutApi::class)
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
                            imageVector = Icons.Rounded.Mic,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    Column {
                        Text("音声入力の構成", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text(
                            "選択した構成は次の録音からすぐ反映されます",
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

                if (plan != null && plan.model != ModelId.NEMOTRON && installed(ModelId.NEMOTRON)) {
                    SwitchRow(
                        title = "Nemotron でリアルタイム途中表示",
                        subtitle = "録音中は Nemotron で逐次表示し、停止時に ${plan.model.displayName} で確定（2モデル分のメモリを使用）",
                        checked = plan.preview,
                        onCheckedChange = { value -> onUpdate { it.copy(preview = value) } },
                    )
                }
                if (plan != null && plan.model != ModelId.NEMOTRON && installed(ModelId.SILERO_VAD)) {
                    SwitchRow(
                        title = "Silero VAD で発話区間を検出",
                        subtitle = "環境音による誤認識を抑制。短い語が抜ける場合はオフにして比較できます",
                        checked = plan.useVad,
                        onCheckedChange = { value -> onUpdate { it.copy(useVad = value) } },
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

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

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                // 3. 認識後のテキスト整形
                SubsectionLabel("認識後のテキスト整形（句読点・フィラー）")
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
                Text(
                    text = "ルールは余分な空白・フィラーを整理。LFM / Qwen は文法制約付きで原文を保ったまま「、」「。」を補完します。",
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
            val modelsInCategory = ModelId.entries.filter { it.category == category }
            val installedCount = modelsInCategory.count { installed(it) }
            val categoryIcon = when (category) {
                ModelCategory.ASR -> Icons.Rounded.Mic
                ModelCategory.VOICE_ASSIST -> Icons.Rounded.GraphicEq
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
                    ModelCard(
                        model = model,
                        state = state,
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
    accentColor: Color,
    onDownload: () -> Unit,
    onImport: (android.net.Uri) -> Unit,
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
                        IconButton(onClick = onDelete) {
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
    onImport: (android.net.Uri) -> Unit,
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

@OptIn(ExperimentalLayoutApi::class)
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
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        // 1. キーボード入力
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader(
                icon = Icons.Rounded.Keyboard,
                title = "キーボード入力",
                subtitle = "変換・スワイプ・学習の動作を設定",
                accentColor = MaterialTheme.colorScheme.primary,
            )
            BrandCard {
                SwitchRow(
                    title = "ライブ変換（macOS 風リアルタイム変換）",
                    subtitle = "打鍵しながら自動で漢字仮名交じり文へ変換。LIVEチップから即ひらがな戻し可能",
                    checked = settings.enableLiveConversion,
                    onCheckedChange = { v -> onUpdate { it.copy(enableLiveConversion = v) } },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SwitchRow(
                    title = "12キー日本語スワイプ入力",
                    subtitle = "3キー以上を連続でなぞって単語を一括入力（通常の5方向フリックと併用可能）",
                    checked = settings.enableJapaneseSwipe,
                    onCheckedChange = { v -> onUpdate { it.copy(enableJapaneseSwipe = v) } },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SwitchRow(
                    title = "英字スワイプ入力（英語 QWERTY 限定）",
                    subtitle = "ABC モードでキー上をなぞって英単語を連続入力・候補バーから差し替え可能",
                    checked = settings.enableEnglishSwipe,
                    onCheckedChange = { v -> onUpdate { it.copy(enableEnglishSwipe = v) } },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SwitchRow(
                    title = "曖昧入力・Typo 候補を表示（曖）",
                    subtitle = "フリック誤爆・濁点抜け・文字転置・ローマ字 Typo を従来候補と併用",
                    checked = settings.enableFuzzyTyping,
                    onCheckedChange = { v -> onUpdate { it.copy(enableFuzzyTyping = v) } },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SwitchRow(
                    title = "ローカル LLM かな漢字変換（zenz）",
                    subtitle = "直前の文脈を踏まえた変換候補を非同期で追加（AIバッジ）",
                    checked = settings.enableZenzLlm,
                    onCheckedChange = { v -> onUpdate { it.copy(enableZenzLlm = v) } },
                )
            }
        }

        // 2. 音声入力
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader(
                icon = Icons.Rounded.Mic,
                title = "音声入力",
                subtitle = "起動動作とリアルタイム句点ルールを設定",
                accentColor = MaterialTheme.colorScheme.primary,
            )
            BrandCard {
                SwitchRow(
                    title = "音声入力モードを優先起動",
                    subtitle = "キーボードを開いたときに最初からローカル音声パネルを表示",
                    checked = settings.startInVoiceMode,
                    onCheckedChange = { v -> onUpdate { it.copy(startInVoiceMode = v) } },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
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
                    text = settings.pausePunctuation.description,
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        // 3. レイアウト・外観・操作感
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader(
                icon = Icons.Rounded.Tune,
                title = "レイアウト・操作感",
                subtitle = "キーボード外観は端末のライト／ダーク設定に自動追従します",
                accentColor = MaterialTheme.colorScheme.secondary,
            )
            BrandCard {
                SwitchRow(
                    title = "キー触覚フィードバック",
                    subtitle = "打鍵・スワイプ・フリック確定時に軽いバイブレーションを返す",
                    checked = settings.hapticFeedback,
                    onCheckedChange = { v -> onUpdate { it.copy(hapticFeedback = v) } },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SubsectionLabel("キーボードの縦幅（高さ）")
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    KeyboardHeightLevel.entries.forEach { level ->
                        ChoiceChipPill(
                            label = "${level.label} (${level.percent}%)",
                            selected = settings.keyboardHeight == level,
                            onClick = { onUpdate { it.copy(keyboardHeight = level) } },
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SubsectionLabel("デフォルトキーボード配列")
                listOf(
                    KeyboardLayoutMode.FLICK_12KEY,
                    KeyboardLayoutMode.QWERTY_EN,
                    KeyboardLayoutMode.QWERTY_JP,
                ).forEach { layout ->
                    RadioOptionRow(
                        title = layout.label,
                        subtitle = null,
                        selected = settings.defaultLayout == layout,
                        onClick = { onUpdate { it.copy(defaultLayout = layout) } },
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SubsectionLabel("ワイド画面レイアウト（Z Fold 等 >= 600dp）")
                WideLayoutMode.entries.forEach { mode ->
                    RadioOptionRow(
                        title = mode.label,
                        subtitle = mode.description,
                        selected = settings.wideLayout == mode,
                        onClick = { onUpdate { it.copy(wideLayout = mode) } },
                    )
                }
            }
        }

        // 4. パフォーマンス・メモリ
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionHeader(
                icon = Icons.Rounded.Memory,
                title = "パフォーマンス・メモリ",
                subtitle = "音声モデルの常駐時間とメモリ解放タイミングを調整",
                accentColor = MaterialTheme.colorScheme.secondary,
            )
            BrandCard {
                MemoryPolicy.entries.forEach { policy ->
                    RadioOptionRow(
                        title = policy.label,
                        subtitle = null,
                        selected = settings.memoryPolicy == policy,
                        onClick = { onUpdate { it.copy(memoryPolicy = policy) } },
                    )
                }
            }
        }
    }
}

@Composable
private fun BrandCard(
    content: @Composable () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shape = RoundedCornerShape(18.dp),
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            content()
        }
    }
}

@Composable
private fun SectionHeader(
    icon: ImageVector,
    title: String,
    subtitle: String,
    accentColor: Color,
    trailingBadge: String? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(accentColor.copy(alpha = 0.12f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = accentColor,
                    modifier = Modifier.size(16.dp),
                )
            }
            Column {
                Text(
                    text = title,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = subtitle,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (trailingBadge != null) {
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(horizontal = 9.dp, vertical = 3.dp),
            ) {
                Text(
                    text = trailingBadge,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SubsectionLabel(text: String) {
    Text(
        text = text,
        fontSize = 13.sp,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
    )
}

@Composable
private fun SelectableOptionTile(
    title: String,
    badge: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(onClick = onClick),
        shape = shape,
        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
        border = BorderStroke(
            width = if (selected) 1.25.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = selected, onClick = null)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = title,
                    fontSize = 14.sp,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            ) {
                Text(
                    text = badge,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ChoiceChipPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val shape = RoundedCornerShape(10.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
            .border(
                width = 1.dp,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                shape = shape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 7.dp),
    ) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun SummaryRow(
    category: String,
    value: String,
    active: Boolean,
) {
    val extra = LocalAppExtraColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = category,
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Box(
            modifier = Modifier
                .clip(CircleShape)
                .background(if (active) MaterialTheme.colorScheme.primaryContainer else extra.neutralPillBg)
                .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Text(
                text = value,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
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
    val extra = LocalAppExtraColors.current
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
                tint = if (done) extra.successFg else MaterialTheme.colorScheme.outline,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = title,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        Spacer(Modifier.width(8.dp))
        if (done) {
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(extra.successBg)
                    .clickable(onClick = onClick)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
                Text(actionLabel, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = extra.successFg)
            }
        } else {
            FilledTonalButton(
                onClick = onClick,
                shape = RoundedCornerShape(10.dp),
            ) {
                Text(actionLabel, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun RadioOptionRow(
    title: String,
    subtitle: String?,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(8.dp))
        Column {
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = MaterialTheme.colorScheme.onSurface,
            )
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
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
            Text(
                text = title,
                fontSize = 14.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = subtitle,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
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
