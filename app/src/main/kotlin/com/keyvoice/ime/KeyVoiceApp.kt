package com.keyvoice.ime

import android.app.Application
import com.keyvoice.ai.asr.SherpaOnnxAsrEngine
import com.keyvoice.ai.asr.VoiceConfiguration
import com.keyvoice.ai.asr.VoiceSessionController
import com.keyvoice.ime.ime.CorrectionText
import com.keyvoice.ime.ime.Suspect
import com.keyvoice.ai.llm.LocalLlmEngine
import com.keyvoice.ai.llm.PunctuationVariants
import com.keyvoice.ai.llm.ScoredText
import com.keyvoice.ai.llm.SpeechContext
import com.keyvoice.ai.llm.PolishResult
import com.keyvoice.ai.llm.SpeechTextPostProcessor
import com.keyvoice.ai.model.ModelId
import com.keyvoice.ai.model.ModelManager
import com.keyvoice.converter.CandidateSource
import com.keyvoice.converter.ConversionRequest
import com.keyvoice.converter.EnglishSwipeDecoder
import com.keyvoice.converter.Japanese12KeySwipeDecoder
import com.keyvoice.converter.KanaKanjiConverter
import com.keyvoice.converter.TrieDictionary
import com.keyvoice.ime.data.PanelMonitor
import com.keyvoice.ime.data.PolishMode
import com.keyvoice.ime.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.InputStream
import com.keyvoice.converter.CandidateText
import com.keyvoice.converter.JapaneseReader
import com.keyvoice.converter.SimilarWords

/**
 * アプリ全体（MainActivity と KeyVoiceImeService）で変換エンジン・AIエンジン・設定を共有する。
 */
class KeyVoiceApp : Application() {

    internal companion object {
        const val AUTO_COMMA_TIMEOUT_MS = 2000L
        const val SUSPECT_GAIN = 4f
        /** 誤りとは言い切れないが、候補として見せる自然さの差。 */
        const val OPTION_GAIN = -3f
        const val MAX_SUSPECT_TRIALS = 12
        const val MAX_SUSPECTS = 3
        /** 読みの違う語を聞き取ったとき、これより自然なら勧め、[HEARD_OPTION_GAIN] より自然なら別の表記として並べる。 */
        const val HEARD_GAIN = 0f
        const val HEARD_OPTION_GAIN = -6f
        const val HEARD_TIMEOUT_MS = 4_000L
    }

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private lateinit var panelMonitor: PanelMonitor

    lateinit var settingsRepository: SettingsRepository
        private set

    lateinit var modelManager: ModelManager
        private set

    lateinit var asrEngine: SherpaOnnxAsrEngine
        private set

    lateinit var llmEngine: LocalLlmEngine
        private set

    lateinit var speechPostProcessor: SpeechTextPostProcessor
        private set

    val converter: KanaKanjiConverter by lazy {
        KanaKanjiConverter(TrieDictionary.loadBundled())
    }

    val englishSwipeDecoder: EnglishSwipeDecoder by lazy {
        EnglishSwipeDecoder.loadBundled()
    }

    // base_dict.tsv の二重パースを防ぎ、TrieDictionary のエントリを共有する
    val japaneseSwipeDecoder: Japanese12KeySwipeDecoder by lazy {
        Japanese12KeySwipeDecoder.fromDictionary(converter.dictionary)
    }

    private val history = MutableStateFlow<List<Triple<String, String, Int>>>(emptyList())
    val personalWords = history.asStateFlow()
    private val hidden = MutableStateFlow<List<Pair<String, String>>>(emptyList())
    /** 候補から消した語。 */
    val hiddenWords = hidden.asStateFlow()
    private val writes = Mutex()

    fun persistWords() {
        showWords()
        appScope.launch {
            writes.withLock {
                settingsRepository.saveUserHistory(history.value)
                settingsRepository.saveHiddenWords(hidden.value)
            }
        }
    }

    private fun showWords() {
        history.value = converter.dictionary.exportUserHistory().sortedByDescending { it.third }
        hidden.value = converter.dictionary.exportHidden().sortedBy { it.first }
    }

    /** 候補から消した語を、また候補に出す。 */
    fun restoreWord(reading: String, text: String) {
        converter.dictionary.unhide(reading, text)
        persistWords()
    }

