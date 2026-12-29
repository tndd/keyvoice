package com.keyvoice.ai.model

/**
 * KeyVoice が端末ローカルで利用する AI モデルの種別。
 */
enum class ModelId(
    val id: String,
    val displayName: String,
    val roleLabel: String,
    val description: String,
    val downloadUrl: String,
    val approxSizeMb: Int,
    val isArchiveTarBz2: Boolean,
    val fileName: String,
    val requiredForVoice: Boolean = false,
) {
    SENSEVOICE_SMALL(
        id = "sensevoice-small-int8",
        displayName = "SenseVoice Small (int8)",
        roleLabel = "ローカル音声認識",
        description = "日本語・英語対応の高速オフライン音声認識モデル（sherpa-onnx）。本アプリの音声入力の核。",
        downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2025-09-09.tar.bz2",
        approxSizeMb = 165,
        isArchiveTarBz2 = true,
        fileName = "sensevoice-small-int8.tar.bz2",
        requiredForVoice = true,
    ),
    SILERO_VAD(
        id = "silero-vad-v5",
        displayName = "Silero VAD v5",
        roleLabel = "発話区間検出",
        description = "話し始め・無音区間をローカルで自動検知し、リアルタイム風音声入力を安定化します。",
        downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad_v5.onnx",
        approxSizeMb = 2,
        isArchiveTarBz2 = false,
        fileName = "silero_vad_v5.onnx",
        requiredForVoice = false,
    ),
    ZENZ_V31_XSMALL(
        id = "zenz-v3.1-xsmall",
        displayName = "zenz v3.1 xsmall (Q5_K_M)",
        roleLabel = "ローカルLLMかな漢字変換",
        description = "約21MBの超軽量な日本語かな漢字変換特化LLM。文脈を考慮した変換候補を非同期で追加します。",
        downloadUrl = "https://huggingface.co/Miwa-Keita/zenz-v3.1-xsmall-gguf/resolve/main/ggml-model-Q5_K_M.gguf",
        approxSizeMb = 21,
        isArchiveTarBz2 = false,
        fileName = "zenz-v3.1-xsmall-q5_k_m.gguf",
        requiredForVoice = false,
    ),
    QWEN25_05B_INSTRUCT(
        id = "qwen2.5-0.5b-instruct",
        displayName = "Qwen 2.5 0.5B Instruct (Q4_K_M)",
        roleLabel = "ローカルLLM音声整形",
        description = "音声認識結果のフィラー除去・句読点付与・誤字補正をオフラインで行う小型LLM（Z Fold 7 推奨）。",
        downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf",
        approxSizeMb = 491,
        isArchiveTarBz2 = false,
        fileName = "qwen2.5-0.5b-instruct-q4_k_m.gguf",
        requiredForVoice = false,
    ),
}

sealed interface ModelDownloadState {
    data object NotInstalled : ModelDownloadState
    data class Downloading(val progress: Float, val statusMessage: String) : ModelDownloadState
    data class Installed(val sizeBytes: Long) : ModelDownloadState
    data class Error(val message: String) : ModelDownloadState
}
