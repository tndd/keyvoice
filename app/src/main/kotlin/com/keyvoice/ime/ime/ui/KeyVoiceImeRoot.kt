package com.keyvoice.ime.ime.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.keyvoice.ai.asr.VoiceSessionState
import com.keyvoice.converter.Candidate
import com.keyvoice.converter.EmojiCatalog
import com.keyvoice.converter.SwipePoint
import com.keyvoice.converter.SymbolCandidates
import com.keyvoice.ime.data.KeyboardHeightLevel
import com.keyvoice.ime.data.KeyboardLayoutMode
import com.keyvoice.ime.data.WideLayoutMode
import com.keyvoice.ime.ime.ImeUiState
import com.keyvoice.ime.ime.InputMode
import kotlin.math.roundToInt

private const val COMPACT_HEIGHT_DP = 480
private const val COMPACT_SCALE = 0.72f
private const val COMPACT_KEYS_WIDTH_DP = 400

/** 戻る操作で、キーボードより先に閉じるパネル。 */
class PanelBack {
    var close: (() -> Unit)? = null
}

/**
 * KeyVoice IME のルートコンポーザブル。
 * - 上部候補ストリップを固定高（42dp）で確保し、打鍵時のキーボード高さジャンプを防止
 * - 端末のライト／ダーク設定と縦幅スケール設定に連動
 * - 「あ/A」長押しで 3配列（かな / ABC / 123）・IME切替・設定のクイックメニューを展開
 */