    fun updateWord(reading: String, text: String, remove: Boolean) {
        val dict = converter.dictionary
        // 自分で登録した語は、よく使う語として扱う。
        if (remove) dict.forget(reading, text) else repeat(2) { dict.recordSelection(reading, text) }
        persistWords()
    }

    internal val japaneseReader by lazy { JapaneseReader(converter::dictionary) }
    private val guesses by lazy {
        SpeechGuesses(llmEngine, japaneseReader, SimilarWords(converter.dictionary::allEntries), converter.dictionary::exportUserHistory)
    }

    /** 認識が崩れた文から推測した、本来の文の候補。 */
    internal suspend fun speechGuesses(raw: String, before: String): List<String> =
        withContext(Dispatchers.Default) { guesses.find(raw, before) }

    /** 12キーの打ち間違いを直した、読みと表記の候補。 */
    internal suspend fun typedGuesses(reading: String, before: String): List<Pair<String, String>> =
        withContext(Dispatchers.Default) { guesses.typed(reading, before) }

    /** 選ばれた推測から、使った語を覚える。[undo] なら取り消す。 */
    internal fun learnGuess(raw: String, chosen: String, undo: Boolean) {
        val words = guesses.wordsToLearn(raw, chosen)
        if (words.isEmpty()) return
        val dict = converter.dictionary
        for ((reading, surface) in words) {
            if (undo) dict.undoLearning(reading, surface) else dict.recordSelection(reading, surface)
        }
        persistWords()
    }

    /**
     * 認識結果の文全体の変換候補。かな漢字変換モデルがあれば、漢字を捨てて読みから変換し直し、
     * 認識の誤った表記に引きずられないようにする。
     */
    internal suspend fun speechVariants(raw: String, context: SpeechContext, model: ModelId?): List<String> {
        if (llmEngine.isZenzAvailable()) {
            val converted = sentenceVariants(raw, context)
            if (converted.isNotEmpty()) return converted
        }
        return dictionaryVariants(raw, context, model)
    }

    private suspend fun sentenceVariants(raw: String, context: SpeechContext): List<String> =
        withContext(Dispatchers.Default) {
            val proposals = llmEngine.convertSentenceCandidates(japaneseReader.reading(raw), context.before)
            val scores = llmEngine.scoreTexts(context.before, listOf(raw, context.alternate) + proposals.map { it.text })
            // 変換の候補も読点の候補も、認識した文と比べた自然さの増減にそろえて並べる。
            fun gain(index: Int) = (scores[index] ?: 0f) - (scores[0] ?: 0f)
            // 変換の候補は、読みから変換したときの確率の落ち込みも平均して使う。
            val conversions = (listOf(ScoredText(context.alternate, gain(1))) +
                proposals.mapIndexed { i, item -> ScoredText(item.text, (gain(2) + item.score + gain(i + 2)) / 2) })
                .sortedByDescending { it.score }
            val kept = mutableListOf<Pair<ScoredText, List<JapaneseReader.Token>>>()
            for (item in conversions) {
                if (item.text.isBlank() || item.text == raw) continue
                val tokens = japaneseReader.tokens(item.text)
                if (kept.none { CandidateText.isNotationVariant(it.second, tokens) }) kept += item to tokens
            }
            (kept.take(5).map { it.first } + punctuationVariants(raw, context.before))
                .sortedByDescending { it.score }.map { it.text }.distinct()
        }

    /** 読点の位置だけを変えた候補。変えた箇所を含む文だけを比べ、長い文でも待たせない。 */
    private suspend fun punctuationVariants(raw: String, before: String): List<ScoredText> {
        val edits = PunctuationVariants.edits(raw, japaneseReader.commaPositions(raw))
        return PunctuationVariants.combine(raw, editGains(raw, before, edits), max = 5)
    }

    /** 変更ごとの自然さの増減。 */
    private suspend fun editGains(raw: String, before: String, edits: List<PunctuationVariants.Edit>) =
        edits.groupBy { PunctuationVariants.window(raw, it) }.flatMap { (range, group) ->
            val sentence = raw.substring(range)
            val changed = group.map { it.copy(at = it.at - range.first).applyTo(sentence) }
            val scores = llmEngine.scoreTexts(before + raw.take(range.first), listOf(sentence) + changed)
            val base = scores.first() ?: return@flatMap emptyList()
            group.zip(scores.drop(1)).mapNotNull { (edit, score) -> score?.let { edit to it - base } }
        }

