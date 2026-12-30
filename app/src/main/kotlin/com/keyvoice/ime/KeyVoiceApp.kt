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

    fun voiceController(allowReplay: Boolean = false) = VoiceSessionController(
        context = this,
        asrEngine = asrEngine,
        configuration = {
            val settings = settingsRepository.settingsFlow.first()
            val plan = checkNotNull(settings.recognitionPlan(modelManager::isInstalled)) {
                "モデル管理から音声認識モデルを導入してください"
            }
            VoiceConfiguration(plan) { raw ->
                if (settings.polish == PolishMode.RAW) PolishResult(raw, "整形なし")
                else speechPostProcessor.process(raw, settings.polish.model)
            }
        },
        allowReplay = allowReplay,
        unloadPolish = { llmEngine.unloadPolishLlm() },
    )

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
