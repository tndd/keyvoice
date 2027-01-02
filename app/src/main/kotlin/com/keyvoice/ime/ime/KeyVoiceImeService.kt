package com.keyvoice.ime.ime

import android.content.Intent
import android.content.res.Configuration
import android.inputmethodservice.InputMethodService
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.keyvoice.ai.asr.VoiceSessionController
import com.keyvoice.ai.asr.VoiceSessionState
import com.keyvoice.ime.KeyVoiceApp
import com.keyvoice.ime.MainActivity
import com.keyvoice.ime.data.KeyVoiceSettings
import com.keyvoice.ime.ime.ui.KeyVoiceImeRoot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * KeyVoice の Android InputMethodService 実装。
 * ComposeView を安定動作させるため Lifecycle / SavedState / ViewModelStore を管理する。
 */
class KeyVoiceImeService :
    InputMethodService(),
    LifecycleOwner,
    ViewModelStoreOwner,
    SavedStateRegistryOwner {

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateRegistryController = SavedStateRegistryController.create(this)
    private val store = ViewModelStore()
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val viewModelStore: ViewModelStore get() = store
    override val savedStateRegistry: SavedStateRegistry get() = savedStateRegistryController.savedStateRegistry

    private lateinit var app: KeyVoiceApp
    private lateinit var controller: ImeController
    private val history = EditorHistory()
    private var connection: EditorConnection? = null
    private var cursorUpdatesActive = false
    private val editor: EditorConnection?
        get() {
            val target = currentInputConnection ?: return null
            return connection?.takeIf { it.target === target } ?: EditorConnection(target).also {
                val previous = connection
                if (previous != null) {
                    previous.requestCursorUpdates(0)
                    history.detach()
                    previewCursor = null
                    anchor = null
                    if (cursorUpdatesActive) {
                        it.requestCursorUpdates(CURSOR_UPDATE_FLAGS)
                    }
                }
                connection = it
            }
        }
    private var changingConfiguration = false
    private var activeEditor: Pair<String?, Int>? = null
    private var historyEditor: Pair<String?, Int>? = null
    private var inputFinished = false
    private val clips = ClipHistory { android.os.SystemClock.elapsedRealtime() }
    private var expiry: kotlinx.coroutines.Job? = null

    private fun scheduleExpiry() {
        expiry?.cancel()
        expiry = serviceScope.launch {
            while (true) kotlinx.coroutines.delay(clips.nextChange() ?: break)
        }
    }
    private val clipboard by lazy { getSystemService(android.content.ClipboardManager::class.java) }
    private var dropReleaseHaptic = false
    private var previewCursor: Int? = null
    private val screenOnReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: Intent?) {
            clips.prune()
            scheduleExpiry()
        }
    }
    private var lastClipStamp = 0L
    private val clipListener = android.content.ClipboardManager.OnPrimaryClipChangedListener { captureClip() }

    /**
     * 現在のクリップを一度だけ履歴に取り込む。キーボードを閉じている間のコピーも対象にし、
     * プロセスが止まっていた分は表示を始める時に取り込む。
     */
    private fun captureClip() {
        if (voiceSettings.clipMinutes < 0 || isInputViewShown && controller.uiState.value.isPasswordField) return
        runCatching {
            val clip = clipboard.primaryClip ?: return
            val stamp = clip.description.timestamp
            if (stamp == lastClipStamp) return
            lastClipStamp = stamp
            if (clip.description.extras?.getBoolean("android.content.extra.IS_SENSITIVE") == true) return
            val text = clip.getItemAt(0).text?.toString() ?: return
            if (text.isBlank() || text.length > 4096) return
            clips.add(text, (System.currentTimeMillis() - stamp).coerceAtLeast(0))
            scheduleExpiry()
        }
    }
    private var voiceSettings = KeyVoiceSettings()
    private lateinit var edits: CorrectionSession
    private lateinit var voiceController: VoiceSessionController
    private lateinit var dictation: com.keyvoice.ai.asr.ContinuousDictation
    /** 打鍵中の未確定文があるため、まだ入力していない認識結果。入力する文と認識した文の組。 */
    private val pendingDictation = ArrayDeque<Pair<String, String>>()
    /** 読点を足している区切り。認識した順に入力する。 */
    private var punctuation: kotlinx.coroutines.Job? = null
    private var punctuating = 0
    private var dictationGeneration = 0
    /** 取り消した音声入力は、全文の整形案を作らない。 */
    private var dictationCancelled = false
    /** 話し終えて、残りの区切りを入力したら全文の整形案を作る。 */
    private var dictationEnded = false

    private fun flushDictation() {
        while (pendingDictation.isNotEmpty() && !controller.uiState.value.hasComposing &&
            controller.uiState.value.dictationChunk?.isPanelOpen != true
        ) {
            val (text, raw) = pendingDictation.removeFirst()
            controller.onDictationText(text, raw)
        }
        if (dictationEnded && punctuating == 0 && pendingDictation.isEmpty() && !controller.uiState.value.hasComposing) {
            dictationEnded = false
            controller.finishDictationSession()
        }
    }

    private fun receiveDictation(raw: String) {
        if (controller.uiState.value.isPasswordField) return
        val generation = dictationGeneration
        val previous = punctuation
        punctuating++
        punctuation = serviceScope.launch {
            previous?.join()
            val waiting = pendingDictation.joinToString("") { it.first }
            val text = app.autoCommas(raw, edits.context("", "").before + waiting)
            // 待つ間に取り消された分は入力しない。
            if (generation != dictationGeneration) return@launch
            punctuating--
            pendingDictation.addLast(text to raw)
            flushDictation()
        }
    }

    private fun toggleDictation() {
        if (dictation.isActive) return dictation.stop()
        if (controller.uiState.value.isPasswordField) return
        voiceController.cancelSession()
        edits.clear()
        dictationCancelled = false
        dictationEnded = false
        controller.startDictationSession()
        dictation.start(app::dictationModel)
    }

    private fun cancelDictation() {
        dictationCancelled = true
        dictationEnded = false
        dictation.cancel()
        dictationGeneration++
        punctuating = 0
        pendingDictation.clear()
    }

    private fun toast(message: String) =
        android.widget.Toast.makeText(this, message, android.widget.Toast.LENGTH_SHORT).show()
    private var hapticEnabled: Boolean = true
    private var isDarkTheme by mutableStateOf(false)

    override fun onCreate() {
        super.onCreate()
        savedStateRegistryController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)

        app = application as KeyVoiceApp
        androidx.core.content.ContextCompat.registerReceiver(
            this,
            screenOnReceiver,
            android.content.IntentFilter(Intent.ACTION_SCREEN_ON),
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        controller = ImeController(
            converter = app.converter,
            scope = serviceScope,
            englishSwipeDecoder = app.englishSwipeDecoder,
            japaneseSwipeDecoder = app.japaneseSwipeDecoder,
            zenzConvertCandidates = { reading, leftCtx ->
                app.llmEngine.convertWithZenzCandidates(reading, leftCtx, maxCandidates = 4)
            },
            typedGuesses = app::typedGuesses,
            convertContext = Dispatchers.Default,
            polishVoice = { raw ->
                app.polishVoiceOnDemand(raw, edits.context(raw, ""))
            },
            reconvertSelectionLlm = { selected, left, right ->
                app.reconvertSelectionWithLlm(selected, left, right)
            },
            onPersistHistory = {
                app.persistWords()
            },
            dictationVariants = { raw -> app.dictationVariants(raw, edits.context(raw, "")) },
            dictationGuesses = { raw -> app.speechGuesses(raw, edits.context(raw, "").before) },
            learnGuess = app::learnGuess,
            rewriteDictation = { text ->
                try {
                    app.rewriteDictation(text, edits.context(text, ""))
                } finally {
                    // 整形モデルを読み込んだので、省メモリ設定に合わせて解放を予約し直す。
                    if (!dictation.isActive && voiceController.state.value is VoiceSessionState.Idle) {
                        voiceController.resetToIdle()
                    }
                }
            },
            dictationSuspects = { text ->
                app.dictationSuspects(text, edits.context(text, "").before).map { it.first }
            },
        )
        controller.editorBridge = InputConnectionBridge(
            history = history,
            editor = { editor },
            editorInfo = { currentInputEditorInfo },
            isPassword = { controller.uiState.value.isPasswordField },
            anchor = { anchor },
            clearAnchor = { anchor = null },
            showMessage = ::toast,
        )

        edits = CorrectionSession(controller, app.converter, serviceScope,
            app::reconvertSelectionWithLlm, app::editByVoice, app::persistWords, app::chooseCandidate)
        clipboard.addPrimaryClipChangedListener(clipListener)
        voiceController = app.voiceController(autoPolishByDefault = false, context = edits::context) { raw, chosen ->
            if (controller.uiState.value.allowLearning) app.learnGuess(raw, chosen, undo = false)
        }
        edits.record = {
            cancelDictation()
            voiceController.startListening()
        }
        dictation = app.dictation(
            onActive = controller::setDictating,
            onText = ::receiveDictation,
            onMessage = ::toast,
            // 認識器は通常の音声入力と同じ保持時間で解放する。
            onFinished = {
                voiceController.resetToIdle()
                if (!dictation.isActive && !dictationCancelled) {
                    dictationEnded = true
                    flushDictation()
                }
            },
        )
        serviceScope.launch {
            val main = android.os.Handler(mainLooper)
            // 打鍵中と候補一覧を開いている間は待たせる。
            controller.uiState.map { it.hasComposing || it.dictationChunk?.isPanelOpen == true }
                .distinctUntilChanged().collect { waiting ->
                    // 確定した本文が入力欄へ届いてから、後ろに続けて入れる。
                    if (!waiting) main.post(::flushDictation)
                }
        }

        serviceScope.launch {
            var lastClipMinutes: Int? = null
            app.settingsRepository.settingsFlow.collect { settings ->
                if (lastClipMinutes != settings.clipMinutes) {
                    lastClipMinutes = settings.clipMinutes
                    clips.configure(settings.clipMinutes)
                    scheduleExpiry()
                }
                voiceSettings = settings
                refreshCapabilitiesAndScreen()
                hapticEnabled = settings.hapticFeedback
                controller.applySettings(settings)
                voiceController.setMemoryPolicy(settings.memoryPolicy)
            }
        }

        // バックグラウンドでのモデル導入・削除もキーボードへ即反映
        serviceScope.launch {
            app.modelManager.states.collect {
                refreshCapabilitiesAndScreen()
            }
        }

        serviceScope.launch {
            voiceController.state.collect { voiceState ->
                if (voiceState is VoiceSessionState.Ready) {
                    performHaptic()
                    if (edits.action != null) {
                        edits.receive(voiceState.rawText)
                        voiceController.resetToIdle()
                        return@collect
                    }
                    val target = currentInputConnection
                    val spoken = if (voiceState.wasPolished) voiceState.rawText
                    else app.autoCommas(voiceState.rawText, edits.context("", "").before)
                    // 読点を足す間に入力欄が変わった場合は、別の欄へ入れないように捨てる。
                    if (currentInputConnection !== target) return@collect
                    controller.onVoiceInstantCommitted(
                        rawText = spoken,
                        polishedText = voiceState.polishedText.takeUnless { it == voiceState.rawText },
                        alreadyPolished = voiceState.wasPolished,
                        statusMessage = voiceState.status,
                    )
                    edits.openVoice(
                        if (voiceState.wasPolished) voiceState.polishedText else spoken,
                        voiceState.alternative,
                    )
                    // 読点を足す間に次の録音が始まっていたら、その状態は変えない。
                    if (voiceController.state.value === voiceState) voiceController.resetToIdle()
                } else {
                    controller.updateVoiceState(voiceState)
                }
            }
        }
    }

    override fun onCreateInputView(): View {
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)

        window?.window?.decorView?.let { decor ->
            decor.setViewTreeLifecycleOwner(this)
            decor.setViewTreeViewModelStoreOwner(this)
            decor.setViewTreeSavedStateRegistryOwner(this)
        }

        refreshCapabilitiesAndScreen()

        val keyAreas = com.keyvoice.ime.ime.ui.KeyAreas()
        val keyboard = ComposeView(this).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnLifecycleDestroyed(this@KeyVoiceImeService))
            setContent {
                val state by controller.uiState.collectAsState()
                val options = com.keyvoice.ime.ime.ui.GestureOptions(
                    state.dialDiameter, state.dialOpacity, state.dialDistance, state.flickDistanceDp, state.haptics, state.guideDelayMs, state.repeatDelayMs,
                    previewDelete = ::previewRangeDeletion,
                    deleteRange = ::commitRangeDeletion,
                    repeatDelete = { if (!edits.backspace()) controller.onBackspace(ordinary = true) },
                    afterTick = { dropReleaseHaptic = true },
                )
                androidx.compose.runtime.CompositionLocalProvider(
                    com.keyvoice.ime.ime.ui.LocalGestures provides options,
                    com.keyvoice.ime.ime.ui.LocalKeyAreas provides keyAreas,
                    com.keyvoice.ime.ime.ui.LocalDictationLevels provides dictation.levels,
                ) {
                    KeyVoiceImeRoot(
                        clips = clips.items,
                        clearClips = { clips.clear() },
                        pruneClips = {
                            clips.prune()
                            scheduleExpiry()
                        },
                        paste = { text ->
                            if (clips.contains(text)) {
                                clips.dismissQuick()
                                controller.paste(text)
                            }
                        },
                        quickClip = clips.quick,
                        dismissQuick = { clips.dismissQuick() },
                        removeClip = { clips.remove(it) },
                        insertEmoji = { performHaptic(); controller.paste(it) },
                        toggleClips = {
                            serviceScope.launch {
                                (application as com.keyvoice.ime.KeyVoiceApp).settingsRepository.update {
                                    it.copy(clipMinutes = if (it.clipMinutes >= 0) -1 else 60)
                                }
                            }
                        },
                        undo = controller::undo,
                        redo = controller::redo,
                        state = state,
                        edits = edits,
                        darkTheme = isDarkTheme,
                        onFlickChar = { ch ->
                            performHaptic()
                            if (!edits.filterInput(ch)) {
                                edits.clear()
                                controller.onFlickChar(ch)
                            }
                        },
                        onJapaneseSwipe = { path, centers ->
                            performHaptic()
                            edits.clear()
                            controller.onJapaneseSwipe(path, centers)
                        },
                        onCycleModifier = {
                            performHaptic()
                            if (!edits.cycleModifier()) controller.onCycleModifier()
                        },
                        onQwertyChar = { ch ->
                            performHaptic()
                            if (!edits.filterInput(ch)) {
                                edits.clear()
                                controller.onQwertyChar(ch)
                            }
                        },
                        onEnglishSwipe = { path, centers ->
                            performHaptic()
                            edits.clear()
                            controller.onEnglishSwipe(path, centers)
                        },
                        onDirectText = { text ->
                            performHaptic()
                            edits.clear()
                            controller.onDirectText(text)
                        },
                        onBackspace = {
                            performHaptic()
                            if (!edits.backspace()) {
                                edits.clear()
                                controller.onBackspace()
                            }
                        },
                        onMoveCursor = { delta, vertical ->
                            performHaptic()
                            edits.clear()
                            controller.onMoveCursor(delta, vertical)
                        },
                        onSpace = {
                            performHaptic()
                            edits.clear()
                            controller.onSpace()
                        },
                        onEnter = {
                            performHaptic()
                            edits.clear()
                            controller.onEnter()
                        },
                        onShift = {
                            performHaptic()
                            controller.toggleShift()
                        },
                        onSelectCandidate = { cand ->
                            performHaptic()
                            edits.clear()
                            controller.onSelectCandidate(cand)
                        },
                        onSelectReconvertCandidate = { cand ->
                            performHaptic()
                            edits.clear()
                            controller.onSelectReconvertCandidate(cand)
                        },
                        onTriggerSelectionLlmReconvert = {
                            performHaptic()
                            controller.triggerSelectionLlmReconvert()
                        },
                        onUndoSelectionReconvert = {
                            performHaptic()
                            controller.undoLastSelectionReconvert()
                        },
                        onDismissSelectionReconvert = {
                            controller.clearSelectionReconvert()
                        },
                        onRevertLiveToHiragana = {
                            performHaptic()
                            controller.revertLiveToHiragana()
                        },
                        onSwitchLayout = { layout ->
                            performHaptic()
                            controller.setLayoutMode(layout)
                        },
                        onCycleLayout = {
                            performHaptic()
                            controller.cycleLayoutMode()
                        },
                        onConvertDictation = {
                            performHaptic()
                            controller.convertDictationChunk()
                        },
                        onChooseDictation = {
                            performHaptic()
                            controller.chooseDictationVariant(it)
                        },
                        onCloseDictationVariants = controller::closeDictationVariants,
                        onOpenRewrite = {
                            performHaptic()
                            controller.openRewrite()
                        },
                        onChooseRewrite = controller::chooseRewrite,
                        onDismissDictation = controller::dismissDictationChunk,
                        onToggleDictation = {
                            performHaptic()
                            toggleDictation()
                        },
                        onToggleVoiceMode = {
                            if (state.isPasswordField) return@KeyVoiceImeRoot
                            cancelDictation()
                            performHaptic()
                            val next = if (state.inputMode == InputMode.VOICE) InputMode.KEYBOARD else InputMode.VOICE
                            controller.setInputMode(next)
                            if (next == InputMode.VOICE) {
                                refreshCapabilitiesAndScreen()
                                if (controller.uiState.value.asrReady) {
                                    voiceController.startListening()
                                } else {
                                    voiceController.resetToIdle()
                                }
                            } else {
                                edits.cancelRecording()
                                voiceController.cancelSession()
                            }
                        },
                        onStartVoice = {
                            if (state.isPasswordField) return@KeyVoiceImeRoot
                            performHaptic()
                            refreshCapabilitiesAndScreen()
                            voiceController.startListening()
                        },
                        onStopVoice = {
                            performHaptic()
                            voiceController.stopListening(withPolish = false)
                        },
                        onReviewVoice = if (edits.action == null) voiceController::reviewRecording else null,
                        onStopVoiceAndPolish = {
                            performHaptic()
                            voiceController.stopListening(withPolish = edits.action == null)
                        },
                        onCancelVoice = {
                            performHaptic()
                            edits.cancelRecording()
                            voiceController.cancelSession()
                        },
                        onTogglePolishLastVoice = {
                            performHaptic()
                            edits.clear()
                            controller.togglePolishLastVoiceInsert()
                        },
                        onDismissLastVoice = {
                            edits.clear()
                            controller.dismissLastVoiceInsert()
                        },
                        onSwitchToNextIme = {
                            performHaptic()
                            switchToNextImeSafe()
                        },
                        onOpenSettings = { openApp(MainActivity.TAB_SETTINGS) },
                        onOpenModels = { openApp(MainActivity.TAB_MODELS) },
                        panelBack = panelBack,
                        onUpdateKeyboardHeightPercent = { percent ->
                            val clamped = com.keyvoice.ime.data.KeyboardHeightLevel.clampPercent(percent)
                            val nearestPreset = com.keyvoice.ime.data.KeyboardHeightLevel.entries
                                .minByOrNull { kotlin.math.abs(it.percent - clamped) }
                                ?: com.keyvoice.ime.data.KeyboardHeightLevel.STANDARD
                            serviceScope.launch {
                                app.settingsRepository.update {
                                    it.copy(
                                        keyboardHeight = nearestPreset,
                                        keyboardHeightPercent = clamped,
                                    )
                                }
                            }
                        },
                    )
                }
            }
        }
        return com.keyvoice.ime.ime.ui.SingleTouchLayout(this, keyAreas).apply { addView(keyboard) }
    }

    private val panelBack = com.keyvoice.ime.ime.ui.PanelBack()
    private var backClosedPanel = false

    /** 開いているパネルがあれば、戻る操作ではそれだけを閉じる。 */
    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent?): Boolean {
        if (keyCode == android.view.KeyEvent.KEYCODE_BACK) {
            val close = panelBack.close?.takeIf { isInputViewShown }
            backClosedPanel = close != null
            if (close != null) {
                close()
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: android.view.KeyEvent?): Boolean {
        if (keyCode == android.view.KeyEvent.KEYCODE_BACK && backClosedPanel) {
            backClosedPanel = false
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    /** アプリが既に開いていても、指定したタブを表示する。 */
    private fun openApp(tab: Int) {
        startActivity(Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(MainActivity.EXTRA_TAB, tab))
    }

    private var anchor: android.view.inputmethod.CursorAnchorInfo? = null

    override fun onUpdateCursorAnchorInfo(info: android.view.inputmethod.CursorAnchorInfo?) {
        anchor = info?.takeIf { !controller.uiState.value.isPasswordField }
    }

    override fun onWindowHidden() {
        cancelDictation()
        super.onWindowHidden()
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        captureClip()
        clips.prune()
        scheduleExpiry()
        refreshCapabilitiesAndScreen()
        controller.setEnterKey(enterKey(info?.imeOptions ?: 0))

        val inputType = info?.inputType ?: 0
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        val inputClass = inputType and InputType.TYPE_MASK_CLASS

        val isPassword = (inputClass == InputType.TYPE_CLASS_TEXT && (variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
            variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)) ||
            (inputClass == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)

        val isNumericOnly = inputClass == InputType.TYPE_CLASS_NUMBER ||
            inputClass == InputType.TYPE_CLASS_PHONE

        val isEmail = inputClass == InputType.TYPE_CLASS_TEXT && (variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
            variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS)
        val isAscii = isEmail || (info?.imeOptions ?: 0) and EditorInfo.IME_FLAG_FORCE_ASCII != 0

        anchor = null
        cursorUpdatesActive = !isPassword && !isNumericOnly
        val previous = connection
        val ic = editor
        if (cursorUpdatesActive) {
            if (previous == null || previous === ic) {
                ic?.requestCursorUpdates(CURSOR_UPDATE_FLAGS)
            }
        } else {
            ic?.requestCursorUpdates(0)
        }
        val editorKey = info?.let { it.packageName to it.fieldId }
        val sameEditor = editorKey != null && activeEditor == editorKey
        activeEditor = editorKey
        if (!sameEditor || isPassword) cancelDictation()
        if ((changingConfiguration || restarting) && sameEditor && !isPassword && !isNumericOnly &&
            controller.uiState.value.hasComposing && restoreComposition()) return

        edits.clear()
        voiceController.cancelSession()
        // キーボードの開閉や入力欄の再開では履歴を残し、別の入力欄へ移ったら捨てる。
        if (isPassword || editorKey == null || editorKey != historyEditor || inputFinished && !restarting) history.reset()
        else history.detach()
        historyEditor = editorKey
        inputFinished = false
        controller.onStartInput(
            allowLearning = (info?.imeOptions ?: 0) and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING == 0,
            isPassword = isPassword,
            isNumericOrAscii = isNumericOnly || isAscii,
            isNumericOnly = isNumericOnly,
        )
    }

    private fun restoreComposition(): Boolean {
        val ic = editor ?: return false
        val (text, offset) = controller.composingRegion()
        val snapshot = ic.snapshot(offset, text.length - offset) ?: return false
        val cursor = snapshot.cursor
        val start = cursor - offset
        if (start < 0 || text.isEmpty() || snapshot.before(offset) != text.take(offset) ||
            snapshot.after(text.length - offset) != text.drop(offset)) return false
        if (!ic.setComposingRegion(start, start + text.length)) return false
        history.composingStart = start
        history.expected = cursor
        return true
    }

    // 横画面でも全画面の入力欄に切り替えず、アプリの画面を見せたまま入力する。
    override fun onEvaluateFullscreenMode() = false

    override fun onFinishInput() {
        super.onFinishInput()
        inputFinished = true
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        connection?.requestCursorUpdates(0)
        cursorUpdatesActive = false
        anchor = null
        previewCursor = null
        connection = null
        if (finishingInput && !changingConfiguration) {
            activeEditor = null
            controller.discardComposition()
        }
        history.detach()
        controller.invalidateRecent()
        edits.clear()
        controller.dismissLastVoiceInsert()
        voiceController.cancelSession()
        controller.clearSelectionReconvert()
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int,
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        val ic = editor ?: return
        if (controller.uiState.value.isPasswordField) return
        val expected = history.expected
        val range = newSelStart >= 0 && newSelEnd >= 0 && newSelStart != newSelEnd
        val checkCursor = expected != null && (newSelStart != newSelEnd || newSelEnd != expected)
        val update = if (range) ic.selectionUpdate(checkCursor) else null
        // 範囲選択時の null は有効な判定結果。再取得すると通知と異なる時点を読み得る。
        val cursor = when {
            !checkCursor -> expected
            update != null -> update.cursor
            else -> ic.cursor()
        }
        // 未確定文の中をタップした。カーソルの移った先の文節を直せるようにする。
        if (cursor != null && cursor != expected && !range && controller.uiState.value.hasComposing &&
            candidatesStart >= 0 && cursor in candidatesStart..candidatesEnd) {
            controller.onTapComposing(cursor - candidatesStart)
            return
        }
        if (cursor != expected) {
            controller.invalidateRecent()
            history.expected = null
            if (!changingConfiguration && controller.uiState.value.hasComposing && candidatesStart < 0) {
                history.detach()
                controller.discardComposition()
            }
        }
        val selection = update?.selection
        if (selection != null && selection.selected.isNotBlank()) {
            controller.onEditorSelectionChanged(selection.selected, selection.before, selection.after)
        } else {
            controller.onEditorSelectionChanged("", "", "")
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        changingConfiguration = true
        try {
            super.onConfigurationChanged(newConfig)
        } finally {
            changingConfiguration = false
        }
        isDarkTheme = isSystemDark(newConfig)
        controller.updateScreenWidth(newConfig.screenWidthDp >= 600)
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(screenOnReceiver) }
        clipboard.removePrimaryClipChangedListener(clipListener)
        clips.clear()
        voiceController.close()
        dictation.close()
        serviceScope.cancel()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        store.clear()
        super.onDestroy()
    }

    private fun refreshCapabilitiesAndScreen() {
        isDarkTheme = isSystemDark(resources.configuration)
        controller.updateScreenWidth(resources.configuration.screenWidthDp >= 600)
        val plan = voiceSettings.recognitionPlan(app.modelManager::isInstalled)
        controller.updateCapabilities(
            asrReady = plan != null,
            zenzReady = app.llmEngine.isZenzAvailable(),
            asrModelName = plan?.model?.displayName.orEmpty(),
        )
    }

    private fun isSystemDark(config: Configuration): Boolean =
        (config.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private fun switchToNextImeSafe() {
        runCatching { switchToNextInputMethod(false) }
    }

    private fun previewRangeDeletion(count: Int): String {
        val state = controller.uiState.value
        val ic = editor
        if (state.isPasswordField || ic == null) {
            previewCursor = null
            return ""
        }
        val snap = if (state.hasComposing) ic.snapshot(0, 0) else ic.snapshot(1024, 0)
        previewCursor = snap?.cursor
        if (snap == null) return ""
        return if (state.hasComposing) {
            controller.previewDelete(count, unselected = true)
        } else {
            controller.previewDelete(count, preceding = snap.before(1024), unselected = true)
        }
    }

    private fun commitRangeDeletion(text: String) {
        val expectedCursor = previewCursor
        previewCursor = null
        val state = controller.uiState.value
        val ic = editor ?: return
        if (expectedCursor == null || text.isEmpty() || state.isPasswordField) return
        if (state.hasComposing) {
            val snap = ic.snapshot(0, 0) ?: return
            if (snap.cursor != expectedCursor) return
            edits.clear()
            controller.deleteRange(text, unselected = true)
            return
        }
        val snap = ic.snapshot(text.length + 24, 0) ?: return
        if (snap.cursor != expectedCursor) return
        edits.clear()
        controller.deleteRange(
            text = text,
            preceding = snap.before(text.length),
            unselected = true,
            replaceCommitted = { len -> history.apply(ic, len, "", snapshot = snap) },
        )
    }

    private fun performHaptic() {
        if (dropReleaseHaptic) {
            dropReleaseHaptic = false
            return
        }
        if (hapticEnabled) window.window?.decorView?.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
    }

    companion object {
        private const val CURSOR_UPDATE_FLAGS =
            android.view.inputmethod.InputConnection.CURSOR_UPDATE_MONITOR or
                android.view.inputmethod.InputConnection.CURSOR_UPDATE_IMMEDIATE
    }
}
