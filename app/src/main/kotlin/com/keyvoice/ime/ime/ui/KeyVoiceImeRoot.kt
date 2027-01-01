package com.keyvoice.ime.ime.ui

import androidx.compose.foundation.layout.RowScope
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.zIndex
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Height
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.keyvoice.ai.asr.VoiceSessionState
import com.keyvoice.converter.Candidate
import com.keyvoice.converter.CandidateSource
import com.keyvoice.converter.EmojiCatalog
import com.keyvoice.converter.SymbolCandidates
import com.keyvoice.converter.SwipePoint
import com.keyvoice.ime.data.KeyboardHeightLevel
import com.keyvoice.ime.data.KeyboardLayoutMode
import com.keyvoice.ime.data.WideLayoutMode
import com.keyvoice.ime.ime.ImeUiState
import com.keyvoice.ime.ime.InputMode
import com.keyvoice.ime.ime.LastVoiceInsert
import com.keyvoice.ime.ime.SelectionReconvertState
import kotlin.math.roundToInt

/**
 * KeyVoice IME のルートコンポーザブル。
 * - 上部候補ストリップを固定高（42dp）で確保し、打鍵時のキーボード高さジャンプを防止
 * - 端末のライト／ダーク設定と縦幅スケール設定に連動
 * - 「あ/A」長押しで 3配列（かな / ABC / 123）・IME切替・設定のクイックメニューを展開
 */
private const val COMPACT_HEIGHT_DP = 480
private const val COMPACT_SCALE = 0.72f
private const val COMPACT_KEYS_WIDTH_DP = 400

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
    onUpdateKeyboardHeightPercent: (Int) -> Unit = {},
) {
    KeyVoiceImeTheme(darkTheme = darkTheme) {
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
            !showHeightAdjustBar && (edits.state == null || state.lastVoiceInsert != null)
        // 括弧・記号・絵文字の読みは、打ち終えた時点で一覧を開く。
        val listing = SymbolCandidates.isListReading(state.composingKana)
        var expanded by remember(expandable, state.composingKana, state.layoutMode) {
            mutableStateOf(expandable && listing)
        }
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
                    CorrectionBar(edits, undo, redo)
                } else if (edits.action != null) {
                    Text(if (edits.action == com.keyvoice.ime.ime.VoiceAction.COMMAND) "編集指示を話してください" else "選んだ部分を話し直してください",
                        color = colors.textPrimary, modifier = Modifier.padding(8.dp))
                }
                if (state.inputMode == InputMode.KEYBOARD && (edits.state == null || state.lastVoiceInsert != null)) {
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
                                openMenu = { showClips = false; showEmoji = false; showMenu = true },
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
                                    onOpenSettings = onOpenSettings,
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
                                        onOpenSettings = onOpenSettings,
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
                                    onBackToKana = { onSwitchLayout(KeyboardLayoutMode.FLICK_12KEY) },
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
                        LazyVerticalGrid(
                            columns = GridCells.Adaptive(if (listing) 56.dp else 104.dp),
                            modifier = Modifier.matchParentSize().background(colors.surfaceBar),
                            contentPadding = PaddingValues(6.dp),
                        ) {
                            // 記号・絵文字向けの狭い列では、言葉の候補に複数列を使う。
                            items(shown.size, span = { position ->
                                val text = shown[position].second.text
                                val wide = listing && text.length >= 3 && text !in EmojiCatalog.all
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
                    state.dictationChunk?.takeIf { it.open }?.let { chunk ->
                        DictationVariantsPanel(
                            chunk = chunk,
                            onChoose = onChooseDictation,
                            onClose = onDismissDictation,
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

@Composable
private fun ImeHeightAdjustStrip(
    currentPercent: Int,
    onDragDeltaPercent: (Float) -> Unit,
    onDragFinished: () -> Unit,
    onResetStandard: () -> Unit,
    onDone: () -> Unit,
) {
    val colors = KeyVoiceColors
    val density = LocalDensity.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
            .background(colors.primaryContainer)
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragEnd = { onDragFinished() },
                    onDragCancel = { onDragFinished() },
                    onVerticalDrag = { change, dragAmountPx ->
                        change.consume()
                        val dragDp = with(density) { dragAmountPx.toDp().value }
                        onDragDeltaPercent((-dragDp / 295.2f) * 100f)
                    },
                )
            }
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier
                .width(26.dp)
                .height(4.dp)
                .clip(CircleShape)
                .background(colors.primaryAccent.copy(alpha = 0.7f)),
        )
        Text(
            text = "↕ 高さ $currentPercent%",
            color = colors.primaryAccent,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            modifier = Modifier.weight(1f),
        )
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(7.dp))
                .background(colors.popupSurface)
                .clickable(onClick = onResetStandard)
                .padding(horizontal = 8.dp, vertical = 4.dp),
        ) {
            Text(
                text = "標準",
                color = colors.textSecondary,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
            )
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(7.dp))
                .background(colors.primaryAccent)
                .clickable(onClick = onDone)
                .padding(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Text(
                text = "完了",
                color = colors.onPrimaryAccent,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
private fun SelectionReconvertStrip(
    reconvert: SelectionReconvertState,
    onSelectCandidate: (Candidate) -> Unit,
    onTriggerLlm: () -> Unit,
    onUndo: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = KeyVoiceColors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
            .background(colors.surfaceBar)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (reconvert.undoOriginal != null) {
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(colors.actionKey)
                    .clickable(onClick = onUndo)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.Undo,
                    contentDescription = "戻す",
                    tint = colors.textPrimary,
                    modifier = Modifier.size(13.dp),
                )
                Text("戻す", color = colors.textPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Close,
                    contentDescription = "閉じる",
                    tint = colors.textSecondary,
                    modifier = Modifier.size(14.dp),
                )
            }
            return
        }

        // 明示タップ時のみ LLM（zenz / LFM）再変換を実行
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(7.dp))
                .background(if (reconvert.hasTriggeredLlm) colors.actionKey else colors.aiContainer)
                .clickable(enabled = !reconvert.isThinking, onClick = onTriggerLlm)
                .padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Icon(
                imageVector = Icons.Rounded.AutoAwesome,
                contentDescription = null,
                tint = colors.secondaryAccent,
                modifier = Modifier.size(12.dp),
            )
            Text(
                text = if (reconvert.isThinking) "生成中…" else "AI再変換",
                color = colors.secondaryAccent,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold,
            )
        }

        LazyRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items(
                items = reconvert.candidates.mapIndexed { idx, c -> idx to c },
                key = { (idx, c) -> "sel_${idx}_${c.text}_${c.source}" },
            ) { (idx, cand) ->
                CandidateChip(
                    candidate = cand,
                    selected = idx == 0,
                    onClick = { onSelectCandidate(cand) },
                )
            }
        }
    }
}