    /** 認識した文に、自信がある読点だけを足す。待たせすぎる場合や失敗した場合は、そのまま返す。 */
    internal suspend fun autoCommas(raw: String, before: String): String {
        if (!settingsRepository.settingsFlow.first().autoComma || !llmEngine.isZenzAvailable()) return raw
        val result = appScope.async {
            runCatching {
                val inserts = PunctuationVariants.edits(raw, japaneseReader.commaPositions(raw)).filter { it.remove == 0 }
                PunctuationVariants.insertConfident(raw, editGains(raw, before, inserts))
            }.getOrDefault(raw)
        }
        // 打ち切っても、推論は裏で最後まで進む。
        return withTimeoutOrNull(AUTO_COMMA_TIMEOUT_MS) { result.await() } ?: raw
    }

    private val secondHearing by lazy {
        SecondHearing(this, appScope, modelManager) { settingsRepository.settingsFlow.first() }
    }

    fun prepareSecondHearing(used: ModelId) = secondHearing.prepare(used)

    /** 音声 [raw] を別のモデルで聞き直した結果と [text] が食い違う語のうち、文として通るもの。 */
    internal suspend fun heardDifferently(text: String, raw: String, before: String): List<Suspect> {
        val heard = secondHearing.result(raw) ?: return emptyList()
        return compareHearings(text, heard, before)
    }

    internal suspend fun compareHearings(text: String, heard: String, before: String): List<Suspect> =
        withContext(Dispatchers.Default) {
            if (!llmEngine.isZenzAvailable()) return@withContext emptyList()
            val changes = CandidateText.changes(japaneseReader.tokens(text), japaneseReader.tokens(heard))
                .take(MAX_SUSPECT_TRIALS)
            if (changes.isEmpty()) return@withContext emptyList()
            val scores = llmEngine.scoreManyTexts(
                before, listOf(text) + changes.map { text.replaceRange(it.range, it.replacement) },
            )
            val base = scores.first() ?: return@withContext emptyList()
            changes.zip(scores.drop(1)).mapNotNull { (change, score) ->
                val gain = (score ?: return@mapNotNull null) - base
                if (gain <= HEARD_OPTION_GAIN) return@mapNotNull null
                Suspect(change.range.first, change.range.last + 1, change.replacement,
                    gain > if (change.homophone) SUSPECT_GAIN else HEARD_GAIN)
            }
        }

    /**
     * 別の表記のほうが自然な箇所。読みから変換し直して食い違う語を、1か所ずつ置き換えて比べる。
     */
    internal suspend fun dictationSuspects(
        text: String, before: String, minGain: Float = SUSPECT_GAIN,
    ): List<Pair<Suspect, Float>> = withContext(Dispatchers.Default) {
        if (!llmEngine.isZenzAvailable()) return@withContext emptyList()
        val tokens = japaneseReader.tokens(text)
        val changes = llmEngine.convertSentenceCandidates(japaneseReader.reading(text), before)
            .flatMap { CandidateText.changes(tokens, japaneseReader.tokens(it.text)) }
            // 認識の誤りは同じ読みの別の漢字になる。ほかの違いは誤検出が多いので扱わない。
            .filter { it.homophone }.distinct().take(MAX_SUSPECT_TRIALS)
        if (changes.isEmpty()) return@withContext emptyList()
        val scores = llmEngine.scoreTexts(
            before, listOf(text) + changes.map { text.replaceRange(it.range, it.replacement) },
        )
        val base = scores.first() ?: return@withContext emptyList()
        val found = mutableListOf<Pair<Suspect, Float>>()
        changes.zip(scores.drop(1))
            .mapNotNull { (change, score) -> score?.let { change to it - base } }
            .filter { it.second > minGain }
            .sortedByDescending { it.second }
            .forEach { (change, gain) ->
                val suspect = Suspect(change.range.first, change.range.last + 1, change.replacement, gain > SUSPECT_GAIN)
                if (found.none { it.first.start < suspect.end && suspect.start < it.first.end }) found += suspect to gain
            }
        found.take(MAX_SUSPECTS).sortedBy { it.first.start }
    }

