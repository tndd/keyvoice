package com.keyvoice.ime.ime

import android.content.Intent
import android.content.res.Configuration
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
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
    private var voiceSettings = KeyVoiceSettings()
    private lateinit var edits: CorrectionSession
    private lateinit var voiceController: VoiceSessionController
    private var hapticEnabled: Boolean = true
    private var isDarkTheme by mutableStateOf(false)

    override fun onCreate() {
        super.onCreate()
        savedStateRegistryController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)

        app = application as KeyVoiceApp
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
        )
        controller.editorBridge = createEditorBridge()

        edits = CorrectionSession(controller, app.converter, serviceScope,
            app::reconvertSelectionWithLlm, app::editByVoice, app::persistWords, app::chooseCandidate)
        voiceController = app.voiceController(autoPolishByDefault = false, context = edits::context)
        edits.record = { voiceController.startListening() }

        serviceScope.launch {
            app.settingsRepository.settingsFlow.collect { settings ->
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
                KeyVoiceImeRoot(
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
                    onMoveCursor = { delta ->
                        performHaptic()
                        edits.clear()
                        controller.onMoveCursor(delta)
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
                    onToggleVoiceMode = {
                        if (state.isPasswordField) return@KeyVoiceImeRoot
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
                        // 設定の整形モード（LFM / Qwen / ルール / RAW）に従って確定する
                        voiceController.stopListening(withPolish = if (edits.action == null) null else false)
                    },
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

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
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

        val isNumericOrAscii = isNumericOnly ||
            variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
            variation == InputType.TYPE_TEXT_VARIATION_URI

        edits.clear()
        voiceController.cancelSession()
        controller.onStartInput(
            allowLearning = (info?.imeOptions ?: 0) and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING == 0,
            isPassword = isPassword,
            isNumericOrAscii = isNumericOrAscii,
            isNumericOnly = isNumericOnly,
        )
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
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
        val ic = currentInputConnection ?: return
        if (controller.uiState.value.isPasswordField) return
        if (newSelStart >= 0 && newSelEnd >= 0 && newSelStart != newSelEnd) {
            val selected = ic.getSelectedText(0)?.toString().orEmpty()
            if (selected.isNotBlank()) {
                val left = ic.getTextBeforeCursor(32, 0)?.toString().orEmpty()
                val right = ic.getTextAfterCursor(32, 0)?.toString().orEmpty()
                controller.onEditorSelectionChanged(selected, left, right)
                return
            }
        }
        controller.onEditorSelectionChanged("", "", "")
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        isDarkTheme = isSystemDark(newConfig)
        controller.updateScreenWidth(newConfig.screenWidthDp >= 600)
    }

    override fun onDestroy() {
        voiceController.close()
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

    private fun performHaptic() {
        if (!hapticEnabled) return
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                getSystemService(Vibrator::class.java)
            }
            vibrator?.vibrate(VibrationEffect.createOneShot(10L, VibrationEffect.DEFAULT_AMPLITUDE))
        } catch (_: Throwable) {
        }
    }

    private fun createEditorBridge(): ImeEditorBridge = object : ImeEditorBridge {
        override fun selectionMatches(expected: String) = selected() == expected
        override fun selected() = currentInputConnection?.getSelectedText(0)?.toString().orEmpty()
        override fun following() = currentInputConnection?.getTextAfterCursor(32, 0)?.toString().orEmpty()

        override fun setComposingText(text: String) {
            currentInputConnection?.setComposingText(text, 1)
        }

        override fun commitText(text: String) {
            currentInputConnection?.commitText(text, 1)
        }

        override fun deleteBackward() {
            val ic = currentInputConnection ?: return
            val selected = ic.getSelectedText(0)
            if (!selected.isNullOrEmpty()) {
                ic.commitText("", 1)
            } else {
                ic.deleteSurroundingText(1, 0)
            }
        }

        override fun replacePrecedingText(deleteLength: Int, replacement: String) {
            val ic = currentInputConnection ?: return
            ic.beginBatchEdit()
            try {
                if (deleteLength > 0) {
                    ic.deleteSurroundingText(deleteLength, 0)
                }
                if (replacement.isNotEmpty()) {
                    ic.commitText(replacement, 1)
                }
            } finally {
                ic.endBatchEdit()
            }
        }

        override fun sendEnterAction() {
            val ic = currentInputConnection ?: return
            val editorInfo = currentInputEditorInfo
            val action = editorInfo?.imeOptions?.and(EditorInfo.IME_MASK_ACTION) ?: EditorInfo.IME_ACTION_NONE
            val handled = when (action) {
                EditorInfo.IME_ACTION_SEARCH,
                EditorInfo.IME_ACTION_GO,
                EditorInfo.IME_ACTION_SEND,
                EditorInfo.IME_ACTION_DONE,
                EditorInfo.IME_ACTION_NEXT -> ic.performEditorAction(action)
                else -> false
            }
            if (!handled) {
                ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
                ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
            }
        }

        override fun getPrecedingContext(maxChars: Int): String {
            return currentInputConnection?.getTextBeforeCursor(maxChars, 0)?.toString().orEmpty()
        }

        override fun moveCursor(delta: Int) {
            val ic = currentInputConnection ?: return
            val keyCode = if (delta < 0) KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
            repeat(kotlin.math.abs(delta)) {
                ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
                ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
            }
        }
    }
}