@Composable
private fun PostVoicePolishStrip(
    lastVoiceInsert: LastVoiceInsert,
    onTogglePolish: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = KeyVoiceColors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
            .background(colors.surfaceBar)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = when {
                lastVoiceInsert.isPolishing -> "音声を校正中…"
                lastVoiceInsert.statusMessage.isNotBlank() -> lastVoiceInsert.statusMessage
                lastVoiceInsert.isPolishedApplied -> "音声を校正しました"
                else -> "音声を入力しました"
            },
            color = colors.textSecondary,
            fontSize = 11.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (!lastVoiceInsert.isPolishing) {
            Row(
                modifier = Modifier
                    .clip(CircleShape)
                    .background(if (lastVoiceInsert.isPolishedApplied) colors.actionKey else colors.aiContainer)
                    .clickable(onClick = onTogglePolish)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(
                    imageVector = if (lastVoiceInsert.isPolishedApplied) Icons.AutoMirrored.Rounded.Undo else Icons.Rounded.AutoAwesome,
                    contentDescription = null,
                    tint = if (lastVoiceInsert.isPolishedApplied) colors.textPrimary else colors.secondaryAccent,
                    modifier = Modifier.size(13.dp),
                )
                Text(
                    text = if (lastVoiceInsert.isPolishedApplied) "戻す" else "AI校正",
                    color = if (lastVoiceInsert.isPolishedApplied) colors.textPrimary else colors.secondaryAccent,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        Box(
            modifier = Modifier
                .size(26.dp)
                .clip(CircleShape)
                .clickable(onClick = onDismiss),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "閉じる",
                tint = colors.textSecondary,
                modifier = Modifier.size(14.dp),
            )
        }
    }
}

@Composable
private fun OnDemandCandidateStrip(
    undo: () -> Unit,
    expanded: Boolean,
    onToggle: () -> Unit,
    state: ImeUiState,
    onSelectCandidate: (Candidate) -> Unit,
    onRevertLiveToHiragana: () -> Unit,
) {
    val colors = KeyVoiceColors
    val listState = rememberLazyListState()
    val hasRevertPill = (state.isLiveConversionEnabled || state.isCandidateCycling) &&
        state.composingKana.length >= 2 &&
        state.liveConvertedText.isNotEmpty() &&
        state.liveConvertedText != state.composingKana

    // 読み変化時や Space サイクル時に、先頭・選択中候補が画面外へ見切れないよう自動追従
    LaunchedEffect(state.composingKana, state.selectedCandidateIndex, state.isCandidateCycling, state.candidates.firstOrNull()?.text) {
        val targetIdx = if (state.isCandidateCycling || state.isLiveConversionEnabled) {
            state.selectedCandidateIndex + (if (hasRevertPill) 1 else 0)
        } else {
            0
        }
        if (targetIdx >= 0) {
            listState.scrollToItem(targetIdx)
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
            .background(colors.surfaceBar)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LazyRow(
            state = listState,
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            contentPadding = PaddingValues(horizontal = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (hasRevertPill) {
                item(key = "live_pill") {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(colors.actionKey)
                            .clickable { onRevertLiveToHiragana() }
                            .padding(horizontal = 9.dp, vertical = 5.dp),
                    ) {
                        Text(
                            text = state.composingKana,
                            color = colors.textSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
            items(
                // AI候補は展開した一覧だけに出す。選択中のものは閉じていても見せる。
                items = state.candidates.mapIndexed { idx, c -> idx to c }.filter { (idx, c) ->
                    c.source != CandidateSource.LOCAL_LLM ||
                        (state.isCandidateCycling && idx == state.selectedCandidateIndex)
                },
                key = { (index, c) -> "cand_${index}_${c.text}" },
            ) { (index, candidate) ->
                CandidateChip(
                    candidate = candidate,
                    selected = index == state.selectedCandidateIndex &&
                        (state.isCandidateCycling || state.isLiveConversionEnabled || !state.hasComposing),
                    onClick = { onSelectCandidate(candidate) },
                )
            }
        }
        if (state.candidates.isNotEmpty()) {
            if (state.hasComposing) {
                Box(Modifier.size(42.dp).clickable(onClick = undo), contentAlignment = Alignment.Center) {
                    Icon(Icons.AutoMirrored.Rounded.Undo, "元に戻す", Modifier.size(22.dp), tint = KeyVoiceColors.textPrimary)
                }
            }
            Box(Modifier.size(42.dp).clickable(onClick = onToggle), contentAlignment = Alignment.Center) {
                Icon(
                    if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                    contentDescription = if (expanded) "候補を閉じる" else "候補を展開",
                    tint = colors.textPrimary,
                )
            }
        }
    }
}

@Composable
private fun CandidateChip(
    candidate: Candidate,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = KeyVoiceColors
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier = Modifier
            .clip(shape)
            .background(if (selected) colors.primaryContainer else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val badge = candidate.badge
        if (badge != null) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .background(colors.badgeFuzzyBg)
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            ) {
                Text(
                    text = badge,
                    color = Color.White,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.width(5.dp))
        }
        Text(
            text = candidate.text,
            color = if (selected) colors.primaryAccent else colors.textPrimary,
            fontSize = 15.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        )
    }
}

@Composable
private fun QuickLayoutMenuPopover(
    currentLayout: KeyboardLayoutMode,
    onSelectLayout: (KeyboardLayoutMode) -> Unit,
    onStartHeightAdjust: () -> Unit,
    onSwitchToNextIme: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = KeyVoiceColors
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = modifier
            .width(172.dp)
            .shadow(10.dp, shape, clip = false)
            .clip(shape)
            .background(colors.popupSurface)
            .border(1.dp, colors.popupBorder, shape)
            .padding(5.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        listOf(
            Triple(KeyboardLayoutMode.FLICK_12KEY, "かな", "12キー"),
            Triple(KeyboardLayoutMode.QWERTY_EN, "ABC", "英語 QWERTY"),
            Triple(KeyboardLayoutMode.NUMPAD, "123", "テンキー"),
        ).forEach { (layout, title, sub) ->
            val active = currentLayout == layout
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (active) colors.primaryContainer else Color.Transparent)
                    .clickable { onSelectLayout(layout) }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    color = if (active) colors.primaryAccent else colors.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                )
                Text(
                    text = sub,
                    color = colors.textSecondary,
                    fontSize = 10.sp,
                )
            }
        }
        HorizontalDivider(color = colors.divider, modifier = Modifier.padding(vertical = 2.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onStartHeightAdjust)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.Height,
                contentDescription = "高さ調整",
                tint = colors.primaryAccent,
                modifier = Modifier.size(15.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text("高さを調整", color = colors.primaryAccent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onSwitchToNextIme)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.Language,
                contentDescription = "IME切替",
                tint = colors.textSecondary,
                modifier = Modifier.size(15.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text("他のキーボード", color = colors.textSecondary, fontSize = 12.sp)
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable(onClick = onOpenSettings)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Rounded.Settings,
                contentDescription = "設定",
                tint = colors.textSecondary,
                modifier = Modifier.size(15.dp),
            )
            Spacer(Modifier.width(8.dp))
            Text("設定", color = colors.textSecondary, fontSize = 12.sp)
        }
    }
}