    // 変換モデルがない場合は辞書の同音語を示す。AIの出力は候補番号に限定する。
    private suspend fun dictionaryVariants(raw: String, context: SpeechContext, model: ModelId?): List<String> {
        val words = CorrectionText(converter.dictionary)
        val reading = words.split(raw).joinToString("") { words.speechReading(it) }
        val conversions = if (reading.length <= 80 && reading.all { it in 'ぁ'..'ゖ' || it == 'ー' }) {
            converter.convert(ConversionRequest(reading, enableFuzzy = false))
                .filter { it.reading == reading && it.source != CandidateSource.LITERAL }
                .filter(words::naturalSegments)
        } else emptyList()
        val top = conversions.firstOrNull()
        val base = top?.text ?: raw
        val options = LocalLlmEngine.distinctSpeechVariants(
            raw, listOf(context.alternate, words.learned(raw), base) + words.homophones(base, top?.segments.orEmpty()) +
                conversions.map { it.text } + if (base == raw || raw == reading) emptyList() else words.homophones(raw),
        )
        if (model == null || options.isEmpty()) return options.take(3)
        // 長い文も差分付近で比較し、原文に戻す際は常に全文を使う。
        val choices = (options + raw).take(6)
        val left = choices.map { raw.commonPrefixWith(it).length }.min()
        val right = choices.map { raw.drop(left).commonSuffixWith(it.drop(left)).length }.min()
        val spans = choices.map { it.drop(left).dropLast(right) }
        val preferred = try {
            llmEngine.chooseCandidate(spans, context.before + raw.take(left), raw.takeLast(right) + context.after, model)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        val best = preferred?.let { options.getOrNull(spans.indexOf(it)) }
        return (listOfNotNull(best) + options).distinct().take(3)
    }

    /** 連続入力は区切りごとの一括認識なので、TinyASR があれば優先する。 */
    suspend fun dictationModel(): ModelId? {
        val settings = settingsRepository.settingsFlow.first()
        return (listOf(ModelId.TINYASR) + listOfNotNull(settings.asr) +
            listOf(ModelId.MOONSHINE_BASE_JA, ModelId.PARAKEET))
            .firstOrNull { it.isAsr && it != ModelId.NEMOTRON && modelManager.isInstalled(it) }
    }

    /** 連続音声入力の区切りを、全文の候補として作り直す。 */
    suspend fun dictationVariants(raw: String, context: SpeechContext): List<String> {
        val polish = settingsRepository.settingsFlow.first().polish
        val model = resolveOnDemandPolishModel(if (polish == PolishMode.RULES) PolishMode.RAW else polish)
        // 聞き直しで直せる所をまとめて直した文も、候補に入れて並べる。
        val fixed = withTimeoutOrNull(HEARD_TIMEOUT_MS) { heardDifferently(raw, raw, context.before) }.orEmpty()
            .filter { it.sure }.sortedByDescending { it.start }
            .fold(raw) { text, fix -> text.replaceRange(fix.start, fix.end, fix.replacement) }
        return speechVariants(raw, if (fixed == raw) context else context.copy(alternate = fixed), model)
    }

    /** 話し終えた全文をAIで整えた案。候補として出すだけで、自動では差し替えない。 */
    internal suspend fun rewriteDictation(text: String, context: SpeechContext): String? {
        val settings = settingsRepository.settingsFlow.first()
        // 候補はタップするまで入らないため、自動整形をオフにしていても導入済みのモデルで作る。
        val model = resolveOnDemandPolishModel(
            if (settings.polish == PolishMode.RULES) PolishMode.RAW else settings.polish
        )
        return speechPostProcessor.process(text, model, settings.polishStyle, context).text
    }

    fun dictation(
        onActive: (Boolean) -> Unit, onText: (String) -> Unit,
        onMessage: (String) -> Unit, onFinished: () -> Unit,
    ) = com.keyvoice.ai.asr.ContinuousDictation(this, asrEngine, onActive, { text, samples, model ->
        secondHearing.start(text, samples, model)
        onText(text)
    }, onMessage, onFinished)

    fun voiceController(
        allowReplay: Boolean = false,
    ) = VoiceSessionController(
        context = this,
        asrEngine = asrEngine,
        configuration = {
            val settings = settingsRepository.settingsFlow.first()
            val plan = checkNotNull(settings.recognitionPlan(modelManager::isInstalled)) {
                "モデル管理から音声認識モデルを導入してください"
            }
            VoiceConfiguration(
                plan = plan,
                autoPolish = settings.polish != PolishMode.RAW,
            ) { raw, alt ->
                when (settings.polish) {
                    PolishMode.RAW -> PolishResult(raw, "整形なし")
                    PolishMode.RULES -> speechPostProcessor.process(raw, model = null, style = settings.polishStyle)
                    PolishMode.LFM, PolishMode.QWEN -> {
                        val model = resolveConfiguredPolishModel(settings.polish)
                        speechPostProcessor.process(raw, model = model, style = settings.polishStyle, context = SpeechContext(alternate = alt))
                    }
                }
            }
        },
        allowReplay = allowReplay,
        unloadPolish = { llmEngine.unloadPolishLlm() },
    )

    /**
     * 範囲選択した文字列＋前後文脈から、導入済み LFM / Qwen で変換・同音異義語再変換候補を複数生成する。
     */
    suspend fun chooseCandidate(items: List<String>, before: String, after: String): String? {
        val model = resolveOnDemandPolishModel(settingsRepository.settingsFlow.first().polish) ?: return null
        return llmEngine.chooseCandidate(items, before, after, model)
    }

    suspend fun editByVoice(source: String, command: String): String? {
        val model = resolveOnDemandPolishModel(settingsRepository.settingsFlow.first().polish) ?: return null
        return llmEngine.editByVoice(source, command, model)
    }

    suspend fun reconvertSelectionWithLlm(
        selectedText: String,
        leftContext: String,
        rightContext: String,
    ): List<String> {
        val settings = settingsRepository.settingsFlow.first()
        val model = resolveOnDemandPolishModel(settings.polish) ?: return emptyList()
        return llmEngine.reconvertSelectionWithLlm(
            selectedText = selectedText,
            leftContext = leftContext,
            rightContext = rightContext,
            model = model,
            maxCandidates = 4,
        )
    }

    private fun resolveConfiguredPolishModel(polish: PolishMode): ModelId? {
        val configured = polish.model ?: return null
        return configured.takeIf { modelManager.isInstalled(it) }
    }

    private fun resolveOnDemandPolishModel(polish: PolishMode): ModelId? {
        val configured = polish.model
        if (configured != null && modelManager.isInstalled(configured)) return configured
        if (polish == PolishMode.RULES) return null
        return listOf(ModelId.LFM_JP, ModelId.QWEN25_05B_INSTRUCT)
            .firstOrNull { modelManager.isInstalled(it) }
    }

    // 画面回転やタブ移動でも取得を継続。追加導入で認識器を勝手に切り替えない。
    fun installModel(id: ModelId, local: (() -> InputStream)? = null) {
        appScope.launch {
            val current = settingsRepository.settingsFlow.first().recognitionPlan(modelManager::isInstalled)
            if (modelManager.downloadModel(id, local).isSuccess) {
                when (id) {
                    ModelId.ZENZ_V31_XSMALL -> llmEngine.unloadZenz()
                    ModelId.LFM_JP, ModelId.QWEN25_05B_INSTRUCT -> llmEngine.unloadPolishLlm()
                    else -> Unit
                }
                if (id.isAsr) {
                    settingsRepository.update {
                        if (it.asr == null) it.copy(asr = current?.model ?: id) else it
                    }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        panelMonitor = PanelMonitor(this)
        settingsRepository = SettingsRepository(this, currentPanel = panelMonitor.currentPanel)
        modelManager = ModelManager(this)
        asrEngine = SherpaOnnxAsrEngine(modelManager = modelManager, numThreads = 4)
        llmEngine = LocalLlmEngine(modelManager = modelManager, nThreads = 4)
        speechPostProcessor = SpeechTextPostProcessor(llmEngine = llmEngine)

        appScope.launch {
            // 失敗しても辞書変換は使えるため、次の起動で展開し直す。
            runCatching { modelManager.installBundled(ModelId.ZENZ_V31_XSMALL) { assets.open(it) } }
                .onFailure { android.util.Log.w("KeyVoice", "同梱モデルの展開に失敗", it) }
        }

        // バックグラウンドで辞書とユーザー学習履歴を事前ウォームアップ
        appScope.launch {
            val history = settingsRepository.loadUserHistory()
            val hiddenWords = settingsRepository.loadHiddenWords()
            val dict = converter.dictionary
            withContext(Dispatchers.Main) {
                dict.importUserHistory(history)
                dict.importHidden(hiddenWords)
                showWords()
            }
        }
    }
}
