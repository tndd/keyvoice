package com.keyvoice.ime

import android.app.Application
import com.keyvoice.ai.asr.VoiceConfiguration
import com.keyvoice.ai.asr.VoiceSessionController
import com.keyvoice.ai.llm.PolishResult
import com.keyvoice.ai.model.ModelId
import com.keyvoice.ime.data.PolishMode
import kotlinx.coroutines.flow.first
import java.io.InputStream
import com.keyvoice.ai.asr.SherpaOnnxAsrEngine
import com.keyvoice.ai.llm.LocalLlmEngine
import com.keyvoice.ai.llm.SpeechTextPostProcessor
import com.keyvoice.ai.model.ModelManager
import com.keyvoice.converter.EnglishSwipeDecoder
import com.keyvoice.converter.Japanese12KeySwipeDecoder
import com.keyvoice.converter.KanaKanjiConverter
import com.keyvoice.converter.TrieDictionary
import com.keyvoice.ime.data.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * アプリ全体（MainActivity と KeyVoiceImeService）で変換エンジン・AIエンジン・設定を共有する。
 */
class KeyVoiceApp : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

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

    val japaneseSwipeDecoder: Japanese12KeySwipeDecoder by lazy {
        Japanese12KeySwipeDecoder.loadBundled()
    }

    fun voiceController(
        allowReplay: Boolean = false,
        autoPolishByDefault: Boolean = true,
    ) = VoiceSessionController(
        context = this,
        asrEngine = asrEngine,
        configuration = {
            val settings = settingsRepository.settingsFlow.first()
            val plan = checkNotNull(settings.recognitionPlan(modelManager::isInstalled)) {
                "モデル管理から音声認識モデルを導入してください"
            }
            VoiceConfiguration(plan) { raw ->
                val polishModel = resolvePreferredPolishModel(settings.polish)
                speechPostProcessor.process(raw, polishModel)
            }
        },
        allowReplay = allowReplay,
        autoPolishByDefault = autoPolishByDefault,
        unloadPolish = { llmEngine.unloadPolishLlm() },
    )

    /**
     * 音声入力直後にユーザーが「整形」ボタンを任意タップした際のオンデマンド整形。
     * 設定が RAW の場合でも導入済みの整形 LLM（LFM → Qwen）またはルール整形を適用する。
     */
    suspend fun polishVoiceOnDemand(rawText: String): PolishResult {
        val settings = settingsRepository.settingsFlow.first()
        val model = resolvePreferredPolishModel(settings.polish)
        return speechPostProcessor.process(rawText, model)
    }

    /**
     * 範囲選択した文字列＋前後文脈から、導入済み LFM / Qwen で変換・同音異義語再変換候補を複数生成する。
     */
    suspend fun reconvertSelectionWithLlm(
        selectedText: String,
        leftContext: String,
        rightContext: String,
    ): List<String> {
        val settings = settingsRepository.settingsFlow.first()
        val model = resolvePreferredPolishModel(settings.polish) ?: return emptyList()
        return llmEngine.reconvertSelectionWithLlm(
            selectedText = selectedText,
            leftContext = leftContext,
            rightContext = rightContext,
            model = model,
            maxCandidates = 4,
        )
    }

    private fun resolvePreferredPolishModel(polish: PolishMode): ModelId? {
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
            if (modelManager.downloadModel(id, local).isSuccess && id.isAsr) {
                settingsRepository.update {
                    if (it.asr == null) it.copy(asr = current?.model ?: id) else it
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        settingsRepository = SettingsRepository(this)
        modelManager = ModelManager(this)
        asrEngine = SherpaOnnxAsrEngine(modelManager = modelManager, numThreads = 4)
        llmEngine = LocalLlmEngine(modelManager = modelManager, nThreads = 4)
        speechPostProcessor = SpeechTextPostProcessor(llmEngine = llmEngine)

        // バックグラウンドで辞書とユーザー学習履歴を事前ウォームアップ
        appScope.launch {
            val history = settingsRepository.loadUserHistory()
            converter.dictionary.importUserHistory(history)
        }
    }
}
