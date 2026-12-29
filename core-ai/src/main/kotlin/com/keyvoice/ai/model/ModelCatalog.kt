package com.keyvoice.ai.model

/**
 * モデルを構成する個別ダウンロードファイル定義。
 */
data class ModelFileSpec(
    val fileName: String,
    val downloadUrl: String,
)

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
    val files: List<ModelFileSpec> = emptyList(),
) {
    MOONSHINE_BASE_JA(
        id = "moonshine-base-ja-quantized",
        displayName = "Moonshine Base JA (quantized)",
        roleLabel = "ローカル音声認識",
        description = "日本語特化の軽量オフライン音声認識モデル（sherpa-onnx / 2026-02版）。中国語混入を防ぎつつ高速に認識します。",
        downloadUrl = "https://huggingface.co/csukuangfj2/sherpa-onnx-moonshine-base-ja-quantized-2026-02-27/resolve/main/encoder_model.ort",
        approxSizeMb = 135,
        isArchiveTarBz2 = false,
        fileName = "encoder_model.ort",
        requiredForVoice = true,
        files = listOf(
            ModelFileSpec(
                fileName = "encoder_model.ort",
                downloadUrl = "https://huggingface.co/csukuangfj2/sherpa-onnx-moonshine-base-ja-quantized-2026-02-27/resolve/main/encoder_model.ort",
            ),
            ModelFileSpec(
                fileName = "decoder_model_merged.ort",
                downloadUrl = "https://huggingface.co/csukuangfj2/sherpa-onnx-moonshine-base-ja-quantized-2026-02-27/resolve/main/decoder_model_merged.ort",
            ),
            ModelFileSpec(
                fileName = "tokens.txt",
                downloadUrl = "https://huggingface.co/csukuangfj2/sherpa-onnx-moonshine-base-ja-quantized-2026-02-27/resolve/main/tokens.txt",
            ),
        ),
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
