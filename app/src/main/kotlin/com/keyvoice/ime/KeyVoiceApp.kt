package com.keyvoice.ime

import android.app.Application
import com.keyvoice.ai.asr.SherpaOnnxAsrEngine
import com.keyvoice.ai.llm.LocalLlmEngine
import com.keyvoice.ai.llm.SpeechTextPostProcessor
import com.keyvoice.ai.model.ModelManager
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
