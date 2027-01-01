package com.keyvoice.ime.ime

import android.content.Intent
import android.content.res.Configuration
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.text.InputType
import android.view.KeyEvent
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
    /** 打鍵中の未確定文があるため、まだ入力していない認識結果。 */
    private val pendingDictation = ArrayDeque<String>()
    private var dictationStarting: kotlinx.coroutines.Job? = null

    private fun flushDictation() {
        while (pendingDictation.isNotEmpty() && !controller.uiState.value.hasComposing &&
            controller.uiState.value.dictationChunk?.open != true
        ) {
            controller.onDictationText(pendingDictation.removeFirst())
        }
    }

    private fun toggleDictation() {
        if (dictation.isActive) return dictation.stop()
        if (controller.uiState.value.isPasswordField || dictationStarting?.isActive == true) return
        voiceController.cancelSession()
        edits.clear()
        dictationStarting = serviceScope.launch {
            val model = app.dictationModel()
            if (model == null) toast("モデル管理から TinyASR などの音声認識モデルを導入してください")
            else dictation.start(model)
        }
    }

    private fun cancelDictation() {
        dictationStarting?.cancel()
        dictation.cancel()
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
        )
        controller.editorBridge = createEditorBridge()

        edits = CorrectionSession(controller, app.converter, serviceScope,
            app::reconvertSelectionWithLlm, app::editByVoice, app::persistWords, app::chooseCandidate)
        clipboard.addPrimaryClipChangedListener(clipListener)
        voiceController = app.voiceController(autoPolishByDefault = false, context = edits::context)
        edits.record = {
            cancelDictation()
            voiceController.startListening()
        }
        dictation = app.dictation(
            onActive = controller::setDictating,
            onText = { text ->
                if (!controller.uiState.value.isPasswordField) {
                    pendingDictation.addLast(text)
                    flushDictation()
                }
            },
            onMessage = ::toast,
            // 認識器は通常の音声入力と同じ保持時間で解放する。
            onFinished = { voiceController.resetToIdle() },
        )
        serviceScope.launch {
            val main = android.os.Handler(mainLooper)
            // 打鍵中と候補一覧を開いている間は待たせる。
            controller.uiState.map { it.hasComposing || it.dictationChunk?.open == true }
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
                    controller.onVoiceInstantCommitted(
                        rawText = voiceState.rawText,
                        polishedText = voiceState.polishedText,
                        alreadyPolished = voiceState.wasPolished,
                        statusMessage = voiceState.status,
                    )
                    edits.openVoice(
                        if (voiceState.wasPolished) voiceState.polishedText else voiceState.rawText,
                        voiceState.alternative,
                    )
                    voiceController.resetToIdle()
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

        return ComposeView(this).apply {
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
                androidx.compose.runtime.CompositionLocalProvider(com.keyvoice.ime.ime.ui.LocalGestures provides options) {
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
                        onOpenSettings = {
                            val intent = Intent(this@KeyVoiceImeService, MainActivity::class.java).apply {
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            startActivity(intent)
                        },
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
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                switchToNextInputMethod(false)
            } else {
                @Suppress("DEPRECATION")
                switchToNextInputMethod(false)
            }
        } catch (_: Throwable) {
        }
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

    private fun createEditorBridge(): ImeEditorBridge = object : ImeEditorBridge {
        override fun selectionMatches(expected: String) = selected() == expected
        override fun selected() = editor?.getSelectedText(0)?.toString().orEmpty()
        override fun following() = editor?.getTextAfterCursor(32, 0)?.toString().orEmpty()

        override fun setComposingText(text: String) = compose(text, text.length)

        override fun compose(text: String, cursor: Int) {
            val ic = editor ?: return
            anchor = null
            val start = history.composingStart ?: ic.cursor()
            if (history.composingStart == null && text.isNotEmpty()) history.startComposing()
            ic.beginBatchEdit()
            try {
                if (!ic.setComposingText(text, 1)) return history.detach()
                history.composingStart = start?.takeIf { text.isNotEmpty() }
                history.expected = start?.plus(cursor)
                if (start != null && cursor != text.length) ic.setSelection(start + cursor, start + cursor)
            } finally {
                ic.endBatchEdit()
            }
        }

        override fun matchesLast(text: String) = editor?.let { history.matches(it, text) } == true
        override fun forgetLast() = history.forget()

        override fun recordDeletion(restore: () -> Unit) {
            val ic = editor ?: return
            history.recordDeletion(ic, restore)
        }

        override fun undoEditor() {
            notifyMismatch(editor?.let(history::undo), "文面が変わっているため元に戻せません")
        }

        override fun redoEditor() {
            notifyMismatch(editor?.let(history::redo), "文面が変わっているためやり直せません")
        }

        override fun recordUndoneComposition(restore: () -> Unit) = history.recordUndoneComposition(restore)

        private fun notifyMismatch(result: EditorHistory.Result?, message: String) {
            if (result == EditorHistory.Result.MISMATCH) {
                android.widget.Toast.makeText(this@KeyVoiceImeService, message, android.widget.Toast.LENGTH_SHORT).show()
            }
        }

        override fun commitText(text: String) {
            val ic = editor ?: return
            history.apply(ic, 0, text, !controller.uiState.value.isPasswordField)
        }

        override fun deleteBackward() {
            val ic = editor ?: return
            val data = if (controller.uiState.value.isPasswordField) null else ic.snapshot(256, 0)
            if (data == null) {
                history.detach()
                ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL))
                ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL))
                return
            }
            val before = data.before(256)
            if (before.isNotEmpty()) history.apply(ic, before.length - before.step(before.length, -1), "", snapshot = data)
        }

        override fun replacePrecedingText(deleteLength: Int, replacement: String) {
            val ic = editor ?: return
            history.apply(ic, deleteLength, replacement)
        }

        override fun sendEnterAction() {
            val ic = editor ?: return
            val editorInfo = currentInputEditorInfo
            // 送信などの指定があっても、Enter で実行しない入力欄では改行にする。
            val enterRunsAction = (editorInfo?.imeOptions ?: 0) and EditorInfo.IME_FLAG_NO_ENTER_ACTION == 0
            if (!enterRunsAction && (editorInfo?.inputType ?: 0) and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0) {
                history.apply(ic, 0, "\n", !controller.uiState.value.isPasswordField)
                return
            }
            val action = if (enterRunsAction) {
                editorInfo?.imeOptions?.and(EditorInfo.IME_MASK_ACTION) ?: EditorInfo.IME_ACTION_NONE
            } else EditorInfo.IME_ACTION_NONE
            val handled = when (action) {
                EditorInfo.IME_ACTION_SEARCH,
                EditorInfo.IME_ACTION_GO,
                EditorInfo.IME_ACTION_SEND,
                EditorInfo.IME_ACTION_DONE,
                EditorInfo.IME_ACTION_NEXT,
                EditorInfo.IME_ACTION_PREVIOUS -> ic.performEditorAction(action)
                else -> false
            }
            if (!handled) {
                ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
                ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
            }
        }

        override fun getPrecedingContext(maxChars: Int): String {
            return editor?.getTextBeforeCursor(maxChars, 0)?.toString().orEmpty()
        }

        override fun visualOffset(text: String, offset: Int, direction: Int): Int? {
            val start = history.composingStart ?: return null
            return anchor?.visualTarget(text, start, offset, direction)
        }

        // 確定済みなら入力先のレイアウトに上下移動を委ねる。単一行や先頭・末尾ではフォーカス外れを防ぐ。
        override fun moveLine(direction: Int) {
            val ic = editor ?: return
            val inputType = currentInputEditorInfo?.inputType ?: 0
            if (direction == 0 || isSingleLineInput(inputType)) return
            val boundary = if (controller.uiState.value.isPasswordField) null else ic.snapshot(1, 1)
            if (!shouldSendVerticalMove(inputType, direction, boundary?.cursor, boundary?.let { it.after(1).isEmpty() })) return
            val key = if (direction < 0) KeyEvent.KEYCODE_DPAD_UP else KeyEvent.KEYCODE_DPAD_DOWN
            val now = android.os.SystemClock.uptimeMillis()
            val down = KeyEvent(now, now, KeyEvent.ACTION_DOWN, key, 0, 0,
                android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, android.view.InputDevice.SOURCE_DPAD)
            if (ic.sendKeyEvent(down)) {
                val up = KeyEvent(now, now, KeyEvent.ACTION_UP, key, 0, 0,
                    android.view.KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, android.view.InputDevice.SOURCE_DPAD)
                ic.sendKeyEvent(up)
            } else relocate(direction, true)
        }
        override fun moveCursor(delta: Int) = relocate(delta, false)

        private fun relocate(delta: Int, vertical: Boolean) {
            val ic = editor ?: return
            val radius = if (vertical) 2048 else 256
            val data = if (controller.uiState.value.isPasswordField) null else ic.snapshot(radius, radius)
            if (data != null) {
                var pos = data.position
                if (vertical) pos = lineTarget(data.text, pos, delta)
                else repeat(kotlin.math.abs(delta)) { pos = data.text.step(pos, delta) }
                val absolute = pos + data.offset
                if (ic.setSelection(absolute, absolute)) return
            }
            val key = when {
                vertical && delta < 0 -> KeyEvent.KEYCODE_DPAD_UP
                vertical -> KeyEvent.KEYCODE_DPAD_DOWN
                delta < 0 -> KeyEvent.KEYCODE_DPAD_LEFT
                else -> KeyEvent.KEYCODE_DPAD_RIGHT
            }
            repeat(kotlin.math.abs(delta)) {
                ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
                ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
            }
        }
    }

    companion object {
        private const val CURSOR_UPDATE_FLAGS =
            android.view.inputmethod.InputConnection.CURSOR_UPDATE_MONITOR or
                android.view.inputmethod.InputConnection.CURSOR_UPDATE_IMMEDIATE
    }
}