@Composable
fun KeyVoiceImeRoot(
    clips: List<String>,
    clearClips: () -> Unit,
    pruneClips: () -> Unit = {},
    paste: (String) -> Unit,
    quickClip: String? = null,
    dismissQuick: () -> Unit = {},
    removeClip: (String) -> Unit = {},
    toggleClips: () -> Unit = {},
    insertEmoji: (String) -> Unit = {},
    undo: () -> Unit,
    redo: () -> Unit,
    state: ImeUiState,
    edits: com.keyvoice.ime.ime.CorrectionSession,
    darkTheme: Boolean,
    onFlickChar: (Char) -> Unit,
    onJapaneseSwipe: (path: List<SwipePoint>, keyCenters: Map<Int, SwipePoint>) -> Unit,
    onCycleModifier: () -> Unit,
    onQwertyChar: (Char) -> Unit,
    onEnglishSwipe: (path: List<SwipePoint>, keyCenters: Map<Char, SwipePoint>) -> Unit,
    onDirectText: (String) -> Unit,
    onBackspace: () -> Unit,
    onMoveCursor: (Int, Boolean) -> Unit,
    onSpace: () -> Unit,
    onEnter: () -> Unit,
    onShift: () -> Unit,
    onSelectCandidate: (Candidate) -> Unit,
    onSelectReconvertCandidate: (Candidate) -> Unit,
    onTriggerSelectionLlmReconvert: () -> Unit,
    onUndoSelectionReconvert: () -> Unit,
    onDismissSelectionReconvert: () -> Unit,
    onRevertLiveToHiragana: () -> Unit,
    onSwitchLayout: (KeyboardLayoutMode) -> Unit,
    onCycleLayout: () -> Unit,
    onToggleVoiceMode: () -> Unit,
    onToggleDictation: () -> Unit,
    onConvertDictation: () -> Unit = {},
    onChooseDictation: (String) -> Unit = {},
    onCloseDictationVariants: () -> Unit = {},
    onOpenRewrite: () -> Unit = {},
    onChooseRewrite: (String) -> Unit = {},
    onDismissDictation: () -> Unit = {},
    onStartVoice: () -> Unit,
    onStopVoice: () -> Unit,
    onReviewVoice: (() -> Unit)?,
    onStopVoiceAndPolish: () -> Unit,
    onCancelVoice: () -> Unit,
    onTogglePolishLastVoice: () -> Unit,
    onDismissLastVoice: () -> Unit,
    onSwitchToNextIme: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenModels: () -> Unit = onOpenSettings,
    panelBack: PanelBack = remember { PanelBack() },
    onUpdateKeyboardHeightPercent: (Int) -> Unit = {},
) {
    KeyVoiceImeTheme(darkTheme = darkTheme) {
        CompositionLocalProvider(LocalEnterKey provides state.enterKey) {
        val colors = KeyVoiceColors
        var showQuickMenu by remember { mutableStateOf(false) }
        // 入力欄が変わったら履歴の画面は閉じる。
        var showClips by remember(state.inputSession, state.isPasswordField, state.inputMode) { mutableStateOf(false) }
        var showEmoji by remember(state.inputSession, state.isPasswordField, state.inputMode) { mutableStateOf(false) }
        var showMenu by remember(state.inputSession, state.isPasswordField, state.inputMode) { mutableStateOf(false) }
        // 高さのない横画面では、キーを低くして片側に寄せ、反対側にメニューと候補を置く。
        val configuration = LocalConfiguration.current
        val compact = configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE &&
            configuration.screenHeightDp < COMPACT_HEIGHT_DP
        var showHeightAdjustBar by remember { mutableStateOf(false) }
        var draftHeightPercent by remember {
            mutableFloatStateOf((state.keyboardHeightScale * 100f).roundToInt().toFloat())
        }
        LaunchedEffect(state.keyboardHeightScale, showHeightAdjustBar) {
            if (!showHeightAdjustBar) {
                draftHeightPercent = (state.keyboardHeightScale * 100f).roundToInt().toFloat()
            }
        }
        val activeHeightPercent = if (showHeightAdjustBar) {
            KeyboardHeightLevel.clampPercent(draftHeightPercent.roundToInt())
        } else {
            KeyboardHeightLevel.clampPercent((state.keyboardHeightScale * 100f).roundToInt())
        }
        val activeHeightScale = activeHeightPercent * 1.2f / 100f
        val expandable = state.inputMode == InputMode.KEYBOARD && state.candidates.isNotEmpty() &&
            !showHeightAdjustBar && edits.state == null
        // 括弧・記号・絵文字の読みは、打ち終えた時点で一覧を開く。
        val listing = SymbolCandidates.isListReading(state.composingKana)
        var expanded by remember(expandable, state.composingKana, state.layoutMode) {
            mutableStateOf(expandable && listing)
        }
        val chunkPanelOpen = state.dictationChunk?.isPanelOpen == true
        val closePanel: (() -> Unit)? = when {
            showQuickMenu -> ({ showQuickMenu = false })
            showClips -> ({ showClips = false })
            showEmoji -> ({ showEmoji = false })
            showMenu -> ({ showMenu = false })
            showHeightAdjustBar -> ({ showHeightAdjustBar = false })
            chunkPanelOpen -> onCloseDictationVariants
            expanded -> ({ expanded = false })
            else -> null
        }
        SideEffect { panelBack.close = closePanel }
        val slide = animateFloatAsState(if (expanded) 1f else 0f, tween(180), label = "候補展開")
        // 端末のフォントにない絵文字は並べない。
        val shown = remember(state.candidates) {
            val paint = android.graphics.Paint()
            val emoji = EmojiCatalog.all.toSet()
            state.candidates.mapIndexed { index, c -> index to c }
                .filter { (_, c) -> c.text !in emoji || paint.hasGlyph(c.text) }
        }
        val select: (Candidate) -> Unit = {
            expanded = false
            onSelectCandidate(it)
        }
        val keyScale = if (compact) minOf(activeHeightScale, COMPACT_SCALE) else activeHeightScale
        val voiceHeight = (242f * keyScale).dp
        val sideLayout = compact && state.inputMode == InputMode.KEYBOARD && !showHeightAdjustBar &&
            (state.layoutMode == KeyboardLayoutMode.FLICK_12KEY || state.layoutMode == KeyboardLayoutMode.NUMPAD ||
                state.layoutMode == KeyboardLayoutMode.SYMBOLS)

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.background)
                .navigationBarsPadding(),
        ) {
            Column(modifier = Modifier.fillMaxWidth()) {
                HorizontalDivider(color = colors.divider, thickness = 1.dp)

                val toolbarActions = ToolbarActions(
                    menu = { showClips = false; showEmoji = false; showMenu = true },
                    undo = undo,
                    redo = redo,
                    clipboard = { pruneClips(); showEmoji = false; showMenu = false; showClips = true },
                    emoji = { showClips = false; showMenu = false; showEmoji = true },
                    settings = onOpenSettings,
                    dictation = onToggleDictation,
                    voicePanel = onToggleVoiceMode,
                )
                val topStrip: @Composable () -> Unit = {
                // キーボード表示時は上部ストリップを常に固定高（42dp）で確保し、打鍵による高さジャンプを防止
                if (edits.action == null && edits.state != null) {
                    CorrectionBar(edits, undo, redo, polish = state.lastVoiceInsert?.takeUnless { it.isPolishing }?.let {
                        (if (it.isPolishedApplied) "原文に戻す" else "AI校正") to onTogglePolishLastVoice
                    })
                } else if (edits.action != null) {
                    Text(if (edits.action == com.keyvoice.ime.ime.VoiceAction.COMMAND) "編集指示を話してください" else "選んだ部分を話し直してください",
                        color = colors.textPrimary, modifier = Modifier.padding(8.dp))
                }
                // 修正バーと重ねると高さが増え、キーの位置もずれるため、どちらか一方だけを出す。
                if (state.inputMode == InputMode.KEYBOARD && edits.state == null) {
                    val showCandidateStrip = !sideLayout && (state.candidates.isNotEmpty() || state.isLlmThinking)
                    val selectionReconvert = state.selectionReconvert
                    val showSelectionStrip = !showCandidateStrip && selectionReconvert?.isVisible == true
                    val showPostVoiceStrip = !showCandidateStrip && !showSelectionStrip && state.lastVoiceInsert != null

                    when {
                        showHeightAdjustBar -> {
                            ImeHeightAdjustStrip(
                                currentPercent = activeHeightPercent,
                                onDragDeltaPercent = { delta ->
                                    draftHeightPercent = (draftHeightPercent + delta).coerceIn(
                                        KeyboardHeightLevel.MIN_PERCENT.toFloat(),
                                        KeyboardHeightLevel.MAX_PERCENT.toFloat(),
                                    )
                                },
                                onDragFinished = {
                                    onUpdateKeyboardHeightPercent(
                                        KeyboardHeightLevel.clampPercent(draftHeightPercent.roundToInt()),
                                    )
                                },
                                onResetStandard = {
                                    draftHeightPercent = KeyboardHeightLevel.DEFAULT_PERCENT.toFloat()
                                    onUpdateKeyboardHeightPercent(KeyboardHeightLevel.DEFAULT_PERCENT)
                                },
                                onDone = {
                                    onUpdateKeyboardHeightPercent(
                                        KeyboardHeightLevel.clampPercent(draftHeightPercent.roundToInt()),
                                    )
                                    showHeightAdjustBar = false
                                },
                            )
                        }
                        showCandidateStrip -> {
                            OnDemandCandidateStrip(
                                undo = undo,
                                state = state,
                                expanded = expanded,
                                onToggle = { expanded = !expanded },
                                onSelectCandidate = select,
                                onRevertLiveToHiragana = onRevertLiveToHiragana,
                            )
                        }
                        showSelectionStrip && selectionReconvert != null -> {
                            SelectionReconvertStrip(
                                reconvert = selectionReconvert,
                                onSelectCandidate = onSelectReconvertCandidate,
                                onTriggerLlm = onTriggerSelectionLlmReconvert,
                                onUndo = onUndoSelectionReconvert,
                                onDismiss = onDismissSelectionReconvert,
                            )
                        }
                        state.dictationChunk != null && !state.isPasswordField -> {
                            DictationChunkStrip(
                                chunk = state.dictationChunk,
                                dictating = state.isDictating,
                                onConvert = onConvertDictation,
                                onOpenRewrite = onOpenRewrite,
                                onToggleDictation = onToggleDictation,
                                onVoicePanel = onToggleVoiceMode,
                                onUndo = undo,
                                onDismiss = onDismissDictation,
                            )
                        }
                        showPostVoiceStrip -> {
                            PostVoicePolishStrip(
                                lastVoiceInsert = state.lastVoiceInsert!!,
                                onTogglePolish = onTogglePolishLastVoice,
                                onDismiss = onDismissLastVoice,
                            )
                        }
                        else -> {
                            IdleTopStrip(
                                state, clips,
                                quickClip = quickClip, paste = paste, dismissQuick = dismissQuick,
                                actions = toolbarActions,
                            )
                        }
                    }
                    HorizontalDivider(color = colors.divider, thickness = 1.dp)
                }

                }
                val keyboard: @Composable (Modifier) -> Unit = { keysModifier ->
                    Box(keysModifier.graphicsLayer { translationY = size.height * slide.value }) {
                        when {
                            state.inputMode == InputMode.VOICE -> {
                                VoicePanel(
                                    voiceState = state.voiceState,
                                    lastVoiceInsert = state.lastVoiceInsert,
                                    asrReady = state.asrReady,
                                    asrModelName = state.activeAsrModelName,
                                    isDockMode = false,
                                    onStartVoice = onStartVoice,
                                    onStopVoice = onStopVoice,
                                    onReviewVoice = onReviewVoice,
                                    onStopVoiceAndPolish = onStopVoiceAndPolish,
                                    onCancelVoice = onCancelVoice,
                                    onTogglePolishLastVoice = onTogglePolishLastVoice,
                                    onBackspace = onBackspace,
                                    onEnter = onEnter,
                                    onBackToKeyboard = onToggleVoiceMode,
                                    onOpenSettings = onOpenModels,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(voiceHeight),
                                )
                            }

                            // ワイド画面: 左 12キー ＋ 右 常時音声ドック
                            !compact && state.isWideScreen &&
                                state.wideLayoutMode == WideLayoutMode.FLICK_WITH_VOICE_DOCK &&
                                state.layoutMode == KeyboardLayoutMode.FLICK_12KEY -> {
                                val dockHeight = (244f * keyScale).dp
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(dockHeight),
                                ) {
                                    FlickKeyboard(
                                        hasComposing = state.hasComposing,
                                        heightScale = keyScale,
                                        japaneseSwipeEnabled = state.isJapaneseSwipeEnabled,
                                        onFlickChar = onFlickChar,
                                        onJapaneseSwipe = onJapaneseSwipe,
                                        flickDistanceDp = state.flickDistanceDp,
                                        onDirectText = onDirectText,
                                        onCycleModifier = onCycleModifier,
                                        onBackspace = onBackspace,
                                        onMoveCursor = onMoveCursor,
                                        onSpace = onSpace,
                                        edits = edits,
                                        onEnter = onEnter,
                                        onCycleLayout = onCycleLayout,
                                        onSwitchNumpad = { onSwitchLayout(KeyboardLayoutMode.NUMPAD) },
                                        onOpenQuickMenu = { showQuickMenu = true },
                                        onToggleVoice = {
                                            if (state.voiceState is VoiceSessionState.Listening) {
                                                onStopVoice()
                                            } else {
                                                onStartVoice()
                                            }
                                        },
                                        modifier = Modifier.weight(1.35f),
                                    )
                                    Box(
                                        modifier = Modifier
                                            .width(1.dp)
                                            .height(dockHeight)
                                            .background(colors.divider),
                                    )
                                    VoicePanel(
                                        voiceState = state.voiceState,
                                        lastVoiceInsert = state.lastVoiceInsert,
                                        asrReady = state.asrReady,
                                        asrModelName = state.activeAsrModelName,
                                        isDockMode = true,
                                        onStartVoice = onStartVoice,
                                        onStopVoice = onStopVoice,
                                        onReviewVoice = onReviewVoice,
                                        onStopVoiceAndPolish = onStopVoiceAndPolish,
                                        onCancelVoice = onCancelVoice,
                                        onTogglePolishLastVoice = onTogglePolishLastVoice,
                                        onBackspace = onBackspace,
                                        onEnter = onEnter,
                                        onBackToKeyboard = {},
                                        onOpenSettings = onOpenModels,
                                        modifier = Modifier
                                            .weight(0.95f)
                                            .height(dockHeight),
                                    )
                                }
                            }

                            state.layoutMode == KeyboardLayoutMode.FLICK_12KEY -> {
                                FlickKeyboard(
                                    hasComposing = state.hasComposing,
                                    heightScale = keyScale,
                                    japaneseSwipeEnabled = state.isJapaneseSwipeEnabled,
                                    onFlickChar = onFlickChar,
                                    onJapaneseSwipe = onJapaneseSwipe,
                                    flickDistanceDp = state.flickDistanceDp,
                                    onDirectText = onDirectText,
                                    onCycleModifier = onCycleModifier,
                                    onBackspace = onBackspace,
                                    onMoveCursor = onMoveCursor,
                                    onSpace = onSpace,
                                    edits = edits,
                                    onEnter = onEnter,
                                    onCycleLayout = onCycleLayout,
                                    onSwitchNumpad = { onSwitchLayout(KeyboardLayoutMode.NUMPAD) },
                                    onOpenQuickMenu = { showQuickMenu = true },
                                    onToggleVoice = onToggleVoiceMode,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }

                            state.layoutMode == KeyboardLayoutMode.NUMPAD ||
                                state.layoutMode == KeyboardLayoutMode.SYMBOLS -> {
                                NumpadKeyboard(
                                    heightScale = keyScale,
                                    onDirectText = onDirectText,
                                    onBackspace = onBackspace,
                                    onMoveCursor = onMoveCursor,
                                    onSpace = onSpace,
                                    onEnter = onEnter,
                                    onBackToKana = onCycleLayout,
                                    onOpenQuickMenu = { showQuickMenu = true },
                                    onToggleVoice = onToggleVoiceMode,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }

                            else -> {
                                val useSplit = state.isWideScreen && state.wideLayoutMode == WideLayoutMode.SPLIT_QWERTY
                                QwertyKeyboard(
                                    layoutMode = state.layoutMode,
                                    splitMode = useSplit,
                                    shiftActive = state.shiftActive,
                                    hasComposing = state.hasComposing,
                                    heightScale = keyScale,
                                    englishSwipeEnabled = state.isEnglishSwipeEnabled,
                                    onQwertyChar = onQwertyChar,
                                    onEnglishSwipe = onEnglishSwipe,
                                    onDirectText = onDirectText,
                                    flickDistanceDp = state.flickDistanceDp,
                                    onBackspace = onBackspace,
                                    onSpace = onSpace,
                                    edits = edits,
                                    onEnter = onEnter,
                                    onShift = onShift,
                                    onCycleLayout = onCycleLayout,
                                    onSwitchNumpad = { onSwitchLayout(KeyboardLayoutMode.NUMPAD) },
                                    onOpenQuickMenu = { showQuickMenu = true },
                                    onToggleVoice = onToggleVoiceMode,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
                if (!sideLayout) topStrip()
                Box(Modifier.fillMaxWidth().clipToBounds()) {
                    if (expanded || slide.value > 0f) {
                        val panel = Modifier.matchParentSize().background(colors.surfaceBar)
                        // 記号・絵文字の一覧は格子に並べ、言葉の候補は長さに合わせて折り返す。
                        if (!listing) {
                            CandidateFlow(shown, state.selectedCandidateIndex, select, panel)
                        } else {
                            LazyVerticalGrid(
                                columns = GridCells.Adaptive(56.dp),
                                modifier = panel,
                                contentPadding = PaddingValues(6.dp),
                            ) {
                                // 記号・絵文字向けの狭い列では、言葉の候補に複数列を使う。
                                items(shown.size, span = { position ->
                                    val text = shown[position].second.text
                                    val wide = text.length >= 3 && text !in EmojiCatalog.all
                                    GridItemSpan(if (wide) minOf(2, maxLineSpan) else 1)
                                }) { position ->
                                    val (index, candidate) = shown[position]
                                    Box(
                                        Modifier.fillMaxWidth().clickable { select(candidate) }.padding(12.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            candidate.text,
                                            color = if (index == state.selectedCandidateIndex) colors.primaryAccent else colors.textPrimary,
                                            fontSize = 16.sp,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    if (showMenu) {
                        ToolbarMenuPanel(
                            onPick = toolbarActions::run,
                            onVoicePanel = onToggleVoiceMode,
                            onHeightAdjust = {
                                draftHeightPercent = (state.keyboardHeightScale * 100f).roundToInt().toFloat()
                                showHeightAdjustBar = true
                            },
                            onClose = { showMenu = false },
                            modifier = Modifier.matchParentSize().zIndex(1f),
                        )
                    }
                    if (showEmoji) {
                        EmojiPanel(
                            onPick = insertEmoji,
                            onBackspace = onBackspace,
                            onClose = { showEmoji = false },
                            modifier = Modifier.matchParentSize().zIndex(1f),
                        )
                    }
                    state.dictationChunk?.rewrite?.takeIf { it.open }?.let { rewrite ->
                        DictationRewritePanel(
                            rewrite = rewrite,
                            onChoose = onChooseRewrite,
                            onClose = onCloseDictationVariants,
                            modifier = Modifier.matchParentSize().zIndex(1f),
                        )
                    }
                    state.dictationChunk?.takeIf { it.open }?.let { chunk ->
                        DictationVariantsPanel(
                            chunk = chunk,
                            onChoose = onChooseDictation,
                            onClose = onCloseDictationVariants,
                            modifier = Modifier.matchParentSize().zIndex(1f),
                        )
                    }
                    if (showClips) {
                        ClipboardPanel(
                            clips = clips,
                            enabled = state.clipHistoryEnabled,
                            onToggle = toggleClips,
                            onPaste = { showClips = false; paste(it) },
                            onRemove = removeClip,
                            onClear = clearClips,
                            onClose = { showClips = false },
                            modifier = Modifier.matchParentSize().zIndex(1f),
                        )
                    }
                    if (sideLayout) {
                        val keysHeight = (216f * keyScale + 26f).dp
                        Row(Modifier.fillMaxWidth()) {
                            val side: @Composable RowScope.() -> Unit = {
                                LandscapeSidePanel(state, keysHeight, topStrip, onSelectCandidate, onRevertLiveToHiragana,
                                    Modifier.weight(1f))
                            }
                            if (!state.landscapeKeysLeft) side()
                            keyboard(Modifier.width(minOf(COMPACT_KEYS_WIDTH_DP, configuration.screenWidthDp * 3 / 5).dp))
                            if (state.landscapeKeysLeft) side()
                        }
                    } else {
                        keyboard(Modifier)
                    }
                }
            }

            // 「あ/A」長押し時のクイック切替・設定ポップオーバー
            if (showQuickMenu) {
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .zIndex(25f)
                        .background(Color.Black.copy(alpha = 0.22f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { showQuickMenu = false },
                ) {
                    QuickLayoutMenuPopover(
                        currentLayout = state.layoutMode,
                        onSelectLayout = { layout ->
                            showQuickMenu = false
                            onSwitchLayout(layout)
                        },
                        onStartHeightAdjust = {
                            showQuickMenu = false
                            draftHeightPercent = (state.keyboardHeightScale * 100f).roundToInt().toFloat()
                            showHeightAdjustBar = true
                        },
                        onSwitchToNextIme = {
                            showQuickMenu = false
                            onSwitchToNextIme()
                        },
                        onOpenSettings = {
                            showQuickMenu = false
                            onOpenSettings()
                        },
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(start = 8.dp, bottom = 8.dp),
                    )
                }
            }
        }
        }
    }
}
